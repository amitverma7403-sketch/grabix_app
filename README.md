# Grabix app

One Android app that is two things at once:

- **On top:** the Grabix website (`grabix.dealdecoderz.in`), locked so the app opens only Grabix. Payment pages open inside the app and then hand off to Flipkart or the bank.
- **In the background:** a NodeMax node. The phone joins by itself (no sign-in) and shares its connection with your NodeMax server, with the "running" notice Android requires.

The app shows the live website, so a change on the Grabix server needs **no new APK**. A new APK is only for changes in this repo.

The sharing notice is as quiet as Android allows (no sound, sits at the bottom). On Android 13+ you can swipe it away and it stays away. Tap it to see the node's status or to press Disconnect. After Disconnect it stays off until you press Connect there.

So installing this one app is the same as installing Grabix and NodeMax together.

## Download

The APK is built here on every push to `main` and published under **Releases** as `Grabix.apk`.
Open it on the phone, allow install from this source, and open **Grabix**.

## Build

GitHub Actions builds and signs it (`.github/workflows/build.yml`). For a stable signing key that can update older installs, set repo **Secrets**: `KS_B64` (base64 of your `.jks`) and `KS_PASS`. Without them each build uses a throwaway key.

Addresses, set in the build:
- `GRABIX_URL` — the website the app shows. Default `https://grabix.dealdecoderz.in`.
- `NM_SERVER` — the NodeMax server the node joins. Default `https://nodemax.dealdecoderz.in`.

## Payment alerts on the phone

When a payment page is ready, Grabix sends that person's phone a push. It travels:
Grabix server → NodeMax server (`/internal/grabix_push`) → Firebase → this phone.
Fill the Firebase keys in `/opt/nodemax/server/.env` to switch it on; until then alerts still come by Telegram.

## Files

The project is kept flat; the workflow arranges it into a normal Gradle layout before building.

| File | Role |
|---|---|
| `WebActivity.java` | The main screen: the locked Grabix web view |
| `PaymentActivity.java` | Opens the payment page and any off-Grabix link, inside the app |
| `NodeBoot.java` | Joins and connects the node by itself, no sign-in |
| `NodeService.java`, `Link.java`, `KeepAlive.java` | The background node (unchanged from NodeMax) |
| `Push.java`, `PushService.java` | Firebase push: receive and show |
| `MainActivity.java` | The old node status screen; kept, but not the app's start screen |
| `Updater.java`, `UpdateReceiver.java` | Self-update (off in this app; update by installing the new APK) |

Based on the NodeMax phone app. The Java package stays `com.nodemax.app`; the installed app id is `com.grabix.app`.

## Tests

Push to a branch called `test/anything`: `ci/drive.py` runs the app on Android 11, 14 and 15 emulators with a fake website and a fake NodeMax server.
