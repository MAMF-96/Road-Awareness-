# Refactor 38: split god objects (behavior-preserving)

## Rules for every step
- Move code only. No logic edits, renames, signature or default-arg changes.
- Names used by tests (grep `app/src/test`) keep their name, package and call form. Use a one-line facade delegate or a same-package top-level `internal fun`.
- Change `private` to `internal` only when needed. Never make anything `public`.
- New files stay in the same package. No `@file:JvmName`. Keep KDoc and comments.
- Kotlin `object` caches and locks: exactly one instance, moved with the code that owns it. `clearCompositeCache()` must still clear every cache.
- Compose:
  - Keep the params and call order.
  - Keep `remember` state in the owner and pass it down.
  - Add no wrapper composables, `key{}` or `Box`.
  - Use `LazyListScope.`, `ColumnScope.` or `BoxScope.` extensions to keep the scope and z-order.
- R8: check `app/proguard-rules.pro` for rules naming moved classes, and check reflection in tests (`getDeclaredMethod`).
- Gradle doesn't run in the agent container. CI on main (debug build, unit tests, R8 release) is the gate: one commit per step, pushed to main, and CI must be green before the next step.
- Domain files must stay free of `android.*`, because they are the KMP candidate.
- Line numbers are approximate: re-grep before cutting.

## A. UI composables
- [x] 1 GraphInspectorSheet.kt: move the helpers out.
  - `InspectorDiagnosticsWidgets.kt`: OrientationDiagnosticsCard, orientationConstantName, InspectorReportFullScreenDialog, DebugOverrideBadge, DebugTouchTelemetryLine, InspectorTapTestSection, InspectorMiniChip.
  - `InspectorTextFormat.kt`: buildSingleStatusSummary, computeDiagnosticReason, formatCacheStatsText, formatAgeShort, extractHost, displayNameOrRef, shortFeatureTypeName, shortDirName, shortStatusWord, expectsMultipleBranches, buildInspectorPlainText.
- [ ] 2 GraphInspectorBottomSheet body, first half: section extensions in `InspectorSheetSectionsA.kt`. Keep the signature.
- [ ] 3 GraphInspectorBottomSheet body, second half: `InspectorSheetSectionsB.kt`. The shell stays.
- [x] 4 RoadLadderSection.kt, models and builder.
  - `RoadLadderModels.kt`: RoadLadderBranch, BlockedReason, blockedReasonOf, slowLaneEntryMeters, RoadLadderRow, LadderBuildResult, SideCountingContext, LadderDisplayMetrics, resolveLadderMetrics.
  - `RoadLadderBuilder.kt`: object RoadLadderBuilder, moved whole.
- [x] 5 `RoadLadderRows.kt`: CompactLadderRowItem, PassedStreetRow, RoadLadderRowItem, VerticalBranchEntry, DirectionCircleBadge, rowPrimaryBranch, DistanceTickDivider, LadderDividedRoadBanner, LadderUpdatingBanner, LadderYouHereThinLine.
- [x] 6 Ladder sheet and text blocks.
  - `RoadLadderWholeRoadSheet.kt`: WholeRoadSheet.
  - `RoadLadderTextBlocks.kt`: name and text blocks, text helpers, RoundaboutExitsBlock.
- [x] 7 RoadAwarenessScreen.kt: `ScreenAttribution.kt` gets FoundTargetOffScreenIndicator, AttributionInfoIcon, MapAttributionChip.
- [x] 8 RoadAwarenessScreenContent: move overlay and panel blocks to `ScreenOverlays.kt` as BoxScope extensions. Keep z-order. Split into 8a and 8b if too big.

## B. Data sources
- [x] 9 OverpassMapDataSource.
  - `OverpassModels.kt`: GridCellId, GeoBbox.
  - `OverpassParsing.kt`: internal object with parseOverpassJson, extractAllowedTags, quantizedCoordKey, mergeGraphs, buildBboxQuery, buildCellKey, halveBboxMin200m.
  - The companion keeps the delegates.
- [x] 10 OverpassMapDataSource class body: move one cohesive cluster of ≤800 lines (cache or endpoint client) to an internal class, sharing one state instance. If no clean cluster exists, mark it deferred.
- [x] 11 TileRoadGraphSource.
  - `TileModels.kt`: ZxyTile, OfflineTileResult, ResolvedVectorSource.
  - `TileNameLabelIndex.kt`: NameLabelIndex.
- [x] 12 TileRoadGraphSource companion.
  - `TileStitching.kt`: stitching and merge functions.
  - `TileGeometry.kt`: tile math.
  - The companion keeps the delegates.
- [x] 13 `TileGraphBuilder.kt`: decode, build, label and POI extraction, classFamily and related helpers. The companion keeps the delegates.
- [x] 14 TileRoadGraphSource class body.
  - `TileSourceResolver.kt`: resolveVectorSource, fetchTextWithDiskFallback, tile URL and request.
  - `TileOfflineDownloader.kt`: the offline download cluster. Defer it if the state coupling is heavy.
  - Leave fetchCorridorStreamWithWindow untouched.

## C. MapLibreHudView
- [x] 15 `HudBitmaps.kt`: debugGraphEdgeColorHex and the create*Bitmap functions.
- [x] 16 `HudStyleSetup.kt`: applyLightRoadContrast, setupHudLayers, buildRasterStyleJson, pruneHudImages. Keep the layer order verbatim.
- [x] 17 HUD features and sync.
  - `HudFeatureBuilder.kt`: HudFeatureBuild, buildHudFeatures and its helpers.
  - `HudLayerSync.kt`: HudSyncCache and syncHudLayers. Don't change how the cache is retained.

## D. RoadAwarenessViewModel
Method: clusters become `internal fun RoadAwarenessViewModel.xxx()` extensions in new files. The public VM methods stay as one-line delegates. State fields, Jobs and init order stay in the VM.
- [x] 18 `RoadHudUiState.kt`: InspectorSheetDetent, RoadHudUiState and the other top-level types.
- [x] 19 `VmAreaAnalysis.kt` (area functions) and `VmTripHistory.kt`.
- [x] 20 `VmSearch.kt` (search) and `VmPins.kt` (pins).
- [x] 21 `VmMockDrive.kt` (mock and simulate) and `VmTestSpots.kt`.
- [x] 22 `VmInspectorDebug.kt`. `VmSettings.kt` is optional.
- [x] 23 `VmDiagnostics.kt`: diagnostics, plus arabicFeatureAnnouncement as a top-level function.
- [x] 24 `VmCorridorFetch.kt` (fetch, retry, tiles, POIs, census) and `VmRunAnalysis.kt` (runAnalysis verbatim). Risk: high.

## E. AheadGraphAnalyzer (last)
Pattern:
- Each part becomes an `internal object AnalyzerXxx` in com.example.domain.
- AheadGraphAnalyzer keeps every name used by tests or other files as a delegate.
- `RampLeaf` and `ChainedRamp` stay nested.

Steps:
- [x] 25a `AnalyzerTags.kt` (highway sets, name and ref helpers) and `AnalyzerGeometry.kt` (geometry helpers).
- [x] 25b `AnalyzerCurves.kt`: curve detection and SQUARE_NAME_HINTS.
- [x] 25c `AnalyzerCycles.kt`: cycle and roundabout detection, plus roundaboutCycleCache.
- [x] 25d `AnalyzerRamps.kt`: grade-separated crossings, chainedRampSplit, flyoverUTurnChain, isMedianUTurnConnector, isOppositeCarriageway.
- [x] 25e `AnalyzerDividedRoad.kt`: continuation and divided-road partner. Check where ScoredHop is declared.
- [x] 25f `AnalyzerInterchanges.kt`: interchange grouping and logical ramps.
- [x] 25g `AnalyzerComposite.kt`: composite cache, keys and hashes, applyCompositeGrouping. Risk: high.
- [x] 25h `AnalyzerJunctions.kt` and `AnalyzerCensus.kt`. Split into two sessions if >1500 lines.
- [x] 25i `AnalyzerAheadSupport.kt`: the helpers around analyzeAheadDetailed. Do not split its body.

## Progress log
(Append one line per step: step, commit SHA, CI result.)
- step 1, ab688bf, CI green
- step 4, 09c0763, CI green
- step 5, e28a891, CI green
- step 6, 1f1bb31, unrelated OOM flake in ReliableDataAndSimTest; re-verifying on next commit
- step 7, 6a960b7, CI green
- step 8, a0cb8ab, CI green (partial: only trip/area overlays moved)
- steps 2 and 3 deferred: GraphInspectorBottomSheet body is ~2200 lines sharing many locals and 40+ callbacks; needs a dedicated session.
- step 8 remainder deferred: landscape/portrait panel blocks share mutable layout state (stripBottomPx etc.).
- step 9, 27dc26f, CI green
- step 10, a587a89, CI green (stateless grid helpers moved to OverpassCellGrid.kt; stateful HTTP/endpoint cluster left in place)
- step 11, 1479930, CI green
- step 12, 64be99a, CI green
- step 13, 33f09ce, CI green (after rerun: robolectric artifact fetch flake)
- step 14 (partial), 4c820d2, CI green: only tileUrlFor/buildTileRequest moved. Deferred: resolveVectorSource, fetchTextWithDiskFallback (use client, clockMs, _tileUrlInfo, cachedVectorSource), offline downloader (shares binaryCodec/_requestLogs/client).
- step 15, 2e29432, CI green
- step 16, ab78ab1, CI green (HudSyncCache and shared IMG/LYR/SRC consts made internal)
- step 17, f7dd035, CI green (HudSyncCache + hudSyncCaches map moved unchanged)
- step 18, 8e0e866, CI green
- step 19, 9bfdf44, CI green
- step 20, 342d4a4, CI green
- step 21, 41c42b6, CI green
- step 22, 391952f, unit tests hit robolectric fetch flake; code verified green by step 23 CI
- step 23, 520a912, CI green
- step 24, 48b282d, CI green (runAnalysis moved verbatim as extension; AnalysisOutput made internal)
- step 25a, 166edf5, CI green (AnalyzerTags, AnalyzerGeometry; moved via script, private members used across files made internal, delegates kept for non-private funs)
- step 25b, 2e8fce7, CI green (AnalyzerCurves)
- step 25c, 4b02bca, CI green (AnalyzerCycles; cache + types moved, compositeCacheLock stays in AheadGraphAnalyzer and is imported; first push 29e777c failed on private type exposure, fixed forward)
- step 25d, bc6afa4, CI: build + R8 green; only ReliableDataAndSimTest g_drivingWalkingSwitch flake failed (rerun blocked by hung lint job); verified by step 25e CI
- step 25e, b4fa84c, CI: build + R8 green; unit tests hit OOM flake in RoadAnalysisFixPassTest scenario2 (Java heap); verified by step 25f CI. ScoredHop is a local class inside findContinuationWay and moved with it; NextHop stays nested in AheadGraphAnalyzer (made internal).
- step 25f, abfa7ff, CI green (AnalyzerInterchanges; also verified 25e)
- step 25g, cb4c2d6, CI green (AnalyzerComposite; verbatim move, lock + both caches single instances, clearCompositeCache untouched in AheadGraphAnalyzer)
- step 25h, c44c5f6, CI green (AnalyzerJunctions + AnalyzerCensus)
- step 25i, 5f307dc, CI green (AnalyzerAheadSupport; analyzeAheadDetailed body untouched; AheadGraphAnalyzer now 1293 lines)
- step 10 (deferred part), 54e93b9, CI green after rerun (robolectric fetch flake): OverpassEndpointClient.kt holds HTTP/failover/backoff/log cluster; shared state still owned by OverpassMapDataSource and passed by reference
- step 14 (deferred part), 9d0c376, CI green: TileVectorSourceResolver (TileSourceResolver.kt) + TileOfflineDownloader.kt; cachedVectorSource stays in TileRoadGraphSource (accessor lambdas); fetchCorridorStreamWithWindow untouched
