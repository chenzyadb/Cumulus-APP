# History verification

Run with JDK 17 and the existing Android SDK:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --console=plain
```

The unit tests use JUnit 4.13.2 through the existing version catalog. There are 21 tests: 19 in `BatteryHistoryTest` and two in `BatteryStatsRecordAnalysisTest`. They call pure row/session/report/time functions without Android mock calls.

The focused regression `latestDischargeIncludesBothEndpointsAndExcludesCharging` failed before the production fix with `expected:<2> but was:<1>` for used percentage. The old slice mixed the preceding charging row and omitted the final discharge row. The fixed slice includes both discharge endpoints and excludes charging. Charging-only data produces no discharge report.

Coverage includes short selected charging without latest fallback, FULL holding at full, 120/121-second gaps, UNKNOWN, explicit seven-day retention, frozen ongoing prefixes, endpoint removal, same-second replacement, previous and following boundary changes, empty and single-point data, snapshot immutability, bounded historical health, health gaps, shared Long time projection, unavailable app percentages, legacy wall-clock labels in UTC and Shanghai, and actual-epoch cross-day labels.

Pure tests and build/lint do not verify rendered layout, lifecycle interaction, SQLite failure rendering or navigation on a device. The parent task owns emulator acceptance, screenshots and video. Use external SQLite fixtures through adb/run-as on the dedicated emulator; this branch adds no fixture import or exported debug component. Check older charge and discharge selection against expected endpoints, app expansion, light/dark themes, empty/single/gap data, clearing while detail is stopped, process recreation, and the original home/analysis/charging/settings entries. A 302400-row fixture represents seven days at the fastest two-second cadence; IO, first display and repeated scrolling must be observed on that device before a performance claim.

Remaining limits: sampling cannot recover exact plug events or missing screen state. Health is an estimate from retained qualifying samples as of the selected end, not a saved historical health snapshot. Identical deletion/recreation cannot be distinguished without persistent identity. The feature does not archive records outside the seven-day window. Historical timezone changes remain ambiguous.

## Local check result

On 2026-11-10, `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug` completed successfully after the final source cleanup. Test XML reports 19 + 2 tests, zero failures and zero errors. Lint reports zero errors and 36 warnings: 24 GradleDependency, three AndroidGradlePluginVersion, four VectorPath, three UnusedResources, one DefaultLocale and one MonochromeLauncherIcon. The parent reran lint on unchanged main with the same tools and cache and confirmed the same 36 warnings. No lint suppressions or unrelated dependency upgrades were introduced to reduce that count. The Impeccable mechanical detector returned an empty findings array for the new hosts, history chart and shared cards; rendered review remains the parent emulator gate.

The owner's uncommitted `work/history-development` directory contains the original red JUnit XML, final check log, green JUnit XML and lint XML/counts. Temporary logs are not part of the feature commit. The APK is `app/build/outputs/apk/debug/app-debug.apk` using the original application ID. The parent may build a separate preview application ID externally for safe side-by-side installation.
