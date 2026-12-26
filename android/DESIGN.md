# Open Skydive Android — Design System (`DESIGN.md`)

## 1. Product & Audience
- **Product**: Open Skydive for Android — a mobile vision-and-voice agent that captures screen frames (`MediaProjection`), plans UI actions via free-tier **Google Gemini**, **NVIDIA NIM**, or compatible OpenAI/DeepSeek/Anthropic vision endpoints, renders target annotations on screen, and executes user-approved gestures via `AccessibilityService`.
- **Target User**: Android 5G phone users who want hands-free or rapid voice/text automation with transparent step-by-step approval and zero hidden background clicks.
- **Surface Mode**: **Operate** (precision, scanability, thumb-reach clarity, unmistakable safety states).

## 2. Visual Direction
- **Aesthetic**: **Swiss-Studio Telemetry (Light Precision)** — inherits Open Skydive's calm studio daylight palette inside the app, paired with a high-contrast dark slate floating HUD over third-party apps so overlay controls remain legible against any wallpaper or app theme.
- **Avoided Clichés**: No purple/cyan neon gradients, no generic dark-mode glassmorphism cards inside the main app, no nested multi-border cards, no emoji icons, no decorative telemetry metrics.

## 3. Color Tokens (HEX)
### Main App (Light Precision)
- `bg_canvas`: `#F4F6FA` — Primary screen background
- `surface_card`: `#FFFFFF` — Elevated control sheets and setup panels
- `surface_subtle`: `#EEF2F7` — Segmented selector tracks and secondary chips
- `border_hairline`: `#DFE4EB` — 1dp structural dividers and card outlines
- `ink_primary`: `#172234` — Headings, labels, and active copy
- `ink_secondary`: `#52637A` — Supporting descriptions and secondary metadata
- `ink_muted`: `#7B899E` — Placeholders and inactive states
- `accent_cobalt`: `#205DE8` — Primary actions, active selections, target annotations
- `accent_cobalt_soft`: `#EBF2FF` — Selected pill fill and subtle highlight
- `status_ok`: `#15803D` — Permission granted & connection verified (`#DCFCE7` tint)
- `status_warn`: `#B45309` — Review required / pending permission (`#FEF3C7` tint)
- `status_danger`: `#DC2626` — Stop/Abort & connection error (`#FEE2E2` tint)

### Floating Overlay HUD (High-Contrast)
- `hud_surface`: `#111827` (94% alpha) — Floating pill background
- `hud_border`: `#334155` — 1dp subtle edge
- `hud_ink`: `#F8FAFC` — Primary HUD text and icons
- `hud_target_ring`: `#205DE8` — Proposed tap/swipe marker ring

## 4. Typography
- **Display / UI**: `Plus Jakarta Sans` (weights 500, 600, 700; clean geometric sans fallback)
- **Technical / Coordinates**: `JetBrains Mono` / monospace tabular figures for `(x, y)` coordinates, model IDs, HTTP status codes, and step latency (`ms`).
- **Hierarchy**:
  - Top bar title: `18sp` SemiBold (`-0.01em` tracking)
  - Section headers: `15sp` SemiBold
  - Body / instructions: `14sp` Regular (`20sp` line height)
  - Metadata / mono tags: `12sp` Medium tabular

## 5. Layout Architecture & Thumb Ergonomics
- **3-Tab Mobile Navigation (`Assistant` | `Lab` | `Settings`)** with `16dp` outer margins and `12dp` section gaps.
- **Tab 1 — Assistant (Default Home)**:
  1. **Collapsible System Readiness Pill**: 1-line `4/4 Ready` green badge when all permissions are granted; expands into 4 permission chips only when setup is needed.
  2. **Assistant Timeline**: Scrollable conversation/step stream showing user requests, launched apps, proposed actions, and assistant replies.
  3. **Quick Intents & Always-On Mic Bar**: Instant app-launcher chips + live mic toggle + command input + **Start / Stop Floating HUD** button anchored in the thumb zone.
- **Tab 2 — Lab**: Dedicated offline Moon Beat practice poster screen.
- **Tab 3 — Settings**: Vision provider chips (`Gemini Free`, `NVIDIA NIM`, `OpenAI`, `DeepSeek`, `OpenRouter`, `Custom`), **Browse** model picker, **Test Vision**, **Always-On Mic**, **Voice Reply (TTS)**, and safety switches.

## 6. Floating HUD & Voice Ergonomics
- **Compact Pill by Default**: Draggable top HUD bar stays slim when folded; expands automatically when listening or awaiting step approval.
- **Continuous Mic Loop**: Optional always-on `SpeechRecognizer` restarts cleanly after utterances/timeouts, pauses during TTS output, and supports voice approval (`"approve"` / `"yes"`) when a step awaits review.

## 6. Interaction & Motion
- All interactive controls >= `48dp` touch target.
- Meaningful state feedback: connection test spinner -> verified green pill; floating overlay smoothly expands/collapses (`200ms` fast-out-slow-in); `AccessibilityService` tap marker pulses once before confirmation.
- **Emergency Stop**: Persistent red **Stop** icon on the floating pill cancels active network requests and clears overlays immediately.
