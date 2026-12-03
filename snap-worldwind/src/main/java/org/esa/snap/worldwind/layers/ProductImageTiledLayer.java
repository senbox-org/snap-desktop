/*
 * Copyright (C) 2026 by SkyWatch Space Applications Inc. http://www.skywatch.com
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation; either version 3 of the License, or (at your option)
 * any later version.
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
 * more details.
 *
 * You should have received a copy of the GNU General Public License along
 * with this program; if not, see http://www.gnu.org/licenses/
 */
package org.esa.snap.worldwind.layers;

import com.jogamp.opengl.util.texture.TextureData;
import com.jogamp.opengl.util.texture.awt.AWTTextureIO;
import gov.nasa.worldwind.Configuration;
import gov.nasa.worldwind.avlist.AVKey;
import gov.nasa.worldwind.avlist.AVList;
import gov.nasa.worldwind.avlist.AVListImpl;
import gov.nasa.worldwind.cache.GpuResourceCache;
import gov.nasa.worldwind.geom.Angle;
import gov.nasa.worldwind.geom.LatLon;
import gov.nasa.worldwind.geom.Sector;
import gov.nasa.worldwind.geom.Vec4;
import gov.nasa.worldwind.layers.TextureTile;
import gov.nasa.worldwind.layers.TiledImageLayer;
import gov.nasa.worldwind.render.DrawContext;
import gov.nasa.worldwind.util.TileKey;
import gov.nasa.worldwind.util.LevelSet;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.worldwind.model.GeoBounds;
import org.esa.snap.worldwind.model.ProductTileRenderer;
import org.esa.snap.worldwind.model.TileId;
import org.esa.snap.worldwind.model.TileStats;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.logging.Level;

/**
 * Tiled image layer whose tiles are rendered from a product on demand, instead of being read from a server
 * or the file cache. Tiles follow WorldWind's global tiling, so that they line up with the other layers, and
 * are kept in WorldWind's texture tile memory cache under a cache name that is unique to this layer.
 */
class ProductImageTiledLayer extends TiledImageLayer {

    static final int TILE_SIZE = 512;
    static final double LEVEL_ZERO_DELTA_DEG = 36;
    static final int MAX_LEVELS = 22;

    /**
     * Tiles waiting for the render threads at most; further requests wait for the next frame, which asks again for
     * the tiles still needed.
     */
    static final int MAX_QUEUED_TILES = 64;

    private static final AtomicInteger instanceCount = new AtomicInteger();

    /**
     * Layers that keep their overview in memory at most: each pins up to {@link GeoBounds#MAX_OVERVIEW_TILES} tiles
     * in WorldWind's shared texture memory cache, so with many products open the overviews alone would fill it.
     */
    static final int MAX_RETAINED_OVERVIEWS = 4;
    // the layers keeping their overview; a slot goes to the layer on screen most recently (see admitOverview)
    private static final Set<ProductImageTiledLayer> retainedOverviews = new LinkedHashSet<>();
    /**
     * A layer without an overview slot takes the slot of a layer that holds one only if that layer has not been on
     * screen for this long: products drawn side by side do not take each other's slots in every frame.
     */
    static volatile long onScreenGraceNanos = TimeUnit.SECONDS.toNanos(2);
    /**
     * A tile whose rendering failed (e.g. out of memory) is tried again after this long, twice as long after each
     * further failure up to {@link #MAX_FAILURE_RETRY_NANOS}; a tile without data is not.
     */
    static volatile long failureRetryNanos = TimeUnit.SECONDS.toNanos(30);
    static final long MAX_FAILURE_RETRY_NANOS = TimeUnit.MINUTES.toNanos(10);
    // the clock of the failure back-off (replaced in tests)
    static volatile LongSupplier clock = System::nanoTime;

    /**
     * Product tiles are rendered on their own threads, nearest tiles first: WorldWind's shared task service (4 threads)
     * also loads the base maps and elevations, which slow product tiles would hold up.
     */
    private static final ThreadPoolExecutor RENDER_EXECUTOR = createRenderExecutor();

    private final ProductTileRenderer renderer;
    private volatile boolean disposed;
    // tiles queued or being rendered, with the last frame that requested them: a tile requested again in the next
    // frame is not rendered twice, and a queued tile no longer requested (the view moved on) is dropped
    private final Map<TileKey, Long> pending = new ConcurrentHashMap<>();
    // frames whose requests have been sent
    private final AtomicLong frames = new AtomicLong();
    // the first render failure of the layer is logged as a warning, later ones at FINE
    private final AtomicBoolean failureLogged = new AtomicBoolean();
    // tiles put into WorldWind's texture memory cache, removed from it on disposal
    private final Set<TileKey> installedTiles = ConcurrentHashMap.newKeySet();

    // texture memory of an installed tile with its mipmap chain: 4 bytes per pixel plus a third
    static final long TILE_TEXTURE_BYTES = (long) TILE_SIZE * TILE_SIZE * 4 * 4 / 3;
    // how often the statistics are logged while tiles are being rendered
    private static final long STATS_LOG_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(10);

    private final GeoBounds bounds;
    // the overview tiles, kept for the life of the layer so that WorldWind always has an ancestor tile to draw while
    // finer tiles are rendered; only replaced on the EDT
    private volatile List<TextureTile> overviewTiles = List.of();
    // the overview was asked for while the layer was hidden: warmed when it is shown
    private volatile boolean overviewWanted;
    // the overview level has too many tiles, or is empty: the layer keeps no overview
    private volatile boolean overviewUnavailable;
    // when the layer was last drawn with its product in view (System.nanoTime), for the overview slots
    private volatile long lastOnScreen = System.nanoTime();
    // a replaced layer, still drawn until its successor is complete, asks for no more tiles
    private volatile boolean requestsSuspended;
    // tiles whose rendering failed, with when (System.nanoTime); tried again after retryDelayNanos of their failures
    private final Map<TextureTile, Long> failedTiles = new ConcurrentHashMap<>();
    // the failures in a row of each tile, forgotten when it renders
    private final Map<TileKey, Integer> failureCounts = new ConcurrentHashMap<>();
    // a layer about to be replaced was shown again: it takes no overview slot until it warms again
    private volatile boolean overviewHeld;
    // tiles selected for the frame being assembled that are still without texture; EDT only
    private int frameMissing;
    private volatile boolean viewComplete;
    // WorldWind's GPU texture cache, as seen in the last frame drawn: an overview tile whose texture is still in it is
    // not rendered again
    private volatile GpuResourceCache textureCache;

    private volatile TileStats stats = TileStats.GLOBAL;
    // shared by all layers: the global statistics are logged once per interval, not once per layer
    private static final AtomicLong lastStatsLog = new AtomicLong(System.nanoTime());

    ProductImageTiledLayer(final ProductTileRenderer renderer, final GeoBounds bounds, final double resolutionDeg) {
        super(createLevelSet(bounds, resolutionDeg));
        this.renderer = renderer;
        this.bounds = bounds;
        setUseTransparentTextures(true);
        setUseMipMaps(true);
        setPickEnabled(false);
        // level 0 tiles are rendered like any other, on a background thread. Retaining level 0 tiles would not keep
        // an ancestor in memory: WorldWind 2.2.1 stores the flag but never reads it while drawing (warmOverview does
        // that job).
        setForceLevelZeroLoads(false);
        setRetainLevelZeroTiles(false);
        keepAbsentTilesAbsent(getLevels());
    }

    /**
     * WorldWind 2.2.1 forgets an absent tile a minute after it was marked ({@code AbsentResourceList}'s try-again
     * interval, which no level parameter sets), after which the tile is requested again. Here a tile without data
     * stays without data for the life of the layer (a new colouring or data change builds a new layer), and a failed
     * tile is tried again only by {@link #retryFailedTiles}, after its own back-off: the absent lists never forget.
     * The levels are shared with the level set the layer was built from, so this holds for both.
     */
    static void keepAbsentTilesAbsent(final LevelSet levels) {
        for (int i = 0; i < levels.getNumLevels(); i++) {
            levels.getLevel(i).getAbsentTiles().setTryAgainInterval(Integer.MAX_VALUE);
        }
    }

    static int renderThreadCount() {
        return RENDER_EXECUTOR.getCorePoolSize();
    }

    // test access: waits until the shared render threads have nothing queued or running (work left by other tests)
    static boolean awaitRenderIdle(final long timeoutMillis) throws InterruptedException {
        final long end = System.currentTimeMillis() + timeoutMillis;
        while (RENDER_EXECUTOR.getActiveCount() > 0 || !RENDER_EXECUTOR.getQueue().isEmpty()) {
            if (System.currentTimeMillis() > end) {
                return false;
            }
            Thread.sleep(20);
        }
        return true;
    }

    private static ThreadPoolExecutor createRenderExecutor() {
        final int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
        final AtomicInteger threadCount = new AtomicInteger();
        return new ThreadPoolExecutor(threads, threads, 30, TimeUnit.SECONDS, new PriorityBlockingQueue<>(), runnable -> {
            final Thread thread = new Thread(runnable, "WorldWind product tiles " + threadCount.incrementAndGet());
            thread.setDaemon(true);
            thread.setPriority(Thread.MIN_PRIORITY);
            return thread;
        });
    }

    static LevelSet createLevelSet(final GeoBounds bounds, final double resolutionDeg) {
        final AVList params = new AVListImpl();
        params.setValue(AVKey.TILE_WIDTH, TILE_SIZE);
        params.setValue(AVKey.TILE_HEIGHT, TILE_SIZE);
        // unique, so that tiles of another image (or of new colours) are never taken from the memory cache
        params.setValue(AVKey.DATA_CACHE_NAME, "SNAP/ProductImage/" + instanceCount.incrementAndGet());
        params.setValue(AVKey.DATASET_NAME, "productImage");
        params.setValue(AVKey.FORMAT_SUFFIX, ".png");
        final int numLevels = GeoBounds.numLevels(resolutionDeg, LEVEL_ZERO_DELTA_DEG, TILE_SIZE, MAX_LEVELS);
        params.setValue(AVKey.NUM_LEVELS, numLevels);
        // no tiles are rendered for levels at which the product would be a speck; the overview level is never empty
        params.setValue(AVKey.NUM_EMPTY_LEVELS,
                        Math.min(GeoBounds.emptyLevels(bounds, LEVEL_ZERO_DELTA_DEG, TILE_SIZE),
                                 GeoBounds.overviewLevel(bounds, LEVEL_ZERO_DELTA_DEG, numLevels)));
        params.setValue(AVKey.LEVEL_ZERO_TILE_DELTA,
                        new LatLon(Angle.fromDegrees(LEVEL_ZERO_DELTA_DEG), Angle.fromDegrees(LEVEL_ZERO_DELTA_DEG)));
        params.setValue(AVKey.TILE_ORIGIN, new LatLon(Angle.NEG90, Angle.NEG180));
        params.setValue(AVKey.SECTOR, Sector.fromDegrees(bounds.minLat, bounds.maxLat, bounds.minLon, bounds.maxLon));
        // a tile without data stays without data; a tile whose rendering failed is tried again after its back-off
        // (see retryFailedTiles). WorldWind's own one-minute forget is switched off by keepAbsentTilesAbsent
        params.setValue(AVKey.MAX_ABSENT_TILE_ATTEMPTS, 1);
        params.setValue(AVKey.MIN_ABSENT_TILE_CHECK_INTERVAL, Integer.MAX_VALUE);
        return new LevelSet(params);
    }

    @Override
    public void dispose() {
        // pending render tasks see the flag and drop their tile
        disposed = true;
        overviewTiles = List.of();
        synchronized (retainedOverviews) {
            retainedOverviews.remove(this);
        }
        // the tiles of a replaced image (e.g. after every colour change) would otherwise occupy WorldWind's shared
        // texture cache until evicted, pushing out the tiles still shown
        for (TileKey key : installedTiles) {
            TextureTile.getMemoryCache().remove(key);
            if (installedTiles.remove(key)) {
                stats.addTextureBytes(-tileTextureBytes());
            }
        }
        super.dispose();
    }

    /**
     * A hidden layer requests no tiles, so tiles queued before it was hidden would never become stale: they are
     * dropped here instead of rendering in the shared queue.
     */
    @Override
    public void setEnabled(final boolean enabled) {
        setEnabled(enabled, true);
    }

    /**
     * @param warm false for a layer about to be replaced (a new image of its product is being built): shown again, it
     *             neither warms its overview nor takes an overview slot back, as its successor will need them
     */
    void setEnabled(final boolean enabled, final boolean warm) {
        if (!enabled) {
            frames.addAndGet(2);
        }
        final boolean shown = enabled && !isEnabled();
        super.setEnabled(enabled);
        if (!enabled) {
            // a hidden layer draws nothing: its slot goes to a layer that is seen
            releaseOverview(this);
        }
        if (shown && !warm) {
            overviewHeld = true;
        } else if (shown && overviewWanted && overviewTiles.isEmpty()) {
            warmOverview();
        }
    }

    /**
     * Queues the tiles of the product's overview (see {@link GeoBounds#overviewLevel}) before all other tiles, and
     * keeps them for the life of the layer.
     * <p>
     * WorldWind 2.2.1 draws a tile without texture with the texture of its nearest ancestor in memory, and nothing
     * when there is none ({@code TiledImageLayer.addTile} and {@code addTileOrDescendants}, see
     * docs/WorldWind-Review.md, section 7e). The overview is that ancestor: once rendered, zooming in shows a coarse
     * image at once instead of a blank one. The tiles bypass the queue limit and are never dropped as stale, as no
     * frame asks for them.
     * <p>
     * A hidden layer warms its overview when it is shown. At most {@link #MAX_RETAINED_OVERVIEWS} layers keep theirs
     * (see {@link #admitOverview}); a layer without a slot is drawn as WorldWind draws any other layer, and takes a
     * slot again once one is free (see {@link #keepOverview}). A replaced layer that is still drawn warms nothing.
     */
    void warmOverview() {
        if (disposed || requestsSuspended) {
            return;
        }
        overviewWanted = true;
        overviewHeld = false;
        if (!isEnabled()) {
            return;
        }
        final List<TextureTile> tiles = createOverviewTiles();
        if (tiles.isEmpty()) {
            return;
        }
        lastOnScreen = System.nanoTime();
        admitOverview(this, true);
        installOverview(tiles);
    }

    /**
     * The tiles of the overview level; tiles still in WorldWind's memory cache (from an earlier slot of this layer)
     * are taken from there. Empty if the layer keeps no overview.
     */
    private List<TextureTile> createOverviewTiles() {
        final int level = GeoBounds.overviewLevel(bounds, LEVEL_ZERO_DELTA_DEG, getLevels().getNumLevels());
        final double delta = LEVEL_ZERO_DELTA_DEG / (1L << level);
        final int[] range = GeoBounds.tileRange(bounds, delta);
        final int count = (range[1] - range[0] + 1) * (range[3] - range[2] + 1);
        if (count > GeoBounds.MAX_OVERVIEW_TILES || getLevels().isLevelEmpty(level)) {
            // a product spanning most longitudes even at level 0: its tiles are left to the frames that need them
            overviewUnavailable = true;
            return List.of();
        }
        final List<TextureTile> tiles = new ArrayList<>(count);
        for (int row = range[0]; row <= range[1]; row++) {
            for (int column = range[2]; column <= range[3]; column++) {
                final Sector sector = Sector.fromDegrees(-90 + row * delta, -90 + (row + 1) * delta,
                                                         -180 + column * delta, -180 + (column + 1) * delta);
                final TextureTile tile = new TextureTile(sector, getLevels().getLevel(level), row, column);
                final Object cached = TextureTile.getMemoryCache().getObject(tile.getTileKey());
                tiles.add(cached instanceof TextureTile && installedTiles.contains(tile.getTileKey()) ?
                                  (TextureTile) cached : tile);
            }
        }
        return tiles;
    }

    /**
     * Keeps the overview tiles and renders those without texture data; a tile taken from the memory cache may have
     * its texture on the GPU, which {@link #keepOverview} checks in the next frame. A tile that left the memory cache
     * while its texture stayed in WorldWind's GPU texture cache (which is keyed by the tile key) is put back instead
     * of being rendered again.
     */
    private void installOverview(final List<TextureTile> tiles) {
        overviewTiles = List.copyOf(tiles);
        final GpuResourceCache textures = textureCache;
        for (TextureTile tile : tiles) {
            final TileKey key = tile.getTileKey();
            // a tile taken from the memory cache is the one installed there
            if (TextureTile.getMemoryCache().getObject(key) == tile) {
                continue;
            }
            if (textures != null && installedTiles.contains(key) && tile.getTexture(textures) != null &&
                    putBack(key, tile)) {
                continue;
            }
            submitOverview(tile);
        }
    }

    /**
     * Puts an installed tile back into WorldWind's memory cache, unless a render thread forgot it meanwhile (its tile
     * failed or turned out empty): the cache then does not keep a tile the layer no longer counts, which disposal
     * would leave behind.
     *
     * @return true if the tile is in the memory cache and installed
     */
    private boolean putBack(final TileKey key, final TextureTile tile) {
        TextureTile.getMemoryCache().add(key, tile);
        if (installedTiles.contains(key)) {
            return true;
        }
        TextureTile.getMemoryCache().remove(key);
        return false;
    }

    /**
     * Gives a layer an overview slot. With all slots taken, the slot of a hidden, replaced or disposed layer is
     * taken first, then that of the layer seen least recently.
     *
     * @param force true for a layer warming a new overview, which always gets a slot; false for a layer taking a slot
     *              back, which only takes that of a layer not seen for {@link #onScreenGraceNanos}
     * @return true if the layer has a slot
     */
    private static boolean admitOverview(final ProductImageTiledLayer layer, final boolean force) {
        ProductImageTiledLayer released = null;
        synchronized (retainedOverviews) {
            if (!retainedOverviews.contains(layer) && retainedOverviews.size() >= MAX_RETAINED_OVERVIEWS) {
                ProductImageTiledLayer victim = null;
                for (ProductImageTiledLayer holder : retainedOverviews) {
                    if (!holder.isSeeable()) {
                        victim = holder;
                        break;
                    }
                    if (victim == null || holder.lastOnScreen < victim.lastOnScreen) {
                        victim = holder;
                    }
                }
                if (victim == null || !force && victim.isSeeable() &&
                        System.nanoTime() - victim.lastOnScreen < onScreenGraceNanos) {
                    return false;
                }
                retainedOverviews.remove(victim);
                released = victim;
            }
            retainedOverviews.add(layer);
        }
        if (released != null) {
            // its tiles stay in the memory cache until evicted, but are no longer put back
            released.overviewTiles = List.of();
        }
        return true;
    }

    private static void releaseOverview(final ProductImageTiledLayer layer) {
        synchronized (retainedOverviews) {
            retainedOverviews.remove(layer);
        }
        layer.overviewTiles = List.of();
    }

    /**
     * Shown, still asking for tiles, and not disposed.
     */
    private boolean isSeeable() {
        return !disposed && !requestsSuspended && isEnabled();
    }

    /**
     * True if an overview tile is still to be rendered: the layer is shown, asks for tiles and keeps it.
     */
    private boolean wantsOverviewTile(final TextureTile tile) {
        return !requestsSuspended && isEnabled() && overviewTiles.contains(tile);
    }

    boolean hasOverviewSlot() {
        synchronized (retainedOverviews) {
            return retainedOverviews.contains(this);
        }
    }

    List<TextureTile> getOverviewTiles() {
        return overviewTiles;
    }

    private void submitOverview(final TextureTile tile) {
        if (pending.putIfAbsent(tile.getTileKey(), frames.get()) == null) {
            stats.count("queued");
            RENDER_EXECUTOR.execute(createOverviewTask(tile));
        }
    }

    /**
     * Keeps the rendered overview tiles where WorldWind looks for ancestors. WorldWind's memory cache may evict a tile
     * that waits for its first draw, and its texture cache may evict a drawn tile's texture (after which the tile has
     * no texture data either, see {@code TextureTile.setTexture}): the first is put back, the second rendered again.
     *
     * Nothing is put back while the product is off screen, so that the overviews of products out of view do not
     * hold the memory cache that the tiles in view need.
     *
     * @param dc the frame's draw context, or null to only restore the memory cache
     */
    void keepOverview(final DrawContext dc) {
        if (disposed || requestsSuspended || !isEnabled()) {
            return;
        }
        retryFailedTiles();
        if (dc != null && dc.getTextureCache() != null) {
            textureCache = dc.getTextureCache();
        }
        final Sector visible = dc != null ? dc.getVisibleSector() : null;
        if (visible != null && !visible.intersects(getLevels().getSector())) {
            return;
        }
        lastOnScreen = System.nanoTime();
        if (overviewWanted && !overviewHeld && !overviewUnavailable && overviewTiles.isEmpty() &&
                admitOverview(this, false)) {
            // the slot was taken by another layer while this one was out of view, and is free again
            final List<TextureTile> tiles = createOverviewTiles();
            if (tiles.isEmpty()) {
                releaseOverview(this);
            } else {
                installOverview(tiles);
            }
        }
        for (TextureTile tile : overviewTiles) {
            final TileKey key = tile.getTileKey();
            if (getLevels().isResourceAbsent(tile)) {
                continue; // without data, or failed and not yet due again (see retryFailedTiles)
            }
            if (!installedTiles.contains(key)) {
                // a failed tile due again, or one whose task was dropped; not while it is queued or rendered
                if (!pending.containsKey(key)) {
                    submitOverview(tile);
                }
                continue;
            }
            final boolean hasTexture = tile.getTextureData() != null ||
                    (dc != null && dc.getTextureCache() != null && tile.getTexture(dc.getTextureCache()) != null);
            if (hasTexture) {
                if (!TextureTile.getMemoryCache().contains(key)) {
                    putBack(key, tile);
                }
            } else if (!pending.containsKey(key)) {
                submitOverview(tile);
            }
        }
    }

    @Override
    public void render(final DrawContext dc) {
        keepOverview(dc);
        super.render(dc);
    }

    /**
     * True if every tile WorldWind selected for the last frame drawn had its own texture, rather than an ancestor's
     * or none; tiles without data do not count. False before the first frame.
     */
    public boolean isViewComplete() {
        return viewComplete;
    }

    /**
     * {@code TiledImageLayer.draw} selects the tiles of a frame here, before drawing them.
     */
    @Override
    protected void assembleTiles(final DrawContext dc) {
        frameStarted();
        super.assembleTiles(dc);
        frameFinished();
    }

    /**
     * {@code TiledImageLayer.addTileOrDescendants} calls this for every tile meeting the render criteria: the tiles
     * of the view at the resolution it needs, whether their texture is in memory or not.
     */
    @Override
    protected void addTile(final DrawContext dc, final TextureTile tile) {
        super.addTile(dc, tile);
        tileSelected(dc, tile);
    }

    void frameStarted() {
        frameMissing = 0;
    }

    void tileSelected(final DrawContext dc, final TextureTile tile) {
        if (!tile.isTextureInMemory(dc.getTextureCache()) && !getLevels().isResourceAbsent(tile)) {
            frameMissing++;
        }
    }

    void frameFinished() {
        viewComplete = frameMissing == 0;
    }

    /**
     * For a layer that is replaced but still drawn: it draws the tiles it has and asks for no others.
     */
    void suspendRequests() {
        requestsSuspended = true;
        // its successor needs the slot; the tiles it has stay in the memory cache until evicted
        releaseOverview(this);
    }

    /**
     * Lets tiles whose rendering failed be requested again once {@link #failureRetryNanos} has passed: a failure such
     * as running out of memory may not happen again.
     */
    void retryFailedTiles() {
        if (failedTiles.isEmpty()) {
            return;
        }
        final long now = clock.getAsLong();
        failedTiles.forEach((tile, failedAt) -> {
            if (now - failedAt >= retryDelayNanos(failureCount(tile)) && failedTiles.remove(tile, failedAt)) {
                getLevels().unmarkResourceAbsent(tile);
            }
        });
    }

    /**
     * How long a tile that failed this many times in a row waits: {@link #failureRetryNanos}, doubled for each
     * further failure, at most {@link #MAX_FAILURE_RETRY_NANOS}; a tile that always fails costs little.
     */
    static long retryDelayNanos(final int failures) {
        final long base = failureRetryNanos;
        final int doublings = Math.max(0, Math.min(failures - 1, 20));
        return Math.min(MAX_FAILURE_RETRY_NANOS, base << doublings);
    }

    /**
     * The failures in a row of a tile (for tests).
     */
    int failureCount(final TextureTile tile) {
        return failureCounts.getOrDefault(tile.getTileKey(), 0);
    }

    void setStats(final TileStats stats) {
        this.stats = stats;
    }

    boolean isDisposed() {
        return disposed;
    }

    @Override
    protected void requestTexture(final DrawContext dc, final TextureTile tile) {
        if (disposed || requestsSuspended) {
            return;
        }
        final Vec4 centroid = tile.getCentroidPoint(dc.getGlobe());
        final Vec4 referencePoint = getReferencePoint(dc);
        final double priority = referencePoint != null ? centroid.distanceTo3(referencePoint) : 0.0;
        getRequestQ().add(createRenderTask(tile, priority));
    }

    @Override
    protected void forceTextureLoad(final TextureTile tile) {
        // tiles are only rendered on background threads
    }

    @Override
    protected void sendRequests() {
        for (Runnable task = getRequestQ().poll(); task != null; task = getRequestQ().poll()) {
            submit(task);
        }
        frames.incrementAndGet();
    }

    /**
     * Queues a tile requested in the current frame, or notes that a queued tile is still needed. Beyond
     * {@link #MAX_QUEUED_TILES} the request is dropped; it is made again in the next frame if still needed.
     */
    void submit(final Runnable task) {
        if (!(task instanceof RenderTask)) {
            return;
        }
        final TileKey key = ((RenderTask) task).tile.getTileKey();
        final long frame = frames.get();
        if (pending.replace(key, frame) != null) {
            return; // queued or being rendered
        }
        if (RENDER_EXECUTOR.getQueue().size() < MAX_QUEUED_TILES) {
            if (pending.putIfAbsent(key, frame) == null) {
                stats.count("queued");
                RENDER_EXECUTOR.execute(task);
            }
        } else {
            stats.count("dropped");
        }
    }

    /**
     * True if a queued tile was not requested by the last frame drawn: the view has moved on and does not need it.
     */
    boolean isStale(final TextureTile tile) {
        final Long requested = pending.get(tile.getTileKey());
        return requested != null && requested < frames.get() - 1;
    }

    /**
     * Counts a frame as drawn, as {@link #sendRequests()} does (for tests).
     */
    void frameDrawn() {
        frames.incrementAndGet();
    }

    /**
     * Renders a tile and makes it available to the layer.
     *
     * @return true if the tile has data
     */
    boolean loadTile(final TextureTile tile) {
        final Object content = renderContent(tile);
        if (content == null) {
            stats.count("absent");
            getLevels().markResourceAbsent(tile);
            forgetInstalled(tile.getTileKey());
            return false;
        }
        if (disposed) {
            return false;
        }
        final long uploadStart = System.nanoTime();
        try {
            installContent(tile, content);
        } catch (RuntimeException | Error e) {
            // the texture may be in WorldWind's cache already, where nothing of this layer would remove it
            if (TextureTile.getMemoryCache().getObject(tile.getTileKey()) == tile) {
                TextureTile.getMemoryCache().remove(tile.getTileKey());
            }
            throw e;
        }
        stats.time(TileStats.Stage.UPLOAD, System.nanoTime() - uploadStart);
        // a tile installed again replaces its texture in the cache, so it is counted once
        if (installedTiles.add(tile.getTileKey())) {
            stats.addTextureBytes(tileTextureBytes());
        }
        if (disposed) {
            // disposed while the texture was installed
            TextureTile.getMemoryCache().remove(tile.getTileKey());
            if (installedTiles.remove(tile.getTileKey())) {
                stats.addTextureBytes(-tileTextureBytes());
            }
            return false;
        }
        failureCounts.remove(tile.getTileKey());
        stats.count("rendered");
        return true;
    }

    boolean hasInstalledTile(final TileKey key) {
        return installedTiles.contains(key);
    }

    /**
     * The renderer of the coloured tiles; null for a layer that renders other content.
     */
    ProductTileRenderer getRenderer() {
        return renderer;
    }

    /**
     * What a tile's texture is made from, rendered on a render thread: the coloured image here.
     *
     * @return the content, or null if the tile has no data
     */
    Object renderContent(final TextureTile tile) {
        return renderTile(tile);
    }

    /**
     * Makes rendered content the tile's texture data, as {@link #renderContent} returned it.
     */
    void installContent(final TextureTile tile, final Object content) {
        installTexture(tile, (BufferedImage) content);
    }

    /**
     * The texture memory of an installed tile, as counted in the statistics.
     */
    long tileTextureBytes() {
        return TILE_TEXTURE_BYTES;
    }

    BufferedImage renderTile(final TextureTile tile) {
        return renderer.render(tileId(tile), tile.getSector().getMinLatitude().degrees,
                               tile.getSector().getMaxLatitude().degrees, tile.getSector().getMinLongitude().degrees,
                               tile.getSector().getMaxLongitude().degrees, tile.getWidth(), tile.getHeight());
    }

    /**
     * The tiling is fixed by the product's geo-coding, so the id finds the geometry of a previous colouring.
     */
    static TileId tileId(final TextureTile tile) {
        return new TileId(tile.getLevelNumber(), tile.getRow(), tile.getColumn(), tile.getWidth(), tile.getHeight());
    }

    /**
     * Turns a rendered tile into texture data for WorldWind (needs the OpenGL profile; replaced in tests).
     */
    void installTexture(final TextureTile tile, final BufferedImage image) {
        final TextureData textureData = AWTTextureIO.newTextureData(Configuration.getMaxCompatibleGLProfile(),
                                                                     image, isUseMipMaps());
        tile.setTextureData(textureData);
        TextureTile.getMemoryCache().add(tile.getTileKey(), tile);
    }

    /**
     * A tile rendered before (an overview tile rendered again) that now has no data or failed: it no longer counts as
     * installed, and its old texture is not drawn.
     */
    private void forgetInstalled(final TileKey key) {
        if (installedTiles.remove(key)) {
            TextureTile.getMemoryCache().remove(key);
            stats.addTextureBytes(-tileTextureBytes());
        }
    }

    void renderFailed(final TextureTile tile, final Throwable e) {
        getLevels().markResourceAbsent(tile);
        failureCounts.merge(tile.getTileKey(), 1, Integer::sum);
        failedTiles.put(tile, clock.getAsLong());
        forgetInstalled(tile.getTileKey());
        // counted once the tile is handled, so that a reader of the statistics sees its final state
        stats.count("failed");
        // a systematic failure would otherwise leave the image blank without trace in the log
        final Level level = failureLogged.compareAndSet(false, true) ? Level.WARNING : Level.FINE;
        SystemUtils.LOG.log(level, "WorldWind: unable to render a tile of the product image " + getName() +
                                   (level == Level.WARNING ? " (further failures of this image are logged at FINE)" : ""), e);
    }

    RenderTask createRenderTask(final TextureTile tile) {
        return createRenderTask(tile, 0.0);
    }

    RenderTask createRenderTask(final TextureTile tile, final double priority) {
        return new RenderTask(tile, priority, this, false);
    }

    RenderTask createOverviewTask(final TextureTile tile) {
        return new RenderTask(tile, -1, this, true);
    }

    /**
     * Logs the global statistics at FINE at most every 10 seconds; called after a tile was handled, so that nothing runs
     * while the layer is idle.
     */
    void logStatsIfDue() {
        if (!SystemUtils.LOG.isLoggable(Level.FINE)) {
            return;
        }
        final long now = System.nanoTime();
        final long last = lastStatsLog.get();
        if (now - last >= STATS_LOG_INTERVAL_NANOS && lastStatsLog.compareAndSet(last, now)) {
            SystemUtils.LOG.log(Level.FINE, "WorldWind tile statistics: " + TileStats.GLOBAL.summary());
        }
    }

    static class RenderTask implements Runnable, Comparable<RenderTask> {

        private final TextureTile tile;
        // the distance from the eye when requested, -1 for an overview tile; fixed, as the executor's queue orders by it
        private final double priority;
        private final ProductImageTiledLayer layer;
        // overview tiles are not requested by frames, so they are never stale
        private final boolean overview;

        RenderTask(final TextureTile tile, final double priority, final ProductImageTiledLayer layer,
                   final boolean overview) {
            this.tile = tile;
            this.priority = priority;
            this.layer = layer;
            this.overview = overview;
        }

        int getLevel() {
            return tile.getLevelNumber();
        }

        double getPriority() {
            return priority;
        }

        @Override
        public void run() {
            try {
                if (Thread.currentThread().isInterrupted() || layer.isDisposed()) {
                    return;
                }
                // an overview tile of a layer hidden or without its slot since it was queued is not needed now
                if (overview ? !layer.wantsOverviewTile(tile) : layer.isStale(tile)) {
                    layer.stats.count("dropped");
                    return;
                }
                if (layer.loadTile(tile) && !layer.isDisposed()) {
                    layer.firePropertyChange(AVKey.LAYER, null, layer);
                }
            } catch (Throwable e) {
                // also errors such as OutOfMemoryError: the tile is marked absent instead of being requested again in
                // every frame, and tried again after failureRetryNanos. A product closed while its tile was rendered is
                // not an error.
                if (!layer.isDisposed()) {
                    layer.renderFailed(tile, e);
                }
            } finally {
                layer.pending.remove(tile.getTileKey());
                layer.logStatsIfDue();
            }
        }

        /**
         * Overview tiles first, then coarser levels before finer ones, then the nearest first: a view fills in from
         * coarse to fine instead of showing its nearest fine tiles in an otherwise empty frame.
         */
        @Override
        public int compareTo(final RenderTask that) {
            if (this.overview != that.overview) {
                return this.overview ? -1 : 1;
            }
            final int byLevel = Integer.compare(this.getLevel(), that.getLevel());
            return byLevel != 0 ? byLevel : Double.compare(this.priority, that.priority);
        }

        @Override
        public boolean equals(final Object o) {
            // requests for the same tile are merged by WorldWind's task service
            return o instanceof RenderTask && tile.equals(((RenderTask) o).tile);
        }

        @Override
        public int hashCode() {
            return tile.hashCode();
        }
    }
}
