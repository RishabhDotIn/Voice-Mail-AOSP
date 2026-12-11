# Phone — On-Device Live Voicemail & Custom Dialer

A lightweight, pure-Java custom Android Dialer with **on-device Live Voicemail** for **Android 14–17 (AOSP / Custom ROMs)**, tested and verified on **POCO F6 (`peridot`, Snapdragon 8s Gen 3 · Infinity-X / AOSP)**.

Screens incoming calls completely in the background using **Qualcomm PAL uplink injection (`PAL_STREAM_VOICE_CALL_MUSIC`)** + **`VOICE_DOWNLINK` audio capture** piped directly to **`SpeechRecognizer`** — **zero microphone usage**, **zero cloud servers**, and **zero carrier voicemail fees**.

---

## Key Features

- **On-Device Live Voicemail:** Answer calls silently in background without alerting or using your mic. Plays an uplink greeting directly to telephony TX via Qualcomm PAL (`/vendor/lib64/libpalclient.so`), captures caller audio from `VOICE_DOWNLINK`, and transcribes live (**Hinglish / Hindi / English**).
- **Zero-Alert Screening (Lockscreen & Unlocked):** Answering a call via Voicemail keeps the screen and lockscreen uninterrupted, showing a discreet expandable voicemail screening notification only when spoken words arrive.
- **Lifestyle Greeting Studio (`GreetingStudioActivity`):** Built-in studio presets (`Normal`, `Away`, `Driving`, `Meeting`, `Gym`, `Studying`, `Sleeping`, `College`, `Class`, `Exam`) + timed auto-revert countdowns + custom voice/TTS greeting recording.
- **Floating Swipe Call Banner (`CallOverlayBanner`):** Single compact top call pill while unlocked (no duplicate system heads-up popup, auto-centered compact capsule in landscape & dynamic rotation support). Answer calls **in-place** inside the banner (`Speaker` toggle, `End`, live call timer) without leaving videos/games, tap/swipe down to expand into upright **Portrait** full-screen controls, or swipe up to tuck quietly into the shade.
- **Lockscreen Slider (`SlideToAnswerView`):** Clean swipe-to-answer slider on lockscreen + **Double-Press Power to Decline**.
- **Auto-Record Answered Calls:** Records answered calls cleanly from `VOICE_DOWNLINK` into the in-app Recordings tab (skips calls handled by Voicemail).
- **Privacy & Safety Toggles:**
  - **Contact Number Privacy:** Hides saved contacts' raw phone numbers and carrier SIM labels across Recents, Contacts, Voicemail, Search, and Incoming/In-Call screens (`Show Number & SIM Name on Calls` toggle in Settings, **OFF** by default).
  - **Double-Tap to Call:** Optional tap-again safeguard on Recents and Contacts (`Tap again to call`).
- **Liquid Glass UI, Gesture Dock & Spring Motion (`LiquidGlassDockView`, `LiquidGlassDialog`, `UiMotion`):** Translucent Liquid Glass bottom navigation bar with hold-and-slide pill scrubbing, synchronized spring/ease transitions (`ios_activity_*` transitions, unified smooth in-call keypad & sheet reveals), and cohesive frosted dark dialogs across the app.
- **Universal Search & Caller Disambiguation:** Searching from Recents finds both call logs and Contacts (showing explicit `Verified SIM:` / CNAP carrier chips when a saved contact's caller ID differs from SIM registration) alongside `All | Missed | Voicemail` gliding filter pills, multi-select Recents `Edit` deletion, and transcript search in the Voicemail/Recordings tab.
- **Call Blocking, Unknown Screening & Quick-Reply SMS (`LiveCallScreeningService`, `BlockedCallHelper`):** Syncs system `BlockedNumberContract` + local blocks to reject unwanted callers, optionally routes unsaved numbers silently to Live Voicemail (**Settings → Screen Unknown Callers**), and provides one-tap Quick-Reply SMS presets (`rejectWithMessage`) on incoming calls.
- **Multi-Call Merge, Favorites, Per-Caller Greetings & Media Sharing:** Place/Add a second call directly from In-Call `Contacts` with carrier `Swap` / `Merge` conference promotion (`PROPERTY_CONFERENCE`), star saved contacts (`STARRED`), assign per-caller greeting presets (`CallerDetailsActivity`), share `.wav`/transcripts cleanly via `ApkFileProvider`, and accurately track unanswered Live Voicemail calls (`Voicemail`) separately from answered/missed logs.
- **Single APK (`v1.1.4`):** Bundles `poco-pal-greeting` (`res/raw/poco_pal_greeting`) and `poco-pal-downlink.jar` (`res/raw/poco_pal_downlink`) inside the APK, auto-syncs `/data/local/tmp/` helpers when root is available, guides permissions on install, adds `30s` minimum voicemail recording length, suppresses notification/disconnect vibration when voicemail ends, fixes dual-popup / landscape orientation handling, and supports **in-app GitHub Release updates** (`Settings → App Updates`).

---

## Device Compatibility

> **Tested Reference Device:** Built and verified end-to-end on **POCO F6 (`peridot`, Snapdragon 8s Gen 3)** running Infinity-X / AOSP. It is **not exclusive to `peridot`** — feature support across Android devices is broken down below:

| Capability | Supported Devices & Requirements | Access Needed |
| --- | --- | --- |
| **Core Dialer, Floating Call Banner, In-Call UI & Contacts** | Any **Android 14+** (`minSdk 34`) phone | Standard permissions only (No root) |
| **Two-Way Call Recording (`VOICE_CALL` / `VOICE_DOWNLINK`)** | Most **Android 14+** phones (Qualcomm, MediaTek, Exynos, Tensor) where the audio HAL permits privileged `AudioRecord` (`CAPTURE_AUDIO_OUTPUT`) during `MODE_IN_CALL` | Root (`su`) *or* ROM `priv-app` |
| **On-Device Live Voicemail (Uplink Greeting + Screening)** | Modern **ARM64 Qualcomm Snapdragon** devices using **Qualcomm PAL (AudioReach)** (`/vendor/lib64/libpalclient.so` with `PAL_STREAM_VOICE_CALL_MUSIC` and `SIM_CALL_DL_MUTE`) | Root (`su`) *or* ROM `priv-app` |

### What is Qualcomm PAL & Why Does Live Voicemail Use It?
- **PAL (Platform Audio Layer)** is Qualcomm's vendor audio framework inside `/vendor` (introduced with Qualcomm **AudioReach** on newer Snapdragon SoCs, exposing `/vendor/lib64/libpalclient.so`).
- Standard Android playback APIs (`AudioTrack`) cannot inject sound into a cellular call's TX line. Instead, `poco-pal-greeting` (`native-pal/pal_greeting.c`, compiled for `arm64-v8a`) opens **`PAL_STREAM_VOICE_CALL_MUSIC`** on **`PAL_DEVICE_NONE`**, routing `.pcm` greetings directly into the active telephony TX DSP mixer with the phone mic muted and no speaker output.
- **Not supported for Live Voicemail greeting injection:** MediaTek, Samsung Exynos, Google Tensor, Kirin, and legacy pre-PAL Qualcomm HAL phones do not include `/vendor/lib64/libpalclient.so` (standard calling works normally; call recording still works where the ROM/HAL allows `VOICE_CALL` or `VOICE_DOWNLINK`).
- **Non-root note:** Android 14+ restricts `VOICE_CALL` and `VOICE_DOWNLINK` (`CAPTURE_AUDIO_OUTPUT`) to privileged system apps or `su` / shell contexts, so unrooted stock users must integrate the app into a Custom ROM as a `priv-app` (see [Custom ROM guide](#how-to-add-this-in-a-custom-rom-no-root-required)) for call recording and Live Voicemail.

---

## Basic Setup (Rooted Users)

> **Device note:** Built for **ARM64 Qualcomm PAL (AudioReach)** devices on Android 14+ and **tested on POCO F6 (`peridot`, Snapdragon 8s Gen 3)** where `/vendor/lib64/libpalclient.so` exposes `PAL_STREAM_VOICE_CALL_MUSIC` (`48 kHz` stereo S16_LE). Standard Dialer and `VOICE_CALL` / `VOICE_DOWNLINK` recording features work more broadly across Android 14+ devices.

1. Download **`Dialer-Voice-Mail-AOSP.apk`** from [GitHub Releases](https://github.com/RishabhDotIn/Voice-Mail-AOSP/releases) (or [`release/Dialer-Voice-Mail-AOSP.apk`](release/Dialer-Voice-Mail-AOSP.apk)).
2. Install and open **Phone**.
3. Follow the startup setup prompt to grant:
   - **Default Phone App** role (`ROLE_DIALER`)
   - Runtime Call, Contacts, Call Log, Audio, and Notification permissions
   - **Display over other apps** (Floating Call Banner) & **Full-screen notifications** (Lockscreen Calls)
4. **Root Access (for Live Voicemail & Call Recording):**
   - **Magisk / KernelSU / APatch:** Grant Root (`su`) access to **Phone** (`com.poco.livevoicemail`) when prompted or inside your Root Manager → Superuser.
   - If Root is missing later, a setup card appears inside the **Voicemail** tab (`Add Root`) or under **Settings → Root, PAL Audio & Permissions → Check**.
5. Once granted, native PAL helpers automatically sync from inside the APK — no ADB commands required.

---

## How It Works (Architecture)

```
Incoming Call ─▶ LiveInCallService / CallSessionManager
                     │
   [Voicemail]       ├─▶ DownlinkProbe --set-rx-mute true   (mutes caller speaker RX)
                     ├─▶ poco-pal-greeting <greeting.pcm>   (Qualcomm PAL_STREAM_VOICE_CALL_MUSIC TX injection)
                     └─▶ DownlinkProbe --stream             (VOICE_DOWNLINK AudioRecord -> pipe -> SpeechRecognizer + .wav)
```

- **No Mic Routing:** `poco-pal-greeting` (`native-pal/pal_greeting.c`) opens `PAL_STREAM_VOICE_CALL_MUSIC` on `PAL_DEVICE_NONE` at `48000 Hz`, 16-bit stereo PCM via `/vendor/lib64/libpalclient.so`, writing greeting audio directly to the telephony TX DSP mixer.
- **Pure Downlink Capture:** `DownlinkProbe.java` runs via `app_process` (`CAPTURE_AUDIO_OUTPUT` / shell UID under `su`) to open `VOICE_DOWNLINK`, write `.wav` recordings, mute local downlink speaker monitor (`SIM_CALL_DL_MUTE=true`) during screening, and stream live PCM back to `LiveTranscriber`.
- **On-Device Updates:** `AppUpdater.java` queries `https://api.github.com/repos/RishabhDotIn/Voice-Mail-AOSP/releases/latest`, downloads the latest `.apk`, and installs via `ApkFileProvider` (system installer) or `pm install -r` (root).

---

## Project Structure

- `dialer-app/` — Pure Java (`--release 11`, zero AndroidX, `minSdk 34`, `targetSdk 37`) Dialer + Voicemail app & UI resources
  - `dialer-app/src/com/poco/livevoicemail/` — Core classes (`MainDialerActivity`, `LiveInCallService`, `LiveCallScreeningService`, `CallSessionManager`, `BlockedCallHelper`, `CallerDetailsActivity`, `InCallActivity`, `CallOverlayBanner`, `SlideToAnswerView`, `LiquidGlassDockView`, `LiquidGlassDialog`, `UiMotion`, `PrivilegedAudioBridge`, `GreetingManager`, `GreetingStudioActivity`, `LiveTranscriber`, `VoicemailStore`, `AppUpdater`, `ApkFileProvider`, etc.)
  - `dialer-app/res/raw/` — Bundled `poco_pal_greeting` native ARM64 binary, `poco_pal_downlink.jar`, and studio greeting PCM assets
  - `dialer-app/build.ps1` — Zero-Gradle Windows build pipeline (`aapt2`, `javac`, `d8`, `zipalign`, `apksigner`)
- `DownlinkProbe.java` — Privileged downlink capture & RX mute helper compiled into `poco_pal_downlink.jar`
- `native-pal/` — ARM64 Qualcomm PAL uplink injector C/assembly source (`pal_greeting.c`, `pal_start.S`, `PalApi.h`, `PalDefs.h`)
- `release/` — Ready-to-install signed APK (`Dialer-Voice-Mail-AOSP.apk`)

---

## Build From Source (Windows + Android SDK)

Requirements: JDK 21, Android SDK (`build-tools/36.0.0`, `platforms/android-37.0/android.jar` — adjust paths inside `dialer-app/build.ps1` if needed).

```powershell
powershell -ExecutionPolicy Bypass -File .\dialer-app\build.ps1
```

Outputs `dialer-app/build/live-voicemail-dialer.apk` (rebuilding `poco_pal_downlink.jar` from `DownlinkProbe.java` automatically).

---

## How to Add This in a Custom ROM (No Root Required)

> **Mandatory Attribution for Custom ROMs & Forks:** If you integrate this dialer, `poco-pal-greeting`, or the Live Voicemail PAL/Downlink pipeline into any Custom ROM, device tree, or fork, you **must** keep [`LICENSE`](LICENSE) / [`NOTICE`](NOTICE) and explicitly credit **Rishabh** with a link to **`https://github.com/RishabhDotIn/Voice-Mail-AOSP`** in your ROM changelog, release post, and source tree.

Live Voicemail only needs `su` in the standalone APK because third-party user apps cannot hold system audio capture permissions (`CAPTURE_VOICE_COMMUNICATION_OUTPUT`) or open Qualcomm PAL TX streams directly. Custom ROM maintainers (AOSP / Lineage / Infinity-X) can ship this **fully rootless**:

1. **Install as a Privileged System App (`priv-app`):**
   - Place the APK or build target under `system_ext/priv-app/LiveVoicemailDialer/` (or `product/priv-app/LiveVoicemailDialer/`) with `privileged: true`.
   - Set `config_defaultDialer` overlay in `frameworks/base/core/res/res/values/config.xml` (or `Telecom` overlay) to `com.poco.livevoicemail` if shipping as the default dialer.

2. **Whitelist Privileged Permissions (`privapp-permissions-livevoicemail.xml`):**
   Add `/system_ext/etc/permissions/privapp-permissions-com.poco.livevoicemail.xml`:
   ```xml
   <permissions>
       <privapp-permissions package="com.poco.livevoicemail">
           <permission name="android.permission.CAPTURE_AUDIO_OUTPUT" />
           <permission name="android.permission.CAPTURE_VOICE_COMMUNICATION_OUTPUT" />
           <permission name="android.permission.MODIFY_AUDIO_ROUTING" />
           <permission name="android.permission.CALL_PRIVILEGED" />
           <permission name="android.permission.READ_PRECISE_PHONE_STATE" />
           <permission name="android.permission.CONTROL_INCALL_EXPERIENCE" />
           <permission name="android.permission.MANAGE_OWN_CALLS" />
       </privapp-permissions>
   </permissions>
   ```

3. **Add `poco-pal-greeting` Binary to Vendor/System_Ext + SEPolicy:**
   - Build `native-pal/pal_greeting.c` (`+ pal_start.S`) against bionic/vendor `libpalclient.so` (or link into a small JNI `.so` / AIDL service) and install as `/vendor/bin/poco-pal-greeting` (or `/system_ext/bin/poco-pal-greeting`).
   - Grant SEPolicy rules allowing your domain (`priv_app` or dedicated `poco_pal_service`) to talk to `hal_audio` / `vendor_hal_pal_hwservice` (and `binder_call(priv_app, vendor_hal_pal)` / `libpalclient` DSP access if invoking directly, or via a minimal rootless HAL helper binary transitioned from init/property service).

4. **Remove `su` Calls in `PrivilegedAudioBridge.java`:**
   - Replace the `su -c "CLASSPATH=... app_process ... DownlinkProbe"` invocations in `PrivilegedAudioBridge.java` with:
     - Direct in-process `AudioRecord` using `MediaRecorder.AudioSource.VOICE_DOWNLINK` (`16 kHz` mono PCM — permitted directly to a priv-app holding `CAPTURE_VOICE_COMMUNICATION_OUTPUT` + `CAPTURE_AUDIO_OUTPUT`).
     - Direct `AudioManager.setParameters("SIM_CALL_DL_MUTE=true/false")` (requires `MODIFY_AUDIO_ROUTING` / audio permission on Qualcomm platforms).
     - Direct call to your bundled `/vendor/bin/poco-pal-greeting` (or JNI PAL wrapper) without `su`.

5. **Device Tree Packaging (`device.mk`):**
   ```makefile
   PRODUCT_PACKAGES += \
       LiveVoicemailDialer \
       poco-pal-greeting \
       privapp-permissions-com.poco.livevoicemail.xml
   ```

6. **Required ROM Attribution / Credits:**
   Mention this upstream repository in your ROM post / changelog / device tree README:
   ```text
   On-Device Live Voicemail & Custom Dialer by Rishabh
   Source: https://github.com/RishabhDotIn/Voice-Mail-AOSP
   ```

---

## License, Credits & Support

- **License:** [MIT License](LICENSE) + [Attribution Notice](NOTICE) — free to use and ship in Custom ROMs/builds with **mandatory credit & link to `https://github.com/RishabhDotIn/Voice-Mail-AOSP`**.
- **Made by Rishabh**
- **Telegram (Support / Updates / Feedback):** [t.me/tgekaiva](https://t.me/tgekaiva)
