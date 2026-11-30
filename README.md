# Saath · साथ

Help family with their Android phone from anywhere. Your parent shares a one-time code, taps **Allow**, and you can see and control their screen from your own phone.

Available in English and Hindi. There's a switch at the top of the app.

## How a session works

1. **Parent's phone:** tap **Get help**. A 6-digit code appears.
2. They read the code to you on a call.
3. **Your phone:** type the code under *Helping someone?* and tap **Connect**.
4. **Parent's phone:** tap **Allow**, then **Start now** on Android's screen-sharing prompt.
5. Their screen fills yours. Tap and swipe on it like your own phone. Your phone's **Back** gesture/button presses Back on theirs. Swipe up from the bottom of their picture for Home.
6. To end it: tap the red bar (in their picture), or leave the screen on your phone (go Home or switch apps). The parent can tap the red bar or **Stop** in the notification. A session also ends after 15 minutes with no input.

## Safety

- Every session needs a **new code** and **two approvals** on the parent's phone: the app's Allow and Android's own screen-share prompt.
- Each code works **once** and expires after **10 minutes**.
- 5 wrong codes from one device lock it out for 10 minutes.
- While connected, a **red bar** and a **notification** stay on the parent's phone, and one tap stops everything. Either of you can tap the red bar.
- Video and taps go **directly between the two phones**, encrypted by WebRTC. The server only connects the two phones and never sees the screen.
- The app never gets background or always-on access.
- Banking apps and password fields show up black. That's Android's protection and the app can't get around it.

## First-time setup on the parent's phone

Do this once, ideally on a video call:

1. Install `Saath.apk`. Send it as a document on WhatsApp/Drive, tap it, then **Install**. Allow "Install unknown apps" if asked.
2. Open Saath and tap **Get help**. The app opens a setup guide.
3. **Open settings** → find **Saath** → turn it **ON**.
4. If it's greyed out or says *Restricted setting*: go to **App info** → **⋮** (top right) → **Allow restricted settings**, then repeat step 3.

## Project layout

```
server/    Node signaling server (pairs phones by code, relays connection setup)
android/   Kotlin app (one app, two modes: Get help / Give help)
render.yaml  Render deploy config for the server
```

Main Android files (`android/app/src/main/java/com/remotehelp/`):

| File | What it does |
|---|---|
| `MainActivity.kt` | Home screen, code display, Allow prompt, language switch |
| `ViewerActivity.kt` | Your screen: shows their phone full-screen, sends taps and Back |
| `HostService.kt` | Parent side: screen capture → WebRTC, idle timeout, Stop |
| `ControlService.kt` | Parent side: turns your taps into real taps (accessibility service), red Stop bar |
| `Signaling.kt` | Server connection. **`SERVER_URL` is set here** |
| `Rtc.kt` | WebRTC setup. **STUN/TURN servers are set here** |

All text is in `res/values/strings.xml` (English) and `res/values-hi/strings.xml` (Hindi).

## Run the server locally

```sh
cd server
npm install
npm test     # prints "ok"
npm start    # listens on :8080
```

For local testing, set `SERVER_URL` in `Signaling.kt` to `ws://<your-mac-ip>:8080` (`ipconfig getifaddr en0`). Use `ws://10.0.2.2:8080` for the Android emulator.

## Build the app

Open the `android/` folder in Android Studio and press ▶ Run, or from the terminal:

```sh
cd android
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug
# APK: android/app/build/outputs/apk/debug/app-debug.apk
```

The app is installed from the APK file, not from the Play Store: Google doesn't allow apps that control the phone through accessibility.

## Deploy the server (Render)

1. https://dashboard.render.com/blueprint/new → connect this GitHub repo → **Apply**.
2. Copy the service URL (e.g. `https://saath-signaling.onrender.com`).
3. In `Signaling.kt`, set `SERVER_URL = "wss://saath-signaling.onrender.com"`, using **wss**, not https.
4. Remove `android:usesCleartextTraffic="true"` from `AndroidManifest.xml`.
5. Rebuild the APK and install it on both phones.

On the free plan the server sleeps after 15 minutes with no use, so the first connection afterwards can take about 50 seconds.

## Mobile data (TURN)

The app first tries to connect the two phones directly. When both phones are on mobile data, that often fails. Add a TURN relay in `Rtc.kt` (free tiers: metered.ca, Cloudflare Calls) on the commented `turn:` line.

## Known limits

- Taps and swipes are sent when your finger lifts, so dragging isn't shown live.
- If the parent rotates their phone mid-session, the picture gets squashed.
- No audio. Talk on a normal phone call.
- Android only. iPhones don't allow remote control.
