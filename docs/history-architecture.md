# Accepted history architecture

Base is candidate A, score 9/10. Candidate B scored 8/10. Cross-judge gpt-6.1-terra and root agree on a pure selected-session model plus shared presentation and independent history hosts. Both candidates converge on rejecting historical-mode flags scattered through the old Activities.

Caller flow: load bounded seven-day snapshot on IO; list sessions; navigate using serializable ref; reload exact content and predecessor evidence; resolve or show unavailable; compute all modules from selected frozen range with health inputs no later than its end. Never fallback to latest or nearest timestamp.

Grafts from B: handle FULL as charging hold for power interpretation; keep separate missing-gap and health-integration policies; unsupported old timestamp provenance remains explicit; no current-device metadata mislabeled historical. Existing interval constants are 2 seconds active and 10 seconds screen-off idle. Conservative long-gap splitting must be named, tested and marked incomplete, not called a real plug event.

Simplifications: no session table, archive, deletion generation, network fields, general repository framework or new chart library. Reuse BatteryStatsItem directly if practical. No debug Activity or exported fixture API is needed. Root has verified external SQLite fixture injection by adb push + run-as copy and SHA-256 round trip. Both shell-stream and exec-in piped writes truncated on this host; those rejected approaches are not used.

A ref freezes the observed prefix. Reopening the list yields an updated ongoing ref; explicit refresh may validate the old prefix then extend only the same session. The UI need not continuously update completed details. Changed/deleted content must return unavailable. Byte-identical reconstruction cannot be distinguished without persistent identity; do not claim permanent archival IDs.

Time remains in the existing stored clock domain. API>=28 writer encodes local wall time as UTC. New historical labels decode those values as UTC wall time to avoid double offsets; API<28 uses actual epoch. Do not migrate or change the writer globally. Test both modes and disclose timezone-change ambiguity.

Contract and exact types may be simplified by the owner without weakening identity, range, errors, as-of or seven-day constraints. Record material deviations with evidence. Root owns emulator; owner must not drive it.

## Implementation reconciliation

`HistorySnapshot.build` owns seven-day segmentation. Immutable `HistorySample` rows are copied from the existing mutable SQLite records. `SessionRef` is a serializable frozen range with SHA-256 over every row field and immediate preceding/following boundary evidence. `resolve` returns null on changes; the hosts show unavailable and never select latest. An ongoing reference accepts only an unchanged prefix. It does not grow implicitly.

`BatteryStatsRecordAnalysis.forSession` supplies the selected samples and health rows through the selected end to the existing formulas. Existing latest-screen APIs retain their policy. The confirmed latest discharge off-by-one was fixed after a failing regression. FULL contributes charging-side nonnegative power rather than discharge power. Health integration splits its own charging runs at gaps; its integration cap and history's segmentation threshold remain separately named policies.

History gaps greater than 120 seconds split records. BackgroundService uses 2 seconds while active and 10 seconds while idle. Thus this policy tolerates up to 12 missed idle samples, or 60 active samples. It is a conservative missing-data boundary, not an unplug event. UNKNOWN also splits and is not shown as a fabricated session. The first retained segment is incomplete because its earlier boundary cannot be proven inside the explicit window.

History chart context extends at most one quarter of the selected span on each side, capped at one hour, with a one-second minimum. Only actual nearby samples are included. A point-only domain expands for layout. Context and selection share a relative Long-to-Double-to-Float X projection and fixed 0..100 Y. Runs split before extrema-preserving reduction. Paths are cached at draw size and colors; no query or selection occurs during composition.

`HistoryActivity` and `HistoryDetailActivity` use lifecycle-bound IO loads on start and cancel their jobs on stop. A single SQLite read transaction supplies one bounded snapshot. Read failures remain failures; a dropped history table is empty. Returning to an already-open detail revalidates its original Intent reference. The detail does not replace an expired record with another one. One LazyColumn owns all detail scrolling and expandable app rows.

`BatteryAnalysisCards` contains the extracted six-stat charging card, screen statistics, power/temperature chart and expandable app row; both old Activities and history use them. The shared health card uses the same report and now makes insufficient samples and current device metadata explicit. Uninstalled applications use package names and a default icon. App percentages with a zero denominator are unavailable.

The two storage clock encodings remain unchanged. New history labels decode Android 28+ timestamps as UTC wall time and earlier timestamps as real epochs in the device zone. This avoids double-offsetting old wall-clock records. Rows do not contain timezone or platform provenance, so timezone changes and upgrades cannot be reconstructed reliably.

No new database schema, chart library, navigation framework, debug import surface, network data, archive, filters or notification feature was added.
