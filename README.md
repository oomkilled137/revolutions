# <img src="docs/icon.svg" width="48" align="center" alt="Revolutions app icon: a yoyo on its string, circled by an arrow"> Revolutions

Collects yoyo tutorial videos from YouTube channels in one Android app, with A-B looping and slow-motion so you can drill the hard part of a trick.

See [docs/SPEC.md](docs/SPEC.md) for the spec, data model and phased plan.

## Screenshots

<p>
  <img src="docs/screenshots/demo.gif" width="240" alt="Demo: finding the Flick Whip Combo through Elements, then looping part of it with Revolution at a slower speed and saving the loop">
</p>
<p>
  <img src="docs/screenshots/tricks.jpg" width="160" alt="Tricks: tutorial videos from every channel, each with its trick name">
  <img src="docs/screenshots/by-trick.jpg" width="160" alt="Tricks: tricks in A to Z order, with their videos and channels">
  <img src="docs/screenshots/channels.jpg" width="160" alt="Channels: a grid of channel cards">
  <img src="docs/screenshots/player-vertical.jpg" width="160" alt="A vertical video, with play and the Revolution button in the middle">
  <img src="docs/screenshots/more-videos.jpg" width="160" alt="The bar pulled up: saved loops and more videos of the same trick">
  <img src="docs/screenshots/looping-vertical.jpg" width="160" alt="Looping a vertical video, with Stop under play and the A and B panels under the seek bar">
</p>
<p>
  <img src="docs/screenshots/elements.jpg" width="160" alt="Elements: mounts, combos and elements found in the tutorials, with how many tricks include each">
  <img src="docs/screenshots/element-type.jpg" width="160" alt="Picture: its elements and types, with All picture tricks at the top">
  <img src="docs/screenshots/element.jpg" width="160" alt="Tower, inside Picture: Eiffel Tower, Double Tower and Reverse Tower">
  <img src="docs/screenshots/hide-elements.jpg" width="160" alt="Hide tricks with…: whole types, or open one to hide single elements">
</p>
<p>
  <img src="docs/screenshots/player.jpg" width="410" alt="A horizontal video in landscape, with the Revolution button under play">
  <img src="docs/screenshots/revolution-set-b.jpg" width="410" alt="Setting B, with A's time and nudges in the bar">
</p>
<p>
  <img src="docs/screenshots/looping.jpg" width="410" alt="Looping between A and B at 0.5×, with Stop under play and A, B and Save beside the seek bar">
  <img src="docs/screenshots/speed.jpg" width="410" alt="The speed picker, from frame by frame to 1×">
</p>
<p>
  <img src="docs/screenshots/frame-by-frame.jpg" width="410" alt="Paused in frame by frame, with −10 and +10 frame buttons either side of play">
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
- **Screens:** a bottom bar switches between **Tricks** (tutorials from every channel) and **Channels** (a grid of channel cards; tap one for just its videos, long-press for "Remove channel", or tap "Add channels" to add more). Shared styling lives in `ui/Theme.kt` and `ui/Components.kt`. Long-press a video for its options (favorite, change trick, Tricks). On first launch a guided tutorial (`ui/Tutorial.kt`) highlights one control at a time, starting by adding a small channel; the Revolution steps wait for you to use them, the optional player extras just point at the control with a Next button. It can be skipped, and "Show tutorial" in Settings replays it. After an update that changes the tour (`Tutorial.VERSION`), people who finished the old one see a short "what's new" tour once: the player (version 2), and finding a type of element and hiding elements (version 3). The first-run tour includes the element steps too. Settings (the cog, top right) also has the default loop speed, how many frames the frame buttons step, and the theme (System, Light, Dark).
- **Tricks view:** `data/Classifier.kt` keeps tutorials and leaves out livestreams, vlogs, business updates, contest results and similar by title; you can move any video in or out. `data/TrickNamer.kt` groups tutorials by the trick named in their titles, across channels, leaving out credits ("- Paul Kerbel Tutorial"), hashtags and series prefixes, and leaving unnamed combos ("Tech Combo") unmatched unless a player is credited; "Change trick…" and rename/merge fixes are stored locally.
- **Chapters:** timestamps in video descriptions (`1:23 Trapeze`) are parsed into ready-made loop sections.
- **Elements (#13):** `data/Elements.kt` is a built-in list of well-known mounts and elements (trapeze, double or nothing, slack, whip, laceration, hook, stole, stall, hop, fingerspin, grind, branding and more, with plurals and katakana names; suicides are shown as Slackicide, though either word matches). Each tutorial's title, description and chapters are scanned for them on the device, with no model: links, hashtags and gear, music, shop and social lines are skipped, and everyday phrases ("hip hop", "wrap up") don't count. New imports are scanned for free from the description they already fetch. Tutorials stored earlier, or before the list last changed (`Elements.VERSION`), are scanned once more at sync, re-fetching descriptions at 1 unit per 50. Only the matches are kept. Elements are grouped into types: Hook is a type, and Beefhook, Tension Hook and Hidemasa Hook are its elements (Triangle holds GT, Reverse GT, Brent Stole, Ninja Vanish and so on). The most specific name wins, and a title that names only the type ("Hook") is labelled with the type. The **Elements** view in Tricks has three sections: Mounts, Combos (Tech; Rail, also called Godspeed) and Elements. Types can hold types: Picture holds Tower (Eiffel Tower, Double Tower…), Star, Ladder and Rock the Baby. Each lists the types and the elements without one, and each has a page of the tricks that include it; a type's page lists its elements to drill into, with "All hook tricks" above them and "Other hook tricks" (named only as the type) below. A trick's page shows its elements as chips. In the player's pulled-up sheet, a chapter that names an element becomes a chip that jumps there. **Hide elements** (beside Favorites, and on channel pages) leaves out every trick and video that includes the ones you pick: a whole type, or open it to pick single elements. Transcripts would find far more, but YouTube doesn't let apps read other people's captions; that's waiting on a server (#8).
- **Player:** android-youtube-player 13 (YouTube's own embedded player in a WebView). Every video plays fullscreen in its own orientation. Looping seeks back to A whenever the current time passes B.
- **Overlay hack (breaks YouTube's terms):** YouTube's mobile embed flashes its own controls after every seek, which ruins short loops. `ui/YouTubeOverlayHack.kt` injects CSS to hide them. It's on by default, can be turned off from the player menu ("Hide YouTube overlay"), and is only acceptable because the app is sideloaded for personal use.
- **Data:** Room, in `yoyo.db` on the device only: `channels`, `videos` (including resume position and manual trick), `segments` (chapters and saved loops), `trick_aliases` (trick renames and merges), and `video_elements` (the elements each video names, with chapter times). Schemas are exported to `app/schemas/`. Descriptions are parsed for chapters at sync time and never stored; list thumbnails use the 320×180 `mqdefault` size. `segments.elementId` is reserved for a future central trick database (#7).

## Player controls
- **Revolution:** the button under the centre play button (with the app's yoyo icon) starts a guided loop, and becomes each step's button in the same spot: **Set A** at the current time, play on and **Set B**, then **Stop** while it loops, with **Cancel** or **Back** to its right. Then the speed: the default from Settings starts the loop straight away; with "Ask each time" the video pauses on A and the speed picker opens (closing it without picking cancels Revolution). While setting up, nothing hides, and the bar stays for seeking. A's panel (and B's) nudge either end by 0.5 s. While looping, **Save** (an icon) sits beside the seek bar, and under it A and B each have their own panel centred in their half of the bar. **Save** stores the loop with a name; saving a loop you're already practising offers **Update** or **Save as new**.
- **Speed:** the speed button in the screen's top right corner (e.g. "0.5×", shown whenever the controls are) opens a picker: **Frame by frame**, 0.25×, 0.5×, 0.75× or 1×. It's always there, looping or not. Stopping (or cancelling) Revolution puts back the speed from before it started, even if it was changed while looping.
- **Frame by frame** is the slowest speed. YouTube stays paused and the app moves it one frame (1/30 s; YouTube doesn't report the frame rate) each second while "playing". In a loop, going past B goes back to A.
- **Frame buttons:** whenever the video is paused, "−10 frames" and "+10 frames" sit either side of the centre play/pause button. Settings sets the step (1, 5, 10, 15 or 30 frames).
- **Double tap** the left or right half of the video to skip back or forward 5 s; "+5 s" fades in the middle of the screen, and quick repeats add up.
- **Rotation:** a video opens in its own shape's orientation; turn the phone and the player follows it (a horizontal video in portrait, or a vertical one in landscape), as long as auto-rotate is on. The rotation button beside speed locks the screen as it is (lit while locked; remembered across videos).
- **The controls bar** sits over the bottom of the video. Pull it up for the video's saved loops and chapters (tap one to loop it), the other videos of the same trick from every channel (tap one to watch it instead; Back still goes to the list), and the menu; the phone's navigation buttons come up with it and go again when it's pulled down. Pull it down to hide it. It holds the seek bar and time (and the loop's panels during Revolution); play/pause and the frame buttons are in the centre of the video, or in the bar when "Hide YouTube overlay" is off. While the video plays, everything on the video hides together 5 s after the last touch, like a normal video player; a tap brings it back. Nothing hides while paused, or while setting A, B or the speed.
- **Tapping the video** brings the controls back: the bar, play/pause in the middle of the screen (with Revolution under it), back in the top left corner and speed in the top right. A second tap beside them hides them all.
- **Menu:** "Mirror video (left-handed)" and "Hide YouTube overlay".
- **Resume:** videos pick up where you left off ("Start over" to go back to the beginning). The library's "Pick up where you left off" row reopens recent loops at their last speed.
- If YouTube won't play a video in the app, **Open in YouTube** hands it to the YouTube app.
