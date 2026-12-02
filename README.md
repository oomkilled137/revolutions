# Revolutions

Collects yoyo tutorial videos from YouTube channels in one Android app, with A-B looping and slow-motion so you can drill the hard part of a trick.

See [docs/SPEC.md](docs/SPEC.md) for the spec, data model and phased plan.

## Setup
1. Get a YouTube Data API v3 key (Google Cloud console → enable "YouTube Data API v3" → create an API key).
   Restrict it to Android apps, package `dev.revolutions`, plus your debug SHA-1 (`./gradlew signingReport`).
2. `cp local.properties.example local.properties` and paste the key in.
3. Open in Android Studio and let it sync (it'll download Gradle 9.9.3 + deps; any JDK 17 or newer works, including Studio's bundled JBR). Run, or `./gradlew assembleDebug`.

On first launch the app pulls the seed channels in `data/Repository.kt` (`SEED_CHANNELS`).

## CI
GitHub Actions (`.github/workflows/android.yml`) builds the debug APK on every push and pull request.
- **Download the APK:** open the run under the repo's **Actions** tab and grab the `revolutions-debug-apk` artifact at the bottom of the summary page (it's a zip containing `app-debug.apk`). Lint runs too, but doesn't fail the build yet; its report is the `lint-report` artifact.
- **API key:** CI writes `local.properties` from the `YOUTUBE_API_KEY` repository secret. Without it the APK still builds, but with an empty key, so channel sync won't work. Set it once with:
  ```sh
  gh secret set YOUTUBE_API_KEY   # paste the key when prompted
  ```
  Signing: every build uses the same key, your `~/.android/debug.keystore`, so CI APKs install over local ones and match the API key's SHA-1. Give CI a copy once with `base64 -w0 ~/.android/debug.keystore | gh secret set SIGNING_KEYSTORE_B64`. Without that secret, CI signs with a throwaway key. Back the keystore up: if it's lost, the SHA-1 changes and installed copies can't be updated without uninstalling (which deletes saved loops).

## How it works
- **Ingest:** `channels.list` (by @handle / id / search fallback) → uploads playlist → `playlistItems.list`, 50 per page.
  Refresh stops at the first known video, so it's about 1 quota unit per channel.
- **Chapters:** timestamps in video descriptions (`1:23 Trapeze`) are parsed into ready-made loop sections.
- **Player:** android-youtube-player 13 (wraps YouTube's own embedded player, which keeps it within YouTube's terms of service).
  Loop = seek back to A whenever current time ≥ B.
- **Data:** Room — `channels`, `videos`, `segments`. Descriptions are parsed for chapters at sync time and never stored; list thumbnails use the 320×180 `mqdefault` size. `segments.elementId` is reserved for linking to the trick-graph DB.

## Player controls
- **A / B** mark loop points at the current time; tapping B enables looping.
- **− / +** nudge A or B by 0.5 s.
- **0.25× / 0.5× / 1×** playback speed.
- **Save** stores the loop with a label; tap any section to loop it.
