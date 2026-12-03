# SNAP WorldWind — Review, Status and Plan

Date: 2026-10-17. Branch: `worldwind-fixes` (snap-desktop and microwave-toolbox).

## 0. Origin

Request (2026-10-17): review all the WorldWind functionality in SNAP —

1. first determine any serious bugs to fix;
2. next determine if the WorldWind version is up to date. If so, is JOGL up to date, or can it not be
   updated beyond what the WorldWind version allows?
3. next determine how it could be improved, by adding functionality already available in WorldWind or by
   adding much needed new functionality.

The review report below (§1–§3) was first presented in the review session and approved for the bug-fix
part ("yes go ahead"). It is recorded here so that the later parts are not lost. §4 records what has been
done, §5 plans the quick wins of §3, and §6 specifies the three new features chosen for implementation.

---

## 1. Serious bugs to fix (review findings)

None of the WorldWind units was production ready at the time of the review. Every BLOCKER and the main
MAJOR findings were checked against the code.

| # | Severity | Where | Bug |
|---|---|---|---|
| 1 | BLOCKER | `snap-worldwind/.../productlibrary/WorldMapPanelWrapper.java:284,287` | If 3D failed to start (remote desktop, VM, driver change) and the saved view is 3D, `worldMap3DPanel.setFlatEarth()` hits a null panel. The Product Library map never appears, on every start, because the saved setting never resets. |
| 2 | MAJOR | `snap-product-library-ui-v2/.../thread/AbstractRunnable.java:44` | Only catches `Exception`. A JOGL `UnsatisfiedLinkError` or `NoClassDefFoundError` skips the fallback, so even the 2D map never shows. The "3D" menu items also hit a null panel when 3D is unavailable. Nothing listens for OpenGL failures at render time. |
| 3 | BLOCKER | `WWProductManagerListener.java:36-53` | Adding a product ran later on a new thread; removing ran immediately on the caller's thread. Every GPF dialog adds and then removes its target product from a background thread: outlines left on the globe permanently, and a removed or disposed product still selected. |
| 4 | BLOCKER | `ProductPanel.java:116` | Each checkbox constructor called `layer.setEnabled(selected)` on the whole Products layer. Untick the last product and the next selection hides every product. For outline-only products the checkbox did nothing. |
| 5 | MAJOR | `DefaultProductLayer.java:318-322` | Outline computation blocked the UI thread with an unbounded wait, and every product add replayed all products (N²). On failure it marked the UI thread as interrupted. |
| 6 | MAJOR | `DefaultProductLayer.java:486-490` | ENVISAT wave products never got their band-outline list set; selecting, the product panel, opacity and closing crashed on it. |
| 7 | MAJOR | `DefaultProductLayer.java:233-244` | Quicklook area built from two corner pixels with no ordering (mirrored images); products crossing 180° stretched around the globe. |
| 8 | MAJOR | `AppPanel.java:109-143` | The Analysis view made a blocking request to `http://www.nasa.network.com/elev` (not a NASA domain), no timeout, errors ignored, XML parser accepting external entities. |
| 9 | MAJOR | microwave-toolbox `ocn/OWI.java:219,227` | Wind directions averaged as plain numbers (350° and 10° → 180°); arrows pointed to where the wind comes from. |
| 10 | MAJOR | `OWI.java:93-97`, `RVL.java:114-130` | `findBands(...)[0]` before the null check (dead fallback, leaked renderables); RVL no-data trim dropped the last row and column. |
| 11 | MAJOR | `ocn/ColorGradient.java:93,149` | OCN surface sector from two diagonal corners (inverted on one axis); values at or below the colour-scale minimum fully transparent. |
| 12 | MAJOR | Product Library AOI code | 2D selection start not range-checked; 3D selection across 180° ~340° wide; footprints across 180° hit-tested and drawn wrongly; starting a 3D selection twice leaked a listener that swallowed every left-button release. |
| 13 | MAJOR | `WWWorldViewToolView`, `WWAnalysisToolView` | OpenGL and Swing construction off the UI thread; listeners and GL canvas never released when closed. |

Also found: Place Names force-enabled in all three globes while its server (`worldwind22.arc.nasa.gov`)
returns 404; Political Boundaries, the OSM layer and the Analysis view's WMS server list were dead. Blue
Marble, Landsat, elevation and the Bing proxy still respond, with no guarantee from NASA.

snap-worldwind had no tests; the OCN tests only checked that objects were constructed.

## 2. Versions (review findings)

- **WorldWind 2.2.1 is the latest NASA release** (June 2022). SNAP's jar is byte-identical to upstream and was
  built against JOGL 2.4.0-rc. NASA's `develop` branch has untagged fixes from 2023–24 (display-scaling/DPI
  fixes, JOGL 2.5, EGM2008 geoid offsets). The active community fork, **WorldWindEarth v2.3.1** (Nov 2024),
  packages those. It is not on Maven Central, so SNAP would have to build and host it, as it already does
  for 2.2.1.
- **JOGL can move past what WorldWind was built for.** The latest is **2.6.0** (Aug 2025), on Maven Central.
  A check of every JOGL class and method WorldWind 2.2.1 references found nothing missing in 2.6.0 (static
  check; needs smoke tests on Windows, Linux and macOS ARM).
- **The real problems were in `snap-worldwind/pom.xml`:** macOS profiles chosen by the *build* machine's OS;
  the mac-intel profile pulled 2.4.0 natives under 2.5.0 Java jars; the mac-arm profile named Linux natives;
  32-bit Linux natives pinned to 2.3.2; redundant explicit natives; `*-main` artifacts bundling Android and
  ARMv6 natives. Releases worked only because they were built on Windows.

## 3. Improvements (review findings)

**Quick wins using what WorldWind already has:**

1. Clean up the endpoints: delete the `nasa.network.com` call and the dead layers; ship a SNAP layer config
   with live sources.
2. Bundled offline place names and borders, from Natural Earth.
3. A live base map such as EOX Sentinel-2 cloudless (commercial use needs a licence) or NASA GIBS. WorldWind
   has no WMTS client, so this goes through WMS or the existing Mercator tile class.
4. Place the product image by its four corners instead of two, and let non-map-projected products use the
   reprojection path that already exists.
5. A scale bar, grid overlays (lat/lon, UTM, MGRS), a measure tool and a terrain profile.
6. Load KML, shapefile and GeoJSON files onto the globe, and re-enable the WMS browser.
7. Offline and cache settings, and a local or Copernicus DEM as the globe's terrain.
8. Product Library: polygon AOI drawing and footprints that hit-test correctly across 180°.

**New functionality worth building:**

1. **Full-resolution product display (L):** tiles reprojected through each product's geocoding, with colours
   matching SNAP's image view. Turns the globe from a footprint map into an analysis view.
2. **Two-way sync with SNAP image views (M):** cursor, pins and GCPs.
3. **Product vector data on the globe (M).**
4. **Sentinel-1 acquisition geometry (M):** swaths, bursts, orbit ground track and look direction.
5. **Time slider for stacks and InSAR time series (M–L).**
6. **Product Library coverage map (M):** footprints coloured by date or orbit, plus a coverage heatmap.

**Strategy:** WorldWind Java is in maintenance mode (NASA suspended the project in 2019) but works and needs
no browser engine. Do the cleanup and version fixes now. Build new features on a SNAP-side model of tiles,
geometry and time that does not depend on WorldWind, with thin WorldWind adapters on top. SNAP already has
three world-map implementations that such a model could serve, and it keeps a later move to a web globe
(e.g. CesiumJS) possible — not worth doing yet.

---

## 4. Status (2026-10-17)

### Part 1 — bug fixes: done

All 13 findings and the dead endpoints are fixed, with regression tests, after two adversarial review
rounds. Local commits on `worldwind-fixes`, **not pushed**:

| Repo | Commit | Content |
|---|---|---|
| snap-desktop | `54a440f53` | JOGL/GlueGen 2.6.0 and native packaging (§2) |
| snap-desktop | `f167ae7f7` | #1–#8, #12, #13, dead endpoints (nasa.network.com removed, place names added disabled, dead WMS panel removed); first snap-worldwind tests |
| microwave-toolbox | `62ff4cba4` | #9–#11 and the further OCN/ETAD findings of the review rounds |
| microwave-toolbox | `79b629dc3` | OCN band reads moved off the EDT |

Not yet done for part 1: running the fixed views in the SNAP application (only unit tests and the real IW/WV
OCN test products through the layer code), and a third review round on the last fixes.

### Part 2 — versions: partly done

| Item | Status |
|---|---|
| JOGL/GlueGen 2.6.0, one native per platform, profiles removed | **Done** (`54a440f53`) |
| `--add-opens` for JOGL 2.6.0 in the development launcher | **Done** (`54a440f53`) |
| Rendering smoke test on Windows x64 | **Done** |
| Smoke tests on Linux x64/aarch64 and macOS (universal natives) | **Open** — needs those machines |
| Move to WorldWindEarth 2.3.1 (DPI fixes, EGM2008) | **Decided 2026-10-22: stay on NASA 2.2.1 for now.** 2.3.1 is a maintenance release (mainly HiDPI picking/text fixes) and would have to be built and hosted on SNAP's Nexus. Upstream is barely active: NASA's last commit was Apr 2024; WorldWindEarth's was Oct 2025, and its Java 17 / JOGL 2.6 PR (#87) has been unmerged since Oct 2025. No fork is a maintained successor. Revisit if HiDPI picking problems are reported; the best build then would be WorldWindEarth `develop` plus the 8 HiDPI commits of the Unmanned-Software-Solutions fork |

### Part 3 — improvements

Quick wins: planned in §5, not started (items 4 and 8 were partly done as bug fixes: four-corner quicklook
placement, antimeridian footprint hit-testing). New features 1–3: specified in §6, being implemented.
New features 4–6: not started.

---

## 5. Quick-wins plan

Order: cheapest, most visible first; each step is its own commit with tests where testable without OpenGL.
Effort: S = up to a day, M = a few days.

| Step | Quick win | What | How (WorldWind 2.2.1 classes, all verified present) | Effort |
|---|---|---|---|---|
| Q1 | Live base map (#3) | Add NASA GIBS (Blue Marble shaded relief, VIIRS true colour) and EOX Sentinel-2 cloudless as selectable base layers | `WMSTiledImageLayer` built from the GIBS `epsg4326/best` WMS and the EOX WMS (both checked live 2026-10-17); keep Bing as default until licences are settled. EOX s2cloudless 2016 is CC BY 4.0, later years CC BY-NC-SA — commercial users need a licence, so EOX layers are added disabled with the attribution in the layer name | S |
| Q2 | SNAP layer config (#1) | One SNAP-owned layer configuration instead of WorldWind's built-in defaults, so dead NASA endpoints cannot come back | A `config/snap-worldwind-layers.xml` in the module, set via `gov.nasa.worldwind.avkey.LayersConfigurationDocument` before the first `WorldWind.createConfigurationComponent`; lists only live layers | S |
| Q3 | Offline place names and borders (#2) | Country borders and populated places that work offline | Natural Earth (public domain) 1:50m admin-0 boundaries and populated places, bundled as shapefiles (~2 MB), loaded with `ShapefileLayerFactory`; replaces the disabled place-name layer | M |
| Q4 | Map tools (#5) | Scale bar, lat/lon/UTM/MGRS graticules, measure tool, terrain profile | `ScalebarLayer`, `LatLonGraticuleLayer`, `UTMGraticuleLayer`, `MGRSGraticuleLayer` (off by default, toggled in the layer panel), `MeasureTool` with a toolbar toggle in the Analysis view, `TerrainProfileLayer` | M |
| Q5 | External data (#6) | Open KML/KMZ, shapefile and GeoJSON files onto the globe; WMS browser | `KMLRoot` + `KMLController`, `ShapefileLayerFactory`, worldwindx `GeoJSONLoader`; worldwindx `WMSLayersPanel` behind an "Add WMS layer" button, with the server list in preferences (no dead defaults) | M |
| Q6 | Reprojection of non-map-projected quicklooks (#4) | Quicklooks for SAR/swath products | Superseded by feature F1 (§6.1), which displays any geocoded product through its geocoding; the quicklook path stays for map-projected products in the World View | — |
| Q7 | Offline/cache and terrain (#7) | Offline switch, cache location and size; local DEM as terrain | `WorldWind.setOfflineMode`, file-store location in preferences; `LocalElevationModel` fed from a SNAP DEM file (Copernicus 30 m tiles already downloaded by snap-dem), added to the globe's `CompoundElevationModel` | M |
| Q8 | Product Library polygon AOI (#8) | Draw a polygon instead of a rectangle | Extend `Rectangle3DSelection`/`Map2DMouseHandler` with a polygon mode; the search already accepts WKT | M |

Risks: Q1/Q3 add network or bundle-size dependencies (licence check for EOX; bundle size for Natural
Earth); Q4/Q5 widgets need GL rendering, so they are tested in the application, not in unit tests.

---

## 6. Feature specifications

The three features share the existing extension point: `WWLayer` implementations registered in
`layer.xml` and added to the views by `WWLayerRegistry`, fed by `WWBaseToolView` with products, the selected
product and the selected raster. They add one more input: the selected image view
(`ProductSceneView`), passed with a new default method `WWLayer.setSelectedSceneView(ProductSceneView)`.
All WorldWind and Swing access happens on the EDT; product data is read on background threads, as
`DefaultProductLayer` does since `f167ae7f7`.

Following the review's strategy, the geometry work (geocoding to lat/lon, tile resampling, vector data
conversion) lives in WorldWind-independent classes that can be unit tested without OpenGL; the layers are
thin adapters.

### 6.1 F1 — Full-resolution product display

**Goal.** Show the image of a product on the globe at full resolution, placed through the product's own
geocoding (any geocoding: map-projected, tie-point, pixel/swath geocodings of SAR and other L1 products),
with the colours of SNAP's image view.

**Behaviour.**

- New layer "Product Images" (`ProductImageLayer`), shown in the Analysis view (`showIn3DToolView`), not in
  the small World View.
- When an image view is selected, the layer shows that view's image for its product: the view's rasters
  (one band, or three for RGB) with the view's colour settings (`ImageInfo`). Each product keeps the image
  of its last selected view until another view of the same product is selected or the product is closed.
- Changing the colours in the Colour Manipulation tool (the view's `imageInfo` property) refreshes the
  image.
- Detail follows the zoom level: tiles are generated on demand from the image pyramid level that matches the
  tile's resolution, so zooming in shows full-resolution pixels and zooming out stays cheap.
- No-data and areas outside the product are transparent. The layer opacity applies (layer panel).
- While a product shows a full-resolution image, its quicklook (`DefaultProductLayer` surface image) is
  hidden, so the two do not blend.

**Design.**

- `ProductTileRenderer` (WorldWind-independent): given a geographic sector and a tile size in pixels,
  returns an ARGB `BufferedImage` or null if the tile does not touch the product.
  - Inverse geocoding on a coarse grid (one node every 16 tile pixels, 33 × 33 nodes for a 512 tile):
    `GeoCoding.getPixelPos` per node; pixel positions inside a grid cell are bilinearly interpolated when all
    four nodes are valid, and computed exactly per pixel where they are not (swath edges), so edges are not
    cut back to whole cells.
  - Pyramid level: the source pixels per tile pixel are estimated from the node spacing; level =
    floor(log2(ratio)), clamped to the pyramid's levels.
  - Source image: a `ColoredBandImageMultiLevelSource` built from the view's rasters and a copy of its
    `ImageInfo` — the same colouring code as the image view, independent of the view's lifetime. Only the
    bounding rectangle of the needed source pixels at that level is read; nearest-neighbour sampling.
  - Longitude handling: lat/lon of nodes are normalised; a sector crossing the antimeridian is never
    requested because WorldWind tiles never cross it.
  - The renderer is stateless apart from the image source, and thread-safe.
- `ProductImageTiledLayer extends TiledImageLayer` (adapter): a `LevelSet` over the product's bounding sector,
  512-pixel tiles on WorldWind's global tiling (36° level-zero tiles, origin -90/-180), as many levels as the
  product's ground resolution needs plus one. `requestTexture` queues a prioritised task (nearest tiles first);
  the task renders the tile, converts it to `TextureData`, puts the tile into WorldWind's texture-tile memory
  cache, and marks the tile absent if it does not touch the product. Each image gets a unique cache name, so
  a colour change never reuses old tiles.
- Product bounding sector: from the boundary paths already computed for the outline
  (`GeoUtils.createGeoBoundaryPaths`); products crossing the antimeridian get the full longitude range.
- `ProductImageLayer` (`WWLayer`): one `ProductImageTiledLayer` per product, rendered from its own
  `doRender`; listens to the selected view's `imageInfo` property; removes and disposes the image when the
  product is removed or its view's rasters are removed.

**Edge cases.** Products without geocoding, or whose geocoding cannot compute pixel positions
(`canGetPixelPos() == false`), get no image (logged). Multi-size products: the view's raster geocoding and
pyramid are used, not the scene's. Very large products: only visible tiles at the needed level are read.
Rasters disposed while a tile renders: the task fails quietly and the tile is retried on the next frame only
if the image still exists.

**Tests (no OpenGL).** Renderer on synthetic products with a CRS geocoding and with a tie-point (swath-like,
rotated) geocoding: pixel at a known lat/lon has the expected colour; north-up orientation not mirrored;
no-data and outside are transparent; pyramid level chosen for coarse tiles; tiles outside return null; edge
cells computed exactly. Level-set sizing from resolution. Layer: image replaced on view change, removed with
the product, refreshed on `imageInfo` change, quicklook hidden/shown.

**Out of scope.** Elevation-corrected placement (terrain-corrected display would need the DEM in the
inverse geocoding); bilinear resampling of the coloured image; showing images of products that have never
been opened in an image view.

### 6.2 F2 — Two-way sync with SNAP image views: cursor, pins and GCPs

**Goal.** Link the globe and the image views: see on the globe where the cursor is in an image view and
vice versa, and see, select and place pins and GCPs on the globe.

**Behaviour.**

- New layer "Pins and Cursor" (`ImageViewSyncLayer`), in both views.
- **View → globe cursor:** moving the mouse over an image view shows a crosshair marker on the globe at the
  geo-position under the mouse; it disappears when the mouse leaves the view.
- **Globe → view cursor:** moving the mouse over the globe shows a cursor overlay (crosshair) in every open
  image view whose product covers that position; it disappears when the mouse leaves the globe. Controlled by
  a "Sync cursor with image views" toggle in the Analysis view (on by default) — the World View only
  receives the view → globe cursor.
- **Pins and GCPs:** every product's pins (yellow) and GCPs (cyan) are drawn on the globe with their labels,
  and follow additions, removals, moves and renames.
- **Selecting:** clicking a pin or GCP on the globe selects it in the product's open image view.
- **Placing:** in the Analysis view, "Place pin" (right-click menu) adds a pin at the clicked position to the
  selected product, if the position is inside it.
- **Navigating:** double-clicking on the globe centres the selected image view on that position, if the
  product covers it.

**Design.**

- `ImageViewGeoUtils` (WorldWind-independent): level-pixel → geo-position for a view (image-to-model of the
  current level, model-to-image of level 0, raster geocoding — as SNAP's `ImageCursorSynchronizer` does);
  geo → raster pixel with an inside-raster test; placemark → geo-position (from the placemark's geo-position
  or, failing that, its pixel position through the geocoding).
- `ImageViewSyncLayer` (`WWLayer`): one `PointPlacemark` per pin/GCP keyed by `Placemark` identity; a
  `ProductNodeListener` per product on its pin and GCP groups; a `PixelPositionListener` on the selected
  view; the crosshair placemark.
- `GlobeCursorOverlay` (`LayerCanvas.Overlay`): draws the globe cursor in an image view at the geo-position
  converted to view coordinates; the overlays are added to the open `ProductSceneView`s (found through the
  window registry) and removed when the cursor leaves or the view closes.
- Globe mouse events come from the `WorldWindowGLCanvas` mouse listeners and `SelectListener`; positions from
  `getCurrentPosition()`.

**Edge cases.** Products without geocoding: no pins drawn (logged once), cursor ignored. Pins with invalid
geo-positions are skipped. Products crossing the antimeridian: geo-positions normalised. Views of a product
not shown on the globe still get the globe cursor. Listener leaks: all listeners removed on product removal
and view close.

**Tests (no OpenGL).** Geo/pixel conversions with levels; inside-raster test; pin add/remove/move/rename
updates the placemarks; GCPs and pins in different colours; product removal removes the placemarks and
listeners; pin placement adds a pin at the right pixel and rejects outside positions.

**Out of scope.** Syncing the view's zoom with the globe's altitude; drawing pins as editable on the globe
(drag to move).

### 6.3 F3 — Product vector data on the globe

**Goal.** Show the vector data of open products (shapefiles imported into the product, drawn geometries,
WKT, masks defined from vectors, ...) on the globe.

**Behaviour.**

- New layer "Vector Data" (`VectorDataLayer`), in both views.
- Every non-empty vector data node of every product is drawn, except the pin and GCP nodes (shown by F2):
  polygons as filled surface polygons with holes, lines as surface paths, points as placemarks.
- The colours and line widths come from the node's and features' SNAP style (fill colour, fill opacity,
  stroke colour, stroke width), so the globe matches the image view.
- The drawing follows features being added, changed or removed, and nodes being added or removed.
- Hovering a feature in the Analysis view shows the node name and feature id.

**Design.**

- `VectorDataConverter` (WorldWind-independent): converts a `VectorDataNode`'s features to lat/lon rings,
  lines and points. Feature geometries are in the product's model coordinates; they are converted to raster
  pixels with the image-to-model transform of the scene geocoding and then to geo-positions through the
  geocoding, so the conversion is right for map-projected and non-map-projected products alike. Lines and ring
  edges longer than a few pixels are densified so that they follow the geocoding of curved swaths. Also
  parses the style (`DefaultFigureStyle`).
- `VectorDataLayer` (`WWLayer`): converts on a background executor and installs `SurfacePolygon` /
  `SurfacePolyline` / `PointPlacemark` renderables on the EDT; a `ProductNodeListener` per product re-converts
  a changed node; keyed by `VectorDataNode` identity.

**Edge cases.** Products without geocoding: skipped. Features with null or empty geometry: skipped. Invalid
geo-positions (outside the geocoding): the part is split at invalid vertices rather than drawn to 0/0. Very
large nodes: capped at 100 000 vertices per node, with a warning, to keep the globe responsive.
Geometries crossing the antimeridian are passed to the surface shapes, which handle the dateline.

**Tests (no OpenGL).** Conversion for a CRS-geocoded and a tie-point-geocoded product: polygon with hole,
line, point, multi-geometries; densification; invalid vertices split the part; style parsing; layer updates
on feature change, node add/remove, product removal; pins and GCPs not drawn.

**Out of scope.** Editing vector data on the globe; 3D (extruded) vector data.

---

## 7. Implementation notes

### 7a. First implementation (2026-10-17)

Shared:

- **Addition — layer order.** `WWLayerRegistry` kept its descriptors in a `HashMap`, which discards the folder
  order of `layer.xml`, so the drawing order of the layers was arbitrary. It is now a `LinkedHashMap`, and
  `layer.xml` gives positions: Product Images (100) below the outlines (200), Vector Data (300) and Pins and
  Cursor (400) on top.
- **Addition — module dependency.** snap-worldwind now declares `ceres-jai` (image pyramids); without it the
  NetBeans module would not see `MultiLevelSource` at runtime (the build reported "uses classes from transitive
  module").
- WorldWind-independent code is in `org.esa.snap.worldwind.model` (`ProductTileRenderer`, `GeoBounds`,
  `ImageViewGeoUtils`, `VectorDataConverter`), as §6 intended.

F1 — full-resolution display:

- **Clarification — resolution.** The ground resolution that sizes the pyramid is measured as a great-circle
  arc, not in degrees of longitude (0.01° of longitude at 50.5° N is 0.0064° of arc); caught by
  `ProductTileRendererTest.testGeoBounds` failing against the first, longitude-based expectation.
- **Addition — opacity.** The Analysis view gives the Product Images layer opacity 1.0 (the product layer keeps
  0.8 for outlines and quicklooks); the layer panel can still change it.
- **Note — magnification.** The pyramid has one level finer than the product's pixels; zooming in further
  magnifies that level with WorldWind's linear texture filtering, so pixel edges are slightly soft rather than
  the nearest-neighbour blocks of SNAP's image view.
- **Verified on a real globe** (JOGL 2.6.0, Windows x64): a map-projected product north-up with its palette
  and a 30°-rotated tie-point swath placed through its geo-coding, both aligned with their outlines; a zoomed
  view at 15 km shows the expected pixel corner at the expected lat/lon.

F2 — sync with image views:

- **Deviation — centring the image view.** §6.2 specified a double-click on the globe. WorldWind's view input
  handler uses mouse clicks for navigation, so centring is instead an item of the globe's context menu
  ("Centre Image View Here"), next to "Place Pin Here". Both items are disabled when the position is outside the
  selected product / image view.
- **Addition — round-trip check.** A geo-position is only accepted as inside a raster if the pixel found for it
  maps back to the position (within a degree), because tie-point geo-codings extrapolate pixel positions far
  outside the swath.

F3 — vector data:

- **Addition — CRS.** Features whose CRS differs from the scene's model CRS are first transformed to the model
  CRS with GeoTools.
- Hover info is a screen annotation next to the mouse, shown on rollover in the Analysis view.

### 7b. Quick wins (2026-10-19)

Q2 — SNAP layer configuration:

- **Correction — configuration key.** §5 named a `gov.nasa.worldwind.avkey.LayersConfigurationDocument` key; WorldWind
  2.2.1 has no such key (`BasicModel` reads only `LayerClassNames` or the `./LayerList` element of the global
  configuration). Instead the views build their model as `new BasicModel(globe, LayerConfiguration.createLayers())`
  from `org/esa/snap/worldwind/config/snap-worldwind-layers.xml`; WorldWind's global configuration is untouched.
- **Endpoints checked 2026-10-19** with GetMap requests: worldwind25 (Blue Marble, i-cubed Landsat, Earth at Night),
  worldwind27 (Bing) and worldwind26 (elevations) answer; worldwind22 (boundaries, place names), worldwind20 (OSM) and
  the USGS NAIP server do not, and are not configured. A test fails if one of the dead hosts comes back.
- **Addition — no capabilities downloads.** All layers set `RetrievePropertiesFromService` to false with their level
  sets in the file.
- **Addition — layer order.** SNAP's layers used to be inserted before the NASA place name layer, which no longer
  exists; they are now inserted below the overlays (world map, scale bar, compass, layer panel, place names), marked
  with `LayerConfiguration.OVERLAY`.

Q1 — live base maps:

- Added, all disabled by default (Bing stays the default): NASA GIBS Blue Marble Shaded Relief + Bathymetry, NASA
  GIBS VIIRS true colour, EOX Sentinel-2 cloudless 2016 (CC BY 4.0) and **2025** (CC BY-NC-SA 4.0; §5 did not name a
  year, 2025 is the latest EOX publishes). The licence is part of each EOX layer name. Verified on a globe: VIIRS over
  Europe, EOX at 5 km scale in the Alps, GIBS relief over the Himalaya.
- **Addition — daily imagery.** The VIIRS layer shows the last complete UTC day (`TIME` parameter in the GetMap URL,
  date in the layer name and cache name), because the current day is still being filled in and a fixed cache name
  would keep showing the first day ever downloaded.

Q3 — offline borders and place names:

- Natural Earth 1:50m boundary lines (v5.1.0, shapefile with the attribute table cut to `FEATURECLA`, 360 KB) and
  populated places (v5.1.2, 1251 places as tab-separated text, 51 KB) under `org/esa/snap/worldwind/naturalearth`,
  with a README giving the sources. Both layers are on by default, as overlays, in all three globes.
- **Deviation — place names are not a shapefile layer.** `ShapefileLayerFactory` turns points into placemarks without
  any choice by zoom level, so the places are a small text file and `NaturalEarthPlaceNameLayer` labels them with
  WorldWind's `GeographicTextRenderer` (overlap culling by priority: capitals, then population). A place is labelled
  below the eye altitude 10⁸ m / 2^`min_zoom`, from Natural Earth's recommended web-map zoom. The selection is in
  the WorldWind-independent `model.PlaceNames`.
- **Addition — disputed lines distinguished.** Boundaries whose feature class is not "International boundary"
  (disputed, line of control, indefinite) are drawn in orange instead of the pale yellow of recognised boundaries.
  *Correction (review, 2026-10-19):* this note first said "dashed"; the stipple pattern was set but WorldWind's
  `ShapefilePolylines` honours only colour and width (no stipple, no opacity), so the lines were drawn as recognised
  boundaries. Checked on a globe over Kashmir.
- `FixingPlaceNameLayer` (renamed one sea in the dead NASA layer, SNAP-1476) is removed with that layer; Natural
  Earth's populated places contain no sea names.

Q4 — map tools:

- Scale bar: already in the layer list, now shown in the layer panel so it can be switched off. Lat/lon, UTM and
  MGRS grids are in the layer configuration, off by default, drawn as overlays.
- **Deviation — measure tool in the side panel, not a toolbar.** The Analysis view has no toolbar; a "Measure" box
  under the product list holds the shape (line, path, polygon, circle), Measure/Clear buttons, the result (length,
  or area and perimeter) and a "Terrain profile" switch.
- **Addition — profile along the measured line.** The terrain profile follows the measured line or path once it has
  two points, and the cursor otherwise. The graph is placed bottom right, above the scale bar, because the layer list
  occupies the bottom left.
- Verified on a globe from the GL framebuffer: UTM grid with labels, a measured line across the Alps and its profile
  (926–2447 m). Desktop screen captures of the test window came out blank while it was covered on the screen, so
  the smoke test reads the framebuffer instead.

Q5 — external data:

- "External Data" box in the Analysis view: **Add File...** reads KML/KMZ (`KMLRoot` + `KMLController`), shapefiles
  (`ShapefileLayerFactory`, waited for so that errors are reported) and GeoJSON (worldwindx `GeoJSONLoader`) off the
  EDT into a layer named after the file; **Remove** takes added layers off the globe. Reading is in
  `layers.DataFileLayers`, tested on real KML, GeoJSON and shapefile files and on broken ones.
- **Addition — GeoJSON errors.** `GeoJSONLoader` returns an empty layer for JSON that is not GeoJSON; that is
  reported as an error instead of adding an invisible layer.
- **Add WMS...** opens WorldWind's `WMSLayersPanel` per server, in a subclass: the original inserts layers before
  the place name layer, which no longer exists, i.e. at the bottom under the base maps. Servers come from the
  preferences (Options > General > World View), default GIBS and EOX; a server typed into the dialog is added.
- **Fix — layer panel.** WorldWind's `LayerManagerLayer` refreshed its list only on mouse-over, so layers added by
  code (products, data files, WMS layers) were missing from it; `LayerPanelLayer` now refreshes on every change of
  the layer list.
- Verified on a globe: a KML polygon, a GeoJSON line and the EOX hydrography WMS layer, all listed in the layer
  panel and drawn above the base maps.

Q7 — offline, cache and terrain:

- Options > General > World View: **Work offline** (`WorldWind.setOfflineMode`, applied at start-up and on change);
  **tile cache folder** (WorldWind's `gov.nasa.worldwind.platform.alluser.store` system property, set by
  `WWActivator` before WorldWind creates its file store, so a change needs a restart); **local DEM terrain** (folder,
  default SNAP's `auxdata/dem`).
- **Deviation — cache size.** WorldWind has no size limit for its tile cache, so instead of a size setting the
  panel shows the cache's location and size with a **Clear Cache** button (asks first; refuses any folder not named
  `WorldWindData`).
- **Deviation — terrain is read with SNAP, not `LocalElevationModel.addElevations(File)`.** WorldWind's own GeoTIFF
  reader does not decode the DEFLATE-compressed Copernicus tiles. The DEM GeoTIFFs of the folder (up to 64) are read
  with SNAP's readers in the background, sampled to at most 1024 × 1024 (about 100 m for a 1° 30 m tile), and added
  as one `LocalElevationModel` to the globes' `CompoundElevationModel`, so WorldWind's elevations remain elsewhere.
  Only regular lat/lon grids are used (`CrsGeoCoding` on a geographic CRS without rotation; tie-point geo-codings
  report a geographic CRS too and are rejected). The grid model is the WorldWind-independent `model.DemGrid`.
- **Addition — Copernicus COG tiles.** SNAP's GeoTIFF reader plug-in declines these tiles in its qualification
  (`ProductIO.readProduct` returns null) although it reads them, as SNAP's DEM module does; the terrain loader falls
  back to the GeoTIFF reader directly.
- Checked headless on the real Copernicus 90 m tile N49 E010: heights 408 m at Ansbach (map 409 m) and 680 m at the
  Hesselberg (summit 689 m, smoothed by the ~100 m sampling); about 2 s per tile after start-up, mostly DEFLATE
  decoding.
- **Fix found on the globe (2026-10-19) — local DEMs take precedence.** Added to the globe's own
  `CompoundElevationModel`, the local DEM was never used: WorldWind sorts the models by resolution and the finest
  wins, and WorldWind's 30 m elevations are finer than the ~100 m sampling (the globe still showed 568 m at the
  Hesselberg). The globe's elevations are now wrapped in a compound model that always sorts local DEMs last, so they
  win where they have data and WorldWind's elevations fill in elsewhere; removing the terrain restores the original
  model. Checked on a globe: heights inside the Copernicus tile equal the tile's, outside them WorldWind's, with ~3 m
  difference across the tile edge.

Q8 — Product Library polygon AOI:

- **Correction — the search does not accept WKT.** §5 assumed it did; the area of interest is a `Rectangle2D` all the
  way down: the remote query (`RemoteRepositoriesManager`, TAO polygon of the four corners) and the local database
  (`DataAccess` → `GeometryUtils.buildPolygon`) both build the polygon from the rectangle. Q8 therefore also changes
  snap-engine (branch `worldwind-fixes` there).
- **Design — `PolygonArea extends Rectangle2D.Double`** (snap-remote-products-repository, geometry package): the
  polygon's vertices, and as a rectangle its bounding box. The parameter type stays `Rectangle2D`, so the product
  library UI needed no change; `GeometryUtils.buildPolygon`/`buildPath` and the remote query use the vertices, and
  any code that only knows rectangles searches the bounding box, which contains the polygon.
- Drawing: right-click menu "Start polygon selection (double-click to close)" on the 2D map and the 3D globe; each
  click adds a vertex, the outline follows the mouse, a double click closes it. Drawing clicks are consumed so that
  they do not also select footprints. Fewer than three vertices or collinear vertices do not close the polygon.
- Tests: polygon area, database WKT and remote query polygon (snap-engine), 2D and 3D drawing with simulated mouse
  events (snap-worldwind). Checked on screen (2026-10-19) with mouse events dispatched to the Product Library's own
  globe and map panels: a 4-vertex polygon drawn on the globe over the Alps, handed over to the 2D map in the same
  place, and a new polygon drawn on the 2D map. Polygons crossing the antimeridian are not supported.

### 7c. Review fixes (2026-10-19)

An adversarial review (five reviewers over F1–F3 and Q1–Q8) found the problems below; each was checked in the code
before fixing.

Q7 — local DEM terrain:

- The globes are redrawn when the terrain arrives (before, it appeared only at the next interaction).
- A reload interrupts a load still running for the previous settings; the loader stops between files.
- A folder already read is not read again for every new view, also when it gave no terrain.
- The 64-file cap counts usable DEMs, not every GeoTIFF found; files the GeoTIFF fallback fails on have their reader
  closed (Windows file locks); heights are kept in heap buffers instead of direct memory.
- Grids: east-to-west grids are flipped; the no-data value is compared as a float (a value such as 0.1 was missed);
  grids without any data are not used.
- Options: the default DEM folder and WMS server list are no longer written into the preferences on save, so later
  defaults reach the user; an unusable tile cache folder makes the options invalid instead of WorldWind silently
  using another folder.
- New tests: the tessellation path (`getElevations`) uses the local DEM, interrupted and unusable loads.

Q8 — polygon area of interest:

- `PolygonArea` (snap-engine): bounds can no longer drift from the vertices — `setRect(Rectangle2D)` throws as the
  other setters do, and the getters (`getX/Y/Width/Height`, `isEmpty`, `getBounds2D`, `outcode`, intersections)
  read private bounds, not the public fields of `Rectangle2D.Double`. Vertices must be finite and the edges must not
  cross (a bow tie is invalid for `ST_Intersects` and for remote queries).
- Drawing: a closed polygon whose edges cross is refused with a message and drawing continues. On the 3D globe a
  polygon with an edge across the antimeridian is refused the same way: it is stored in plain longitudes and would
  otherwise search the rest of the world.
- **Documented — bounding-box searches.** Some remote sources search only the polygon's bounding box: the USGS source
  uses the bounds of the query polygon, and TAO's default polygon converter sends the bounds of polygons with 200 or
  more points (found in the TAO 1.5.3 jars). The bounding box contains the polygon, so no product is missed; more
  products than drawn may be found. Stated in the `PolygonArea` javadoc.
- Known, not changed: `Rectangle2D.equals(polygonArea)` compares bounds only (the JDK's method), so the equality is
  not symmetric; no code compares areas of interest.

F1 — full-resolution display:

- **Cost of tiles outside the product.** A cell of the inverse-geocoding grid whose nodes fall outside the
  geo-coding was inverted pixel by pixel; a 512 tile wholly outside a swath cost 262 144 inversions (most tiles of a
  product crossing the antimeridian, whose bounds are the whole longitude range), and came back when WorldWind
  forgot the absent tile. The renderer now builds the product's outline once (`model.Footprint`, 400 boundary points,
  longitudes unwrapped across the antimeridian) and skips tiles and cells that cannot touch it, with a margin for the
  curvature between boundary points. Outlines around a pole or with invalid boundary positions give no footprint,
  and every pixel is tested as before. Test: a tile outside a swath now costs no pixel inversion.
- **Own render threads.** Product tiles were rendered on WorldWind's shared task service (4 threads, also loading
  base maps and elevations). They now run on their own low-priority pool (up to 4 threads), nearest tiles first, at
  most 64 queued; a tile requested again while queued is not rendered twice.
- **Failures visible.** The first render failure of an image is logged as a WARNING, further ones at FINE.
- **Quicklook and layer state.** The quicklook is only hidden while the "Product Images" layer is on: switching
  the layer off shows the quicklooks again, and an image built while the layer is off does not hide it.
- **Tests for the tile adapter** (`ProductImageTiledLayerTest`, without OpenGL): rendered, empty, failing and
  disposed tiles, failure after disposal, duplicate requests. The level-count test now checks the exact count.

F2 — image view sync:

- **OCN and ETAD products.** The view gave a product either the layers intended for it or the suitable ones, so
  Sentinel-1 OCN and ETAD products (which have their own intended layers in microwave-toolbox) got no pins, cursor,
  vector data or full-resolution image. Layers that show something of every product now say so
  (`WWLayer.isComplementary`) and are added to the intended layers; the default outline layer is still replaced.
- **Round-trip test.** The check that rejects positions an extrapolating geo-coding maps into the raster is now
  tested with a geo-coding that returns an in-raster pixel for a far-away position (before, only the bounds check was
  exercised).

F3 — vector data:

- **Vertex limit inside features.** The 100 000-vertex limit was checked only between features, so one huge feature
  (a coastline, an imported polygon) was converted in full; it now stops in the middle of a feature. The
  densification of one edge is limited to 256 intermediate points (an edge across a huge raster gave thousands).
- **No silent misplacement.** When no transformation from the features' CRS to the product's exists, the node was
  drawn with untransformed coordinates (e.g. degrees read as pixels); it is now not shown, with a warning. A feature
  that fails to transform is logged as a warning (further ones at FINE).
- **Bursts of feature events.** Every added feature fires an event, and each event converted the whole node again
  (quadratic for an import). The conversion is now submitted only after the EDT has handled the pending events, and
  a conversion already superseded when it starts is skipped: 200 features added one by one convert the node at most
  three times (test).
- New tests: the limit inside one feature, bounded densification, features in another CRS (World Mercator) placed
  through the transformation, features in a CRS that cannot be transformed.
- Test fix: `WWProductManagerListenerTest` assumed the worker thread would add and remove the product before the EDT
  handled the add, which failed about one run in three; the EDT is now held until both events are queued.

Q5 — WMS browser:

- WorldWind's `WMSLayersPanel` only prints a connection failure to the console and keeps showing its progress bar,
  and the server was saved to the preferences before it had answered. The dialog now waits for the panel's loading
  thread: a server without layers (unreachable, mistyped, not WMS) is reported and its tab removed, and a server is
  saved only after it answered with layers. Connecting to a server already open selects its tab. Tested against a
  closed local port; checked against EOX.

### 7d. Review round 2 fixes (2026-11-07)

A second adversarial review (five reviewers) found the blockers and majors below; each was checked in the code
before fixing. `master` (SNAP-4263 faster startup) was merged first: the World View model is now prepared in the
background, and as `WWActivator` is deferred, the WorldWind preferences (cache folder, offline mode) are also applied
before each globe's layers are created.

Q5 — WMS browser and external data:

- WorldWind's own Cancel button removes a server's panel from the tabs; the dialog kept it and threw on the next
  connect to that server. A cancelled server is now forgotten, neither reported nor saved.
- A server whose capabilities fail midway (layers read, list never shown) is reported, not saved with a spinner.
- The external data list and the WMS check boxes follow each other; WMS layers are not disposed when removed from
  the list, as their check box adds the same layer again.

Q7 — local DEM terrain:

- Loads run one at a time; an Error no longer blocks all later loads.
- All usable files share 128 MB (1024 to 256 samples per file); of more than 512 files those nearest the view are
  used. (Round 5: a thirty-second of the heap if less, `LocalDemTerrain.coarseBudget`, and the file limit with it.) **Known:** the choice is made at load time; it does not follow the view afterwards.
- A folder giving no terrain is reported once (with "do not show again"); the options refuse a missing DEM folder.
- Grids in 0..360 longitudes are moved to -180..180; grids across the antimeridian are skipped.
- Real GeoTIFFs are read in the tests (snap-geotiff as test dependency).

Q8 — polygon area of interest:

- Remote query polygons go clockwise, like the rectangle; a polygon drawn counter-clockwise is reversed (TAO's FedEO
  converter only reverses the order it gets).
- On the globe the polygon is drawn with straight longitude/latitude edges, as searched, not great circles; edges
  of a 2D-map polygon spanning more than 180° are drawn the long way round, as searched.

F1 — full-resolution display:

- Any Throwable while rendering a tile marks it absent (an OutOfMemoryError made it render again in every frame).
- A queued tile not requested by the last frame drawn is dropped, so renders for an old view do not hold up the
  new one; queue priorities are fixed per task.

F3 — vector data:

- A polygon cut off at the vertex limit is left out instead of drawn as a different shape.
- A product's vector data share 300 000 vertices; points are limited to 10 000 per node and share their attributes.
- Tests for the conversion skipped when superseded before it starts and the result discarded when superseded before
  it is installed.

### 7e. 3D view v2 (2026-11-30)

Spec: full-resolution imagery in SNAP's 3D view, v2. Branch SNAP-4380-worldwind-3d, nine tasks, all uncommitted.

| Task | Built |
|---|---|
| 1 | `TileStats` instrumentation, `TileStatsLayer` debug overlay, tile benchmark |
| 2 | `TileGeometry` / `TileGeometryCache`: tile geometry cached apart from colour (one budget for all products since round 3), `TileId` |
| 3 | Overview tiles kept for the life of an image, ancestor fallback, `isViewComplete` and 5 s overlap on image replacement |
| 4 | `TextureBudget`: texture cache preference (0 = automatic from the largest screen) applied to the `TextureTile` cache and each canvas's GPU cache |
| 5 | `TileDiskCache` / `ImageInfoKey`: rendered tiles as PNG on disk, per product file and colour settings, LRU cap |
| 6 | `GpuColouredTiledLayer`: colouring on the GPU, experimental, off by default |
| 7 | New layout: `AnalysisToolBar`, `LayersPopup`, `ProductVisibility`, Product Explorer action "Show in WorldWind Analysis View"; the side panel (`ProductPanel`) is gone |
| 8 | Inspection: any selected band shown without an image view, pixel values in the status bar (`PixelValueReader`, `PixelValueStatus`), `ViewExtentLayer`, `FlyTo` |
| 9 | Terrain: "Not terrain corrected" notice, vertical exaggeration slider, detail DEM at rest |

#### Task 1 - instrumentation

`TileStats` (counters and mean stage times: geocode, read, colour, upload, disk read/write), logged at FINE at most every
10 s while tiles render, and the `TileStatsLayer` debug overlay (preference `snap.worldwind.debugOverlay`, no options
page entry; the toolbar then shows a Debug overlay toggle).

#### Task 2 - cached tile geometry

`TileGeometry` holds the node grids and per-cell kind (interpolated, exact, outside) of a tile, independent of colour,
so a colour change does not geocode again. `TileGeometryCache` is a size-bounded LRU kept per product by
`ProductImageLayer` (replaced when the geo-coding instance or raster size changes, cleared when the product is
removed). The ungridded `render(minLat, ...)` path used by the benchmark stays uncached.

#### Task 4 - texture budgets

`TextureBudget.apply(canvas)` sets capacity and low water (80 %) of `TextureTile.getMemoryCache()` and
`wwd.getGpuResourceCache()`. The tile cache is JVM-global, so the automatic size uses the largest screen. Both views
call `apply`; a changed option is applied to every registered canvas.

#### Task 5 - disk tile cache

Tiles are PNG files below `SystemUtils.getCacheDir()/worldwind/product-tiles`, keyed by a SHA-1 of the product file
(path, size, modification time) and of the colour settings (`ImageInfoKey`); an absent tile is a `.none` marker.
Writes go through one low-priority daemon thread with a bounded queue (a dropped write is just rendered again); a
binding is closed on every disposal path so stale writes are dropped. Products that are modified, have no file or show a
virtual band bypass the cache. Preferences `snap.worldwind.diskCache` (default on), `snap.worldwind.diskCacheMB`
(default 2048).

#### Task 7 - layout

The toolbar (Layers, Sync cursor, Measure, Add data, Vertical exaggeration, Fly to selection, Screenshot, one button per
layer with its own panel, Debug overlay) replaces the left panel. The Layers popup groups Base maps, Overlays,
Products, External data and Reference. `ProductVisibility` (hidden products only, EDT) is shared by the popup, the
Product Explorer check item and the globe; a click on a product outline selects the product in the Product Explorer.

#### Task 8 - inspection

`ProductImageLayer.setSelectedRaster` shows any selected geo-coded band (colours from its `ImageInfo`, computed off the
EDT if missing) unless an open image view of that product has the latest request. `PixelValueReader` reads up to three
bands under the pointer on its own thread, latest request wins, at most one queued task. `ViewExtentLayer` ("Image View
Extent", yellow 2 px follow-terrain path, 8 points per edge, debounced at 100 ms) is a new layer rather than part of
`ImageViewSyncLayer`. `FlyTo` uses `View.goTo` at an eye elevation of `max(2000 m, span / (2 tan(fov/2)) x 1.2)`.

#### Baseline

Instrumentation added: `TileStats` (counters and mean stage times: geocode, read, colour, upload, disk), logged at FINE
at most every 10 s while tiles render, and a `TileStatsLayer` debug overlay (preference `snap.worldwind.debugOverlay`).

Benchmark `ProductTileRendererBenchmarkTest.testReferenceProducts` (long test, `-Denable.long.tests=true
-Dtests.data.dir=E:/TestData`): 4x4 overview tiles (512 px across) plus 16 native-resolution 512 px tiles at the
product centre, on two synthetic products with cheaply computed pixels (`X*0.1 + Y*0.05`, about 10 m per pixel).
Mean time per tile, renderer only (no OpenGL, no texture upload), 32 tiles per product:

| Product | geocode | read | colour | wall (32 tiles) |
|---|---|---|---|---|
| map, 10980 x 10980, WGS84 CRS geo-coding | 5.3 ms | 57.5 ms | 10.7 ms | 3.2 s |
| swath, 25000 x 16000, rotated 25 deg tie-point geo-coding | 17.0 ms | 58.6 ms | 6.8 ms | 3.0 s |

**After Tasks 1-9** (same command, `-DargLine=-Xmx2g`, 2026-12-01):

| Product | geocode | read | colour | wall (32 tiles) |
|---|---|---|---|---|
| map, 10980 x 10980 | 1.1 ms (was 5.3) | 36.5 ms (was 57.5) | 7.0 ms (was 10.7) | 1.9 s (was 3.2) |
| swath, 25000 x 16000 | 10.1 ms (was 17.0) | 59.2 ms (was 58.6) | 8.0 ms (was 6.8) | 2.9 s (was 3.0) |

The benchmark calls the uncached `render` path, so the gain is not from the geometry cache; per-tile means at this
size vary run to run by tens of percent and the swath is unchanged within noise. The numbers show no regression. The
real gains of Tasks 2, 3 and 5 (a colour change that does not geocode again, overview tiles, disk hits) are cache
effects that this benchmark does not exercise.

The pixel read (the coloured image pyramid) dominates, then the geo-coding of the swath. The real reference files
(OPERA RTC VV, AWS S1A IW GRDH, S2A L1C) are not readable on the module test classpath and are skipped.

#### Task 3 — WorldWind tile traversal

Read from the WorldWind 2.2.1 bytecode (`javap -c -p` on `worldwind-2.2.1.jar`; no sources jar in the local
repository). What the product image layer relies on:

- **Tile selection.** `TiledImageLayer.draw` calls `assembleTiles`, which walks the level 0 tiles in view
  (`isTileVisible`) through `addTileOrDescendants`. A tile meeting `meetsRenderCriteria` (final level, or
  `needToSplit` false) goes to `addTile`; otherwise its children (`TextureTile.createSubTiles`, which reuses tiles found
  in `TextureTile.getMemoryCache()`) that intersect the layer's sector are visited.
- **Ancestor fallback.** On the way down, `addTileOrDescendants` makes a tile the `currentResourceTile` if
  `isTextureInMemory` is true, or if it is a level 0 tile even without texture. `addTile` adds a tile with its own
  texture; otherwise it requests it (`requestTexture`, unless `levels.isResourceAbsent`) and, if
  `currentResourceTile.isTextureInMemory`, draws it with that ancestor as `setFallbackTile`. Without such an ancestor
  the tile is not drawn at all. Only ancestors are used: a loaded finer tile never stands in for a coarser one.
- **Texture residency.** `TextureTile.isTextureInMemory` is true while the tile holds `TextureData` or the
  `GpuResourceCache` has a texture under its `TileKey`. `setTexture` (called on first bind by `initializeTexture`)
  clears the `TextureData`, so after the first draw a tile is "in memory" only as long as the GPU cache keeps its
  texture. Keeping a strong reference to a `TextureTile` therefore does not keep its texture.
- **Empty levels.** `LevelSet` names the first `NUM_EMPTY_LEVELS` levels empty (`Level.isEmpty`), and
  `LevelSet.isResourceAbsent(tile)` is true for every tile of an empty level, so `addTile` never requests them. The empty
  `else if (!tile.getLevel().isEmpty())` branch of `addTileOrDescendants` does nothing. Zoomed out so far that an empty
  level meets the render criteria, a product draws nothing (its only ancestors are empty level tiles and level 0
  tiles without texture). Hence the cap: `GeoBounds.emptyLevels` counts only the levels at which the product spans
  fewer than 4 tile pixels, not 16 as first intended, and never more than the overview level.
- **`setRetainLevelZeroTiles`.** `TiledImageLayer` stores `retainLevelZeroTiles` (and `BasicTiledImageLayer` reads the
  config key) but nothing on the draw path reads it; it keeps no ancestor in memory. `forceLevelZeroLoads` would call
  `forceTextureLoad` on the EDT, which this layer cannot do (rendering is slow), so both stay false.
- **Overview.** `ProductImageTiledLayer.warmOverview` queues the tiles at `GeoBounds.overviewLevel` (the finest level
  with at most 16 tiles on the product) ahead of all others, past the queue limit and never dropped as stale. It
  keeps them for the life of the layer; before each frame, `render` puts an evicted one back into
  `TextureTile.getMemoryCache()` (so `createSubTiles` finds it with its texture data) and renders again one whose GPU
  texture was evicted. A product spanning more than 16 level 0 tiles (most longitudes) gets no overview. An overview
  tile that later renders without data or fails is marked absent and not rendered again. The retained overview costs
  up to 16 tiles x ~1.4 MB of texture data per product image, held on the heap until the tiles are first drawn. While
  a replaced image is drawn under its successor (at most 5 s), at an opacity below 1 the two blend twice, which is
  cosmetic.
- **`isViewComplete` hook.** `addTile` is the narrowest protected hook that sees every tile selected for a frame,
  with or without texture; `assembleTiles` brackets a frame. The layer counts selected tiles that are neither
  `isTextureInMemory` nor `isResourceAbsent` (no data, or an empty level), and the view is complete when a frame had
  none. `ProductImageLayer.doRender` checks it after drawing the new image and disposes the image it replaced (drawn
  underneath, asking for no tiles) when it is true, or after `OVERLAP_MAX_MS` = 5 s (a Swing `Timer`) for an image out
  of view or hidden, which draws no frames.
- **Render order.** The render queue orders overview tiles first, then by level (coarse first), then by distance from
  the eye, so a view fills in from coarse to fine.

#### Task 6 — GPU colour mapping (experimental, off by default)

Preference `snap.worldwind.gpuColouring` ("Colour product images on the GPU (experimental)", default off). With it
on, `ProductImageLayer` builds a `GpuColouredTiledLayer` instead of the baked layer for colour settings
`ShaderColouring.isSupported` accepts (one band or RGB; no histogram matching, uncertainty visualisation, index
coding or visible no-data colour). Its tiles hold geophysical values as float textures (`RawTileRenderer`, sharing
the product's `TileGeometryCache`, nearest neighbour from the pyramid level the tile needs; never written to the disk
cache), and `ColourProgram` colours them while drawn. A colour change with the same rasters only replaces the
layer's `ShaderColouring` (new uniforms and palette texture in the next frame): no tile is rendered again and no
previous layer is kept underneath. Other rasters build a new layer as before.

Read from the WorldWind 2.2.1 bytecode (`javap -c -p` on `TiledImageLayer`, `SurfaceTileRenderer`, `TextureTile`):

- **`TiledImageLayer.draw`.** After `assembleTiles` it pushes `GL_COLOR_BUFFER_BIT | GL_CURRENT_BIT |
  GL_POLYGON_BIT` (transparent textures or opacity below 1, always the case here) and calls `setBlendingFunction`:
  `glColor4d(opacity, opacity, opacity, opacity)`, blending on, `glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)`, i.e.
  pre-multiplied colour. Then polygon mode fill, back-face culling, and `dc.getGeographicSurfaceTileRenderer()
  .renderTiles(dc, tiles)`.
- **`SurfaceTileRenderer.renderTiles`.** Pushes `GL_ENABLE_BIT | GL_TRANSFORM_BIT | GL_DEPTH_BUFFER_BIT |
  GL_COLOR_BUFFER_BIT | GL_CURRENT_BIT` (no `GL_TEXTURE_BIT`: texture bindings and the program are not restored),
  depth test `GL_LEQUAL`, alpha test `GL_GREATER 0.01`. **Unit 0**: the tile texture (`SurfaceTile.bind`), texture
  matrix = `applyInternalTransform` (ancestor sub-region of a fallback tile, vertical flip) times the tile's
  scale/shift, texture environment `GL_MODULATE`. **Unit 1**: a 1024 x 1024 `GL_ALPHA` sector mask (clamped, so the
  tile is cut to its sector on the terrain geometry), same scale/shift, `GL_MODULATE`. With
  `isShowImageTileOutlines()` and more than 2 units, unit 1 holds the outline texture (`GL_ADD`) and the mask moves
  to **unit 2**. Geometry: `SectorGeometry.renderMultiTexture(dc, 2 or 3)`, the same texture coordinates on every
  unit. Afterwards it pops the texture matrices, disables `GL_TEXTURE_2D` on its units, resets `GL_MODULATE` and
  leaves unit 0 active.
- **`TextureTile`.** `TextureIO.newTexture(textureData)` on first bind; mipmaps only if the data has them or the
  texture generates them, otherwise `GL_LINEAR`; `GL_CLAMP_TO_EDGE`.

Choices that follow: the vertex shader passes `gl_TextureMatrix[0] * gl_MultiTexCoord0` and `gl_TextureMatrix[1] *
gl_MultiTexCoord1` and uses `ftransform()` (depth identical to the fixed-function terrain pass under `GL_LEQUAL`).
The fragment shader replaces both `GL_MODULATE` stages, so it multiplies by the sector mask itself (texture unit 1,
or 2 with outlines, always read with unit 1's coordinates, which are equal) and writes pre-multiplied colour times
an `opacity` uniform (the `glColor` of `setBlendingFunction` is ignored by the program). The palette goes on the
first unit WorldWind does not use: **unit 2**, or unit 3 with outlines. `GpuColouredTiledLayer.draw` binds the
palette and the program, calls `super.draw`, then `glUseProgram(0)`, unbinds the palette and makes unit 0 active, as
WorldWind's attribute pushes do not cover them. `isUsable` requires `GL_ARB_texture_float`, at least 4 fragment
texture image units and a program that compiles and links; when false, `ProductImageLayer` replaces that image by a
baked one (without the 5 s overlap: the GPU image draws nothing) and builds only baked images for the rest of the
session.

Texture formats: one band `GL_LUMINANCE_ALPHA32F` / `GL_LUMINANCE_ALPHA` / `GL_FLOAT` (value times validity,
validity), RGB `GL_RGBA32F` / `GL_RGBA` / `GL_FLOAT`, rows north first with `mustFlipVertically` as for AWT images,
no mipmaps. Pre-multiplying by validity lets `GL_LINEAR` filtering average only valid neighbours (value / alpha);
fragments with filtered validity below 0.5 are discarded. JOGL 2.6's `TextureData` constructors reject float pixel
formats ("Could not find PixelFormat"), so a `TextureData` subclass supplies format and type through the getters
`Texture` reads. Texture memory: 2 MiB (one band) or 4 MiB (RGB) per 512 x 512 tile, against ~1.4 MiB baked.

Colour formulas (from `ImageManager.createByteIndexedImage`, `createColorPalette`, `MathUtils.createGammaCurve`):
index = clamp(floor(t x 255 + r)), t = (v - min) / (max - min), in log10 space for log-scaled display; r = 0.5 where
SNAP rescales integer samples (JAI rescale rounds) and 0 for float samples or a reinterpreted (log) display (the
byte format conversion truncates) — found by probing: float 10.7 of 0..255 gives index 10, int16 raw 107 x 0.1 gives
11. One band looks the index up in SNAP's 256-colour palette (`ImageManager.createColorPalette`, discrete palettes
included) on a 256 x 1 `GL_NEAREST` texture; RGB channels apply `min(255, floor((index / 255)^gamma x 256))`.
`ShaderColouring.colourOf` computes the same on the CPU; tests compare it with `ColoredBandImageMultiLevelSource`
(within 2/255) and, on a real context, the drawn pixel with it. Known difference: an RGB pixel is drawn only where
all three channels are valid, where SNAP shows a pixel if any channel is valid.

#### Task 9 — Terrain: radar-geometry notice, vertical exaggeration, detail DEM

**Radar-geometry notice.** `TerrainGeometry.isRadarGeometry` is true only when the product has an
`Abstracted_Metadata` element whose `is_terrain_corrected` is 0. The element is looked up with
`getMetadataRoot().getElement(...)`, never through `AbstractMetadata.getAbstractedMetadata`, which would add it. No
element or no attribute means no claim: the product is draped as it is, with no notice. (Round 3 changed the rule:
a map-projected product never gets the notice, see "Round 3 fixes — layout, inspection, terrain" below.) A
`TerrainNotice` bar sits under the toolbar. It has one line per visible, geo-coded product in radar geometry,
reading "`<name>`: Not terrain corrected: positions are off in relief. Run Terrain Correction, or flatten the
terrain." Each line has two buttons:

- **Flatten terrain** sets the vertical exaggeration to 0.
- **×** dismisses the notice for that product while it stays open, also in a new view. The set of dismissed
  products is static and weakly held. A product closed and opened again is a new instance and gets the notice
  again.

The bar follows product additions and removals through the view's `setProducts` and `removeProduct`. It follows
`ProductVisibility` through a listener that is added in `connectToSnap` and removed in `disconnectFromSnap`.

**Vertical exaggeration.** A toolbar button between "Add data" and "Fly to selection" opens a slider from 0 to 10 in
steps of 0.1. Its label reads "Vertical exaggeration 1.0×". The lower limit is 0, decided from the WorldWind 2.2.1
bytecode (`javap -c -p`):

- `AbstractSceneController.setVerticalExaggeration(double)` stores the value and fires the `VerticalExaggeration`
  property change. It does no range check.
- `RectangularTessellator` reads `DrawContext.getVerticalExaggeration()` in four places: `createTile` passes it to
  `Sector.computeBoundingBox`, `buildVerts` multiplies elevations by it, `renderPatchBoundary` passes it to
  `Sector.computeCornerPoints`, and `resolvePick` multiplies by it (`dmul`). None of them divides by it.
- `Sector.computeBoundingBox(Globe, double, Sector, double, double)` multiplies the minimum and maximum elevations by
  the exaggeration. When the two products are equal, which is always the case at 0, it adds 10 m to the maximum
  (`dcmpl; ifne; ldc2_w 10.0; dadd`). Flat terrain is therefore an expected case, and the box does not become
  degenerate.
- The 73 classes in the jar that call `getVerticalExaggeration` were scanned: none follows the call with `ddiv`. The
  comparisons that do follow it (`dcmpl`) are change checks of cached shapes, not range checks.

**Detail DEM.** `LocalDemTerrain` keeps the index of usable files that the coarse load builds (`scan`). Only the
Analysis View requests detail terrain: `WWAnalysisToolView` calls `LocalDemTerrain.watchForDetail(wwd)`, and the
World View's globe receives the model without ever requesting one. The watched window gets a `RenderingListener`.
When the model-view matrix changes, it restarts a 1000 ms Swing `Timer`. When the timer fires, the view has rested,
and its sector is requested, unless the window is no longer displayable. A request is also made when the coarse
index arrives, so a view that came to rest during the coarse load is not missed.

The sector (`detailSector`) is the visible sector (`DrawContext.getVisibleSector`) if it spans at most 2° in both
directions. A tilted view sees up to the horizon, so its visible sector is always wider. For such a view, the sector
is a 2° square around the `OrbitView` centre position, clipped to the visible sector. The square is used only while
the eye is within `DETAIL_MAX_EYE_DISTANCE` (250 km) of the centre, about what a nadir view spanning 2° needs.
Farther out, or for a view with no centre, there is no sector, so a whole-globe view loads no detail.

The files that overlap the sector (`filesFor`) are read on the `LOADER` thread, within `detailBudget()` = min(256
MiB, maximum heap / 16):

- Files are read at native resolution if they all fit in the budget.
- Otherwise each file is sampled down evenly to `detailSamples`.

(Round 3: detail reads run on a `DETAIL_LOADER` thread of their own, so they no longer wait behind the coarse load.)
A newer request cancels the running one, with `Future.cancel(true)` and a generation check. A read that fails
because it was interrupted is logged at FINE, not WARNING. A request for the same set of files as the detail model
already shown, or being read, is skipped.

If the new set shares no file with the shown model, the shown model is removed before the read: the view falls back
to the coarse terrain briefly, but two detail models are never held at once. If the sets overlap, the shown model
stays until its replacement arrives, so the terrain under the view does not drop.

The result is a `DetailElevationModel` that replaces the previous one. `LocalFirstElevationModel` sorts it after the
coarse local model, so it takes precedence over both the coarse model and WorldWind's elevations. Where it has
no-data, `CompoundElevationModel` passes the lookup on to the coarse model, which is tested. A preference reload
drops it.

#### Round 3 fixes — tile pipeline, disk cache, GPU fallback (2026-12-01)

- **Overview slots** (`ProductImageTiledLayer`). The 4 slots (`MAX_RETAINED_OVERVIEWS`) go to the layers seen most
  recently, not the layers warmed last: `keepOverview` stamps a layer drawn with its product in view. A hidden layer
  (`setEnabled(false)`) and a replaced layer still drawn under its successor (`suspendRequests`) release their slot at
  once, and a replaced layer warms nothing. `ProductImageLayer.installImage` suspends the replaced layer before warming
  the new one, so a recolour hands the slot over instead of evicting another product. A warm-up always gets a slot,
  taking that of a hidden/replaced/disposed holder first, then of the holder seen least recently. A layer drawn in view
  without a slot takes one back when one is free, or from a holder not seen for 2 s (`onScreenGraceNanos`), so products
  drawn side by side do not take each other's slots in every frame. A re-warm reuses the overview tiles still in
  WorldWind's memory cache.
- **Failed tiles are retried** after 30 s (`failureRetryNanos`), doubling up to 10 minutes; a tile without data stays
  absent for the life of the layer. Failures are kept apart from WorldWind's absent list (`unmarkResourceAbsent` when
  due). WorldWind 2.2.1's `AbsentResourceList` forgets every mark after its try-again interval, hard-coded to 60 000 ms
  and set by no level parameter (`javap`), which re-requested failed and empty tiles every minute; since round 5 the
  layer sets that interval to `Integer.MAX_VALUE` on every level (`keepAbsentTilesAbsent`; the levels are shared with
  the level set `TiledImageLayer` copies), so only the layer's own back-off brings a tile back.
- **Select-back with new colours** (`ProductImageLayer.setSelectedSceneView`). Selecting the shown view again keeps the
  shown image only if its `ImageInfoKey` equals the view's current colours; otherwise the new colours are built.
- **One geometry budget** (`TileGeometryCache.Store`). All products' caches share `TileGeometryCache.sharedStore()`,
  `min(256 MiB, max heap / 16)`, least recently used first across products; a hidden product's geometries are cleared.
  A cache is still replaced per product on a geo-coding or raster-size change.
- **Nothing built while the Product Images layer is off.** View, band and colour requests are noted (latest per
  product, view held weakly) and supersede builds in flight; they are built when the layer is switched on. An image
  installed while the layer is off warms its overview when it is switched on.
- **Disk cache and colour edits** (`TileDiskCache`). SNAP marks a product modified for every colour change
  (`RasterDataNode.fireImageInfoChanged`), which switched the disk cache off. Staleness now follows a product node
  listener (`trackDataChanges`) that latches on data changes only: raster data replaced or written (loading or releasing
  data is ignored), no-data value/used, valid-pixel expression, scaling factor/offset/log10, geo-coding (raster and
  scene), image-to-model transform, source image, virtual-band expression, bands and tie-point grids added or removed
  (masks are not: they follow vector data). Products are followed from when they are opened (`WWActivator` registers a
  `ProductManager` listener) and when added to a globe; a product already modified when first followed counts as
  changed. The stale guard also compares the file's length and modification time with those at bind time, at most once
  per second (round 4: with those when the product was first followed). Images that are not cached (no key) count `diskBypass`.
- **Disk cache key and housekeeping.** The product key adds each shown raster's scaling factor/offset, no-data
  used/value and valid-pixel expression, the reader plug-in class, and the real path (`toRealPath`). The SNAP version is
  read once. Bytes on disk are counted as tiles are written; the folder is walked only at start, on `setMaxBytes`, on
  `clear` and when the count exceeds the cap (no more walk every 64 writes). `evictToCap` is synchronized; if the
  writer's queue is full, the eviction runs on the common pool instead of being dropped. The options page sizes and
  clears the folder without creating the cache and its writer thread (`TileDiskCache.sizeOf` / `clear(Path)`), and
  Clear asks first.
- **GPU fallback** (`GpuColouredTiledLayer`). WorldWind 2.2.1's `SurfaceTileRenderer.renderTiles` catches
  `java/lang/Exception` around the tile loop (exception table 104-806 -> 975, logs `generic.ExceptionWhileRenderingLayer`;
  verified with `javap -c -p` on worldwind-2.2.1.jar), so a texture the driver rejects never reaches the layer, and GL
  errors raise nothing. Support is now decided once per `GLContext` (also ends the two `glGetIntegerv` per frame):
  extension, texture units, then a 2 x 2 probe texture of each float format the tiles use (`GL_LUMINANCE_ALPHA32F`,
  `GL_RGBA32F`, linear filtering) checked with `glGetError` and deleted, then the colour program. `draw` clears pending
  GL errors, draws, and a GL error left by the frame marks the layer failed. The layer logs its failure at FINE; the
  image layer logs the one WARNING of the fallback, with the failure as its cause.
- **Minor.** `GeoBounds.normalizeLon` (also used by `FlyTo`) wraps with `Math.IEEEremainder` (a huge finite longitude
  hung the loop). `renderTiledLayer` also catches `LinkageError`. The statistics name the texture figure
  `texturesInstalled` (WorldWind evicts without telling the layers). `ProductTileRenderer.sample` and
  `RawTileRenderer` read at most 4 level pixels per tile pixel (`MAX_READ_PIXELS_PER_TILE_PIXEL`, 8 since round 4),
  taking a coarser level until the box fits (or the coarsest level).

#### Round 4 fixes — disk cache, overview retry, GPU fallback (2026-12-01)

- **Eviction headroom** (`TileDiskCache.evictToCap`). Eviction stopped at exactly the cap, so once full every write
  went over it and walked, sorted and cleaned the whole folder. It now runs only when the count exceeds the cap and
  deletes down to 90 % of it (`LOW_WATER`); empty folders are swept only if a tile was deleted. An eviction that cannot
  get under the cap (young temporary files of another SNAP, files in use) holds off the next walk for 64 writes and
  10 s. A write moves its tile into place and counts it under the cache's lock, which `evictToCap` and `clear` hold
  too, so a recount never loses or doubles a write. Two SNAP instances sharing the folder each count only their own
  writes; each walk recounts the folder.
- **File identity from when the product was opened.** `trackDataChanges` keeps the file's canonical path, length and
  modification time as first seen (`FileIdentity`); `productKey` uses it and returns null when the file on disk no
  longer matches (rewritten by another program while the product is open, whose pixels in memory are the old ones), and
  the stale guard compares with the same baseline. A product made in the session takes the file it is first seen with.
  The guard looks at the file on a pool thread, at most once a second and never twice at a time, so a slow drive does
  not block a render thread.
- **Masks and vectors keep a product cacheable.** Events of masks (colour, transparency, expression, the `sourceImage`
  reset they cause, data events of vector masks), vector data and pins are ignored; a mask added or removed is not a
  band added. A virtual band's data events follow the bands it refers to (`VirtualBandMultiLevelImage.reset` fires one
  when a referenced band loads), so only its expression counts as a data change. The rasters seen loading are held
  weakly (with a 10 s timeout), so following a product never keeps it reachable.
- **Activator** (`WWActivator.track`). Looks the SnapApp up instead of `SnapApp.getDefault()`, which made one in gpt
  and headless tests; follows the open products, those opened later, and releases a closed product.
- **Disk cache switch read once.** `WorldWindPreferences.isDiskCacheEnabled` caches the preference (reset by a
  preference listener and by `setDiskCacheEnabled`, which the options page uses), and `getProductTileCache` takes no
  lock once the cache exists: the per-tile supplier no longer reads the preferences under a global lock.
- **Failed overview tiles retried** (`ProductImageTiledLayer.keepOverview`). A failed overview tile was forgotten as
  installed and so never submitted again. `keepOverview` now re-submits overview tiles that are neither installed, nor
  absent, nor pending. A tile that keeps failing waits 30 s, 60 s, 120 s … up to 10 minutes (`retryDelayNanos`); the
  count is forgotten when the tile renders.
- **Overview housekeeping.** A queued overview tile of a layer hidden, without its slot, or replaced since it was
  queued is dropped. The Product Images layer switched off switches its images off too (queued tiles dropped, overview
  slots released); showing a product while the layer is off shows nothing and warms nothing until it is switched on;
  when switched on, an image that a deferred request will replace is shown without warming its overview or taking a
  slot back until its successor is installed.
- **Read box for rotated swaths.** `MAX_READ_PIXELS_PER_TILE_PIXEL` is 8: a tile at its own level reads up to 4 level
  pixels per tile pixel, twice that on a raster rotated by 45 degrees, which the cap of 4 pushed a level coarser.
  `RawTileRenderer.sample` is tested for the cap too.
- **GPU support.** A probe that throws counts as unsupported for the context (decided once, the frame goes on). The
  colour program's failure is logged at FINE and kept per context (`ColourProgram.getFailure`); the image layer's one
  WARNING of the fallback carries it as the cause (before, the program and the layer each logged a warning, the
  second without a cause). The probe binds the previously bound texture again. Before its first GL call, `draw` drains
  the errors left by earlier layers (at most 8 `glGetError` calls, usually one; logged at FINE and not counted against
  the layer), then asks `glGetError` once after the draw: only an error raised by its own draw makes it fall back.

#### Round 3 fixes — layout, inspection, terrain (2026-12-01)

- **Terrain notice rule (user decision, 2026-12-01).** `TerrainGeometry.isRadarGeometry` is true only if the product is
  *not map-projected* and its `is_terrain_corrected` is 0. A map-projected product never gets the notice, whether it
  was terrain corrected with a DEM or only ellipsoid corrected. Map-projected (`TerrainGeometry.isMapProjected`) means
  the scene geo-coding's `getImageToMapTransform()` is a `java.awt.geom.AffineTransform`: `CrsGeoCoding` (geographic
  or projected CRS) and the old `MapGeoCoding` return an `AffineTransform2D`; `TiePointGeoCoding` and
  `ComponentGeoCoding` derive theirs (`AbstractGeoCoding`) from an image CRS built on a `GeoCodingMathTransform`
  through the lat/lon grids, which is not affine. This is the test SNAP itself uses to call an image rectified
  (`Product.findModelCRS` / `findImageToModelTransform`), and it needs no list of geo-coding classes (a
  `ComponentGeoCoding` over lat/lon bands reports a geographic map CRS, so `getMapCRS()` cannot tell). A geo-coding
  whose transform cannot be found counts as not map-projected. The Microwave Toolbox readers now set
  `is_terrain_corrected=1` for products orthorectified with a DEM (e.g. TSX EEC, CSK/K5/SAOCOM GTC, NISAR GCOV/GUNW,
  Capella GEO, ALOS-2/4 L2.1, RS2/RCM with DEM elevation correction).
- **Terrain notice layout.** More than 3 products share one line, "N products are not terrain corrected (A, B, C,
  …): …", with one Flatten button and one × that dismisses them all. The notice is hidden while the vertical
  exaggeration is 0 (`ExaggerationControl.addChangeListener`, followed between `connect` and `disconnect`).
- **Owned windows follow the view** (`PopupButton.WindowToggle`, `ExternalDataPanel`, `WmsBrowserDialog`). A dialog's
  owner is fixed when it is made, so after the view was floated or docked again the measure window opened behind the
  view or stayed owned by a disposed window. `setShown(true)` now makes a new window when the owner is not the button's
  current window (the panel is moved over), and a hierarchy listener does so at once when the button shows again in
  another window while the measure window is open. The WMS dialog is moved to a new dialog owned by the view's current
  window each time it is opened (`WmsBrowserDialog.withOwner`), keeping its content (servers, tabs, check boxes); the
  old dialog's callbacks work on that shared content and repack the window now holding it. Esc closes the measure
  window; it is placed on the screen of the button, moved as little as needed to fit.
- **Inspection and layout minors.** A click while measuring selects neither pins nor products
  (`WWAnalysisToolView.onLeftClick`). The Product Explorer item is ticked only while the Analysis View is open and all
  the selected products are shown. `PREFERRED_ID` and `OPEN_ACTION_ID` are constants used in the registration
  annotations and by `ShowInWorldWindAction`, pinned by a test against the generated layer. A hidden product's image no
  longer flashes before its outline arrives: `applyVisibility` tells the image layer directly too (the product layer
  can pass it on only once the outline is installed). The view's F1 help is the `WorldWind` help id. A pending
  screenshot listener is removed when the view closes (or replaced by the next request). `ExternalDataPanel` is a
  plain controller (its two buttons were never shown; the class name is kept). The log says "initialise". Help page:
  "WorldWind" everywhere (also the help contents), no "(see Options)" for the debug overlay; the unreferenced
  `docs/desktop/images/worldwind.jpg` was deleted.
- **DEM tiles join without a gap** (`DemGrid`). WorldWind's `LocalElevationModel.lookupElevation` places the outer
  samples on the sector edges (`javap -c -p`: row = `(tileHeight-1) * (maxLat-lat)/dLat`, column likewise, then
  interpolation with the next sample). Grids through the outer pixel centres left one pixel between 3600-pixel
  Copernicus tiles. At native resolution the outer rows and columns are now repeated one pixel further out (samples
  stay exactly at their pixel centres; neighbours overlap by half a pixel); a subsampled grid is spread to the pixel
  edges (samples move by at most half a native pixel, less than the rounding of the subsampling). Repeating a
  subsampled row would reach a whole subsampled step (about 14 pixels at 256 samples) into the neighbour's area with
  copied heights. `DemGrid.bounds` gives the pixel edges. Bounds are clamped to ±90/±180.
- **Coarse terrain published progressively** (`LocalDemTerrain`). The index is published on the EDT as soon as the
  folder is scanned, and detail is requested for the watched views at once. The coarse files are read nearest the
  view first, in batches of `coarseBatch` (16) files, each batch a `LocalElevationModel` of its own added to the
  globes when read. Detail reads run on their own single thread. A request for the files of the detail model already
  shown drops the read in progress (`shownDetailFiles` dedupe). `unwatch` (view closed) removes the rendering listener
  and, when no view is watched, drops the detail model; the view watches again when reopened. The "no terrain" message
  says whether no GeoTIFFs were found or the ones found could not be used. A reload that interrupts a coarse load logs
  the cancellation at FINE.
- **DEM reads past the tile cache** (`DemGrid.readStrip`). Heights are read with `ProductReader.readBandRasterData`
  (scaled as `readPixels` would), not through the band's source image, whose tiles would land in JAI's shared tile
  cache and push out those of the image views. Virtual bands, bands with data in memory and readers that fail the
  direct read fall back to `readPixels`. For SNAP's GeoTIFF reader the direct read goes to `GeoTiffImageReader.readRect`.
- **Fly to.** The longitude span is measured on the widest parallel of the area (nearest the equator), not the centre
  one. `boundaryOf` catches a failing geo-coding; the button is enabled only for a selected image view or a selected
  product with a geo-coded band (`WWAnalysisToolView.canFlyTo`).
- **View extent.** A view selected before the globe has its product (an image view opened with the product) is held
  weakly and outlined when the product arrives, unless another view was selected first.

#### Round 4 fixes — terrain, Fly to, layout (2026-12-01)

- **DEM index without reading every header** (`LocalDemTerrain.scan`). Tiles whose file names encode their bounds are
  indexed from the name alone (`boundsFromName`; `DemGrid.findDemFiles` skips the Copernicus auxiliary rasters
  `_EDM`/`_FLM`/`_HEM`/`_WBM`, which are not heights and sort before `_DEM`): Copernicus 30 m/90 m (`Copernicus_DSM_COG_10_N45_00_E006_00_DEM.tif`,
  1x1 degree), SRTM 1 arc-second tiles named as their HGT files (`N45E006.tif`, 1x1 degree) and CGIAR SRTM 3
  arc-second tiles (`srtm_38_03.tif`, 5x5 degrees; column 1 at 180 W, row 1 at 60 N). These are the names in SNAP's
  `~/.snap/auxdata/dem` folders (the SRTM folders hold zips, which are not scanned; an unzipped tile keeps its name).
  The named tiles are published to the EDT at once, before any file is opened; the other files' headers are read after
  and the index is published again every `INDEX_PUBLISH_EVERY` (16) headers, so detail terrain never waits for a whole
  folder. A named tile that is unreadable is skipped when it is read (index bounds are the tile's cell; the file's outer
  pixels may reach half a pixel further, which does not matter for choosing files). DEM files are read with SNAP's
  GeoTIFF reader plug-in directly (`readDemFile`): auto-detection let every reader plug-in open the file to qualify it,
  and the GeoTIFF reader declines Copernicus COGs in its qualification, so they were opened twice. Only a file the
  GeoTIFF reader fails on goes to `ProductIO.readProduct`.
- **Fly to fits the vertical field of view** (`FlyTo.fitElevation(View, latSpan, lonSpan)`). WorldWind's field of view
  is horizontal; the north-south span now fits the vertical one, `2·atan(tan(hfov/2)·h/w)` of the viewport, and the
  east-west span the horizontal one, the larger camera distance winning. While the viewport size is unknown (not drawn
  yet) both fit the horizontal one, as before. An orbit view flies to a nadir view (pitch 0, heading kept) through
  `addPanToAnimator(..., endCenterOnSurface = true)`, as `View.goTo` does but without keeping the tilt; the centre ends
  on the terrain surface, so over high ground the camera is not left inside the relief.
- **Terrain notice rule refined.** Only `is_terrain_corrected = 1` claims a terrain correction: a missing flag (with
  `Abstracted_Metadata` present) or any other value counts as not corrected; map-projected products still never get the
  notice. Non-SAR products: Microwave Toolbox operators give `Abstracted_Metadata` to any product they process (e.g. an
  OLCI swath), with the flag at its default 0. `TerrainGeometry.isSar` is the cheap, conservative test: a product is
  SAR if its `radar_frequency` is set (not 0 or AbstractMetadata's 99999), if its `MISSION` names a known SAR mission
  (prefix list of the Microwave Toolbox readers' missions, or any name containing "SAR"; `ENVISAT` and `ERS` only with
  an `ASA`/`SAR` `PRODUCT_TYPE`, as the MERIS, AATSR and ATSR readers name the same mission), or if `MISSION` is not set at
  all. Only a product that names another mission and has no radar frequency is not SAR: when unsure, the notice shows.
  A multi-size product without a scene geo-coding uses its first band's (`TerrainGeometry.geoCoding`), for the notice and
  for the map-projected test.
- **Terrain minors.** `LocalFirstElevationModel.sortElevationModels` reorders in one `CopyOnWriteArrayList.sort`
  (globe's own models coarse to fine, then local DEMs, the detail model last); WorldWind's own re-sort and the
  remove/add that followed published lists without some models to the rendering thread. In the half-pixel overlap of
  two native-resolution tiles the height comes from the tile of the pixel: `DemElevationModel.findTile` first looks for a
  tile whose inner part (half a sample step inside its sector) contains the position, then falls back to WorldWind's
  first containing tile. `DemGrid.fromProduct` allocates the raw buffer of a strip once per file. The Analysis View
  watches for detail terrain only from `connectToSnap` (only while open), no longer while it is being built, so a view
  closed before it was built is never watched.
- **View extent and Fly to.** The selected view whose product is removed waits (weakly held) and is outlined again when
  the product is added again, unless another view was selected. Fly to is disabled for a selected image view without
  geo-coding unless the selected product has a geo-coded band.
- **Layout minors.** The measure window closes when the view is hidden, floated or docked again (the toolbar stops
  showing), and the help page says so. `WindowToggle` runs `onHide` once per hide (the window's own hidden event,
  arriving after `setShown(false)`, no longer reports it again) and keeps the window clear of the taskbar
  (`usableArea`: the screen bounds less `Toolkit.getScreenInsets`). The click that finishes a Line or Circle selects
  nothing: the toolbar notes at the mouse press whether the measure tool is armed (`AnalysisToolBar.pressed`), as the
  tool disarms itself on the release before the click reaches the select listener (`isMeasureClick`). Closing the
  measure window switches the terrain profile off (`MeasurePanel.disarm`). The WMS dialog is hidden with the view and
  disposed when it closes (its content is kept for the next opening). The Connect button finds its dialog at the click,
  so a dialog moved to another window is released. `WWBaseToolView.getWWLayers` and `getSelectedProduct` are final
  (`GlobeSelection` reads them itself). The Product Explorer item is not ticked when WorldWind could not be initialised
  in the open view (`ShowInWorldWindAction.showsProducts`). `WWAnalysisToolViewTest` reads this module's own
  `META-INF/generated-layer.xml` by path.

#### Round 5 fixes — tile retry, antimeridian, disk cache key (2026-12-01)

- **WorldWind's one-minute retry switched off** (`ProductImageTiledLayer.keepAbsentTilesAbsent`). See "Failed tiles
  are retried" above: failed tiles come back only after 30 s, 60 s, 120 s … 10 min, empty tiles never (a recolour or
  rebuild makes a new layer). WorldWind still bounds each level's absent list to 1000 entries; a level with more absent
  tiles forgets the oldest marks.
- **Geographic CRS beyond 180°** (`TileGeometry.toPixel`). `CrsGeoCoding.getPixelPos` does not wrap longitudes, so the
  part of a WGS84 raster from 179° to 181° east that lies at -180..-179 was lost. When the geo-coding gives longitudes
  beyond ±180 on the raster (corners, edge midpoints, centre; `hasLongitudesBeyond180`), a position it does not put on
  the raster is tried 360° east and west too, and the one nearest the raster is kept (continuous interpolation between
  grid nodes). The CPU, raw (GPU) and pixel-value paths all take their geometry from `TileGeometry.compute`.
- **Disk cache key.** No key for a shown mask, nor for a raster whose valid-pixel expression refers, directly or through
  other rasters' valid-pixel expressions, to a mask or a virtual band (`BandArithmetic.getRefRasters`); mask events
  still do not latch the product, as no cached tile depends on a mask. No key for a product whose file location is a
  folder (ZNAP and other folder products: a file inside is rewritten without the folder changing). A raster renamed,
  or given another sample coding, latches the product. `ImageInfoKey` now holds each raster's own log scaling (which
  `ImageManager` applies per channel, also to a single band) and its sample coding; `ImageInfoKey.forDiskCache` gives
  no key under histogram matching (statistics-dependent) or for a band with an uncertainty band.
- **Disk cache housekeeping.** Every file counts as whole 4 KiB clusters (`MIN_FILE_BYTES`, so `.none` markers are not
  free). An eviction that cannot reach the cap (young temporary files) keeps the evictable tiles to what fits beside the
  pinned bytes under the low water, or to the 10 % of the cap above it, instead of deleting all of them on every
  retry. After 8 writes failing in a row (read-only folder, full disk) writing is off for the session, with one
  WARNING. `FileIdentity` is taken outside the global lock. The image layer computes the keys before asking for the
  cache, so the cache (writer thread, folder walk) is created only for an image it can hold.
- **Images follow data settings** (`ProductImageLayer.DATA_SETTINGS`). A change of a shown raster's no-data, valid-pixel
  expression, scaling, geo-coding (or the scene's), image-to-model transform or virtual-band expression rebuilds the
  image after 300 ms, as a recolour does.
- **Overview hand-over.** A request that makes no image (its view closed while deferred, its default colours failing,
  the factory giving null or throwing) gives the shown image back its overview and makes it the latest again; an image
  shown again (product or layer switched on) while its successor is being built does not warm. `keepOverview` and the
  GPU-texture reuse put a tile back into WorldWind's memory cache only while it is still installed. A warm-up after a
  slot was lost reuses the tiles whose texture is still in WorldWind's GPU texture cache (seen in the last frame).
- **Smaller.** `TileGeometryCache` drops geometries computed across a `clear` (generation). `GeoBounds.resolutionDeg`
  falls back to the quarter points when the centre has no position. `TextureBudget` caps the texture budget at a
  quarter of the heap (logged). `WorldWindPreferences`: the disk-cache switch is kept with a compare-and-set, so an
  image thread that read the old value cannot store it over a newer switch; the listener is registered per
  preference node; a limit below 64 MB is raised to 64 MB. The GPU fallback warning names its reason (no GL2, no
  `GL_ARB_texture_float`, too few texture units, float textures rejected, colour program). The `WWActivator` comment
  was wrong: `SnapApp` is a `@ServiceProvider`, so the lookup creates it wherever snap-rcp is present (tested).

#### Round 5 fixes — terrain, Fly to, inspection (2026-12-01)

- **Copernicus files: only the heights** (`DemGrid.isDemFileName`). A GeoTIFF whose lower-case name starts with
  `copernicus_dsm` is used only if it ends in `_dem.tif` or `_dem.tiff` (the DGED and COG names); the auxiliary
  rasters (`_EDM`, `_FLM`, `_HEM`, `_WBM`), the quicklooks of the official download (`PREVIEW/*_QL.tif`, also
  `_DEM_QL`) and any other name under that prefix are skipped (an allow rule, replacing round 4's deny-list). Other
  names are taken as before.
- **The same tile at two resolutions** (`LocalDemTerrain.scan`, `resolutionFromName`). SNAP keeps
  `Copernicus 30m Global DEM` and `Copernicus 90m Global DEM` side by side under `~/.snap/auxdata/dem`, so a tile may be
  there twice. Of the tiles whose names give the same bounds only the finest is indexed: Copernicus `_10` (1
  arc-second) over `_30` (3), SRTM `.SRTMGL1` over `.SRTMGL3`, a name that tells its resolution over one that does not;
  among equals the first by path. A duplicate takes no file slot and no share of the detail budget. The index still
  counts every GeoTIFF found (for the no-terrain message).
- **Coarse budget follows the heap** (`coarseBudget`): `min(128 MB, heap/32)`, so 32 MB on a 1 GB heap, as the detail
  budget (`min(256 MB, heap/16)`) does; the file limit (`maxFiles`, files at 256 x 256 samples within the budget, at
  least 1) and the samples per file follow it.
- **A reader that gives no product is closed** (`readDemFile(file, plugIns, fallback)`): the GeoTIFF reader is closed
  when it returns null as well as when it throws, before the file goes to auto-detection.
- **A superseded load stops although a reader swallows the interrupt.** The coarse load and the header scan check a
  generation flag (`generation` is volatile; `thisGeneration != generation`) before every file, not only
  `Thread.interrupted()`. Tested with a reader that keeps waiting through the interrupt.
- **Common voids** (`DemGrid.isCommonVoid`). A band that declares no no-data value has -32767 and -32768 treated as
  missing (handed to WorldWind as -32768, its missing-data signal), as is NaN; a declared no-data value is the only
  void then.
- **Folder walk resolves only links** (`DemGrid.collect`). Plain folders are no longer made canonical one by one (a
  call per folder before the first publication). A symbolic link, or a junction or other reparse point
  (`BasicFileAttributes.isOther` on Windows), is resolved with `toRealPath` and followed only if its target lies
  neither inside the folder searched (found there anyway) nor inside a target already followed. This also fixes a
  hang: `File.getCanonicalFile` does not resolve junctions on Windows, so a junction back to an ancestor was searched
  round and round (the new test timed out on the old code).
- **Fly to.** The `flyTo(WorldWindow, GeoBounds)` overload, used only by tests, is gone; the tests fly to boundaries.
  The `MIN_ELEVATION_M` comment now says what it is (the least distance from the centre, which is on the terrain
  surface since round 4). A run of invalid boundary positions whose valid neighbours lie more than
  `MAX_GAP_LON_DEG` (30°) apart in longitude, including the closing step, breaks the ring: it is not unwrapped the
  short way, there is no pole test, and the camera goes to the middle of the shortest longitude range holding all
  valid positions (`shortestLonRange`). A short gap (a missing corner across the antimeridian, a missing point of a
  polar ring) is unwrapped as before.
- **One geo-coded band rule** (`TerrainGeometry.geoCodedBand`): the first band whose geo-coding maps both ways
  (`canGetGeoPos` and `canGetPixelPos`). `TerrainGeometry.geoCoding` (the notice, the map-projected test) takes the
  scene's geo-coding or else that band's; Fly to (`WWAnalysisToolView.boundaryOf`, `canFlyTo`) uses the same band. A
  multi-size product whose band 0 has no geo-coding was placed by Fly to but not by the notice.
- **Pixel values across the antimeridian** (`ImageViewGeoUtils.toPixel`). For a map geo-coding in a geographic CRS, a
  position not on the raster is tried 360° east and west through `TileGeometry.toPixel` (now package-private), as the
  tiles are; the round trip check stays. So the readout, the globe cursor in the image views and the context menu
  find a WGS84 raster from 179° to 181° at -179.5.
- **Pixel readout throttled** (`PixelValueReader.MIN_INTERVAL_MS`, 50 ms). Requests were already coalesced to the
  latest (one task queued at most), but each read followed the previous at once, and each reads every shown raster's
  pixel uncached (`getPixelString`). Reads now start at least 50 ms apart: the reader's own thread waits out the rest
  of the interval and then reads the latest request (clock and sleep injectable; tested).
- **Measure latch tested.** The globe's mouse listener is `WWAnalysisToolView.GlobeMouseHandler` (toolbar supplier,
  exit action, popup action), tested without a canvas: a press while measuring latches the click (`isMeasureClick`)
  although the tool disarms on the release.
- **Late hidden events** (`PopupButton.WindowToggle`). A hidden event is acted on only if it comes from the current
  window and that window is not visible: the event of a hide followed at once by a show (or of a window replaced
  after an owner change) no longer switches the button and the tool off.

#### Round 6 fixes — disk cache identity, colour key, tile pipeline (2026-12-01)

- **Colour key: uncertainty mode** (`ImageInfoKey`). The uncertainty visualisation mode (and band name) of the colours
  is in the key: `ImageManager.createColorPalette` makes another palette for each mode, also for a band shown alone.
  The in-memory "shows the view's colours" test uses the same key, so a mode change is seen there too.
- **Product key: the code that makes the pixels** (`TileDiskCache.codeIdentity`). The key holds, besides the SNAP
  release, the identity of the reader plug-in's class, of snap-core's `ImageManager` and of this module's
  `ProductTileRenderer`: the NetBeans module's code name, specification, implementation and build versions (asked only
  for a class loaded by the module system, as `Modules.getDefault()` would start one in a test JVM) and the jar the
  class comes from (or its class file) by path, length and modification time. A module updated from the update centre,
  or a developer's rebuild under the unexpanded `VERSION.txt` template, gets new keys. Computed once per class
  (`ClassValue`). `TILING_VERSION` is 2 (round 5 changed the renderer's output: antimeridian wrap, level choice); it is
  in the folder name and in the key (round 7: in the key only).
- **Product key: the files that hold the pixels** (`FileIdentity`, `DataFiles`). The entry file by canonical path,
  length and time, plus the data files: a DIMAP `.dim`'s `<base>.data` folder (two levels: band images, vector data,
  tie-point grids); nothing more for single-file formats (GeoTIFF, NetCDF, HDF, ENVISAT N1, zip/tar, JPEG 2000, NITF,
  GRIB, PNG/JPEG...); for any other entry file (a SAFE `manifest.safe`, an `MTD_*.xml`, any `.xml`/`.json` entry, an
  ENVI `.hdr` with its `.img`, a CEOS volume file) the files of its folder, three levels deep. The data files count by
  number, total length, newest time and a hash of their names. A folder with more than 2000 files (`maxDataFiles`), a
  folder deeper than three levels, or a file that cannot be read gives no key (bypass). A CRC-32 of the first and last
  64 KiB of the entry file and of the largest data file goes into the key too, so a copy of the same length and time
  (FAT32 keeps times to 2 s) is told apart. The stale guard compares lengths, times and the data-file summary each
  second (not the content probe), so a band rewritten in the `.data` folder while the product is open stops the cache.
- **File identity off the EDT.** A product followed on the EDT (added to a globe by `WWActivator` or the image layer)
  has its files looked at on a background executor (`baselineExecutor`); until then it has no key on the EDT. Keys are
  made on the image thread, which waits for the identity (at most 30 s).
- **More latches.** A new ancillary variable or ancillary relation (the uncertainty band the level images blend in) and
  a tie-point grid's discontinuity (set without an event; compared with the value when following started, on each key
  and each stale-guard call) latch the product. `ImageInfoKey.watch` makes a binding stale once a raster's own log
  scaling or its uncertainty band differs from when the keys were made, as the lazy level images read them later.
- **Writing resumes.** Writing switched off by 8 failures in a row starts again after Clear Cache (`clear`), after the
  cache is switched on in the options (`WorldWindPreferences.setDiskCacheEnabled(true)` and the preference listener
  call `resumeWriting`), and when one write tried every 5 minutes while off succeeds (logged at INFO).
- **Failed reads are not kept.** A read that throws (`getData` of a level image) fails the tile, which is retried with
  the back-off and never written to disk (test). A reader that swallows its errors and returns zeros cannot be told
  from one that reads zeros: such tiles are kept (Known limits).
- **Images follow more changes** (`ProductImageLayer`). A setting of a raster the shown rasters' virtual-band or
  valid-pixel expressions refer to (transitively, `BandArithmetic.getRefRasters`), a new source image (`sourceImage`)
  and samples written into a shown or referenced raster (`nodeDataChanged`; a load or release of raster data, and a
  virtual band's own data event, are not edits) rebuild the image after the same 300 ms. A change that arrives while
  no image is installed yet, or while a newer image is being built, is remembered and the image is built again once
  installed (or once the shown image is the latest again).
- **Overview back on re-selection.** Selecting the shown view again while another view's image is being built makes it
  the latest again and gives it back its overview if it gave it up (hidden and shown meanwhile).
- **Tiles.** The wrap predicate (`TileGeometry.hasLongitudesBeyond180`) is probed once per geo-coding and raster size
  (weak map), not on every geometry miss; the pixel readout and cursor (`ImageViewGeoUtils.toPixel`) use it instead of
  "is a geographic CRS", so a pixel geo-coding with longitudes 0..360 is found west of Greenwich. Tests for rasters at
  -181..-179, a global 0..360 grid and 170..179.9 (not wrapped). A tile with no pixel on a readable region is absent
  (null), not a transparent tile, for baked and raw tiles. A texture whose install throws after it entered WorldWind's
  memory cache is removed from it. The texture budget's heap limit is logged once per value, and the options show the
  size in use beside the setting (`TextureBudget.effectiveMB`). The GPU fallback warning puts the reason in its text.
- **Tests.** `WorldWindPreferencesTest` uses an in-memory preference node for the disk-cache switch.

#### Round 6 fixes — Fly to, terrain, notice, layout (2026-12-01)

- **Fly to sees the gaps (F6-1).** Round 5's long-gap rule was unreachable: both boundaries Fly to was given had the
  invalid positions dropped already (`ViewExtentLayer.add` skipped them, `GeoBounds.boundary` went through
  `GeoUtils.createGeoBoundary`, which switches to an inset boundary of valid positions as soon as one edge point is
  invalid). Fly to now takes boundaries with a null in place of each edge point without a position:
  `ViewExtentLayer.extentOf(view, n, true)` for the selected image view, and `WWAnalysisToolView.boundaryOf`, which maps
  the band's edge pixels (`GeoUtils.createPixelBoundaryFromRect`, the pixel centres `GeoBounds.boundary` uses) itself
  and gives null if no position is valid. `GeoBounds.boundary`, used for drawing, is unchanged.
  `WWAnalysisToolView.selectionBoundary` picks the view's extent, or the product's boundary when there is no view or
  its edges have no position at all. Tested through both, with a geo-coding without positions on the lower half of a
  200° wide swath at 60–70° N (the ring is broken, the camera goes to 100° E, not to the pole).
- **The gap is measured on its parallel** (`FlyTo.isLongGap`, `MAX_GAP_DEG`, was `MAX_GAP_LON_DEG`). A gap is long if
  its longitude step times the cosine of the latitude of the neighbour nearer the equator exceeds 30° (degrees of the
  equator). Near a pole a few missing points are many degrees of longitude but a short way: a polar product missing
  part of an edge (44° of longitude at 79° N, about 8° long), and an 8-per-edge view extent missing two neighbouring
  points, still go over the pole (tested through `boundaryOf` and `extentOf`).
- **The view extent outline is broken** where edge points have no position (`ViewExtentLayer.pieces`): a ring without
  gaps is one closed path as before; otherwise each run of at least two valid points is an open path, so the outline is
  no longer drawn straight across the part off the Earth.
- **Terrain: folder walk** (`DemGrid.findDemFiles(folder, max, cancelled)`). One attribute read per entry: a plain
  entry is a folder or a file by the attributes read without following links; only a link asks its target. The walk
  checks the scan's cancellation (the load's generation) at every entry, so a reload does not wait for the walk of a
  large folder, and the scan returns nothing when it was cancelled during the walk. Folders that cannot be listed and
  entries whose attributes cannot be read are logged at FINE each and once per walk at INFO (count and the first),
  instead of being skipped silently.
- **Terrain: superseded detail read stops** (`loadDetail(files, budget, fallbacks, cancelled)`). The detail loader
  checks its generation (`detailGeneration`, now volatile) before every file and at the end, as the coarse load does,
  not only `isInterrupted()`; tested with a reader that swallows the interrupt.
- **Terrain: a reader whose close throws** no longer keeps the file from the fallback reader (`readDemFile` closes
  quietly, logged at FINE).
- **Terrain: the finer duplicate falls back** (`Index.fallbacks`, `readGrid`). The tiles that lost to a finer (or
  earlier) file of the same bounds are kept, finest first, as that file's fallbacks; the coarse load and the detail
  read try them in turn when the winner cannot be opened, read or holds no heights (a 30 m download that broke off
  no longer hides the complete 90 m tile). Tested with a truncated 30 m tile beside a 90 m one.
- **Terrain: tests.** The header scan's cancellation has a direct test (stops before the next header). The help's
  `gdal_translate` example names the output `N45E006.SRTMGL1.tif`, which `resolutionFromName` ranks as 1 arc-second.
- **Notice: Sentinel-1 OCN** (`TerrainGeometry.isOceanFields`). A product whose type is `OCN` (Abstracted Metadata
  `PRODUCT_TYPE` or the product's type) gets no notice: Level-2 wind, wave and radial velocity fields, not imagery.
  Narrow on purpose.
- **Go to product and Place Pin Here use the geo-coded band.** `WWBaseToolView.productCentre` (scene geo-coding, else
  `TerrainGeometry.geoCodedBand`) replaces the first band with any geo-coding; `ImageViewSyncLayer.canPlacePin` and
  `placePin` place a pin in a multi-size product without scene geo-coding through that band, its pixel scaled to the
  scene raster, the pin keeping the position it was placed at.
- **Layers popup holds nothing while closed.** Its rows (whose listeners hold the products and layers) are built when it
  is shown and dropped when it closes, not built in the constructor.
- **Layout logic tested headless.** The press latch is `AnalysisToolBar.MeasureLatch` and the hidden-event decision is
  `PopupButton.WindowToggle.reportsHide`, plain logic with headless tests; the globe mouse handler is tested with a
  mocked toolbar. The window-driven tests stay, still skipped when headless.
- **Tests.** `TextureBudgetTest` sets the texture cache option in memory (`TextureBudget.textureCacheMB`) and checks
  after each test that the user's preference was not written.

#### Round 7 fixes — disk cache, Fly to, terrain, layout (2026-12-01)

- **Tie-point grid discontinuity resolved lazily is not a change (R7-1)** (`TileDiskCache.DataChanges`). A grid stored
  with `DISCONT_AUTO` (Sentinel-3 OLCI/SLSTR/AATSR, DIMAP files that store AUTO) resolves it to 180 or 360 in
  `TiePointGrid.setData` when its data is first read, which WorldWind itself triggers (`GeoBounds.of`, the tie-point
  geo-coding's lazy set-up) before the disk cache is bound. The modes are now noted per grid name: AUTO means "not yet
  known", and AUTO -> 180/360 is noted, not latched. Any other change latches: AUTO -> NONE (AUTO never resolves to
  NONE, so it was set by hand) and a resolved mode changed again. Before, the resolve latched the product and the disk
  cache was silently off for these products. Tested with a grid read lazily through a mocked reader via
  `getPixelDouble`.
- **A latch is said once at INFO.** The first time a key or stale guard sees a product latched, the log says, at INFO
  and once per product, that its tiles are not kept in the disk cache this session and why (the discontinuity, the
  property or band that changed, modified when first followed). Logged when WorldWind asks, not from the listener, so
  edits of products never shown on the globe log nothing.
- **Own file executor.** The files are looked at on a small pool of its own (`TileDiskCache.fileExecutor`: two named
  daemon threads `WorldWind-TileDiskCache-files-N`, a queue of 256, core threads time out), not on
  `ForkJoinPool.commonPool`: the stale guard, the background identity and the eviction fallback use it.
- **Stale guard: entry file each second, data files every ten** (`staleGuard(product, statInterval, walkInterval,
  executor, clock)`). The entry file's length and time are looked at once a second as before; the data folder walk
  (`FileIdentity.matchesData`) only every `DATA_WALK_INTERVAL_NANOS` (10 s). Tested with an injected clock and a count
  of data walks.
- **Identity deferred to the first key.** `trackDataChanges`, which `WWActivator` calls for every product opened in
  SNAP, now notes only the entry file's length and time (`EntryStat`, in the background on the EDT). The folder walk
  and content probe (`FileIdentity`) are taken when WorldWind first asks for the product's key, and an identity whose
  entry file no longer has the noted length and time is none: a file rewritten while open (R3-B2) still gives no key,
  also when it was rewritten before the product was first shown. Data files rewritten before the first key are not
  seen (Known limits).
- **The 30 s wait happens once.** A key that waited `baselineWaitNanos` (30 s) for an identity still being taken
  remembers that future and does not wait for it again: the product has no key until it completes.
- **Which files identify a product.** A `.dim` without a `<base>.data` folder (SPOT's `METADATA.DIM`) is fingerprinted
  with the files of its folder, as a header is; an entry file in a folder named `metadata` (RCM's
  `metadata/product.xml`) with the files of the folder above it; a GDAL `.vrt` is not cached (its sources may be
  anywhere). Sidecar and hidden files (`.DS_Store`, `Thumbs.db`, `desktop.ini`, `*.aux.xml`, names starting with a
  dot, also folders) are left out of the data files, so QGIS or Explorer looking at a product does not change its key.
- **Unversioned folder.** The cache folder is `<cache>/worldwind/product-tiles`; `TILING_VERSION` (2) is in the product
  key only. The folders of the versioned layout (`v1`, `v2`) are deleted in the background when the cache starts (one
  INFO line with their size); until then they count towards the cap.
- **TextureBudget log state** (`TextureBudget.resetLoggedLimit`), reset before each `TextureBudgetTest`: the limit last
  logged is static, so a test expecting a log line no longer depends on the order the tests run in.
- **Fly to: gap across the equator** (`FlyTo.isLongGap`). When the two neighbours of a gap lie on either side of the
  equator (or one on it), the gap is measured on the equator (cos 0 = 1).
- **Fly to: one or two valid positions** (`FlyTo.target`, `DEFAULT_SPAN_M`). Fewer than three valid positions (a view
  extent with a corner or two on the Earth) are flown to at their centre showing at least 100 km, not at 2 km.
- **Fly to agrees with the boundary** (`WWAnalysisToolView.canFlyTo`). For a product, Fly to is offered only if
  `boundaryOf` gives a boundary, so a full-disk geostationary scene (no edge pixel on the Earth) no longer has an
  enabled button that does nothing. The boundary needs only positions from pixels: `TerrainGeometry.positionedBand`
  (the two-way `geoCodedBand`, else the first band with a forward geo-coding) is used by `boundaryOf` and
  `productCentre`, so forward-only geo-codings fly too.
- **Go to product never throws** (`WWBaseToolView.centreOf`). A geo-coding that throws gives no centre (logged at
  FINE) instead of an exception out of the product selection listener.
- **Terrain: fallbacks stop when superseded** (`LocalDemTerrain.readGrid(..., cancelled)`). The fallback loop checks
  the load's cancellation (coarse and detail) before each fallback, not only `isInterrupted()`.
- **Terrain: folder walk on `Files.walkFileTree`** (`DemGrid.collect`). The walk takes each entry's attributes from the
  folder listing (on Windows the one `FindFirstFile`/`FindNextFile` pass per folder) instead of one
  `readAttributes` call per entry. Symbolic links are walked on their own once `Walk.follow` allows them; a junction
  (a folder that is also "other") is entered only then; cancellation is checked at every entry and stops nested walks
  too; a root that is itself a link is walked through its target. Not tested: a count of attribute reads would need an
  injected `FileSystem`, which `walkFileTree` on the default provider does not take; the existing walk tests (links,
  junction loops, cancellation, unreadable folders) pass.
- **Notice: product types that are not imagery** (`TerrainGeometry.isNotImagery`, was `isOceanFields`). The Sentinel-1
  reader writes `OCN` in `Abstracted_Metadata` and `Level-2 OCN` as the product type: both forms are accepted
  (`OCN`, or a type ending in ` OCN`). Sentinel-1 ETAD (`ETAD`) and ASAR wave mode spectra (`ASA_WVW_*`, `ASA_WVS_*`)
  get no notice either; the `ASA_WVI_1P` imagettes keep it.
- **Place Pin in multi-size products follows the transforms** (`ImageViewSyncLayer.toScenePixel`). Without a scene
  geo-coding, the geo-coded band's pixel goes through its image-to-model and model-to-scene transforms and back through
  the scene raster's (the first band of the scene raster size) scene-to-model and image-to-model transforms, so bands
  of different extents are placed right. Only where both image-to-model transforms are identity is the size ratio
  used. A pixel outside the scene raster places no pin.
- **Layers popup.** The opacity sliders' listeners read the slider that fired (`e.getSource()`), not the field the
  rebuild replaces. `ProductVisibility.setVisible` does not hide a product that is no longer in the product manager,
  so a row of a product closed while the popup is open no longer keeps it in the hidden set.

#### Known limits

- Place Pin Here in a multi-size product without scene geo-coding scales the band's pixel to the scene raster only
  where neither the band nor the scene raster has an image-to-model transform (both identity): right for bands covering
  the same area at different resolutions, not for bands of different extents without transforms.
- Not verified in a running SNAP GUI: the visuals of Tasks 3 (overview and fallback tiles), 6 (GPU colouring; the drawn
  pixel is checked only where a real GL context exists), 7 (toolbar, popups) and 9 (notice, slider, detail DEM).
- The overview is kept only for products spanning at most 16 level 0 tiles, only for 4 layers at a time
  (`ProductImageTiledLayer.MAX_RETAINED_OVERVIEWS`, given to the layers seen most recently), and is not warmed while the
  product or the Product Images layer is hidden; it is not put back into the memory cache while the product is off
  screen. A layer without a slot draws as any WorldWind layer (no coarse ancestor) until it takes one back.
- GPU colouring (parity with the baked image, kept as is by decision): NaN and infinite values are always transparent,
  and an RGB pixel is drawn only where all three channels are valid; needs `GL_ARB_texture_float` and float textures
  the driver accepts (probed once per context).
- The disk cache bypasses products not saved, products whose data changed in this session (see round 3; the change
  stays latched for the session, also after a save), products whose file changed on disk, products read with a subset,
  virtual bands and masks, rasters whose valid-pixel expression refers to masks or virtual bands, folder products, and
  colours under histogram matching or with an uncertainty band; the product key includes the shown rasters' size,
  corner/centre geo-positions, scaling, no-data and valid-pixel expression, the product's files (round 6: entry file,
  data files and a content probe), the SNAP release version and the code identity of the reader plug-in, snap-core's
  image code and the renderer. Products whose data files cannot be fingerprinted (more than 2000 files or more than
  three folder levels beside a header or manifest entry file) are not cached; a single-file format whose pixels lie in
  sibling files not named in round 6 (a GeoTIFF with an external overview, say) is identified by its entry file only.
  Tiles read through a reader that swallows its read errors (and returns zeros) are kept as they are. A product already modified when it is
  first followed (opened before the WorldWind module started) is treated as changed, and its file is identified as it is
  when first followed: a file rewritten before that is not noticed. Its identity (folder walk and content probe) is
  taken when WorldWind first asks for its key; only the entry file's length and time are noted when it is opened, so
  data files rewritten between opening and first showing it are not noticed. Only the entry file and the largest data
  file are probed for content; the other data files count by number, length, time and name. A key waits at most 30 s,
  once, for an identity still being taken; the product is not cached until it is known. Mask, vector and virtual-band data events are not
  data changes (round 4); a band edited through a virtual band's expression is. Raster data set on a band that had
  none (`setRasterData` from null) looks like a load and is not seen as an edit. A tie-point grid's discontinuity
  resolved from AUTO is noted, not latched; set by hand before it was ever resolved (AUTO to 180 or 360 without the
  data being read) it is taken for the resolve. The folder is
  `<snap.cachedir>/worldwind/product-tiles` (`SystemUtils.getCacheDir()`, by default `~/.snap/var/cache`);
  `TileDiskCache.TILING_VERSION` (now 2) is part of the product key: bump it when the tiling or the renderer changes.
  Folders of the earlier versioned layout (`v1`, `v2`) are deleted when the cache starts; tiles of an older tiling or
  SNAP version share the folder and are evicted with the others. An entry file in a subfolder other than `metadata`
  is fingerprinted with its own folder only. Switching the cache off takes effect on shown
  images at once; an edit seen once keeps the binding stale even after a save to the same file. The writer queue holds
  32 tiles; dropped writes are counted as `diskDropped`. Writing switched off by failures resumes after Clear Cache,
  after switching the cache on, or after a successful write tried every 5 minutes. The byte count covers this SNAP's writes only; another SNAP
  sharing the folder is seen at the next walk. A tile that keeps failing is retried at most every 10 minutes (the
  back-off alone decides, WorldWind's one-minute forget is off); a tile without data is not asked for again;
  an image shown again while its replacement is being built takes no overview slot until it is replaced.
- The debug overlay has no options page entry: `snap.worldwind.debugOverlay=true` in `snap.properties`.
- Terrain notice: decided from the geo-coding, `is_terrain_corrected`, the SAR test of `Abstracted_Metadata` and the
  product types that are not imagery named in round 7 (Sentinel-1 OCN and ETAD, ASAR WVW/WVS) only; other SAR
  products that are not imagery still get it.
  A product in swath geometry that was orthorectified with a DEM still gets the notice unless its reader sets the flag
  to 1; readers outside the Microwave Toolbox (and products written before the readers were fixed) keep 0 or leave it
  out. A non-SAR swath product whose `MISSION` is unset gets the notice (the test errs towards showing it); a SAR
  product read by a generic reader (`MISSION` set to the reader's format name, no radar frequency) gets none.
- Local DEM terrain: a subsampled tile is stretched by half a native pixel to its pixel edges (at most half a pixel
  out, at the tile edges); a native-resolution tile repeats its outer samples half a pixel into its neighbour, where the
  tile of the pixel is preferred within one model, but two tiles in different coarse batches (separate models) are not
  compared, so there the later model's padding may win. Coarse batches are separate elevation models, so a folder of
  512 files (the most, on a heap of 4 GB or more) adds up to 32 models to the compound model. Only tile names of Copernicus, SRTM (HGT names) and CGIAR SRTM
  are recognised; other files are still opened for the index (in the background, published every 16 headers), and each
  of them is opened again for the coarse read. A file named like a tile is trusted for its bounds and resolution;
  duplicates are found by name only (an unnamed copy of a named tile is used beside it); a finer duplicate that opens
  but holds wrong heights is used, as only a failed read or no heights falls back. SRTM 1 arc-second `.hgt`
  files (SNAP's `SRTM 1Sec HGT` zips) are not read: they must be converted to GeoTIFF first. A folder reached through
  a link whose target lies above it is searched once more below that target, then stops.
- The measure window closes when the view is floated or docked again; the WMS window opens over the view's new window
  the next time it is shown. A WMS dialog whose content moved stays reachable only until the next garbage collection
  (verified by a GC test, not in a running SNAP).
- The GPU texture cache is never set below its size when first seen (worldwind.xml `TextureCacheSize`, 500 MB): the
  budget, or the texture cache option, only raises it. Only the TextureTile memory cache follows the budget exactly.
- Polar products: a boundary that goes around a pole gets bounds reaching that pole (all longitudes), so the polar cap
  is drawn; Fly to selection centres on the pole, also with a short gap in the edge; across a long gap (over 30° of
  the equator on its parallel, or on the equator for a gap across it) it centres on the valid positions instead. A
  ring round a pole with positions for less than half of its longitudes cannot be told from a band along its parallel:
  it is flown to at the middle of its valid positions, not over the pole (tested). A product crossing the antimeridian is flown to from its unwrapped
  boundary (centre near +-180), although its layer sector still spans all longitudes.
- Tiles of a small product at a coarse level, where no two neighbouring grid nodes have a position, take their pyramid
  level from the per-pixel positions of the edge cells (never level 0 by default); no position at all takes the
  coarsest level.
- The benchmark does not read the real reference files (no reader on the module test classpath) and does not measure
  OpenGL upload.
