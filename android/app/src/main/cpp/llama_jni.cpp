#include <android/log.h>
#include <jni.h>
#include <algorithm>
#include <mutex>
#include <string>
#include <unistd.h>
#include <vector>

#include "chat.h"
#include "common.h"
#include "llama.h"
#include "sampling.h"

namespace {

constexpr const char * LOG_TAG = "SkydiveLlama";
constexpr int DEFAULT_N_CTX = 1024;
constexpr int BATCH_SIZE = 512;
constexpr int OVERFLOW_HEADROOM = 8;

constexpr const char * ACTIONS_GBNF = R"GBNF(
root ::= "{\"actions\":[" action ("," action)* "]}"
action ::= click-act | dclick-act | rclick-act | drag-act | scroll-act | type-act | key-act | wait-act | openapp-act | openurl-act | openset-act | done-act
click-act ::= "{\"name\":\"click\"," ("\"target\":" string | "\"x\":" int ",\"y\":" int) (",\"review\":" string)? "}"
dclick-act ::= "{\"name\":\"doubleClick\",\"x\":" int ",\"y\":" int "}"
rclick-act ::= "{\"name\":\"rightClick\",\"x\":" int ",\"y\":" int "}"
drag-act ::= "{\"name\":\"drag\",\"x\":" int ",\"y\":" int ",\"x2\":" int ",\"y2\":" int "}"
scroll-act ::= "{\"name\":\"scroll\",\"dy\":" int (",\"x\":" int ",\"y\":" int)? "}"
type-act ::= "{\"name\":\"type\",\"text\":" string "}"
key-act ::= "{\"name\":\"key\",\"key\":\"" ("enter"|"back"|"home"|"recents"|"tab"|"backspace"|"space"|"escape"|"up"|"down") "\"}"
wait-act ::= "{\"name\":\"wait\",\"ms\":" int "}"
openapp-act ::= "{\"name\":\"openApp\",\"app\":" string "}"
openurl-act ::= "{\"name\":\"openUrl\",\"url\":" string "}"
openset-act ::= "{\"name\":\"openSettings\",\"panel\":" string "}"
done-act ::= "{\"name\":\"done\",\"text\":" string "}"
string ::= "\"" ([^"\\\x7F\x00-\x1F] | "\\" (["\\/bfnrt] | "u" [0-9a-fA-F]{4}))* "\""
int ::= "-"? ("0" | [1-9] [0-9]*)
)GBNF";

std::mutex g_mutex;
bool g_backend_ready = false;
llama_model * g_model = nullptr;
llama_context * g_context = nullptr;
common_chat_templates_ptr g_chat_templates;
common_sampler * g_sampler = nullptr;

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

void llama_android_log(enum ggml_log_level level, const char * text, void *) {
    if (level == GGML_LOG_LEVEL_ERROR) {
        __android_log_write(ANDROID_LOG_ERROR, LOG_TAG, text);
    } else if (level == GGML_LOG_LEVEL_WARN) {
        __android_log_write(ANDROID_LOG_WARN, LOG_TAG, text);
    }
}

bool is_valid_utf8(const std::string & str) {
    const auto * bytes = reinterpret_cast<const unsigned char *>(str.data());
    size_t i = 0;
    const size_t n = str.size();
    while (i < n) {
        unsigned char c = bytes[i];
        size_t len = 0;
        if ((c & 0x80) == 0x00) {
            len = 1;
        } else if ((c & 0xE0) == 0xC0) {
            len = 2;
        } else if ((c & 0xF0) == 0xE0) {
            len = 3;
        } else if ((c & 0xF8) == 0xF0) {
            len = 4;
        } else {
            return false;
        }
        if (i + len > n) {
            return false;
        }
        for (size_t k = 1; k < len; ++k) {
            if ((bytes[i + k] & 0xC0) != 0x80) {
                return false;
            }
        }
        i += len;
    }
    return true;
}

std::string sanitize_utf8_for_jni(const std::string & raw) {
    std::string out;
    out.reserve(raw.size());
    for (char ch : raw) {
        if (ch != '\0') {
            out.push_back(ch);
        }
    }
    while (!out.empty() && !is_valid_utf8(out)) {
        out.pop_back();
    }
    return out;
}

void unload_locked() {
    if (g_sampler != nullptr) {
        common_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    g_chat_templates.reset();
    if (g_context != nullptr) {
        llama_free(g_context);
        g_context = nullptr;
    }
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
}

bool decode_tokens(llama_context * ctx, common_batch & batch, const llama_tokens & tokens, bool want_last_logit) {
    const int total = static_cast<int>(tokens.size());
    for (int i = 0; i < total; i += BATCH_SIZE) {
        const int cur = std::min(total - i, BATCH_SIZE);
        batch.clear();
        for (int j = 0; j < cur; ++j) {
            const bool need_logit = want_last_logit && (i + j == total - 1);
            batch.add(tokens[i + j], i + j, 0, need_logit);
        }
        if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
            LOGE("llama_process failed at batch offset %d", i);
            return false;
        }
    }
    return true;
}

bool ends_with_any(const std::string & text, const std::vector<std::string> & stops, std::string & matched_stop) {
    for (const auto & stop : stops) {
        if (stop.empty() || text.size() < stop.size()) continue;
        if (text.compare(text.size() - stop.size(), stop.size(), stop) == 0) {
            matched_stop = stop;
            return true;
        }
    }
    return false;
}

} // namespace

extern "C" JNIEXPORT void JNICALL
Java_ai_valen_openskydive_agent_LlamaNative_nativeInit(JNIEnv * env, jobject, jstring jNativeLibDir) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_backend_ready) return;

    llama_log_set(llama_android_log, nullptr);
    const char * lib_dir = env->GetStringUTFChars(jNativeLibDir, nullptr);
    if (lib_dir != nullptr) {
        LOGI("Loading ggml backends from %s", lib_dir);
        ggml_backend_load_all_from_path(lib_dir);
        env->ReleaseStringUTFChars(jNativeLibDir, lib_dir);
    }
    llama_backend_init();
    g_backend_ready = true;
    LOGI("llama backend initialized");
}

extern "C" JNIEXPORT jint JNICALL
Java_ai_valen_openskydive_agent_LlamaNative_nativeLoad(JNIEnv * env, jobject, jstring jModelPath, jint nCtx) {
    std::lock_guard<std::mutex> lock(g_mutex);
    unload_locked();

    const char * model_path = env->GetStringUTFChars(jModelPath, nullptr);
    if (model_path == nullptr) return 1;
    std::string path_str(model_path);
    env->ReleaseStringUTFChars(jModelPath, model_path);

    llama_model_params mparams = llama_model_default_params();
    g_model = llama_model_load_from_file(path_str.c_str(), mparams);
    if (g_model == nullptr) {
        LOGE("Failed to load GGUF model: %s", path_str.c_str());
        return 2;
    }

    const int n_online = static_cast<int>(sysconf(_SC_NPROCESSORS_ONLN));
    // Avoid Big.LITTLE thread-barrier stalls on 2+6 mobile SoCs (keep decode on fast cores).
    const int n_threads = n_online >= 8 ? 2 : std::max(2, std::min(3, n_online - 2));
    const int n_threads_batch = std::min(4, std::max(2, n_online / 2));
    const int target_ctx = nCtx > 256 ? static_cast<int>(nCtx) : DEFAULT_N_CTX;

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = target_ctx;
    cparams.n_batch = BATCH_SIZE;
    cparams.n_ubatch = BATCH_SIZE;
    cparams.n_threads = n_threads;
    cparams.n_threads_batch = n_threads_batch;
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_ENABLED;

    g_context = llama_init_from_model(g_model, cparams);
    if (g_context == nullptr) {
        LOGE("Failed to initialize llama context");
        unload_locked();
        return 3;
    }

    g_chat_templates = common_chat_templates_init(g_model, "");
    common_params_sampling sparams;
    sparams.temp = 0.0f;
    sparams.penalty_repeat = 1.12f;
    sparams.penalty_last_n = 64;
    g_sampler = common_sampler_init(g_model, sparams);
    if (g_sampler == nullptr) {
        LOGE("Failed to initialize sampler");
        unload_locked();
        return 4;
    }

    LOGI("Loaded GGUF %s (n_ctx=%d, threads=%d)", path_str.c_str(), target_ctx, n_threads);
    return 0;
}

extern "C" JNIEXPORT jstring JNICALL
Java_ai_valen_openskydive_agent_LlamaNative_nativeGenerate(
        JNIEnv * env,
        jobject,
        jstring jSystemPrompt,
        jstring jUserPrompt,
        jint maxTokens,
        jboolean enforceJson
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_model == nullptr || g_context == nullptr || g_sampler == nullptr) {
        return env->NewStringUTF("ERR:Model not loaded");
    }

    const char * sys_c = env->GetStringUTFChars(jSystemPrompt, nullptr);
    const char * usr_c = env->GetStringUTFChars(jUserPrompt, nullptr);
    std::string sys_str = sys_c ? sys_c : "";
    std::string usr_str = usr_c ? usr_c : "";
    if (sys_c) env->ReleaseStringUTFChars(jSystemPrompt, sys_c);
    if (usr_c) env->ReleaseStringUTFChars(jUserPrompt, usr_c);

    std::vector<common_chat_msg> msgs;
    if (!sys_str.empty()) {
        common_chat_msg s;
        s.role = "system";
        s.content = sys_str;
        msgs.push_back(std::move(s));
    }
    common_chat_msg u;
    u.role = "user";
    u.content = usr_str;
    msgs.push_back(std::move(u));

    common_chat_templates_inputs inputs;
    inputs.messages = std::move(msgs);
    inputs.add_generation_prompt = true;
    inputs.use_jinja = true;
    inputs.enable_thinking = false;

    std::string formatted;
    std::vector<std::string> stops;
    if (g_chat_templates && common_chat_templates_was_explicit(g_chat_templates.get())) {
        auto chat_params = common_chat_templates_apply(g_chat_templates.get(), inputs);
        formatted = chat_params.prompt.str();
        stops = std::move(chat_params.additional_stops);
    } else {
        formatted = "<|im_start|>system\n" + sys_str + "<|im_end|>\n<|im_start|>user\n" + usr_str + "<|im_end|>\n<|im_start|>assistant\n";
        stops.push_back("<|im_end|>");
    }

    const bool add_special = common_chat_templates_was_explicit(g_chat_templates.get());
    llama_tokens tokens = common_tokenize(g_context, formatted, add_special, true);

    const int n_ctx = static_cast<int>(llama_n_ctx(g_context));
    const int n_predict = std::max(16, std::min(static_cast<int>(maxTokens), n_ctx / 2));
    const int max_prompt_tokens = n_ctx - n_predict - OVERFLOW_HEADROOM;
    if (max_prompt_tokens <= 32) {
        return env->NewStringUTF("ERR:Context too small");
    }
    if (static_cast<int>(tokens.size()) > max_prompt_tokens) {
        LOGW("Prompt %d tokens exceeds budget %d; truncating", static_cast<int>(tokens.size()), max_prompt_tokens);
        tokens.resize(max_prompt_tokens);
    }

    llama_memory_clear(llama_get_memory(g_context), false);
    common_sampler_reset(g_sampler);

    common_batch batch(g_context);
    if (!decode_tokens(g_context, batch, tokens, true)) {
        return env->NewStringUTF("ERR:Prompt decode failed");
    }

    int cur_pos = static_cast<int>(tokens.size());
    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    llama_sampler * json_chain = nullptr;
    if (enforceJson == JNI_TRUE) {
        llama_sampler * grm = llama_sampler_init_grammar(vocab, ACTIONS_GBNF, "root");
        if (grm != nullptr) {
            json_chain = llama_sampler_chain_init(llama_sampler_chain_default_params());
            llama_sampler_chain_add(
                json_chain,
                llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 64, 1.12f, 0.0f, 0.0f)
            );
            llama_sampler_chain_add(json_chain, grm);
            llama_sampler_chain_add(json_chain, llama_sampler_init_greedy());
        } else {
            LOGW("Grammar init failed; falling back to default sampler");
        }
    }

    std::string generated;
    std::string utf8_pending;
    bool json_started = false;
    bool json_in_str = false;
    bool json_escaped = false;
    int json_depth = 0;

    for (int step = 0; step < n_predict && cur_pos < n_ctx - 2; ++step) {
        llama_token tok;
        if (json_chain != nullptr) {
            // llama_sampler_sample() already calls llama_sampler_accept() internally.
            tok = llama_sampler_sample(json_chain, g_context, -1);
        } else {
            tok = common_sampler_sample(g_sampler, g_context, -1);
            common_sampler_accept(g_sampler, tok, true);
        }

        if (llama_vocab_is_eog(vocab, tok)) {
            break;
        }

        utf8_pending += common_token_to_piece(g_context, tok);
        if (is_valid_utf8(utf8_pending)) {
            const std::string chunk = utf8_pending;
            generated += chunk;
            utf8_pending.clear();
            std::string matched;
            if (ends_with_any(generated, stops, matched)) {
                generated.erase(generated.size() - matched.size());
                break;
            }
            for (char ch : chunk) {
                if (!json_started) {
                    if (ch == '{') {
                        json_started = true;
                        json_depth = 1;
                    }
                    continue;
                }
                if (json_in_str) {
                    if (json_escaped) {
                        json_escaped = false;
                    } else if (ch == '\\') {
                        json_escaped = true;
                    } else if (ch == '"') {
                        json_in_str = false;
                    }
                    continue;
                }
                if (ch == '"') {
                    json_in_str = true;
                } else if (ch == '{') {
                    json_depth++;
                } else if (ch == '}') {
                    json_depth--;
                    if (json_depth <= 0) break;
                }
            }
            if (json_started && json_depth <= 0) {
                break;
            }
        }

        batch.clear();
        batch.add(tok, cur_pos, 0, true);
        if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
            LOGE("Decode failed at token step %d", step);
            break;
        }
        cur_pos++;
    }

    if (json_chain != nullptr) {
        llama_sampler_free(json_chain);
    }

    return env->NewStringUTF(sanitize_utf8_for_jni(generated).c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_ai_valen_openskydive_agent_LlamaNative_nativeUnload(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    unload_locked();
    LOGI("Unloaded GGUF model");
}
