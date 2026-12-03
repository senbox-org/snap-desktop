# WorldWind 3D view v2 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the WorldWind Analysis View's full-resolution product images scale and stay responsive, add pixel inspection and terrain handling, optional GPU colouring and a disk tile cache, and replace the view's side panel by a toolbar plus a Product Explorer action.

**Architecture:** Extend the existing pipeline (`ProductImageLayer` → `ProductImageTiledLayer` → `ProductTileRenderer`) rather than replace it. WorldWind-independent logic goes in `org.esa.snap.worldwind.model` (unit-testable without OpenGL); layers and Swing stay thin adapters. All Swing/WorldWind state is touched on the EDT; tiles, data reads and DEM loads run on background threads.

**Tech Stack:** Java 21, NASA WorldWind Java 2.2.1 (+ worldwindx), JOGL 2.6.0, SNAP 15 (snap-core, snap-rcp, snap-engine-utilities, ceres-jai), NetBeans annotations, JUnit 4 + Mockito.

**Spec:** `E:\ESA\Spec Full-resolution imagery in SNAP's 3D view.md` (v2, 2026-11-30). Background: `snap-desktop/docs/WorldWind-Review.md` §6.1, §7.

## Global Constraints

- Module: `snap-desktop/snap-worldwind` only, except where a task says otherwise. Branch `SNAP-4380-worldwind-3d`. **Never `git commit` or `git push`** (user rule): every "Commit" step is replaced by "leave uncommitted; run the module tests".
- Every new `@Test` method gets `@STTM("SNAP-4380")` (`com.bc.ceres.annotation.STTM`).
- Tests: JUnit 4, Mockito, no OpenGL in default tests. GL-dependent tests use `org.junit.Assume` to skip when no GL profile is available. Long or data-dependent tests use `@RunWith(LongTestRunner.class)` (ceres-core test-jar; add the test-jar dependency to the module pom if missing) and read data from `System.getProperty("tests.data.dir")`, skipping if unset. No absolute paths in code or tests.
- Build/test command: `mvn -o -q -pl snap-worldwind test` from `E:\ESA\snap-desktop` (drop `-o` only if a dependency is missing).
- Threading: Swing and WorldWind layer state on the EDT; never block the EDT on product data, file I/O or DEM loads.
- Copy: user-visible strings in British English as existing code ("colour", "centre"); the radar-geometry notice text is exactly: `Not terrain corrected: positions are off in relief. Run Terrain Correction, or flatten the terrain.`
- Terrain-corrected test: `Abstracted_Metadata` element present and its int attribute `is_terrain_corrected` (constant `AbstractMetadata.is_terrain_corrected`, snap-engine-utilities) equals 0 → radar geometry. No `Abstracted_Metadata` → not radar geometry. Never call `AbstractMetadata.getAbstractedMetadata(product)` for this check (it can create the element).
- Default product visibility: every open product is shown (as today); the Product Explorer action hides/shows individual products.
- GPU colouring is off by default (preference), falls back to the baked path on any GL/shader failure, logged once at WARNING.
- Disk cache: own folder under SNAP's user cache directory (not WorldWind's file store), default cap 2048 MB, LRU, PNG only.

## Review Focus

1. **Product closed while tiles, pixel reads, raw tiles or disk writes are in flight** → no exception reaches the user, no product kept alive (no strong refs from static executors/caches after removal). Test in Task 2 (geometry cache cleared on `removeProduct`), Task 5 (write after close is dropped) and Task 8 (pixel read after close returns nothing).
2. **Rapid colour-slider drags** (many `imageInfo` events) → at most one image build in flight per product, old image stays drawn, no leak of overlapping layers. Test in Task 3 (`testRepeatedRecolourKeepsOnlyOnePreviousLayer`).
3. **Products crossing the antimeridian or near the poles, and tiny products** → overview/empty-level computation never yields a negative or out-of-range level and the product never becomes undrawable at any zoom. Test in Task 3 (`testOverviewAndEmptyLevelsForTinyAndAntimeridianProducts`).
4. **Products without file location, modified products, virtual bands** → disk cache is bypassed, not keyed on a stale file. Test in Task 5.
5. **GL without float textures / shader compile failure / macOS legacy profile** → falls back to baked tiles with identical behaviour. Test in Task 6 (`testFallsBackToBakedWhenProgramUnavailable`).

---

### Task 1: Instrumentation and tile benchmark

**Files:**
- Create: `snap-worldwind/src/main/java/org/esa/snap/worldwind/model/TileStats.java`
- Modify: `model/ProductTileRenderer.java`, `layers/ProductImageTiledLayer.java`
- Create: `layers/TileStatsLayer.java` (debug overlay, `RenderableLayer` with one `ScreenAnnotation`, top-left)
- Modify: `preferences/WorldWindPreferences.java` (key `snap.worldwind.debugOverlay`, boolean, default false)
- Test: `src/test/java/org/esa/snap/worldwind/model/TileStatsTest.java`, `src/test/java/org/esa/snap/worldwind/model/ProductTileRendererBenchmarkTest.java` (LongTestRunner)

**Interfaces:**
- Produces: `TileStats` (thread-safe, one global instance `TileStats.GLOBAL`, plus `new TileStats()` for tests) with
  `enum Stage { GEOCODE, READ, COLOUR, UPLOAD, DISK_READ, DISK_WRITE }`,
  `void count(String counter)` with counters `"queued","rendered","dropped","failed","absent","geometryHit","geometryMiss","diskHit","diskMiss"`,
  `void time(Stage stage, long nanos)`, `long getCount(String)`, `double getMeanMillis(Stage)`, `long getTextureBytes()`, `void addTextureBytes(long delta)`, `String summary()` (one line, stable order), `void reset()`.
- `ProductTileRenderer` gains a constructor-independent setter `void setStats(TileStats stats)` (default `TileStats.GLOBAL`).

- [ ] **Step 1: Write failing tests** — `TileStatsTest.testCountsAndMeans`: count "rendered" 3×, time READ 1 ms and 3 ms → `getCount("rendered")==3`, `getMeanMillis(READ)==2.0` (±1e-9), `summary()` contains `rendered=3`. `testConcurrentCounting`: 8 threads × 10 000 `count("queued")` → 80 000. `ProductTileRendererTest.testRenderRecordsStages`: render a tile of the existing synthetic product with a fresh `TileStats` → GEOCODE, READ and COLOUR each have a mean > 0 and `getCount("rendered")==0` (rendering is counted by the layer, not the renderer).
- [ ] **Step 2: Run; expect compile failure.**
- [ ] **Step 3: Implement `TileStats`** with `LongAdder`s per counter/stage; time stages inside `ProductTileRenderer.render` (geocode = node grid + per-pixel positions; read = `levelImage.getData`; colour = ARGB loop). `ProductImageTiledLayer` counts queued/dropped (stale or over `MAX_QUEUED_TILES`)/rendered/failed/absent, times UPLOAD in `installTexture`, and adds/subtracts texture bytes (`width*height*4*4/3` per installed tile, subtracted on dispose). Log `summary()` at FINE every 10 s while tiles are being rendered (no timer when idle). `TileStatsLayer` shows `summary()` when the preference is on; added by the Analysis view (Task 7 wires its toggle).
- [ ] **Step 4: Benchmark test** `ProductTileRendererBenchmarkTest.testReferenceProducts` (LongTestRunner): for each of `s1tbx/SAR/S1/opera_rtc/*_VV.tif`, `s1tbx/SAR/S1/AWS/S1A_IW_GRDH_1SDV_20180719T002854_*` (manifest), `s2tbx/S2/L1C/S2A_MSIL1C_20161206T080312_*.SAFE` under `tests.data.dir`: open with `ProductIO.readProduct`, take band 0 (S2: B4), default `ImageInfo`, render the overview tile set (Task 3 helper later; for now 4×4 tiles over the bounds at the level matching 512 px across) and 16 native-resolution tiles at the centre; print `summary()` and per-product wall time to stdout; assert every tile is non-null. Skip products not present.
- [ ] **Step 5: Run `mvn -o -q -pl snap-worldwind test`; all pass.** Run the benchmark once with `-Denable.long.tests=true -Dtests.data.dir=E:/TestData -Dtest=ProductTileRendererBenchmarkTest` and paste its output into `docs/WorldWind-Review.md` §7e "Baseline".

### Task 2: Tile geometry cached apart from colour

**Files:**
- Create: `model/TileGeometry.java`, `model/TileGeometryCache.java`
- Modify: `model/ProductTileRenderer.java`, `layers/ProductImageLayer.java`, `layers/ProductImageTiledLayer.java`
- Test: `model/TileGeometryTest.java`, extend `model/ProductTileRendererTest.java`, `layers/ProductImageLayerTest.java`

**Interfaces:**
- Produces:
  - `final class TileGeometry` (immutable): `static TileGeometry compute(GeoCoding gc, int rasterW, int rasterH, Footprint fp, double minLat, double maxLat, double minLon, double maxLon, int width, int height)`; returns `null` if the tile cannot touch the raster. Holds node grids (`double[][] nodePx, nodePy`, `int[] nodeX, nodeY`) and, only for cells with an invalid node, per-pixel `float[]` positions for that cell. Methods: `int getWidth()`, `int getHeight()`, `double pixelX(int x, int y)`, `double pixelY(int x, int y)` (NaN outside), `double sourcePixelsPerTilePixel()` (the current `chooseLevel` average), `long sizeInBytes()`.
  - `final class TileGeometryCache`: `TileGeometryCache(long maxBytes)`, `TileGeometry get(TileId id)`, `void put(TileId id, TileGeometry g)`, `void clear()`, LRU by bytes; `record TileId(int level, int row, int column, int width, int height)`.
  - `ProductTileRenderer`: `ProductTileRenderer(RasterDataNode[] rasters, ImageInfo info, TileGeometryCache cache)`; `BufferedImage render(TileId id, double minLat, double maxLat, double minLon, double maxLon, int width, int height)` uses the cache (old `render(...)` without id stays, uncached, for tests and the benchmark). `TileGeometry geometry(TileId id, …)` public for Task 6.
  - `ProductImageLayer`: one `TileGeometryCache` per product (`Map<Product, TileGeometryCache>`, 64 MB each, `MAX_GEOMETRY_BYTES = 64L<<20`), reused for every image of the product whose rasters share the first raster's geo-coding and size; a cache built for another geo-coding is replaced. Cleared on `removeProduct`.
  - `ProductImageTiledLayer.renderTile` passes `new TileId(level, row, column, w, h)` from the `TextureTile`.

- [ ] **Step 1: Failing tests** — `TileGeometryTest.testInterpolatedMatchesExactWithinTolerance` (CRS geo-coding, |Δ| < 1e-6 px), `testEdgeCellsStoredExactly` (tie-point swath: an edge cell's pixel equals direct `getPixelPos` within 1e-4), `testSizeSmallForInteriorTile` (< 40 000 bytes for a fully interior 512 tile). `ProductTileRendererTest.testCachedGeometryGivesIdenticalTile` (render twice with the same `TileId` → identical ARGB arrays; second call counts `geometryHit`), `testGeocodingCalledOnceForTwoColourings` (Mockito spy on `GeoCoding`: two renderers with different `ImageInfo` sharing one cache → `getPixelPos` invocation count after the second render unchanged). `ProductImageLayerTest.testGeometryCacheSurvivesRecolourAndClearsOnRemove`.
- [ ] **Step 2: Run; expect failures.**
- [ ] **Step 3: Implement** by moving the geometry half of `ProductTileRenderer.render` into `TileGeometry.compute` and the sampling half into `sample(TileGeometry, level)`; level = `levelForRatio(g.sourcePixelsPerTilePixel(), levelCount)`. Behaviour of `render` must stay byte-identical (existing `ProductTileRendererTest` stays green).
- [ ] **Step 4: Run module tests; all pass.**

### Task 3: No blank image while re-colouring; coarse first; empty levels

**Files:**
- Modify: `layers/ProductImageLayer.java`, `layers/ProductImageTiledLayer.java`, `model/GeoBounds.java`
- Test: `layers/ProductImageLayerTest.java`, `layers/ProductImageTiledLayerTest.java`, `model/ProductTileRendererTest.java` (GeoBounds cases)

**Interfaces:**
- Produces:
  - `GeoBounds`: `static int overviewLevel(GeoBounds b, double level0DeltaDeg, int numLevels)` = the largest level L in `[0, numLevels-1]` at which the product spans at most 16 tiles (`ceil(latSpan/δL) * ceil(lonSpan/δL) ≤ 16`, δL = level0Delta/2^L); `static int emptyLevels(GeoBounds b, double level0DeltaDeg, int tileSize)` = number of leading levels at which the product's larger span is < 16 tile pixels, never more than `overviewLevel`.
  - `ProductImageTiledLayer`: `NUM_EMPTY_LEVELS` set from `emptyLevels`; `void warmOverview()` queues every overview-level tile intersecting the bounds with priority `-1` (before all others) and keeps strong references to those `TextureTile`s for the layer's life (re-adding them to `TextureTile.getMemoryCache()` in `doRender` if evicted), so WorldWind always has an in-memory ancestor to fall back on; `RenderTask.compareTo` orders by level ascending, then distance; `boolean isViewComplete()` = true if, in the last frame drawn, every tile WorldWind selected for drawing had its texture in memory (track in an override of the tile assembly/draw path — read `gov.nasa.worldwind.layers.TiledImageLayer` 2.2.1 source from the local Maven repo sources/decompiler first and override the narrowest protected hook).
  - `ProductImageLayer.ProductImage` gains `ProductImageTiledLayer previous`; `installImage` for a product that already shows an image keeps the old tiled layer as `previous` (disposing any older `previous`), draws `previous` before the new layer in `doRender`, and disposes it once `tiledLayer.isViewComplete()` or after `OVERLAP_MAX_MS = 5000` (Swing `Timer`); hiding/removing the product disposes both.
- Verify in the WorldWind source before relying on it: how `NUM_EMPTY_LEVELS` levels are traversed (the product must still draw from its first non-empty level when zoomed further out). If WorldWind draws nothing above the first non-empty level, cap `emptyLevels` so the first non-empty level is ≤ the level at which the product spans 4 screen-tile pixels, and note the finding in `docs/WorldWind-Review.md` §7e.

- [ ] **Step 1: Failing tests** — `testOverviewAndEmptyLevelsForTinyAndAntimeridianProducts`: 100 km product at 45°N → overview tiles ≤ 16 and ≥ 1, `emptyLevels ≤ overviewLevel`; 10 m × 10 m product → levels within `[0, numLevels-1]`; bounds `-180..180` (antimeridian product) → overviewLevel ≥ 0, emptyLevels == 0. `ProductImageTiledLayerTest.testCoarserLevelsRenderFirst` (queue three tasks levels 5,3,4 equal distance → run order 3,4,5), `testOverviewTilesQueuedFirstAndRetained`. `ProductImageLayerTest.testRecolourKeepsPreviousUntilComplete` (stub tiled layers: previous not disposed until `isViewComplete` true), `testPreviousDisposedAfterTimeout`, `testRepeatedRecolourKeepsOnlyOnePreviousLayer` (three recolours → exactly one previous, earlier ones disposed), `testRemoveProductDisposesPreviousToo`.
- [ ] **Step 2: Run; expect failures.**
- [ ] **Step 3: Implement.** Factor tiled-layer creation through a package-private factory so tests can inject stubs (follow the existing `createTiledLayer` pattern).
- [ ] **Step 4: Run module tests; all pass.**

### Task 4: Texture budgets

**Files:**
- Create: `TextureBudget.java` (package `org.esa.snap.worldwind`)
- Modify: `WWAnalysisToolView.java`, `preferences/WorldWindPreferences.java`, `preferences/WorldWindOptionsPanel.java`
- Test: `TextureBudgetTest.java`

**Interfaces:**
- Produces: `static long autoBytes(int screenWidth, int screenHeight)` = `tiles * 1.4 MB * 4` where `tiles = (ceil(w/512)+1) * (ceil(h/512)+1)`, clamped to `[128 MB, 1024 MB]`; `static void apply(WorldWindowGLCanvas wwd)` sets `TextureTile.getMemoryCache().setCapacity(b)` and `wwd.getGpuResourceCache().setCapacity(b)` (and low-water 80 %), where `b` = preference `snap.worldwind.textureCacheMB` × 2^20 if > 0, else `autoBytes` of the screen device the canvas is on (fallback: default screen). Called once at view initialisation and when the option changes.
- Options panel: "Texture cache (MB, 0 = automatic)" spinner 0..4096.

- [ ] **Step 1: Failing test** `testAutoBytes`: 1920×1080 → tiles 5×4=20 → 20×1.4 MB×4 = 112 MB → clamped to 128 MB; 3840×2160 → 9×6=54 → 302.4 MB (±1 MB); 10000×10000 → 1024 MB. `testPreferenceOverrides` (preference 300 → 300 MB).
- [ ] **Step 2–4: Run fail, implement, run pass.** Confirm the WorldWind 2.2.1 method names (`getGpuResourceCache`, `MemoryCache.setCapacity/setLowWater`) against the jar before writing.

### Task 5: Disk tile cache

**Files:**
- Create: `model/TileDiskCache.java`, `model/ImageInfoKey.java`
- Modify: `model/ProductTileRenderer.java` (consult cache), `layers/ProductImageLayer.java` (create per image), `preferences/WorldWindPreferences.java` + `WorldWindOptionsPanel.java` (enable, default true; cap MB, default 2048; "Clear" button showing size, reuse `TileCache.formatSize`)
- Test: `model/TileDiskCacheTest.java`, `model/ImageInfoKeyTest.java`

**Interfaces:**
- Produces:
  - `ImageInfoKey.of(RasterDataNode[] rasters, ImageInfo info) : String` — stable hex SHA-1 over raster names, palette points (sample, ARGB), `isLogScaled`, `isDiscrete`, `numColors`, no-data colour, histogram matching, RGB channel defs (source expressions, min, max, gamma, alpha). Equal settings → equal key; any change → different key.
  - `TileDiskCache`: `TileDiskCache(Path root, long maxBytes, Executor writer)`; `static String productKey(Product p)` → null if `p.getFileLocation()==null`, `p.isModified()`, or any shown raster is a `VirtualBand` (bypass); else SHA-1 of absolute path + file size + last-modified. `Optional<BufferedImage> read(String productKey, String imageKey, TileId id)` (an "absent" marker file gives `Optional.of(EMPTY)` sentinel → renderer returns null); `void write(String productKey, String imageKey, TileId id, BufferedImage tileOrNull)` asynchronous on `writer`, PNG (`ImageIO`), atomic (temp file + move); `void evictToCap()` (LRU by last-modified; `read` touches the file's mtime) run after every 64 writes and at start; `long size()`; `void clear()`.
  - Root: `SystemUtils.getCacheDir()` (verify it exists in snap-core; else `SystemUtils.getApplicationDataDir()/var/cache`) `/worldwind/product-tiles/<productKey>/<imageKey>/<level>/<row>_<col>.png`.
  - `ProductTileRenderer.render(TileId, …)` reads the disk cache first (counts `diskHit`/`diskMiss`, times DISK_READ) and enqueues a write after rendering; writes for a disposed image are dropped (check a `volatile boolean closed` on the per-image handle before writing).

- [ ] **Step 1: Failing tests** (use `TemporaryFolder`): `testWriteThenReadRoundTrip` (pixel-identical), `testAbsentMarker`, `testEvictsLeastRecentlyUsedToCap`, `testProductKeyBypass` (no file location / modified / virtual band → null), `testWriteAfterCloseIsDropped`, `ImageInfoKeyTest.testKeyChangesWithStretch` and `testKeyStableForClone`.
- [ ] **Step 2–4: Run fail, implement, run pass.**

### Task 6: GPU colour mapping (optional path, off by default)

**Files:**
- Create: `model/RawTileRenderer.java`, `model/RawTile.java`, `model/ShaderColouring.java`
- Create: `layers/GpuColouredTiledLayer.java`, `layers/ColourProgram.java` (GLSL source as Java text blocks)
- Modify: `layers/ProductImageLayer.java` (choose layer type; on colour change with unchanged rasters, update the GPU layer's colouring instead of building a new image), `preferences/WorldWindPreferences.java` + options panel ("Colour product images on the GPU (experimental)", key `snap.worldwind.gpuColouring`, default false)
- Test: `model/ShaderColouringTest.java`, `model/RawTileRendererTest.java`, `layers/GpuColouredTiledLayerTest.java`, `layers/ColourProgramGLTest.java` (skips without GL)

**Interfaces:**
- Consumes: `TileGeometry`, `TileGeometryCache`, `TileId` (Task 2); `ProductImageTiledLayer` render/queue machinery (Tasks 1, 3).
- Produces:
  - `RawTile`: `int bands` (1 or 3), `int width, height`, `float[] values` (band-interleaved, value × validity), `float[] valid` (0/1 per pixel, 1 if all bands valid). `RawTileRenderer(RasterDataNode[] rasters, TileGeometryCache cache)`; `RawTile render(TileId, minLat, maxLat, minLon, maxLon, w, h)` samples each raster's geophysical multi-level image (`getGeophysicalImage()`/`getValidMaskImage()` at the chosen level), nearest neighbour.
  - `ShaderColouring.of(RasterDataNode[] rasters, ImageInfo info)`: for 1 band → `min, max, logScaled, int[] lut` (256 ARGB entries sampled from the palette between min and max, in log space if log-scaled, discrete palettes respected); for RGB → per channel `min, max, gamma`. `int colourOf(float... values)` computes on the CPU exactly what the shader computes (used by tests and as the reference). Must agree with SNAP's own colouring (`ImageManager` path used by `ColoredBandImageMultiLevelSource`) within 2/255 per channel for interior palette values; read SNAP's `ImageManager` to mirror its index and gamma formulas.
  - `ColourProgram`: GLSL 1.20 (compatibility profile) vertex shader using `gl_TextureMatrix[0] * gl_MultiTexCoord0`; fragment: single band → `t = clamp((v/a - min)/(max-min))` (log variant), LUT lookup from a 256×1 texture on unit 2, discard when `a < 0.5`; RGB → per channel stretch + gamma, alpha from validity; multiplies by layer opacity uniform. `static ColourProgram get(GL2 gl)` compiles once per GL context (cache in a `WeakHashMap<GLContext,…>`), returns null on failure (logged once).
  - `GpuColouredTiledLayer extends ProductImageTiledLayer`: tiles become float `TextureData` (single band `GL_LUMINANCE_ALPHA32F_ARB`/`GL_LUMINANCE_ALPHA`/`GL_FLOAT`; RGB `GL_RGBA32F`/`GL_RGBA`/`GL_FLOAT` with alpha = validity); overrides the draw path to bind the program and LUT, set uniforms, call `super.draw(dc)`, then restore GL state (`glUseProgram(0)`, active texture unit 0). `void setColouring(ShaderColouring c)` takes effect on the next frame (redraw requested). `boolean isUsable(DrawContext dc)` checks `GL_ARB_texture_float` and the program; when false, `ProductImageLayer` replaces it by a baked `ProductImageTiledLayer` for that product and stops trying GPU for the session.
- Before coding, read WorldWind 2.2.1's `TiledImageLayer.draw` and `SurfaceTileRenderer`/`GeographicSurfaceTileRenderer` to confirm which texture units and fixed-function state they use, and pick uniforms/units that do not collide. Record the finding in `docs/WorldWind-Review.md` §7e.

- [ ] **Step 1: Failing tests** — `ShaderColouringTest.testLinearGreyMatchesSnap`, `testLogScaledMatchesSnap`, `testRgbGammaMatchesSnap`, `testDiscretePalette`, each comparing `colourOf` with the colour SNAP's `ColoredBandImageMultiLevelSource` produces for a 1-pixel synthetic band (≤ 2/255 per channel). `RawTileRendererTest.testNoDataGivesZeroValidity`, `testValuesAreGeophysical` (scaled band: raw 100, factor 0.5 → 50). `GpuColouredTiledLayerTest.testRecolourDoesNotReRenderTiles` (setColouring → no new render tasks), `testFallsBackToBakedWhenProgramUnavailable` (layer factory with `isUsable` false → `ProductImageLayer` installs a baked layer and later images of any product are baked). `ColourProgramGLTest.testProgramCompilesAndColoursAPixel` (offscreen `GLDrawableFactory.createOffscreenAutoDrawable`, draw one quad with a 1×1 float texture, read back, compare with `colourOf` ±2/255; `Assume` skip if no GL2 profile).
- [ ] **Step 2–4: Run fail, implement, run pass** (the GL test must actually run, not skip, on this Windows machine; report if it skips).

### Task 7: View layout — toolbar, Layers popup, Product Explorer action

**Files:**
- Create: `ProductVisibility.java` (shared model), `ShowInWorldWindAction.java` (Product Explorer context action), `AnalysisToolBar.java`, `LayersPopup.java`, `PopupButton.java` (small helper: toggle-less button showing a `JPopupMenu`/`JPanel` popup below itself)
- Modify: `WWAnalysisToolView.java` (remove `ProductPanel`, `makeControlPanel`, `addLayerPanelLayer` call; add toolbar NORTH), `ExternalDataPanel.java` (split: actions "Add File…", "Add WMS…" reusable; list moves into `LayersPopup`), `MeasurePanel.java` (hosted in a popup), `layers/DefaultProductLayer.java` (picked outline carries its `Product`)
- Delete: `ProductPanel.java` and `ProductPanelTest.java` (port its useful assertions into `LayersPopupTest`)
- Test: `ProductVisibilityTest.java`, `LayersPopupTest.java`, `AnalysisToolBarTest.java`, `ShowInWorldWindActionTest.java`

**Interfaces:**
- Produces:
  - `ProductVisibility` (EDT singleton `ProductVisibility.getInstance()`): `boolean isVisible(Product)` (default true), `void setVisible(Collection<Product>, boolean)`, `void addListener(BiConsumer<Product,Boolean>)`, `removeListener`, forgets products removed from the `ProductManager`.
  - `WWAnalysisToolView` listens and applies `DefaultProductLayer.setProductVisible(uniqueName, v)` (which already propagates to `ProductImageLayer`), or `ProductImageLayer.setProductVisible` for image-only products (as `ProductPanel` did).
  - `ShowInWorldWindAction`: `@ActionReference(path = "Context/Product/Product", position = 57)`, context-aware over `ProductNode` selection (multi-select), popup presenter is a `JCheckBoxMenuItem` "Show in WorldWind Analysis View", selected iff all selected products visible; toggles via `ProductVisibility`.
  - `AnalysisToolBar(WorldWindowGLCanvas wwd, DefaultProductLayer productLayer, ProductImageLayer imageLayer, GlobeCursorSync sync, List<WWLayer> layers)` — floatable false, SNAP icon size; buttons in order: Layers (popup `LayersPopup`), Sync cursor (toggle, initial `sync.isEnabled()`), Measure (popup hosting `MeasurePanel`), Add data (popup menu: Add File…, Add WMS…), Vertical exaggeration (popup slider, wired in Task 9), Fly to selection (Task 8), Screenshot (`gov.nasa.worldwindx.examples.util.ScreenShotAction` or equivalent; saves PNG via file chooser), one button per `WWLayer` other than `DefaultProductLayer` whose `getControlPanel(wwd)` is non-null (label = layer name, popup hosts that panel; button enabled only while the panel `isVisible()` — follow with a `ComponentListener`), Debug overlay toggle (only if preference `snap.worldwind.debugOverlay`).
  - `LayersPopup`: groups "Base maps", "Overlays", "Products", "External data", "Reference" (grouping rule: layers implementing `WWLayer` → Products group header with one row per product (check box bound to `ProductVisibility`) and the products opacity slider (`DefaultProductLayer.setOpacity`); layers added by external data → External data with a remove button; Natural Earth → Reference; WorldWind imagery/WMS base layers → Base maps; everything else → Overlays). Each non-product row: check box (enabled flag) + opacity slider. Hidden names as `LayerPanelLayer.HIDDEN_LAYERS`. Rebuilt when shown and on layer list changes.
  - `DefaultProductLayer`: outline `Path`/`Polygon` renderables carry `AVKey`-style value `"SNAP.Product"` → `WeakReference<Product>`; `static Product productOf(Object picked)`.
  - Globe click on an outline (LEFT_CLICK in the existing select listener) selects that product node in the Product Explorer (find the API in snap-rcp, e.g. `ProductExplorerTopComponent`/`SnapApp.getDefault().getProductExplorer()`; record what was used).

- [ ] **Step 1: Failing tests** — `ProductVisibilityTest.testDefaultVisibleAndListenerFires`, `testForgetsRemovedProducts`. `LayersPopupTest.testGroupsLayers` (fake `LayerList` with a WMS layer, a `DefaultProductLayer` with two products, a Natural Earth layer, an external KML layer → expected group membership and order), `testProductCheckBoxDrivesVisibility`, `testImageOnlyProductListed` (ported from `ProductPanelTest`), `testExternalRemoveButtonRemovesLayer`. `AnalysisToolBarTest.testButtonsInOrder` and `testLayerControlButtonFollowsPanelVisibility` (panel `setVisible(false)` → button disabled). `ShowInWorldWindActionTest.testToggleMultiSelection` (lookup with two product nodes; one hidden → item unselected; action → both visible).
- [ ] **Step 2–4: Run fail, implement, run pass.** Also run the microwave-toolbox `sar-op-analysis-ui` tests that touch WorldWind layers (`Level2ProductLayerRegressionTest`) against the installed snap-worldwind snapshot: `mvn -o -q install -pl snap-worldwind -DskipTests` in snap-desktop, then `mvn -o -q -pl sar-op-analysis-ui test -Dtest=Level2ProductLayerRegressionTest` in `E:\ESA\microwave-toolbox`.

### Task 8: Inspection — any band, pixel values, 2D extent, fly to

**Files:**
- Create: `model/PixelValueReader.java`, `PixelValueStatus.java` (status bar label), `layers/ViewExtentLayer.java` (or extend `ImageViewSyncLayer`; choose the smaller change)
- Modify: `layers/ProductImageLayer.java` (`setSelectedRaster`), `AppPanel.java` (status bar slot), `WWAnalysisToolView.java`, `AnalysisToolBar.java` (fly-to)
- Test: `model/PixelValueReaderTest.java`, `layers/ProductImageLayerTest.java`, `layers/ViewExtentLayerTest.java`, `FlyToTest.java`

**Interfaces:**
- Produces:
  - `ProductImageLayer.setSelectedRaster(RasterDataNode raster)`: if `raster` is a `Band` with a geo-coding that can compute pixel positions, its product is in the layer, and the product does not currently show the image of a still-open `ProductSceneView`, show that band: `ImageInfo` = `raster.getImageInfo()` if non-null, else `raster.getImageInfo(ProgressMonitor.NULL)` computed on the image executor (never on the EDT). An open view of the product keeps precedence (its image is not replaced).
  - `PixelValueReader`: `PixelValueReader(Executor executor)`; `void request(GeoPos pos, RasterDataNode[] rasters, Consumer<List<String>> onResult)` — latest request wins (older ones skipped before reading), reads `raster.getPixelString(x, y)` at the pixel from `ImageViewGeoUtils.toRasterPixel`, formats `"<band name>: <value> <unit>"` (unit omitted if null/empty), result delivered on the EDT; empty list outside the raster; rasters whose product was disposed are skipped silently.
  - Status bar: a `JLabel` added to `AppPanel`'s status bar (method `AppPanel.addStatusComponent(JComponent)`), showing the values of the image shown for the product under the cursor (first product whose image contains the position, in layer order), at most 3 rasters.
  - `ViewExtentLayer` (a `WWLayer`, complementary, registered in `layer.xml` after Pins and Cursor, `showIn3DToolView` true, World View false): outline (`Path`, follow terrain, 2 px, yellow) of the selected `ProductSceneView`'s visible image area, 8 points per edge mapped through the raster geo-coding (points without geo-position skipped), updated on viewport changes debounced 100 ms (Swing `Timer`); cleared when no view is selected. `static List<GeoPos> extentOf(ProductSceneView view, int pointsPerEdge)` is the testable part (takes the view's visible image bounds and raster).
  - Fly to: `static void flyTo(WorldWindow wwd, GeoBounds bounds)` in a new `FlyTo` class: `BasicOrbitView.goTo(centre, elevation)` with elevation fitting the larger span into the field of view (`span_m / (2·tan(fov/2)) · 1.2`, min 2 km). Toolbar "Fly to selection" flies to the selected image view's extent if a view is selected, else to the selected product's bounds; disabled when neither. `static double fitElevation(double spanMetres, double fovDeg)`.

- [ ] **Step 1: Failing tests** — `ProductImageLayerTest.testSelectedBandShownWithoutView`, `testOpenViewTakesPrecedenceOverBandSelection`, `testBandWithoutImageInfoGetsDefaultOffEdt` (assert computed on non-EDT thread). `PixelValueReaderTest.testFormatsValueWithUnit`, `testLatestRequestWins`, `testOutsideRasterGivesEmpty`, `testDisposedProductSkipped`. `ViewExtentLayerTest.testExtentCornersMatchGeoCoding`. `FlyToTest.testFitElevation` (10 km span, 45° fov → 10000/(2·tan 22.5°)·1.2 = 14 485 m ±1; 100 m span → 2000 m).
- [ ] **Step 2–4: Run fail, implement, run pass.**

### Task 9: Terrain — radar-geometry notice, exaggeration, DEM following the view

**Files:**
- Create: `model/TerrainGeometry.java`, `TerrainNotice.java` (notice bar component), `ExaggerationControl.java`
- Modify: `WWAnalysisToolView.java`, `AnalysisToolBar.java`, `LocalDemTerrain.java`
- Test: `model/TerrainGeometryTest.java`, `TerrainNoticeTest.java`, `ExaggerationControlTest.java`, `LocalDemTerrainTest.java`

**Interfaces:**
- Produces:
  - `TerrainGeometry.isRadarGeometry(Product p)`: per Global Constraints (reads `p.getMetadataRoot().getElement("Abstracted_Metadata")`, attribute via `AbstractMetadata.is_terrain_corrected`; missing attribute → false).
  - `TerrainNotice` (JPanel, NORTH under the toolbar, hidden when empty): one line per visible product with `isRadarGeometry` true: `<product name>: Not terrain corrected: positions are off in relief. Run Terrain Correction, or flatten the terrain.` with buttons "Flatten terrain" (sets exaggeration 0 through `ExaggerationControl`) and "×" (dismiss for this product for the session). Updates on product add/remove and visibility changes.
  - `ExaggerationControl`: `ExaggerationControl(SceneController sc, Runnable redraw)`; `void set(double v)` clamps to `[MIN, 10]` where `MIN` is 0 if WorldWind 2.2.1's tessellator accepts 0 (read `BasicSceneController`/`RectangularTessellator` source; else 0.01), `double get()`, `JPanel createPanel()` (slider 0..100 → 0..10 in 0.1 steps, label "Vertical exaggeration 1.0×"). Toolbar button hosts the panel.
  - `LocalDemTerrain`: a second, detail `LocalElevationModel` built for the visible sector when the view rests (`RenderingListener`/view stop, debounced 1000 ms) and the sector spans ≤ `DETAIL_MAX_SPAN_DEG = 2.0`: files intersecting the sector at native resolution up to `DETAIL_MAX_BYTES = 256L<<20` (downsample evenly if over); replaces the previous detail model; takes precedence over the coarse local model and WorldWind's elevations in `LocalFirstElevationModel` (detail first). Loads on the existing `LOADER` thread, cancelled by a newer request. `static List<File> filesFor(Sector s, List<File> files, List<double[]> bounds)` and `static int detailSamples(int nativeSamples, int fileCount)` are the testable parts.

- [ ] **Step 1: Failing tests** — `TerrainGeometryTest.testFlagZeroIsRadar`, `testFlagOneIsNotRadar`, `testNoAbstractedMetadataIsNotRadar`, `testDoesNotCreateAbstractedMetadata`. `TerrainNoticeTest.testShowsOnlyRadarGeometryVisibleProducts`, `testDismissHidesForSession`, `testFlattenSetsZero`. `ExaggerationControlTest.testClampAndSliderMapping` (`set(12)` → 10; slider value 15 → 1.5). `LocalDemTerrainTest.testFilesForSector`, `testDetailSamplesWithinBudget` (4 files of 3601 samples → 3601 each since 4×3601²×4 B = 207 MB ≤ 256 MB; 9 files → < 3601 and total ≤ 256 MB), `testDetailModelTakesPrecedence`.
- [ ] **Step 2–4: Run fail, implement, run pass.**

### Task 10: Documentation, full verification, review

**Files:**
- Modify: `snap-desktop/docs/WorldWind-Review.md` (new §7e "3D view v2 (2026-11-30)": what was built per task, WorldWind source findings from Tasks 3, 4, 6, 9, benchmark before/after, known limits)
- Modify: JavaHelp page of the WorldWind Analysis View if one exists in `snap-worldwind/src/main/javahelp` or `snap-help` (search for "WorldWind Analysis"); describe toolbar, Product Explorer action, notice, options.

- [ ] **Step 1:** Run the full module test suite and the long benchmark (Task 1 Step 5 command) and record after-numbers in §7e.
- [ ] **Step 2:** `mvn -o -q install -pl snap-worldwind -DskipTests` and re-run the microwave-toolbox WorldWind layer tests (Task 7 Step 4 command).
- [ ] **Step 3:** Run the `adversarial-review` skill over the branch diff; fix confirmed findings; re-run tests.
- [ ] **Step 4:** Leave everything uncommitted; write the summary for the user (what passed, what is unverified in a running SNAP GUI, especially Tasks 3, 6, 7 visuals).
