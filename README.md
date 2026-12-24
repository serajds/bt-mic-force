<img src="docs/logo.svg" width="112" alt="Origami headset logo">

# BT Mic Force

An Android app that makes your phone use your **Bluetooth headset's microphone** instead of the built-in one, and switches it back whenever the system changes it.

Many apps, such as voice message recorders, keep using the phone's own microphone even when a headset is connected. BT Mic Force keeps the headset selected as the system's communication device, so those apps record from it.

**No root. No ads. No internet permission.**

[العربية](#arabic) · [Common questions](#common-questions)

<p>
  <img src="docs/screenshot-en.png" width="280" alt="Main screen in English, with the headset mic locked">
  <img src="docs/screenshot-ar.png" width="280" alt="Main screen in Arabic, ready and waiting for an app to record">
</p>

## Features

- **One switch** to lock the microphone to your headset (Bluetooth SCO or BLE Audio).
- **Keeps music quality:** the headset mic is used only while an app is recording. Turn this off to keep the mic locked all the time.
- **Starts automatically** when your headset connects, even if the app is closed. You can turn this off.
- **Automatic recovery:** if the system or another app changes the route, the app restores it and logs the event.
- **Stays with your headset:** if it disconnects, the app returns audio to the system and turns itself off after 10 seconds. It never jumps to another device, such as a smartwatch.
- **Quick Settings tile** to turn it on or off without opening the app. Add it from the app (Android 13 or later) or by editing your Quick Settings panel, and look for the headset icon.
- **5-second mic test** that records, plays back, and tells you which microphone was really used.
- **Live log** that also shows when another app is recording, and from which microphone. Share it with one tap when reporting a problem.
- **Headset picker** when more than one headset is connected.
- **Persistent notification** with the headset name and a Stop button.
- **English and Arabic**, with full right-to-left support and a light, origami-inspired paper design.

## Install

Requires **Android 12 or later** and a Bluetooth headset with a microphone.

1. Download `BTMicForce.apk` from the [latest release](../../releases/latest).
2. Open it on your phone and allow installation from this source if asked.
3. Open the app and grant the permissions.
4. Connect your headset and turn on **Force headset mic**.

Run the mic test once with the switch off and once with it on. The reported microphone should change to your headset.

<a id="arabic"></a>

<h2 dir="rtl">بالعربية: واتساب يسجل من مايك الهاتف وليس من السماعة؟</h2>

<p dir="rtl">إذا كانت سماعة البلوتوث متصلة وتسمع الصوت منها، لكن الرسائل الصوتية تُسجَّل من ميكروفون الهاتف، فهذا التطبيق يحل المشكلة. يجعل هاتفك يستخدم مايك السماعة أثناء التسجيل، ثم يعيد الصوت إلى جودته الكاملة بعده.</p>

<ul dir="rtl">
  <li>مجاني ومفتوح المصدر، دون روت أو إعلانات أو اتصال بالإنترنت.</li>
  <li>يعمل تلقائياً عند ربط السماعة، ويتوقف عند فصلها.</li>
  <li>واجهة عربية كاملة، واختبار يخبرك أي مايك استُخدم فعلاً.</li>
</ul>

<p dir="rtl"><b>التثبيت:</b> نزّل الملف <a href="../../releases/latest">BTMicForce.apk من آخر إصدار</a>، وافتحه على هاتفك، وامنحه الأذونات، ثم اربط السماعة وشغّل «تفعيل إجبار مايك السماعة». يحتاج إلى أندرويد 12 أو أحدث.</p>

<p dir="rtl">تختلف النتيجة حسب الهاتف، وقد لا يؤثر التطبيق في المكالمات العادية.</p>

## Permissions

| Permission | Why it's needed |
|---|---|
| Nearby devices (`BLUETOOTH_CONNECT`) | Run the background service and read the headset's name and type |
| Microphone (`RECORD_AUDIO`) | The built-in mic test only. The recording stays in memory and is never saved |
| Notifications (`POST_NOTIFICATIONS`) | Show the status and the Stop button |

## Limits

- **Results depend on the phone.** WhatsApp voice messages work on the author's phone, but manufacturers handle audio routing differently.
- **Regular phone calls**, and apps that choose a microphone themselves, may ignore the routing. A normal app can't override them; that may need Shizuku/ADB or root, which this app doesn't use.
- **Sound quality drops while recording**, because classic Bluetooth can't deliver full music quality and the mic at the same time.
- **The first second of a recording may come from the phone's mic** while Bluetooth switches over. To avoid this, turn off **Keep music quality**; music will then stay in call quality.
- **Smartwatches, cars and speakers never start the app automatically.** It goes by the device type each one reports, so a headset that reports the wrong type must be picked by hand once.
- **Battery savers can stop the service.** On phones such as Samsung and Xiaomi, exclude the app from battery optimization if it stops by itself.

## Common questions

### Why does WhatsApp record voice messages from the phone's mic instead of my Bluetooth headset?

Playing sound through a headset and recording from it are separate Bluetooth connections. Many apps never ask Android for the second one, so they record from the phone even while you hear audio in your headset. BT Mic Force makes that request for them.

### My Bluetooth headset mic works in calls but not in voice messages. Why?

Calling apps switch the headset to call mode themselves. Voice message recorders often don't. That is the case this app is made for.

### WhatsApp says "Can't record voice messages during a phone call". Is this app causing it?

It shouldn't. That message appears when an app puts the phone in call mode, and BT Mic Force avoids that mode. If you see it, check for an active call or another audio routing app.

### Why does music sound bad when the headset mic is on?

Classic Bluetooth lowers the sound quality while the mic is in use. Leave **Keep music quality** on, and the mic is used only while an app is recording.

### Do I need root?

No.

## How it works

1. A `connectedDevice` foreground service watches for recordings with `AudioRecordingCallback`. When one starts, it calls `AudioManager.setCommunicationDevice()` with the headset, and releases it shortly after the recording ends.
2. It plays a silent voice-communication track, because Android may ignore the request of an app with no active audio.
3. `OnCommunicationDeviceChangedListener`, `AudioDeviceCallback` and a 3-second check detect route changes, and the service reapplies the headset. If another app keeps fighting for the route, it slows down to avoid choppy audio.

The app deliberately leaves the audio mode at `MODE_NORMAL`. With `MODE_IN_COMMUNICATION`, WhatsApp assumes a call is in progress and refuses to record voice messages.

| File | Role |
|---|---|
| [`BluetoothMicService.kt`](app/src/main/java/com/btmicforce/BluetoothMicService.kt) | Foreground service, recovery logic, notification |
| [`AudioRoutingHelper.kt`](app/src/main/java/com/btmicforce/AudioRoutingHelper.kt) | All `AudioManager` calls |
| [`HeadsetConnectedReceiver.kt`](app/src/main/java/com/btmicforce/HeadsetConnectedReceiver.kt) | Automatic start |
| [`MicTileService.kt`](app/src/main/java/com/btmicforce/MicTileService.kt) | Quick Settings tile |
| [`MicTester.kt`](app/src/main/java/com/btmicforce/MicTester.kt) | The 5-second mic test |
| [`MainScreen.kt`](app/src/main/java/com/btmicforce/MainScreen.kt) | Jetpack Compose UI |
| [`Origami.kt`](app/src/main/java/com/btmicforce/Origami.kt) | Folded-paper cards, badges and switches |
| [`AppLanguage.kt`](app/src/main/java/com/btmicforce/AppLanguage.kt) | Language switching |

Code comments are in Arabic.

## Build

You need JDK 17 or later and the Android SDK (platform 36). Set `ANDROID_HOME`, then run:

```sh
./gradlew assembleRelease      # app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest    # runs on your computer, no phone needed
```

Local builds are signed with your own debug key, so uninstall the released version before installing one.

## Contributing

Reports from other phones are very welcome. Please open an issue with your headset model and the event log. The **Share** button above the log includes your phone model and Android version.

## Author

Made by [Seraj Elajtel](https://about.me/seraj).

## License

[MIT](LICENSE)
