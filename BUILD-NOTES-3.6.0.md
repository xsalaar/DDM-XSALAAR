# DDM for Android 3.6.0 — what changed, and what you must do before building

## Latest pass (Dec 30, 2026) — compiled and built with assembleDebug

- **AdMob removed completely**: `AdMobNetwork.kt`, `AdConsent.kt` (UMP), both Gradle dependencies and both
  manifest `meta-data` entries are gone. The network-neutral layer (`ads/Ads.kt`, `AdSlots.kt`, `AdMoments.kt`,
  `AdThen.kt`) stays, with **no network installed**, so every ad call is a silent no-op and every screen
  looks as it did without ads. A new network = one class implementing `AdNetwork` + one line in `DdmApp`.
  **The "Two things to change before a release build" section below no longer applies.**
- **X-ray** (`engine/XRay.kt`, `ui/XRayPanel.kt`): in the download popup, look inside ZIP/APK/DOCX…, 7z, RAR 4/5,
  TAR (+gz/xz/bz2), ISO, torrents, magnets and Windows setups before downloading. Only the table of contents
  is fetched with HTTP range requests. Warns about runnable/disguised files, zip bombs, path tricks, encryption
  and free space.
- **Browser**: no default page (was dedseec.com), Home = empty page; tapping the address selects all of it.
- **Browser download catcher**: rows whose link arrived a moment after the entry are no longer lost; the
  backup notification is always posted (MIUI/ColorOS silently block background popups); very recent finished
  entries are offered too; Android 9 says why it can't be turned on.
- **Searching for video formats**: screen kept on and dimmed after 8 s; when formats arrive while the user is
  in another app, DDM comes back to the front (with a notification as backup). New permission: `REORDER_TASKS`.
- **Engine auto-update**: re-checks hourly while running, retries failures after 6 h, uses mobile data once
  the engine is 3+ days old, and updates straight away after a site fails to read.
- **Try DDM for Windows** card on About and Settings → https://github.com/officialdedsec/ddm

- **Start.io ads** (`ads/StartIoNetwork.kt`, SDK `com.startapp:inapp-sdk:5.3.0`). App ID `211727427` is set once
  in `app/build.gradle.kts` (`startIoAppId`), used by the manifest and the code. Debug builds request **test ads**;
  release builds serve real ones. Placements: a banner pinned under every screen (except the privacy policy),
  300x250 cards in the Files, Torrents, Home and Status feeds, a banner at the top of the download popup,
  interstitials after a download starts / finishes / a batch / a tool finishes / opening a file / playing a
  video / navigating / returning after 3+ min, and an opt-in rewarded "support DDM" button (Home, Settings,
  About). **Every frequency limit is in one block at the top of `Ads.gapMs` in `ads/Ads.kt`.**
  Privacy policy, About and the welcome dialog now disclose the ads.

---

Everything below is written but **not compiled**: this machine has no Android SDK, and Google's Maven,
Maven Central and the Gradle distribution host are all unreachable from it. Open the project in Android
Studio, build, and send me whatever it says — type errors and missing imports are the likely ones, and
they are quick to fix once I can see them.

## Two things to change before a release build

1. **AdMob ids.** `AndroidManifest.xml` and `ads/AdMobNetwork.kt` both carry Google's *test* ids. They
   serve test ads on any device. Replace them with yours from the AdMob console, or real traffic is
   counted as invalid.
   - manifest: `com.google.android.gms.ads.APPLICATION_ID`
   - `AdMobNetwork.Units`: six unit ids

2. **Consent.** Nothing loads until `Ads.setConsent(...)` is called with `resolved = true`. Wire the
   Google UMP SDK (already a dependency) to a first-run prompt, then pass the answer in. Until you do,
   **no ads appear at all** — that is deliberate, not a bug.

## What changed

### Android 9 to 16
- `minSdk` 29 → **28**.
- `BrowserCatcher` used `MediaStore.Downloads` throughout, which arrived in Android 10. On Android 9
  that class is not there and the service would have thrown on start. It is now gated: on Android 9 the
  service stops cleanly and DDM still catches downloads through the share sheet, the clipboard, "Open
  with" and its own browser.

### The floating bubble
- 56dp → **44dp**, and see-through: 62% at rest, 88% while working.
- Drawn rather than built from views (`service/BubbleView.kt`), because it repaints several times a
  second for as long as a download runs and a canvas is far cheaper than a layout pass.
- **Live percentage** in the middle of a filling ring. Several downloads at once are combined by size,
  so one small file can't make the ring look nearly finished; when no sizes are known yet it sweeps
  instead of showing a made-up number.
- **Paused** shows a pause bar, **failed/stopped** a square, both dimmed.
- **Back to the plain mark** as soon as nothing is running — which is what "default state once the
  download completes" means, with no separate finished state needed.
- A small count appears when more than one download is going.

### Browser
- Default page and Home are now **dedseec.com**. Typed text that isn't an address is still searched,
  which stays with a search engine.

### Finding video on pages that showed nothing
The old test only read the end of the address, so a site serving video from `/videoplayback`,
`/stream/<id>` or a token-only CDN path offered nothing at all. Now when the address gives nothing
away and the request still looks like a player fetching video — an `Accept: video/*`, a `Range`
request, or a path that reads like one — DDM asks the server what it is (HEAD, falling back to a
one-byte range for CDNs that refuse HEAD) and classifies on the content type. Each address is asked
about once, capped at 120 per page, off the main thread.

### Keeping itself current
`engine/SiteRules.kt` updates the engine in the background: at most once a day, only on an unmetered
connection unless asked directly, two minutes after start so a first run is never slowed, and the clock
is set even on failure so a site being down can't become a retry loop. No prompts, nothing to tap.

### Ads
- `ads/Ads.kt` — the only thing that decides whether an ad may show.
- `ads/AdSlots.kt` — `AdSlot` composable, occupying **zero height** when there is nothing to show.
- `ads/AdMoments.kt` — picks the moments: after a download finishes, and on return after 20+ minutes
  away. Never while the app is in the background.
- `ads/AdMobNetwork.kt` — AdMob behind the `AdNetwork` interface. Another network is one new file and
  one line in `DdmApp`.

Placements: banner at the foot of the downloads list and the tools screen, native cards in the list,
interstitial after a download or a batch, app-open on return, rewarded available for extras.

The restraint is deliberate: 45 seconds' grace after launch, 3/10/30-minute cooldowns per slot, at most
6 full-screens per session, one full-screen suppressing every other for a minute, and native cards never
before the 4th row or in a list shorter than 6.

### R8
Release builds now shrink. **`app/proguard-rules.pro` is new and essential** — libtorrent, the video
engine and Media3 all reach for classes by name, and DDM's own saved state is read back by field name,
so without it a release build would lose every saved download. Each rule says why it is there.

### About
The licence list moved off the main page into a **Licences** button. It was not deleted: FFmpeg is
LGPL/GPL and libtorrent is BSD-3-Clause, and both require the notice to ship with anything that carries
them.

## Security review

Findings, after reading the whole tree:

| | |
|---|---|
| Zip Slip | **safe** — canonical-path check on every entry |
| `PendingIntent` | **safe** — `FLAG_IMMUTABLE` everywhere |
| WebView | **safe** — file and content access off, no `addJavascriptInterface` |
| Filenames from servers | **safe** — `Storage.sanitize` applied to `Content-Disposition` |
| PIN storage | **safe** — PBKDF2-SHA256, 120k rounds, random salt |
| Exported components | **safe** — the one exported activity is the share target and never acts without a tap |
| Backup | **safe** — disabled |
| `usesCleartextTraffic="true"` | **open** — any HTTP call is interceptable. Partly mitigated by the https→http downgrade warning in `Security.kt`. Narrow it with a network security config if you want this closed. |
| `MANAGE_EXTERNAL_STORAGE` | **open** — far more access than the app needs |

No critical vulnerabilities found. This is a careful codebase.

## Still to do

- The GitHub release itself — tell me the repo layout you want and I'll prepare the release notes and
  the asset list.
- Consent flow UI (the plumbing is there, the prompt is not).
- A "remove ads" purchase, if you want one: `Ads.removed` is already honoured everywhere.
