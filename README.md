# MiniStage (VirtualDisplay + Shizuku Prototype)

Minimal root-free Android prototype that runs **3+ apps simultaneously** in draggable, resizable mini-windows using **Shizuku `UserService` + `VirtualDisplay` + Jetpack Compose** — bypassing OEM freeform and RAM-gated multitasking limits (such as OriginOS's 12 GB Workbench gate).

## How it works
1. `DisplayDaemonService` runs inside Shizuku's `UID 2000` (shell) process via `Shizuku.bindUserService()`.
2. Each mini-window creates its own `VirtualDisplay` bound to a `TextureView`'s `SurfaceTexture`.
3. Apps launch **fullscreen inside that `VirtualDisplay`** via `am start --display <id> --windowingMode 1`.
4. Touch and Back-key events are mapped from the Compose card to the target `displayId` and injected via `InputManagerGlobal.injectInputEvent`.
5. Dragging a window only updates Compose `offset` — it never calls `VirtualDisplay.resize()` per frame.

## Pre-configured quick-launch dock
- **Chrome** (`com.android.chrome/com.google.android.apps.chrome.Main`)
- **NagramX / Telegram** (`fork.risin42.nagramx/org.telegram.messenger.AquaIcon`)
- **X** (`com.twitter.android/.StartActivity`)
- **`+ App`** picker for any other installed app

## Layout presets
- **Cascade** — overlapping floating stack
- **2×2 Grid** — tiled grid
- **Side by Side** — vertical columns
- **Stage Rail** — Stage Manager style (main window + left rail)

## Building
- **Android Studio:** Open this folder, sync Gradle, and run on your phone with Shizuku active.
- **GitHub Actions:** Push to `main` and download `ministage-debug-apk` from the workflow artifacts (`.github/workflows/build.yml`).
