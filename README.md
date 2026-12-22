# Niro Direct for Android (early version, not yet tested on a phone)

A basic native Android app for a Kia Niro EV, based on the [iPhone version](../README.md). It talks straight to Kia Connect US. No server and no extra accounts.

**Version 0.1 has not been tried on a real phone, Kia account or car.** Its tests use a pretend Kia server. The requests to Kia are copied from the iPhone version, which does work.

## What it does
- Signs in with your Kia Access email and password, including the one-time code. They are encrypted on the phone and sent only to Kia.
- Shows battery, range, lock, doors, tires, 12V battery, fault codes, odometer and next service.
- Locks and unlocks, starts and stops climate, and starts and stops charging.
- Unlocking always asks for your fingerprint, face or phone PIN.
- Has a made-up car, so you can look around without signing in. Nothing is sent.

## Coming later
Home screen widgets, calendar climate, presets, seat heat and defrost, charge limits, low-rate hours, charging history, battery log, and maps.

## Install
There is no download yet, so you have to build it. You need Android 11 or later and a US Kia account.
1. Open this `android` folder in Android Studio.
2. Connect your phone and tap **Run**.

Or run `./gradlew assembleDebug` with the Android SDK (platform 35) installed. The app is saved as `app/build/outputs/apk/debug/app-debug.apk`.

## Trying it the first time
1. Open the made-up car, to check that the app runs.
2. Sign in and compare the status with the Kia app. This sends no commands to the car.
3. Try lock, climate, charging and then unlock, while you are near the car.

This is unofficial and not connected with Kia. Kia can change its service at any time and stop the app from working.
