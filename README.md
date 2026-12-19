# App Volume for Android TV

Set a volume for each app on your Android TV. Netflix always opens at 60, YouTube at 30, and everything else
goes back to the volume you last left it at.

- **Any app, media apps first.** The settings screen lists every app on the TV, including apps you install later,
  in three groups: *Your settings* (the apps you have set, the latest change first), *Media apps* (video and music
  apps it detects), then *Other apps*.
- **Three choices per app:** *Remember my last volume*, *Always the same volume* (0–100), or *Don't change the
  volume*. Apps you haven't set follow a default, which is *Remember*. Home screens and system settings never
  change the volume unless you set them.
- **However the app opens:** a remote button, the home screen, the app list, or a link from another app.
- **Once, on the way in.** The volume is set when the app comes to the front. After that the remote works as
  usual.
- **Tiny and private.** Under 50 KB. No internet permission and no ads. It sees only *which* app is on screen,
  never what is on it. It never touches the remote's buttons, so holding volume up or down still works.

## Install

1. Download `app-volume-<version>.apk` from [Releases](../../releases).
2. Install it with [adb](https://developer.android.com/tools/releases/platform-tools) (Developer options →
   USB or network debugging on the TV):

   ```
   adb connect <tv-ip>:5555
   adb install app-volume-1.0.0.apk
   ```

3. Turn it on. On most TVs: **Settings → Accessibility → App Volume → On**. Android 13 and later block that
   switch for apps installed outside the Play Store, so use adb instead:

   ```
   adb shell settings put secure enabled_accessibility_services io.github.omaralkhamis.appvolume/io.github.omaralkhamis.appvolume.VolumeService
   adb shell settings put secure accessibility_enabled 1
   ```

   That line replaces the list of enabled accessibility services. If you already use another one, read the list
   first (`adb shell settings get secure enabled_accessibility_services`) and join the entries with `:`.

4. Optional, recommended: let App Volume turn itself back on. Android switches an accessibility service off when
   its app is force-stopped (Settings → Force stop, or a "cleaner" app). With this permission, opening App Volume
   once turns it back on:

   ```
   adb shell pm grant io.github.omaralkhamis.appvolume android.permission.WRITE_SECURE_SETTINGS
   ```

5. Open **App Volume** from the app list and choose a volume for each app.

### How media apps are detected

An app counts as a media app when it declares the Play Store *video* or *audio* category, offers a media browser
service or a media-button receiver (how players talk to the system's media controls), or opens video or audio
files. A short built-in list covers big streaming apps that declare none of these (Netflix, YouTube, Prime Video,
Disney+, Shahid and others). Any app can be set whichever group it is in.

## Soundbars and AV receivers (HDMI ARC / eARC)

When sound goes to a soundbar over HDMI ARC, the TV controls the soundbar's volume over HDMI-CEC. Many soundbars
accept only *volume up* and *volume down* there, not "go to 60". App Volume handles that by pressing volume up or
down for you, carefully:

- **Every press confirmed.** The first press goes alone and must be confirmed: the TV has to show the soundbar's
  new level, which proves it is following the soundbar's real level. Then the rest go at once: the soundbar works
  through them at its own pace and reports its new level at the end. If it doesn't get there in time, the run
  stops, and if it is a press or two short it sends just those.
- **Never past the target, never more presses than the distance.** It stops as soon as it reaches or passes the
  level, and never sends more presses than the number of steps between the two levels.
- **Your remote wins.** If the volume moves the other way, or further than App Volume pressed, it stops.
- **Muted means hands off.** A muted TV (or a level of 0) is left alone: no presses, so it never unmutes your
  soundbar, and 0 is never remembered as an app's level.

It is not instant: a soundbar tested with this app takes about 3.8 presses a second over HDMI-CEC, so 35 → 60
takes about 7 seconds, with the TV's volume bar showing the progress. Presses already sent can't be called back:
if you mute during a climb, the remaining volume-up presses still reach the soundbar and most soundbars unmute on
volume up. Switching apps while muted is always safe. TVs with their own speakers, and soundbars that accept a
level, change at once.

### If the TV's volume bar disappears

App Volume reads the level the TV shows in its volume bar. Some TVs stop following the soundbar's level after the
soundbar drops off HDMI and reconnects: the volume bar disappears and apps only ever see 100. App Volume then
cannot see a level and does nothing. Restarting the TV with the soundbar on brings the volume bar, and App Volume,
back.
## How it works

App Volume runs an accessibility service that listens only for *window state changes*. When the window in front
belongs to a different app (an activity of an app you can open, not a dialog, a volume panel or a keyboard), it:

1. stores the current volume for the app you left, if that app is set to *Remember*;
2. sets the volume for the new app, if it has a fixed level or a remembered one.

The service asks for no capabilities: no key filtering, no screen content, no gestures. Settings are kept on the
TV in the app's own storage.

## Uninstall

`adb uninstall io.github.omaralkhamis.appvolume`, or Settings → Apps → App Volume → Uninstall.

## Build

Needs JDK 17 and the Android SDK (platform 34).

```
./gradlew testDebugUnitTest lintDebug assembleRelease
```

A signed release needs a `keystore.properties` at the project root (`storeFile`, `storePassword`, `keyAlias`,
`keyPassword`); without it the release build is unsigned and `assembleDebug` gives an installable debug build.

## Licence

MIT. See [LICENSE](LICENSE).
