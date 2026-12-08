# LanCam TV

An Android TV app for watching a Hikvision-compatible DVR or NVR on your home network. It talks directly
to the DVR using its IP address, username and password, with no cloud account and nothing leaving
the local network.

Built with Kotlin and Jetpack Compose. Video plays through [LibVLC](https://code.videolan.org/videolan/vlc-android).

## Features

- **Live view, full screen**: video fills the screen; a top strip shows the camera, HD/SD and a clock.
  ▲▼ or CH± change camera, 1–9 jump to a camera, and OK opens a control bar with a camera picker,
  HD/SD stream switching, PTZ, Playback and Multi-view.
- **PTZ**: arrows pan and tilt, CH± zooms, and an on-screen D-pad shows the direction being held.
- **Multi-view**: 4 or 9 cameras at once, in HD (main streams) by default, with an SD switch for TVs
  that can't decode that many HD streams, and paging.
- **Playback**: full-screen video with a timeline (hour ticks, recordings in blue, events in red,
  cursor time). ◀▶ move the cursor, OK plays from it; ±30 s, pause, previous/next event, camera
  and day switching, and four zoom levels from 24 h to 10 min.
- **Events**: a day's detection events (motion, person or vehicle, line crossing, intrusion…)
  from the DVR's alarm log, newest first, filterable by camera. OK plays the recording from just
  before the event. Bursts of motion a few seconds apart are merged into one event.
- **Motion pop-ups**: while the app is open, a card appears when the DVR reports a detection, and
  OK jumps to that camera. Switch them off in Settings.
- **Several DVRs** can be saved. Passwords are kept in Android's encrypted storage
  (EncryptedSharedPreferences, Keystore-backed).
- **Settings**: device info (model, serial number, firmware, MAC address) and hard-disk status.

## How it talks to the DVR

| What | Protocol | Endpoint |
|---|---|---|
| Device info | ISAPI (HTTP + Digest) | `GET /ISAPI/System/deviceInfo` |
| Cameras | ISAPI | `GET /ISAPI/Streaming/channels` (falls back to `/ISAPI/System/Video/inputs/channels`) |
| Snapshots | ISAPI | `GET /ISAPI/Streaming/channels/<ch>01/picture` |
| Recordings | ISAPI | `POST /ISAPI/ContentMgmt/search` |
| Event log | ISAPI | `POST /ISAPI/ContentMgmt/logSearch` (`log.std-cgi.com/Alarm`) |
| Live alerts | ISAPI | `GET /ISAPI/Event/notification/alertStream` (multipart XML, long-lived) |
| PTZ | ISAPI | `PUT /ISAPI/PTZCtrl/channels/<ch>/continuous` |
| Hard disks | ISAPI | `GET /ISAPI/ContentMgmt/Storage` |
| Live video | RTSP over TCP | `rtsp://<dvr>:554/Streaming/Channels/<ch>01` (main) or `<ch>02` (sub) |
| Playback | RTSP over TCP | `rtsp://<dvr>:554/Streaming/tracks/<ch>01/?starttime=…&endtime=…` |

Things worth knowing:

- **Why LibVLC and not ExoPlayer.** Hikvision DVRs leave the `a=fmtp` line out of the SDP for H.265
  streams, and Media3's RTSP client rejects those tracks ("missing attribute fmtp"). VLC reads the
  codec parameters from the stream itself.
- **Picture shape.** "1080P Lite" streams are 960×1080 with half-width pixels, so the video is
  stretched to fill the 16:9 screen, as the Hikvision apps do.
- **Login handling.** The RTSP login is passed to VLC as options rather than inside the `rtsp://`
  address, so it doesn't appear in the system log. Digest auth on the ISAPI side never retries
  rejected credentials, because repeated failures lock the DVR account. The live alert feed stops
  for good on a 401.
- **Times.** DVR times are treated as the DVR's local wall-clock time, even when they carry a `Z`.
- **Playback position.** VLC's clock stays at 0 for these playback streams, so the app counts the
  time spent playing instead.

## Project layout

```
app/src/main/java/com/lancam/tv/
  MainActivity.kt
  data/DvrConfig.kt      saved DVRs and preferences (encrypted)
  net/DigestAuth.kt      HTTP Digest auth for OkHttp
  net/IsapiClient.kt     ISAPI calls, event log, alert stream, RTSP URLs
  player/RtspPlayer.kt   LibVLC player wrapper for Compose (reconnects, timeouts)
  ui/AppRoot.kt          screen navigation and alert pop-ups
  ui/HomeScreen.kt       camera grid
  ui/LiveScreens.kt      full-screen live view, PTZ, multi-view
  ui/PlaybackScreen.kt   playback and timeline
  ui/EventsScreen.kt     event list
  ui/SettingsScreen.kt   device and storage info, alert toggle
  ui/DeviceScreens.kt    DVR list and add/edit form
  ui/Components.kt       buttons, icons, theme
```

## Build

You need JDK 17 and an Android SDK with platform 35 and build-tools 35. Point `local.properties` at
the SDK, for example `sdk.dir=C\:\\Users\\you\\Android\\sdk`, or set `ANDROID_HOME`.

```powershell
$env:JAVA_HOME = "C:\Program Files\Microsoft\jdk-17..."   # your JDK 17
.\gradlew.bat assembleRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`. It is built for ARM
(`armeabi-v7a`, `arm64-v8a`) and signed with the local debug key so it can be sideloaded. Builds from
different computers have different debug keys, so to update an app installed from another machine
you have to uninstall it first.

## Install on an Android TV

Turn on Developer options and USB or wireless debugging on the TV, then:

```powershell
adb pair <tv-ip>:<pairing-port>       # wireless debugging only, once per computer
adb connect <tv-ip>:<port>
adb install -r app-release.apk
```

Some operator TV boxes lock debugging and installing apps from outside the store; those can't be used.

## First run

Add the DVR with its IP address, HTTP port (80) and RTSP port (554), plus a DVR user's name and
password. Events and pop-ups need motion detection (or line crossing or intrusion detection) switched
on for the cameras in the DVR's Event settings.

## Not included

Two-way audio, saving clips or snapshots, viewing from outside the home network, faster-than-normal
playback, and push notifications while the app is closed.
