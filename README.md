# Watch on vSeeBox for your TV

The Android TV app of [Watch on vSeeBox](https://watchonvseebox.com), the
independent guide to what's on vSeeBox's apps. Browse and search movies, shows
and live TV on the box, keep your lists, and jump straight into a title in
Heat VOD or VOD Ultra, or a channel in Heat Live and Live Ultra.

Install it on a box from [watchonvseebox.com/app](https://watchonvseebox.com/app/).
This is an independent project, not made or endorsed by vSeeBox or the apps it
works with.

Kotlin + Compose for TV. Licensed under the GPL-3.0 (see `LICENSE`).

## What it does

- **Browse and search** the site's catalog with the remote: ratings, where a
  title is (Heat VOD, VOD Ultra), seasons and episodes, trailers.
- **Your lists and follows**, from your account on the site. Sign in by
  scanning a QR code with your phone, or with email and password.
- **One press to watch:** opens the title, episode or channel in the app that
  has it.
- **Autopilot** (an accessibility service, optional): presses the buttons the
  other apps need, such as VOD Ultra's search, Play and its audio and subtitle
  menus, or Heat Live's channel number.
- **Play on TV:** pick something on the website on your phone and it starts on
  the TV.
- **Live TV reminders:** games and shows you follow pop up a minute before they
  start; OK switches to the channel.
- **Watched episodes:** episodes you start are marked, and a show opens on the
  next one.

## Build

Needs the Android SDK (`local.properties` → `sdk.dir`) and JDK 17+ (Android
Studio's bundled one works):

    export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    ./gradlew assembleSideloadDebug                                   # → app/build/outputs/apk/sideload/debug/
    ./gradlew assembleSideloadDebug -PemberApi=http://10.0.2.2:8080   # against a local server, from an emulator

Two flavours:

- `sideload`, the one on the website: updates itself, has the autopilot.
- `play`, for Google Play, whose policies allow neither.

`-PemberTestCopy` builds a test copy (`app.ember.tv.test`) that installs beside
the real app, without touching it.

Release builds are signed with the key named in your
`~/.gradle/gradle.properties` (`emberKeystore`, `emberKeystorePassword`,
`emberKeyAlias`, `emberKeyPassword`), or the debug key without them. Only
builds signed with the project's own key can update the published app; yours
install as a separate copy.

`installer/` is "Watch on vSeeBox Installer", what the website's Downloader
code fetches: it installs the app the way a store does, so Android lets its
autopilot run.

## How it works

- **The API:** the site's `/api/…` endpoints, with `Authorization: Bearer
  wovb_…`: a personal key made when the TV signs in. The public part is
  documented at [watchonvseebox.com/developers](https://watchonvseebox.com/developers).
- **Sign-in from a phone:** the TV asks `POST /api/tv/pair` for a code and
  shows it as a QR code of `/tv?code=…`. Approving it on the phone gives the
  TV its key (`POST /api/tv/pair/claim`, asked every few seconds).
- **Heat VOD** (`launch/`): its exported `DetailActivity` takes a `load_datas`
  parcel of its own `com.chuangkevideo.bean.Movie`, rebuilt here field for
  field (kept by name in ProGuard). Heat VOD has to sign in through its splash
  first, and that splash finishes by starting its home screen, which covers a
  title opened early: the app starts the splash and opens the title only once
  it can see that the splash is done (the autopilot's window events, or Usage
  access), never on a timer. That second start comes from the background,
  which Android 10+ allows only just after the app's own activity starts, so
  each launch goes through a fresh, invisible `HeatVodLaunchActivity`.
- **VOD Ultra and the Live apps** only export their splash screens: the
  autopilot (`launch/UltraAutopilot.kt`, `LiveTuner.kt`) finds the title or
  types the channel number on screen. Without it, the app opens them and says
  what to press.
- **Play on TV and reminders** (`launch/PlayListener.kt`,
  `LiveReminders.kt`): a foreground service, started at boot and after
  updates, holds a long-polling request to the site for titles sent from the
  website, and asks every few minutes what you follow is starting soon.
  Reminders are drawn by the autopilot over whatever's on screen.

## Testing on an emulator

A 1920×1080, 320 dpi AVD on a phone image works for layout and D-pad testing:

    emulator -avd <your AVD> -no-audio &
    adb install -r app/build/outputs/apk/sideload/debug/app-sideload-debug.apk
    adb shell input keyevent KEYCODE_DPAD_DOWN   # drive it with the remote's keys
    adb exec-out screencap -p > shot.png

Button presses sent with `adb shell input` don't reach accessibility services,
so the autopilot only sees real remote (or keyboard) presses.

## Crashes and reports

The app saves a crash report when it crashes (`crash/CrashReporter.kt`) and
sends it to `POST /api/app/crash` the next time it starts. Settings → Report a
problem sends the box's details and the app's recent log
(`data/Diagnostics.kt`), then shows a QR code to describe the problem from a
phone. Release builds are shrunk by R8; each release's mapping is kept to
decode its traces.

## Contributing

Issues and pull requests are welcome. Test on a box (or an emulator) with the
remote's D-pad: everything has to work without a touchscreen.
