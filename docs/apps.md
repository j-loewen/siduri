# Apps for Windows and Android

Two small apps show Siduri in its own window. They contain no data and no copy of Siduri: you tell them where your server is, and they open it. Updating the server updates what you see in the apps.

You don't need them, the browser works too. What they add:

| | Browser | Windows app | Android app |
|---|---|---|---|
| Own window without an address bar | Only with HTTPS | Yes, also with plain HTTP | Yes, also with plain HTTP |
| Screen stays on during brew day | Only with HTTPS | Yes | Yes |
| Notifications on brew day | Only with HTTPS | Yes, while the app is running | Yes |
| Rings while the phone is locked | No | – | Yes |

On iPhone, iPad, Mac and Linux, use the browser: see [Install as an app](user-guide.md#install-as-an-app).

## Install

Download the files from the [latest release](https://github.com/j-loewen/siduri/releases/latest), under **Assets**. In Siduri, **Settings → Apps for phone and computer → Download the apps** leads there too.

### Windows

There are two downloads with the same app:

- **Installer**, `siduri-<version>.msi`: open it and follow the steps. It installs for your Windows account, with a Start menu entry and a desktop shortcut, and needs no administrator rights.
- **ZIP**, `siduri-<version>-windows.zip`: needs no installation. Extract it to a folder you keep, then start `Siduri.exe`.

Neither is signed, so Windows may show "Windows protected your PC". Choose **More info**, then **Run anyway**.

Requires Windows 10 or 11, 64-bit, and Microsoft's WebView2 Runtime. Windows 11 includes it, and most Windows 10 computers have it. The installer adds it if it is missing; for the ZIP, get it from [Microsoft](https://developer.microsoft.com/microsoft-edge/webview2/).

Both keep the server's address and your sign-in in your Windows account, not in the app's folder.

### Android

1. Open `siduri-<version>.apk` on the phone.
2. Android asks whether your browser or file manager may install unknown apps. Allow it, go back and tap **Install**. You can turn it off again afterwards.

Requires Android 8 or later.

> [!NOTE]
> Google plans to require that developers of apps from outside the Play Store are registered with their identity, worldwide from 2027. Siduri isn't registered yet. Once the rule applies on your phone, installing may take extra steps.

### Checking the download

`SHA256SUMS` in the release lists the checksums. On Windows, compare with `Get-FileHash siduri-<version>.msi`.

## Connect to your server

On the first start the app asks for the server's address. Enter it as you would in the browser, e.g. `192.168.1.5:8087` or `siduri.example.com`. Without `http://` or `https://` in front, the app tries HTTPS first.

**On Android you can scan it instead:**

1. Open Siduri on your computer and go to **Settings → Apps for phone and computer**. It shows the address as a QR code. If you opened Siduri as `localhost`, replace that with the server's address in your network.
2. In the app, tap **Scan QR code**.

Then sign in as usual. The code holds only the address, no password.

Good to know:

- If your server has a `BASE_URL` that starts with `https://`, use that address. Signing in through the plain HTTP address doesn't work then, in the apps as in the browser.
- **Self-signed certificates:** install the certificate (or your own certificate authority) on the device first. The apps never skip certificate errors.
- The apps work with servers of version 1.1 and older, but the alarms on Android and **Change server** in the menu need 1.2 on the server.

### Change the server

**Change server** is in the menu at your name. If the server can't be reached, the app offers it by itself. It also works another way:

- **Windows:** Ctrl+Shift+S
- **Android:** long press on the app icon

## Brew-day alarms on Android

Start the brew day on the phone and allow notifications when asked. If it was started on another device, open it on the phone and tap the bell in the header. From then on the phone rings when an addition is due or a timer runs out, also while it is locked or the app is closed. Tapping the alarm opens the brew day. It uses the phone's alarm volume.

Pausing a timer, ticking off the addition or finishing the brew day cancels the alarm.

> [!IMPORTANT]
> The phone learns the times while the brew day is open in the app. If you change a timer **on another device** while the phone is locked, it still rings at the old time. Open Siduri on the phone once, and it has the new times.

If it doesn't ring, check in Android's settings for Siduri that notifications are allowed, including the category **Brew-day alarms**, and that the alarm volume is up.

## Updating the apps

The apps don't update themselves, and rarely need to. Download the new version and install it over the old one; for the ZIP, close Siduri and replace `Siduri.exe`. The server and your sign-in are kept.
