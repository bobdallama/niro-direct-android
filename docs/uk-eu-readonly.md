# UK/Europe read-only connection — Android 2.0 beta 3

This ports the UK/Europe mode from the iPhone 2.0 beta into the Android beta. It uses the official Pleos Vehicle Data API for eligible private Kia owners. It does not add remote controls or promise eligibility for every European country, vehicle or account. Android owner-account verification is still required.

## Connect on the phone

1. Install the beta over the existing Android app without uninstalling it. New installations offer an account connection picker. Existing working US/Canada accounts keep their current setup.
2. Open **More → Kia account → Account region / connection → UK/Europe — read-only**. Choose the service for the Kia account, not the phone's location.
3. Obtain an owner **My Vehicle Data API** key through [Pleos's official instructions](https://document.pleos.ai/en/api-reference/vehicle-data-api/getting-started/for-private-users/request-my-vehicle-api-key). Select **Kia**. Enter the **Client ID** and **Client Secret** only in the Android app. Do not enter a Kia password or share keys in chat.
4. **Connect once** is the default. Explicitly enable **Remember Pleos key** to store the owner key encrypted in a separate Android Keystore-backed namespace. A remembered key still requires an explicit connection action on the next app session. Access tokens, vehicle selection and results are held only in memory.
5. Select a vehicle returned by the account, then tap **Refresh status**. There is no automatic refresh. A one-minute local interval prevents repeated taps; it is not a claim about the service's quota.

Vehicles linked after the key was issued may require a newly issued key. Revoking a key invalidates its tokens. Reconnect explicitly after a rejected or expired token; the app does not retry credentials automatically. Forget removes the local key and readings; server-side revocation is performed through Pleos.

## Data shown

Battery percentage, plug/charging state, AC/DC targets, reported remaining minutes, EV range, odometer, ignition/parked state, reported doors/hood/trunk, climate status and temperatures, and location availability are displayed when supplied. Missing, invalid or unsupported values remain unknown; valid zero and false values are retained.

Each section displays the vehicle's own source timestamp. The server envelope timestamp is not used as a fallback. Older than ten minutes is labeled stale; more than two minutes ahead is labeled future. These are display rules, not freshness guarantees. Distances use their reported unit before conversion to km/miles; unsupported units are not guessed. Temperature is displayed in Celsius. Battery size, reported charging power, session energy and prices are not inferred.

Location is displayed only after **Show last reported location** and only for documented WGS84 coordinates. There is no coordinate conversion or phone-location request for this connection. The optional copied diagnostic summary has an explicit allowlist excluding keys, tokens, VINs, names, coordinates and raw responses. Copying sends nothing automatically.

## Account and background isolation

Switching connections retains the existing US/Canada credentials, settings, per-car history and automation setup. Pleos owner keys use separate encrypted preferences. No Pleos result is written into charging or battery history, and no US/Canada session data is presented as a UK/Europe reading.

While UK/Europe is selected:

- No lock/unlock, climate or charging actions, charge-limit changes, wake requests, prices or session imports are available.
- Legacy widgets show a read-only placeholder. Widget refresh, old widget command intents, car alerts, preheat start/stop and Bluetooth walk-away lock are blocked.
- Existing jobs and alarms are paused without deleting their settings. Pending Bluetooth countdowns are discarded and never replayed.
- Every US/Canada transport checks both the connection and its revision before and after a request. An API instance created before switching cannot become valid again merely by switching back.

Use **Account region / connection** to explicitly return to the retained US/Canada account. Its normal background features can resume. Reconnect the car's Bluetooth before testing walk-away lock again. Canceling the picker leaves the current connection unchanged. A previously running remote action cannot be undone by switching connections; switching waits for the current serialized Kia operation to finish.

## Protocol and validation

The adapter permits only the owner-token POST and the consent list plus five documented status GET routes, all on `https://api.pleos.ai`, with `Brand: kia`. Redirects are not followed. Consent is rechecked before each status refresh. A 401 clears the in-memory session. A 429 stops remaining reads without retries; individual unavailable sections can coexist with successful readings. Errors and diagnostics do not expose raw API bodies or transport exception details.

Automated tests cover the contract, account/vehicle selection, consent removal, partial errors, rate limits, nulls/units/timestamps, redaction, optional key retention, connection switching, legacy transport guards and background suppression. Native Compose tests cover onboarding, key entry, secret disposal on restoration, read-only results and explicit location disclosure. Real Android setup and live owner readings still need confirmation against the official Kia app.

Official references: [owner token](https://document.pleos.ai/en/api-reference/vehicle-data-api/authentication-authorization/for-private-users/get-access-token), [consented vehicles](https://document.pleos.ai/en/api-reference/vehicle-data-api/vehicle-data-api/for-private-users/get-vehicles), [battery/charging](https://document.pleos.ai/en/api-reference/vehicle-data-api/vehicle-data-api/common/get-battery-charging-status), [powertrain/range](https://document.pleos.ai/en/api-reference/vehicle-data-api/vehicle-data-api/common/get-powertrain-status), [location](https://document.pleos.ai/en/api-reference/vehicle-data-api/vehicle-data-api/common/get-location-info), [operation/odometer](https://document.pleos.ai/en/api-reference/vehicle-data-api/vehicle-data-api/common/get-vehicle-operation-status), [doors/climate](https://document.pleos.ai/en/api-reference/vehicle-data-api/vehicle-data-api/common/get-vehicle-status).
