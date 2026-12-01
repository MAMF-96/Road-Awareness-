# Handoff — Road Awareness (وعي الطريق)

State at commit `75e47ab` on `main` (2026-12-01). Every change is pushed straight to `main`; no branches.

## 1. Goal

No-destination road-awareness HUD for a driver following a friend's spoken directions ("2nd street on the right after the bridge").
For ~3 km ahead on the current road it shows every side street on both sides (including streets reached only via the slow lane), the along-road distance, the side, and whether you can enter.
It also shows bridges, tunnels, forks, curves and landmarks. Names are Arabic + English.
Full brief: the user's `claude.md` (purpose, UX rules, non-goals). Key rules:
- Fixed 3 km horizon, not tied to speed.
- Names ≥ 16sp, nothing < 13sp, no ellipsis.
- Dark glass UI always.
- No list of passed streets while driving.
- The main road is never shown as its own branch.

## 2. Where things stand

- **CI** (`.github/workflows/android-ci.yml`) is green on `75e47ab`:
  - debug build
  - 173 unit tests
  - R8 release build
  - lint runs report-only.
- The app runs in Google AI Studio (synced with GitHub `main`).
- The last AI Studio run froze once. AI Studio fixed it in `23608f7`:
  - removed `symbolSortKey`
  - de-duplicated `setGeoJson`
  - sanitized coordinates
  - pruned badge images
  - added MapLibre ProGuard keep rules
- **Not yet verified on the device:**
  - The street-name badges with the sign-plate side numbers.
  - The colour meanings:
    - nearest = blue
    - no entry = red
    - via slow lane = amber
    - everything else = grey
  - Long-press "count from here".
  - The search one-line answer.
  - HMM matching.

## 3. Files involved

| Area | File |
| --- | --- |
| Map, layers, street badges, light-map road contrast | `app/src/main/java/com/example/ui/components/MapLibreHudView.kt` |
| Which streets get a map badge, name cleanup | `app/src/main/java/com/example/domain/StreetLabelPlanner.kt` |
| Side numbers (R1/R2), count-from anchor | `app/src/main/java/com/example/domain/SideOrdinalCounter.kt` |
| Map matching, Uncertain rules, HMM + hysteresis | `app/src/main/java/com/example/domain/MapMatcher.kt` |
| Curves (skip squares/roundabouts), analysis | `app/src/main/java/com/example/domain/AheadGraphAnalyzer.kt` |
| Ladder rows, slow-road rules, side plate, long-press | `app/src/main/java/com/example/ui/components/RoadLadderSection.kt` |
| Thin HUD, NEXT card, "Counting from" chip | `app/src/main/java/com/example/ui/components/CompactHud.kt` |
| Search one-line answer | `app/src/main/java/com/example/ui/components/SearchSheet.kt` |
| Uncertain chip (2.5 s debounce) | `app/src/main/java/com/example/ui/components/StatusChipsAndModeControl.kt` |
| ViewModel: chunk publish, odometer, ordinals, trip history | `app/src/main/java/com/example/ui/RoadAwarenessViewModel.kt` |
| Settings (DataStore injectable, defaults) | `app/src/main/java/com/example/data/local/SettingsDataStore.kt` |
| Strings EN/AR | `app/src/main/res/values/strings.xml`, `values-ar/strings.xml` |
| CI | `.github/workflows/android-ci.yml` (inputs `ref` = full SHA, `tests` = comma list) |

## 4. What changed (this session, newest last)

- **Tests:**
  - CI unit tests went from about 22 failing plus one hang to all green.
  - The hang was `preferencesDataStore` under Robolectric. Fix: `SettingsRepository` takes an injectable `DataStore`.
- **HUD/ladder flicker:**
  - Cause: the raw 0–600 m analysis chunk overwrote the tracker result every cycle.
  - Fix: the chunk is now published only to an empty screen or on a new road.
- **Missing pins:**
  - Streets that exist only in the timeline (pass-by, slow road) were not marked on the map.
  - Later this was replaced by the badges.
- **Street names:**
  - First a Compose overlay, then a MapLibre text layer, then bitmap badges like the landmark pins.
  - Android shapes the Arabic text.
  - An LRM keeps the side arrow on the correct side.
- **Settings:**
  - Removed the "Real glass" and "Reduce transparency" options; both are forced off.
  - The schematic is on by default.
  - Trip history is on by default.
- **Light map:** darker road casings.
- **Fixes from the drive video:**
  - The slow-road row is dropped once its end is ≤ 5 m away.
  - The "Slow road" placeholder is hidden from the map.
  - No "Curve 179°" on squares or roundabouts.
  - Uncertain ignores same-named roads and a service road beside a main road, and the chip shows only after 2.5 s.
- **Brief conflicts fixed:**
  - Fixed horizon instead of a speed-based range.
  - Badge text 16–17sp, wraps without ellipsis.
- **New features:**
  - Side numbers R1/R2 (ladder, NEXT card, map).
  - Long-press a ladder row to count from it; numbers persist after passing streets; ✕ resets.
  - Enter-ability notes on the badges: "No entry", "Via slow lane", "Across median", "Not connected".
  - Search one-line answer: "ahead X · R2" or "you passed it Y ago".
- **Map matching:** online HMM (Viterbi) before the hysteresis (`WayMatchHysteresis(useHmm = true)`).
- **Unslop polish:**
  - Badge colours by meaning.
  - Side number drawn as a sign plate.
  - No emoji.
  - No shimmer loop.
  - No trailing periods.
  - Bold → SemiBold on text ≤ 14sp.

## 5. What failed and why — DO NOT REPEAT

- **DO NOT** draw map labels as a Compose overlay projected on every camera move. It lags the GL frame, so labels jump and pop.
- **DO NOT** use MapLibre `textField` labels with `Noto Sans Bold` for Arabic. Result: a black halo blob and broken or reversed Arabic. Use bitmap badges (Android text shaping).
- **DO NOT** use `symbolSortKey` with `Expression.get(...)` on the street-label layer. It crashed MapLibre's worker thread and froze the app. Order by feature insertion instead.
- **DO NOT** publish early analysis chunks to the UI every cycle. That caused the flicker between chunk and tracker results.
- **DO NOT** tie the display range to speed. It breaks the brief's fixed 3 km horizon.
- **DO NOT** use `preferencesDataStore` directly in Robolectric tests. It hangs the test task (25-min timeout). Inject a fresh `DataStore`.
- **DO NOT** let tests read VM state right after an async call. The pipeline runs on a background dispatcher. Wait or poll first (races hit `loadTestSpot` and live-vector ingest).
- **DO NOT** assume a test that failed once is broken. Timing tests flake on CI runners: check two or three runs.
- **DO NOT** dispatch CI with a short SHA. Checkout fails; use the full SHA.
- **DO NOT** push from AI Studio before pulling `main`. AI Studio sync can overwrite newer commits, and its build showed stale code before.
- **DO NOT** trust test values that AI Studio edits without matching code changes. It once changed the chase-camera expectations without changing the code.
- **DO NOT** add emoji to UI strings, and do not colour pins or badges by index. Colour means something or stays neutral.

## 6. Next step

1. In AI Studio, pull `main` (`75e47ab` or newer), build, and drive with Simulate drive / mock.
2. Check:
   - map badges: colours, the "R2" plate, the side arrow next to Arabic text
   - long-press a ladder row → "Counting from …" plus numbers that persist
   - search answer line
   - no freeze over a long run
   - light-map readability
3. Bring back screenshots or a video. Fix what is found.
4. Open ideas, not started: suggestion #5, commit the brief as `CLAUDE.md`. The user declined it for now.
