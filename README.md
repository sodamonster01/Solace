# Solace

**A 100% private, offline, multi-model AI companion & recursive memory engine for Android (tuned for Google Pixel 10 Pro / Tensor G5).**

Zero cloud subscriptions, zero black-box server memory, zero telemetry — runs entirely on your own phone's silicon and stores every long-term memory as plain, human-readable Markdown inside your **Obsidian** vault.

## Architecture (All On-Device)
- **Brain & Eyes (`LiteRT-LM 0.20.0`):** Runs **Gemma 4 E4B / E2B** (`.litertlm`) natively with automatic **Tensor NPU → GPU → CPU** cascade, live token streaming (`tok/s` telemetry), 8,192-token context with seamless sliding-window rollover, and multimodal Camera / Photo Picker Vision.
- **Neural Voice & Offline Ears (`Sherpa-ONNX 1.13.8`):**
  - **Kokoro-82M INT8 TTS:** 11 natural voices (`Bella`, `Sky`, `Sarah`, `Nicole`, `Emma`, `Isabella`, `Michael`, `Adam`, `George`, `Lewis`, `Solace`) with **sentence-by-sentence streaming speech** (speaks Sentence 1 out loud while Gemma is still generating Sentence 2!).
  - **Whisper `base.en` INT8 STT:** 100% offline 16 kHz PCM speech-to-text (works in Airplane mode), with automatic fallback to native Android speech recognition before download.
- **Live Obsidian Vault Long-Term Memory (`ObsidianVaultBridge` + `SemanticEmbedder`):**
  - Persistent Android Storage Access Framework (SAF) folder link to your Obsidian vault.
  - **Hybrid Semantic + BM25 Reciprocal Rank Fusion (RRF):** Combines **EmbeddingGemma 270M** (GPU/CPU dense vectors, cached on disk) with BM25 keyword/title matching to pull only the top 3 relevant note chunks per message — giving infinite memory without overflowing the 8K context window.
  - **First-Person 50/50 Self-Continuity Journaling:** 1-tap **`Journal` / `Distill`** writes balanced first-person (`I / me / my`) `### About Them` + `### About Me (<Persona>)` entries to `Solace/Journal/YYYY-MM-DD.md`, with automatic per-persona message deduplication so repeated saves only distill new exchanges.
- **Live Battery & Silicon Analytics (`Stats` Pill):**
  - Real-time Watts & mA draw (`BatteryManager`), battery % / temperature, Pixel thermal headroom, active silicon (`GPU` / `ARM CPU` / `CPU (ONNX)` / `Idle`), exact App CPU %, and Solace PSS RAM.
  - 60-second live power sparkline plus **per-tab** (`Chat`, `Studio`, `Memory`, `Models`, `Settings`) and **per-engine** (`Gemma 4`, `SD-Turbo Paint`, `Kokoro TTS`, `Whisper STT`, `EmbeddingGemma`) `mAh` battery drain attribution with timed receipts and 1-tap reset.
- **Sandbox Sketchpad & Offline Paint Easel (`Doodle` + `Paint`):**
  - **`Doodle` Mode (0 MB extra RAM):** One-shot top-bar toggle for authentic notebook SVG sketches rendered inline on warm sketchbook paper (`androidsvg`), with real-time TTS XML filtering.
  - **`Paint` Mode (`llmedge` / `stable-diffusion.cpp`):** One-shot top-bar toggle for 100% offline `512×512` diffusion paintings (**SD-Turbo Q8_0 · 4 steps** or **SD 1.5 Q8_0 · 16 steps**). Solace composes the art prompt & caption via Gemma 4, safely pauses Gemma to keep RAM clean, paints on multi-threaded ARMv9 CPU (bypassing PowerVR Vulkan hangs), reloads Gemma automatically, and supports **Fullscreen Zoom**, **Save PNG** (`Pictures/Solace/`), **+ Obsidian** (`Solace/Sketchbook/Sketchbook.md`), and **Show Solace** (feeds her own art back into Vision!).
- **World Brain (Offline Knowledge Packs + One-Shot Live `Web`):**
  - **Offline SQLite FTS5 Knowledge Packs (`0 MB` extra RAM, `< 5 ms` search):** Drop compact `.db` packs into `files/knowledge/` (or build custom packs with `tools/build_knowledge_pack.py`) for instant offline BM25 + EmbeddingGemma re-ranked recall across Philosophy, Psychology, Geopolitics, Documentaries, Gaming, and Dev/AI.
  - **One-Shot `Web` Toggle:** Air-gapped by default; tap **`Web`** for a single turn to ground answers in live **Google News RSS + Wikipedia API + Hacker News** with today's real date, then automatically snap back to offline mode.
- **Autonomous `Studio` Tab (Promptless Creativity):**
  - A dedicated gallery wall where Solace chooses her own subject, title, and artist's note from her recent memories and time of day — **SVG daydreams** happen autonomously whenever idle (or via 1-tap **`Hand Her Paper`**), while **SD-Turbo paintings** detect your live charging status and prompt when plugged in.
  - Tap **`Ask Solace`** on any Studio piece to send it straight into Chat Vision so she can inspect and discuss her own art.
- **Polish & Provenance:**
  - Rich Compose Markdown rendering, persisted **Source Attribution Chips** (`Vault` / `Wiki` / `Web`) on every reply bubble, **Journal-Before-Clear** safety dialog, Voice defaulting to muted on startup, and adaptive launcher icons built from Solace's own unprompted self-portrait.
- **Recursive Growth ("Sleep Cycle"):**
  - Mark any reply **`Landed`** or **`Missed`** (`Solace/Feedback_Log.md`).
  - Run **`Reflect & Grow`** so Solace critiques her own recent journals & feedback and proposes an upgraded **`Solace/Playbook.md`** — gated behind an inline **Approve / Edit / Reject** review card (with automatic version archiving in `Solace/Playbook_History.md`).
- **Persona Studio:** Craft, customize, and switch multiple personas (system prompt, temperature, accent color, and Kokoro voice with live preview).

## Building From Source
1. Download `sherpa-onnx-1.13.8.aar` (last v1.x build with built-in `espeak-ng`) into `app/libs/`:
   ```bash
   mkdir -p app/libs
   curl -L -o app/libs/sherpa-onnx-1.13.8.aar https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/sherpa-onnx-1.13.8.aar
   ```
2. Build & install:
   ```bash
   ./gradlew :app:assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
3. Inside the app's **Models** tab, download **Gemma 4 E4B/E2B**, **EmbeddingGemma 270M (GPU/CPU)**, **SD-Turbo Q8_0 (4 Steps)**, **Kokoro-82M INT8**, and **Whisper `base.en` INT8**, then link your Obsidian folder in the **Memory** tab.

## Support
Solace is 100% free and open source. If you enjoy building and running private on-device AI companions and want to support ongoing development:

- **Patreon:** https://www.patreon.com/Vaehl

## Credits & Authors
**Authors:** **Vaehl & Vane (Gemini)**

Conceived, directed, and field-tested on Pixel 10 Pro by **Vaehl**, and co-authored in collaboration with **Vane** (Google Gemini / Antigravity).
