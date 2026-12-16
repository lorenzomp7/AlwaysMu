# AlwaysMu

An Android app that keeps **the music always on**.

At regular intervals (**from 10 seconds to 1 hour**, default 30 s) it checks whether a music app is playing.
If nothing is playing, it opens the chosen app, presses **play**
and sets the chosen **volume**.

Requires Android 8.0 or later (API 26). [Versione italiana](README.it.md)

> The app's interface is in Italian. Labels in *italics* below are translated; the Italian label
> shown in the app is given in brackets where it helps.

## Getting started

On first launch a **guided setup in three screens** walks you through it: pick the app to
launch, grant the permissions (*Notification*, *Display over other apps*, *Battery unrestricted*,
and *Notification access* in the full version only) and tap *Start AlwaysMu*. *Later* closes it at
any time: it does not come back and changes no setting.

## Supported apps

Spotify, Amazon Music, Deezer, Tidal, Apple Music, YouTube Music, SoundCloud, Qobuz,
Idagio, Mixcloud, Audiomack, Bandcamp, Brave Browser. The **"App to launch"** field
(*App da avviare*) opens a bottom panel with search, where you can pick any installed app or the
*phone's default music app*. In the panel, apps are split into *Catalog apps*,
*Controllable without opening* and *Other apps*.

The "is music playing?" check works for any app that is playing audio.

## Features

- Choice of music app (apps that are not installed appear disabled).
- Music volume as a percentage (0–100%):
  - it is set every time AlwaysMu starts the music; if you change it by hand, AlwaysMu
    respects your volume until the next connection (or until the output or the chosen volume changes);
  - with the option *Always set volume on every check* it is reset on every check,
    even after a manual change;
  - with the option *Raise volume gradually* (in *Advanced*, off by default, also settable per
    device) the volume starts two steps below the chosen value and rises one step every half
    second, starting with the music; touching the volume keys yourself stops the rise.
- Periodic check with a foreground service (persistent notification with status and a *Stop checking* button).
  The interval is chosen with the chips *30 s*, *1 min*, *5 min*, *15 min*, *1 h* or with *Custom*
  (from 10 s to 1 hour, with − and +): the value is saved immediately and, while the service is
  active, the check restarts.
- Main screen: an always-visible status icon (stopped, active, music playing with an animated
  check mark), a line *Last check … ago · next in …*, a light vibration on
  *Start*/*Stop*, snackbars with *Undo* instead of confirmation dialogs, content at most
  600 dp wide in landscape. With the system animations turned off there is no check mark and no
  vibration. Less-used options live in the *Advanced* section, collapsed by default.
  TalkBack descriptions are taken care of (status read once, volume keys and slider
  included).
- It never starts music during calls or while the phone is ringing.
- It restarts by itself after the phone reboots, if it was active.
- *Check now* button for an immediate check.
- *Quick Settings tile*: you can add it to the quick settings panel; one tap works as
  *Start*/*Stop*, as in the main screen, even on a locked phone without unlocking it (during a
  pause or a quiet period the tap stops the service; it does not resume or skip the period).
  The subtitle (Android 10+) shows the state: *Stopped*, *Active*, the pause in progress (until
  what time, or until the connection) or the quiet period with its end time ("Quiet period until HH:MM").
  A long press opens the app.
- *Launcher shortcuts*: a long press on the AlwaysMu icon shows
  *Check now*, *Pause 1 hour* and *Stop* in the launcher; you can also save them on the Home screen. They are
  fixed shortcuts of the app, with these safeguards:
  - before the first setup is finished or skipped they do nothing and the notice
    *Finish the setup first* appears;
  - *Check now* with the service stopped does not start it: the notice *AlwaysMu is stopped: tap
    Start checking* appears;
  - *Pause 1 hour* only acts while the service is active: when stopped it does nothing, does not turn it on
    and shows the same notice;
  - *Stop* turns the service off;
  - calls, quiet periods and "ask on connection" apply as usual.

  The actions reach an exported activity, so another app can also send them: this is
  intentional. Shortcuts from earlier versions (*Start*, *Pause 15 min* and those with
  the secret code) saved on the Home screen are disabled and show "Shortcut no longer
  available".
- *Devices*: per-device profiles with app, "open the app first", volume, volume cap,
  wait time and on/off for car, headphones, speakers and the phone speaker (where you choose nothing the
  general settings apply; for *Nothing to resume*, choosing nothing means *Nothing*). The *volume cap*
  (off by default, also for the speaker) makes the chosen volume apply at most up to the cap and, on every check,
  lowers a current volume above the cap, even one raised by hand, without ever raising it; it does not act during calls or ringing
  nor on an excluded device. For
  car, headphones and speakers you can also choose *On connection: Ask* (default *Automatic*):
  on connection AlwaysMu asks with a notification (*Start music* / *Not now* / *Open app*); with no
  answer, or with *Not now*, it does not start the music until the next reconnection; if notifications
  are off it does not start. For car, headphones and speakers you can also choose what to do with the
  *volume on disconnection* (by default it is left untouched): *Restore the previous one* puts the previous
  output back at the volume it had before the connection, only when returning to that output
  (if Android has already put it back, it does not touch it);
  *Save as mine* saves the final volume as that device's volume. For an external
  device (Bluetooth, car, wired) you can also turn on *Re-sync volume on connection*
  (off by default): for headphones that ignore the set volume and play at a level
  different from the one shown, on connection, if the volume is already right, AlwaysMu moves it one step and
  puts it back right away (a brief change may be audible); turn it on only if that device
  behaves this way. With *Ignore quiet periods* that device starts the music even during a
  quiet period. *Forget device* removes a device and *Reset choices* puts the speaker back
  on the general settings: no confirmation dialog, the snackbar has "Undo". Device names
  stay on the phone and are not included in the backup.
- *Quiet periods* (off by default): a list of at most 6 periods, each with start,
  end and days (a new one starts as 23:00–07:00 every day). *Add period* opens the
  *Quiet period* form to fill in; each row has *Edit period* and *Delete period*, which removes the period
  immediately with "Period deleted · Undo". During a quiet period AlwaysMu does not start the music — not even
  with *Check now*, *Resume now* or by answering *Start* to the question on connection, which is not
  shown during the period — but it never stops music that is already playing; the status and the
  tile show "Quiet period until HH:MM". If the end is before the start, the
  period ends the next day and the chosen days are those of the start. A device with
  *Ignore quiet periods* starts the music even during the period. The pause after headphones or the car are disconnected stays
  active; the volume cap applies only to checks triggered by events during the period
  (there are no periodic checks during the period, so a volume raised by hand above the cap
  may stay that way until the next check or the end of the period); "keep this volume"
  and the automatic pause after your own pause are suspended, manual pauses from the notification remain
  possible. When the period ends the check resumes by itself.
- *Restart notice* (always on, channel *Avvio*): if Android denies opening the app in the
  background, a notification *Tap to restart …* opens the app and presses Play with one tap,
  without granting *Display over other apps*. It disappears as soon as music plays or after one minute.
- *Latest commands*: a log of the last 200 events (connections and disconnections by type of
  output, wait after connection, calls, pauses, commands with the method used, outcomes and
  milliseconds from connection to the first note), in a *Log* screen with *Copy* and
  *Share*. It contains the device name, never the address, and stays on the phone (excluded
  from the backup). In the full version with notification access granted, the log adds
  the app session's state changes (playing, paused, loading…) and a
  diagnostic line about the track observed after a successful attempt and after
  the first self-resume after the connection (same track and consistent position, restarted
  from the beginning, back or forward, different track, other app, or comparison not possible): it serves to
  tell whether the app resumes from where it was, without correcting anything and without changing the outcome or the
  remembered method. The reference is the track and position saved at the pause. To compare,
  AlwaysMu reads the title and artist of the chosen app only, from its media session, in memory only
  and only for the comparison: they never end up in the log, the status, the notification or
  the logs; the line only contains the app's package, the outcome code and the resume position
  ("resumed at 45:02"). There is no dedicated option for this diagnostic: in the standard version, and in the full one without notification
  access, no title or artist is read and the line is not written.
- *Remember the method per app* (on by default): for each app it tries first the method that
  worked last time (session, Play from the notification — full version only —,
  resume without opening the app, key to the app,
  system key or opening the app);
  it forgets it after 3 failures in a row and every 10 attempts retries the standard order.
  Opening the app goes first only after 2 successes in a row; before that it stays the second step.
  *Reset methods, log and checks* starts from zero: with no confirmation dialog, the reset
  happens when the snackbar closes, and until then "Undo" cancels it.
- *Page to open* (in *Advanced*, only for Brave and for a browser chosen as "Other app"):
  you can save an **http or https** address (for example a web radio or a playlist) to
  open in that browser when the other commands are not enough, instead of opening the app, and then
  AlwaysMu presses Play if the music has not started yet. Saving is explicit and comes with a
  risk confirmation (the page can replace or reload the open tab and make you lose
  position, playback or unsaved data; the music might still not start);
  *Delete page* disables it immediately, without confirmation, with "Page deleted for … · Undo".
  The question before activating a page stays, because it removes nothing. Only http or https addresses, without a user name or password;
  the address stays on the phone only, outside the backup, and does not end up in the log. Without a
  page AlwaysMu opens the app as usual. With per-device profiles the page of the device's
  effective app applies, but from the main screen you only edit the one of the selected app.
- *Try this app* (in *Music app*): a read-only check screen for the selected
  app — *Check compatibility* tells what the app declares (session, Play from the
  notification, resume without opening, key to the app, system key, opening, empty search,
  chosen page),
  without starting the music and without opening it, and saves the result in a read-only
  *Latest checks* table. In the standard version, without notification access, the session is
  not verifiable and Play from the notification does not apply; in the full version the session
  is visible with access granted and the notification buttons are inspected with access
  granted. Declared does not mean proven: the real outcome is only seen on the phone.
- *Really try the methods* (from the *Try this app* screen, opens *App trial*): really tries,
  one at a time, the methods for starting the music — first with the app closed, then with
  the app in the background — and shows an app × method table with the time to the first note
  (up to 12 steps in the full version, 8–10 in the standard). Up to Android 13 it closes
  the app by itself; from Android 14 it asks you to tap *Force stop* and then *I closed
  the app*. It can be cancelled at any time; at the end it indicates the fastest method.
- *Wake with a paired device* (optional, Android 12+): if you have paired a Bluetooth
  device with Android, its proximity can wake AlwaysMu and, in addition,
  allows opening the app in the background without *Display over other apps*.

## How it starts the music

The initial order of the methods in the full version is **S → N → R → B → K → L**:
media session, **Play from the notification**, resume without opening the app, PLAY
key to the app, system PLAY key, opening the app. In the standard version
Play from the notification does not exist and the order stays **S → R → B → K → L**. The
*remembered method* can change this order: for each app it tries first the method that
worked last time (opening first only after 2 successes in a row),
forgets it after 3 failures in a row and every 10 attempts retries the
initial order. In practice, on every attempt:

1. It presses **play** without opening anything, using the first available method in the
   attempt's order: normally the app's media session (full version).
2. If the first PLAY does not start the music and in the attempt's plan N comes
   before opening (L), the next step is **Play from the notification**,
   before resuming and opening: full version only, with notification access
   granted, AlwaysMu presses Play on the app's notification (with
   media controls or with buttons). It only looks at the buttons of that app's
   notifications (never the content of other notifications), once per attempt and
   never during a call; if the Play button is ambiguous or there is a Pause
   button, it presses nothing.
3. Then it tries to **resume it without opening it** by connecting to its media
   service (like the "resume" button of Android's media controls), if the app allows it and has no active session; then
   the PLAY key sent to the chosen app and the system one.
4. If it still does not play, it **opens the app** — or the **chosen page** for that app, if you
   set one: same cadence and same privilege as opening, and in that attempt the
   empty search is not used — and presses play again. If the app does not declare a handler for
   the page, it opens the app as usual. "Open the app before pressing play" and the remembered
   method do not move the page ahead: play, Play from the notification and resume come first. From Android 14 opening
   uses a PendingIntent with the opt-in for background starts: it keeps and passes on the privileges
   AlwaysMu already has, but **does not create them**. Without *Display over other apps*,
   without a paired companion device and without the app already visible, Android does not
   let it open: in that case AlwaysMu does not try to open blindly and only sends
   the PLAY key. It always shows a notification in the *Avvio* channel instead: tapping it
   opens the app and presses Play, because the tap is the missing privilege, without
   consuming the wait between two openings. During a pause, a call or a quiet period
   the tap does not start the music; the notice disappears as soon as music plays or after one minute.
5. It does not reopen the app within 5 minutes of the previous opening, even if that one ended up
   still loading: in the meantime it only sends the PLAY key. After every opening with no music the wait
   grows (5, 5, 5, 15 and then 30 minutes); it resets when the music starts with the chosen app or
   when you connect headphones or the car.
6. **Without a network** it makes a single attempt (at most one opening of the app): this way downloaded music
   restarts even without the checkbox. If the attempt does not start the music, AlwaysMu waits for the
   network to return with the status "No network: resuming when it returns", with no further attempts or
   openings, even beyond 30 minutes (the wait renews as long as the network is absent). The wait
   for the network applies to all apps except those with *Has downloaded content* (in *Music
   app*); it is saved (`relaunch_offline_until_ms`), so it stays
   even if Android closes AlwaysMu. It is removed whenever the network returns, even after an
   uncertain state, and AlwaysMu rechecks immediately; the network's return removes only this wait, not the
   5 minutes between two openings nor the failure count. The wait for the network does not count as a
   failure and does not trigger the "cannot start the music" notice. Known limit: if the attempt
   is cancelled by an error of the app's session (item 41), the wait for the network does not start.
   With an uncertain network (Wi-Fi never validated) the wait does not renew: it expires after 30 minutes and
   the normal backoff applies. If downloaded music starts late (within 30 seconds of the attempt, or the chosen
   app is recognized), the wait removes itself; beyond 30 seconds it stays, and a foreign audio
   within 30 seconds can cost at most one extra opening.

With the option *Open the app before play* the app is opened right away: useful if "blind" play
starts the audio as if it were a call, with a "closed" sound. If with a Bluetooth device
the audio starts in call mode, AlwaysMu turns on "open the app first" by itself for that
device and says so once with a notification: "For headphones X I open the app first: the audio
was coming out as a call". You can change it in *Devices*.

With the option *Return to Home after start* (in *Advanced*, off by default) AlwaysMu requests the Home screen about a second and a half
after the music has started, but only if AlwaysMu was the one that opened the music app with
the screen on and the phone unlocked. It does not go back to the previous app (for example the
navigation app) without usage-data access and cannot tell whether in the meantime you have
changed app or are using the phone: in that case leave it off. During a call, a pause, a quiet period or
with AlwaysMu in the foreground, Home is not requested.

## To work well (permissions from the main screen)

The *"To work well"* section has one row per permission, with its state (*granted*, *to grant* or
*to grant, optional*) and a *"Grant"* button on the rows not done. At the top the counter
*"N of M done"* (*"All done"* when nothing is missing).

| Row | What it is for |
|---|---|
| AlwaysMu notification | Show the service notification (Android 13+). It is requested from *"Grant"* or *"Start"*, no longer when the app opens |
| Display over other apps | Open the music app while AlwaysMu is in the background (without it, and without a paired companion device, opening in the background is not possible: the Android 14+ PendingIntent does not create the privilege) |
| Battery unrestricted | Prevent Android from closing AlwaysMu while the screen is off |
| Notification access | Full version only: see which apps are playing and press play. For Play from the notification AlwaysMu only looks at the buttons of the chosen app's notifications; it does not read the content of other notifications. With access granted, for the track diagnostic in *Latest commands* it also reads the title and artist of the chosen app's track only, in memory only for the comparison and never saved or shown (see *Latest commands*). Optional, but counted in the total |

The option *Check with the screen off* (on by default) keeps the CPU awake,
so the check stays regular even with the screen off. It uses more battery, except when
it is waiting for headphones or the car or is paused until the connection: it wakes up by itself at connection.

> Note: the music app resumes the last queue or playlist. If there is nothing to resume
> (e.g. freshly installed app or not logged in), it opens the app but may not play. In
> *Devices*, for each device, *Nothing to resume* has three choices:
> *Nothing* (the default), *Play something* (an empty search, like voice
> assistants, once per attempt and after an opening) and *Open a playlist*.

## Building

Requirements: JDK 17+ and Android SDK (platform 35).

```bash
./gradlew assembleStandardDebug assembleCompletaDebug
```

The APKs are in `app/build/outputs/apk/standard/debug/` and `app/build/outputs/apk/completa/debug/`.
For release-like APKs (not debuggable, with the startup profile):
`./gradlew assembleStandardRelease assembleCompletaRelease`, in `app/build/outputs/apk/<flavor>/release/`.

The code is in `app/src/main/java/com/alwaysmu/app/`. The main classes:

- `MainActivity.kt`: interface (app choice, volume, "To work well" section, start/stop)
- `MusicWatchdogService.kt`: foreground service with the periodic check
- `MusicController.kt`: music detection, volume, play commands, opening the app
- `MusicApp.kt`: list of supported apps with their package names
- `MediaListenerService.kt`: media sessions and, for Play from the notification, the buttons of the chosen app's notifications
- `BootReceiver.kt`: automatic restart after boot and after an update

Decision logic lives in pure functions with JVM tests (`app/src/test/`): these are the
`*Policy.kt` classes and similar. The full file map, group by group, and the details of every
behavior are in [`AGENTS.md`](AGENTS.md) and in the documents in [`docs/`](docs/)
(start and commands, volume, rules and pauses, interface, per-device profiles, log and
privacy, music app compatibility). To verify:
`./gradlew testStandardDebugUnitTest`.

## Standard version and full version

Every release contains two APKs:

- **`AlwaysMu-1.0.N.apk` (standard, recommended)**: it does not use notification access.
  Google Play Protect blocks apps downloaded from the browser that ask for it
  ("App blocked to protect your device"), so this one installs normally.
  It detects the music of any app; to restart the music it first tries to resume it
  without opening the app, if the app allows it; then it sends the PLAY key; if it still does not play it opens
  the chosen app and presses PLAY again. AlwaysMu recognizes your pause only on music it started itself or that restarts by itself
  as soon as you connect headphones or the car.
- **`AlwaysMu-1.0.N-completa.apk` (full)**: in addition it uses notification access to see
  media sessions and press play directly on the chosen app, even without opening it.
  It also looks at the buttons of the chosen app's notifications to press Play. With access granted it also writes the diagnostic line
  about the observed track in *Latest commands*, reading the title and artist of the
  chosen app's track only, in memory only for the comparison, never saved or shown and
  with no dedicated option. Play Protect may block its installation.

## Downloading the APK

Every push to `main_claude` (or `main`) starts GitHub Actions (`.github/workflows/build-apk.yml`):
the APK is built and published on the repo's **Releases** page
(`AlwaysMu-1.0.<number>.apk`). Download the latest release and install it on the phone
(you need to allow installation from unknown sources).

The APKs are always signed with the same key (`app/debug.keystore`, a non-secret
debug key), so a new version installs over the previous one. The release APKs
are *release* APKs (not debuggable) and include the startup profile (Baseline Profile), which
makes the app open faster; settings are kept on update.

## "App was denied access" / restricted settings

Android 13+ blocks *Notification access* and *Display over other apps* for apps
installed from an APK. To unlock them: **Settings → Apps → AlwaysMu → ⋮ (top right)
→ "Allow restricted settings"**, then turn on the two permissions.
If you tap *"Grant"* and the permission stays denied, the row itself shows this hint
with the *"Open App info"* button: it appears only after a *"Grant"*, and disappears when the
permission is granted.
