# Familjekalendern: Android performance audit, 2026-12-04

Baseline: signed 4.3.20261204.1063 (69,837,535 bytes,
SHA-256 `48918ca8add44d45de95718804b8fe867ab1fd4b094047484714a7d7eb3452e7`).
Downloaded the public release, checked its hash and ZIP contents; the APK had no corrupt entries.

| APK section | Compressed bytes in baseline | Decision |
|---|---:|---|
| Bundled native OCR libraries | 41,071,052 | Keep offline OCR and all existing architectures. An ABI-specific delivery strategy should retain a universal fallback and be tested for in-app updating. |
| DEX | 17,977,712 | Evaluate release shrinking separately with runtime coverage for OCR, push, widgets, persistence, updates and optional integrations. |
| Resources | 8,340,281 | Keep original graphics and widget materials. Do not trade visual fidelity for a small APK saving. |
| Model files and other assets | 1,328,592 | Keep OCR models available offline. |

## Implemented

- Startup and theme changes: validate selected images with a bounded thumbnail, decode the display bitmap off the UI thread, retain a reusable bitmap for the unchanged photo, and replace the saved image only after validation. The display resolution limit is unchanged.
- Calendar: prepare booking times once and sweep dates with an active set instead of rescanning every event for every date. Reuse that result in the month view and compute off the UI thread. Reuse the date index when selecting a day.
- Sync: load independent members, shopping and calendar data concurrently, keep existing filters/fallback, and decode event pages incrementally instead of retaining a second JSON array for full history.
- Widget: do not schedule work when there is no widget, and skip unchanged counter updates. Keep the existing themes, manual refresh and offline data.

## Verification to finish on Android hardware

Compare the same populated test family on the same device, before/after; cold and warm start to first useful calendar, scrolling and month changes, reopen a calendar with a large photo, widget refresh and offline/online transitions. Verify notification and widget tap paths, private and recurring reminders, OCR, update install, shopping/To-do and optional location/Health Connect flows. No live family records or notifications are needed for testing. APK/CI checks alone cannot substantiate frame times, battery savings or a percentage improvement on a phone.
