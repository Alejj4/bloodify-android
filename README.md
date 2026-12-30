# Bloodify for Android

**Bloodify for Android** is a native **Android (ARM64)** port of [**Bloodify**](https://github.com/awesamarth/bloodify) by [**Awesamarth**](https://github.com/awesamarth) — an unofficial, ultra-lightweight Spotify & local music player powered by a real [**Blood**](https://github.com/anomalyco/blood) (`0.0.25`) native ARM64 core (`libbloodify_core.so`), low-latency **AAudio**, **OpenGL ES 3.00** GPU visualizers, and **Jetpack Compose**.

> **Credits & Upstream:** All original design, Blood audio/DSP engines (`vorbis`, `sound/eq`, `visuals`, `librespot`), and the five built-in WGSL visualizers (`Melt`, `Tunnel`, `Light show`, `Blocks`, `Minimal`) were created by [**Awesamarth**](https://github.com/awesamarth) in [**awesamarth/bloodify**](https://github.com/awesamarth/bloodify). This repository is an unofficial Android fork.
> Also see our companion Windows x64 port: [**Alejj4/bloodify-win**](https://github.com/Alejj4/bloodify-win).

---

## Architecture

| Subsystem | Original macOS Bloodify | Bloodify for Android (ARM64) |
|---|---|---|
| **Core Engine** | Blood (`macos-arm64`) | **Blood `0.0.25` (`--target android-arm64 --emit cdylib` -> `libbloodify_core.so`, ~2.2 MB)** |
| **Ogg Vorbis 320 kbps** | Pure-Blood `vorbis` | **Pure-Blood `vorbis` running inside `libbloodify_core.so`** |
| **10-Band EQ + Limiter** | Pure-Blood `sound/eq` | **Pure-Blood `sound/eq` (`@repr(C)`), lock-free in-place on the AAudio real-time thread** |
| **Audio Analysis (`Ear`)** | Pure-Blood `visuals` | **Pure-Blood `visuals.Ear` (FFT, beat, kick/snare/hat, drop, part detection)** |
| **GPU Visualizers** | WGSL → Metal (`RGBA16F`) | **WGSL → GLSL ES 3.00 (`Visual.glsl_es3()`) on OpenGL ES 3.00 ping-pong `RGBA16F` + mipmaps** |
| **Spotify Engine** | Pure-Blood `librespot` + `mac.m` | **Pure-Blood `librespot` + `android.c` (OkHttp JNI bridge, POSIX LRU cache, Spotify Connect)** |
| **Audio Output** | CoreAudio | **Android AAudio (low-latency 44.1 kHz stereo float)** |
| **Local Music** | CoreAudio ExtAudioFile | **Android `MediaStore` (`On This Phone`) + `MediaCodec` -> 44.1 kHz Blood EQ + AAudio** |
| **UI & Controls** | Blood `pkg/ui` | **Jetpack Compose + Material 3 (exact Bloodify dark crimson palette, Instrument Serif + Geist, Vein scrubber, Foreground MediaPlayback service)** |

## Features

- **Exact Bloodify aesthetic**: `#0A0708` background, `#171213` surfaces, `#E0122F` / `#FF3550` blood accent, Instrument Serif titles, Geist body typography, crimson **Vein** progress bar, and the original blood-drop adaptive icon.
- **All 5 official GPU visualizers** (`Melt`, `Tunnel`, `Light show`, `Blocks`, `Minimal`) compiled from WGSL to GLSL ES 3.00 in Blood with dynamic cover-art color extraction (`cover_tokens`), per-visualizer live sliders, and floating synced lyrics.
- **Interactive 10-band Blood Equalizer**: drag any band directly on the logarithmic frequency-response curve computed by `sound.Curve.response_db`, with preamp and all 12 official Bloodify presets (`Flat`, `Bass`, `Less bass`, `Vocal`, `Treble`, `Loud`, `Rock`, `Electronic`, `Acoustic`, `Classical`, `Podcast`, `Night`).
- **On This Phone (Offline)**: scans your phone's local music (`MP3`, `FLAC`, `M4A`, `WAV`, `OGG`, `OPUS`) via `MediaStore` and plays immediately through Blood EQ, AAudio, and all 5 GPU visualizers with zero login required.
- **Spotify + Standalone Widevine Engine (No Spotify App Needed)**: signs in via Chrome Custom Tabs PKCE (`127.0.0.1:8898`), browses Home, Library, Playlists, Liked Songs, Albums, Artists, Search, and Synced Lyrics, and streams 320 kbps Ogg Vorbis natively via Blood `librespot`. On accounts where Spotify restricts direct `librespot` keys (`code 1`), connect your **Spotify Developer App Client ID** once under **Settings → Standalone Audio Engine** (with Web API + Web Playback SDK enabled and Redirect URI `http://127.0.0.1:8989/login` or `http://127.0.0.1:8888/callback`) to play Spotify Premium directly inside Bloodify via its embedded **Widevine DRM Web Playback SDK** engine — with zero need to install or open the official Spotify app. External **Spotify Connect** devices are also supported.

## Download & Install (APK)

1. Download the latest **`Bloodify-*-android-arm64.apk`** from [**Releases**](https://github.com/Alejj4/bloodify-android/releases/latest).
2. Open the APK on your Android phone (Android 9+ ARM64, e.g. Samsung Galaxy S24 Ultra) and allow installing unknown apps if prompted.
3. Launch **Bloodify** — play your local phone music immediately in **On This Phone**, or sign in with Spotify under **Settings**.

## Building from Source

### Requirements
- **Blood `0.0.25`** (`blood` CLI)
- **JDK 21** (or 17)
- **Android SDK (API 35)**, **Android NDK r29** (`29.0.14206865`), and **CMake 3.22.1**
- An **ARM64 (`arm64-v8a`)** Android device running **Android 9 (API 28)** or newer (tested for Samsung Galaxy S24 Ultra / Android 14–16).

### Build Command (Windows PowerShell)
```powershell
.\build-android.ps1 -Variant debug
```

Output APK:
`android/app/build/outputs/apk/debug/app-debug.apk`

## License & Notices

Inherits the upstream license and notices of [awesamarth/bloodify](https://github.com/awesamarth/bloodify). Fonts (Geist and Instrument Serif) are bundled under the SIL Open Font License (`app/bloodify/fonts/`). Unofficial client — not affiliated with Spotify AB.
