![Niro Direct: unofficial app for the Kia Niro EV](images/niro-direct-logo.png)

# Niro Direct for Android

A native Android app for the Kia Niro EV, and from 0.7 beta 2 also the EV3, EV6 and EV9, based on the [iPhone version](https://github.com/bobdallama/niro-direct). It talks straight to Kia Connect in the US or Canada. The 2.0 beta also offers a separate UK/Europe read-only connection through an eligible owner’s Pleos API key. No Niro Direct server is used.

**The EV3, EV6 and EV9 have not been tested on real cars yet.** Try each command near the car first.

**For electric cars only.** Please don't use this with a hybrid or plug-in hybrid. Starting climate could run the gas engine, which is dangerous in a closed garage.

**Status and the basic commands work on real cars in the US and Canada.** Testers confirmed the last beta before this version. Not every feature has been tried on every model year and phone. The tests use a pretend Kia server. The US requests are copied from the iPhone version, which does work. The Canadian ones follow two other open projects that work there: [hyundai_kia_connect_api](https://github.com/Hyundai-Kia-Connect/hyundai_kia_connect_api) and [egmp-bluelink-scriptable](https://github.com/andyfase/egmp-bluelink-scriptable).

## Version alignment with iPhone
The published builds are **1.8.1 stable** (Android version code 30) and **2.0 beta 4** (code 33). The beta includes the UK/Europe read-only connection, Home → Schedules access and optional calendar drive-time estimates using a personal openrouteservice key. Both contain the latest shared charging update. The stable release promotes the existing Android charging, car model, maps and preheat improvements; experimental Bluetooth walk-away lock remains beta-only. Full controls remain available for the existing US/Canada connection. UK/Europe is a separate beta-only read-only mode.

Stable 1.8.1 and beta 4 are published. The beta 4 APK asset's size and SHA-256 match the signed build. Install over the existing app to retain sign-in, settings and history; do not uninstall first. Turning beta updates off cannot downgrade an installed Android app: it waits for a newer stable version.

## UK/Europe in Android beta
Choose **UK/Europe — read-only** in first setup or under **More → Kia account → Account region / connection**. Use a Kia **Pleos My Vehicle Data API** Client ID and Client Secret; do not enter your Kia password. Key storage is optional and encrypted. Select an account vehicle and manually refresh its reported battery, charging targets, range, odometer, doors, climate and location availability, with per-section source timestamps.

This connection has no controls, wake requests, live widgets, automation, price calculations or history imports. Switching preserves the existing US/Canada account and history while pausing its background work. Switch back explicitly to resume it. Android needs live owner testing and does not promise support for every European country or car. See the [UK/Europe setup and isolation guide](docs/uk-eu-readonly.md).

## Screenshots
From version 0.5, with a made-up car. The 0.6 betas have a new home screen.

![The main screen in dark and light mode, while charging, and the question before climate starts](images/screens-main.png)

![Small and wide home screen widgets, dark and light, parked and charging](images/screens-widgets.png)

<details>
<summary>More screens</summary>

![Charge limits, car pictures, auto climate and the setup guide](images/screens-settings.png)

![Charging history, battery use, low-rate hours and the list for beta testers, which only betas have](images/screens-history.png)

</details>

## What it does
- Signs in with your Kia Access (US) or Kia Connect (Canada) email and password, including the one-time code. They are encrypted on the phone and sent only to Kia.
- Shows battery, range, lock, doors, tires, 12V battery, fault codes, odometer and next service.
- Locks and unlocks, starts and stops climate, and starts and stops charging.
- Seat heat and cooling, heated wheel, and front and rear defrost, along with climate.
- Climate presets: save the settings under a name, then start them with one button.
- Auto climate: heats or cools by the weather at the car, and asks first.
- Preheat: starts climate by itself before you leave, at regular times or before calendar events.
- Sets the charge limits for home and fast charging.
- Shows the charging time left and the level: 1, 2 or 3.
- Opens the car's last position in the maps app you choose: the phone's choice, Google Maps, Waze, or ABRP (A Better Routeplanner). ABRP receives the car's coordinates as a route destination.
- Tells you when there is a new version.
- Switches between cars, if you have more than one Niro EV, EV3, EV6 or EV9 on your Kia account.
- Alerts when charging finishes and when the car may have been left unlocked, if you turn them on.
- Warns when the 12V battery is low, because the car may then ignore commands.
- Charging history, with estimated energy and cost for each month.
- Low-rate hours: warns you before charging at the regular rate, and prices your charging history.
- Batteries and efficiency: charts for both batteries, estimated efficiency, and a log you can save.
- Shows your car as a 2019 to 2022 or a 2023 and later Niro EV, in Kia's own colors, or as a white EV3, EV6 or EV9, or in your own photo.
- Home screen widgets with battery, range and lock.
- Unlocking always asks for your fingerprint, face or phone PIN.
- Has a made-up car, so you can look around without signing in. Nothing is sent.

## Widgets
Touch and hold an empty spot on your home screen, choose **Widgets** and look for **Niro Direct**. There is a small one, and a wider one with buttons.
- **Lock**, **Unlock** and **Climate** open the app, which asks before it sends anything. Unlock asks for your fingerprint, face or phone PIN.
- Widgets read the data Kia already has, about every half hour. They never wake the car. The time on the widget is when the car last sent data to Kia. Android can delay a refresh to save battery.
- If Kia turns down three refreshes in a row, the widget stops trying until you open the app, because Kia can lock an account after too many tries.

## Charging history, batteries and efficiency
Both start recording when you install 0.4 beta 9 or later, and **stay on your phone**. The app writes down both battery levels, the odometer and the range each time it sees new data from Kia. That is when you open it, and about every half hour if you use a widget or a car alert.
- **Charging history** counts a rise in the battery level as charging. Enter your electricity price to see the cost at home, which adds 12% for charging losses. Fast charging is marked; from 0.8 beta 3, its cost uses the rate or receipt total entered for that session.
- **Batteries and efficiency** charts the main and 12V batteries, and estimates your efficiency over about the last 100 miles (160 km). You can save the log as a text file.

These are estimates, based on a 64 kWh battery. Signing in with another Kia login deletes them.

## Charge and Home GPS
Charge keeps the car artwork and notched AC/DC limit controls. While idle, limits and the Start action are prominent; when unplugged it says **Plug in to charge**. While charging, it shows the current target, estimated cost, net battery energy, reported power or **Not reported**, and a target-cost estimate when enough data exists. **Session details & rate** opens the current record. **Charge limits** opens the controls without losing unsaved choices. Estimates update with Kia observations, not continuously.

Two recent completed sessions, **View all sessions**, and **Batteries and efficiency** appear directly on Charge. **Charging settings** contains Home GPS, home electricity prices, the electricity plan and low-rate hours. Batteries and efficiency retains its separate page and returns to Charge.

Save Home from the car's GPS while parked there, or from a one-time phone GPS fix. The car position needs its own timestamp from the last 10 minutes; a recent status refresh cannot make an old or undated location current. Phone setup requires foreground precise location, a fix no older than one minute, and accuracy within 50 metres. There is no background phone location access. The local Home point is shared by the account's cars and is cleared on sign-out or account change. Choose a 50, 100, 150 or 250 metre radius (default 100), disable matching or remove Home.

Only a fresh, matching **car** position can automatically label an unlabeled **active AC** session Home. A phone position only saves Home. Manual choices, including explicitly **Not specified**, take priority; completed history is not relabeled, and later DC detection removes an automatic Home label. Explicit session prices and receipts retain priority. A Home session without a known home price prompts for one. Kia services without a timestamped car position cannot auto-match Home; the current Canadian status response does not include one. No extra location polling is performed.

## Fast-charge cost and session details (0.8 beta 3)
When fast charging is detected, open **Charge** and enter this session's price in dollars per kWh or per minute, with an optional session fee. Zero means free. Prices are saved per session and never carried to a different charging stop. The estimate updates with Kia's battery observations; it is not a live reading from the charger. The estimated total at the DC limit appears when the battery target and required data are known.

Tap a record in **Charging history** to see battery start/end levels, estimated energy added, first/last observation times, the observed interval, charging type, odometer, reported peak power when available, a rough average power, and cost. Enter a receipt total to replace the estimate in monthly costs. Older records still open; details that were not recorded are omitted. Unpriced fast charges contribute energy but no cost to monthly totals.

Times bracket observations, not exact plug-in/unplug times. Energy is estimated from battery percentage and the selected pack size. DC estimates do not add the home charging-loss allowance; actual charger-meter energy, tax, idle fees and billing rounding can differ. Per-minute costs use the observed interval. Nothing about a session is sent anywhere.

**Find a charger**, on Charge, offers Google Maps or PlugShare. It opens their app/website near the car's last reported coordinates only after you choose a provider. This sends those coordinates to the provider; the position may be old. Without a car position, Google Maps searches near you and PlugShare opens its general map. Charger search itself requests no phone-location permission. Optional Home GPS setup can request precise foreground location when you choose to save Home using the phone. Connector compatibility, price and availability are checked in the provider, not imported into the app.

## Session brands, fees and graphs (0.8 beta 4)
In **Charging history**, open any AC/home or fast session and choose **Edit session cost**. Save a rate per kWh or minute, a session fee, a receipt total, or both a rate and receipt. The receipt remains the total used in monthly costs. **Taxes and other fees** is the receipt total minus the charging subtotal (rate × units); this residual includes any one-time fee and does not add that fee twice. A lower total shows **Discount / adjustment**. It is a residual, not an itemized tax calculation: estimated battery energy or duration can differ from the bill. Enter optional **billed kWh or minutes** from the receipt to improve accuracy. Explicit session rates use the entered quantity or observed battery energy/time; only the default home-tariff estimate uses the existing 12% loss allowance. Commercial AC never inherits the home tariff. New sessions snapshot home prices so changing today's plan does not rewrite their home estimate.

**Set charger** stores **Home**, **Commercial** or **Not specified**, independently of the brand. The ten preset network choices are **ChargePoint, Electrify America, EVgo, Tesla, Blink, EV Connect, Shell Recharge, FLO, bp pulse and IONNA**, plus **Other** for a custom home charger brand or local network (an optional name of up to 48 characters). These are common manual choices based on [PlugShare's public network directory](https://help.plugshare.com/hc/en-us/articles/6675353697555-Network-Support-Details) and [IONNA's location guidance](https://www.ionna.com/faqs/); they are not a live top-ten ranking. No station, account, price or brand is fetched from PlugShare's API. That API requires a commercial license; the existing external map link remains available.

History can sort by **Newest first**, **Oldest first** or **Charger brand**, and filter by **Home/Commercial** and a saved brand (including custom names). Monthly totals follow the filters. Older unlabeled sessions remain **Not specified** until edited; AC is not automatically assumed to be home charging.

**Charging graphs** opens a separate page from a session's details. Filled dots and solid lines show Kia-reported battery percentage and power; hollow dots and dotted lines show calculated net battery energy from the observed percentage rise and the battery size saved with that session. A single observation appears as a dot. These readings are not independently verified against a charger meter, and calculated energy is not billed energy. A help popup explains the distinction. Reported zero power is unknown. Connections stop at gaps over 20 minutes. New sessions retain up to 240 actual samples per session, within the existing 400-session limit. Older summaries cannot recreate missing curves or supply a missing historical pack size. Clearing the battery log also clears session graph samples while preserving costs, labels and summaries. No extra Kia polling is added.

## Low-rate hours
For power plans with cheaper times of day. Enter the hours and prices yourself, or use **Find my plan**, which has plans from more than 50 US power companies. Prices can be out of date, so compare them with your bill. The plan list comes with the app, from the public [OpenEI U.S. Utility Rate Database](https://openei.org/wiki/Utility_Rate_Database), so looking for a plan sends nothing.

The app warns you before charging at the regular rate, but **it does not wait for the cheaper hours**. To charge only then, set a schedule in the car. In the charging history, a charge counts as low rate if it could have fit in those hours. The hours are the same every day, so different hours on weekends are not followed.

## Auto climate
Off until you turn it on under **Climate**. When you tap **Start** next to it, the app looks up the temperature outside, tells you whether it would heat or cool, and asks before it starts. You choose the temperatures, the outside temperature below which it heats, and what else to turn on with each. It can also tell you when it's mild and the car may not need it. It only starts by itself for **Preheat**, if you turn that on.

It sends the car's last position, rounded to about half a mile, to [Open-Meteo](https://open-meteo.com) each time you tap Start or Preheat runs. In Canada, Kia needs your PIN to give the position.

## Preheat
Off until you turn it on. In **2.0 beta 4**, open **Schedules** on Home; stable builds use **Climate → Preheat**. It starts climate by itself so the car is ready when you leave, and needs no other app.
- **Regular times**: such as weekdays at 7:30 AM.
- **Calendar**: events with an address, from the calendars on your phone. You choose which calendars count, and how long before an event you leave. Stable builds use a fixed offset. Beta 4 adds optional drive-time estimates with a personal openrouteservice key and a saved start address. Meeting rooms, all-day events, calls and events you declined don't count. Event titles stay on your phone; addresses are shared with HeiGIT only after you enable lookup. See [drive-time setup and behavior](docs/drive-time-calendar.md).

Climate starts early enough to finish when you leave, so with a run time of 10 minutes it starts 10 minutes before. It uses Auto climate if that is on, and the settings on the Climate page if not. You can skip any single departure.

**It starts without asking**, then sends a notification with a Stop button. It does not start if:
- the car isn't plugged in and the battery is below the level you choose (30% to begin with)
- the car is in use, or climate is already on
- Auto climate is set to watch for mild weather, and it is mild
- Kia doesn't list the car as fully electric
- notifications are off, because it could not tell you

If Kia can't be reached, it tries up to three times before you leave. If Kia turns down the sign-in, it stops until you open the app. The phone needs a connection, and has to be unlocked once after it restarts. Some phones stop apps in the background, so set the battery use of Niro Direct to **Unrestricted**, and check it a few times before you count on it.

## Outside temperature
US only, and off until you turn it on under **More**. Each time you open the app, it asks the free [Open-Meteo](https://open-meteo.com) service for the weather at the car. It sends the car's last position, rounded to about half a mile, and nothing else about you or the car. It is a forecast, not a reading from the car. Widgets and alerts never send a position.

## Walk-away lock (experimental, beta only)
Off until you set it up under **Lock**. Requires Android 12 or later, companion device support, Bluetooth and notification permissions, internet access, and a working Kia Connect plan. Pair the phone with the car first, then select that Bluetooth device and confirm Android’s association request. For Canada, lock once manually to save your Kia PIN.

Choose **Auto-lock delay** under Lock: **30 seconds, 1 minute, 5 minutes or Custom** (1–1800 seconds, up to 30 minutes). Existing settings default to 1 minute. Changing it cancels a pending, unsent countdown; the new delay applies to the next connection and disconnection.

After the chosen device disconnects, a notification counts down your chosen delay with a **Cancel** button. Reconnecting cancels before the lock request. The app sends one lock attempt through the existing Kia command path and reports Kia’s confirmation, rejection, or no answer. It never unlocks, never switches to another car, and never retries an uncertain command. Account/vehicle identity is checked again immediately before sending.

**Take your keys. This can lock them inside, or lock while someone is still in the car. Bluetooth disconnection does not prove you walked away.** Once the lock request is sent, it cannot be cancelled. Check the car yourself if locking is not confirmed.

Android can stop or delay background work. A killed process or reboot discards any countdown; it is never replayed later. Connect to the chosen car again to arm the next trip. Force-stopping the app prevents automation until you open it again. No location permission or polling of Kia’s status is used to detect departure. Existing left-unlocked alerts stay separate.

**Not tested on a real phone or car yet.** Try cancellation and reconnect cancellation near the car before relying on the lock command. Android 11 keeps manual locking and alerts.

## Car alerts
All are off until you turn them on under **Car alerts**.
- **Charging finished**: also tells you if charging stops early while the car is still plugged in. Unplugging sends nothing.
- **Left unlocked**: when the car looks parked and unlocked for about 20 minutes. It tells you once until the car is locked or driven.
- **Low 12V battery**: when it is below 50%. It tells you once until the battery is back to 65%.

The app compares the data Kia already has, about every half hour, so an alert can be half an hour late or more, and only knows what the car last told Kia. Don't rely on it to keep the car locked. It never wakes the car and never locks it by itself. If Kia turns down three checks in a row, you get a notification that alerts are paused.

## EV3, EV6 and EV9
New in 0.7 beta 2, and **not tested on real cars yet**. The app sees from your Kia account which car you have. Kia doesn't say how big the battery is, so the app guesses it from the year and trim and asks you once. It uses the size for charging time, energy and efficiency. You can change it under **More**, **Battery size**.

Sizes in kWh: EV3 58.3 or 81.4, EV6 58 or 77.4 up to 2024 and 63 or 84 from 2025, EV9 76.1 or 99.8.

## More than one car
If your Kia account has more than one of these cars, tap the car's name at the top to switch. Each car has its own color, climate settings and presets, and a new widget says **Tap to choose a car**. Every question and result names the car. Other kinds of cars on the account are hidden. If Kia stops listing the chosen car, the app says so and does not switch to another one by itself.

## Canada
Choose **Canada** on the sign-in screen. Distances are in kilometers and climate is in °C. Kia's one-time code comes by email. The app asks for your Kia PIN the first time you send a command. It is encrypted on the phone and sent only to Kia. If Kia turns the PIN down, the app deletes it instead of trying again, because Kia can lock it.

## Updates and betas
From 0.4 beta 1, the app looks for a new version on GitHub when you open it. Under **App updates** you can also turn on:
- **Update notifications**: checks about once a day and notifies you once for each new version.
- **Beta updates**: offers test versions too. It starts on if you installed a beta, and stays on when you move to a regular version. If you turn it off on a beta, you stay on that beta until the next regular version.

Beta versions have a list of things to try, under **What's new**. Mark what works and what doesn't, then copy the results and paste them in a message to the developer. They include the phone's model and Android version, your country and the car's model year. Nothing is sent by itself.

Tap **Download**, then open the file to install it. These checks send nothing about you or your car, and never contact Kia.

## Versions
- **2.0-beta.4 (beta)**: Home → Schedules brings calendar and regular departures onto the main page. Optional personal-key openrouteservice estimates use a saved start address and confirmed matched routes to calculate departure and preheat times, with encrypted caching, 24-hour freshness and a labelled fixed-offset fallback. No live traffic or background phone location.
- **2.0-beta.3 (beta)**: Ports the iPhone UK/Europe Pleos owner-key read-only connection, with explicit manual refresh, optional encrypted key storage, source timestamps and isolation from retained US/Canada accounts and background work.
- **2.0-beta.2 (beta)**: Version name matches iPhone; includes the 1.8.1 shared charging changes and retains experimental Android walk-away lock. No UK/Europe account setup.
- **1.8.1 (stable)**: Compact Charge layout, direct Batteries and efficiency, Home GPS matching, separate charging graphs with reported/calculated styles and help, oldest-first history, and complete-upload checks for updates. Promotes the previous Android beta charging features.
- **0.8-beta.4 (source changes)**: Post-charge rates for AC/home and fast charging, receipt/rate difference, manual charger brand and Home/Commercial labels, brand sorting and filters, and graphs from recorded battery/power observations.
- **0.8-beta.3**: Session-specific fast-charge prices, estimates as Kia supplies data, tappable session details and receipt totals, and Find a charger links to Google Maps or PlugShare.
- **0.8-beta.2**: ABRP joins the maps choices, and walk-away lock has a selectable delay with 30-second, 1-minute, 5-minute and custom options.
- **0.8-beta.1 (prototype, unpublished)**: Optional walk-away lock after Bluetooth disconnection, with a 60-second countdown and cancellation. Android 12 or later. Not tested on a real phone or car.
- **0.7-beta.3**: Shows whether battery preconditioning is on, if Kia sends it. Adds Copy car data, for finding out what else a car can tell.
- **0.7-beta.2**: Adds the Kia EV3, EV6 and EV9, not tested on real cars yet. New app icon, a white car on teal.
- **0.7-beta.1**: Preheat starts climate by itself before you leave, at regular times or before calendar events that have an address.
- **0.6-beta.3**: Built for Android 16. It still works on Android 11 and later.
- **0.6-beta.2**: Fixes climate that kept saying On after a drive. Canada: Refresh from the car updates everything, and an older battery level is shown with its age instead of nothing. Charging power and time left are back on the main screen, and pages no longer slide under the phone's clock. Battery use is now called Batteries and efficiency.
- **0.6-beta.1**: A new home screen like the iPhone version, with signs beside the car that you can tap. Charge, Climate and Lock have their own pages, and settings are under More.
- **0.5**: The first regular version with everything from the 0.4 and 0.5 betas: widgets, car alerts, auto climate, seats, wheel and defrost, presets, charge limits, charging history, battery use, low-rate hours, Find my car, car pictures and update notices.
- **0.5-beta.3**: Warns when the 12V battery is low, in the app and with an optional notification.
- **0.5-beta.2**: Betas have a list of things to try, under What's new, with a button to copy the results for the developer.
- **0.5-beta.1**: Auto climate heats or cools by the weather at the car, and asks before it starts.
- **0.4-beta.10**: Low-rate hours, for power plans with cheaper hours, with Find my plan for more than 50 US power companies.
- **0.4-beta.9**: Charging history with energy and cost. Battery use with charts, efficiency and a log you can save. The picture follows the car's year, with newer pictures in all seven colors for 2023 and later, or use your own photo.
- **0.4-beta.8**: Charging time left and level. Low tire, open doors and low 12V battery on the widgets. Your own name for the car, °F or °C, light or dark widgets, a choice of maps app, a setup guide, and an optional outside temperature (US).
- **0.4-beta.7**: Adds a What's new page, under App updates.
- **0.4-beta.6**: Optional alerts when charging finishes or stops, and when the car may have been left unlocked. Adds a donate button at the bottom.
- **0.4-beta.5**: Six car colors, for the app and the wide widget.
- **0.4-beta.4**: Switches between the Niro EVs on one Kia account. Each has its own climate settings, presets and widgets. Canada: keeps the battery level from Refresh from the car after the app is closed, for cars whose saved data leaves it out.
- **0.4-beta.3**: Canada: looks for the battery level and range in more places, for cars that showed neither. If they are still missing, you can copy a report for the developer. Refresh from the car now uses what the car sends.
- **0.4-beta.2**: Adds home screen widgets. Looks for updates in this project instead of the iPhone one. Fixes a crash on Android 14 and later when update notifications are turned on.
- **0.4-beta.1**: Adds update notices, a beta channel, seat, wheel and defrost settings, climate presets, charge limits and Find my car.
- **0.3.1**: Safety: climate only starts if Kia lists your car as fully electric. Adds the new logo and icon.
- **0.3**: Adds lock, unlock, climate and charging for Canada.
- **0.2**: Adds Canadian sign-in and read-only status.
- **0.1**: First version, US only.

## Install
You need Android 11 or later and a US or Canadian Kia account.
1. On your phone, download `niro-direct-android-1.8.1.apk` from the [1.8.1 stable release](https://github.com/bobdallama/niro-direct-android/releases/tag/v1.8.1). To get new features sooner, with less testing, turn on **Beta updates** in the app afterward, or download the [2.0 beta 4 release](https://github.com/bobdallama/niro-direct-android/releases/tag/v2.0-beta.4) instead.
2. Open the file. Android asks you to allow installs from your browser or files app, because this isn't from the Play Store.

Later versions install over the one you have, and your sign-in stays. If you have 0.3 or 0.3.1, install 1.8.1 by hand, because those can't check for updates. If 0.4 beta 1 crashes each time you open it, install 1.8.1 over it. Don't uninstall it first, or you will have to sign in again.

**To build it yourself:** open this project in Android Studio and tap **Run**, or run `./gradlew -PniroChannel=beta assembleRelease` with the Android SDK (platform 36) installed. Use `-PniroChannel=stable` for 1.8.1; the default is beta (currently 2.0 beta 3). Local builds use the local debug signing key. Official upgrade APKs must be signed separately with the existing owner-held key, which is never stored in this repository. Keep future version codes above 32 and increasing across both channels.

## Trying it the first time
1. Open the made-up car, to check that the app runs.
2. Sign in and compare the status with the Kia app. This sends no commands to the car.
3. Try lock, climate, charging and then unlock, while you are near the car.

This is unofficial and not connected with Kia. Kia can change its service at any time and stop the app from working.

## Credits
The pictures of the 2023 and later Niro EV are made from [2023 KIA Niro 3 EV - 68kWh (201PS) Electric - Infra Red - 04-2024, Front](https://commons.wikimedia.org/wiki/File:2023_KIA_Niro_3_EV_-_68kWh_(201PS)_Electric_-_Infra_Red_-_04-2024,_Front.jpg) by Harvey Bold, under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Changes: cut out, flipped, license plates removed, windows darkened, recolored and made smaller. The changed pictures (`car23_*.png`) are under CC BY 4.0 too.

The pictures of the EV3, EV6 and EV9 are made from these photos, under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). Changes: cut out, made white or brighter, license plates removed, windows darkened and made smaller. The changed pictures (`car_ev3.png`, `car_ev6.png` and `car_ev9.png`) are under CC BY-SA 4.0 too.
- EV3: [Kia EV3 GT-Line Automesse Ludwigsburg 2025 DSC 2635 (cropped)](https://commons.wikimedia.org/wiki/File:Kia_EV3_GT-Line_Automesse_Ludwigsburg_2025_DSC_2635_(cropped).jpg) by Alexander Migl
- EV6: [Kia EV6 GT-Line IMG 5192](https://commons.wikimedia.org/wiki/File:Kia_EV6_GT-Line_IMG_5192.jpg) by Alexander Migl
- EV9: [2024 Kia EV9, front 11.15.24](https://commons.wikimedia.org/wiki/File:2024_Kia_EV9,_front_11.15.24.jpg) by Kevauto

## Donate
<a href="https://ko-fi.com/bobdallama"><img src="images/ko-fi-button.png" alt="Buy me a Ko-fi 🙂" height="48"></a>

Please don't feel you have to. The apps are free, and every feature works the same either way.
