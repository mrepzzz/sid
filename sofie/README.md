# Sofie: a big message on your child's phone

Sofie puts a message such as "Time for bed. Enough with cellphones." over the
whole screen of your child's Android phone, whatever app is open. You send it
from Sofie on your Mac, and it shows within a second or so while the phone is
online. Developed by 2GS Development.

A message either stays until you take it down, or your child can close it with
OK. Either way it goes away by itself after the time you choose, 12 hours at
most. Calls always come first: the message steps aside while the phone rings or
is in a call, and it has an **Emergency call** button.

## 1. Set up the relay

Sofie uses the same relay as SID. Follow [relay/README.md](../relay/README.md).
If you already run one, deploy it again from this version, because Sofie needs
the new part.

## 2. Open Sofie on your Mac

Run `sofie/mac/build.sh`, then move `build/Sofie.app` to Applications. Choose
**Add a phone** and enter your child's name and the relay's address. Sofie shows
a code. Afterwards Sofie is also in the menu bar, to send with one click.

## 3. Protect the phone

Android lets an app be impossible to remove only if the phone has a manager
(Device Owner). There can be one, so choose:

- **The phone has SID:** SID protects Sofie by itself. It needs a SID with this
  feature (built from this version or later), and both apps signed with the same
  key. In SID, allow installing for a moment, then install Sofie.
- **The phone doesn't have SID:** Sofie can be the manager. Android allows that
  only on a phone that was just reset and has no Google account yet. Turn on USB
  debugging, install Sofie, and on a computer run:

  ```
  adb shell dpm set-device-owner com.sidcon.sofie/.Admin
  ```

  Then add the Google account. SID can't be added later without another reset.

Without either, Sofie works, but your child can uninstall it. Sofie on the Mac
says so.

## 4. Connect the phone

Open Sofie on the phone, scan the code from your Mac, and follow its two steps:
let it cover the screen, and keep it connected. After that the app has nothing
to turn off. Only **Phones, Remove** on your Mac takes it off.

## What your child can and can't do

With the phone protected, your child can't uninstall, disable, stop or clear
Sofie, and it comes back with its message after a restart.

- Android doesn't let anyone lock the **Display over other apps** switch. If your
  child turns it off, every app but calls, messages and Settings closes until
  it's on again, and your Mac shows it.
- Android hides such messages inside Settings and behind its own permission
  questions. The message is there again as soon as they leave.
- **Emergency call** opens the emergency dialer and puts the message aside for 45
  seconds, or until the call ends.
- With no internet, new messages arrive when the phone is back online. One that's
  already on the screen stays.
- Wiping the phone with its buttons (recovery mode) removes everything, Sofie
  included. No app can stop that.

If you lose your Mac or its list of phones, a protected phone can't be released
without a reset. Keep a copy of `~/Library/Application Support/Sofie` somewhere
private: it holds the phones' keys.
