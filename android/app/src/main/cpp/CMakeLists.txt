cmake_minimum_required(VERSION 3.22.1)

project("skydive_llama" VERSION 1.0.0 LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(NOT DEFINED LLAMA_SRC_DIR)
    if(EXISTS "${CMAKE_CURRENT_LIST_DIR}/../../../../../llama-src/CMakeLists.txt")
        get_filename_component(LLAMA_SRC_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../../llama-src" ABSOLUTE)
    elseif(EXISTS "${CMAKE_CURRENT_LIST_DIR}/../../../../../../skydive-tiny-llm/llama.cpp/CMakeLists.txt")
        get_filename_component(LLAMA_SRC_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../../../skydive-tiny-llm/llama.cpp" ABSOLUTE)
    endif()
endif()

if(DEFINED ANDROID_ABI AND ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_SYSTEM_ARCH "ARM")
endif()

if(DEFINED LLAMA_SRC_DIR AND EXISTS "${LLAMA_SRC_DIR}/CMakeLists.txt")
    add_subdirectory(${LLAMA_SRC_DIR} build-llama)
else()
    include(FetchContent)
    FetchContent_Declare(
        llama_cpp
        GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
        GIT_TAG 414ec44fc9d2cb3577891a0d00d0991860e3f0bf
        GIT_SHALLOW FALSE
    )
    FetchContent_MakeAvailable(llama_cpp)
endif()

add_library(${CMAKE_PROJECT_NAME} SHARED
        llama_jni.cpp)

target_include_directories(${CMAKE_PROJECT_NAME} PRIVATE
        ${LLAMA_SRC_DIR}
        ${LLAMA_SRC_DIR}/common
        ${LLAMA_SRC_DIR}/include
        ${LLAMA_SRC_DIR}/ggml/include
        ${LLAMA_SRC_DIR}/ggml/src)

target_link_libraries(${CMAKE_PROJECT_NAME}
        llama
        llama-common
        android
        log)
