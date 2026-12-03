package org.esa.snap.worldwind.layers;

import com.bc.ceres.annotation.STTM;
import com.jogamp.opengl.util.texture.TextureData;
import gov.nasa.worldwind.cache.GpuResourceCache;
import gov.nasa.worldwind.geom.Sector;
import gov.nasa.worldwind.layers.TextureTile;
import gov.nasa.worldwind.render.DrawContext;
import org.esa.snap.worldwind.model.GeoBounds;
import org.esa.snap.worldwind.model.ProductTileRenderer;
import org.esa.snap.worldwind.model.TileId;
import org.esa.snap.worldwind.model.TileStats;
import org.junit.Test;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.fail;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The tile loading of the full-resolution image layer, without OpenGL: the texture step is replaced.
 */
public class ProductImageTiledLayerTest {

    private static class TestLayer extends ProductImageTiledLayer {
        final List<TextureTile> installed = new ArrayList<>();

        TestLayer(final ProductTileRenderer renderer) {
            super(renderer, new GeoBounds(45, 46, 10, 11), 0.01);
        }

        @Override
        void installTexture(final TextureTile tile, final BufferedImage image) {
            installed.add(tile);
        }
    }

    private static TextureTile tile(final ProductImageTiledLayer layer, final int row, final int column) {
        // level zero tiles are 36 degrees from -90, -180
        final double delta = ProductImageTiledLayer.LEVEL_ZERO_DELTA_DEG;
        return new TextureTile(Sector.fromDegrees(-90 + row * delta, -90 + (row + 1) * delta,
                                                  -180 + column * delta, -180 + (column + 1) * delta),
                               layer.getLevels().getFirstLevel(), row, column);
    }

    private static ProductTileRenderer renderer(final BufferedImage result) {
        final ProductTileRenderer renderer = mock(ProductTileRenderer.class);
        when(renderer.render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt())).thenReturn(result);
        return renderer;
    }

    @Test
    public void testRenderedTileIsInstalledAndRedrawn() {
        final TestLayer layer = new TestLayer(renderer(new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB)));
        final AtomicInteger redraws = new AtomicInteger();
        layer.addPropertyChangeListener(evt -> redraws.incrementAndGet());
        final TextureTile tile = tile(layer, 3, 5);

        layer.createRenderTask(tile).run();

        assertEquals(1, layer.installed.size());
        assertEquals(1, redraws.get());
        assertFalse(layer.getLevels().isResourceAbsent(tile));
    }

    @Test
    public void testTileWithoutDataIsMarkedAbsent() {
        final TestLayer layer = new TestLayer(renderer(null));
        final TextureTile tile = tile(layer, 3, 5);

        layer.createRenderTask(tile).run();

        assertTrue(layer.installed.isEmpty());
        assertTrue(layer.getLevels().isResourceAbsent(tile));
    }

    @Test
    public void testRenderFailureIsMarkedAbsent() {
        final ProductTileRenderer renderer = mock(ProductTileRenderer.class);
        when(renderer.render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt()))
                .thenThrow(new IllegalStateException("broken colour palette"));
        final TestLayer layer = new TestLayer(renderer);
        final TextureTile tile = tile(layer, 3, 5);

        layer.createRenderTask(tile).run();

        assertTrue(layer.installed.isEmpty());
        assertTrue(layer.getLevels().isResourceAbsent(tile));
        // the second failure is quieter, but handled the same way
        final TextureTile other = tile(layer, 3, 6);
        layer.createRenderTask(other).run();
        assertTrue(layer.getLevels().isResourceAbsent(other));
    }

    @Test
    @STTM("SNAP-4380")
    public void testTileIsRenderedUnderItsTileId() {
        final ProductTileRenderer renderer = renderer(new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB));
        final TestLayer layer = new TestLayer(renderer);

        layer.createRenderTask(tile(layer, 3, 5)).run();

        // the id keys the geometry cache shared with the images of other colours
        verify(renderer).render(eq(new TileId(0, 3, 5, 512, 512)), eq(-90 + 3 * 36.0), eq(-90 + 4 * 36.0),
                                eq(-180 + 5 * 36.0), eq(-180 + 6 * 36.0), eq(512), eq(512));
    }

    @Test
    public void testDisposedLayerRendersNothing() {
        final ProductTileRenderer renderer = renderer(new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB));
        final TestLayer layer = new TestLayer(renderer);
        layer.dispose();

        layer.createRenderTask(tile(layer, 3, 5)).run();

        verify(renderer, never()).render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt());
        assertTrue(layer.installed.isEmpty());
    }

    @Test
    public void testFailureAfterDisposalIsNotAnError() {
        final ProductTileRenderer renderer = mock(ProductTileRenderer.class);
        final TestLayer[] layer = new TestLayer[1];
        when(renderer.render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt())).thenAnswer(i -> {
            // the product is closed while the tile is rendered
            layer[0].dispose();
            throw new IllegalStateException("raster disposed");
        });
        layer[0] = new TestLayer(renderer);
        final TextureTile tile = tile(layer[0], 3, 5);

        layer[0].createRenderTask(tile).run();

        assertFalse(layer[0].getLevels().isResourceAbsent(tile));
    }

    @Test
    public void testErrorMarksTheTileAbsent() {
        final ProductTileRenderer renderer = mock(ProductTileRenderer.class);
        when(renderer.render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt()))
                .thenThrow(new OutOfMemoryError("Java heap space"));
        final TestLayer layer = new TestLayer(renderer);
        final TextureTile tile = tile(layer, 3, 5);

        layer.createRenderTask(tile).run();

        // not requested again in every frame
        assertTrue(layer.getLevels().isResourceAbsent(tile));
    }

    /**
     * Occupies every render thread until the returned latch is released. Returns once all of them are blocked:
     * otherwise the threads may take tiles queued by the test first (they sort as early as the blockers) and keep the
     * queue short.
     */
    private static CountDownLatch blockRenderThreads() throws InterruptedException {
        // the render threads are shared: tiles left by earlier tests (or a slow machine) must finish first, or the
        // blockers below cannot take every thread
        ProductImageTiledLayer.awaitRenderIdle(30000);
        final int threads = ProductImageTiledLayer.renderThreadCount();
        final CountDownLatch started = new CountDownLatch(threads);
        final CountDownLatch release = new CountDownLatch(1);
        final ProductTileRenderer blocking = mock(ProductTileRenderer.class);
        when(blocking.render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt())).thenAnswer(i -> {
            started.countDown();
            release.await(10, TimeUnit.SECONDS);
            return null;
        });
        final TestLayer blocker = new TestLayer(blocking);
        for (int column = 0; column < threads; column++) {
            blocker.submit(blocker.createRenderTask(tile(blocker, 0, column)));
        }
        if (!started.await(10, TimeUnit.SECONDS)) {
            release.countDown();
            throw new AssertionError("the render threads are busy elsewhere");
        }
        return release;
    }

    private static void awaitRenders(final AtomicInteger renders, final int count) throws InterruptedException {
        final long end = System.currentTimeMillis() + 10000;
        while (renders.get() < count && System.currentTimeMillis() < end) {
            Thread.sleep(20);
        }
    }

    @Test
    public void testQueuedTileNoLongerRequestedIsDropped() throws Exception {
        final AtomicInteger renders = new AtomicInteger();
        final ProductTileRenderer renderer = mock(ProductTileRenderer.class);
        when(renderer.render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt())).thenAnswer(i -> {
            renders.incrementAndGet();
            return null;
        });
        final TestLayer layer = new TestLayer(renderer);
        final TextureTile tile = tile(layer, 3, 5);

        final CountDownLatch release = blockRenderThreads();
        layer.submit(layer.createRenderTask(tile));
        // the view moved: two frames drawn without asking for the tile
        layer.frameDrawn();
        layer.frameDrawn();
        release.countDown();
        Thread.sleep(500);
        assertEquals("dropped", 0, renders.get());

        // asked for again later, it is rendered
        layer.submit(layer.createRenderTask(tile));
        awaitRenders(renders, 1);
        assertEquals(1, renders.get());
    }

    @Test
    public void testQueuedTileStillRequestedIsRendered() throws Exception {
        final AtomicInteger renders = new AtomicInteger();
        final ProductTileRenderer renderer = mock(ProductTileRenderer.class);
        when(renderer.render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt())).thenAnswer(i -> {
            renders.incrementAndGet();
            return null;
        });
        final TestLayer layer = new TestLayer(renderer);
        final TextureTile tile = tile(layer, 3, 5);

        final CountDownLatch release = blockRenderThreads();
        layer.submit(layer.createRenderTask(tile));
        layer.frameDrawn();
        // the next frame still needs it
        layer.submit(layer.createRenderTask(tile));
        layer.frameDrawn();
        release.countDown();
        awaitRenders(renders, 1);
        assertEquals(1, renders.get());
    }

    @Test
    @STTM("SNAP-4380")
    public void testHidingTheLayerDropsItsQueuedTiles() throws Exception {
        final AtomicInteger renders = new AtomicInteger();
        final ProductTileRenderer renderer = mock(ProductTileRenderer.class);
        when(renderer.render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt())).thenAnswer(i -> {
            renders.incrementAndGet();
            return null;
        });
        final TestLayer layer = new TestLayer(renderer);
        final TextureTile tile = tile(layer, 3, 5);

        final CountDownLatch release = blockRenderThreads();
        layer.submit(layer.createRenderTask(tile));
        // a hidden layer draws no frames, so the tile would otherwise never become stale
        layer.setEnabled(false);
        release.countDown();
        Thread.sleep(500);
        assertEquals("dropped", 0, renders.get());

        // shown again and asked for, it is rendered
        layer.setEnabled(true);
        layer.submit(layer.createRenderTask(tile));
        awaitRenders(renders, 1);
        assertEquals(1, renders.get());
    }

    @Test
    @STTM("SNAP-4380")
    public void testDisposalRemovesTheTilesFromTheTextureCache() {
        final ProductImageTiledLayer layer = new ProductImageTiledLayer(
                renderer(new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB)), new GeoBounds(45, 46, 10, 11), 0.01) {
            @Override
            void installTexture(final TextureTile tile, final BufferedImage image) {
                // as the real one, without the OpenGL texture data
                TextureTile.getMemoryCache().add(tile.getTileKey(), tile);
            }
        };
        final TextureTile tile = tile(layer, 3, 5);
        layer.createRenderTask(tile).run();
        assertTrue(layer.hasInstalledTile(tile.getTileKey()));
        assertTrue(TextureTile.getMemoryCache().contains(tile.getTileKey()));

        layer.dispose();

        assertFalse(TextureTile.getMemoryCache().contains(tile.getTileKey()));
        assertFalse(layer.hasInstalledTile(tile.getTileKey()));
    }

    @Test
    public void testATileRequestedAgainIsRenderedOnce() throws Exception {
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger renders = new AtomicInteger();
        final ProductTileRenderer renderer = mock(ProductTileRenderer.class);
        when(renderer.render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt())).thenAnswer(i -> {
            renders.incrementAndGet();
            release.await(10, TimeUnit.SECONDS);
            return null;
        });
        final TestLayer layer = new TestLayer(renderer);
        final TextureTile tile = tile(layer, 3, 5);

        // the same tile asked for in two frames while it is still being rendered
        layer.submit(layer.createRenderTask(tile));
        Thread.sleep(200);
        layer.submit(layer.createRenderTask(tile));
        release.countDown();
        final long end = System.currentTimeMillis() + 10000;
        while (!layer.getLevels().isResourceAbsent(tile) && System.currentTimeMillis() < end) {
            Thread.sleep(20);
        }
        Thread.sleep(200);
        assertEquals(1, renders.get());

        // once done, it can be requested again
        layer.getLevels().unmarkResourceAbsent(tile);
        layer.submit(layer.createRenderTask(tile));
        final long end2 = System.currentTimeMillis() + 10000;
        while (renders.get() < 2 && System.currentTimeMillis() < end2) {
            Thread.sleep(20);
        }
        assertEquals(2, renders.get());
    }

    @Test
    @STTM("SNAP-4380")
    public void testStatsOfARenderedTile() {
        final TileStats stats = new TileStats();
        final TestLayer layer = new TestLayer(renderer(new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB)));
        layer.setStats(stats);

        layer.submit(layer.createRenderTask(tile(layer, 3, 5)));
        final long end = System.currentTimeMillis() + 10000;
        while (stats.getCount("rendered") < 1 && System.currentTimeMillis() < end) {
            Thread.yield();
        }

        assertEquals(1, stats.getCount("queued"));
        assertEquals(1, stats.getCount("rendered"));
        assertEquals(0, stats.getCount("absent"));
        assertEquals(0, stats.getCount("failed"));
        assertEquals(ProductImageTiledLayer.TILE_TEXTURE_BYTES, stats.getTextureBytes());
    }

    @Test
    @STTM("SNAP-4380")
    public void testStatsOfAnAbsentTile() {
        final TileStats stats = new TileStats();
        final TestLayer layer = new TestLayer(renderer(null));
        layer.setStats(stats);

        layer.createRenderTask(tile(layer, 3, 5)).run();

        assertEquals(1, stats.getCount("absent"));
        assertEquals(0, stats.getCount("rendered"));
        assertEquals(0, stats.getTextureBytes());
    }

    @Test
    @STTM("SNAP-4380")
    public void testStatsOfAFailedTile() {
        final ProductTileRenderer renderer = mock(ProductTileRenderer.class);
        when(renderer.render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt()))
                .thenThrow(new IllegalStateException("broken colour palette"));
        final TileStats stats = new TileStats();
        final TestLayer layer = new TestLayer(renderer);
        layer.setStats(stats);

        layer.createRenderTask(tile(layer, 3, 5)).run();

        assertEquals(1, stats.getCount("failed"));
        assertEquals(0, stats.getCount("rendered"));
    }

    @Test
    @STTM("SNAP-4380")
    public void testStatsOfAStaleTile() throws Exception {
        final TileStats stats = new TileStats();
        final TestLayer layer = new TestLayer(renderer(null));
        layer.setStats(stats);
        final TextureTile tile = tile(layer, 3, 5);

        final CountDownLatch release = blockRenderThreads();
        layer.submit(layer.createRenderTask(tile));
        layer.frameDrawn();
        layer.frameDrawn();
        release.countDown();
        final long end = System.currentTimeMillis() + 10000;
        while (stats.getCount("dropped") < 1 && System.currentTimeMillis() < end) {
            Thread.sleep(20);
        }

        assertEquals(1, stats.getCount("dropped"));
        assertEquals(0, stats.getCount("absent"));
    }

    @Test
    @STTM("SNAP-4380")
    public void testStatsOfTilesBeyondTheQueueLimit() throws Exception {
        final TileStats stats = new TileStats();
        final TestLayer layer = new TestLayer(renderer(null));
        layer.setStats(stats);

        final CountDownLatch release = blockRenderThreads();
        try {
            for (int i = 0; i < ProductImageTiledLayer.MAX_QUEUED_TILES + 10; i++) {
                layer.submit(layer.createRenderTask(tile(layer, 1 + i / 10, i % 10)));
            }
        } finally {
            release.countDown();
        }

        assertTrue("dropped " + stats.getCount("dropped"), stats.getCount("dropped") >= 1);
        assertEquals(ProductImageTiledLayer.MAX_QUEUED_TILES + 10,
                     stats.getCount("queued") + stats.getCount("dropped"));
    }

    @Test
    @STTM("SNAP-4380")
    public void testUploadIsTimedAndTextureBytesReturnToZeroOnDisposal() {
        final TileStats stats = new TileStats();
        final ProductImageTiledLayer layer = new ProductImageTiledLayer(
                renderer(new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB)), new GeoBounds(45, 46, 10, 11), 0.01) {
            @Override
            void installTexture(final TextureTile tile, final BufferedImage image) {
                try {
                    Thread.sleep(2);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        layer.setStats(stats);
        final TextureTile tile = tile(layer, 3, 5);

        layer.createRenderTask(tile).run();
        assertTrue(stats.getMeanMillis(TileStats.Stage.UPLOAD) >= 1);
        assertEquals(ProductImageTiledLayer.TILE_TEXTURE_BYTES, stats.getTextureBytes());

        // installed again: counted once
        layer.createRenderTask(tile).run();
        assertEquals(ProductImageTiledLayer.TILE_TEXTURE_BYTES, stats.getTextureBytes());

        layer.dispose();
        assertEquals(0, stats.getTextureBytes());
    }

    private static TextureTile tileAt(final ProductImageTiledLayer layer, final int level, final int row, final int column) {
        final double delta = ProductImageTiledLayer.LEVEL_ZERO_DELTA_DEG / (1 << level);
        return new TextureTile(Sector.fromDegrees(-90 + row * delta, -90 + (row + 1) * delta,
                                                  -180 + column * delta, -180 + (column + 1) * delta),
                               layer.getLevels().getLevel(level), row, column);
    }

    @Test
    @STTM("SNAP-4380")
    public void testCoarserLevelsRenderFirst() {
        final TestLayer layer = new TestLayer(renderer(null));
        final PriorityBlockingQueue<ProductImageTiledLayer.RenderTask> queue = new PriorityBlockingQueue<>();
        // equally far from the eye
        queue.add(layer.createRenderTask(tileAt(layer, 4, 2, 2), 10.0));
        queue.add(layer.createRenderTask(tileAt(layer, 2, 2, 2), 10.0));
        queue.add(layer.createRenderTask(tileAt(layer, 3, 2, 2), 10.0));

        assertEquals(2, queue.poll().getLevel());
        assertEquals(3, queue.poll().getLevel());
        assertEquals(4, queue.poll().getLevel());

        // within a level, the nearest first
        queue.add(layer.createRenderTask(tileAt(layer, 3, 2, 3), 20.0));
        queue.add(layer.createRenderTask(tileAt(layer, 3, 2, 2), 5.0));
        assertEquals(5.0, queue.poll().getPriority(), 0.0);
    }

    @Test
    @STTM("SNAP-4380")
    public void testOverviewTilesQueuedFirstAndRetained() throws Exception {
        final TileStats stats = new TileStats();
        final GeoBounds bounds = new GeoBounds(44, 47, 9, 13);
        // 3 x 4 degrees: several overview tiles
        final ProductImageTiledLayer layer = new ProductImageTiledLayer(
                renderer(new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB)), bounds, 1e-4) {
            @Override
            void installTexture(final TextureTile tile, final BufferedImage image) {
                TextureTile.getMemoryCache().add(tile.getTileKey(), tile);
            }
        };
        try {
            layer.setStats(stats);
            final int overviewLevel = GeoBounds.overviewLevel(bounds, ProductImageTiledLayer.LEVEL_ZERO_DELTA_DEG,
                                                              layer.getLevels().getNumLevels());
            assertTrue(layer.getLevels().getNumLevels() > overviewLevel);

            final TestLayer filler = new TestLayer(renderer(null));
            final CountDownLatch release = blockRenderThreads();
            final List<TextureTile> overview;
            try {
                // the shared queue is full of other tiles
                for (int i = 0; i < ProductImageTiledLayer.MAX_QUEUED_TILES + 10; i++) {
                    filler.submit(filler.createRenderTask(tile(filler, 1 + i / 10, i % 10)));
                }
                layer.warmOverview();
                overview = layer.getOverviewTiles();
                assertTrue("overview tiles " + overview.size(), overview.size() > 1 && overview.size() <= 16);
                for (TextureTile tile : overview) {
                    assertEquals(overviewLevel, tile.getLevelNumber());
                }
                // not dropped by the queue limit
                assertEquals(overview.size(), stats.getCount("queued"));
                assertEquals(0, stats.getCount("dropped"));
                // before all other tiles, even coarser ones
                final ProductImageTiledLayer.RenderTask warm = layer.createOverviewTask(overview.get(0));
                final ProductImageTiledLayer.RenderTask coarse = filler.createRenderTask(tile(filler, 0, 0), 0.0);
                assertTrue(warm.compareTo(coarse) < 0);
                // not requested by any frame, yet not stale
                layer.frameDrawn();
                layer.frameDrawn();
                layer.frameDrawn();
            } finally {
                release.countDown();
            }
            final long end = System.currentTimeMillis() + 10000;
            while (stats.getCount("rendered") < overview.size() && System.currentTimeMillis() < end) {
                Thread.sleep(20);
            }
            assertEquals(overview.size(), stats.getCount("rendered"));
            assertEquals(0, stats.getCount("dropped"));

            // evicted from WorldWind's memory cache: put back when drawn
            final TextureTile first = overview.get(0);
            first.setTextureData(mock(TextureData.class));
            TextureTile.getMemoryCache().remove(first.getTileKey());
            layer.keepOverview(null);
            assertSame(first, TextureTile.getMemoryCache().getObject(first.getTileKey()));

            layer.dispose();
            assertTrue(layer.getOverviewTiles().isEmpty());
            assertFalse(TextureTile.getMemoryCache().contains(first.getTileKey()));
        } finally {
            layer.dispose();
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testOverviewTileLosingItsTextureIsRenderedAgain() throws Exception {
        final TileStats stats = new TileStats();
        final ProductImageTiledLayer layer = new ProductImageTiledLayer(
                renderer(new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB)), new GeoBounds(45, 46, 10, 11), 0.01) {
            @Override
            void installTexture(final TextureTile tile, final BufferedImage image) {
                // no texture data: as after the GPU texture of the tile was evicted
            }
        };
        try {
            layer.setStats(stats);
            layer.warmOverview();
            final int count = layer.getOverviewTiles().size();
            assertTrue(count >= 1);
            final long end = System.currentTimeMillis() + 10000;
            while (stats.getCount("rendered") < count && System.currentTimeMillis() < end) {
                Thread.sleep(20);
            }
            assertEquals(count, stats.getCount("rendered"));

            final DrawContext dc = mock(DrawContext.class);
            when(dc.getTextureCache()).thenReturn(mock(GpuResourceCache.class));
            layer.keepOverview(dc);
            final long end2 = System.currentTimeMillis() + 10000;
            while (stats.getCount("rendered") < 2L * count && System.currentTimeMillis() < end2) {
                Thread.sleep(20);
            }
            assertEquals(2L * count, stats.getCount("rendered"));
        } finally {
            layer.dispose();
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testFailedOverviewTileIsNotRenderedInEveryFrame() throws Exception {
        final AtomicInteger renders = new AtomicInteger();
        final ProductTileRenderer renderer = mock(ProductTileRenderer.class);
        when(renderer.render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt())).thenAnswer(i -> {
            if (renders.incrementAndGet() == 1) {
                return new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB);
            }
            throw new OutOfMemoryError("Java heap space");
        });
        final TileStats stats = new TileStats();
        final ProductImageTiledLayer layer = new ProductImageTiledLayer(renderer, new GeoBounds(45, 46, 10, 11), 0.01) {
            @Override
            void installTexture(final TextureTile tile, final BufferedImage image) {
                // no texture data: as after the GPU texture of the tile was evicted
            }
        };
        try {
            layer.setStats(stats);
            layer.warmOverview();
            assertEquals(1, layer.getOverviewTiles().size());
            final long end = System.currentTimeMillis() + 10000;
            while (stats.getCount("rendered") < 1 && System.currentTimeMillis() < end) {
                Thread.sleep(20);
            }
            assertEquals(ProductImageTiledLayer.TILE_TEXTURE_BYTES, stats.getTextureBytes());
            final DrawContext dc = mock(DrawContext.class);
            when(dc.getTextureCache()).thenReturn(mock(GpuResourceCache.class));

            // a hidden layer draws nothing, so it renders nothing again
            layer.setEnabled(false);
            layer.keepOverview(dc);
            Thread.sleep(200);
            assertEquals(1, renders.get());

            layer.setEnabled(true);
            layer.keepOverview(dc);
            final long end2 = System.currentTimeMillis() + 10000;
            while (stats.getCount("failed") < 1 && System.currentTimeMillis() < end2) {
                Thread.sleep(20);
            }
            assertEquals(2, renders.get());
            assertEquals("no longer installed", 0, stats.getTextureBytes());

            // later frames do not try again
            layer.keepOverview(dc);
            layer.keepOverview(dc);
            Thread.sleep(200);
            assertEquals(2, renders.get());
            layer.dispose();
            assertEquals(0, stats.getTextureBytes());
        } finally {
            layer.dispose();
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testDisposedLayerSkipsItsOverviewTiles() throws Exception {
        final ProductTileRenderer renderer = renderer(new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB));
        final TestLayer layer = new TestLayer(renderer);
        try {
            final CountDownLatch release = blockRenderThreads();
            try {
                layer.warmOverview();
                assertFalse(layer.getOverviewTiles().isEmpty());
                layer.dispose();
            } finally {
                release.countDown();
            }
            Thread.sleep(300);
            verify(renderer, never()).render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt());
        } finally {
            // also when an assertion fails: the overview slot and the cached tiles go
            layer.dispose();
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testOverviewTileWhoseTextureIsStillOnTheGpuIsNotRenderedAgain() throws Exception {
        final TileStats stats = new TileStats();
        final ProductTileRenderer renderer = renderer(new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB));
        final ProductImageTiledLayer layer = new ProductImageTiledLayer(renderer, new GeoBounds(45, 46, 10, 11), 0.01) {
            @Override
            void installTexture(final TextureTile tile, final BufferedImage image) {
                TextureTile.getMemoryCache().add(tile.getTileKey(), tile);
            }
        };
        try {
            layer.setStats(stats);
            layer.warmOverview();
            final List<TextureTile> overview = layer.getOverviewTiles();
            awaitCount(stats, "rendered", overview.size());
            // the textures are on the GPU (WorldWind uploaded them), the tiles left the memory cache while the
            // layer had no slot
            final GpuResourceCache textures = mock(GpuResourceCache.class);
            when(textures.getTexture(any())).thenReturn(mock(com.jogamp.opengl.util.texture.Texture.class));
            final DrawContext dc = frameOverTheProduct();
            when(dc.getTextureCache()).thenReturn(textures);
            layer.keepOverview(dc);
            layer.setEnabled(false);
            for (TextureTile tile : overview) {
                TextureTile.getMemoryCache().remove(tile.getTileKey());
            }

            layer.setEnabled(true);
            assertEquals(overview.size(), layer.getOverviewTiles().size());
            Thread.sleep(200);
            assertTrue(ProductImageTiledLayer.awaitRenderIdle(10000));
            assertEquals("not rendered again", overview.size(), stats.getCount("rendered"));
            for (TextureTile tile : layer.getOverviewTiles()) {
                assertTrue("an ancestor for WorldWind", TextureTile.getMemoryCache().contains(tile.getTileKey()));
            }
        } finally {
            layer.dispose();
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testViewCompleteOnlyWhenEverySelectedTileIsInMemory() {
        final TestLayer layer = new TestLayer(renderer(null));
        final DrawContext dc = mock(DrawContext.class);
        when(dc.getTextureCache()).thenReturn(mock(GpuResourceCache.class));
        assertFalse("nothing drawn yet", layer.isViewComplete());

        final TextureTile loaded = tileAt(layer, 2, 54, 152);
        loaded.setTextureData(mock(TextureData.class));
        final TextureTile missing = tileAt(layer, 2, 54, 153);
        final TextureTile absent = tileAt(layer, 2, 55, 152);
        layer.getLevels().markResourceAbsent(absent);

        layer.frameStarted();
        layer.tileSelected(dc, loaded);
        layer.tileSelected(dc, missing);
        layer.tileSelected(dc, absent);
        layer.frameFinished();
        assertFalse(layer.isViewComplete());

        // the missing tile arrived; a tile without data is not waited for
        missing.setTextureData(mock(TextureData.class));
        layer.frameStarted();
        layer.tileSelected(dc, loaded);
        layer.tileSelected(dc, missing);
        layer.tileSelected(dc, absent);
        layer.frameFinished();
        assertTrue(layer.isViewComplete());
    }

    @Test
    @STTM("SNAP-4380")
    public void testEmptyLevelsFollowTheProductSize() {
        // a 100 m product: a few pixels at the coarse levels
        final GeoBounds bounds = new GeoBounds(45, 45.001, 10, 10.0014);
        final ProductImageTiledLayer layer = new ProductImageTiledLayer(renderer(null), bounds, 1e-4);
        final int empty = GeoBounds.emptyLevels(bounds, ProductImageTiledLayer.LEVEL_ZERO_DELTA_DEG,
                                                ProductImageTiledLayer.TILE_SIZE);
        assertTrue(empty > 0);
        for (int level = 0; level < layer.getLevels().getNumLevels(); level++) {
            assertEquals("level " + level, level < empty, layer.getLevels().isLevelEmpty(level));
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testHiddenLayerWarmsNoOverviewUntilShown() throws Exception {
        final ProductTileRenderer renderer = renderer(null);
        final TestLayer layer = new TestLayer(renderer);
        try {
            layer.setEnabled(false);

            layer.warmOverview();
            Thread.sleep(200);
            assertTrue(layer.getOverviewTiles().isEmpty());
            verify(renderer, never()).render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt());

            layer.setEnabled(true);
            assertFalse("warmed when shown", layer.getOverviewTiles().isEmpty());
        } finally {
            layer.dispose();
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testOverviewRetainedForTheLatestLayersOnly() {
        final List<TestLayer> layers = new ArrayList<>();
        for (int i = 0; i < ProductImageTiledLayer.MAX_RETAINED_OVERVIEWS + 2; i++) {
            final TestLayer layer = new TestLayer(renderer(null));
            layer.warmOverview();
            layers.add(layer);
        }
        try {
            assertTrue("the oldest let go", layers.get(0).getOverviewTiles().isEmpty());
            assertTrue(layers.get(1).getOverviewTiles().isEmpty());
            for (int i = 2; i < layers.size(); i++) {
                assertFalse("layer " + i, layers.get(i).getOverviewTiles().isEmpty());
            }
            // a disposed layer makes room
            layers.get(layers.size() - 1).dispose();
            layers.get(0).warmOverview();
            assertFalse(layers.get(0).getOverviewTiles().isEmpty());
            assertFalse(layers.get(2).getOverviewTiles().isEmpty());
        } finally {
            layers.forEach(ProductImageTiledLayer::dispose);
        }
    }

    /**
     * A frame with the product of a {@link TestLayer} in view.
     */
    private static DrawContext frameOverTheProduct() {
        final DrawContext dc = mock(DrawContext.class);
        when(dc.getTextureCache()).thenReturn(mock(GpuResourceCache.class));
        when(dc.getVisibleSector()).thenReturn(Sector.fromDegrees(40, 50, 5, 15));
        return dc;
    }

    private static List<TestLayer> warmedLayers(final int count) {
        final List<TestLayer> layers = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            final TestLayer layer = new TestLayer(renderer(null));
            layer.warmOverview();
            layers.add(layer);
        }
        return layers;
    }

    @Test
    @STTM("SNAP-4380")
    public void testRecolouringOneProductKeepsTheOverviewsOfTheOthers() {
        final List<TestLayer> layers = warmedLayers(ProductImageTiledLayer.MAX_RETAINED_OVERVIEWS);
        final List<TestLayer> others = new ArrayList<>(layers.subList(1, layers.size()));
        final DrawContext dc = frameOverTheProduct();
        TestLayer current = layers.get(0);
        try {
            // three colour changes in a row, as ProductImageLayer.installImage replaces an image
            for (int i = 0; i < 3; i++) {
                for (TestLayer layer : layers) {
                    layer.keepOverview(dc);
                }
                final TestLayer next = new TestLayer(renderer(null));
                layers.add(next);
                current.suspendRequests();
                next.warmOverview();
                current = next;
            }
            for (TestLayer other : others) {
                assertFalse("another product's overview", other.getOverviewTiles().isEmpty());
                assertTrue(other.hasOverviewSlot());
            }
            assertFalse(current.getOverviewTiles().isEmpty());
        } finally {
            layers.forEach(ProductImageTiledLayer::dispose);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testHiddenOrReplacedLayerReleasesItsOverviewSlot() {
        final List<TestLayer> layers = warmedLayers(ProductImageTiledLayer.MAX_RETAINED_OVERVIEWS);
        try {
            final TestLayer hidden = layers.get(3);
            hidden.setEnabled(false);
            assertTrue(hidden.getOverviewTiles().isEmpty());
            assertFalse(hidden.hasOverviewSlot());

            layers.addAll(warmedLayers(1));
            for (int i = 0; i < 3; i++) {
                assertFalse("layer " + i, layers.get(i).getOverviewTiles().isEmpty());
            }

            // a replaced layer still drawn under its successor warms nothing
            final TestLayer replaced = layers.get(0);
            replaced.suspendRequests();
            assertFalse(replaced.hasOverviewSlot());
            replaced.warmOverview();
            assertTrue(replaced.getOverviewTiles().isEmpty());

            // shown again: warmed again
            hidden.setEnabled(true);
            assertFalse(hidden.getOverviewTiles().isEmpty());
        } finally {
            layers.forEach(ProductImageTiledLayer::dispose);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testVisibleLayerWithoutSlotTakesOneBack() {
        final long grace = ProductImageTiledLayer.onScreenGraceNanos;
        final List<TestLayer> layers = warmedLayers(ProductImageTiledLayer.MAX_RETAINED_OVERVIEWS + 1);
        final DrawContext dc = frameOverTheProduct();
        try {
            final TestLayer released = layers.get(0);
            assertTrue(released.getOverviewTiles().isEmpty());

            // all slots are held by layers seen in this frame: none is taken from them
            for (TestLayer layer : layers.subList(1, layers.size())) {
                layer.keepOverview(dc);
            }
            released.keepOverview(dc);
            assertTrue(released.getOverviewTiles().isEmpty());

            // the holder seen least recently is out of view for longer than the grace time
            ProductImageTiledLayer.onScreenGraceNanos = 0;
            released.keepOverview(dc);
            assertFalse("taken back", released.getOverviewTiles().isEmpty());
            assertTrue(layers.get(1).getOverviewTiles().isEmpty());
            ProductImageTiledLayer.onScreenGraceNanos = grace;

            // a slot set free by a hidden layer is taken at once
            layers.get(3).setEnabled(false);
            layers.get(1).keepOverview(dc);
            assertFalse(layers.get(1).getOverviewTiles().isEmpty());
        } finally {
            ProductImageTiledLayer.onScreenGraceNanos = grace;
            layers.forEach(ProductImageTiledLayer::dispose);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testFailedTileIsTriedAgainAfterTheRetryInterval() {
        final long retry = ProductImageTiledLayer.failureRetryNanos;
        final ProductTileRenderer renderer = mock(ProductTileRenderer.class);
        when(renderer.render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt()))
                .thenThrow(new OutOfMemoryError("Java heap space"));
        final TestLayer layer = new TestLayer(renderer);
        final TextureTile failed = tile(layer, 3, 5);
        final TextureTile empty = tile(layer, 3, 6);
        try {
            layer.createRenderTask(failed).run();
            layer.getLevels().markResourceAbsent(empty);
            layer.retryFailedTiles();
            assertTrue("not before the interval", layer.getLevels().isResourceAbsent(failed));

            ProductImageTiledLayer.failureRetryNanos = 0;
            layer.retryFailedTiles();
            assertFalse(layer.getLevels().isResourceAbsent(failed));
            assertTrue("a tile without data stays absent", layer.getLevels().isResourceAbsent(empty));
        } finally {
            ProductImageTiledLayer.failureRetryNanos = retry;
            layer.dispose();
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testOverviewOfAnOffScreenLayerIsNotPutBack() throws Exception {
        final TileStats stats = new TileStats();
        final ProductImageTiledLayer layer = new ProductImageTiledLayer(
                renderer(new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB)), new GeoBounds(45, 46, 10, 11), 0.01) {
            @Override
            void installTexture(final TextureTile tile, final BufferedImage image) {
                tile.setTextureData(mock(TextureData.class));
                TextureTile.getMemoryCache().add(tile.getTileKey(), tile);
            }
        };
        try {
            layer.setStats(stats);
            layer.warmOverview();
            final List<TextureTile> overview = layer.getOverviewTiles();
            final long end = System.currentTimeMillis() + 10000;
            while (stats.getCount("rendered") < overview.size() && System.currentTimeMillis() < end) {
                Thread.sleep(20);
            }
            final TextureTile first = overview.get(0);
            TextureTile.getMemoryCache().remove(first.getTileKey());
            final DrawContext dc = mock(DrawContext.class);
            when(dc.getTextureCache()).thenReturn(mock(GpuResourceCache.class));

            // the view is on the other side of the globe
            when(dc.getVisibleSector()).thenReturn(Sector.fromDegrees(-50, -40, -120, -100));
            layer.keepOverview(dc);
            assertFalse(TextureTile.getMemoryCache().contains(first.getTileKey()));

            // back over the product
            when(dc.getVisibleSector()).thenReturn(Sector.fromDegrees(40, 50, 5, 15));
            layer.keepOverview(dc);
            assertSame(first, TextureTile.getMemoryCache().getObject(first.getTileKey()));
        } finally {
            layer.dispose();
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testFailedOverviewTileIsRenderedAgainAfterTheRetryInterval() throws Exception {
        final long retry = ProductImageTiledLayer.failureRetryNanos;
        final AtomicInteger renders = new AtomicInteger();
        final ProductTileRenderer renderer = mock(ProductTileRenderer.class);
        when(renderer.render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt())).thenAnswer(i -> {
            if (renders.incrementAndGet() == 1) {
                throw new OutOfMemoryError("Java heap space");
            }
            return new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB);
        });
        final TileStats stats = new TileStats();
        final ProductImageTiledLayer layer = new ProductImageTiledLayer(renderer, new GeoBounds(45, 46, 10, 11), 0.01) {
            @Override
            void installTexture(final TextureTile tile, final BufferedImage image) {
                tile.setTextureData(mock(TextureData.class));
                TextureTile.getMemoryCache().add(tile.getTileKey(), tile);
            }
        };
        layer.setStats(stats);
        try {
            layer.warmOverview();
            assertEquals(1, layer.getOverviewTiles().size());
            final TextureTile tile = layer.getOverviewTiles().get(0);
            awaitCount(stats, "failed", 1);
            final DrawContext dc = frameOverTheProduct();

            // within the interval: not tried again
            layer.keepOverview(dc);
            Thread.sleep(200);
            assertEquals(1, renders.get());

            // the interval has passed: rendered again, and installed
            ProductImageTiledLayer.failureRetryNanos = 0;
            layer.keepOverview(dc);
            awaitCount(stats, "rendered", 1);
            assertEquals(2, renders.get());
            assertTrue(layer.hasInstalledTile(tile.getTileKey()));
            assertSame(tile, TextureTile.getMemoryCache().getObject(tile.getTileKey()));
        } finally {
            ProductImageTiledLayer.failureRetryNanos = retry;
            layer.dispose();
        }
    }

    private static void awaitCount(final TileStats stats, final String counter, final long count) throws InterruptedException {
        final long end = System.currentTimeMillis() + 10000;
        while (stats.getCount(counter) < count && System.currentTimeMillis() < end) {
            Thread.sleep(20);
        }
        assertEquals(counter, count, stats.getCount(counter));
    }

    @Test
    @STTM("SNAP-4380")
    public void testRetryIntervalDoublesForATileThatKeepsFailing() {
        final long retry = ProductImageTiledLayer.failureRetryNanos;
        try {
            ProductImageTiledLayer.failureRetryNanos = TimeUnit.SECONDS.toNanos(30);
            assertEquals(TimeUnit.SECONDS.toNanos(30), ProductImageTiledLayer.retryDelayNanos(1));
            assertEquals(TimeUnit.SECONDS.toNanos(60), ProductImageTiledLayer.retryDelayNanos(2));
            assertEquals(TimeUnit.SECONDS.toNanos(120), ProductImageTiledLayer.retryDelayNanos(3));
            assertEquals("at most 10 minutes", TimeUnit.MINUTES.toNanos(10), ProductImageTiledLayer.retryDelayNanos(6));
            assertEquals(TimeUnit.MINUTES.toNanos(10), ProductImageTiledLayer.retryDelayNanos(1000));
        } finally {
            ProductImageTiledLayer.failureRetryNanos = retry;
        }

        // a second failure of the tile waits twice as long
        final ProductTileRenderer renderer = mock(ProductTileRenderer.class);
        when(renderer.render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt()))
                .thenThrow(new OutOfMemoryError("Java heap space"));
        final TestLayer layer = new TestLayer(renderer);
        final TextureTile failing = tile(layer, 3, 5);
        try {
            layer.createRenderTask(failing).run();
            assertEquals(1, layer.failureCount(failing));
            ProductImageTiledLayer.failureRetryNanos = 0;
            layer.retryFailedTiles();
            layer.createRenderTask(failing).run();
            assertEquals(2, layer.failureCount(failing));
        } finally {
            ProductImageTiledLayer.failureRetryNanos = retry;
            layer.dispose();
        }
    }

    /**
     * Moves the time of every mark in WorldWind's absent lists of the layer back, as if that much time had passed
     * (WorldWind reads {@code System.currentTimeMillis}, which a test cannot advance).
     */
    private static void ageAbsentMarks(final ProductImageTiledLayer layer, final long millis) throws Exception {
        final java.lang.reflect.Field listField =
                gov.nasa.worldwind.util.AbsentResourceList.class.getDeclaredField("possiblyAbsent");
        listField.setAccessible(true);
        for (int i = 0; i < layer.getLevels().getNumLevels(); i++) {
            final gov.nasa.worldwind.cache.BasicSessionCache marks = (gov.nasa.worldwind.cache.BasicSessionCache)
                    listField.get(layer.getLevels().getLevel(i).getAbsentTiles());
            for (Object key : marks.getKeySet()) {
                final Object entry = marks.get(key);
                final java.lang.reflect.Field time = entry.getClass().getDeclaredField("timeOfLastMark");
                time.setAccessible(true);
                time.setLong(entry, time.getLong(entry) - millis);
            }
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testFailedTileWaitsForItsBackOffNotWorldWindsMinute() throws Exception {
        final long retry = ProductImageTiledLayer.failureRetryNanos;
        final java.util.function.LongSupplier clock = ProductImageTiledLayer.clock;
        final long[] now = {TimeUnit.HOURS.toNanos(1)};
        ProductImageTiledLayer.clock = () -> now[0];
        ProductImageTiledLayer.failureRetryNanos = TimeUnit.SECONDS.toNanos(30);
        final ProductTileRenderer renderer = mock(ProductTileRenderer.class);
        when(renderer.render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt()))
                .thenThrow(new OutOfMemoryError("Java heap space"));
        final TestLayer layer = new TestLayer(renderer);
        final TextureTile failing = tile(layer, 3, 5);
        final TextureTile empty = tile(layer, 3, 6);
        try {
            // first failure, retried after 30 s; second failure, back-off 60 s
            layer.createRenderTask(failing).run();
            now[0] += TimeUnit.SECONDS.toNanos(31);
            layer.retryFailedTiles();
            assertFalse(layer.getLevels().isResourceAbsent(failing));
            layer.createRenderTask(failing).run();
            assertEquals(2, layer.failureCount(failing));
            layer.getLevels().markResourceAbsent(empty);

            // 59 s after the second failure, with WorldWind's marks a minute old: its one-minute forget must not
            // re-request the tile before the 60 s back-off
            now[0] += TimeUnit.SECONDS.toNanos(59);
            ageAbsentMarks(layer, TimeUnit.SECONDS.toMillis(61));
            layer.retryFailedTiles();
            assertTrue("not before its 60 s back-off, although WorldWind's minute has passed",
                       layer.getLevels().isResourceAbsent(failing));
            assertTrue("a tile without data stays absent after a minute", layer.getLevels().isResourceAbsent(empty));

            // due: tried again, fails a third time, waits 120 s
            now[0] += TimeUnit.SECONDS.toNanos(2);
            layer.retryFailedTiles();
            assertFalse(layer.getLevels().isResourceAbsent(failing));
            layer.createRenderTask(failing).run();
            assertEquals(3, layer.failureCount(failing));
            now[0] += TimeUnit.SECONDS.toNanos(61);
            ageAbsentMarks(layer, TimeUnit.SECONDS.toMillis(61));
            layer.retryFailedTiles();
            assertTrue("not re-rendered 61 s into a 120 s back-off", layer.getLevels().isResourceAbsent(failing));
            ageAbsentMarks(layer, TimeUnit.MINUTES.toMillis(30));
            assertTrue("a tile without data stays absent for good", layer.getLevels().isResourceAbsent(empty));
            now[0] += TimeUnit.SECONDS.toNanos(60);
            layer.retryFailedTiles();
            assertFalse(layer.getLevels().isResourceAbsent(failing));
        } finally {
            ProductImageTiledLayer.clock = clock;
            ProductImageTiledLayer.failureRetryNanos = retry;
            layer.dispose();
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testQueuedOverviewTilesOfAHiddenOrEvictedLayerAreDropped() throws Exception {
        final ProductTileRenderer hiddenRenderer = renderer(new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB));
        final ProductTileRenderer evictedRenderer = renderer(new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB));
        final TestLayer hidden = new TestLayer(hiddenRenderer);
        final TestLayer evicted = new TestLayer(evictedRenderer);
        final List<TestLayer> others = new ArrayList<>();
        final CountDownLatch release = blockRenderThreads();
        try {
            hidden.warmOverview();
            evicted.warmOverview();
            assertFalse(hidden.getOverviewTiles().isEmpty());
            hidden.setEnabled(false);
            // newer products take all slots
            for (int i = 0; i < ProductImageTiledLayer.MAX_RETAINED_OVERVIEWS; i++) {
                final TestLayer other = new TestLayer(renderer(null));
                other.warmOverview();
                others.add(other);
            }
            assertFalse(evicted.hasOverviewSlot());
        } finally {
            release.countDown();
        }
        try {
            assertTrue(ProductImageTiledLayer.awaitRenderIdle(10000));
            verify(hiddenRenderer, never()).render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt());
            verify(evictedRenderer, never()).render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt());
        } finally {
            hidden.dispose();
            evicted.dispose();
            others.forEach(ProductImageTiledLayer::dispose);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testTileWhoseInstallFailsAfterItsTextureIsCachedIsNotLeft() {
        final ProductImageTiledLayer layer = new ProductImageTiledLayer(
                renderer(new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB)), new GeoBounds(45, 46, 10, 11), 0.01) {
            @Override
            void installContent(final TextureTile tile, final Object content) {
                // the texture is in WorldWind's cache when the rest of the install fails
                TextureTile.getMemoryCache().add(tile.getTileKey(), tile);
                throw new IllegalStateException("install failed");
            }
        };
        final TextureTile tile = tile(layer, 3, 7);
        try {
            try {
                layer.loadTile(tile);
                fail("the failure counts for the tile's retry");
            } catch (IllegalStateException expected) {
                // as a failed render
            }
            assertFalse("no texture of the layer is left that dispose would not remove",
                        TextureTile.getMemoryCache().contains(tile.getTileKey()));
        } finally {
            TextureTile.getMemoryCache().remove(tile.getTileKey());
            layer.dispose();
        }
    }
}
