# Installing Revolutions on your phone

Revolutions isn't on the Play Store. You install it from this repo's [Releases page](https://github.com/oomkilled137/revolutions/releases), which gets a new APK every time a change lands on `main`. Android calls this sideloading.

There are two ways:

- **With Obtainium (recommended):** an app that installs Revolutions and tells you when an update is out. Set up once, then updating takes one tap.
- **By hand:** download the APK and install it yourself, either on the phone or from a computer. Repeat it for each update.

Either way you need Android 8.0 or newer.

## Option 1: Obtainium

[Obtainium](https://github.com/ImranR98/Obtainium) installs apps straight from their GitHub releases and checks for new ones.

1. **Install Obtainium.** On your phone, open [Obtainium's releases](https://github.com/ImranR98/Obtainium/releases), download the APK from the latest release (if there are several, the one with `arm64-v8a` in its name suits almost every recent phone), open it, and install it. If Android asks, allow your browser to install unknown apps (see [Allowing installs](#allowing-installs)).
2. **Add Revolutions.** Open Obtainium, go to **Add App**, and paste this into the source URL field:

   ```
   https://github.com/oomkilled137/revolutions
   ```

   Leave the other options as they are and tap **Add**.
3. **Install it.** Tap **Install** on the Revolutions page. The first time, Android asks whether Obtainium may install apps: allow it, go back, and tap **Install** again.
4. **Updates.** Obtainium checks in the background and shows a notification when a new release is out. Open Obtainium and tap **Update**. To check straight away, pull down on Obtainium's app list.

Obtainium may show a "rate limit" error if it checks GitHub a lot (it's mostly a problem with dozens of GitHub apps). Its wiki explains how to add a free GitHub token in Obtainium's settings to lift the limit: see [App Sources](https://wiki.obtainium.imranr.dev/sources).

## Option 2: By hand

### On the phone

1. Open the [latest release](https://github.com/oomkilled137/revolutions/releases/latest) in the phone's browser.
2. Under **Assets**, tap `revolutions-0.1.<number>.apk` to download it.
3. Open the download (from the browser's downloads or the Files app) and tap **Install**. If Android asks, allow the browser or Files app to install unknown apps (see [Allowing installs](#allowing-installs)).

To update, do the same with the newer release. It installs over the old one and keeps your library and saved loops.

### From a computer with adb

If you have Android's platform tools and USB debugging turned on:

```sh
adb install -r revolutions-0.1.<number>.apk
```

`-r` replaces the installed version and keeps its data.

## Allowing installs

Android blocks installs from anywhere but the Play Store until you allow it per app. When it asks, tap **Settings**, turn on **Allow from this source**, and go back. To find it later: **Settings → Apps → Special app access → Install unknown apps** (Samsung: **Settings → Apps → ⋮ → Special access → Install unknown apps**), then pick the app doing the installing (Obtainium, Chrome, Files).

Google Play Protect may warn that the app is from an unknown developer or offer to scan it. That's expected for apps outside the Play Store: choose **Install anyway** (sometimes under **More details**).

## Things to know

- **Your data stays on your phone.** Updates keep it. Uninstalling Revolutions deletes your channels, favorites and saved loops.
- **"App not installed" or a package conflict** means the installed copy was signed with a different key, e.g. a build made on another computer. Every release is signed with the same key, so this only happens with builds from elsewhere. Uninstall the old copy first (this deletes its data), then install the release.
- **"Can't downgrade"** means the installed copy is newer than the APK you're installing. Install the latest release instead.
- **Sync stops for the day ("quota exceeded").** Everyone's copy shares one YouTube API key, which allows 10,000 units a day. Adding a channel by searching for its name costs 100 units; pasting its link or @handle costs 1. Sync works again after the daily reset (midnight Pacific time).
- **First launch:** a short tutorial adds a small channel and shows you around. You can skip it, and replay it later from Settings (the cog, top right).

## For maintainers: how releases are made

`.github/workflows/android.yml` builds the APK on every push and pull request that changes more than docs (changes to only Markdown files or `docs/` don't run it). On a push to `main` its **release** job also publishes a GitHub Release:

- The version is `0.1.<commit count>` (see `app/build.gradle.kts`), so each release is newer than the last. Android needs a higher `versionCode` to update, and Obtainium compares the release tag (`v0.1.<count>`) with the installed version.
- The APK is signed with the shared key from the `SIGNING_KEYSTORE_B64` secret, so every release installs over the previous one.
- The YouTube API key comes from the `YOUTUBE_API_KEY` secret and is built into the APK. It's restricted to the YouTube Data API v3. Moving it to a small server so it isn't in the APK is planned ([#8](https://github.com/oomkilled137/revolutions/issues/8)).
