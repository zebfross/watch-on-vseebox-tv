# Ember (Android TV app)

A native Android TV app for the box, on this site's API: your lists, search,
and one-press launch into Heat VOD's own title page. Kotlin + Compose for TV.
Sideloaded, not on the Play Store. Design: Stitch project "CineMetrics Search
Engine", screen "Android TV - Watchlists & Lists Manager"
(`docs/design/tv-watchlists.{png,html}`).

## Build

Needs the Android SDK (`local.properties` → `sdk.dir`) and JDK 17+ (Android
Studio's bundled one works):

    export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    ./gradlew assembleRelease                                  # → app/build/outputs/apk/release/app-release.apk
    ./gradlew assembleDebug -PemberApi=http://10.0.2.2:8080    # against the local dev server, from an emulator

To compare the two builds on one box, `./gradlew assembleSideloadRelease
assemblePlayRelease -PemberSideBySide` makes the Play one its own app
("Ember (Play)", `app.ember.tv.play`, signing in as "Ember TV (model, Play)"),
installed beside the website one. Testing only: the real Play build keeps
`app.ember.tv`.

`emberApi` defaults to https://watchonvseebox.com. Release builds are signed
with the debug key for now.

## How it works

- **Sign-in, from a phone:** the TV calls `POST /api/tv/pair` and shows a QR
  code of `/tv?code=…` plus the code itself. On the phone, the site's /tv page
  asks you to sign in if needed (email login and Google/GitHub both come back
  via `?next=`), then "Connect TV". Meanwhile the TV asks
  `POST /api/tv/pair/claim` every 3 s and, once approved, gets a personal API
  key named "Ember TV (model)", made at that moment (re-pairing replaces it).
  Codes last 10 minutes and the TV fetches a fresh one when one runs out.
  Server side: `server/src/server/tv_pairing.gleam`, `tv_pages.gleam`.
- **Sign-in, with the remote:** "Use email and password instead" still works:
  the app signs in, makes the same named key from that session, and signs the
  session out again.
- **API:** the internal `/api/…` endpoints with `Authorization: Bearer wovb_…`
  (lists, list titles, title detail, search). Lists can't be reordered: the
  server keeps newest-first.
- **Heat VOD launch** (`launch/`): Heat VOD's exported `DetailActivity` takes a
  `load_datas` parcel of its own `com.chuangkevideo.bean.Movie` (kept by name
  in ProGuard). Heat VOD has to sign in through its splash first, so we start
  the splash, then the title once Heat VOD's home screen is up. Ember sees
  that with Usage access (`launch/HeatVodReady.kt`), asked for the first time
  a Heat VOD title is played (Not now: never again); without it, the title
  opens a fixed 4.5 s after the splash. That second start happens from the
  background, which Android 10+ blocks except within ~10 s of the app's own
  activity starting, so each launch goes through a fresh invisible
  `HeatVodLaunchActivity`. Fallback: Heat VOD's search with the title typed in.
- **VOD Ultra** only exports its splash, so "VOD Ultra" just opens the app.

## Testing on an emulator

There's no Android TV system image installed; a 1920×1080, 320 dpi AVD on the
phone image (`Ember_TV_Test`) works for layout and D-pad testing:

    emulator -avd Ember_TV_Test -port 5560 -no-window -no-audio &
    adb -s emulator-5560 install -r app/build/outputs/apk/debug/app-debug.apk
    adb -s emulator-5560 shell input keyevent KEYCODE_DPAD_DOWN   # drive it with the remote keys
    adb -s emulator-5560 exec-out screencap -p > shot.png

## Crashes

Ember saves a crash report when it crashes (`crash/CrashReporter.kt`) and
sends it to `POST /api/app/crash` the next time it starts. The admins read
them at `/admin/crashes`, grouped by what crashed (`server/crashes.gleam`).

Release builds are shrunk by R8, so traces name classes like `Y.o.a`.
`scripts/release_ember.py` keeps each release's mapping
(`data/app/mappings/ember-<code>-sideload.txt`, and on the droplet); decode a
trace with it:

    scripts/decode_crash.py 3 < trace.txt
    scripts/decode_crash.py --mapping app/build/outputs/mapping/sideloadRelease/mapping.txt < trace.txt   # your own build

For the Play build, upload its mapping in Play Console too
(`app/build/outputs/mapping/playRelease/mapping.txt`).

