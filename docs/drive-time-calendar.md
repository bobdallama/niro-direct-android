# Calendar drive-time estimates (2.0 beta 4)

Open **Home → Schedules**, enable Preheat, then enable addressed calendar events and choose calendars. Regular departure times and existing schedules are preserved. Scheduling remains off until explicitly enabled. Stable 1.8.1 retains Climate → Preheat.

## Optional routing setup

Choose **Set up drive-time lookup**. Enter your own [HeiGIT/openrouteservice key](https://account.heigit.org/) and a full start address with city and postcode. **Enable & share addresses** authorizes sending that address, eligible event addresses and route coordinates to HeiGIT. Event titles, calendar names, Kia credentials and vehicle identifiers are not sent to the routing service.

Every estimate uses the saved start address: it does not track your phone or follow your car. Change the address if you will leave from somewhere else. No live traffic, parking, charging stops or other stops are included. The free-tier service has provider-controlled quotas; see your account dashboard for current limits.

Each route card displays the matched start/destination, estimated drive minutes, check age, departure time and preheat start. Choose **Use matched addresses** after checking each new matched route. Until confirmation, the fixed offset applies. Confirmation is remembered for the same route coordinates and event address on that car/account; setup changes clear confirmations. Ambiguous and locality-only matches are rejected rather than routed from an approximate town centre.

Departure = event start − estimated driving duration (rounded up to whole minutes).
Preheat start = departure − configured climate run time.

If there is no valid estimate, the existing **Leave before the event** offset applies and the departure is labelled **Fixed … min offset**. Estimates expire after 24 hours. Offline, permission loss, bad key, quota, ambiguous address and routes over 12 hours do not produce invented ETAs.

## Refresh and privacy

Setup and **Update drive times** refresh estimates. Existing calendar-change and roughly three-hour scheduling jobs refresh eligible events while Preheat and calendar scheduling are enabled. Android may delay jobs. Up to eight upcoming, unskipped events from included calendars are processed per batch; fresh estimates are reused. Attempts have a one-minute cooldown, with no automatic per-request retries. The refreshed batch retains only its own route records rather than a growing address history.

Keys, saved origin and route cache use the existing Android Keystore-backed encrypted storage in a separate `routing` namespace. Android backups are disabled. No API key is bundled in the APK. Removing lookup deletes the key, start address and cache; signing out also clears them. Changing the setup invalidates old estimates. Event edits, car/account/region and connection revisions are part of the cache context. Pending requests cannot commit a result after their context changes.

UK/Europe remains read-only: these changes do not enable unsupported climate commands, widgets or imports. Routing does not contact Kia or wake a car. Existing exact-alarm, notifications, PIN, battery and in-use checks still apply before automated climate commands.

## Service references

- [Current HeiGIT endpoint migration](https://ask.openrouteservice.org/t/deprecating-api-openrouteservice-org-in-favour-of-api-heigit-org/7912)
- [Directions contract](https://giscience.github.io/openrouteservice/api-reference/endpoints/directions/requests-and-return-types)
- [Photon migration](https://ask.openrouteservice.org/t/deprecating-geocoding-service-pelias-in-favour-of-photon/8276) and [geocoding contract](https://github.com/komoot/photon/blob/master/docs/api-v1.md)
- [openrouteservice terms](https://openrouteservice.org/terms-of-service/)
- © openrouteservice by HeiGIT; [OpenStreetMap contributors](https://www.openstreetmap.org/copyright).

The implementation uses `api.heigit.org/photon/v1/api` and `api.heigit.org/openrouteservice/v2/directions/driving-car/json`, with the personal key in an Authorization header and redirects refused.

## Validation and remaining field checks

`DriveTimesTest` covers the API contracts using fixtures, invalid/ambiguous results, failures, freshness, cache invalidation, batch bounds and context changes during requests. `SchedulesScreenTest` exercises navigation, explicit setup consent, departure display and fallback; it also renders screenshots with fictional sample data. `PreheatTest` covers the existing command scheduling and gating behavior.

A real owner key, a physical phone background schedule and a real vehicle command must still be checked by an opted-in owner. Automated tests do not establish on-device scheduling reliability or validate a personal key's active service permissions.

Tracking: [drive-time estimates #1](https://github.com/bobdallama/niro-direct-android/issues/1), [Home Schedules #2](https://github.com/bobdallama/niro-direct-android/issues/2).
