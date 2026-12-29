package io.github.bobdallama.nirodirect

/** The only page the donate buttons open. */
const val DONATE = "https://ko-fi.com/bobdallama"

class News(version: String, vararg val changes: String) { val version = Version.parse(version)!! }

/** What changed in each version, newest first. Every release needs an entry here, with one or two short lines. */
val NEWS = listOf(
    News("2.0-beta.2", "Aligned with iPhone’s beta version number and latest shared charging features. Includes the 1.8.1 charging update below; Android’s experimental Bluetooth walk-away lock stays in beta.",
        "Android still supports US and Canadian Kia accounts. The iPhone 2.0 UK/Europe setup is not included."),
    News("1.8.1", "Charge now has compact idle and active layouts, two recent sessions, a separate Charging settings page and direct Batteries and efficiency access. Session rates, receipts, charger brands and filters are now in stable too.",
        "Save Home from fresh car GPS or precise phone GPS. Fresh car GPS can label active AC charging Home; manual choices stay in control. Session graphs distinguish reported readings from calculated net battery energy, use a saved session battery size and leave long gaps open.",
        "Version numbers now follow iPhone. The app ID and data storage stay the same. Update checks ignore incomplete APK uploads. Turning beta updates off waits for a newer stable Android version; it cannot roll an installed beta back."),
    News("0.8-beta.4", "Add a session rate and receipt total after AC/home or fast charging. Taxes and other fees shows the final total minus the charging subtotal; a lower total shows Discount / adjustment. Optional billed kWh or minutes improve the calculation.",
        "Save Home or Commercial and a charger brand: ten common networks plus Other. Sort or filter history by brand and location type. Session graphs show retained Kia battery and power observations when available."),
    News("0.8-beta.3", "Enter a fast charger’s rate per kWh or minute, plus a session fee. Charge shows an estimate as Kia supplies new data, and an estimated total at the DC limit when enough data is available.",
        "Tap a charging record for battery levels, energy, observed times, power when recorded, and cost. You can enter a receipt total. Find a charger opens Google Maps or PlugShare."),
    News("0.8-beta.2", "ABRP (A Better Routeplanner) is now a maps choice alongside Google Maps and Waze, under More. Find my car can open an ABRP route to the car.",
        "Choose the walk-away lock delay under Lock: 30 seconds, 1 minute, 5 minutes or Custom (1–1800 seconds). The default stays 1 minute. Changing the delay cancels a countdown that has not sent the command yet."),
    News("0.8-beta.1", "Experimental walk-away lock, under Lock. Choose the car’s paired Bluetooth device. After disconnection it waits 60 seconds, with a Cancel button; reconnecting cancels before sending.",
        "Off until you set it up. Needs Android 12 or later. Take your keys: it can lock them inside, or lock while someone is still in the car. Not tested on a real phone or car yet."),
    News("0.7-beta.3", "Shows whether battery preconditioning is on, under Car status and Charge, if Kia sends it for your car.",
        "Copy car data, under More: what Kia sent about your car, without your name, location or vehicle ID. It helps to find out what else the app could show."),
    News("0.7-beta.2", "New, and not tested on real cars yet: the Kia EV3, EV6 and EV9. The app sees which one you have, shows a picture of it and uses its battery size. It asks once which battery your car has.",
        "If you have one next to a Niro EV on your Kia account, it now shows up too. Tap the car's name to switch.", "The app has a new icon: a white car on teal. It is still the same app."),
    News("0.7-beta.1", "Preheat, under Climate: starts climate by itself so the car is ready when you leave. Set regular times, or let it follow events in your phone's calendar that have an address. It is off until you turn it on.",
        "It tells you each time, with a Stop button. It leaves the car alone if the battery is low and it isn't plugged in, or if it's in use."),
    News("0.6-beta.3", "Built for Android 16. Nothing looks different, and it still works on Android 11 and later."),
    News("0.6-beta.2", "Climate no longer stays on \"On\" after a drive: if the car turns down a stop, the app asks the car what is really going on. An \"on\" from more than 30 minutes ago says that it may be off by now.",
        "Canada: Refresh from the car now updates everything, not only the battery. If Kia leaves the battery out, you see the last known level and how old it is.", "The main screen shows charging power and time left again. Pages no longer slide under the phone's clock. Battery use, under Charge, is now called Batteries and efficiency."),
    News("0.6-beta.1", "A new home screen, laid out like the iPhone version: small signs beside the car show what is open, low, locked or plugged in. Tap one to act on it or see more.",
        "Charge, Climate and Lock have their own pages. Tap the name of one to open it. Find my car is under Lock. Settings, alerts and updates are under More."),
    News("0.5", "The first regular version with everything from the betas: widgets, car alerts, auto climate, seats and defrost, presets, charge limits, charging history, battery use, low-rate hours, Find my car and car pictures.",
        "If you had a beta, you still get betas. You can turn them off under App updates."),
    News("0.5-beta.3", "Warns you when the 12V battery is low, because the car may then ignore commands. You can also get a notification: turn it on under Car alerts."),
    News("0.5-beta.2", "Betas have a list of things to try, on this page. Mark what works and what doesn't, then copy your results for the developer."),
    News("0.5-beta.1", "Auto climate: looks up the weather at your car, then offers to heat or cool. It asks before it starts. Turn it on under Climate."),
    News("0.4-beta.10", "Low-rate hours, for power plans with cheaper hours. Warns you before charging at the regular rate, and prices your charging history. Find my plan fills in the hours and prices for more than 50 US power companies."),
    News("0.4-beta.9", "Charging history, with energy and cost for each month. Battery use, with charts, efficiency and a log you can save. Both start recording now.",
        "The picture follows your car's year, and its color in the US. Or choose them yourself under More, or use your own photo."),
    News("0.4-beta.8", "Charging time left and charging level.", "Widgets show a low tire, open doors and a low 12V battery.",
        "Under More: your own name for the car, °F or °C, light or dark widgets, a choice of maps app, and a setup guide.", "Optional outside temperature at the car (US)."),
    News("0.4-beta.7", "This page, so you can see what changed after you update."),
    News("0.4-beta.6", "Alerts when charging finishes or stops early, and when the car may have been left unlocked. Turn them on under Car alerts."),
    News("0.4-beta.5", "Six car colors. Pick one under More."),
    News("0.4-beta.4", "Switch between the Niro EVs on one Kia account. Tap the car's name at the top.", "Canada: battery and range for cars that showed neither. Refresh from the car once if they are blank."),
    News("0.4-beta.2", "Home screen widgets.", "Fixed a crash on Android 14 and later when update notifications were turned on."),
    News("0.4-beta.1", "Seat, wheel and defrost settings, climate presets, charge limits and Find my car.", "Tells you when there is a new version."),
    News("0.3.1", "Safety: climate only starts if Kia lists your car as fully electric."),
    News("0.3", "Lock, unlock, climate and charging for Canada."),
).filter { it.version <= Updates.installed }
