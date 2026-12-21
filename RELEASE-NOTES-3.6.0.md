### DDM 3.6.0 for Android

**[Which APK?](https://github.com/officialdedsec/ddm-android#install)** — take the universal one if unsure.

#### New

- **Updates itself.** A new release here is offered inside the app, downloaded and installed on a tap.
  The APK is refused unless its SHA-256 matches the release and it is signed by the same key as the
  copy already installed — so a tampered file never reaches Android's installer.
- **Android 9 support.** Was Android 10 and up.
- **Full screen** in the player: double-tap, or the button.

#### Faster

- **Sharing a link shows the qualities in about five seconds, or shows something anyway.** The engine's
  start-up cost is now paid quietly in the background at launch instead of on your first share, answers
  are remembered for ten minutes, and the search is given a deadline — if a slow site overruns it, you
  still get a working "Best available" choice rather than a spinner. The full list keeps loading behind
  the scenes, so the same link a moment later is instant.

#### Better

- **The floating bubble** is smaller and see-through, shows the live download percentage in a filling
  ring, and goes back to its resting state when everything is finished. Paused and failed downloads
  each look different, so a bubble stuck at 40% is never mistaken for one still working.
- **Finds video on more sites.** Pages that serve video from an address with no file extension — which
  is most big sites — used to show nothing at all. DDM now asks the server what it is sending.
- **The browser opens on dedseec.com.**
- Release builds are shrunk with R8.

#### Fixed

- A crash on Android 9 when a browser download was taken over.
- GPS detection in the metadata cleaner used an Android 10 call on Android 9.

---

💻 **On Windows?** → [DDM for Windows](https://github.com/officialdedsec/ddm)
