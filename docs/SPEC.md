# Revolutions — Spec & Plan

As of 2026-12-02. Exported from the [living spec doc](https://claude.ai/artifact/FSBng6xBkPWAthYeipoqtZ); this file is the repo copy.

## Overview

Revolutions is a personal Android app that collects yoyo tutorials from YouTube channels into one searchable library. Its main feature is Revolution mode: tap Revolution, pick points A and B around the part of a trick you're stuck on, choose a speed, and it loops until you stop.

**Goals**

- One library that ships with ten built-in tutorial channels (@yoyostorerewind, @g2jake, @yotricks, @mrmatio, @offsetyoyo, @noel_vermillion, @Junyilin, @docpop, @slusnynet, @yoyorecreation) and ten contest channels (@InternationalYoYoFederation, @YoYoContestCentral, @nationalyoyocontest, @asiapacyoyo, @jyyf_yoyo, @KNYCKoreaNationalYoyoContest, @AXELYOYO, @czechyoyo, @canadianyoyoassociation, @canopy.collection), and gets more in later releases. Anyone can also add a channel by pasting its link; those stay on their device.
- Revolution mode: a guided flow that asks for point A, then point B (with ±0.5 s nudges), then a loop speed from 0.25× to 1×. Finished loops can be saved and named.
- Ready-made sections parsed from chapter timestamps in video descriptions.
- Later: link loops to elements in a central yoyo trick database (not built yet, #7), so one element can be studied across every channel.

**Non-goals for v1:** downloading or offline video, Play Store release, accounts or sync between devices, and iOS. It's installed as a sideloaded APK from GitHub Releases, by hand or with Obtainium (docs/SIDELOADING.md), and everything, including user-added channels, is stored only on that device.

## Requirements

As of 2026-12-02 the app builds, installs and plays on a Galaxy S26. "Built" means the code compiles and has been tried on that phone; "Partly built" notes what's missing.

| ID | Requirement | Priority | Status |
| --- | --- | --- | --- |
| F1 | Add channels from the Sources screen: tick a built-in, search YouTube by name (100 units, on submit only), or paste a link, @handle or channel ID (1 unit). Tap a result to check it's the right channel: its 3 newest uploads (1 unit, on request) or the channel in the YouTube app (no units). Saved only on that device | Must | Built |
| F2 | Sync uploads incrementally, stopping at the first video already stored. A channel's first import is resumable: it saves its page token, so it continues after the app is closed. Runs at app level, not tied to a screen | Must | Built |
| F3 | Library: search titles by keyword (every word, in any order; titles with the exact phrase first, `data/Search.kt`) and favorites. A search of Tricks also lists matching videos outside it, under Unclassified. Video rows have no buttons: long-press one for its options (favorite, change trick, add to or remove from Tricks or Contests); favorites show a small star. Three tabs in a bottom bar: Tricks (tutorials from every channel), Contests (F21) and Channels (a grid of channel cards; each opens a page with just that channel's videos, contest videos labelled Contest and other non-tutorials Unclassified (not dimmed, so they still look tappable), with Favorites, Tutorials-only and Contests-only filters) | Must | Built |
| F4 | Play videos in YouTube's embedded player, with the app's own play/pause and seek bar below it | Must | Built |
| F5 | Revolution mode: guided flow to set A, then B (±0.5 s nudges), then loop speed; loops until Stop (#1), which puts back the speed from before Revolution started (as does Cancel). One button under the centre play button carries the flow: Revolution (app icon), then Set A, then Set B, then Stop while looping, in the same spot, with Cancel or Back to its right; the controls don't hide during these steps. With a default speed in Settings, setting B starts the loop; with "Ask each time" the video pauses on A and the speed picker opens (nudges show the new A or B while it waits); closing the picker without picking cancels Revolution. Tapping a section skips to step 3. While looping the bar is: seek bar, time and Save (an icon); then A and B on their own tinted panels, each centred in its half (in landscape, A and B sit in the seek bar's row, so the bar stays one line). | Must | Built |
| F6 | Playback speed: Frame by frame, 0.25×, 0.5×, 0.75×, 1×, from a picker opened by the speed button in the screen's top right corner (always available; out of the controls bar to keep it slim). Tapping the video also shows a back button in the top left corner. Frame by frame keeps YouTube paused and moves 1/30 s once a second while playing; in a loop, past B goes back to A. Whenever paused, frame buttons ("−10 / +10 frames", step set in Settings) flank the centre play/pause button. Double tap either half of the video to skip ±5 s, shown as a fading "+5 s" in the middle (repeats add up) | Must | Built |
| F7 | Save, name and delete loops per video. Saving while practising a saved loop offers Update or Save as new | Must | Built |
| F8 | Turn description chapter timestamps into ready-made sections | Should | Built |
| F9 | Fullscreen practice mode is the player: every video plays fullscreen in the orientation of its shape, and Back returns to the list. Shape comes from `videos.list` `player` embed size (fetched during import at no extra quota, or 1 unit the first time an older video is opened). Portrait for vertical videos (placed at the top), landscape for horizontal ones; turning the phone then switches to the other orientation (any video, with the phone's auto-rotate on; a lock button beside speed turns this off, remembered across videos), and the bar is laid out for the screen rather than the video. The controls are a translucent bar over the bottom of the video and the top of a sheet: pull up for loops and sections (the system navigation buttons show while it's up) and the other videos of the same trick (from the trick grouping, F15; opening one replaces the current video, so Back still goes to the list), pull down to hide. Play/pause sits in the middle of the screen, not the bar (unless YouTube's own controls are on, when taps go to them). While playing, everything on the video hides together after 5 s without a touch (not while paused, nor while setting A, B or the speed). Tapping the video toggles the controls. In landscape the bar is one row, with the A and B panels beside the seek bar during Revolution; in portrait they are a second row. Outside the player the app is portrait-only | Should | Built |
| F10 | Built-in channel list in code that grows with app updates. Nothing is imported until the user adds a channel (an Add button per channel; added ones say "Added"). Long-pressing a channel's card on the Channels tab opens its options; "Remove channel" (in red) deletes it with its videos, favorites and saved loops, after a confirmation showing the counts | Should | Built |
| F11 | Keep the library fresh: refresh on app start and pull-to-refresh. A daily background job is deferred | Could | Partly built (no background job) |
| F17 | Keep non-tutorial videos out of the Tricks view without deleting them. Long livestreams are detected with `videos.list` (1 unit per 50 videos); vlogs, business updates, sales, reviews and similar by title rules in `data/Classifier.kt`. Contest footage goes to Contests instead (F21). Shorts are kept. The user can move any video in or out of Tricks, and that choice survives re-syncs | Should | Built |
| F21 | Contests: contest and showdown footage, for advanced players to slow down and loop like a tutorial. A Contests tab lists it from every channel, newest first, with search and favorites. `Classifier` tags it `contest` by title: a round, placing or contest name ("1A Final", "Prelim", "13th", "Showdown", "Battle", "A vs B", "Nationals", "WYYC2026"), unless the title also reads like a lesson ("Battle Axe - yoyo trick"). Ten built-in contest channels (Worlds, US regionals and nationals, Asia Pacific, Japan, Korea, AXEL Cup, Czech, Canada, and Canopy Collection's showdown battles), checked on YouTube in December 2026, are marked as contest channels: all their uploads count as contest footage, including whole-contest livestreams and recaps, except vlogs, sales and announcements (other) and lessons (Tricks). Jacob Gross's YoYo Showdown is on @g2jake and found by title. Contest videos aren't grouped by trick or scanned for elements | Should | Built |
| F18 | First-run guided tutorial (24 steps, skippable at any step): it dims the screen and highlights one real control at a time. The main flow waits for the user to use each control: it adds the starter channel (Junyi Lin, the smallest built-in at about 100 videos, so it imports in seconds), opens a video and runs Revolution (A, B, speed). The optional extras are only pointed at, with a Next button: the speed button (and frame by frame), the frame buttons, double-tap skipping, the rotation lock, and pulling the bar up for other videos of the trick. Then back, long-press options, finding elements (tap Elements, open a type such as Triangle, see its elements, back, and where Hide elements is), the Channels tab, and where Settings is. Steps about something Settings controls say a default can be set up there or the value is configurable there. The tour is versioned (`Tutorial.VERSION`): anyone who finished an older one gets a shorter "what's new" tour once after updating (the player from before version 2, the element steps from before version 3), ending with where Settings is. "Show tutorial" in Settings replays the full tour | Should | Built |
| F19 | Settings (cog at the top right of the home screen): default loop speed (Ask each time, Frame by frame, or 0.25×–1×; with a speed set, setting B starts the loop straight away), frame buttons step (1, 5, 10, 15 or 30 frames; default 10), theme (System, Light, Dark; the player stays dark), and Show tutorial | Should | Built |
| F12 | Tag loops with trick-database element IDs | Could | Paused: needs the central trick database (#7) |
| F13 | Mirror view for left-handed players (#6): "Mirror video (left-handed)" in the player menu flips only the video; the app's controls stay normal. Remembered between videos. Turning it on first shows the known problems (captions and on-video text read backwards; YouTube's own controls mirror when the overlay hack is off), with "Don't show this again" | Could | Built |
| F14 | Rep counter and optional pause between reps | Could | Not started |
| F20 | Known elements (#13): a built-in list of mounts and elements (`data/Elements.kt`, versioned) found in each tutorial's title, description and chapters on the device. Matching is a word scan (longest name first, plurals, katakana names, everyday phrases ruled out) over the description minus links, hashtags and gear/music/shop/social lines. Stored as `video_elements` rows (chapter mentions keep their time); new imports are scanned from the description already fetched, older tutorials once more at sync (1 unit per 50). Elements belong to types (Hook: Beefhook, Tension Hook…; Triangle: GT, Reverse GT, Brent Stole, Ninja Vanish…), longest name first, so a variant beats its type and a bare type name labels the type. UI: an Elements view in Tricks (sections for mounts, combos and elements; types can hold types, as Picture holds Tower; types and untyped elements, with counts), a page per type or element listing the tricks that include it (a type's page lists its elements to drill into, plus "All … tricks" and "Other … tricks"), element chips on a trick's page, timed element chips in the player sheet that seek, and a "Hide elements" filter (Tricks views and channel pages) that leaves out tricks and videos including chosen elements, or every element of a chosen type. Transcripts are out of reach without a server: YouTube's caption download only serves the video's owner (#8) | Should | Built: titles, descriptions and chapters; transcripts not started |
| F15 | Group videos that teach the same trick across channels, matched by title, with manual fixes kept locally (#3). `data/TrickNamer.kt` splits a teaching title on dashes, bars, colons and brackets ("[Popular & Important!] Tension Hook [REWIND Yo-Yo Trick Tutorial]") and takes the last part that is left after removing branding, series, style and channel words; play style (1A–5A) keeps e.g. 5A and 1A Eli Hops apart. Titles that don't clearly teach one trick stay unmatched. Fixes: "Change trick…" per video (or "Not one trick"), and rename or merge per trick, with undo; merges apply to videos imported later | Should | Built |
| F16 | Source view (channel, then its videos) and trick view (trick, then every video for it), switchable (#4) | Should | Built: the Channels tab's grid and channel pages, and a "Filter By:" Videos / Tricks / Elements toggle on the Tricks tab; each trick has a page listing its videos by channel |

**Non-functional**

- **Terms of service:** stream only through YouTube's embedded player. No downloading or ad blocking. **One accepted exception while the app is sideloaded (decided 2026-12-02):** YouTube's mobile embed ignores `controls=0` and shows its control layer (title, share, pause button, logo) for about 4.3 s after every seek, which covers short loops. `ui/YouTubeOverlayHack.kt` hides that one layer with CSS injected into YouTube's frame. It is on by default, can be turned off from the player's menu, and lives in one file. This breaks YouTube's API terms and must be removed before any wider distribution, such as a Play Store release.
- **API quota:** stay well under the default 10,000 units/day. A routine refresh costs about 1 unit per channel; a name search costs 100 units and runs only when a channel is added.
- **Secrets:** the API key lives in `local.properties` (git-ignored) and is restricted to package `dev.revolutions` plus the signing certificate.
- **Platform:** minSdk 26, compileSdk 37.2, targetSdk 37, debug-signed APK installed by hand.
- **Loop precision:** the jump back to A should feel immediate. To be measured in Phase 1 rather than assumed.

## Architecture

Revolutions is a single-module Kotlin app with no backend: YouTube's Data API supplies video lists, a local Room database stores them, and YouTube's embedded player plays them.

```mermaid
flowchart LR
    subgraph YT["YouTube (external)"]
        API["YouTube Data API v3<br/>channels, playlistItems<br/>1 quota unit per call"]
        EMB["YouTube embedded player<br/>streams every video<br/>nothing is downloaded"]
    end
    subgraph APP["Revolutions app"]
        REPO["Repository + API client<br/>resolves channels, syncs uploads,<br/>parses chapters"]
        DB[("Room database<br/>channels, videos, segments<br/>on device only")]
        LIB["Library screen<br/>search, filter, favorites"]
        PLAY["Player screen<br/>Revolution mode, loops<br/>android-youtube-player 13"]
    end
    API -->|video lists| REPO
    REPO <--> DB
    DB --> LIB
    LIB -->|open video| PLAY
    REPO <-->|sections, saved loops| PLAY
    PLAY <--> EMB
```

The repository pulls video lists from the Data API into Room. The player screen reads and saves loops through the repository, while the video itself streams from YouTube's player.

| Layer | Choice | Version |
| --- | --- | --- |
| UI | Jetpack Compose, Material 3, Navigation Compose | Compose BOM 2026.12.00 |
| Player | android-youtube-player (wraps YouTube's embedded web player) | 13.1.0 |
| Network | Retrofit + kotlinx.serialization + OkHttp | 3.0.0 / 1.13.0 / 5.5.1 |
| Storage | Room with KSP | 2.8.5 |
| Images | Coil | 3.6.3 |
| Build | AGP (built-in Kotlin), Kotlin, KSP, Gradle | 9.5.3 / 2.5.0 / 2.3.14 / 9.9.3; versions live in `gradle/libs.versions.toml` |

**Data model**

| Table | Key fields | Notes |
| --- | --- | --- |
| channels | id, title, thumbnailUrl, uploadsPlaylistId, handle, origin, backfillToken, backfillDone, lastSyncedAt | One row per selected channel. `origin` is built-in or user; `handle` links a row to its built-in entry. `backfillToken`/`backfillDone` let a first import resume |
| videos | id, channelId, title, publishedAt, thumbnailUrl, favorite, kind, userKind, durationSec, wasLive, aspect, resumeSec, lastPlayedAt, userTrick | Deleted with their channel. `kind` is the automatic tutorial/contest/other tag; `userKind` is the user's override and is never touched by sync. Descriptions are parsed for chapters during sync and never stored; thumbnails use the 320×180 size |
| segments | id, videoId, label, startSec, endSec, source, elementId, createdAt, lastUsedAt, lastRate | `source` is chapter or user; a null `endSec` runs to the end of the video; `elementId` is reserved for the trick database; the time and speed fields (saved loops only) feed the recent list |
| trick_aliases | key, name | A trick renamed or merged by the user: videos whose automatic trick key is `key` are listed under `name`. Trick groups themselves are computed from titles, not stored |
| tricks, video_tricks | (planned) | Canonical tricks and video links, if the central trick database (#7) arrives. Until then tricks are computed from titles, with manual fixes in `videos.userTrick` and `trick_aliases` |

**Storage:** at 1,000 tricks × 20 sources (20,000 videos), the database is an estimated 10–15 MB. Storing descriptions would have made it 20–80 MB. Coil's thumbnail cache is separate and capped at 250 MB by default.

**Packages:** `data/` (API client, database, chapter parser, classifier, trick namer, repository) and `ui/` (home with Tricks and Channels tabs, channel, trick, sources and player screens; `Theme.kt` and the shared pieces in `Components.kt`, so every list has the same edges, thumbnails, search box and headers). For now an application-level object hands out the repository instead of a dependency-injection framework.

> The schema is at version 6 (Room auto-migrations from 1); schemas are exported to `app/schemas/`. The database file is still named `yoyo.db`, and `android:allowBackup` is unset (defaults to true, so Android Auto Backup can copy the database to Google Drive).

## Key decisions

The one hard constraint is YouTube's terms of service, and it shapes the rest: videos stream through YouTube's own player and are never stored.

| Decision | Choice | Why | Rejected |
| --- | --- | --- | --- |
| Playback | android-youtube-player 13.x | Stays within the terms of service. Version 13 sends the app package as the embed origin, which fixes YouTube's 152/153 embed errors | Google's YouTube Android Player API (discontinued); downloading (breaks the terms) |
| Video lists | Data API v3, channel uploads playlist | 1 quota unit per page of 50 videos | search.list on every refresh (100 units a call) |
| Refresh | Stop paging at the first known video ID | A routine refresh is one call per channel | Full re-sync |
| Loop mechanism | On each time update from the player, seek to A once time ≥ B | The player library has no "reached time" event; the embed's `end` setting only applies when a video loads | Restarting playback with start/end on every loop |
| Chapters | Regex over the description, needs ≥ 2 timestamps | Creator chapters become free sections; a stray "at 3:15" doesn't count | Manual sections only |
| Storage | Room, on device only | One user, works offline for browsing | A backend service |
| Wiring | Application-level object, no DI framework | Three screens and one repository | Hilt; revisit if the app grows |
| Sync scope | Application-level coroutine scope, resumable per channel | Leaving a screen must not cancel an import; an interrupted first import continues from its saved page | Tying sync to the library screen (it was cancelled on navigation, and a half-imported channel never finished) |
| Channel selection | Opt-in Sources screen; nothing imported on first launch | No long first-run import of channels the user may not want | Importing all built-ins automatically |
| Non-tutorial videos | Import everything, tag each video (tutorial, contest or other), show tutorials in Tricks and contest footage in Contests | A wrong guess costs nothing: the video is still in its channel view and can be moved into Tricks | Dropping non-tutorials at sync time; syncing creators' tutorial playlists (IDs go stale; user-added channels need rules anyway) |
| Channel sources | Built-in list in code plus user-added channels, both stored in Room and tagged by origin | Updates can add built-in channels without overwriting anything a user added; user channels never leave the device | A remote channel list; account sync |

## Plan

The plan has five phases, and each has to pass its exit criteria before the next starts. Phase 0 adds a CI build first because nothing has been compiled yet, and CI lets every later change be checked without Android Studio.

```mermaid
flowchart LR
    P0["Phase 0<br/>Green build"] -->|APK installs, a video plays| P1["Phase 1<br/>Revolution mode"]
    P1 -->|3 s loop holds at 0.5x| P2["Phase 2<br/>Library upkeep"]
    P2 -->|library stays fresh on its own| P3["Phase 3<br/>Trick-DB link"]
    P3 -->|one element, every channel| P4["Phase 4<br/>Extras"]
```

Phases 0, 1 and 2 are done; Phase 3 is paused until a central trick database exists (#7); Phase 4 has mirror view built and the rest deferred. The task lists below each phase are the work, and each phase's exit line is its gate.

**Phase 0: Green build**

- [x] GitHub Actions workflow that builds the debug APK on every push and uploads it as an artifact
- [x] Fix whatever the first compile turns up
- [x] Create the API key, restricted to `dev.revolutions` and the signing certificate
- [x] Install on your phone
- [x] Upgrade the toolchain: Gradle 9.9.3, AGP 9.5.3, Kotlin 2.5.0, compileSdk 37.2 / targetSdk 37

Exit: the APK installs, the built-in channels import, and a video plays.

**Phase 1: Revolution mode**

- [x] Measure how far playback runs past B before jumping back, and tighten it if it's noticeable: 0–82 ms on a Galaxy S26, no tightening needed
- [x] Stop YouTube's control layer covering short loops after each jump (see the terms exception under Non-functional)
- [x] Build the guided Revolution flow: A, then B, then speed (#1), with 0.75×. Measured: a 3.0 s loop at 0.5× takes four taps and held for 60 s (10 jumps, overshoot median 34 ms, max 100 ms)
- [x] Fullscreen practice mode (F9): landscape, plus full-screen portrait as the default for vertically recorded videos
- [x] Keep the screen on while looping
- [x] Remember the last position in each video (saved on leaving the player or backgrounding the app; not for videos under 90 s, or within 10 s of the start or 15 s of the end)

Exit: Revolution mode sets up a 3-second loop at 0.5× in a few taps, and it repeats cleanly for a full practice session.

**Phase 2: Library management**

- [x] Check that all ten built-in handles resolve
- [x] Built-in channel list offered on a Sources screen, opt-in, with removal (F10)
- [x] Refresh on app start and pull-to-refresh (F11 scoped down: no daily background job for now)
- [x] A "recent loops" list on the library screen: "Pick up where you left off" on the Tricks view, with saved loops (tap to loop at the last speed used) and partly watched videos that have a saved loop

Exit: the library stays current without any manual steps.

**Phase 3: Trick-database link (paused, #7)**

Paused until a central trick database exists; there is no database or dataset yet. Tracked in #7 (a central trick database with videos tagged to each trick). Until then, tricks are grouped from titles on the device (F15).

- [ ] Choose how Revolutions reads the trick database (see open questions)
- [ ] Tag loops with element IDs (F12)
- [ ] Browse every loop for one element, across all channels

Exit: pick an element and see its tutorial clips from every channel.

**Phase 4: Extras**

- [x] Test whether mirror view is possible in the embedded player (F13): yes, built as a player menu toggle
- [ ] Rep counter and pause between reps (F14): not planned for now
- [ ] Export and import loops as JSON for backup: not planned for now

Built ahead of Phase 3: trick grouping (F15, #3) and source and trick views (F16, #4). Also built: "Open in YouTube" when a video can't play in the app. Later, not yet in a phase: Revolution auto mode (#2), tablet mode (#5).

## Risks and open questions

The biggest risk is outside our control: YouTube changing its embed rules, as it did with the 152/153 errors that version 13 of the player library fixes.

| Risk | Impact | Mitigation |
| --- | --- | --- |
| YouTube changes its embed rules again | Videos stop playing | Pin the library version, watch its releases, and keep all player code in one composable |
| YouTube flags the overlay hack, or renames the classes it targets | API key or project revoked (sync stops); or the overlay silently returns | Sideloaded personal use only; hack isolated in one file with a toggle; check it after YouTube player redesigns |
| A creator disables embedding on a video | That video won't play in the app | Built: the player's error shows a panel with "Open in YouTube" (at the current time). YouTube reports private and removed videos the same way, so the message names all three. None of 1,000 sampled library videos had embedding off |
| A built-in handle is renamed or doesn't resolve | That channel is missing from the library | First run skips a handle that fails; fix the list in the next release |
| The scaffold has never been compiled | The first build breaks | Phase 0 CI catches it on the first push |
| The YouTube API key ships inside every public release APK | Someone extracts it and uses up the shared 10,000 units/day; sync fails until the daily reset (no billing, so no cost) | Key restricted to the YouTube Data API v3; it can be rotated through the CI secret. Planned: move it to a small proxy server (#8) |
| Name searches eat API quota | Refresh fails for the day | Resolved channel IDs are stored, so each search runs once |

**Open questions**

- [x] Exact @handles for the built-in channels: settled, ten channels (see Overview)
- [x] Import every upload, or only videos whose titles look like tutorials? Import everything and tag it; the main view shows tutorials only (F17)
- [x] Mirror view for left-handed play: feasible and built (#6)
- [ ] How should Revolutions read the trick database: a bundled JSON export, or a shared API? Paused: the database doesn't exist yet (#7)
- [ ] Tablet layout: later (#5)
