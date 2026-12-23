# Niro Direct for Android (early test version)

A basic native Android app for a Kia Niro EV, based on the [iPhone version](../README.md). It talks straight to Kia Connect in the US or Canada. No server and no extra accounts.

**For the Niro EV only.** Please don't use this with the hybrid or plug-in hybrid. It hasn't been tested with them, and starting climate could run the gas engine, which is dangerous in a closed garage.

**Commands have not been tried on a real car yet, in either country.** One tester has signed in with a Canadian account. The tests use a pretend Kia server. The US requests are copied from the iPhone version, which does work. The Canadian ones follow two other open projects that work there: [hyundai_kia_connect_api](https://github.com/Hyundai-Kia-Connect/hyundai_kia_connect_api) and [egmp-bluelink-scriptable](https://github.com/andyfase/egmp-bluelink-scriptable).

## What it does
- Signs in with your Kia Access (US) or Kia Connect (Canada) email and password, including the one-time code. They are encrypted on the phone and sent only to Kia.
- Shows battery, range, lock, doors, tires, 12V battery, fault codes, odometer and next service.
- Locks and unlocks, starts and stops climate, and starts and stops charging.
- Unlocking always asks for your fingerprint, face or phone PIN.
- Has a made-up car, so you can look around without signing in. Nothing is sent.

## Canada
Choose **Canada** on the sign-in screen. Distances are in kilometers and climate is in °C. Kia's one-time code comes by email. The app asks for your Kia PIN the first time you send a command. It is encrypted on the phone and sent only to Kia. If Kia turns the PIN down, the app deletes it instead of trying again, because Kia can lock it.

## Versions
- **0.3**: Adds lock, unlock, climate and charging for Canada.
- **0.2**: Adds Canadian sign-in and read-only status.
- **0.1**: First version, US only.

## Coming later
Home screen widgets, calendar climate, presets, seat heat and defrost, charge limits, low-rate hours, charging history, battery log, and maps.

## Install
You need Android 11 or later and a US or Canadian Kia account.
1. On your phone, download `niro-direct-android-0.3.apk` from the [0.3 test release](https://github.com/bobdallama/niro-direct/releases/tag/android-v0.3).
2. Open the file. Android asks you to allow installs from your browser or files app, because this isn't from the Play Store.

To install a later version you may have to uninstall this one first and sign in again.

**To build it yourself:** open this `android` folder in Android Studio and tap **Run**, or run `./gradlew assembleRelease` with the Android SDK (platform 35) installed.

## Trying it the first time
1. Open the made-up car, to check that the app runs.
2. Sign in and compare the status with the Kia app. This sends no commands to the car.
3. Try lock, climate, charging and then unlock, while you are near the car.

This is unofficial and not connected with Kia. Kia can change its service at any time and stop the app from working.
