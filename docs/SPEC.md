# Revolutions — Spec & Plan

As of 2026-12-02. Exported from the [living spec doc](https://claude.ai/artifact/FSBng6xBkPWAthYeipoqtZ); this file is the repo copy.

## Overview

Revolutions is a personal Android app that collects yoyo tutorials from YouTube channels into one searchable library. Its main feature is Revolution mode: tap Revolution, pick points A and B around the part of a trick you're stuck on, choose a speed, and it loops until you stop.

**Goals**

- One library that ships with ten built-in channels (@yoyostorerewind, @g2jake, @yotricks, @mrmatio, @offsetyoyo, @noel_vermillion, @Junyilin, @docpop, @slusnynet, @yoyorecreation) and gets more in later releases. Anyone can also add a channel by pasting its link; those stay on their device.
- Revolution mode: a guided flow that asks for point A, then point B (with ±0.5 s nudges), then a loop speed from 0.25× to 1×. Finished loops can be saved and named.
- Ready-made sections parsed from chapter timestamps in video descriptions.
- Later: link loops to elements in the yoyo trick database, so one element can be studied across every channel.

**Non-goals for v1:** downloading or offline video, Play Store release, accounts or sync between devices, and iOS. It's installed as a sideloaded APK, and everything, including user-added channels, is stored only on that device.

## Requirements

Seven of the 16 requirements are already scaffolded in the repo, but none has been verified on a device yet. "Scaffolded" means the code is written but hasn't been compiled.

| ID | Requirement | Priority | Status |
| --- | --- | --- | --- |
| F1 | Add any channel by pasting its link (an @handle, channel ID or name also works), saved only on that device | Must | Scaffolded |
| F2 | Sync uploads incrementally, stopping at the first video already stored | Must | Scaffolded |
| F3 | Library: search titles, filter by channel, favorites | Must | Scaffolded |
| F4 | Play videos in YouTube's embedded player | Must | Scaffolded |
| F5 | Revolution mode: guided flow to set A, then B (±0.5 s nudges), then loop speed; loops until exit (#1). The scaffold has separate A/B/loop controls that this replaces | Must | Not started |
| F6 | Playback speed 0.25×, 0.5×, 1× (0.75× if the library supports it) | Must | Scaffolded |
| F7 | Save, name and delete loops per video | Must | Scaffolded |
| F8 | Turn description chapter timestamps into ready-made sections | Should | Scaffolded |
| F9 | Fullscreen landscape practice mode with overlay controls | Should | Not started |
| F10 | Built-in channel list that grows with app updates without touching user-added channels; remove and re-resolve channels | Should | Not started |
| F11 | Daily background refresh | Could | Not started |
| F12 | Tag loops with trick-database element IDs | Could | Not started |
| F13 | Mirror view for left-handed players (#6) | Could | Not started |
| F14 | Rep counter and optional pause between reps | Could | Not started |
| F15 | Group videos that teach the same trick across channels, matched by title, with manual fixes kept locally (#3) | Should | Not started |
| F16 | Source view (channel, then its videos) and trick view (trick, then every video for it), switchable (#4) | Should | Not started |

**Non-functional**

- **Terms of service:** stream only through YouTube's embedded player. No downloading, ad blocking or hiding YouTube branding.
- **API quota:** stay well under the default 10,000 units/day. A routine refresh costs about 1 unit per channel; a name search costs 100 units and runs only when a channel is added.
- **Secrets:** the API key lives in `local.properties` (git-ignored) and is restricted to package `dev.revolutions` plus the signing certificate.
- **Platform:** minSdk 26, targetSdk 35, debug-signed APK installed by hand.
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
| UI | Jetpack Compose, Material 3, Navigation Compose | Compose BOM 2024.12.01 |
| Player | android-youtube-player (wraps YouTube's embedded web player) | 13.0.0 |
| Network | Retrofit + kotlinx.serialization + OkHttp | 2.11.0 / 1.7.3 / 4.12.0 |
| Storage | Room with KSP | 2.6.1 |
| Images | Coil | 2.7.0 |
| Build | AGP, Kotlin, Gradle | 8.7.3 / 2.0.21 / 8.11.1 |

**Data model**

| Table | Key fields | Notes |
| --- | --- | --- |
| channels | id, title, thumbnailUrl, uploadsPlaylistId, origin, lastSyncedAt | One row per channel. `origin` is built-in or user, so an app update never changes a user's channels |
| videos | id, channelId, title, publishedAt, thumbnailUrl, favorite | Deleted with their channel. Descriptions are parsed for chapters during sync and never stored; thumbnails use the 320×180 size |
| segments | id, videoId, label, startSec, endSec, source, elementId | `source` is chapter or user; a null `endSec` runs to the end of the video; `elementId` is reserved for the trick database |
| tricks | id, name, aliases | Canonical trick names; aliases help match titles. Later sourced from the trick database |
| video_tricks | videoId, trickId, source | `source` is auto or manual; manual links survive a re-sync |

**Storage:** at 1,000 tricks × 20 sources (20,000 videos), the database is an estimated 10–15 MB. Storing descriptions would have made it 20–80 MB. Coil's thumbnail cache is separate and capped at 250 MB by default.

**Packages:** `data/` (API client, database, chapter parser, repository) and `ui/` (library and player screens). For now an application-level object hands out the repository instead of a dependency-injection framework.

> Not yet in code: `channels.origin`, `tricks`, `video_tricks`. The database file is still named `yoyo.db`, and `android:allowBackup` is unset (defaults to true, so Android Auto Backup can copy the database to Google Drive).

## Key decisions

The one hard constraint is YouTube's terms of service, and it shapes the rest: videos stream through YouTube's own player and are never stored.

| Decision | Choice | Why | Rejected |
| --- | --- | --- | --- |
| Playback | android-youtube-player 13.0.0 | Stays within the terms of service. Version 13 sends the app package as the embed origin, which fixes YouTube's 152/153 embed errors | Google's YouTube Android Player API (discontinued); downloading (breaks the terms) |
| Video lists | Data API v3, channel uploads playlist | 1 quota unit per page of 50 videos | search.list on every refresh (100 units a call) |
| Refresh | Stop paging at the first known video ID | A routine refresh is one call per channel | Full re-sync |
| Loop mechanism | On each time update from the player, seek to A once time ≥ B | The player library has no "reached time" event; the embed's `end` setting only applies when a video loads | Restarting playback with start/end on every loop |
| Chapters | Regex over the description, needs ≥ 2 timestamps | Creator chapters become free sections; a stray "at 3:15" doesn't count | Manual sections only |
| Storage | Room, on device only | One user, works offline for browsing | A backend service |
| Wiring | Application-level object, no DI framework | Two screens and one repository | Hilt; revisit if the app grows |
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

Phase 0 is next. The task lists below each phase are the work, and each phase's exit line is its gate.

**Phase 0: Green build**

- [ ] GitHub Actions workflow that builds the debug APK on every push and uploads it as an artifact
- [ ] Fix whatever the first compile turns up
- [ ] Create the API key, restricted to `dev.revolutions` and the signing certificate
- [ ] Install on your phone

Exit: the APK installs, the built-in channels import, and a video plays.

**Phase 1: Revolution mode**

- [ ] Measure how far playback runs past B before jumping back, and tighten it if it's noticeable
- [ ] Build the guided Revolution flow: A, then B, then speed (#1); include 0.75× if the library supports it
- [ ] Fullscreen landscape mode with overlay controls (F9)
- [ ] Keep the screen on while looping; remember the last position in each video

Exit: Revolution mode sets up a 3-second loop at 0.5× in a few taps, and it repeats cleanly for a full practice session.

**Phase 2: Library management**

- [ ] Check that all ten built-in handles resolve on first run
- [ ] Versioned built-in channel list that adds new channels on upgrade and leaves user-added ones alone; remove and re-resolve channels (F10)
- [ ] Daily background refresh (F11) and pull-to-refresh
- [ ] A "recent loops" list on the library screen

Exit: the library stays current without any manual steps.

**Phase 3: Trick-database link**

- [ ] Choose how Revolutions reads the trick database (see open questions)
- [ ] Tag loops with element IDs (F12)
- [ ] Browse every loop for one element, across all channels

Exit: pick an element and see its tutorial clips from every channel.

**Phase 4: Extras**

- [ ] Test whether mirror view is possible in the embedded player (F13)
- [ ] Rep counter and pause between reps (F14)
- [ ] Export and import loops as JSON for backup

Not yet placed in a phase: trick grouping (F15, #3), source and trick views (F16, #4), Revolution auto mode (#2), tablet mode (#5).

## Risks and open questions

The biggest risk is outside our control: YouTube changing its embed rules, as it did with the 152/153 errors that version 13 of the player library fixes.

| Risk | Impact | Mitigation |
| --- | --- | --- |
| YouTube changes its embed rules again | Videos stop playing | Pin the library version, watch its releases, and keep all player code in one composable |
| A creator disables embedding on a video | That video won't play in the app | Catch the player's not-embeddable error and offer "Open in YouTube" |
| A built-in handle is renamed or doesn't resolve | That channel is missing from the library | First run skips a handle that fails; fix the list in the next release |
| The scaffold has never been compiled | The first build breaks | Phase 0 CI catches it on the first push |
| Name searches eat API quota | Refresh fails for the day | Resolved channel IDs are stored, so each search runs once |

**Open questions**

- [x] Exact @handles for the built-in channels: settled, ten channels (see Overview)
- [ ] Import every upload, or only videos whose titles look like tutorials?
- [ ] Mirror view for left-handed play: planned, needs a feasibility check (#6)
- [ ] How should Revolutions read the trick database: a bundled JSON export, or a shared API?
- [ ] Tablet layout: planned (#5)
