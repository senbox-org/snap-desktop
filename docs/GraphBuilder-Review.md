# SNAP Graph Builder review (snap-graph-builder)

Adversarial production-readiness review of all code in `snap-desktop/snap-graph-builder`,
2026-12-15, master @ 00ed98bb3. Six parallel reviewers (one per file batch), blockers
re-verified by reading the cited code. Fixes on branch `graph-builder-fixes`.

Baseline: 29 tests (BaseOperatorUITest 7, SourceUITest 3, StatusLabelTest 4, TargetUITest 2,
BatchGraphDialogTest 3, TestGraphExecuter 7, TestGraphNode 3), mostly happy-path.

Legend: **B** = blocker (broken / silently wrong), **M** = major (correctness/robustness risk).
Status column filled in §6.

## 1. Graph model and execution core (`rcp/dialogs/support`)

| ID | Finding |
|---|---|
| GE-1 B | `initGraph` → `recreateGraphContext()` disposes the context of a running `executeGraph`; connect/Validate/double Run are not blocked while processing. |
| GE-2 M | No dispose lifecycle: `clearGraph` does not dispose the context; `disposeGraphContext` NPEs when never initialised; callers skip dispose on failure. |
| GE-3 M | Cancel is indistinguishable from success (`GraphProcessor` returns normally on cancel). |
| GE-4 M | Exceptions rethrown as `new GraphException(e.getMessage())` lose cause; `loadGraph` message prints the stream object; nothing logged. |
| GE-5 M | `initGraph` constructs `ProductSetUIHandler`/`SubGraphHandler` outside `try`; a failing handler leaves the graph mutated. |
| GE-6 M | `setGraph` half-loads on failure (graph replaced, node list partially filled). |
| GE-7 B | `writeGraph` opens the `FileWriter` (truncating the user's file) before `assignAllParameters` may throw; platform charset on read & write. |
| GE-8 M | `moveWriterToLast` removes/re-adds the Write node via `GraphNodeList.remove`, severing every edge that uses Write as a source. |
| GE-9 M | `getProductsToOpenInDAT` NPEs without `formatName`; fallback `new File(name+ext)` drops the directory. |
| GE-10 M | `LoadGraphThread` builds Swing UI on a worker while the EDT blocks in `get()`. |
| GE-11 m | Node-id uniqueness case-sensitive while `Graph` is case-insensitive; description not reset on clear/load. |
| GN-1 B | Node whose operator SPI is missing: `initParameters` returns early, `updateParameters` then replaces config with an empty `<parameters/>` → all parameters wiped on save. |
| GN-2 M | `$var` values and parameters unknown to the UI are dropped on every validate/save (config replaced by UI DOM). |
| GN-3 M | `connectOperatorSource` reorders sources on reconnect and can generate duplicate `sourceProduct.N` names. |
| GN-4 M | Malformed/missing `displayPosition` or missing `<parameters>` crashes the whole graph load; `ConversionException` cause dropped. |
| GN-5 M | Array params without DomConverter stored as untyped `Object[]`. |
| GL-1 B | No cycle detection: `isGraphComplete` accepts A↔B; cyclic graph runs as no-op or StackOverflowError. |
| GL-2 M | `assignParameters` skips nodes without UI → their presentation (position) is lost. |
| GL-3 M | Node updaters force `initParameters` on every init (identity comparison of fresh products) — see BO-6. |
| SG-1 M | `new FileReader(graphFile)` never closed on every init. |
| SG-2 M | Single-node subgraph / SubGraph node without sources permanently loses downstream edges. |
| SG-3 M | Sub-graph entry/exit assumed from XML order; empty subgraph AIOOBE. |
| PS-1 B | `restore()` matches by prefix `"inserted--"+id`, so `ProductSet-Reader` also captures `ProductSet-Reader(2)`'s inserted readers → graph rewired. |
| PS-2 M | Constructor failure leaves graph half rewritten (see GE-5); file tokens not trimmed. |
| GP-1 M | `GPFProcessor.setIO` replaces the whole Read config with only `<file>`; Write without `file`/`formatName` NPEs. |
| GS-1 M | `GraphStruct` dead code with broken `equals`/no `hashCode`. |
| GM-1 B | `GraphsMenu`: `name.substring(0, name.indexOf(".xml"))` on a file named `*.XML` throws → Graph Builder and Batch dialogs cannot be constructed. |
| PN-1 M | `GraphPanel`: hotspot flags not reset on release → NPE on next press-drag. |
| PN-2 M | Popup actions use hover-mutable `selectedNode` → wrong node deleted / NPE. |
| PN-3 M | No cycle/reverse-edge check on connect. |
| PN-4 M | `MenuThread` builds menus off the EDT; exceptions vanish. |
| PN-5 m | Remove-source on dangling source NPE; help by node id; empty-graph hint not drawn. |

## 2. Top-level dialogs and progress (`rcp/dialogs`, `rcp/progress`)

| ID | Finding |
|---|---|
| GB-1 B | Cancelled run reported as success; partial output opened; DONE sent to wizard listeners. |
| GB-2 M | `e.getCause().toString()` NPE in the catch → failure reported as success; `done()` never calls `get()`. |
| GB-3 M | Errors only go to the status label (off EDT, no error colour, no dialog). |
| GB-4 M | Nothing locked while processing (Run/Load/Clear/Save, graph edits); `isProcessing` not volatile, set inside worker. |
| GB-5 M | Closing the dialog does not cancel the run or dispose the graph context. |
| GB-6 M | Failed load leaves `initGraphEnabled=false` permanently → fake "Graph initialize OK", Run executes stale context. |
| GB-7 m | Overwrite prompt X = overwrite; `totalPixels =` should be `+=`; help id `addLandCoverBand`. |
| BD-1 B | `skipExistingTargetFiles=false; replaceWritersWithUniqueTargetProduct=true` hard-coded in `onApply`. |
| BD-2 B | Product set panel built without target selector → `setTargetFolder` no-op; reload after a run makes every product write the graph's fixed file. |
| BD-3 M | No target-name uniqueness/overwrite check across inputs. |
| BD-4 M | Only `Exception` caught per product → OOM silently ends batch, reported as success. |
| BD-5 M | Batch-level error overwritten by "Processing completed" in `finally`. |
| BD-6 M | Context not disposed when a product fails or is skipped; `clearGraph` of old clones doesn't dispose. |
| BD-7 M | Cancel treated as success; opens outputs of all executors (incl. stale, failed, unprocessed). |
| BD-8 M | `initGraph()` called twice per product; return value ignored. |
| BD-9 M | Status labels set from worker; file list re-read during run; table editable during run. |
| MG-1 B | `MultiGraphDialog`: `Error` not caught → reported as success; cancel ignored between graphs. |
| MG-2 M | Contexts leak on failure (no `finally`). |
| IO-1 M | `IOPanel.releaseProducts` guard inverted → never releases, listener leak. |
| PM-1 M | `LabelBarProgressMonitor.cancelRequested` not volatile; `beginTask` resets it (cancel lost); Swing touched off EDT; `setCanceled` hides the panel while work continues. |
| PM-2 M | `StatusProgress.notifyMsg` mutates HashMap & Swing from arbitrary threads. |

## 3. SingleOperatorDialog, file tables, utilities

| ID | Finding |
|---|---|
| SO-1 M | Run re-entrant while writing (modeless progress); drifted copy of `ProductWriterSwingWorker` (no SNAP-4147 pin, no target-file fallback, silent write-only success). |
| SO-2 M | Multi-source operator UIs only receive selector 0's product. |
| SO-3 m | Target product name not sanitised; cancel shown as internal error. |
| FT-1 B | `BaseFileModel.readProduct` opens a product per row on every refresh and never disposes it. |
| FT-2 M | Table model mutated and events fired off the EDT. |
| FT-3 M | `fireTableDataChanged` everywhere clears user selection. |
| FT-4 M | No dedup in `addFile`. |
| FT-5 M | Remove-all → `IndexOutOfBoundsException` (`getFileAt(0)`), sentinel row not restored. |
| FT-6 M | Multi-row Move Down/Up no-op/reorders; `move()` bounds guard wrong. |
| FT-7 M | Refresh/auto-populate limit counts the incoming batch, not the rows re-read. |
| FT-8 M | OS drag-and-drop (`javaFileListFlavor`) rejected; text drops not trimmed/URI-decoded; self-drag duplicates rows. |
| FT-9 M | Popup paste replaces the whole list; Ctrl+V no-op; drop/paste don't fire selection events. |
| FT-10 M | Drop of in-memory product (null file location) NPE swallowed mid-drop. |
| CL-1 M | `FileListSelection` advertises `stringFlavor` but returns null. |
| CL-2 M | `ClipboardUtils.getClipboardFileList` only supports `javaFileListFlavor`. |

## 4. Operator-UI framework and operator UIs (`gpf/ui`)

| ID | Finding |
|---|---|
| BO-1 M | Defaults only applied when the parameter map is empty → missing params show blank/unchecked. |
| BO-2 M | Structure arrays with `itemAlias` but no DomConverter (BandMaths `variables`) written empty. |
| BO-3 M | `ConversionException` in `convertToDOM` printStackTrace'd, parameter silently omitted. |
| BO-4 M | `$var` / unknown params lost (see GN-2). |
| BO-5 M | `setParamsToConfiguration` writes `toString()` when no converter is registered (e.g. `java.awt.Rectangle[...]`). |
| BO-6 M | `setSourceProducts` compares by identity → full `initParameters` on every init. |
| RG-1 M | Unresolvable `operatorUIClass` silently becomes DefaultUI without log. |
| RG-2 M | `DefaultUI.updateSourceBands` overwrites scalar `sourceBands` with the first band on every init. |
| RG-3 M | `OperatorUIUtils.getNoDataValue` leaks a product; `updateParamList` can never clear a list. |
| SU-1 B | `SourceUI.initParameters` restores only `file`/`formatName`; `useAdvancedOptions` written from panel visibility → saved subset lost. |
| SU-2 B | Missing/unreadable input silently replaced by the product selected in SNAP. |
| SU-3 M | `formatName` reset by `updateFormatNamesCombo` after init. |
| SU-4 M | `File` compared with `!=` (reference). |
| SU-5 M | Pixel clamp wrong (`w = w - x1`); tiny product → negative x. |
| SU-6 M | NPE when no product selected (region/geometry paths). |
| SU-7 M | Geo→pixel `+1` can exceed bounds; invalid PixelPos not checked. |
| SU-8 M | `SourceProductSelector` listener never released. |
| TU-1 M | `TargetUI` truncates target name at the first dot (`getFilenameWithoutAnyExtensions`). |
| TU-2 M | `validateParameters` NPEs on null dir and writes preferences; no dir/name/format validation. |
| BM-1 B | BandMaths graph without `noDataValue`: `String.valueOf(null)` → `"null"` → `NumberFormatException` on run/save. |
| BM-2 M | Empty no-data → 0 (masks real zeros); should be null. |
| BM-3 M | Target type forced to float32 on every init. |
| BM-4 M | Only the first of several `targetBands` kept. |
| BM-5 M | Validation gaps (no sources, band name, type). |
| PR-1 M | `ProductSetReaderOpUI` cannot clear the file list. |
| SS-1 B | `SubsetUI` never removes stale `vectorFile` → overrides chosen region. |
| SS-2 M | `updateROIx/y` clamp compares offset to subset width (`x > w-2`), can go negative. |
| SS-3 M | Unhandled `NumberFormatException` on text fields. |
| SS-4 M | 1×1 region written without source; width not refreshed on first connect; `Integer.valueOf("")`. |
| SS-5 M | Geo region: empty/zero-area selection accepted; polygons reduced to boxes; <3 coords AIOOBE. |
| RP-1 B | `ReprojectionUI`: `EPSG:`/`AUTO:` codes fail `parseWKT` (swallowed) → WGS84 written. |
| RP-2 M | `paramMap.clear()` wipes `wktFile`, `tileSize*`, `orthorectify`, `elevationModelName`; `addDeltaBands` not restored. |
| RP-3 M | `noDataValue` always written (NaN) → operator's null case unreachable; unparsable text throws. |
| RS-1 B | `ResamplingUI.reactToSourceProductChange`: `product.getAutoGrouping().contains` NPE. |
| RS-2 M | Null `resampleOnPyramidLevels` unboxing NPE on load. |
| RS-3 M | `resamplingPreset` and `bandResamplings` lost on load/save. |
| RS-4 M | Target resolution can be 0 (degree CRS truncation) → division by zero. |
| RS-5 M | Preset import/save before a source is connected NPE. |
| QZ-1 M | `QuantizationUI` writes partial / stale interval maps. |
| WM-1 M | `NestWorldMapPaneDataModel.getSelectionBox` exposes live GeoPos that are normalised in place on each paint. |
| WM-2 M | Product boundaries recomputed on every repaint; `updateUI()` per drag event. |

## 5. Actions, wizards, config (`rcp/actions`, `rcp/wizards`)

| ID | Finding |
|---|---|
| AC-1 M | `GraphAction`: missing `graphFile` NPE after the dialog is shown; no fallback to the bundled graph. |
| WZ-1 M | Wizard has no cancel/cleanup; closing leaves processing running. |
| WZ-2 M | Finish can be pressed twice. |
| WZ-3 M | `next()` with null next panel NPE + corrupt state. |
| WZ-4 M | Initial button state wrong (`enableButtons()` not called in `init`). |
| WZ-5 M | `AbstractInputPanel` never releases its `SourceProductSelector`. |
| WZ-6 M | `AbstractMapPanel` opens all products on the EDT, never disposes. |
| CF-1 m | Manifest `Java > 11` vs Java 21; orphan help pages; three TOPS graph actions without helpId (microwave-toolbox). |

## 6. Fix status (2026-12-15, branch `graph-builder-fixes`)

All blockers fixed. Majors fixed except those listed under "Deferred" in §7c. Regression tests: 66 tests in
the module (was 29), all passing; new suites `GraphCoreRegressionTest` (16), `OperatorUiRegressionTest` (10),
`FileModelRegressionTest` (7), `ProductSetPanelMoveTest` (3), `BatchGraphDialogTest` (+1). Downstream:
all 13 microwave-toolbox, 8 optical-toolbox and 8 snap-desktop modules that use the graph builder compile
(`test-compile`); microwave UI test suites (insar-ui, sar-processing-ui, utilities-ui, sentinel1-ui,
calibration-ui, polarimetric-tools-ui) pass, except `TestCreateStackOpUIGeocodedDefaults`, which fails with
`NoClassDefFoundError: SARGeometryValidator` from a stale local `sar-commons` install (unrelated).

| Area | IDs | Status | Test |
|---|---|---|---|
| Executer lifecycle | GE-1, GE-2, GE-3, GE-4, GE-5 | fixed | `testLifecycleWithoutContext`, `testGraphSnapshotRestore` |
| Load / save | GE-6, GE-7, GE-10, GE-11 | fixed | `testFailedLoadKeepsGraph`, `testWriteGraphFailureKeepsExistingFile`, `testWriteAndLoadRoundTripUtf8`, `testIdsUniqueIgnoringCase` |
| Writer handling | GE-8, GE-9 | fixed | `testMoveWriterKeepsEdges`, `testProductsToOpen` |
| Node parameters | GN-1 … GN-5 | fixed | `testUnknownOperatorKeepsParameters`, `testTemplateAndUnknownParametersKept`, `testConnectKeepsOrderAndUniqueNames`, `testRobustNodeLoading`, `testTypedArrays` |
| Node list | GL-1, GL-2 | fixed | `testCyclesRejected`, `testPositionOfNodeWithoutUiSaved` |
| Node list | GL-3 | see BO-6 | – |
| Sub-graph / product set | SG-1 … SG-3, PS-1, PS-2 | fixed | `testProductSetRestoreDoesNotMixReaders`, `testGraphSnapshotRestore` |
| GPFProcessor, GraphStruct | GP-1, GS-1 | fixed / deleted | – |
| GraphsMenu | GM-1 | fixed | `testGraphsMenu` |
| GraphPanel | PN-1 … PN-5 | fixed | not unit-tested (mouse handling) |
| Graph Builder dialog | GB-1 … GB-7 | fixed | not unit-tested (dialog) |
| Batch dialog | BD-1 … BD-9 | fixed | `testFindCollision`, `testEnsureWriteNodeTargetReset` |
| Multi-graph dialog, IOPanel | MG-1, MG-2, IO-1 | fixed | – |
| Progress | PM-1, PM-2 | fixed | `testProgressMonitorCancel` |
| Single-operator dialog | SO-1, SO-2, SO-3 | fixed | `testValidFileName` |
| File table | FT-1 … FT-10 | fixed | `testAddRemoveDedup`, `testEventsOnEdtAndRowLevel`, `testMoveBounds`, `testRefreshUnreadable`, `ProductSetPanelMoveTest` |
| Clipboard | CL-1, CL-2 | fixed | `testParseFileList` |
| Operator UI base | BO-1 … BO-5 | fixed | `testDefaultsForMissingParameters`, `testStructureArrayWritten` |
| Operator UI base | BO-6 | not changed, see §7c | – |
| Registry / DefaultUI / utils | RG-1, RG-2, RG-3 | fixed | `testUpdateParamList` |
| SourceUI | SU-1 … SU-8 | fixed | `testSourceUiClampRegion` |
| TargetUI | TU-1, TU-2 | fixed | `testTargetProductName` |
| BandMaths | BM-1 … BM-5 | fixed | `testBandMathsNoData`, `testTypedArrays` |
| ProductSet reader UI | PR-1 | fixed | – |
| Subset | SS-1 … SS-5 | fixed | `testSubsetClampInterval` |
| Reprojection | RP-1 … RP-3 | fixed (AUTO zone: §7c) | `testReprojectionParsing` |
| Resampling | RS-1 … RS-5 | fixed | – |
| Quantization | QZ-1 | fixed | – |
| World map | WM-1, WM-2 | fixed | `testSelectionBoxCopies` |
| Actions | AC-1 | fixed | – |
| Wizards | WZ-1 … WZ-6 | fixed in the framework; panels: §7c | – |
| Config | CF-1 | not changed, see §7c | – |

## 7. Implementation notes

### 7a. Design decisions (2026-12-15)

- **Graph executer state.** `GraphExecuter` has an `executing` flag set by `executeGraph`; while it is set,
  `initGraph` throws and `addOperator`/`removeOperator`/`clearGraph`/`loadGraph`/`disposeGraphContext` throw
  `IllegalStateException`. `executeGraph` now returns `ExecutionStatus` (COMPLETED/CANCELLED) and throws
  `GraphException` when no context exists. `disposeGraphContext` is idempotent; `clearGraph`, a failed or
  incomplete `initGraph` and a new load dispose the context. Dialogs dispose per run/product in `finally`.
- **Temporary graph rewrites.** Product-set expansion and sub-graph inlining are undone by a `GraphSnapshot`
  (node order + every node's sources) in `finally`, instead of the handlers' own `restore()` logic, so the
  graph is restored exactly even when a handler or `GraphContext.init` fails. `ProductSetUIHandler.restore()`
  is kept (prefix bug fixed) but no longer used by `initGraph`.
- **Parameter merge (GN-1/GN-2).** `GraphNode.updateParameters` keeps the UI authoritative for every parameter
  the operator declares, and carries over unchanged: parameters unknown to the installed operator, `$variable`
  values and `refid` elements. Nodes of operators that are not installed, and UIs whose tab was never created
  (`getParameters() == null`), keep their configuration as loaded.
- **Sources.** `connectOperatorSource` is idempotent, ids compare case-insensitively (as `Graph` does) and names
  are unique (`sourceProduct`, `sourceProduct.1`, …). Product-set readers and sub-graph exits are inserted at
  the position of the replaced source, so reference/secondary order is kept.
- **Cycles** are rejected at connect time (`GraphNodeList.wouldCreateCycle`, beep) and in `initGraph`
  (`findCycle`, message lists the cycle); `isGraphComplete` is false for cyclic graphs; auto-connect skips
  connections that would close a cycle.
- **Saving** writes UTF-8 to a temp file in the target directory and moves it into place (atomic where the file
  system supports it). Loading reads UTF-8 (graph files are written without encoding declaration).
- **Loading** is synchronous on the calling thread (the dialogs call it on the EDT), replacing the SwingWorker
  that built UIs off the EDT while the EDT blocked in `get()`. The `wait` argument is ignored. All nodes and
  UIs are built before the current graph is replaced.
- **Batch output naming (BD-1/BD-2).** Since SNAP-1283 the batch I/O panel has no target folder; the target of
  each product comes from the Write tab (TargetUI named from the source product). The hard-coded
  `replaceWritersWithUniqueTargetProduct = true` that removed the Write UI on a reload after a run is gone: the
  Write UI is only removed when the panel defines a target folder (subclasses). "Skip existing target files" is
  a real checkbox again. Two inputs writing the same target are reported as an error for the second input
  instead of silently overwriting (`findCollision`). The file list is snapshot when Run is pressed; the panel
  and Run/Load are disabled during processing; clones are only rebuilt when the file list changes.
- **Cancel** is detected via `ExecutionStatus` (the engine's `GraphProcessor` still returns normally on cancel;
  not changed in snap-engine). Cancelled runs are reported as cancelled, nothing is opened and wizard listeners
  get `MSG.UPDATE` instead of `DONE`; failures also send `MSG.UPDATE`. `LabelBarProgressMonitor.beginTask` no
  longer clears the cancel flag (nested `beginTask` lost it); callers call the new `reset()` before a run.
- **SingleOperatorDialog** now uses the base `SingleTargetProductDialog` writer (blocking progress dialog,
  SNAP-4147 product pinning, target-file fallback, success dialogs) instead of its drifted copy; the operator
  UI is validated before. All source selectors feed the operator UI; product names are sanitised
  (`OperatorUIUtils.toValidFileName`: only `\ / : * ? " < > |` and control characters are replaced).
- **File table.** The model is changed on the EDT only (calls from other threads run there), fires row-level
  events (selection kept), ignores duplicates, restores the blank drop row after removing all rows and never
  lists it. Details are read by a 2-thread daemon pool, only for rows not read yet (Refresh re-reads all);
  products opened for that are disposed. OS file drops (`javaFileListFlavor`), text drops/pastes with paths or
  `file:` URIs (CRLF, trimmed, URI-decoded) are supported; dropping rows on their own table is refused; paste
  appends; Ctrl+V pastes; drops and pastes fire the panel's selection event. Multi-row moves keep order and
  selection.
- **New API (compatible):** `OperatorUI.dispose()` (default no-op; SourceUI releases its product selector),
  `WizardPanel.dispose()`, `WizardDialog.setProcessing()`, `FileTableModel.addFiles/refreshAll/getUnreadCount`
  (defaults), `FileTable.addFilesAddedListener`, `ProductSetPanel.setEditable`,
  `BaseOperatorUI.applyDefaultsForMissingParameters()` (used by DefaultUI only),
  `GraphExecuter.isExecuting/messageOf`. `GraphBuilderDialog.loadGraph(InputStream, File)` now returns
  boolean.
- **SourceUI** restores all Read parameters (advanced options, bands, masks, pixel/geometry/polygon region,
  copyMetadata, format). A missing or unreadable input file is kept and reported by `validateParameters`
  instead of being replaced by the product selected in SNAP; selecting a product replaces it.
- **ReprojectionUI** keeps `EPSG:`/`AUTO:` codes, WKT the form cannot show, and `wktFile` unchanged until the
  user selects a CRS; only its own parameters are rewritten (tile size, orthorectify, … are kept); an empty
  no-data field means "source band no-data" (field default changed from `NaN` to empty).
- **ResamplingUI** keeps `resamplingPreset` and a loaded `bandResamplings` string (written back unchanged until
  the advanced per-band definition is used; it is not loaded into the per-band table).
- **SubsetUI** writes a loaded or typed geographic polygon unchanged while the world-map selection is still its
  bounding box; an empty/zero-area geographic selection is a validation error; `vectorFile` is removed when
  another region type is used; no 1×1 region is written without a source product.
- **BandMathsOpUI** no longer forces float32; empty no-data means none; further target bands of a graph are
  kept; band name, type, no-data and empty expression are validated.

### 7b. Additional fixes found while fixing

- `GraphNode.updateParameters` on a UI whose tab was never created wrote an empty configuration (found by
  `GraphCoreRegressionTest.testWriteAndLoadRoundTripUtf8` failing with an NPE in `BandMathsOpUI`).
- `applyDefaultsForMissingParameters` must test the map, not the property value: map-backed primitive
  properties read `0` for missing entries (found by `testDefaultsForMissingParameters`).
- `SourceUI.initParameters` is re-entered through `setSourceProducts`; `isInitialized` is now set first, and the
  selection listener does not write parameters while the UI is being restored from them.
- `ResamplingUI.updateTargetResolutionTargetWidthAndHeight` divided by a zero resolution.
- `NestWorldMapPane` drew boundary paths by transforming them in place (double transform of shared paths);
  paths are now transformed copies, which also allows caching them per product.

### 7c. Not changed / deferred

- **BO-6/GL-3** (`setSourceProducts` compares products by identity, so `initParameters` runs on every graph
  initialisation): not changed. Skipping it for "equal" products would leave the ~90 operator UIs in the
  toolboxes holding references to products of a disposed graph context. The visible symptoms (DefaultUI band
  reset, BandMaths float32 reset) are fixed individually.
- **Graph initialisation on the EDT** (Validate/connect in the Graph Builder): not moved off the EDT; operator
  UIs are updated from the node updaters during `GraphContext.init` and assume the EDT. Needs a separate design.
- **ReprojectionUI**: an AUTO/UTM CRS *selected in the UI* is still resolved to the zone of the first product
  (a loaded `AUTO:` code is kept); collocation CRS is not offered (commented out upstream).
- **Wizards**: the framework now disposes panels on close/replacement, but the microwave-toolbox panels that
  embed Graph Builder / Batch dialogs must override `WizardPanel.dispose()` to cancel and close them
  (follow-up in microwave-toolbox). `VirtualStackCoregistrationDialog.assignParameters` uses
  `productSetPanel.getTargetFolder()`, which is null for the batch panel (relative target path) — microwave
  follow-up.
- **CF-1**: `OpenIDE-Module-Java-Dependencies: Java > 11` is used by all 22 snap-desktop modules; not changed
  in one module. Orphan help pages and the three TOPS graph actions without `helpId` (microwave-toolbox) not
  changed.
- Minors not addressed: PromptDialog/CheckListDialog null defaults, TargetFolderSelector listener stacking,
  ActionFileSystem duplicate operator names, RasterToVectorUI band case matching, product opening on the EDT in
  `SourceUI.setSelectedAsInitialProduct`.

## 8. Review round 2 (2026-12-16) and fixes

Second adversarial pass (5 reviewers) on commit bc4e8969a. Two blockers and several majors were regressions of
round 1; all blockers and majors below are fixed (snap-desktop branch `graph-builder-fixes`, microwave-toolbox
branch `graph-builder-fixes`). Tests: 74 in the module (was 66).

### 8a. Findings and fixes

| ID | Finding | Fix |
|---|---|---|
| R2-1 B (regression) | `OperatorUIUtils.updateParamList` wrote an empty array once the list was populated; ~25 toolbox UIs populate lists without restoring the saved selection, so saved `sourceBands`/polarisations were wiped ("all bands") | Old semantics restored (empty selection never overwrites); new overload `updateParamList(..., emptySelectionClears)` used by SourceUI/SubsetUI, which restore the selection. `testUpdateParamList` |
| R2-2 B (regression) | Batch writers only redirected when the panel has a target folder (never): VirtualStackCoregistration pairs all wrote the graph's `coregistered_stack.dim` | `setIO` redirects whenever a target path is computed; `BatchGraphDialog.setTargetFolder` stores the folder (wizards); VirtualStack uses the Write tab's directory |
| R2-3 M (regression) | Any value starting with `$` was a template: Collocate's `${ORIGINAL_NAME}_M` patterns could not be edited | Templates are only whole-value gpt variables (`$name`, `${name}`), not operator placeholders. `testTemplateDetection` |
| R2-4 M | Template under the field name + UI value under the alias → two elements; failed DomConverter values dropped on save | Names compared via the parameter (name/alias); unconvertible values kept. `testTemplateUnderFieldNameNotDuplicated`, `testUnconvertibleParameterKept` |
| R2-5 M | Product-set/sub-graph expansion renamed the consumer's source (`sourceProduct.1`): single-input operators fail | `GraphNode.substituteOperatorSource` keeps position and name. `testSubstituteKeepsName` |
| R2-6 M | Inlined sub-graph ids collide when two SubGraph nodes share a source | Ids prefixed with the SubGraph node id and made unique. `testSubGraphsSharingASource` |
| R2-7 M | Fixed `ProductSetUIHandler.restore()` was dead code, its test tested it | Removed; the test now uses the production path (handler + `GraphSnapshot`) |
| R2-8 M (regression) | Atomic save created owner-only files on POSIX, replaced symlinks, failed for long names | Permissions of the replaced file (or rw-r--r--) applied, symlinks resolved, short temp prefix. `testSaveReplacesAndKeepsPermissions` (permissions asserted on POSIX only) |
| R2-9 M (regression) | Dispose on incomplete/failed init left operator UIs holding disposed products | Incomplete: context kept but not executable (`contextValid`); failed: UIs get `setSourceProducts(null)`. `testIncompleteGraphNotExecutableAndLock` |
| R2-10 M | X button: dialog hidden although the user answered "No" (HIDE_ON_CLOSE) | `DO_NOTHING_ON_CLOSE`; `onClose` decides |
| R2-11 M (regression) | Failed load restored no tabs (`getComponents()` includes scroll buttons) | Tabs captured with `getComponentAt/getTitleAt/getToolTipTextAt` |
| R2-12 M | Old operator UIs not disposed on a successful load; close while processing never released | Old UIs disposed after a successful load; `done()` releases when the dialog was closed |
| R2-13 m | Edits possible between Run and the start of execution | `GraphExecuter.setLocked` from Run to `done()`; `isExecuting` covers it. `testIncompleteGraphNotExecutableAndLock` |
| R2-14 M | Batch: tabs only disabled at top level; shared UIs updated off the EDT; Graphs menu enabled; reload races the worker | Recursive disable + menus; only the operator-UI calls of graph initialisation run on the EDT (`UiThread`, see 8c); `loadGraph` refused while processing. `testSetEnabledRecursive`, `testUiAccessedOnEdtFromWorker` |
| R2-15 M | Batch DONE reported every existing output incl. partial/stale ones; cancel left partial outputs that "skip existing" treats as done | DONE reports outputs processed or skipped in this run; partial outputs of a cancelled product are listed in a warning |
| R2-16 M | VirtualStack: messages named the wrong input; every secondary opened and never disposed on each validation | `BatchGraphDialog.getInputName` hook (overridden by VirtualStack); products disposed (microwave-toolbox) |
| R2-17 M | MultiGraph: tabs editable and read off the EDT during a run; re-show while processing replaced the graphs | Recursive disable; operator-UI calls on the EDT (8c); `show()` does not re-create graphs while processing |
| R2-18 M | Wizards: no panel cancelled its embedded processing on close; `setProcessing(true)` never called | `MSG.STARTED` / `BatchMSG.STARTED` set the wizard's processing state; closing a processing wizard asks; `cancelAndRelease()` on Graph Builder/Batch dialogs; the six microwave processing panels override `dispose()`; map panel worker cancelled |
| R2-19 M | `ProductSetPanel.setEditable(false)` undone by any table event | `updateComponents` honours the lock |
| R2-20 M | Queued detail reads not cancellable (shared pool kept reading after Clear/close) | Rows marked removed on remove/clear; queued reads skip them |
| R2-21 M | SourceUI: missing input + another open product → options restored against that product and written back; geometry lost; geometry region drifted (inclusive/exclusive mismatch) and polygons reduced to boxes | Missing input: nothing restored, all parameters kept; loaded geometry written unchanged until the user edits the region; pixel↔geo conversion uses pixel centres both ways |
| R2-22 M (regression) | SourceUI: Advanced options button disabled after load; stale format kept for another product | Button enabled after init; format reset to "Any Format" when it cannot read the new product |
| R2-23 M | SubsetUI: invalid typed WKT silently replaced by the old box; zero/negative size = full scene; reference-band update threw on bad numbers | Invalid WKT kept and reported; size/offset validation; safe parsing, clamping and vector-file removal in the reference-band path; rectangle test with `isRectangle` |
| R2-24 M | ReprojectionUI: form CRS released the preserved CRS without checking it is the same (custom datum fallback, name-only match); output geometry computed in the form CRS while the preserved one is written | Preserved CRS only released when `CRS.equalsIgnoreMetadata`; geometry computed in the decoded preserved CRS (AUTO centred on the product) |
| R2-25 M | ResamplingUI: own `bandResamplings` re-captured on every init (cannot be removed); missing reference band replaced by the first band | Captured once from the graph, flagged on the checkbox; missing reference band kept and reported |

Also fixed (minors): `executeGraph` is atomic (compareAndSet); `loadGraph`/`initGraph`/batch catch `LinkageError`;
GraphPanel beeps instead of re-initialising when a reader refuses a source; TargetUI strips only the output
format's extensions and remembers only a directory the user chose; BandMaths accepts int64/uint64 and writes the
type trimmed; null values skipped by DomConverters; Batch disposes the Read UI it removes; Quantization commits the
cell being edited; registry catches `LinkageError`; microwave `ProjectFile` reads graphs as UTF-8.

### 8b. Remaining / not changed

- **No UI-level tests** for the dialogs (process threads, close, tab restore), SourceUI/SubsetUI/ReprojectionUI/
  ResamplingUI round trips, or wizards; these were verified by reading code only and need an in-app check.
- Batch: operator UIs are still shared by all graphs of a batch (by design of the batch dialog).
- Partial outputs of a cancelled batch product are reported, not deleted.
- Cancel on the Graph Builder disposes the context right after `GraphProcessor` returns; tiles still in flight
  may log errors (engine: `GraphProcessor` returns on cancel without waiting).
- Minors from round 2 not addressed: clipboard quoted paths/UNC `file:` URIs, drop validation on the EDT, own-drop
  guard ineffective (`TransferableProxy`), `FileModel` stale columns on refresh, SingleOperatorDialog cancel
  feedback, ResamplingUI reference-band combo empty when sources precede `CreateOpTab`, world-map boundary cache
  not invalidated when a product's geo-coding changes.

### 8c. Operator UI calls on the EDT (2026-12-16)

The first round-2 fix ran each product's whole `initGraph` on the EDT (`invokeAndWait`) in Batch and Multi-graph,
which froze SNAP while products were opened and operators initialised (TOPS setup, DEM, orbit downloads) and made
Cancel unresponsive. Replaced by marshalling only the calls that touch operator UIs:
`GraphExecuter.assignAllParameters` (UI `updateParameters`/`convertToDOM`) and the graph-context node updater
`GraphNodeList.updateGraphNode` (`setSourceProducts` → `initParameters` → `updateParameters`) run through
`UiThread.run` (direct on the EDT, `invokeAndWait` otherwise, exceptions rethrown). Product opening and operator
initialisation stay in the worker. No deadlock: no caller waits on the EDT for a thread that initialises a graph
(the dialogs only use `SwingWorker.done()`). Test: `testUiAccessedOnEdtFromWorker` (UI reached on the EDT from a
non-EDT thread; UI errors propagate).

## 9. Review round 3 (2026-12-16) and fixes

Third adversarial pass (5 reviewers) on b62795f93 + dd241f1dc and the microwave branch. Two blockers, both
regressions of round 2; all blockers and majors fixed. Tests: 87 in the module (was 75); the SubsetUI blocker test
was checked to fail with the defect reintroduced.

| ID | Finding | Fix |
|---|---|---|
| R3-1 B (regression) | SubsetUI: refilling the reference-band combo fired its listener; with no selection the raster was 1×1 and the round-2 clamp collapsed the pixel region on every refresh (multi-size products) | Listener ignores the refill; `updateParametersReferenceBand` does nothing without a known reference size. `testSubsetRegionSurvivesRefreshOfMultiSizeProduct` |
| R3-2 B (regression) | Wizards stayed "processing" after a successful run (DONE did not reset the state set by STARTED): TerrainFlattened could not go past its process step | `WizardPanel.processingDone()` resets it for graph and batch DONE. `WizardPanelListenerTest` |
| R3-3 M (regression) | Re-enabling after a Batch/Multi run enabled every field of the operator tabs, overriding the UIs' own enable logic | `EditLock` disables only enabled components and restores exactly those. `testEditLockRestoresOwnStates` |
| R3-4 M (regression) | Mosaic wizard: `setTargetFolder` now named outputs after the input file (suffix lost, Write tab removed), an input in the target folder could be its own target | The folder only sets the Write tab's directory (names/format from the graph as before); targets equal to an input are rejected. `testFindInputCollision` |
| R3-5 M | VirtualStack graph 0 named/formatted by its Write UI, the other stacks by secondary name and graph format | Computed targets are fixed parameters (`GraphExecuter.setFixedOperatorParam`); VirtualStack uses the Write tab's directory and format for all (microwave-toolbox). `testFixedParameterNotOverwrittenByUi` |
| R3-6 M | Kept template/unconvertible parameters ignored every UI edit (e.g. `Read.file=$input` could not be replaced) | Kept only until the UI writes a value different from its first one (a user edit); then the UI wins. `testTemplateReplacedByUserEdit`, `testUnconvertibleParameterKept` |
| R3-7 M | Failed initialisation reset the operator UIs from the batch worker (off the EDT); dispose errors masked the original | Reset through `UiThread`, errors added as suppressed. `testFailedInitResetsUisOnEdt` |
| R3-8 M | SourceUI: choosing the product for a missing input reset bands/masks/region to the full scene; re-choosing the product already shown fired no event | The graph's options are applied to the chosen product; the selector shows no product while the input is missing. `testSourceUiMissingInputThenSelected` |
| R3-9 M | SubsetUI: invalid WKT saved without region (full scene); a new reference band clamped the region destructively | The region of the graph is kept while the WKT is invalid; the region is rescaled to the new reference band size |
| R3-10 M | ResamplingUI substituted a missing reference band after a product change | The requested band is tried on each new product |
| R3-11 M | ReprojectionUI computed geometry in the form CRS when a `wktFile` (or undecodable code) was kept; decoding more lenient than ReprojectionOp | The WKT file is read for the geometry; codes decoded like the operator (`decodeCrsCode`); undecodable CRS shown as error, no form CRS used. `testReprojectionDecodeCrsCode` |
| R3-12 M | OperatorUIRegistry: a `LinkageError` in the module loop or descriptor creation still broke the registry | Caught in both places |
| R3-13 M | Drop/paste validated every file on the EDT | Validated in a background worker, added on the EDT |
| R3-14 M | Queued detail reads continued after the dialog was closed | `FileTableModel.dispose()` / `ProductSetPanel.releaseResources()`, called by the batch dialog on close |

Also fixed (minors): BandMaths no longer accepts int64/uint64 (SNAP images cannot hold them); the Graph Builder
rolls back its processing lock if starting the run fails; operator UIs are released only once; an empty
ProductSet-Reader stays connected (its own error is reported); batch progress advances for skipped, failed and
colliding products; SourceUI keeps the graph's format even if the file's readers do not offer it;
`NestWorldMapPane` logs an initialisation failure instead of opening a modal dialog from its constructor (found
because it blocked the headless SubsetUI test).

### 9a. Remaining / not changed

- Dialog lifecycles (Graph Builder close/cancel, Batch/Mosaic/VirtualStack runs, wizards) still need a check in
  the running application; only their logic pieces are unit-tested.
- Operator UIs remain shared by all graphs of a batch.
- Round-3 minors not addressed: duplicate-add selection events, `getUnreadCount` counting reads in progress,
  `FileModel` stale columns, own-drop guard, ProductSetPanel O(N²) updates, SubGraph nesting/relative paths,
  Quantization saves without validation, TargetUI trailing-space names, PixEx `${startDate}` placeholders.
- Build note: a local `E:\cache\.m2` snapshot of `snap-core` (2026-12-16, remote) lacked its tests jar; it was
  fetched once with `mvn dependency:get` to run the module tests offline.

## 10. Review round 4 (2026-12-24) and fixes

Fourth adversarial pass on b3248baa7. The blockers had three root causes: operator UIs wrote their parameters before
products were connected and so deleted them; UIs kept disposed products after a run; changes a UI makes itself when a
product arrives were treated as edits of the user. The rule for operator UIs is now documented on
`BaseOperatorUI.hasUsableSourceProducts()`: `updateParameters()` is also called without products or with disposed
ones and must then keep the parameters that depend on them; what one product allows never replaces what was requested.

| Area | Finding | Fix |
|---|---|---|
| Second run | Operator UIs validated against disposed products: Band Maths failed with "Undefined symbol", others lost settings | `GraphExecuter.hasStaleSourceProducts`: the graph is initialised before validating, and again after each run. `testSecondRun` |
| gpt variables | `$output`, `$region` were overwritten as soon as a product arrived; a first edit was ignored; batch copies did not follow the tab | Kept elements are captured at load with the UI's state (`GraphNode.KeptParameters`, shared by the graphs of a batch). They are saved unchanged; a run asks whether to use the values shown in the tabs |
| Batch | Copies were read from the graph file again; empty list ran; failed outputs not reported; existing targets overwritten silently; closing did not ask; progress and Cancel appeared late | `GraphExecuter.createBatchCopy`; list checked; outputs changed by a failed or cancelled run are reported; one question per run (overwrite all, skip, cancel); 100 progress steps per product, panel shown at the start |
| Targets | Two Write nodes with the same target, or a target equal to an input, were processed | `GraphExecuter.findTargetConflict` (Graph Builder and Batch); the same check in `SingleOperatorDialog` |
| Loading, saving | Duplicate node ids lost nodes; a `LinkageError` of a UI broke loading; any I/O error fell back to a non-atomic move | Rejected before the current graph is replaced; caught per tab; fallback only for `AtomicMoveNotSupportedException` |
| Graphs with a header | Could not be saved (NullPointerException) and lost parameter values | snap-engine `HeaderSource`, `HeaderParameter`. `testWriteHeaderWithMissingAttributes` |
| Unsaved changes | Clear, Load and Close discarded them without asking | Question if nodes, connections or parameters changed; choosing inputs and targets does not count |
| Tabs during a run | Fields re-enabled themselves when a UI got its products | `EditLock` covers the tabs instead of disabling components |
| Canvas | Nodes outside 1500 x 1000 were unreachable; graphs without positions were drawn in one spot | Canvas grows with the graph; simple layout by column |
| Subset, Read, Write, Band Maths, generic UI | Regions, bands, reference band and names replaced by what a product allowed | Requests are kept; what a product cannot provide is an error. `OperatorUiLifecycleTest` |
| Resample, Reproject | Requested sizes, reference band and geometry replaced or dropped per product (80 x 40 became 40 x 40; NullPointerException for a missing reference band) | Requests are kept and retried per product; AUTO codes are saved as such. `ResamplingReprojectionLifecycleTest` |
| Reproject tab | Took 10 s and more to open: every EPSG system was created on the UI thread | snap-ui `CrsInfo` resolves names only when asked |
| Quantization, Raster to vector, wizards, map | Band choice lost, intervals not loadable without a source, resources not released | `SourceBandBox`, `WizardPanel.dispose`. `SourceBandLifecycleTest`, `WizardMapPanelTest` |
| Missing primitive parameters | Written as 0 or false | The operator's default is shown and written (`BaseOperatorUI.initializeOperatorUI`, revised in round 5) |

Behaviour changes: a Subset or Read with bands that the product does not have stops with an error; a target name from
a graph is no longer replaced by the source name (a batch still names per product); toolbox graphs without a
primitive parameter now get the operator's default instead of 0 or false.

## 11. Review round 5 (2026-12-24) and fixes

Fifth adversarial pass, on the uncommitted round 4 changes (four reviewers: graph core, dialogs, source/target/subset
UIs, resample/reproject/wizards). "R4" marks defects introduced by round 4.

| Severity | Finding | Fix and test |
|---|---|---|
| Blocker, R4 | Computing the graph signature put `$output` back into an initialised graph, so the overwrite and target checks saw the variable and an existing file could be replaced without a question | `GraphNode.createConfiguration` has no side effects; `getGraphAsString` restores the configurations. `testDescribingTheGraphKeepsTheTarget` |
| Blocker, older | Read followed by Subset failed if the BEAM-DIMAP input was already open in SNAP (`"input" is null`) | snap-engine `Band.isProductReaderDirectlyUsable`: false for a band copied from another product. `BandTest` |
| Major, R4 | Read pixel regions larger than the product were no longer clipped and failed while reading | Clipped, with a warning. `readClipsThePixelRegion` |
| Major, R4 | Closing while a run ended kept the graph context open | `onClose` calls `cancelAndRelease` after the questions |
| Major, R4 | Closing during a run did not offer to save changes | The question follows the one about the run |
| Major, R4 | Missing primitives: the tab showed 0 or false, the operator used its default | Defaults are set when the UI is initialised. `missingPrimitiveParametersGetTheirDefaults` |
| Major, R4 | Canvas did not grow after loading a graph | `revalidate` in `refreshGraph` |
| Major, R4 | A graph could be saved with two definitions of one thing, e.g. `referenceBand=$ref` and a width | `OperatorUI.getAlternativeParameters` / `isAlternativeChosen` (Read, Subset, Resample, Reproject). `testOnlyOneAlternativeIsWritten`, `testPlainValueNextToAVariableIsKept` |
| Major | Loading a graph with a WKT CRS created every EPSG system on the UI thread | Found by its code; the list is collected once. `testReprojectShowsAPredefinedCrs` |
| Major | Some predefined CRSs (EPSG:3032) cannot be formatted as WKT | Saved as code. `testReprojectWritesTheCodeOfAnUnformattableCrs` |
| Major | A Resample node without a target size passed the validation | Error once a product is connected. `testResampleWithoutSizeIsAnError` |
| Major, older | Options of a Read node without input were lost when the input was selected | Kept and applied to it. `readKeepsTheOptionsOfAGraphWithoutInput` |
| Major, older | Subset region without reference band was moved to the first band of a multi-size product | Refers to the scene until the user selects a band. `subsetRegionOfTheSceneKeepsItsMeaning` |
| Major, older | A tab that could not be created blocked validating, running and saving | The node keeps its configuration, without a UI |
| Minor | Signature ignored all Read options; URLs as targets; partly positioned graphs; fixed names in batch copies; products withheld from a failing UI; fractional default resolution of Resample; progress of a failed batch product; no hint while the graph is prepared after a run; point and line regions in Subset; dialog leak of `GraphAction` | Fixed |

### 11a. Remaining / not changed

- `Subset` with a region and sub-sampling, and `collocateWith` of Reproject: fixed in round 6 (section 12).
- An automatic target name saved in a graph is kept if another product is selected later.
- A cancelled Mosaic batch in a wizard still reports the finished products, so Next continues with a part of them.
- The dialog flows (close during a run, save question, second run, batch questions) were driven by scratch programs, not
  by unit tests. The round 5 fixes themselves have not had an independent review.

### 11b. Follow-up (SNAP-4409)

- `DimapProductReader` (snap-engine) applies regions, polygons and sub-sampling. Before, `Read` with a region on
  BEAM-DIMAP kept the size of the whole product and failed or read shifted pixels, also in gpt. A part of a product is
  now a subset of the complete one, so like the output of `Subset` it has no file location. Regions are clipped to the
  product; one that does not intersect it is an error. `DimapProductReaderSubsetTest`, `ReadOpRegionTest`.
- The unused `MultiGraphDialog` was deleted.

## 12. Review round 6 (2026-12-24) and fixes

**Correction to 11b:** polygons on BEAM-DIMAP were only applied to the first tile. Fixed below.

| Area | Problem | Fix | Test |
|---|---|---|---|
| Graph core | `initGraph` rewrote the graph that the EDT shows and saves | Product sets and sub-graphs are expanded in a copy; `GraphSnapshot` removed | `testInitialisationDoesNotChangeTheGraph` |
| Sub-graphs | Nested sub-graphs were not expanded; their targets were not checked | Expanded up to 10 levels, self-inclusion is an error; inserted writers take part in all target checks | same, `testSubGraphContainingItself` |
| Targets | Checks compared the `file` parameter, not what the writer creates (ENVI and PolSARPro folders, `.data`, default format) | `GraphExecuter.Target` | `testTargetConflicts`, `testExistingTargets` |
| Variables | `$x,$y,$w,$h`, `${dir}/a` and repeated unknown elements were lost or refused; another format replaced `$output` | Kept until the parameter is edited | `testPartialVariablesAreKept`, `testOtherFormatKeepsTheTargetVariable` |
| Batch | "Skip existing" overwrote targets if only some existed | A product with any existing target is skipped, missing ones are reported; "Skip existing" is the default button; long lists scroll | `testProductWithSomeTargetsIsReported`, `testLongMessagesAreScrolled` |
| Graph Builder | "Yes, cancel processing" was ignored after "Cancel" at the save question; incomplete files were not named | Fixed | not tested |
| Read | The size of the first product was saved as region | No region is written for the whole product; a requested region is saved as it is and clipped only for processing | `readWritesNoRegionForTheWholeProduct`, `readClipsThePixelRegion` |
| Read | A product opened in SNAP became the input of a graph with a missing file | It must be selected | `readWaitsForTheUserToReplaceAMissingInput` |
| Operator UIs | Missing parameters were written as empty elements, replacing the default | Left out; values cleared by the user are still written | `missingParametersAreLeftOut` |
| Reproject | Wrong AUTO codes; CRS codes not shown; `crs` written with a second source; a custom size fixed the position of the first product | Fixed; such an output now starts at the upper left corner of each product, which the UI says | `testReprojectWritesAutoCodes`, `testReprojectShowsCodes`, `testReprojectWritesNoCrsForTwoSources`, `testCustomSizeIsKeptForOtherProducts` |
| Quantization | An invalid row deleted all intervals | The last valid ones are kept | `testInvalidRowKeepsTheIntervals` |
| snap-engine | Region with sub-sampling failed; polygons were applied to one tile only, or transposed for data in memory; regions of multi-size products | `ProductSubsetBuilder` computes a region per raster and applies polygons after reading | `DimapProductReaderSubsetTest`, `SubsetOpTest` |
| snap-engine | `Read` and `Subset` failed for regions larger than the product | Clipped; an error if outside | `ReadOpRegionTest`, `SubsetOpTest` |

### 12a. Remaining / not changed

- Separate tickets: no question about unsaved graphs when SNAP exits; the Virtual Stack Coregistration UI blocks the EDT;
  `CoregistrationUI` and `ReflectanceToRadianceUI` (optical toolbox) call `setDefaultValues()` after loading.

- Minor: an unconnected new Resample node reopened from a file reports a missing target size; an invalid no-data value in Band
  Maths erases the value.
- For readers without metadata inspector, `Read` with a pixel region opens the product twice to get its size.
- The round 6 fixes were reviewed in round 7 (section 13).

## 13. Review round 7 (2026-12-24) and fixes

Only the blocker and the major findings were fixed.

| Area | Problem | Fix | Test |
|---|---|---|---|
| snap-engine, **blocker, from round 6** | TOPSAR-Split returned cropped or missing bands: its region is in the pixels of a swath but was read as a region of the scene | `ProductSubsetBuilder` applies a region to each raster as it is, as before round 6. Callers whose region refers to the scene (`SubsetOp`, `DimapProductReader`) call `createSceneSubsetDef`; `SubsetOp` only if all bands cover the scene | `testRegionOfASwathIsInItsOwnPixels`; S1A IW SLC compared with the committed engine |
| snap-engine, from round 6 | Wrong scene size or geocoding if a raster is larger than the scene or only rasters without own geocoding are selected | The region of the scene is kept next to those of the rasters | `testSceneOfASubset...` |
| `Subset` | Reference band and geographic region ignored that a raster of another size may use the geocoding of the scene | Such rasters are scaled | `testReferenceBandWithScaledRaster`, `testGeoRegionWithScaledRaster` |
| snap-engine | Polygon edges depended on whether the data was in memory | One tolerance (0.75 pixels) | `testPolygonDoesNotDependOnWhereTheDataIs` |
| `Read`, from round 6 | A region failed if a part of the file was open or the metadata inspector failed | Such sizes are not used | `ReadOpRegionTest` |
| Targets | JP2, JPG, PNG, BMP, GIF and Snaphu targets were not recognised; a sub-graph could overwrite its own input | Recognised; readers of sub-graphs are inputs | `testTargetsOfImageAndSnaphuWriters`, `testInputOfASubGraphIsNotOverwritten` |
| Dialogs | Outputs were looked for before the writers were closed; an error while closing was ignored (batch) or replaced the original one (Graph Builder) | `GraphExecuter.executeAndDispose`. `WriteOp` reports an `IOException` while closing a complete product, also in gpt; `GraphContext` disposes all operators in any case | `testOutputsThatAreWrittenWhenTheWriterIsClosed`, `testErrorIsReportedWhenDisposingFails`, `testFailureWhileClosingIsReported` |
| Variables | `$dir/x.dim` was saved as an absolute path | `$name` in a path is a variable unless such a file or folder exists | `testVariablesInPathsAreKept` |
| Reproject, from round 6 | Any second source was taken for `collocateWith`; a collocated graph saved before its products were known got a CRS | `OperatorUI.setSourceNames` | `testReprojectWritesTheCrsForAnUnrelatedSource`, `testReprojectWritesNoCrsForTwoSources` |
| Quantization, Subset | "Run anyway" in Batch Processing used the last valid values instead of those shown | `OperatorUI.hasInvalidInput`: the batch does not start | `testInvalidInputOfTheTabs`, `subsetReportsInvalidInput` |
| Default UI | Operators with an expression editor could not be saved or run (transient `SOURCE_PRODUCT` property) | Transient properties are not written | `transientPropertiesAreNotWritten` |
| Subset tab | Saving added a reference band and the region 0,0,0,0, which changed the output of multi-size products | Written only if needed | `subsetWritesAnAutomaticReferenceBandOnlyWithARegion`, `testEmptyRegionIsTheCompleteProduct` |
| Read tab | After closing the input in SNAP, the next opened product replaced it | It must be selected | `readKeepsItsOptionsWhenTheInputIsClosed` |

### 13a. Remaining

- Minor findings of round 7, not fixed: files can be dropped into a locked tab; mnemonics work in locked tabs; a run cancelled in its last
  tile is reported as incomplete; long file names are cut off in the status line; format names are case-sensitive in the target checks;
  results of ENVI, PolSARPro and Snaphu are not opened; ProductSet-Reader in a sub-graph is not expanded; an unusable geographic
  region is dropped when saving; bands of another resolution may miss the outermost pixels of a region; large polygons are slow.
- `SnaphuExport` and other operators that write files themselves are not part of the target checks.
- `Subset` without a region of only low-resolution bands without own geocoding now has the size of the original scene: the former
  size had a wrong geocoding.
- No test covers the dialogs themselves; the round 7 fixes had no independent review and were not tried in the installed Desktop.

## 14. Review round 8 (2026-12-24) and fixes

An independent review of the round 7 fixes. It found no blocker. TOPSAR-Split still returns the same as the committed engine.

| Area | Problem | Fix | Test |
|---|---|---|---|
| snap-engine, from round 7 | Two operators failing with the same exception while closing gave "Self-suppression not permitted" | `GraphContext` | `testAllWritersAreClosedIfTheyFail` |
| snap-engine, from round 7 | In gpt an error while closing replaced the original one | `GraphProcessor` and `WriteOp` keep the first error | `testFailureWhileClosingDoesNotReplaceTheReason` |
| `Write`, from round 7 | In a graph the product closed its writer first, so the error was only logged | `WriteOp` closes the writer before the product does | `testFailureWhileClosingIsReportedByAGraph` |
| Subset tab, from round 7 | An automatic reference band was taken for a requested one at the next validation | The tab remembers which band it wrote itself | `subsetForgetsItsAutomaticReferenceBand` |
| Subset | A region of NISAR frequency B had a wrong geolocation: its tie-point grids are in pixels of another raster | `ProductSubsetBuilder.alignTiePointGrids` | `testTiePointGridsOfAnotherRaster`; a real NISAR RSLC |
| Subset | A pixel region on NISAR GCOV failed with an `ArrayIndexOutOfBoundsException` | The same fix | Two real NISAR GCOV; the committed engine fails |
| `Read` | NetCDF readers ignored a region: full-size product with shifted data | The region is cut out of the complete product, also for other readers that ignore it | `NetCdfRegionTest`, `testPixelRegionForAReaderThatIgnoresIt` |
| Subset | One raster outside the region (Sentinel-1 IW SLC) made everything fail | It is left out, with a warning in the log | `testRastersOutsideTheRegionAreLeftOut`; a real IW SLC |
| Subset | Missing geocoding gave a `NullPointerException` (Sentinel-1 WV SLC) | A clear message, or only the rasters without geocoding are left out | `testMissingGeoCoding`; a real WV SLC |
| Subset | Polygon edges were shifted by up to a pixel | Vertices are no longer truncated; a pixel belongs to the polygon if its centre is inside or less than half a pixel away (replaces the 0.75 pixels of round 7) | `testPixelsAtTheEdgeOfAPolygon` |
| Quantization tab, from round 7 | Open-ended or overlapping intervals of a graph could not be processed in a batch | Unchanged intervals are accepted | `testUnusualIntervalsOfAGraphCanBeProcessed` |
| Paths, from round 7 | `$` within a new name (`A$result.dim`) was taken for a variable | Only at the start of a name | `testVariablesInPathsAreKept` |

The Maven tests of snap-desktop use the snap-engine jar of the local repository, not the branch. Until the engine branch is installed,
also run them with the classes of the branch: the first problem above was only visible that way.

### 14a. For separate tickets

- One selected band that does not cover the scene makes `Subset` cut all others in their own pixels instead of those of the scene (a plain
  pixel region on Sentinel-1 IW SLC).
- `OperatorExecutor` and `GraphProcessor` count tiles of the scene, so bands larger than the scene are written only partly.

### 14b. Remaining minor findings

- A cancelled overwrite question of PolSARPro is not reported; extra files (`.xml`, Gamma, PyRate) are overwritten without a question.
- `$input1,$input2` in ProductSet-Reader is saved as absolute paths.
- Three toolbox tabs (Dual-Radar-Builtup-Index, GRVI, RVI) cannot save a new node.
- Not tried in the installed Desktop.

## 15. Review round 9 (2026-12-24) and fixes

An independent review of the round 8 fixes. It also showed that two statements of section 14 were too positive: the NISAR check covered
only the bands, not the scene, and three of its tests passed without the fix they belong to. Each test below was checked to fail without
its fix.

| Area | Problem | Fix | Test |
|---|---|---|---|
| Subset | The scene got the geocoding of another raster's tie-point grids: about 640 km off at a corner of a NISAR RSLC with frequencies A and B | Only a band can define the scene, preferably one located like the source scene | `testLocationOfASubsetWithSeveralTiePointGeoCodings`; a real NISAR RSLC and GCOV |
| Subset | Latitude/longitude grids that were not selected were added uncut (128 km off) | `ProductSubsetBuilder` derives their region from the bands | The same |
| Subset dialog of the Desktop | It bypassed the tie-point grid fix of round 8; bands without a geocoding gave a `NullPointerException` | `ProductSubsetBuilder` completes the regions for every caller; bands at an unknown position are left out | `testSubsetWithARegionMap` |
| Subset | A polygon crossing the top or left edge was distorted; a shapefile beside the product gave the complete product | Vertices outside of the raster are kept, or the polygon is clipped if the geocoding cannot locate them | `testPolygonAcrossSwaths`, `testShapefilePartlyOrCompletelyOutside` |
| Subset | A polygon with a reference band always failed on Sentinel-1 IW SLC | Rasters outside of the polygon are left out | `testPolygonAcrossSwaths`; a real IW SLC |
| Subset, from round 8 | A region outside of the selected swath gave a product without bands | Tie-point grids no longer count as a result | `testRegionOutsideTheSelectedSwath` |
| Subset | A polygon without a reference band cut swaths at the wrong pixels | It is projected to each swath | `testPolygonAcrossSwaths`; a real IW SLC |
| Subset tab | Pixel, Geographic and Pixel again could change what the region refers to | The tab remembers it | `subsetRemembersWhatTheRegionRefersTo` |
| Subset tab, from round 8 | A product of a single size removed the reference band for the next products and from the saved graph | It is only left out while processing that product | The same, `subsetAutomaticReferenceBandIsKeptForTheNextProduct` |
| Paths | `S1_$date` was saved as `S1_$date.dim`, which gpt does not replace | `$name` is kept anywhere in a path, except where gpt would take the file extension as a part of the name (`A$result.dim`) | `testVariableAtTheEndOfAWriteFileIsKept` |
| Tests of round 8 | Three did not protect their fixes | Other products, and a source for each `Write` | `subsetForgetsItsAutomaticReferenceBand`, `testAllWritersAreClosedIfTheyFail`, `testFailureWhileClosingDoesNotReplaceTheReason` |

### 15a. Remaining minor findings

- A reused `WriteOp` never closes its second file.
- Input files stay locked when a graph fails while it is initialised.
- Polygons: the last row and column are cut off, one smaller than a pixel gives the complete product, holes are ignored, and thousands of
  vertices are slow. A raster edge that divides a polygon into several parts is refused. The Subset dialog of the Desktop refuses a polygon that is
  partly outside of the reference band if the band has tie points.
- Subset does not work across the antimeridian. Virtual bands and valid-pixel expressions can refer to bands that were left out.
- With several swaths and no tie-point grids selected, the tallest swath defines the scene; tie points do not locate the pixels of a wider one
  beyond that width.

## 16. Without the snap-engine branch (2026-12-25)

The desktop changes were merged first; the snap-engine branch may not be. The merged desktop then had a regression: a graph whose header has a
parameter, or a source without a description, failed to run with a `NullPointerException`, because the header was copied with `GraphIO.write`.
`GraphExecuter.createHeaderXml` now writes only what processing needs, the target and the sources
(`testGraphsWithAnyHeaderAreProcessed`). Saving such a graph still fails with the unmodified engine, as before this work. The snap-engine
fixes in sections 10 to 15 only apply if that branch is merged.
