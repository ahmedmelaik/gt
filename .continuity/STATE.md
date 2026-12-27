# Continuity — GTIN Search (gt)

_Last finalized: 2026-12-27 · session: continuity-setup_

This repo is public: no account details, exports or personal data in this file.

## Now
- [observed] Nothing recorded as mid-flight. Last change on main is 5065aea (2026-12-21): separate price, strength, pack, volume and form fields, plus merged links.

## Next action
- [unknown] Not set yet. Fill in at the end of the next work session.

## Decisions
- [observed] The UI is one HTML page in a WebView; Kotlin supplies scanning, files, notifications and network through the `Android` bridge.
- [observed] Release APKs are signed with the debug key (`app/build.gradle.kts`); the README says to make a keystore before Google Play.

## Known failures
- [observed] Maven Central can answer 429 during builds; `build.yml` caches Gradle and retries up to 3 times.

## Validation expectations
- [observed] The "Build APK" workflow must pass. It runs on every push to main and replaces the APK in the `latest` release. It passed for 5065aea.
- [observed] There are no automated tests in the repo.

## Entry points
- `app/src/main/assets/index.html` — the app's screens and logic
- `app/src/main/assets/links.json` — built-in links; `sfda.json` — SFDA drug list
- `app/src/main/java/com/gtin/search/MainActivity.kt:87` — `Bridge`, the functions the page can call
- `app/src/main/java/com/gtin/search/ExpiryWorker.kt:30` — expiry notifications
- `scripts/scrape_sfda.py` — refreshes `sfda.json` (monthly, `scrape.yml`)

## Unresolved risks
- [unknown] None investigated yet.
