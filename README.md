# <img src="docs/icon.svg" width="48" align="center" alt="Revolutions app icon: a yoyo on its string, circled by an arrow"> Revolutions

Collects yoyo tutorial videos from YouTube channels in one Android app, with A-B looping and slow-motion so you can drill the hard part of a trick.

See [docs/SPEC.md](docs/SPEC.md) for the spec, data model and phased plan.

## Screenshots

**Library.** Tricks lists every tutorial from your channels, named by trick. By trick groups videos of the same trick across channels. Channels shows each channel as a card; tap one for just its videos.

<p>
  <img src="docs/screenshots/tricks.png" width="200" alt="Tricks tab: tutorial videos, each with its trick name">
  <img src="docs/screenshots/by-trick.png" width="200" alt="By trick: tricks in A to Z order, with the number of videos and channels">
  <img src="docs/screenshots/channels.png" width="200" alt="Channels tab: a grid of channel cards with tutorial and video counts">
  <img src="docs/screenshots/channel.png" width="200" alt="A channel's page, filtered to tutorials only">
</p>

**Revolution mode.** Tap Revolution, set A at the start of the hard part and B at its end, pick a speed, and it loops until you stop it. Save keeps the loop for next time.

<p>
  <img src="docs/screenshots/revolution-set-a.png" width="410" alt="Player with the Set A button">
  <img src="docs/screenshots/revolution-speed.png" width="410" alt="A and B set, choosing a speed from 0.25× to 1×">
</p>
<p>
  <img src="docs/screenshots/revolution-looping.png" width="410" alt="Looping between A and B at 0.5×, with Save and Stop">
</p>

## Install on a phone

See [docs/SIDELOADING.md](docs/SIDELOADING.md): install with [Obtainium](https://github.com/ImranR98/Obtainium) from this repo's Releases (updates in one tap), or download the APK by hand. Every merge to `main` publishes a release.

## Setup (building it yourself)
1. Get a YouTube Data API v3 key (Google Cloud console → enable "YouTube Data API v3" → create an API key).
   Restrict it to Android apps, package `dev.revolutions`, plus your debug SHA-1 (`./gradlew signingReport`).
2. `cp local.properties.example local.properties` and paste the key in.
3. Open in Android Studio and let it sync (it'll download Gradle 9.9.3 + deps; any JDK 17 or newer works, including Studio's bundled JBR). Run, or `./gradlew assembleDebug`.

On first launch nothing is imported: the app opens the channel picker (**Sources**), where you tick the built-in channels you want (`BUILT_IN_CHANNELS` in `data/Repository.kt`) or search for any other channel. The library refreshes on app start and with pull-to-refresh; there's no background sync.

## CI
GitHub Actions (`.github/workflows/android.yml`) builds the debug APK on every push and pull request that changes code (changes to only Markdown files or `docs/` skip it, to save Actions minutes).
- **Releases:** on a push to `main` the workflow also publishes a GitHub Release (`v0.1.<commit count>`) with the signed APK, which Obtainium installs from.
- **Test builds:** a push to any other branch publishes a prerelease (`v0.1.<commit count>-<branch>`) to try on a phone before merging; each branch keeps only its newest, and they're deleted with the branch. See [docs/SIDELOADING.md](docs/SIDELOADING.md#test-builds-from-a-branch).
- **Download the APK:** open the run under the repo's **Actions** tab and grab the `revolutions-debug-apk` artifact at the bottom of the summary page (it's a zip containing `app-debug.apk`). Lint runs too, but doesn't fail the build yet; its report is the `lint-report` artifact.
- **API key:** CI writes `local.properties` from the `YOUTUBE_API_KEY` repository secret. Without it the APK still builds, but with an empty key, so channel sync won't work. Set it once with:
  ```sh
  gh secret set YOUTUBE_API_KEY   # paste the key when prompted
  ```
  Signing: every build uses the same key, your `~/.android/debug.keystore`, so CI APKs install over local ones and match the API key's SHA-1. Give CI a copy once with `base64 -w0 ~/.android/debug.keystore | gh secret set SIGNING_KEYSTORE_B64`. Without that secret, CI signs with a throwaway key. Back the keystore up: if it's lost, the SHA-1 changes and installed copies can't be updated without uninstalling (which deletes saved loops).

## How it works
- **Ingest:** `channels.list` (by @handle, channel id, or search) → uploads playlist → `playlistItems.list`, 50 per page. A channel's first import resumes where it stopped; later refreshes stop at the first known video, so they cost about 1 quota unit per channel. `videos.list` (1 unit per 50 videos) adds duration, livestream details and the video's shape (vertical or horizontal).
- **Screens:** a bottom bar switches between **Tricks** (tutorials from every channel) and **Channels** (a grid of channel cards; tap one for just its videos, long-press for "Remove channel", or tap "Add channels" to add more). Shared styling lives in `ui/Theme.kt` and `ui/Components.kt`. Long-press a video for its options (favorite, change trick, Tricks). On first launch a guided tutorial (`ui/Tutorial.kt`) highlights one control at a time, starting by adding a small channel; it can be skipped, and "Show tutorial" in Settings replays it. Settings (the cog, top right) also has the default loop speed and the theme (System, Light, Dark).
- **Tricks view:** `data/Classifier.kt` keeps tutorials and leaves out livestreams, vlogs, business updates, contest results and similar by title; you can move any video in or out. `data/TrickNamer.kt` groups tutorials by the trick named in their titles, across channels; "Change trick…" and rename/merge fixes are stored locally.
- **Chapters:** timestamps in video descriptions (`1:23 Trapeze`) are parsed into ready-made loop sections.
- **Player:** android-youtube-player 13 (YouTube's own embedded player in a WebView). Every video plays fullscreen in its own orientation. Looping seeks back to A whenever the current time passes B.
- **Overlay hack (breaks YouTube's terms):** YouTube's mobile embed flashes its own controls after every seek, which ruins short loops. `ui/YouTubeOverlayHack.kt` injects CSS to hide them. It's on by default, can be turned off from the player menu ("Hide YouTube overlay"), and is only acceptable because the app is sideloaded for personal use.
- **Data:** Room, in `yoyo.db` on the device only: `channels`, `videos` (including resume position and manual trick), `segments` (chapters and saved loops), and `trick_aliases` (trick renames and merges). Schemas are exported to `app/schemas/`. Descriptions are parsed for chapters at sync time and never stored; list thumbnails use the 320×180 `mqdefault` size. `segments.elementId` is reserved for a future central trick database (#7).

## Player controls
- **Revolution:** a guided loop in three steps: **Set A** at the current time, play on and **Set B**, then pick a speed (0.25×, 0.5×, 0.75× or 1×). Nudge A or B by 0.5 s at any step. While looping, **Frames** pauses and steps one frame at a time (1/30 s; YouTube doesn't report the frame rate) between A and B, wrapping at either end; **A here** and **B here** move the loop's ends to the frame on screen, and **Done** (or play) goes back to looping. **Save** stores the loop with a name; saving a loop you're already practising offers **Update** or **Save as new**.
- **The controls bar** sits over the bottom of the video. Pull it up for the video's saved loops and chapters (tap one to loop it) and the menu; pull it down to hide it. While a loop runs it fades out after 3 s.
- **Tapping the video** shows a centre play/pause button and brings the bar back; a second tap beside the button hides both.
- **Menu:** "Mirror video (left-handed)" and "Hide YouTube overlay".
- **Resume:** videos pick up where you left off ("Start over" to go back to the beginning). The library's "Pick up where you left off" row reopens recent loops at their last speed.
- If YouTube won't play a video in the app, **Open in YouTube** hands it to the YouTube app.
