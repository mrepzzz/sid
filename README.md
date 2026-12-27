# SID: Parental Control for Mac and Windows

SID (Screen Intervals & Downtime) is a parental control app for the Mac and Windows, written in Rust. Developed by 2GS Development. It limits or blocks apps and shuts the Mac down at a set time. Every change needs a 6-digit key that changes every 30 seconds and is shown only on the parent's phone.

## Install on a Mac

1. Give each child their own **standard** account (System Settings, Users & Groups). Keep the administrator password private.
2. Run `./package.sh`, then double-click `build/SID.pkg`. Do the same to update; rules are kept. (`./install.sh` does both from Terminal.)
3. Pair your phone: scan the code with an authenticator app, then type the key.

The installer is for Apple silicon Macs. It isn't signed with an Apple Developer ID, so a Mac that receives it by download or AirDrop blocks it until you allow it in System Settings, Privacy & Security.

SID can also be opened from the child's account and unlocked there with the key.

## Install on Windows

1. Give each child their own **standard** account (Settings, Accounts, Other users). Keep the administrator password private.
2. On a Mac with Homebrew's `mingw-w64` and `makensis`, run `./package-windows.sh`. Copy `build/windows/SID-Setup-<version>.exe` to the PC and run it.
3. Open SID from the Start menu and pair your phone.

The installer isn't signed, so SmartScreen warns first: choose More info, then Run anyway. The SID window needs Microsoft Edge WebView2, which comes with Windows 11; the installer offers the download if it's missing. Windows 10 and 11, 64-bit Intel or AMD only.

On Windows SID runs as a service, also in Safe Mode. A Store app is known by its package and any other app by its program file name, including the name it was built with, so a renamed copy is still caught. Uninstall from SID itself; Installed apps in Settings opens SID for that.

**The Windows version has been built but not yet run on a Windows PC.** Test it on one before relying on it.

## Parent app (Android and iPhone)

SID Parent shows each computer's key, so you don't need another authenticator app. Pair a computer by scanning the QR code SID shows at setup, or by typing the key under it. The app opens only with the phone's fingerprint, face or passcode, and locks again when it leaves the screen. Keys stay on the phone: they aren't backed up, and Android blocks screenshots of them.

- Android: `mobile/android/parent`, built by the "Android" workflow. Its APK is signed with a test key for now; install it by allowing installs from your files app.
- iPhone: `mobile/ios`, the SIDParent app (run `xcodegen generate` there). The workflow builds it and runs its tests in the Simulator. Putting it on an iPhone needs an Apple Developer account.

A computer that's already paired with another authenticator app shows no QR code again. To move it to SID Parent, reset its key (see Lost phone) and pair again.

## Child's Android phone

SID for Android (`mobile/android/child`) becomes the phone's Device Owner, so nothing in Settings, Accessibility included, can turn it off. While it manages the phone, Android blocks factory reset from Settings, Safe Mode, new users, changing the date and time, sideloading, and stopping, disabling or uninstalling SID. Blocked apps and apps whose time is up are closed (Android shows them paused), and if usage access is turned off every app with a time limit stays closed. At bedtime only calls, messages and SID work. Every change needs a key from SID Parent.

Setting it up needs a phone that was just reset, with no Google account added yet:

1. Reset the phone and set it up without a Google account.
2. Turn on USB debugging, install `SID-Child-Android-<version>.apk`, then on a computer run `adb shell dpm set-device-owner com.sidcon.sid.child/.Admin`.
3. Open SID on the phone, scan its QR code with SID Parent, and type the key. Allow usage access when SID asks.

SID then turns USB debugging off. Holding the phone's buttons to wipe it from recovery mode still removes everything, SID included; Android doesn't let an app stop that. To remove SID properly, unlock it with a key and choose Remove SID.

The "Android" workflow makes SID Device Owner on an emulator and checks that the restrictions are on, blocked apps close and open again, and SID can't be uninstalled or disabled.

## Child's iPhone

SID for iPhone (`mobile/ios`, the SIDChild app) uses Apple's Screen Time (Family Controls), the only way iOS lets an app manage another person's use. Once a parent approves it, SID can't be deleted, and Screen Time can't be turned off for it, without the parent's Apple ID. It blocks the apps, categories and websites you pick, closes apps when their daily limit is reached, closes everything at bedtime, keeps the date and time automatic, and can stop App Store installs. A closed app shows Sid and says the child needs their parent's approval. Every change needs a key from SID Parent.

What it needs:

- An Apple Developer Program membership, with the Family Controls capability added to the app IDs `com.sidcon.sid.child`, `.monitor`, `.shield` and `.shield-action`, and the app group `group.com.sidcon.sid.child`. Apple has to approve Family Controls before the app can go to TestFlight or the App Store; a development build runs on your own devices before that.
- Your child's iPhone in your Family Sharing group, as a child account.
- Xcode on a Mac: in `mobile/ios` run `xcodegen generate`, open `SID.xcodeproj`, choose your team, and run SIDChild on the child's iPhone. In SID, choose Set up Screen Time and approve it with your Apple ID, then pair SID Parent.

The "iPhone" workflow builds both apps and runs their tests in the Simulator. Screen Time itself doesn't work in the Simulator, so this app has to be tried on a real iPhone.

## Control phones from your computer

SID on your Mac or PC can change the rules on your children's Android phones and iPhones from anywhere: bedtime, installs, and each app's limit (on an iPhone, the apps for a limit are still chosen on the iPhone, because Apple keeps that list there). Changes go through a relay that you run on Cloudflare's free plan. They are sealed on your computer and the phone with a key the relay never sees, so the relay can't read or change them. [relay/README.md](relay/README.md) explains how to set it up and connect a phone.

A child's Mac or PC can report to your computer through the same relay: in SID's Settings there, turn on **Watch from another computer** and add its link under **Devices** on yours. You'll see when it was last on, and if SID was stopped or deleted. On a Mac, SID also runs a second service, the guard; each brings the other back if it's stopped, and SID puts back its files if they're deleted. An administrator can still stop both on purpose, so give your child a standard account; if it happens, your computer shows it.

## Sofie: a big message on the phone

Sofie is a separate pair of apps, for your Mac and your child's Android phone. From the Mac you put a message such as "Time for bed" over the phone's whole screen, through the same relay. SID keeps the child from removing it. See [sofie/README.md](sofie/README.md).

## How it works

| Part | Runs as | Job |
| --- | --- | --- |
| `sidd` | root on a Mac, a service on Windows | Checks the key, counts time, closes apps, shuts down |
| `SID.app` | whoever is logged in | Shows the rules and sends requests; enforces nothing itself |

- Time counts only while the app is in front. Each child has their own count; the rules are shared.
- A key works once. After 5 wrong keys, tries are slowed for that account only.
- Unlocking lasts for 5 minutes without a change.
- Shutdown closes everything on the Mac without saving. Warnings come 10, 5 and 1 minute before. If the Mac is started during downtime, it shuts down again after 3 minutes.
- SID keeps its own time from the hardware counter and checks `time.apple.com`. Changing the Mac's clock or time zone doesn't move limits, shutdown or the key. A change is noted in Settings.
- State is in `/Library/Application Support/SID`, the log in `/var/log/sid.log`.

## Limits of the protection

Anyone with the administrator password can remove SID. If the clock is moved forward while SID isn't running and there is no internet, SID can't tell until it is online again. It does not filter websites; a game played in a browser counts as the browser.

## Lost phone

From an administrator account, then open SID to pair again. Rules are kept.

    sudo /Library/PrivilegedHelperTools/com.sidcon.sid.daemon reset-key

On Windows, in an administrator Command Prompt:

    "C:\\Program Files\\SID\\sidd.exe" reset-key

## Uninstall

In SID: Unlock, Settings, Uninstall SID. It asks for a new key.

## Develop

`cargo test` runs the tests. To try it without installing (never shuts the Mac down, but does close apps):

    cargo build
    target/debug/sidd --dev /tmp/sid-dev "$PWD/target/debug/sid-app"
    SID_SOCKET=/tmp/sid-dev/sid.sock target/debug/sid-app

## License

SID is free software under the GNU General Public License, version 3 (see [LICENSE](LICENSE)). You may use, change and share it, and anything built from it must be shared under the same license, with its source code.
