# ScreenBridge

Mirror and control your Android phone (built for the Galaxy S23+ on Android 16 / One UI 8.5) from Safari on an iPad, entirely over the phone's own Wi-Fi hotspot. No PC, no cloud and no mobile data.

```
Phone (APK)                                   iPad (Safari)
 MediaProjection → GPU texture                 http://<hotspot-ip>:8080/?k=<code>
   → hardware H.264 (WebRTC)  ── video ──▶     <video> (low-latency WebRTC)
   → JPEG fallback (WebSocket) ─ video ──▶     <img>   (compatibility mode)
 Embedded HTTP + WebSocket server ◀─ touch/keys/signalling ─ web app
 AccessibilityService → taps, swipes, Back/Home/Recents, typing
```

## Build the APK

The Android SDK isn't needed on your machine if you use GitHub:

1. Create a new (private) GitHub repository and push this folder to it.
2. The included workflow (`.github/workflows/build-apk.yml`) builds automatically. Open the **Actions** tab, open the latest run, and download **ScreenBridge-apk** → `ScreenBridge.apk`.

Or with Android Studio (Ladybug or newer): *Open* this folder, wait for sync, then *Build → Build APK(s)*. Or from the command line with the Android SDK installed: `./gradlew assembleRelease` → `app/build/outputs/apk/release/app-release.apk`.

The release APK is signed with the debug key so it installs directly. It is arm64-only (S23+).

## Install and first-time setup (on the phone)

1. Copy the APK to the phone and open it. Allow "Install unknown apps" for your file manager or browser.
2. Open ScreenBridge → **Turn on remote control** → *Open Accessibility* → Installed apps → **ScreenBridge remote control** → On.
   - Android 13+ blocks this for sideloaded apps ("Restricted setting"). Fix: *Open App info* → ⋮ (top right) → **Allow restricted settings**, then try again.
3. Recommended: Settings → *Permissions* → **Battery: unrestricted** → Fix. This stops One UI from killing the stream.

## Every time

1. Turn on Mobile Hotspot. Connect the iPad to it.
2. In ScreenBridge, tap **Start streaming**, then **Start** in Android's prompt.
3. On the iPad, scan the QR code with the Camera (or type the URL into Safari).
4. Tip: in Safari, Share → **Add to Home Screen** gives a full-screen app.

## What works, and how

| Feature | How | Needs |
|---|---|---|
| Screen capture | MediaProjection + VirtualDisplay → SurfaceTexture (zero-copy) | Consent prompt each start (Android 14+ rule) |
| Video | WebRTC, hardware H.264 (Snapdragon `c2.qti` encoder); VP8 selectable | Nothing |
| Fallback video | JPEG over WebSocket, automatic if WebRTC doesn't connect in 7 s | Nothing |
| Tap, long-press, drag, swipe | `dispatchGesture` with continued strokes (finger stays down) | Accessibility service |
| Back / Home / Recents, notifications, quick settings, volume, screenshot | `performGlobalAction`, AudioManager | Accessibility service |
| Keyboard (iPad on-screen or hardware) | Android 13+ accessibility InputMethod (`commitText`, key events, editor actions) | Accessibility service |
| Trackpad/mouse scroll | wheel → short swipe | Accessibility service |
| Keep phone screen on | invisible 1×1 accessibility overlay with `FLAG_KEEP_SCREEN_ON` | Accessibility service |
| Force portrait/landscape | system auto-rotate setting | "Modify system settings" |
| Hotspot detection | network-interface scan (`swlan0`, `ap0`, `wlan1`…), Wi-Fi client excluded | Nothing (manual "It's on" fallback) |
| Viewer count | connected browser sessions | — |
| Access code | 6-digit code embedded in the QR/link | — |

### Honest limitations
- **Android needs your consent every time** you start sharing (Android 14+ requirement). The app requests "entire screen", so the single-app option isn't offered.
- **Locking the phone ends sharing.** Android stops MediaProjection when the screen locks. The app shows a message and the iPad page reconnects once you tap Start again. "Keep phone screen on" (default) prevents auto-lock while streaming.
- **Secure screens are black.** Banking apps, DRM video, and Android's own password and PIN fields (FLAG_SECURE) can't be captured. This is an Android rule.
- **Remote control requires the accessibility service.** MediaProjection alone cannot inject input. There's no root and no ADB, so multi-finger gestures (pinch) aren't supported. Single-finger everything works.
- **Hotspot-connected devices can't be listed.** Android doesn't expose that to apps, so the app counts browsers that opened the page instead.
- **The iPad may auto-lock.** Safari can't hold a screen wake lock on a plain-HTTP local page. Set iPad Auto-Lock to a longer time, or use the home-screen app.
- **Audio isn't streamed.** It wasn't requested, and capturing other apps' audio needs a separate consent and only works for apps that allow it.

## Quality settings: phone vs iPad
Every quality setting in the phone app (resolution, frame rate, maximum data rate, smooth vs sharp, rotation) is either a fixed value or **Let iPad choose** (the default). Fixed values are locked on the iPad and show "Set on phone". The iPad's choices apply live, without restarting the stream.

Frame rate: the stream runs at up to 60 fps. Android only produces a new frame when something on screen changes, so a still screen shows a low number. Compatible (JPEG) mode is capped at 30 fps.

## Notes for developers
- `stream/StreamEngine.kt` sets two WebRTC field trials. Without them, libwebrtc on Android **ignores the hotspot interface**, because it isn't an Android `Network`. It can also bind hotspot sockets to Wi-Fi, because "wlan0" is a substring of "swlan0".
- ICE uses host candidates only (no STUN/TURN). Candidates are filtered to the LAN interface the iPad connected on. Mobile-data and VPN adapters are ignored.
- The server (`server/`) is a small dependency-free HTTP/1.1 + RFC 6455 WebSocket implementation. The web app lives in `app/src/main/assets/web/`.
