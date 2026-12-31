<p align="center">
  <img src="docs/images/banner.png" alt="DDM for Android" width="100%">
</p>

<p align="center">
  <b>DDM — DedSec Download Manager for Android</b><br>
  A fast, open-source download manager. Multi-connection downloads, torrents, a built-in browser and player.<br>
  <br>
  <a href="https://github.com/officialdedsec/ddm-android/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/officialdedsec/ddm-android?style=for-the-badge&color=C6F432&labelColor=0E1014"></a>
  <a href="https://github.com/officialdedsec/ddm-android/releases"><img alt="Downloads" src="https://img.shields.io/github/downloads/officialdedsec/ddm-android/total?style=for-the-badge&color=C6F432&labelColor=0E1014"></a>
  <a href="LICENSE"><img alt="Licence" src="https://img.shields.io/badge/licence-GPL--3.0-C6F432?style=for-the-badge&labelColor=0E1014"></a>
  <img alt="Android" src="https://img.shields.io/badge/Android-9%20to%2016%2B-C6F432?style=for-the-badge&labelColor=0E1014">
</p>

<table align="center">
  <tr>
    <td align="center" width="620">
      <h3>💻 Also on Windows</h3>
      <p>
        <b><a href="https://github.com/officialdedsec/ddm">DDM for Windows →</a></b><br>
        The desktop version: browser integration for Chrome, Edge and Firefox, scheduling,
        a signed installer and its own auto-updater. Windows 7 through 11.
      </p>
      <p>
        <a href="https://github.com/officialdedsec/ddm"><img alt="DDM for Windows" src="https://img.shields.io/badge/Download-DDM%20for%20Windows-C6F432?style=for-the-badge&logo=windows&logoColor=0E1014&labelColor=0E1014"></a>
      </p>
    </td>
  </tr>
</table>

<p align="center">
  ⭐ <b>Finding DDM useful?</b> A star helps other people find it, and costs you one click.
</p>

---

## Install

**[⬇ Download the latest APK](https://github.com/officialdedsec/ddm-android/releases/latest)**

| File | Who it's for | Size |
|---|---|---|
| `DDM-<version>-arm64-v8a.apk` | **Almost every phone from 2017 on. Pick this one.** | ~66 MB |
| `DDM-<version>-armeabi-v7a.apk` | Older or budget 32-bit phones. | ~58 MB |
| `DDM-<version>-x86_64.apk` | Chromebooks, Intel tablets, emulators. | ~69 MB |
| `DDM-<version>-universal.apk` | Not sure? Works on every device, but much bigger. | ~174 MB |

Most of the size is the video engine (FFmpeg and Python, which yt-dlp runs on), already compressed.

Android will warn you about installing outside the Play Store — that is normal for any app distributed
this way. Allow it for your browser or files app, then open the APK.

**Verify what you downloaded.** Every release lists a SHA-256 for each APK. On Android you can check it
in DDM itself (Tools → Checksum); on a computer, `sha256sum DDM-universal.apk`. If it doesn't match what
the release says, don't install it.

DDM updates itself from here: when a new release appears it offers it, and installs it once you tap
Update. It downloads only the APK for your phone's processor, and refuses it unless its SHA-256 matches
the release and it is signed by the same key as the copy you're running.

DDM is free, with no ads, no account and no tracking.

**Like it?** Follow us: [YouTube](https://www.youtube.com/@TheDedSec1?sub_confirmation=1) · [Instagram](https://www.instagram.com/ii__dedsec) · [Facebook](https://www.facebook.com/officialdedsec)

## Screenshots

<table>
  <tr>
    <td align="center" width="25%"><img src="docs/images/screen-home.png" width="100%" alt="Home"></td>
    <td align="center" width="25%"><img src="docs/images/screen-formats.png" width="100%" alt="Choosing a format"></td>
    <td align="center" width="25%"><img src="docs/images/screen-browser.png" width="100%" alt="Built-in browser"></td>
    <td align="center" width="25%"><img src="docs/images/screen-tools.png" width="100%" alt="Tools"></td>
  </tr>
  <tr>
    <td align="center"><b>Home</b><br><sub>Paste a link, or pull one from the browser, a torrent or a status</sub></td>
    <td align="center"><b>Pick a format</b><br><sub>Every quality the page offers, with sizes, before anything downloads</sub></td>
    <td align="center"><b>Built-in browser</b><br><sub>Grab media finds what a page is playing</sub></td>
    <td align="center"><b>Tools</b><br><sub>Compress, convert, trim, extract — all on the phone</sub></td>
  </tr>
</table>

<details>
<summary><b>More screens</b> — files, security centre, status saver, about</summary>
<br>
<table>
  <tr>
    <td align="center" width="25%"><img src="docs/images/screen-files.png" width="100%" alt="Files"></td>
    <td align="center" width="25%"><img src="docs/images/screen-security.png" width="100%" alt="Security centre"></td>
    <td align="center" width="25%"><img src="docs/images/screen-status.png" width="100%" alt="Status saver"></td>
    <td align="center" width="25%"><img src="docs/images/screen-about.png" width="100%" alt="About"></td>
  </tr>
  <tr>
    <td align="center"><b>Files</b><br><sub>Filter by state and type</sub></td>
    <td align="center"><b>Security centre</b><br><sub>Check a link, scan a file, verify a checksum</sub></td>
    <td align="center"><b>Status saver</b><br><sub>WhatsApp and WA Business</sub></td>
    <td align="center"><b>About</b><br><sub>No account, no ads, no tracking</sub></td>
  </tr>
</table>
</details>

## Features

**Downloading**
- IDM-style multi-part downloads: up to 32 connections per file, HTTP/1.1 so every part gets its own connection, and dynamic splitting (a finished connection takes over half of the biggest remaining part) so the full line speed is used to the end.
- Resume after stop, crash, reboot or network loss — each part's position is saved.
- **Refresh link**: paste a fresh link for an expired download; it continues from the same percent if it's the same file.
- Videos, reels, Shorts and posts from YouTube, Facebook, Instagram, X, TikTok, Vimeo and 1,000+ sites: format picker with **Video + sound**, **Video only** and **Audio only** (MP3 or original), every quality with its file size.
- Quick download (skip the picker with a default quality) and **batch links** (paste many links at once).
- Torrents: magnets and .torrent files, **Start / Force start / Stop**, file selection, sequential mode, seeding option, active-torrent limit, connection and upload-slot limits.
- WhatsApp **and** WhatsApp Business status saver, with preview, Save all and a Saved tab.
- Built-in browser that catches every file download, plus a "Grab media" button.
- **Proxy**: HTTP or SOCKS5 with login. **Tor** through the Orbot app (no DNS leaks). Applies to files, videos and torrents.
- Speed limits (or unlimited), downloads at once, Wi-Fi only.

**Detection**
- Clipboard check when DDM opens, Share › DDM, Quick Settings tile, notification shortcut, floating bubble.
- Links from other apps always ask before downloading.

**Organising**
- IDM-style categories: Videos, Audio, Images, Archives, Programs (APK/EXE…), Documents, Torrents, Other — saved in `Download/DDM/<Category>`.
- Unfinished / Finished / Failed tabs, search, duplicate-link warning.
- Details sheet: link, save location, size, downloaded, remaining, format, speed graph, parts map, connections, dates, checksum (MD5 / SHA-1 / SHA-256).
- Export / import download history (JSON).

**Tools**
- Video compression with the phone's hardware encoder (H.265 when available): Maximum (480p), High (720p), Balanced, Light. Portrait reels keep their shape.
- Compress files to **7z** (LZMA2, smallest, optional password) or ZIP (max level).
- Extract ZIP, 7z (with password), TAR, TAR.GZ, GZ. Optional auto-extract after download.

**Notifications & background**
- One notification per download with progress, speed, size, time left, connections, and Stop / Start / Cancel; Completed (Open / Share) and Failed (Retry) notifications.
- Foreground service keeps downloads running after the app is closed; "Run without battery limits" button for Xiaomi, Oppo, Vivo, Samsung etc.

**New in v3.1**
- **TikTok without watermark, best quality**: DDM hides TikTok's watermarked copy ("download_addr") and the unplayable bytevc2 copies, and offers only the clean streams ("play_addr" / bit-rate variants), highest resolution first (H.264 preferred at equal size, H.265 otherwise). Quick download and batch links use the same no-watermark rule. Works for vm.tiktok.com / vt.tiktok.com short links too.
- **Real high compression**: video **target size** (e.g. 1 GB → 100 MB: DDM calculates the bit rate from the video length and lowers the resolution to fit, H.265), new **Ultra** preset (360p), **image compression** (resize + JPEG/WebP, usually 70–90% smaller) and **smaller audio** (AAC 48–96 kbps).
- **IDM-style file icons** in the download list: thumbnails for finished photos and videos, coloured type icons with the extension (PDF, ZIP, APK, EXE, MP4, MP3, DOCX, XLSX, ISO…) for everything else.
- **DDM sounds** (original, made for DDM): download complete, download failed, all downloads finished, popup opened. Off in silent / vibrate / Do Not Disturb; toggle in Settings.
- Package renamed to `com.dedseec.ddm`.

**New in v3**
- **IDM-style download popup** in the middle of the screen, over any app: editable file name, size, type, resume support, save folder (category, folder rule or new folder), video quality, connections slider, Start now / Add stopped / At scheduled time, Download / Cancel. Opens from Share › DDM, "Open with DDM" for file links, magnets, .torrent files, the Quick Settings tile, notification shortcut, floating bubble, in-app browser downloads and QR codes. Can be turned off (Settings › Download popup & queue) to get the v2 behaviour back.
- **Scheduler**: start scheduled downloads at a set time every day, optional stop time, only while charging / only on Wi-Fi. Survives reboots.
- **Speed test + auto-tune**: measures 1–32 connections and sets the best value.
- **Folder rules**: files from a site always go to a chosen folder.
- **MP3 · Trim · GIF** from any video or audio (FFmpeg).
- **Built-in player** (ExoPlayer): plays finished files, torrents in sequential mode while downloading, and **streams** a file's link while it downloads (through your proxy / Tor). Picture-in-picture.
- **Duplicate finder** for Download/DDM.
- **QR code scanner** for download links.
- **Home-screen widget**: live speed and progress, Paste, Stop all, Start all.
- **Private vault**: fingerprint / face / screen-lock protected, hidden from gallery and other apps, screenshot-blocked.
- **Backup & restore** of all settings, folder rules, schedule and history in one file.
- **Data usage** per day (Wi-Fi vs mobile) and per website.
- **Auto-retry** when the network comes back, and a **"when all downloads finish"** action (notification, sound, or a button to turn off internet — Android doesn't allow apps to switch it off themselves).

**Adverts never downloaded instead of the video (v3.5)** — page video finder
- The hidden page player doesn't load ad servers (Google IMA / DoubleClick ad tags, 2mdn, FreeWheel, SpotX and 60+ others), so most players skip straight to the video. The ad SDK itself still loads, so pages don't break.
- When an advert plays anyway, DDM presses "Skip ad", fast-forwards the advert to its end, and keeps listening until the advert is over ("Skipping an advert…") before deciding which video the page plays.
- Every stream found is measured (HLS / DASH say their length; for MP4 / MOV files DDM reads the file header with 2–5 tiny requests, also when the index is at the end). Only the page's real video is offered — the longest one, with all its qualities (same length) — while adverts, previews and teaser clips are left out. A `<video>` inside an advert container is never used.
- The quality list shows one entry per quality (a direct file first: multi-connection and exact size), real resolutions read from MP4 headers, DASH sizes estimated from bit rates, and the video's length.
- **Tested**: `tools/video-pick-test/run.sh` (38 checks with real FFmpeg files: MP4 with index at start / end, MOV, vertical reels, WebM, no-range servers, DASH, 19 ad / non-ad addresses, advert-vs-video choice) and a Chromium test of the injected scripts (advert detected, skipped and fast-forwarded, real video untouched, look-alike class names like "thread-container" not mistaken for adverts).

**Downloads from Chrome and other browsers open DDM (v3.5)** — Settings › Browser downloads (off by default)
- Chrome, Edge, Brave, Opera, Samsung Internet and other Chromium browsers can't hand downloads to another app, but they list every download they start — with its link — in Android's Downloads list while it is still downloading. With "Catch downloads from Chrome & other browsers" on, DDM watches that list and opens its download popup the moment a browser starts a download. Download → DDM gets it; Cancel → the browser carries on as usual.
- "Stop the browser's copy" (on by default): once DDM's copy has really started, the browser's *unfinished* copy is removed so the file isn't downloaded twice. A finished file is never deleted, and if DDM's download fails the browser's copy is left alone.
- Needs "All files access" (Android 11+) to see other apps' downloads, asked only when you turn it on; "Display over other apps" opens the popup right over the browser (otherwise a "Download with DDM?" notification appears). Keeps working after a restart.
- Firefox (and forks): Settings › Downloads › External download manager → DDM — the popup opens directly. Browsers that ask "Download with…" list DDM for every file type.
- Note: some downloads only work with the browser's own login cookies; DDM can't read those, so for such files tap Cancel and let the browser download it.

**MEGA links (v3.5)** — paste, share or "Open with DDM" any mega.nz link
- **Files**: `mega.nz/file/…#key`, old `mega.nz/#!…!key`, `mega.co.nz`, embed links. DDM reads the real file name and size from MEGA and shows them in the popup (Resume ✓).
- **Folders**: `mega.nz/folder/…#key` (and old `#F!` links, sub-folder links, and links to one file inside a folder). Each file becomes its own download in `Download/DDM/<folder name>`; sub-folders go to `<folder> - <sub-folder>`. Connections, conditions, vault and schedule choices apply to every file.
- **Same engine as normal files**: up to 32 connections with dynamic splitting, speed limit, proxy / Tor, conditions, notifications, scheduler, vault, folder rules. MEGA files are end-to-end encrypted; DDM decrypts every part as it arrives (AES-CTR can start at any byte), so the file on disk is always the real file.
- **Proper resume**: part positions are saved only after the bytes are on storage (fsync), exactly like normal downloads. The download keeps the share link, not MEGA's temporary address, so every Resume (after stop, crash, reboot, network loss) asks MEGA for a fresh address and continues from the same byte. An address that expires mid-download is renewed automatically.
- **MEGA's transfer limit**: when MEGA's free quota is used up, the download stops with a clear message and keeps its progress. Tap Resume later (or on another network) and it continues where it stopped.
- **Integrity**: when finished, DDM runs MEGA's own integrity check (the code built into the link's key) → ✓ verified badge, or a warning notification if the file is damaged.
- Clear messages for removed / taken-down files, wrong keys and links without a key. The key (part after #) never leaves the phone. Password-protected (`#P!`) links aren't supported. "Stream" (play while downloading) isn't offered for MEGA downloads; Play works once finished.
- **Tested**: `tools/mega-test/run.sh` runs the real `Mega.kt` + `MegaDownloader.kt` against a local MEGA stand-in that encrypts files the way MEGA does — 44 checks: byte-identical files (SHA-256) and integrity at sizes 1 B → 24 MB, stop at 43% → resume fetches only the missing part, address expired mid-download, dropped connections, API busy, transfer limit then resume, folder listing / sub-folders / one file in a folder, wrong key, removed file, speed limit.

**Download booster — Wi-Fi + mobile data together (v3.4)** — Settings › Download booster (off by default)
- While on Wi-Fi, DDM asks Android to bring up mobile data for DDM only (other apps stay on Wi-Fi). Every second connection of a download opens over mobile data (its sockets and DNS are bound to the mobile network); dynamic splitting then gives more of the file to the faster network.
- For files over 8 MB that support parts. Never with a proxy, Tor or VPN, and never for Wi-Fi-only downloads.
- Daily mobile-data limit (500 MB · 1 GB default · 2 GB · 5 GB · no limit), "used today" shown; mobile bytes count as mobile data in Data usage.
- If mobile data drops, is switched off, or a server refuses it (links tied to one address), those connections move to Wi-Fi automatically — the download never fails because of the booster. Mobile data is released when no boosted download is running.
- Details show "4 connections on mobile data · 120 MB over mobile data"; the notification shows it too.
- Engine fix found while testing: a connection that ends early now counts as a failed attempt (with a pause) instead of retrying instantly.
- **Tested**: `tools/engine-test/run.sh` runs the real `HttpDownloader.kt` against a local server with separate Wi-Fi / mobile bandwidth (6 + 5 MB/s). Results: file intact (SHA-256) in every case; both networks used (21 + 18 MB); **1.8× faster** than Wi-Fi alone; correct mobile byte count; completes when mobile drops mid-way, is refused (403) or is switched off; stop at 54% → resume fetches only the remaining 18 MB; a changed server file is never mixed; speed limit respected.

**Page video finder (v3.3)** — paste the link of any page where a video plays
1. **Video engine** (yt-dlp): 1,800+ sites with their own extractors, plus its generic finder (`<video>` tags, og:video, JW Player, Brightcove, Kaltura, embedded HLS / DASH…).
2. **What you watched in DDM's browser**: while a page plays, the browser quietly records the video streams it loads (HLS `.m3u8`, DASH `.mpd`, MP4 / WebM files) with their Referer and cookies. "Grab media · N found" then offers exactly that video, including after a login or a click on Play.
3. **Hidden page player**: for a pasted link, DDM opens the page in an invisible, locked-down browser, starts the video muted in every frame (presses common Play buttons too), and records the streams the player requests — up to ~28 s.
4. **Embedded players** (iframes from other video hosts) are passed to the video engine with the page as Referer.
- Every stream is checked before it's offered: HLS master playlists become one choice per resolution with an estimated size; DASH qualities are read from the manifest; direct files are size-checked (adverts and tiny previews are dropped). An MP3 option is added.
- Direct files download with the multi-connection, resumable downloader; HLS / DASH are downloaded and merged to MP4 by the video engine (AES-128 encrypted HLS works).
- **DRM-protected** (Widevine / PlayReady / FairPlay) and **live** streams are detected and explained instead of failing silently — they can't be downloaded.
- Works from the Home paste box, Share, the popup over other apps, the tile / bubble, and the browser's Grab media button. The popup and sheet show what it's doing ("Opening the page to find its video…").

**Security center (v3.2)** — Home › shield icon, or Settings › Security center
- **Link safety check** (also shown in the download popup): follows every redirect itself and shows the real destination, the HTTPS certificate (issuer, expiry, TLS version), and warns about lookalike domains (paypa1.com, rn→m, mixed alphabets / punycode), brand names in sub-domains (paypal.com.secure-login.xyz), user@host tricks, https→http downgrades, bare IP addresses, risky TLDs, URL shorteners, program files, double extensions (invoice.pdf.apk), hidden right-to-left characters and type mismatches.
- **File scan**: SHA-256 lookup on VirusTotal with your own free API key (only the fingerprint is sent, never the file), or "Open on VirusTotal" without a key. Optional automatic scan of downloaded programs.
- **APK inspector**: app name, package, version, signer certificate (SHA-256), debug-key warning, every permission (sensitive ones highlighted), and whether it's signed by the **same developer as the app you have installed** (catches fake / modded copies).
- **Checksum verify**: paste a SHA-256 / SHA-512 / SHA-1 / MD5 in the popup or a download's details, or let DDM find a published `.sha256` / `SHA256SUMS` next to archives and programs → ✓ verified badge, or a warning notification on mismatch.
- **Metadata remover**: strips GPS location, camera, dates, author from JPG / PNG / WebP (lossless, keeps orientation and colour profile) and videos / audio (stream copy, no re-encode). In place for downloads, or clean copies to Download/DDM/Cleaned. Optional automatic mode.
- **Private (stealth) downloads**: straight into the vault, temp files in private storage, no gallery / media index, "Private download" instead of the file name in the list and notifications (hidden on the lock screen), never written to history exports or backups.
- **Vault PIN + decoy PIN**: salted PBKDF2-SHA256 hashes only, escalating lock-out after wrong PINs (survives clock changes and reboots); the decoy PIN opens a harmless second vault. Add files to the vault from anywhere.
- **Calculator disguise**: the launcher shows a working calculator; your vault PIN followed by "=" opens DDM.

**Download conditions (v3.2)** — per download (popup / details) with defaults in Settings
- Wi-Fi only · Charging only · Pause below a battery level (15–50 %, ignored while charging) · Cool down when hot (caps speed at moderate / severe phone temperature, full speed again when cooled).
- A download that can't run waits in the queue with the reason shown ("Waiting for Wi-Fi", "Battery below 20%", "Waiting for network") and continues by itself from where it stopped.

**Resume (hardened in v3.2)**
- Part positions are saved only after the bytes are flushed to storage (fsync), and the exact position is saved when you stop — a resumed file can't contain holes, even after a crash or power loss.
- The server's ETag / Last-Modified is remembered; parts are requested with `If-Range`, so a file that changed on the server is never mixed with the old one (DDM restarts it cleanly).
- Every part checks the server sent the bytes it asked for (Content-Range); a part split mid-flight never writes past its end.
- Single-connection downloads resume too (Range append) when the server allows it.
- Going offline no longer fails a download: it waits and continues when the network is back (doesn't use up an automatic retry).
- Torrents save libtorrent resume data every 30 s and on stop (instant resume, no full re-check), remember unticked files across restarts, and wait properly for the torrent to be added.
- Videos keep their `.part` files and continue (`--continue`).
- Optional: "Continue unfinished downloads on start" (Settings › Download conditions).

**Also (v3.8)**: no ads at all; video qualities appear as soon as they are read (the popup opens straight away with "Best"); your login in DDM's browser is used for Instagram / Facebook videos; Settings › User agent.

**Also (v3.7)**: X-ray (look inside ZIP / APK / 7z / RAR / TAR / ISO / torrents / setup files before downloading), a browser that opens on an empty page with tap-to-select-all address bar, screen kept on (dimmed) while formats are searched, engine updates that look after themselves, "Try DDM for Windows".

**Also**: splash screen, About page with dedseec.com, in-app privacy policy, "Rate DDM" prompt, phone + tablet layouts (side rail on wide screens).

## Build it yourself

```bash
git clone https://github.com/officialdedsec/ddm-android.git
cd ddm-android
./gradlew assembleRelease          # APKs land in app/build/outputs/apk/release/
```

Android Studio: open the folder, let Gradle sync, then Build → Generate Signed App Bundle / APK.

**Signing.** Release builds use a keystore from environment variables, and fall back to the debug key
so an unsigned build still installs:

```bash
export DDM_KEYSTORE=/path/to/keystore.jks
export DDM_KEYSTORE_PASSWORD=...
export DDM_KEY_ALIAS=...
export DDM_KEY_PASSWORD=...
```

Never commit the keystore. The build workflow reads the same values from repository Secrets, named:

| Secret | What it is |
|---|---|
| `DDM_KEYSTORE_BASE64` | the keystore itself: `base64 -w0 keystore.jks` |
| `DDM_KEYSTORE_PASSWORD` | |
| `DDM_KEY_ALIAS` | |
| `DDM_KEY_PASSWORD` | |

Without them the workflow still builds, signing with the debug key — useful for testing, but those
APKs cannot update an existing install, because Android requires the signature to match.

A tag build **refuses to publish** without the release key, so a release can never go out signed with
a throwaway key.

## Releasing (maintainers)

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Write `RELEASE-NOTES-<version>.md` (it becomes the release text).
3. Commit, then run `.\release.ps1` (Windows PowerShell). It checks everything, pushes `main`, pushes the
   tag `v<version>`, and GitHub Actions builds, signs and publishes the release with all APKs and
   checksums. Nothing is uploaded by hand.

## Test checklist
1. Direct file (e.g. a Linux ISO): watch connections in the notification, Stop, kill the app, Start → it resumes.
2. Video link: format picker shows Video + sound / Video only / Audio only; MP3 converts.
3. Paste 3 links at once → batch sheet.
4. Magnet: Start, Stop, Force start, file selection, sequential.
5. Status saver: both apps, Allow access, preview, Save all.
6. Settings › Proxy & Tor with Orbot installed.
7. Tools: compress a video (check size reduction), 7z with password, extract it again.
8. Files › ⋮ › Export history, uninstall-reinstall, Import history.
9. Rotate / tablet: side rail appears.
10. Share a link from another app → the popup appears over that app; change name/folder/connections, Download.
11. Copy a link, tap the Quick Settings tile / bubble → popup.
12. Scheduler: set start in 2 minutes, add a download "At scheduled time", close DDM → it starts.
13. Settings › Speed test → Use N connections.
14. Details › Stream on a video file while it downloads; Play a finished video; Move to vault → unlock vault → open.
15. TikTok link → popup shows "No watermark" qualities; check the saved video has no logo.
16. Tools › Compress video › Target size 100 MB on a ~1 GB video.
17. Files tab shows file icons / thumbnails; finishing and failing downloads play the DDM sounds.
18. Tools › MP3 · Trim · GIF. Settings › Duplicate finder. Widget on the home screen. Backup → Restore.
19. Security center › Check link with `http://paypa1.com`, a bit.ly link and a normal https link → Dangerous / notes / Looks safe.
20. Download an APK you already have installed (e.g. from the developer's site) → Details › Inspect APK says "Same developer"; scan with your VirusTotal key.
21. Download an ISO that publishes a `.sha256` → "✓ verified" in the list; paste a wrong checksum in Details › Verify → mismatch.
22. Download a phone photo with GPS → Remove metadata → Details shows what was removed; open it in a gallery: no location.
23. Popup › Private download on → it never appears in the gallery, notification says "Private download", file is in the vault.
24. Set vault PIN + decoy PIN; decoy opens an empty vault; 5 wrong PINs lock it. Turn on the calculator disguise, type PIN = → DDM opens.
25. Conditions: Wi-Fi only, then switch to mobile data → "Waiting for Wi-Fi", back on Wi-Fi → continues from the same %. Charging only with the charger unplugged. Airplane mode mid-download → "Waiting for network" → continues.
26. Resume: start a big file, force-stop DDM from Android settings, open DDM, Start → it continues from the saved %; check the finished file's checksum.
27. Paste a news / blog page with an embedded MP4 → qualities appear, downloads with many connections.
28. Paste a page with an HLS player (most video sites) → 1080p / 720p / 480p choices with sizes → MP4 plays.
29. Open a page in DDM's browser, log in if needed, press Play → "Grab media · N found" → download.
30. Paste a Netflix / Prime page → clear "protected with DRM" message; a live stream → "live broadcast" message.
31. Settings › Download booster on, Wi-Fi + mobile data on, download a 500 MB file → Details shows connections on mobile data; faster than with the booster off. Turn mobile data off mid-way → it continues on Wi-Fi. Data usage shows the mobile part.

## Security review (done before release)
- File sharing limited to `Download/DDM`, app storage and cache (FileProvider paths).
- "Delete file" only removes files inside DDM's own folders, even for imported history.
- Archive extraction blocks path tricks ("zip slip").
- Links from other apps never start downloads without a tap; `file://` intents are ignored.
- Video engine only receives `http(s)` links (prevents option injection); imported history is validated.
- Header values can't inject new headers (CR/LF rejected).
- Browser pages can't read local files or content; no JavaScript bridges.
- Notification buttons use immutable PendingIntents; receiver and helper screens aren't exported.
- No backup of app data (`allowBackup=false`); settings, including proxy password, stay in private app storage.
- Tor mode resolves host names through Tor (no DNS leaks).
- Download popup only takes text from other apps (never headers or file paths) and never downloads without a tap.
- Player and vault screens aren't exported; the player only opens DDM's own files, vault files or the http(s) link of one of your downloads.
- Vault: app-private storage, biometric / screen-lock prompt, FLAG_SECURE (no screenshots or recent-apps preview), relocks when you leave.
- FFmpeg runs with an argument list (no shell); only DDM's files or private cache copies are passed in.
- Folder names and rule folders are sanitised so they can't point outside Download/DDM; backups are size-limited and only known settings are restored.
- Scheduler and widget broadcasts use immutable PendingIntents to non-exported receivers; the boot receiver only re-arms alarms.
- v3.2: MainActivity is no longer exported (the launcher uses an alias), so other apps can't send it "open file" commands.
- v3.2: the SOCKS proxy password is only given to the SOCKS proxy's own login request, never to a website's password prompt.
- v3.2: refreshed links must be http(s); imported history fields (checksums, validators, conditions) are validated; private downloads are excluded from exports and backups.
- v3.2: vault / private files have no path in the download list, notifications or widgets — they open only through the locked vault.
- v3.2: VirusTotal keys are validated (64 hex) before use and are excluded from backups unless you tick the box; only SHA-256 fingerprints are sent.
- v3.2: metadata cleaning writes to a temp file and swaps it in, so a damaged file never replaces the original; parsers are bounds-checked against malformed images.
- v3.3: the hidden page player has no JavaScript bridge and no file / content access; pop-up windows, other apps (intent:, market:), camera / mic / location requests and redirects of the page to other sites are blocked; it is removed as soon as the search ends.
- v3.3: only Referer, Origin, User-Agent and Cookie are copied from a page to its video download (single-line values only), cookies only for the stream's own address, and cookies are never written to history exports or backups.
- v3.2: PINs are stored as salted PBKDF2 hashes in a separate preferences file, compared in constant time, with lock-out.

## Known limits
- Android 15+ allows a data-sync background service about 6 hours per day; DDM stops cleanly and you tap Start to continue.
- YouTube changes often; if YouTube links fail, use Settings › Update video engine. Recent yt-dlp versions may need extra components for some YouTube videos.
- Many torrent peers can't be reached over Tor (Tor carries TCP only).
- Background clipboard reading is blocked by Android 10+, so the popup opens when the link reaches DDM (Share, tile, bubble, notification, "Open with", browser, QR) — not the instant you copy.
- The scheduler starts on time with "Alarms & reminders" allowed (Android 12+); otherwise Android may delay it a little.
- ZIP / 7z can't shrink videos, music, photos or APKs much (they're already compressed); only re-encoding (video target size, image and audio compression) gives 1 GB → 100 MB-type savings, with some loss of quality. The shorter the target, the lower the quality — for a long video a very small target ends at 360p.
- TikTok sometimes changes or blocks its API; if TikTok links fail, use Settings › Update video engine. Photo slideshows aren't supported by the video engine.
- The package name changed to `com.dedseec.ddm`, so this installs as a new app next to older test builds (uninstall those first).
- Uninstalling DDM deletes the vault (it's private app storage) — move files out first.
- Download booster: needs mobile data switched on and a SIM with data; some phones / operators block mobile data while Wi-Fi is connected, and then downloads simply stay on Wi-Fi. The speed gain depends on both connections and on the server (some limit connections per user). Operator data charges apply. The local test proves the engine logic; the Android network binding needs your test on a real phone (checklist 31).
- Page video finder: DRM-protected services (Netflix, Prime Video, Disney+, paid TV apps…) can't be downloaded by any legitimate app, and live broadcasts aren't recorded. Pages that need a login or a captcha must be opened in DDM's browser first (then Grab media). Some sites block automated players; finding a video on an unknown page uses some data (the video plays for a few seconds, muted) and takes up to ~30 s.
- The calculator disguise hides the icon only: download notifications still say DDM, and anyone who opens DDM's app info page can see its real name.
- If you forget the vault PIN while the disguise is on: share any link to DDM, tap "Open DDM" in the popup, and turn the disguise off (vault files stay protected by the PIN / fingerprint).
- Waiting downloads keep the foreground notification; Android 15's 6-hour daily limit still applies.
- Video downloads apply the cool-down speed cap when they start (the video engine can't change speed mid-way); file and torrent downloads adjust live.
- The APK inspector can only compare with installed apps that Android lets DDM see (apps with a launcher icon).
- RAR extraction isn't included (no open-source RAR 5 decoder for Android).
- The built-in browser's own pages aren't proxied; the downloads it hands to DDM are.

## Licences
yt-dlp (Unlicense), youtubedl-android (GPL-3.0), FFmpeg (LGPL/GPL), libtorrent (BSD), libtorrent4j (MIT), OkHttp, Coil, AndroidX Media3 / Biometric, Commons Compress (Apache-2.0), XZ for Java (0BSD), ZXing Android Embedded (Apache-2.0).
Because youtubedl-android is GPL-3.0, publish this app's source code when you distribute the APK.

---

<p align="center">
  <b>💻 Using a PC too? Get <a href="https://github.com/officialdedsec/ddm">DDM for Windows</a> — same project, built for the desktop.</b>
</p>

<p align="center">
  <sub>Made by <a href="https://dedseec.com">DedSec Cyber Security Research Institute</a> · GPL-3.0 · free, for everyone</sub>
</p>
