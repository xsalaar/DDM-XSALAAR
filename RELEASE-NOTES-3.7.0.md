### DDM 3.7.0 for Android

#### New

- **X-ray: look inside before you download.** The download popup has an X-RAY card: tap it to see the
  files inside a ZIP, APK, DOCX, EPUB, 7z, RAR, TAR (also .gz / .xz / .bz2), ISO, torrent or magnet link,
  and what kind of setup an .exe is (32/64-bit, signed or not, NSIS / Inno / 7-Zip / WinRAR installer).
  Only the file's table of contents is fetched, usually well under 1 MB even for a huge archive.
  It warns about programs hidden inside, disguised names like `invoice.pdf.exe`, zip bombs,
  password-protected contents, path tricks and not enough free space.
- **Try DDM for Windows**, from About and Settings.

#### Better

- **Smaller downloads.** Each APK is about 6 MB smaller, the universal one 55 MB smaller, and in-app
  updates now download only the APK for your phone instead of the universal one.
- **Browser** opens on an empty page, ready to type, and tapping the address selects all of it.
- **Catching browser downloads is more reliable**: downloads whose link arrived a moment late are no
  longer missed, phones that silently block pop-ups (Xiaomi, Oppo, Vivo) still get a notification, and
  very quick downloads are caught too.
- **While formats are being found** the screen stays on (dimmed), and DDM comes back to the front when
  they're ready if you switched apps.
- **The video engine keeps itself up to date**: checked every hour while DDM runs, retried after a failed
  update, updated on mobile data once it is a few days old, and updated straight away when a site fails.

#### Ads

- DDM stays free, and is now supported by ads from Start.io (Google AdMob was removed). Ads never see
  the files, links or videos you download. The privacy policy explains what the ad SDK collects.

---

💻 **On Windows?** → [DDM for Windows](https://github.com/officialdedsec/ddm)
