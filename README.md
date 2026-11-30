# Unix Engineer — Android control shell (v0.1)

Native Device-Owner kiosk for the Unix Stitch Machine after-sales field-service system.

## What this build does
- **Device Owner kiosk** — locks the phone to this app (true kiosk, not screen-pinning).
- **3-app allowlist** — Unix Engineer + WhatsApp + Phone/Dialer only.
- **SIM-lock** — remembers the Unix SIM's ICCID on first run; blocks the device if the SIM is swapped.
- **Forces location ON** and auto-grants the location + phone permissions.
- Loads the **Service Desk web UI** (the engineer flow) in a full-screen WebView.

Set the server address in `app/src/main/res/values/strings.xml` (`server_url`).

## How it's built
GitHub Actions compiles the APK in the cloud (`.github/workflows/build.yml`). No local Android toolchain needed — download the `unix-engineer-apk` artifact from the Actions run.

## Install on the phone (from a laptop with `adb`)
1. `adb install -r app-debug.apk`
2. Make it Device Owner (phone must have **no accounts** added):
   `adb shell dpm set-device-owner com.unix.engineer/.AdminReceiver`
3. Open the app. First launch as owner enrolls the current SIM as the Unix SIM.

Dev escape from kiosk during testing: press **Volume-Down 5 times**.

## Roadmap (next builds)
Conveyance/route replay, before/after video bound to barcode, face + geo checkpoints at Accept/Arrival, on-site barcode re-scan match, warranty guardrail, on-prem sync.
