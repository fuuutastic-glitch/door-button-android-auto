# Door Button for Android Auto

Open your building's garage door, gate or other doors from your car screen with ButterflyMX.

ButterflyMX has a home screen widget but no Android Auto support. This app holds that widget and puts up to four doors on your car screen. Tapping one presses its button in the widget for you. You can name them whatever you like.

It works with **ButterflyMX widgets only**.

> Unofficial. Not affiliated with, endorsed by or supported by ButterflyMX or Google.

## What you need

- A phone with Android 14 or newer
- Android Auto
- The ButterflyMX app, installed and signed in

This is for Android phones only. It does not work with iPhones or CarPlay.

## Install

1. On your phone, download `door-button.apk` from the [latest release](../../releases/latest).
2. Open the file. If Android asks, allow your browser to install apps. Play Protect may warn you because the app is not from the Play Store.

## Set up your buttons

Open **Door Button** on your phone, then:

1. Tap **Add a ButterflyMX widget** and pick **ButterflyMX Panel**. Allow it if Android asks. If the widget only offers one door, add another widget for each door you want, up to four.
2. Tap **Choose the buttons** and tick up to four doors. Skip "The whole widget" unless it is the only choice.
3. Tap **Rename** to change a door's name in the car. Tap **Move up** to put the one you use most first.
4. Go to each door and run the **Unlocked test**, then the **Locked test**. **Both open the real door**, so make sure it is clear.

**If the locked test fails**, open Android's Settings > Apps > ButterflyMX > Permissions > Location and choose **Don't allow**. With location allowed, the ButterflyMX version I tested (1.70.0) crashed when its widget was pressed on a locked phone. ButterflyMX features that need your location may stop working.

## Show it in Android Auto

Android Auto hides apps that are not from the Play Store until you allow them:

1. On your phone, open Android Auto's settings. Searching for "Android Auto" in Android's Settings usually finds them.
2. Scroll down to **Version** and tap it. Then tap **Version and permission info** about 10 times, until it offers developer settings, and accept.
3. Open the three-dot menu, tap **Developer settings**, and turn on **Unknown sources**.
4. Reconnect your phone to the car. **Door Button** should be in the car's app list. If it isn't, look under **Customize launcher** in Android Auto's settings.

In the car, open **Door Button** and tap the door you want.

## Good to know

- **"Request Sent" does not mean the door opened.** The app only knows it pressed the button. Always watch the door.
- **It works while the phone is locked.** Anyone who can use your car screen while your phone is connected can open the doors you added, including a valet.
- It won't press the same button again for 15 seconds. You can open a different door straight away.
- If ButterflyMX changes its widget, the button may say "Button has changed". Choose the button again. This is deliberate, so it can't open the wrong door.
- It appears as a media app, because that is what lets it work without the Play Store. It doesn't play anything.

## Privacy

The app has no internet permission, no ads and no tracking. It never sees your ButterflyMX login. It can only open doors your own account can open.

## Problems

| What you see | What to try |
| --- | --- |
| "No ButterflyMX widgets found" | Install the ButterflyMX app and sign in, then try again. |
| "Finish setup on the phone" | Add the widget and choose your buttons in the app. |
| "Button not found" | Open the app on your phone and check the widget shows your doors. If not, remove it and add it again. |
| "Request Sent", but the door never opens | Choose the button again and pick a different entry. |
| Works unlocked, not locked | See the location note under **Set up your buttons**. |
| Slow, or stops working after a while | Android may be limiting ButterflyMX to save battery. Open Settings > Apps > ButterflyMX > Battery and choose **Unrestricted**. The wording varies by phone. |
| Not in the car's app list | Check **Unknown sources**, then reconnect. |

## Build it yourself

On Windows, install Android Studio with an SDK platform and build tools, then run:

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

This makes `door-button.apk`. To change the app's own name, edit `android:label` in `AndroidManifest.xml` first.

An APK you build is signed with a different key from the released one. Uninstall one before installing the other.

## License

[MIT](LICENSE). Provided as is, without warranty. Use it at your own risk.
