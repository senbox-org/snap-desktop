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
package org.esa.snap.worldwind.model;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.dataio.ProductReader;
import org.esa.snap.core.dataio.ProductSubsetDef;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.ColorPaletteDef;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.ImageInfo;
import org.esa.snap.core.datamodel.Mask;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.core.datamodel.VirtualBand;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class TileDiskCacheTest {

    private static final Executor DIRECT = Runnable::run;
    private static final String PRODUCT = "0123456789abcdef0123456789abcdef01234567";
    private static final String IMAGE = "fedcba9876543210fedcba9876543210fedcba98";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private static BufferedImage randomTile(final int width, final int height, final long seed) {
        final BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        final Random random = new Random(seed);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                // opaque, translucent and fully transparent pixels
                final int alpha = (x + y) % 3 == 0 ? 0 : (x % 2 == 0 ? 255 : 128);
                image.setRGB(x, y, alpha << 24 | random.nextInt(1 << 24));
            }
        }
        return image;
    }

    private static int[] argb(final BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    @Test
    @STTM("SNAP-4380")
    public void testWriteThenReadRoundTrip() throws Exception {
        final TileDiskCache cache = new TileDiskCache(folder.getRoot().toPath(), 1L << 30, DIRECT);
        final TileId id = new TileId(7, 12, 34, 64, 32);
        final BufferedImage tile = randomTile(64, 32, 1);

        assertFalse(cache.read(PRODUCT, IMAGE, id).isPresent());
        cache.write(PRODUCT, IMAGE, id, tile);

        final Path file = folder.getRoot().toPath().resolve(PRODUCT).resolve(IMAGE).resolve("7").resolve("12_34.png");
        assertTrue(file.toString(), Files.isRegularFile(file));
        final Optional<BufferedImage> read = cache.read(PRODUCT, IMAGE, id);
        assertTrue(read.isPresent());
        assertEquals(64, read.get().getWidth());
        assertEquals(32, read.get().getHeight());
        assertArrayEquals(argb(tile), argb(read.get()));
        assertTrue(cache.size() > 0);
        // no temporary files are left behind
        try (var files = Files.list(file.getParent())) {
            assertEquals(1, files.count());
        }

        cache.clear();
        assertEquals(0, cache.size());
        assertFalse(cache.read(PRODUCT, IMAGE, id).isPresent());
    }

    @Test
    @STTM("SNAP-4380")
    public void testAbsentMarker() {
        final TileDiskCache cache = new TileDiskCache(folder.getRoot().toPath(), 1L << 30, DIRECT);
        final TileId id = new TileId(3, 1, 2, 256, 256);

        cache.write(PRODUCT, IMAGE, id, null);

        final Optional<BufferedImage> read = cache.read(PRODUCT, IMAGE, id);
        assertTrue(read.isPresent());
        assertSame(TileDiskCache.EMPTY, read.get());
        // another tile is still a miss
        assertFalse(cache.read(PRODUCT, IMAGE, new TileId(3, 1, 3, 256, 256)).isPresent());
    }

    @Test
    @STTM("SNAP-4380")
    public void testEvictsLeastRecentlyUsedToCap() throws Exception {
        final Path root = folder.getRoot().toPath();
        final TileDiskCache cache = new TileDiskCache(root, 1L << 30, DIRECT);
        final TileId a = new TileId(5, 0, 0, 32, 32);
        final TileId b = new TileId(5, 0, 1, 32, 32);
        final TileId c = new TileId(5, 0, 2, 32, 32);
        final BufferedImage tile = randomTile(32, 32, 7);
        for (TileId id : new TileId[]{a, b, c}) {
            cache.write(PRODUCT, IMAGE, id, tile);
        }
        final Path dir = root.resolve(PRODUCT).resolve(IMAGE).resolve("5");
        Files.setLastModifiedTime(dir.resolve("0_0.png"), FileTime.fromMillis(1_000_000L));
        Files.setLastModifiedTime(dir.resolve("0_1.png"), FileTime.fromMillis(2_000_000L));
        Files.setLastModifiedTime(dir.resolve("0_2.png"), FileTime.fromMillis(3_000_000L));
        // a is the oldest write, but the most recently read
        assertTrue(cache.read(PRODUCT, IMAGE, a).isPresent());

        final long fileSize = TileDiskCache.onDisk(Files.size(dir.resolve("0_0.png")));
        final TileDiskCache capped = new TileDiskCache(root, 2 * fileSize + fileSize / 2, DIRECT);
        capped.evictToCap();

        assertTrue(Files.exists(dir.resolve("0_0.png")));
        assertFalse("least recently used", Files.exists(dir.resolve("0_1.png")));
        assertTrue(Files.exists(dir.resolve("0_2.png")));
        assertTrue(capped.size() <= 2 * fileSize + fileSize / 2);
    }

    @Test
    @STTM("SNAP-4380")
    public void testProductKeyBypass() throws Exception {
        final File file = newDim("product.dim");
        Files.writeString(file.toPath(), "data");
        final Product product = new Product("p", "TEST", 20, 10);
        final Band band = product.addBand("b", ProductData.TYPE_FLOAT32);
        final RasterDataNode[] rasters = {band};

        product.setModified(false);
        assertNull("no file", TileDiskCache.productKey(product, rasters));

        product.setFileLocation(file);
        product.setModified(false);
        final String key = TileDiskCache.productKey(product, rasters);
        assertNotNull(key);
        assertTrue(key, key.matches("[0-9a-f]{40}"));
        assertEquals(key, TileDiskCache.productKey(product, rasters));

        final Product edited = savedProduct("edited-data.dim");
        edited.getBand("b").setScalingFactor(3);
        edited.setModified(false);
        assertNull("data edited in this session", TileDiskCache.productKey(edited, new RasterDataNode[]{edited.getBand("b")}));

        // a product with a virtual band from the start (in its file), followed before any change: only the virtual
        // band can decide
        final Product withVirtual = new Product("p", "TEST", 20, 10);
        final Band plain = withVirtual.addBand("b", ProductData.TYPE_FLOAT32);
        final VirtualBand virtual = new VirtualBand("v", ProductData.TYPE_FLOAT32, 20, 10, "b * 2");
        withVirtual.addBand(virtual);
        withVirtual.setFileLocation(file);
        withVirtual.setModified(false);
        assertNotNull("the product itself is cacheable",
                      TileDiskCache.productKey(withVirtual, new RasterDataNode[]{plain}));
        assertNull("virtual band", TileDiskCache.productKey(withVirtual, new RasterDataNode[]{plain, virtual}));

        // the file changed: the product opened from it again has another key
        Files.writeString(file.toPath(), "other data");
        final Product reopened = new Product("p", "TEST", 20, 10);
        final Band reopenedBand = reopened.addBand("b", ProductData.TYPE_FLOAT32);
        reopened.setFileLocation(file);
        reopened.setModified(false);
        final String reopenedKey = TileDiskCache.productKey(reopened, new RasterDataNode[]{reopenedBand});
        assertNotNull(reopenedKey);
        assertNotEquals(key, reopenedKey);
    }

    @Test
    @STTM("SNAP-4380")
    public void testWriteAfterCloseIsDropped() {
        final List<Runnable> queued = new ArrayList<>();
        final TileDiskCache cache = new TileDiskCache(folder.getRoot().toPath(), 1L << 30, queued::add);
        queued.clear(); // the start-up eviction
        final TileDiskCache.Binding binding = cache.bind(PRODUCT, IMAGE);
        final TileId queuedId = new TileId(2, 0, 0, 16, 16);
        final TileId lateId = new TileId(2, 0, 1, 16, 16);

        // queued while open, run after close
        binding.write(queuedId, randomTile(16, 16, 3));
        binding.close();
        binding.write(lateId, randomTile(16, 16, 4));
        queued.forEach(Runnable::run);

        assertTrue(binding.isClosed());
        assertFalse(cache.read(PRODUCT, IMAGE, queuedId).isPresent());
        assertFalse(cache.read(PRODUCT, IMAGE, lateId).isPresent());
        assertFalse(binding.read(queuedId).isPresent());
    }

    @Test
    @STTM("SNAP-4380")
    public void testDiskErrorIsAMiss() throws Exception {
        // the cache folder cannot be created: a file is in the way
        final Path blocked = folder.newFile("blocked").toPath();
        final TileDiskCache cache = new TileDiskCache(blocked, 1L << 30, DIRECT);
        final TileId id = new TileId(1, 0, 0, 8, 8);

        cache.write(PRODUCT, IMAGE, id, randomTile(8, 8, 5));

        assertFalse(cache.read(PRODUCT, IMAGE, id).isPresent());
        assertEquals(0, cache.size());
    }

    @Test
    @STTM("SNAP-4380")
    public void testRendererReadsAndWritesTheDiskCache() throws Exception {
        final Product product = new Product("map", "TEST", 200, 100);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 200, 100, 10.0, 51.0,
                                                   0.01, 0.01, 0.0, 0.0));
        final VirtualBand band = new VirtualBand("v", ProductData.TYPE_FLOAT32, 200, 100, "X");
        product.addBand(band);
        band.setImageInfo(new ImageInfo(new ColorPaletteDef(0, 200)));
        final RasterDataNode[] rasters = {band};
        final TileDiskCache cache = new TileDiskCache(folder.getRoot().toPath(), 1L << 30, DIRECT);
        final TileId inside = new TileId(4, 2, 3, 64, 64);
        final TileId outside = new TileId(4, 9, 9, 64, 64);

        final ProductTileRenderer first = new ProductTileRenderer(rasters, band.getImageInfo());
        final TileStats stats = new TileStats();
        first.setStats(stats);
        first.setDiskCache(cache.bind(PRODUCT, IMAGE));
        final BufferedImage rendered = first.render(inside, 50, 51, 10, 12, 64, 64);
        assertNull(first.render(outside, 0, 1, 0, 1, 64, 64));
        assertEquals(2, stats.getCount("diskMiss"));
        assertEquals(0, stats.getCount("diskHit"));
        assertNotNull(rendered);

        // a new renderer of the same image, e.g. after SNAP restarted
        final ProductTileRenderer second = new ProductTileRenderer(rasters, band.getImageInfo());
        second.setStats(stats);
        second.setDiskCache(cache.bind(PRODUCT, IMAGE));
        final BufferedImage cached = second.render(inside, 50, 51, 10, 12, 64, 64);
        assertNull(second.render(outside, 0, 1, 0, 1, 64, 64));
        assertEquals(2, stats.getCount("diskHit"));
        assertArrayEquals(argb(rendered), argb(cached));
        assertTrue(stats.getMeanMillis(TileStats.Stage.DISK_READ) > 0);
        assertTrue(stats.getMeanMillis(TileStats.Stage.DISK_WRITE) > 0);
    }

    @Test
    @STTM("SNAP-4380")
    public void testModifiedProductIsNeitherReadNorWritten() throws Exception {
        final List<Runnable> queued = new ArrayList<>();
        final TileDiskCache cache = new TileDiskCache(folder.getRoot().toPath(), 1L << 30, queued::add);
        queued.clear(); // the start-up eviction
        final File file = newDim("edited.dim");
        final Product product = new Product("p", "TEST", 20, 10);
        final Band band = product.addBand("b", ProductData.TYPE_FLOAT32);
        product.setFileLocation(file);
        product.setModified(false);
        final String key = TileDiskCache.productKey(product, new RasterDataNode[]{band});
        assertNotNull(key);
        final TileDiskCache.Binding binding = cache.bind(key, IMAGE, TileDiskCache.staleGuard(product));
        final TileId cached = new TileId(2, 0, 0, 16, 16);
        final TileId queuedId = new TileId(2, 0, 1, 16, 16);
        final TileId edited = new TileId(2, 0, 2, 16, 16);

        binding.write(cached, randomTile(16, 16, 1));
        queued.forEach(Runnable::run);
        queued.clear();
        assertTrue(binding.read(cached).isPresent());

        // queued before the edit, run after it
        binding.write(queuedId, randomTile(16, 16, 2));
        band.setNoDataValue(-1);
        binding.write(edited, randomTile(16, 16, 3));
        queued.forEach(Runnable::run);

        assertFalse("read misses while modified", binding.read(cached).isPresent());
        assertFalse(cache.read(key, IMAGE, queuedId).isPresent());
        assertFalse(cache.read(key, IMAGE, edited).isPresent());
        assertFalse(binding.isClosed());
        // the tile of the unmodified file is still there for the next session
        assertTrue(cache.read(key, IMAGE, cached).isPresent());
    }

    @Test
    @STTM("SNAP-4380")
    public void testSaveAsToAnotherFileIsNeitherReadNorWritten() throws Exception {
        final TileDiskCache cache = new TileDiskCache(folder.getRoot().toPath(), 1L << 30, DIRECT);
        final Product product = new Product("p", "TEST", 20, 10);
        final Band band = product.addBand("b", ProductData.TYPE_FLOAT32);
        product.setFileLocation(newDim("original.dim"));
        product.setModified(false);
        final String key = TileDiskCache.productKey(product, new RasterDataNode[]{band});
        assertNotNull(key);
        final TileDiskCache.Binding binding = cache.bind(key, IMAGE, TileDiskCache.staleGuard(product));
        final TileId cached = new TileId(2, 0, 0, 16, 16);
        final TileId afterSaveAs = new TileId(2, 0, 1, 16, 16);
        binding.write(cached, randomTile(16, 16, 1));
        assertTrue(binding.read(cached).isPresent());

        // "Save As": unmodified again, but the edits now belong to another file
        product.setFileLocation(newDim("copy.dim"));
        product.setModified(false);
        binding.write(afterSaveAs, randomTile(16, 16, 2));

        assertFalse("read misses after Save As", binding.read(cached).isPresent());
        assertFalse("write dropped after Save As", cache.read(key, IMAGE, afterSaveAs).isPresent());
        // the original file's tile is untouched
        assertTrue(cache.read(key, IMAGE, cached).isPresent());
    }

    @Test
    @STTM("SNAP-4380")
    public void testProductKeyFollowsRasterSizeAndGeoCoding() throws Exception {
        // a product opened with a read-time subset keeps the file of the full product
        final File file = newDim("scene.dim");
        Files.writeString(file.toPath(), "data");
        final Product full = new Product("full", "TEST", 200, 100);
        full.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 200, 100, 10.0, 51.0, 0.01, 0.01, 0.0, 0.0));
        final Band fullBand = full.addBand("b", ProductData.TYPE_FLOAT32);
        full.setFileLocation(file);
        full.setModified(false);
        final String fullKey = TileDiskCache.productKey(full, new RasterDataNode[]{fullBand});
        assertNotNull(fullKey);

        final Product smaller = new Product("subset", "TEST", 100, 50);
        smaller.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 50, 10.0, 51.0, 0.01, 0.01, 0.0, 0.0));
        final Band smallerBand = smaller.addBand("b", ProductData.TYPE_FLOAT32);
        smaller.setFileLocation(file);
        smaller.setModified(false);
        assertNotEquals("another raster size", fullKey, TileDiskCache.productKey(smaller, new RasterDataNode[]{smallerBand}));

        final Product shifted = new Product("region", "TEST", 200, 100);
        shifted.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 200, 100, 10.5, 50.5, 0.01, 0.01, 0.0, 0.0));
        final Band shiftedBand = shifted.addBand("b", ProductData.TYPE_FLOAT32);
        shifted.setFileLocation(file);
        shifted.setModified(false);
        assertNotEquals("another geo-coding", fullKey, TileDiskCache.productKey(shifted, new RasterDataNode[]{shiftedBand}));
    }

    @Test
    @STTM("SNAP-4380")
    public void testProductKeyBypassedForAReadTimeSubset() throws Exception {
        final File file = newDim("subset.dim");
        Files.writeString(file.toPath(), "data");
        final Product product = new Product("p", "TEST", 20, 10);
        final Band band = product.addBand("b", ProductData.TYPE_FLOAT32);
        product.setFileLocation(file);
        final ProductReader reader = mock(ProductReader.class);
        when(reader.getSubsetDef()).thenReturn(new ProductSubsetDef());
        product.setProductReader(reader);
        product.setModified(false);

        assertNull(TileDiskCache.productKey(product, new RasterDataNode[]{band}));
    }

    @Test
    @STTM("SNAP-4380")
    public void testDefaultRootIsNotVersioned() {
        // the tiling version is part of the product key only
        final Path root = TileDiskCache.defaultRoot();
        assertEquals("product-tiles", root.getFileName().toString());
    }

    @Test
    @STTM("SNAP-4380")
    public void testLegacyVersionedFoldersAreDeletedOnceWithOneInfoLine() throws Exception {
        final Path root = folder.newFolder("product-tiles").toPath();
        for (String legacy : new String[]{"v1", "v2"}) {
            final Path tile = root.resolve(legacy).resolve(PRODUCT).resolve(IMAGE).resolve("3").resolve("0_0.png");
            Files.createDirectories(tile.getParent());
            Files.writeString(tile, "old tile");
        }
        final TileId id = new TileId(3, 0, 0, 8, 8);
        final List<java.util.logging.LogRecord> infos = logsOf(java.util.logging.Level.INFO, () -> {
            new TileDiskCache(root, 1L << 30, DIRECT).write(PRODUCT, IMAGE, id, randomTile(8, 8, 3));
        });
        assertFalse(Files.exists(root.resolve("v1")));
        assertFalse(Files.exists(root.resolve("v2")));
        assertEquals(infos.toString(), 1, infos.size());
        assertTrue("the current tiles are kept", new TileDiskCache(root, 1L << 30, DIRECT)
                .read(PRODUCT, IMAGE, id).isPresent());
        assertTrue("nothing left to delete", logsOf(java.util.logging.Level.INFO,
                                                    () -> new TileDiskCache(root, 1L << 30, DIRECT)).isEmpty());
    }

    @Test
    @STTM("SNAP-4380")
    public void testWritesBeyondTheWriterQueueAreDroppedAndCounted() throws Exception {
        final ExecutorService writer = TileDiskCache.newWriter();
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        try {
            writer.execute(() -> {
                started.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue(started.await(10, TimeUnit.SECONDS));
            // queues its start-up eviction
            final TileDiskCache cache = new TileDiskCache(folder.getRoot().toPath(), 1L << 30, writer);
            final TileDiskCache.Binding binding = cache.bind(PRODUCT, IMAGE);
            final TileStats stats = new TileStats();
            final int writes = TileDiskCache.WRITER_QUEUE_CAPACITY + 8;
            for (int i = 0; i < writes; i++) {
                binding.write(new TileId(1, 0, i, 4, 4), null, stats);
            }
            assertEquals(writes - (TileDiskCache.WRITER_QUEUE_CAPACITY - 1), stats.getCount("diskDropped"));
        } finally {
            release.countDown();
            writer.shutdown();
            assertTrue(writer.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    /**
     * A saved, unmodified product with one band with data, its changes tracked.
     */
    /**
     * An empty .dim in a folder of its own: without a .data folder it is fingerprinted with the files beside it.
     */
    private File newDim(final String fileName) throws Exception {
        final File file = new File(folder.newFolder(fileName + ".folder"), fileName);
        assertTrue(file.createNewFile());
        return file;
    }

    private Product savedProduct(final String fileName) throws Exception {
        // a folder of its own: a .dim without a .data folder is fingerprinted with the files beside it
        final File file = new File(folder.newFolder(fileName + ".folder"), fileName);
        Files.writeString(file.toPath(), "data");
        final Product product = new Product("p", "TEST", 20, 10);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 20, 10, 10.0, 51.0, 0.01, 0.01, 0.0, 0.0));
        final Band band = product.addBand("b", ProductData.TYPE_FLOAT32);
        band.setImageInfo(new ImageInfo(new ColorPaletteDef(0, 100)));
        product.setFileLocation(file);
        product.setModified(false);
        TileDiskCache.trackDataChanges(product);
        return product;
    }

    private static CrsGeoCoding shiftedGeoCoding() {
        try {
            return new CrsGeoCoding(DefaultGeographicCRS.WGS84, 20, 10, 11.0, 51.0, 0.01, 0.01, 0.0, 0.0);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testColourChangesKeepTheProductCacheable() throws Exception {
        final Product product = savedProduct("colours.dim");
        final Band band = product.getBand("b");
        final RasterDataNode[] rasters = {band};
        final BooleanSupplier guard = TileDiskCache.staleGuard(product);
        final String key = TileDiskCache.productKey(product, rasters);
        assertNotNull(key);

        // Colour Manipulation: the raster's colours change, which marks the product modified
        band.setImageInfo(new ImageInfo(new ColorPaletteDef(0, 50)));
        band.fireImageInfoChanged();
        assertTrue(product.isModified());

        assertFalse("colours are not data", guard.getAsBoolean());
        assertEquals(key, TileDiskCache.productKey(product, rasters));
        // loading and releasing the raster data changes no pixel
        band.setRasterData(ProductData.createInstance(new float[20 * 10]));
        band.setRasterData(null);
        assertFalse(guard.getAsBoolean());
        assertEquals(key, TileDiskCache.productKey(product, rasters));
    }

    @Test
    @STTM("SNAP-4380")
    public void testDataChangesMakeTheProductStale() throws Exception {
        final List<java.util.function.Consumer<Product>> edits = List.of(
                p -> p.getBand("b").setNoDataValue(-1),
                p -> p.getBand("b").setNoDataValueUsed(true),
                p -> p.getBand("b").setValidPixelExpression("b > 0"),
                p -> p.getBand("b").setScalingFactor(2),
                p -> p.getBand("b").setScalingOffset(1),
                p -> {
                    final Band band = p.getBand("b");
                    band.setRasterData(ProductData.createInstance(new float[20 * 10]));
                    band.setRasterData(ProductData.createInstance(new float[20 * 10]));
                },
                p -> {
                    final Band band = p.getBand("b");
                    band.setRasterData(ProductData.createInstance(new float[20 * 10]));
                    band.getRasterData().setElemFloatAt(3, 7f);
                    band.fireProductNodeDataChanged();
                },
                p -> p.setSceneGeoCoding(shiftedGeoCoding()),
                p -> p.addBand("c", ProductData.TYPE_FLOAT32),
                p -> p.removeBand(p.getBand("b")));
        for (int i = 0; i < edits.size(); i++) {
            final Product product = savedProduct("edit" + i + ".dim");
            final RasterDataNode[] rasters = {product.getBand("b")};
            final BooleanSupplier guard = TileDiskCache.staleGuard(product);
            assertNotNull(TileDiskCache.productKey(product, rasters));

            edits.get(i).accept(product);

            assertTrue("edit " + i, guard.getAsBoolean());
            assertNull("edit " + i, TileDiskCache.productKey(product, rasters));
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testFileChangedOnDiskMakesTheBindingStale() throws Exception {
        final Product product = savedProduct("rewritten.dim");
        final BooleanSupplier guard = TileDiskCache.staleGuard(product, 0, DIRECT);
        assertFalse(guard.getAsBoolean());

        // rewritten by another program, or saved again
        Files.writeString(product.getFileLocation().toPath(), "other data");
        assertTrue(guard.getAsBoolean());
    }

    @Test
    @STTM("SNAP-4380")
    public void testFileIsCheckedAtMostOncePerInterval() throws Exception {
        final Product product = savedProduct("throttled.dim");
        final BooleanSupplier guard = TileDiskCache.staleGuard(product, java.util.concurrent.TimeUnit.HOURS.toNanos(1),
                                                                 DIRECT);
        assertFalse(guard.getAsBoolean());
        Files.writeString(product.getFileLocation().toPath(), "other data");
        assertFalse("not looked at again within the interval", guard.getAsBoolean());
    }

    @Test
    @STTM("SNAP-4380")
    public void testProductKeyFollowsTheRasterSettingsAndTheReader() throws Exception {
        final Product product = savedProduct("settings.dim");
        final Band band = product.getBand("b");
        final RasterDataNode[] rasters = {band};
        final List<String> keys = new ArrayList<>();
        final List<Runnable> settings = List.of(
                () -> { },
                () -> band.setScalingFactor(2),
                () -> band.setScalingOffset(1),
                () -> band.setNoDataValue(-1),
                () -> band.setNoDataValueUsed(true),
                () -> band.setValidPixelExpression("b > 0"),
                () -> {
                    final ProductReader reader = mock(ProductReader.class);
                    when(reader.getReaderPlugIn()).thenReturn(mock(org.esa.snap.core.dataio.ProductReaderPlugIn.class));
                    product.setProductReader(reader);
                });
        for (Runnable setting : settings) {
            setting.run();
            // the product tracked from here on, unedited: as when it is opened with these settings
            product.setModified(false);
            TileDiskCache.untrackDataChanges(product);
            TileDiskCache.trackDataChanges(product);
            final String key = TileDiskCache.productKey(product, rasters);
            assertNotNull(key);
            assertFalse("a new key for setting " + keys.size(), keys.contains(key));
            keys.add(key);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testProductKeyUsesTheCanonicalPath() throws Exception {
        final Product product = savedProduct("canonical.dim");
        final RasterDataNode[] rasters = {product.getBand("b")};
        final String key = TileDiskCache.productKey(product, rasters);
        final File file = product.getFileLocation();

        product.setFileLocation(new File(new File(file.getParentFile(), "."), file.getName()));
        product.setModified(false);
        TileDiskCache.untrackDataChanges(product);
        TileDiskCache.trackDataChanges(product);
        assertEquals(key, TileDiskCache.productKey(product, rasters));
    }

    @Test
    @STTM("SNAP-4380")
    public void testWritesBeyondTheCapEvictAtOnce() throws Exception {
        final Path root = folder.getRoot().toPath();
        final BufferedImage tile = randomTile(32, 32, 11);
        final TileDiskCache probe = new TileDiskCache(folder.newFolder("probe").toPath(), 1L << 30, DIRECT);
        probe.write(PRODUCT, IMAGE, new TileId(5, 0, 0, 32, 32), tile);
        final long fileSize = probe.size();
        assertTrue(fileSize > 0);

        final long cap = 2 * fileSize + fileSize / 2;
        final TileDiskCache cache = new TileDiskCache(root, cap, DIRECT);
        for (int i = 0; i < 5; i++) {
            cache.write(PRODUCT, IMAGE, new TileId(5, 0, i, 32, 32), tile);
            assertTrue("after write " + i + ": " + cache.size(), cache.size() <= cap);
        }
        assertEquals(cache.size(), cache.trackedBytes());
    }

    @Test
    @STTM("SNAP-4380")
    public void testNewCapIsEnforcedWhenTheWriterIsBusy() throws Exception {
        final Path root = folder.getRoot().toPath();
        final TileDiskCache filler = new TileDiskCache(root, 1L << 30, DIRECT);
        final BufferedImage tile = randomTile(32, 32, 13);
        for (int i = 0; i < 4; i++) {
            filler.write(PRODUCT, IMAGE, new TileId(5, 0, i, 32, 32), tile);
        }
        final long total = filler.size();

        // a writer whose queue is always full
        final Executor full = task -> {
            throw new java.util.concurrent.RejectedExecutionException("full");
        };
        final TileDiskCache cache = new TileDiskCache(root, 1L << 30, full);
        cache.setMaxBytes(total / 2);
        final long end = System.currentTimeMillis() + 10000;
        while (cache.size() > total / 2 && System.currentTimeMillis() < end) {
            Thread.sleep(20);
        }
        assertTrue("evicted although the writer rejected the task", cache.size() <= total / 2);
    }

    @Test
    @STTM("SNAP-4380")
    public void testStaleGuardStaysStaleAfterSave() throws Exception {
        final Product product = new Product("p", "TEST", 20, 10);
        final Band band = product.addBand("b", ProductData.TYPE_FLOAT32);
        product.setFileLocation(newDim("saved.dim"));
        product.setModified(false);
        final BooleanSupplier guard = TileDiskCache.staleGuard(product);
        assertFalse(guard.getAsBoolean());

        // edited, then saved to the same file: the key was made from the file before the edits
        band.setScalingFactor(2);
        assertTrue(guard.getAsBoolean());
        product.setModified(false);
        assertTrue("stays stale", guard.getAsBoolean());
    }

    // ---- round 4 ----

    @Test
    @STTM("SNAP-4380")
    public void testWritesAtTheCapDoNotWalkTheFolderEachTime() throws Exception {
        final BufferedImage tile = randomTile(32, 32, 17);
        final TileDiskCache probe = new TileDiskCache(folder.newFolder("probe").toPath(), 1L << 30, DIRECT);
        probe.write(PRODUCT, IMAGE, new TileId(5, 0, 0, 32, 32), tile);
        final long fileSize = probe.size();

        // room for 50 tiles: once full, every write goes beyond the cap
        final long cap = 50 * fileSize + fileSize / 2;
        final TileDiskCache cache = new TileDiskCache(folder.newFolder("cache").toPath(), cap, DIRECT);
        final int writes = 300;
        final int walksBefore = cache.walkCount();
        for (int i = 0; i < writes; i++) {
            cache.write(PRODUCT, IMAGE, new TileId(9, i / 100, i % 100, 32, 32), tile);
        }
        final int walks = cache.walkCount() - walksBefore;
        assertTrue("cap kept: " + cache.size(), cache.size() <= cap);
        // evicting down to 90 % of the cap leaves room for 5 tiles before the next walk (and its folder clean-up)
        assertTrue("walks " + walks, walks <= 2 * (writes - 50) / 5 + 4);
        assertEquals(cache.size(), cache.trackedBytes());
    }

    @Test
    @STTM("SNAP-4380")
    public void testEvictionThatCannotReachTheCapIsNotRepeatedForEveryWrite() throws Exception {
        final Path root = folder.getRoot().toPath();
        final BufferedImage tile = randomTile(32, 32, 19);
        final TileDiskCache probe = new TileDiskCache(folder.newFolder("probe").toPath(), 1L << 30, DIRECT);
        probe.write(PRODUCT, IMAGE, new TileId(5, 0, 0, 32, 32), tile);
        final long fileSize = probe.size();
        // a tile being written by another SNAP: young, so it is not evicted, and larger than the cap
        final long cap = 10 * fileSize;
        final Path busy = root.resolve(PRODUCT).resolve(IMAGE).resolve("5").resolve("9_9.png.tmp");
        Files.createDirectories(busy.getParent());
        Files.write(busy, new byte[(int) (2 * cap)]);

        final TileDiskCache cache = new TileDiskCache(root, cap, DIRECT);
        cache.setEvictRetry(TimeUnit.HOURS.toNanos(1), 64);
        final int walksBefore = cache.walkCount();
        for (int i = 0; i < 100; i++) {
            cache.write(PRODUCT, IMAGE, new TileId(9, 0, i, 32, 32), tile);
        }
        final int walks = cache.walkCount() - walksBefore;
        assertTrue("walks " + walks, walks <= 4);
    }

    @Test
    @STTM("SNAP-4380")
    public void testFileRewrittenWhileTheProductIsOpenGivesNoKey() throws Exception {
        // opened (and followed from then on)
        final Product product = savedProduct("rewritten-open.dim");
        final RasterDataNode[] rasters = {product.getBand("b")};
        final File file = product.getFileLocation();
        Files.setLastModifiedTime(file.toPath(), FileTime.fromMillis(1_000_000_000L));
        TileDiskCache.untrackDataChanges(product);
        TileDiskCache.trackDataChanges(product);
        assertNotNull(TileDiskCache.productKey(product, rasters));

        // another program rewrites the file; the pixels in memory are still those of the old file
        Files.writeString(file.toPath(), "other data, longer");
        assertNull("no key for the new file with the old pixels", TileDiskCache.productKey(product, rasters));
        assertTrue("a new binding is stale at once",
                   TileDiskCache.staleGuard(product, 0, DIRECT).getAsBoolean());
    }

    @Test
    @STTM("SNAP-4380")
    public void testChangedFileLengthOrTimeGivesAnotherKey() throws Exception {
        final File file = newDim("identity.dim");
        Files.writeString(file.toPath(), "data");
        Files.setLastModifiedTime(file.toPath(), FileTime.fromMillis(1_000_000_000L));
        final String first = keyOfFreshProduct(file);
        assertNotNull(first);

        Files.setLastModifiedTime(file.toPath(), FileTime.fromMillis(2_000_000_000L));
        final String touched = keyOfFreshProduct(file);
        assertNotNull(touched);
        assertNotEquals("modification time", first, touched);

        Files.writeString(file.toPath(), "data!");
        Files.setLastModifiedTime(file.toPath(), FileTime.fromMillis(2_000_000_000L));
        final String longer = keyOfFreshProduct(file);
        assertNotNull(longer);
        assertNotEquals("length", touched, longer);
    }

    private static String keyOfFreshProduct(final File file) {
        final Product product = new Product("p", "TEST", 20, 10);
        final Band band = product.addBand("b", ProductData.TYPE_FLOAT32);
        product.setFileLocation(file);
        product.setModified(false);
        return TileDiskCache.productKey(product, new RasterDataNode[]{band});
    }

    @Test
    @STTM("SNAP-4380")
    public void testMaskAndVectorEditsKeepTheProductCacheable() throws Exception {
        final Product product = savedProduct("masks.dim");
        final RasterDataNode[] rasters = {product.getBand("b")};
        final BooleanSupplier guard = TileDiskCache.staleGuard(product);
        final String key = TileDiskCache.productKey(product, rasters);
        assertNotNull(key);

        // a mask made in the Mask Manager, its colour, transparency and expression edited
        final Mask mask = Mask.BandMathsType.create("m", "", 20, 10, "b > 0", java.awt.Color.RED, 0.5);
        product.getMaskGroup().add(mask);
        mask.getSourceImage();
        mask.setImageColor(java.awt.Color.BLUE);
        mask.getSourceImage();
        mask.setImageTransparency(0.3);
        Mask.BandMathsType.setExpression(mask, "b > 1");
        mask.fireProductNodeDataChanged();
        // a vector drawn in a view: its vector data node, its mask and a pin
        final org.esa.snap.core.datamodel.VectorDataNode vector = new org.esa.snap.core.datamodel.VectorDataNode(
                "drawn", org.esa.snap.core.datamodel.Placemark.createGeometryFeatureType());
        product.getVectorDataGroup().add(vector);
        vector.fireFeaturesChanged();
        product.getPinGroup().add(org.esa.snap.core.datamodel.Placemark.createPointPlacemark(
                org.esa.snap.core.datamodel.PinDescriptor.getInstance(), "pin", "pin", "",
                new org.esa.snap.core.datamodel.PixelPos(5, 5), null, product.getSceneGeoCoding()));
        product.getMaskGroup().remove(mask);

        assertFalse("masks and vectors are not shown on the globe", guard.getAsBoolean());
        assertEquals(key, TileDiskCache.productKey(product, rasters));
    }

    @Test
    @STTM("SNAP-4380")
    public void testVirtualBandOverALoadingBandStaysCacheable() throws Exception {
        final Product product = savedProduct("virtual.dim");
        final Band band = product.getBand("b");
        final VirtualBand virtual = new VirtualBand("v", ProductData.TYPE_FLOAT32, 20, 10, "b * 2");
        product.addBand(virtual);
        // the virtual band was in the file
        product.setModified(false);
        TileDiskCache.untrackDataChanges(product);
        TileDiskCache.trackDataChanges(product);
        final RasterDataNode[] rasters = {band};
        final BooleanSupplier guard = TileDiskCache.staleGuard(product);
        final String key = TileDiskCache.productKey(product, rasters);
        assertNotNull(key);
        // its image follows the data of the band it refers to
        virtual.getSourceImage();

        band.setRasterData(ProductData.createInstance(new float[20 * 10]));
        band.setRasterData(null);
        assertFalse("loading the referenced band changes no pixel", guard.getAsBoolean());
        assertEquals(key, TileDiskCache.productKey(product, rasters));

        // a real edit of the band still counts
        band.setRasterData(ProductData.createInstance(new float[20 * 10]));
        band.getRasterData().setElemFloatAt(3, 7f);
        band.fireProductNodeDataChanged();
        assertTrue(guard.getAsBoolean());
        assertNull(TileDiskCache.productKey(product, rasters));
    }

    @Test
    @STTM("SNAP-4380")
    public void testVirtualBandExpressionEditIsADataChange() throws Exception {
        final Product product = savedProduct("virtual-expression.dim");
        final VirtualBand virtual = new VirtualBand("v", ProductData.TYPE_FLOAT32, 20, 10, "b * 2");
        product.addBand(virtual);
        product.setModified(false);
        TileDiskCache.untrackDataChanges(product);
        TileDiskCache.trackDataChanges(product);
        final BooleanSupplier guard = TileDiskCache.staleGuard(product);
        assertFalse(guard.getAsBoolean());

        virtual.setExpression("b * 3");
        assertTrue(guard.getAsBoolean());
    }

    @Test
    @STTM("SNAP-4380")
    public void testFollowingAProductDoesNotKeepItReachable() throws Exception {
        java.lang.ref.WeakReference<Product> ref = followedProductWithLoadedData();
        for (int i = 0; i < 50 && ref.get() != null; i++) {
            System.gc();
            Thread.sleep(20);
        }
        assertNull("collected", ref.get());
    }

    private java.lang.ref.WeakReference<Product> followedProductWithLoadedData() throws Exception {
        final Product product = savedProduct("collected.dim");
        // the data event of a load, without the data-changed event that normally follows at once
        product.getBand("b").fireProductNodeChanged(org.esa.snap.core.datamodel.DataNode.PROPERTY_NAME_DATA,
                                                    null, ProductData.createInstance(new float[20 * 10]));
        return new java.lang.ref.WeakReference<>(product);
    }

    @Test
    @STTM("SNAP-4380")
    public void testDataWrittenLongAfterALoadIsADataChange() throws Exception {
        final long timeout = TileDiskCache.loadingTimeoutNanos;
        try {
            final Product product = savedProduct("late-write.dim");
            final Band band = product.getBand("b");
            final BooleanSupplier guard = TileDiskCache.staleGuard(product);
            band.fireProductNodeChanged(org.esa.snap.core.datamodel.DataNode.PROPERTY_NAME_DATA,
                                        null, ProductData.createInstance(new float[20 * 10]));
            TileDiskCache.loadingTimeoutNanos = 0;
            Thread.sleep(5);
            band.fireProductNodeDataChanged();
            assertTrue(guard.getAsBoolean());
        } finally {
            TileDiskCache.loadingTimeoutNanos = timeout;
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testFileCheckNeverBlocksTheCaller() throws Exception {
        final Product product = savedProduct("slow-disk.dim");
        final List<Runnable> checks = new ArrayList<>();
        final BooleanSupplier guard = TileDiskCache.staleGuard(product, 0, checks::add);

        assertFalse(guard.getAsBoolean());
        assertEquals("the file is looked at off the caller's thread", 1, checks.size());
        // the check still runs (a slow drive): no second one is started
        assertFalse(guard.getAsBoolean());
        assertFalse(guard.getAsBoolean());
        assertEquals(1, checks.size());

        Files.writeString(product.getFileLocation().toPath(), "other data");
        checks.get(0).run();
        assertTrue("its result is used once it is known", guard.getAsBoolean());
    }

    @Test
    @STTM("SNAP-4380")
    public void testByteCountStaysRightWhileClearedDuringWrites() throws Exception {
        final ExecutorService writer = TileDiskCache.newWriter();
        final TileDiskCache cache = new TileDiskCache(folder.getRoot().toPath(), 1L << 30, writer);
        try {
            final BufferedImage tile = randomTile(32, 32, 23);
            final Thread clearing = new Thread(() -> {
                for (int i = 0; i < 20; i++) {
                    cache.clear();
                }
            });
            clearing.start();
            for (int i = 0; i < 400; i++) {
                while (true) {
                    final TileStats stats = new TileStats();
                    cache.bind(PRODUCT, IMAGE).write(new TileId(9, i / 100, i % 100, 32, 32), tile, stats);
                    if (stats.getCount("diskDropped") == 0) {
                        break;
                    }
                    Thread.sleep(1);
                }
            }
            clearing.join();
        } finally {
            writer.shutdown();
            assertTrue(writer.awaitTermination(30, TimeUnit.SECONDS));
        }
        assertEquals(cache.size(), cache.trackedBytes());
    }

    @Test
    @STTM("SNAP-4380")
    public void testShownMaskIsNotCached() throws Exception {
        final Product product = savedProduct("mask-shown.dim");
        final Mask mask = Mask.BandMathsType.create("m", "", 20, 10, "b > 0", java.awt.Color.RED, 0.5);
        product.getMaskGroup().add(mask);
        final RasterDataNode[] band = {product.getBand("b")};
        final String key = TileDiskCache.productKey(product, band);
        assertNotNull(key);
        assertNull("a mask's pixels follow its expression, not the file",
                   TileDiskCache.productKey(product, new RasterDataNode[]{mask}));

        // editing the mask leaves the band cacheable
        Mask.BandMathsType.setExpression(mask, "b > 1");
        mask.setImageColor(java.awt.Color.BLUE);
        assertEquals(key, TileDiskCache.productKey(product, band));
    }

    /**
     * Follows the product anew, as if it had been opened as it is now.
     */
    private static void reopen(final Product product) {
        TileDiskCache.untrackDataChanges(product);
        product.setModified(false);
    }

    @Test
    @STTM("SNAP-4380")
    public void testValidExpressionOverAMaskOrVirtualBandIsNotCached() throws Exception {
        final Product product = savedProduct("valid-expression.dim");
        final Band band = product.getBand("b");
        final Band other = product.addBand("c", ProductData.TYPE_FLOAT32);
        product.getMaskGroup().add(Mask.BandMathsType.create("m", "", 20, 10, "c > 0", java.awt.Color.RED, 0.5));
        product.addBand(new VirtualBand("v", ProductData.TYPE_FLOAT32, 20, 10, "c * 2"));
        final RasterDataNode[] rasters = {band};

        band.setValidPixelExpression("c > 0");
        reopen(product);
        assertNotNull("a plain band", TileDiskCache.productKey(product, rasters));

        band.setValidPixelExpression("m");
        reopen(product);
        assertNull("a mask, which the Mask Manager edits", TileDiskCache.productKey(product, rasters));

        band.setValidPixelExpression("v > 1");
        reopen(product);
        assertNull("a virtual band", TileDiskCache.productKey(product, rasters));

        // through a band whose own valid-pixel expression refers to a mask
        other.setValidPixelExpression("m");
        band.setValidPixelExpression("c > 0");
        reopen(product);
        assertNull("transitively", TileDiskCache.productKey(product, rasters));
    }

    @Test
    @STTM("SNAP-4380")
    public void testFolderProductIsNotCached() throws Exception {
        final File dir = folder.newFolder("product.znap");
        Files.writeString(dir.toPath().resolve("b.raw"), "data");
        final Product product = new Product("p", "TEST", 20, 10);
        final Band band = product.addBand("b", ProductData.TYPE_FLOAT32);
        product.setFileLocation(dir);
        product.setModified(false);
        assertNull("a folder keeps its length and time when a file in it is rewritten",
                   TileDiskCache.productKey(product, new RasterDataNode[]{band}));
        assertTrue(TileDiskCache.staleGuard(product, 0, DIRECT).getAsBoolean());
    }

    @Test
    @STTM("SNAP-4380")
    public void testRenamedBandMakesTheProductStale() throws Exception {
        final Product product = savedProduct("renamed.dim");
        final Band b = product.getBand("b");
        final RasterDataNode[] rasters = {b};
        final BooleanSupplier guard = TileDiskCache.staleGuard(product);
        assertNotNull(TileDiskCache.productKey(product, rasters));
        // two bands swap names without being saved: the key would name the other band's pixels
        b.setName("renamed");
        assertTrue(guard.getAsBoolean());
        assertNull(TileDiskCache.productKey(product, rasters));
    }

    @Test
    @STTM("SNAP-4380")
    public void testNewSampleCodingIsADataChange() throws Exception {
        final Product product = savedProduct("coding.dim");
        final Band b = product.addBand("classes", ProductData.TYPE_UINT8);
        reopen(product);
        final RasterDataNode[] rasters = {b};
        assertNotNull(TileDiskCache.productKey(product, rasters));
        final org.esa.snap.core.datamodel.IndexCoding coding = new org.esa.snap.core.datamodel.IndexCoding("classes");
        coding.addIndex("water", 1, "");
        product.getIndexCodingGroup().add(coding);
        b.setSampleCoding(coding);
        assertNull("an index band is coloured by class", TileDiskCache.productKey(product, rasters));
    }

    /**
     * Collects the records logged at WARNING or above while the action runs.
     */
    private static List<java.util.logging.LogRecord> warningsOf(final Runnable action) {
        return logsOf(java.util.logging.Level.WARNING, action);
    }

    /**
     * Collects the records logged at the given level or above while the action runs.
     */
    private static List<java.util.logging.LogRecord> logsOf(final java.util.logging.Level level,
                                                            final Runnable action) {
        final List<java.util.logging.LogRecord> warnings =
                java.util.Collections.synchronizedList(new ArrayList<>());
        final java.util.logging.Handler handler = new java.util.logging.Handler() {
            @Override
            public void publish(final java.util.logging.LogRecord record) {
                if (record.getLevel().intValue() >= level.intValue()) {
                    warnings.add(record);
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        org.esa.snap.core.util.SystemUtils.LOG.addHandler(handler);
        try {
            action.run();
        } finally {
            org.esa.snap.core.util.SystemUtils.LOG.removeHandler(handler);
        }
        return warnings;
    }

    @Test
    @STTM("SNAP-4380")
    public void testRepeatedWriteFailuresSwitchWritingOffWithOneWarning() throws Exception {
        // a folder that cannot be made: where the cache root should be is a file (as with a read-only folder or a
        // full disk, every write fails)
        final Path blocked = folder.newFile("not-a-folder").toPath();
        final TileDiskCache cache = new TileDiskCache(blocked.resolve("tiles"), 1L << 30, DIRECT);
        final BufferedImage tile = randomTile(8, 8, 3);
        final List<java.util.logging.LogRecord> warnings = warningsOf(() -> {
            for (int i = 0; i < 3 * TileDiskCache.MAX_WRITE_FAILURES; i++) {
                cache.write(PRODUCT, IMAGE, new TileId(4, 0, i, 8, 8), tile);
            }
        });
        assertTrue(cache.isWritingDisabled());
        assertEquals("one warning: " + warnings.size(), 1, warnings.size());

        final TileDiskCache healthy = new TileDiskCache(folder.newFolder("healthy").toPath(), 1L << 30, DIRECT);
        for (int i = 0; i < 3 * TileDiskCache.MAX_WRITE_FAILURES; i++) {
            healthy.write(PRODUCT, IMAGE, new TileId(4, 0, i, 8, 8), tile);
        }
        assertFalse(healthy.isWritingDisabled());
    }

    @Test
    @STTM("SNAP-4380")
    public void testAbsentMarkersCountAtANominalSize() throws Exception {
        final TileDiskCache cache = new TileDiskCache(folder.newFolder("markers").toPath(), 1L << 30, DIRECT);
        for (int i = 0; i < 10; i++) {
            cache.write(PRODUCT, IMAGE, new TileId(4, 0, i, 8, 8), null);
        }
        assertEquals("empty files still take a cluster each", 10 * TileDiskCache.MIN_FILE_BYTES,
                     cache.trackedBytes());
        assertEquals(cache.size(), cache.trackedBytes());
    }

    @Test
    @STTM("SNAP-4380")
    public void testEvictionThatCannotReachTheCapDoesNotWipeTheCache() throws Exception {
        final Path root = folder.newFolder("busy").toPath();
        final BufferedImage tile = randomTile(32, 32, 29);
        final long cap = 40 * TileDiskCache.MIN_FILE_BYTES;
        // a tile being written by another SNAP, larger than the cap: young, so it cannot be evicted
        final Path busy = root.resolve(PRODUCT).resolve(IMAGE).resolve("5").resolve("9_9.png.tmp");
        Files.createDirectories(busy.getParent());
        Files.write(busy, new byte[(int) (2 * cap)]);
        final TileDiskCache cache = new TileDiskCache(root, cap, DIRECT);
        cache.setEvictRetry(0, 1);
        for (int i = 0; i < 30; i++) {
            cache.write(PRODUCT, IMAGE, new TileId(9, 0, i, 32, 32), tile);
        }
        cache.evictToCap();
        final long tiles;
        try (java.util.stream.Stream<Path> files = Files.walk(root)) {
            tiles = files.filter(f -> f.toString().endsWith(".png")).count();
        }
        assertTrue("the most recent tiles are kept: " + tiles, tiles > 0);
        assertTrue(Files.exists(busy));
    }

    @Test
    @STTM("SNAP-4380")
    public void testProductKeyFollowsTheCodeThatMakesThePixels() throws Exception {
        final Product product = savedProduct("code.dim");
        final ProductReader reader = mock(ProductReader.class);
        final org.esa.snap.core.dataio.ProductReaderPlugIn plugIn =
                mock(org.esa.snap.core.dataio.ProductReaderPlugIn.class);
        when(reader.getReaderPlugIn()).thenReturn(plugIn);
        product.setProductReader(reader);
        reopen(product);
        final RasterDataNode[] rasters = {product.getBand("b")};
        final List<Class<?>> code = List.of(plugIn.getClass(), org.esa.snap.core.image.ImageManager.class,
                                            ProductTileRenderer.class);
        try {
            TileDiskCache.setCodeIdentity(c -> "release 1");
            final String key = TileDiskCache.productKey(product, rasters);
            assertNotNull(key);
            for (Class<?> updated : code) {
                // a module updated from the update centre, or a rebuild by a developer under the same SNAP version
                TileDiskCache.setCodeIdentity(c -> c == updated ? "release 2" : "release 1");
                final String other = TileDiskCache.productKey(product, rasters);
                assertNotNull(updated.getName(), other);
                assertNotEquals(updated.getName(), key, other);
            }
        } finally {
            TileDiskCache.setCodeIdentity(null);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testCodeIdentityFollowsTheJar() throws Exception {
        // the jar of a class: its path, length and time, so that a rebuilt jar under an unexpanded version is told apart
        final Path jar = folder.newFile("reader.jar").toPath();
        Files.writeString(jar, "classes");
        Files.setLastModifiedTime(jar, FileTime.fromMillis(1_000_000_000L));
        final String first = TileDiskCache.codeLocationIdentity(jar);
        assertNotNull(first);
        assertEquals(first, TileDiskCache.codeLocationIdentity(jar));
        Files.setLastModifiedTime(jar, FileTime.fromMillis(2_000_000_000L));
        assertNotEquals("rebuilt", first, TileDiskCache.codeLocationIdentity(jar));
        // snap-core comes from its jar here; this module's classes from a folder
        final String core = TileDiskCache.codeIdentity(org.esa.snap.core.image.ImageManager.class);
        assertTrue(core, core.contains(".jar"));
        assertNotNull(TileDiskCache.codeIdentity(ProductTileRenderer.class));
        assertSame("computed once per class", core,
                   TileDiskCache.codeIdentity(org.esa.snap.core.image.ImageManager.class));
    }

    @Test
    @STTM("SNAP-4380")
    public void testTilingVersionIsPartOfTheKey() throws Exception {
        final Product product = savedProduct("tiling.dim");
        final RasterDataNode[] rasters = {product.getBand("b")};
        final String key = TileDiskCache.productKey(product, rasters);
        final int version = TileDiskCache.tilingVersionForKeys;
        try {
            TileDiskCache.tilingVersionForKeys = version + 1;
            assertNotEquals(key, TileDiskCache.productKey(product, rasters));
        } finally {
            TileDiskCache.tilingVersionForKeys = version;
        }
        assertTrue("round 5 changed the renderer's output", TileDiskCache.TILING_VERSION >= 2);
    }

    private static void rewrite(final Path file, final String content, final long millis) throws Exception {
        Files.writeString(file, content);
        Files.setLastModifiedTime(file, FileTime.fromMillis(millis));
    }

    @Test
    @STTM("SNAP-4380")
    public void testDimapDataRewrittenUnderTheSameHeaderGivesAnotherKey() throws Exception {
        final Path dir = folder.newFolder("dimap").toPath();
        final Path dim = dir.resolve("p.dim");
        rewrite(dim, "<Dimap_Document/>", 1_000_000_000L);
        final Path data = Files.createDirectories(dir.resolve("p.data"));
        rewrite(data.resolve("b.hdr"), "ENVI", 1_000_000_000L);
        rewrite(data.resolve("b.img"), "pixels", 1_000_000_000L);
        final String first = keyOfFreshProduct(dim.toFile());
        assertNotNull(first);

        // the band written again (Band Maths saved into the product, another tool), the .dim untouched
        rewrite(data.resolve("b.img"), "pixels, more of them", 2_000_000_000L);
        final String rewritten = keyOfFreshProduct(dim.toFile());
        assertNotNull(rewritten);
        assertNotEquals(first, rewritten);

        // a copy over it with the same length and time (FAT32 keeps times to 2 s): the content probe tells
        rewrite(data.resolve("b.img"), "pixels, MORE of them", 2_000_000_000L);
        final String copied = keyOfFreshProduct(dim.toFile());
        assertNotNull(copied);
        assertNotEquals(rewritten, copied);
    }

    @Test
    @STTM("SNAP-4380")
    public void testEnviImageChangedUnderTheSameHeaderGivesAnotherKey() throws Exception {
        final Path dir = folder.newFolder("envi").toPath();
        final Path hdr = dir.resolve("x.hdr");
        rewrite(hdr, "ENVI\nsamples = 20", 1_000_000_000L);
        rewrite(dir.resolve("x.img"), "pixels", 1_000_000_000L);
        final String first = keyOfFreshProduct(hdr.toFile());
        assertNotNull(first);
        rewrite(dir.resolve("x.img"), "other pixels", 1_000_000_000L);
        assertNotEquals(first, keyOfFreshProduct(hdr.toFile()));
    }

    @Test
    @STTM("SNAP-4380")
    public void testProductFolderTooLargeOrDeepToFingerprintIsNotCached() throws Exception {
        final Path dir = folder.newFolder("safe").toPath();
        final Path manifest = dir.resolve("manifest.safe");
        rewrite(manifest, "<xfdu/>", 1_000_000_000L);
        Files.createDirectories(dir.resolve("measurement"));
        rewrite(dir.resolve("measurement").resolve("s1.tiff"), "pixels", 1_000_000_000L);
        assertNotNull(keyOfFreshProduct(manifest.toFile()));

        final int maxFiles = TileDiskCache.maxDataFiles;
        TileDiskCache.maxDataFiles = 5;
        try {
            for (int i = 0; i < 5; i++) {
                Files.writeString(dir.resolve("annotation-" + i + ".xml"), "a");
            }
            assertNull("more files than are looked at", keyOfFreshProduct(manifest.toFile()));
        } finally {
            TileDiskCache.maxDataFiles = maxFiles;
        }
        final Path deepDir = folder.newFolder("deep").toPath();
        final Path mtd = deepDir.resolve("MTD_MSIL2A.xml");
        rewrite(mtd, "<x/>", 1_000_000_000L);
        final Path r10m = Files.createDirectories(deepDir.resolve("GRANULE/L2A/IMG_DATA/R10m"));
        Files.writeString(r10m.resolve("B02.jp2"), "pixels");
        assertNull("deeper than the folders looked at", keyOfFreshProduct(mtd.toFile()));
    }

    @Test
    @STTM("SNAP-4380")
    public void testSameLengthAndTimeCopyOfASingleFileGivesAnotherKey() throws Exception {
        final Path tif = folder.newFolder("tif").toPath().resolve("x.tif");
        rewrite(tif, "pixels A", 1_000_000_000L);
        final String first = keyOfFreshProduct(tif.toFile());
        assertNotNull(first);
        rewrite(tif, "pixels B", 1_000_000_000L);
        assertNotEquals(first, keyOfFreshProduct(tif.toFile()));
    }

    @Test
    @STTM("SNAP-4380")
    public void testDataFileRewrittenWhileOpenMakesTheBindingStale() throws Exception {
        final Path dir = folder.newFolder("open-dimap").toPath();
        final Path dim = dir.resolve("p.dim");
        rewrite(dim, "<Dimap_Document/>", 1_000_000_000L);
        final Path data = Files.createDirectories(dir.resolve("p.data"));
        rewrite(data.resolve("b.img"), "pixels", 1_000_000_000L);
        final Product product = new Product("p", "TEST", 20, 10);
        final Band band = product.addBand("b", ProductData.TYPE_FLOAT32);
        product.setFileLocation(dim.toFile());
        product.setModified(false);
        TileDiskCache.trackDataChanges(product);
        final BooleanSupplier guard = TileDiskCache.staleGuard(product, 0, DIRECT);
        assertFalse(guard.getAsBoolean());
        rewrite(data.resolve("b.img"), "pixels, more of them", 2_000_000_000L);
        assertTrue(guard.getAsBoolean());
        assertNull(TileDiskCache.productKey(product, new RasterDataNode[]{band}));
    }

    @Test
    @STTM("SNAP-4380")
    public void testWritingSwitchedOffIsResumedByClearToggleAndProbe() throws Exception {
        final Path blocked = folder.newFile("blocked").toPath();
        final TileDiskCache cache = new TileDiskCache(blocked.resolve("tiles"), 1L << 30, DIRECT);
        final BufferedImage tile = randomTile(8, 8, 5);
        final Runnable failAll = () -> {
            for (int i = 0; i < TileDiskCache.MAX_WRITE_FAILURES; i++) {
                cache.write(PRODUCT, IMAGE, new TileId(4, 0, i, 8, 8), tile);
            }
        };
        warningsOf(failAll);
        assertTrue(cache.isWritingDisabled());
        cache.clear();
        assertFalse("Clear Cache starts afresh", cache.isWritingDisabled());

        warningsOf(failAll);
        assertTrue(cache.isWritingDisabled());
        cache.resumeWriting();
        assertFalse("switched off and on in the options", cache.isWritingDisabled());

        warningsOf(failAll);
        assertTrue(cache.isWritingDisabled());
        // the disk is writable again (space freed, folder fixed): a probe write after the interval succeeds
        Files.delete(blocked);
        cache.setWriteProbeIntervalNanos(0);
        final TileId id = new TileId(4, 1, 1, 8, 8);
        cache.write(PRODUCT, IMAGE, id, tile);
        assertFalse(cache.isWritingDisabled());
        assertTrue(cache.read(PRODUCT, IMAGE, id).isPresent());
    }

    @Test
    @STTM("SNAP-4380")
    public void testFileIdentityIsNotTakenOnTheEventDispatchThread() throws Exception {
        final File file = newDim("edt.dim");
        Files.writeString(file.toPath(), "data");
        final Product product = new Product("p", "TEST", 20, 10);
        final Band band = product.addBand("b", ProductData.TYPE_FLOAT32);
        product.setFileLocation(file);
        product.setModified(false);
        final List<Runnable> tasks = java.util.Collections.synchronizedList(new ArrayList<>());
        final Executor previous = TileDiskCache.baselineExecutor;
        TileDiskCache.baselineExecutor = tasks::add;
        try {
            final String[] onEdt = new String[1];
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                // a product added to a globe, as WWActivator does it
                TileDiskCache.trackDataChanges(product);
                onEdt[0] = TileDiskCache.productKey(product, new RasterDataNode[]{band});
            });
            assertFalse("the file is looked at in the background", tasks.isEmpty());
            assertNull("not cacheable before its file is known", onEdt[0]);
            runAll(tasks);
            assertNotNull(TileDiskCache.productKey(product, new RasterDataNode[]{band}));
        } finally {
            TileDiskCache.baselineExecutor = previous;
            TileDiskCache.untrackDataChanges(product);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testTiePointGridDiscontinuityChangeMakesTheProductStale() throws Exception {
        final Product product = savedProduct("discontinuity.dim");
        final org.esa.snap.core.datamodel.TiePointGrid grid = new org.esa.snap.core.datamodel.TiePointGrid(
                "lon", 3, 3, 0, 0, 10, 5, new float[9]);
        product.addTiePointGrid(grid);
        reopen(product);
        final RasterDataNode[] rasters = {product.getBand("b")};
        final BooleanSupplier guard = TileDiskCache.staleGuard(product);
        assertNotNull(TileDiskCache.productKey(product, rasters));
        assertFalse(guard.getAsBoolean());
        // fires no event, but changes how the longitudes interpolate
        grid.setDiscontinuity(org.esa.snap.core.datamodel.TiePointGrid.DISCONT_AT_180);
        assertTrue(guard.getAsBoolean());
        assertNull(TileDiskCache.productKey(product, rasters));
    }

    @Test
    @STTM("SNAP-4380")
    public void testAncillaryBandChangeMakesTheProductStale() throws Exception {
        final Product product = savedProduct("ancillary.dim");
        final Band uncertainty = product.addBand("u", ProductData.TYPE_FLOAT32);
        product.getBand("b").addAncillaryVariable(uncertainty, "flags");
        reopen(product);
        final RasterDataNode[] rasters = {product.getBand("b")};
        final BooleanSupplier guard = TileDiskCache.staleGuard(product);
        assertFalse(guard.getAsBoolean());
        // now the uncertainty of b: the image levels made later blend it in
        uncertainty.setAncillaryRelations("uncertainty");
        assertTrue(guard.getAsBoolean());
        assertNull(TileDiskCache.productKey(product, rasters));
    }

    /**
     * A tie-point grid stored with {@link org.esa.snap.core.datamodel.TiePointGrid#DISCONT_AUTO} and read lazily, as
     * the Sentinel-3 and DIMAP readers make them: its data comes from the reader when first asked for.
     */
    private static org.esa.snap.core.datamodel.TiePointGrid lazyAutoGrid(final Product product) throws Exception {
        final org.esa.snap.core.datamodel.TiePointGrid grid = new org.esa.snap.core.datamodel.TiePointGrid(
                "longitude", 3, 3, 0, 0, 10, 5);
        grid.setDiscontinuity(org.esa.snap.core.datamodel.TiePointGrid.DISCONT_AUTO);
        product.addTiePointGrid(grid);
        final ProductReader reader = mock(ProductReader.class);
        org.mockito.Mockito.doAnswer(invocation -> {
            final ProductData data = invocation.getArgument(5);
            final float[] lons = (float[]) data.getElems();
            java.util.Arrays.fill(lons, 170f);
            lons[1] = -175f; // across the antimeridian: resolved to DISCONT_AT_180
            return null;
        }).when(reader).readTiePointGridRasterData(org.mockito.ArgumentMatchers.any(),
                                                   org.mockito.ArgumentMatchers.anyInt(),
                                                   org.mockito.ArgumentMatchers.anyInt(),
                                                   org.mockito.ArgumentMatchers.anyInt(),
                                                   org.mockito.ArgumentMatchers.anyInt(),
                                                   org.mockito.ArgumentMatchers.any(),
                                                   org.mockito.ArgumentMatchers.any());
        product.setProductReader(reader);
        return grid;
    }

    @Test
    @STTM("SNAP-4380")
    public void testLazilyResolvedAutoDiscontinuityKeepsTheProductCacheable() throws Exception {
        final Product product = savedProduct("auto-discontinuity.dim");
        final org.esa.snap.core.datamodel.TiePointGrid grid = lazyAutoGrid(product);
        reopen(product);
        final RasterDataNode[] rasters = {product.getBand("b")};
        final BooleanSupplier guard = TileDiskCache.staleGuard(product, 0, DIRECT);
        final String key = TileDiskCache.productKey(product, rasters);
        assertNotNull(key);
        assertFalse(guard.getAsBoolean());

        // the geo-coding reads the grid (GeoBounds.of before the disk cache is bound): AUTO resolves to 180
        grid.getPixelDouble(5, 5);
        assertEquals(org.esa.snap.core.datamodel.TiePointGrid.DISCONT_AT_180, grid.getDiscontinuity());
        assertFalse("resolving AUTO is not a change", guard.getAsBoolean());
        assertEquals(key, TileDiskCache.productKey(product, rasters));

        // a change from the resolved mode is
        grid.setDiscontinuity(org.esa.snap.core.datamodel.TiePointGrid.DISCONT_AT_360);
        assertTrue(guard.getAsBoolean());
        assertNull(TileDiskCache.productKey(product, rasters));
    }

    @Test
    @STTM("SNAP-4380")
    public void testAutoDiscontinuitySetToNoneIsAChange() throws Exception {
        final Product product = savedProduct("auto-none.dim");
        final org.esa.snap.core.datamodel.TiePointGrid grid = lazyAutoGrid(product);
        reopen(product);
        final RasterDataNode[] rasters = {product.getBand("b")};
        assertNotNull(TileDiskCache.productKey(product, rasters));
        // AUTO only ever resolves to 180 or 360: NONE is set by hand
        grid.setDiscontinuity(org.esa.snap.core.datamodel.TiePointGrid.DISCONT_NONE);
        assertNull(TileDiskCache.productKey(product, rasters));
    }

    @Test
    @STTM("SNAP-4380")
    public void testDiskCacheTurnedOffForAProductIsLoggedOnceAtInfo() throws Exception {
        final Product product = savedProduct("logged-latch.dim");
        final File file = product.getFileLocation();
        // renaming a product forgets its file
        product.setName("latched-product");
        product.setFileLocation(file);
        final org.esa.snap.core.datamodel.TiePointGrid grid = lazyAutoGrid(product);
        reopen(product);
        final RasterDataNode[] rasters = {product.getBand("b")};
        assertNotNull(TileDiskCache.productKey(product, rasters));
        grid.setDiscontinuity(org.esa.snap.core.datamodel.TiePointGrid.DISCONT_NONE);
        final List<java.util.logging.LogRecord> infos = logsOf(java.util.logging.Level.INFO, () -> {
            for (int i = 0; i < 3; i++) {
                assertNull(TileDiskCache.productKey(product, rasters));
            }
        });
        assertEquals(infos.toString(), 1, infos.size());
        assertTrue(infos.get(0).getMessage(), infos.get(0).getMessage().contains(product.getName()));
    }

    private static void runAll(final List<Runnable> tasks) {
        while (!tasks.isEmpty()) {
            tasks.remove(0).run();
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testFileChecksRunOnADedicatedBoundedDaemonExecutor() throws Exception {
        assertNotSame(java.util.concurrent.ForkJoinPool.commonPool(), TileDiskCache.baselineExecutor);
        final java.util.concurrent.ThreadPoolExecutor files = TileDiskCache.fileExecutor();
        assertSame(files, TileDiskCache.fileExecutor());
        assertTrue("bounded", files.getQueue().remainingCapacity() < 10_000);
        final Thread[] ran = new Thread[1];
        files.submit(() -> ran[0] = Thread.currentThread()).get(10, TimeUnit.SECONDS);
        assertTrue(ran[0].isDaemon());
        assertTrue(ran[0].getName(), ran[0].getName().startsWith("WorldWind-TileDiskCache-files"));
    }

    @Test
    @STTM("SNAP-4380")
    public void testStaleGuardStatsTheEntryFileEachSecondAndWalksTheDataFilesLessOften() throws Exception {
        final Path dir = folder.newFolder("guard-dimap").toPath();
        final Path dim = dir.resolve("p.dim");
        rewrite(dim, "<Dimap_Document/>", 1_000_000_000L);
        final Path data = Files.createDirectories(dir.resolve("p.data"));
        rewrite(data.resolve("b.img"), "pixels", 1_000_000_000L);
        final Product product = new Product("p", "TEST", 20, 10);
        product.addBand("b", ProductData.TYPE_FLOAT32);
        product.setFileLocation(dim.toFile());
        product.setModified(false);
        TileDiskCache.trackDataChanges(product);
        final java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong();
        final long second = TimeUnit.SECONDS.toNanos(1);
        final BooleanSupplier guard = TileDiskCache.staleGuard(product, second, 10 * second, DIRECT, clock::get);
        final int walks = TileDiskCache.dataWalks();

        for (int i = 1; i <= 9; i++) {
            clock.set(i * second);
            assertFalse(guard.getAsBoolean());
        }
        assertEquals("the entry file only, each second", walks, TileDiskCache.dataWalks());
        clock.set(10 * second);
        assertFalse(guard.getAsBoolean());
        assertEquals("the data files every ten seconds", walks + 1, TileDiskCache.dataWalks());

        rewrite(data.resolve("b.img"), "pixels, more of them", 2_000_000_000L);
        clock.set(11 * second);
        assertFalse("not walked yet", guard.getAsBoolean());
        clock.set(20 * second);
        assertTrue(guard.getAsBoolean());
    }

    @Test
    @STTM("SNAP-4380")
    public void testEntryFileRewrittenIsSeenAtTheNextSecondStat() throws Exception {
        final Product product = savedProduct("guard-entry.dim");
        final java.util.concurrent.atomic.AtomicLong clock = new java.util.concurrent.atomic.AtomicLong();
        final long second = TimeUnit.SECONDS.toNanos(1);
        final BooleanSupplier guard = TileDiskCache.staleGuard(product, second, 10 * second, DIRECT, clock::get);
        assertFalse(guard.getAsBoolean());
        Files.writeString(product.getFileLocation().toPath(), "other data, longer");
        clock.set(second);
        assertTrue(guard.getAsBoolean());
    }

    @Test(timeout = 20_000)
    @STTM("SNAP-4380")
    public void testTimedOutIdentityIsNotWaitedForAgain() throws Exception {
        final Product product = savedProduct("pending.dim");
        TileDiskCache.untrackDataChanges(product);
        final RasterDataNode[] rasters = {product.getBand("b")};
        final List<Runnable> tasks = java.util.Collections.synchronizedList(new ArrayList<>());
        final Executor previous = TileDiskCache.baselineExecutor;
        final long previousWait = TileDiskCache.baselineWaitNanos;
        TileDiskCache.baselineExecutor = tasks::add;
        TileDiskCache.baselineWaitNanos = TimeUnit.MILLISECONDS.toNanos(300);
        try {
            // opened on the EDT: the file is looked at by a (here stalled) background task
            javax.swing.SwingUtilities.invokeAndWait(() -> TileDiskCache.trackDataChanges(product));
            long start = System.nanoTime();
            assertNull(TileDiskCache.productKey(product, rasters));
            assertTrue("waited once", System.nanoTime() - start >= TimeUnit.MILLISECONDS.toNanos(250));
            start = System.nanoTime();
            assertNull(TileDiskCache.productKey(product, rasters));
            assertNull(TileDiskCache.productKey(product, rasters));
            assertTrue("not waited for again", System.nanoTime() - start < TimeUnit.MILLISECONDS.toNanos(250));
            runAll(tasks);
            assertNotNull("known once the task ran", TileDiskCache.productKey(product, rasters));
        } finally {
            TileDiskCache.baselineExecutor = previous;
            TileDiskCache.baselineWaitNanos = previousWait;
            TileDiskCache.untrackDataChanges(product);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testIdentityIsTakenAtTheFirstKeyNotWhenTracked() throws Exception {
        final Path dir = folder.newFolder("deferred").toPath();
        final Path dim = dir.resolve("p.dim");
        rewrite(dim, "<Dimap_Document/>", 1_000_000_000L);
        rewrite(Files.createDirectories(dir.resolve("p.data")).resolve("b.img"), "pixels", 1_000_000_000L);
        final Product product = new Product("p", "TEST", 20, 10);
        final Band band = product.addBand("b", ProductData.TYPE_FLOAT32);
        product.setFileLocation(dim.toFile());
        product.setModified(false);
        final int walks = TileDiskCache.dataWalks();
        // every product opened in SNAP is followed, also when WorldWind is never used
        TileDiskCache.trackDataChanges(product);
        assertEquals("no folder walk when tracked", walks, TileDiskCache.dataWalks());
        assertNotNull(TileDiskCache.productKey(product, new RasterDataNode[]{band}));
        assertTrue("walked for the first key", TileDiskCache.dataWalks() > walks);
    }

    @Test
    @STTM("SNAP-4380")
    public void testEntryFileRewrittenBeforeTheFirstKeyGivesNoKey() throws Exception {
        // opened (followed, the entry file's length and time noted), then rewritten before WorldWind shows it
        final Product product = savedProduct("rewritten-before-key.dim");
        Files.writeString(product.getFileLocation().toPath(), "other data, longer");
        assertNull("the pixels in memory are those of the old file",
                   TileDiskCache.productKey(product, new RasterDataNode[]{product.getBand("b")}));
    }

    @Test
    @STTM("SNAP-4380")
    public void testDimWithoutDataFolderIsFingerprintedWithItsFolder() throws Exception {
        // a SPOT scene: METADATA.DIM beside the image, no BEAM-DIMAP .data folder
        final Path dir = folder.newFolder("spot").toPath();
        final Path dim = dir.resolve("METADATA.DIM");
        rewrite(dim, "<Dimap_Document/>", 1_000_000_000L);
        rewrite(dir.resolve("IMAGERY.TIF"), "pixels A", 1_000_000_000L);
        final String first = keyOfFreshProduct(dim.toFile());
        assertNotNull(first);
        rewrite(dir.resolve("IMAGERY.TIF"), "pixels B, longer", 1_000_000_000L);
        assertNotEquals(first, keyOfFreshProduct(dim.toFile()));
    }

    @Test
    @STTM("SNAP-4380")
    public void testEntryFileInAMetadataFolderIsFingerprintedWithTheProductRoot() throws Exception {
        // an RCM product: metadata/product.xml, the images in imagery/
        final Path dir = folder.newFolder("rcm").toPath();
        final Path xml = Files.createDirectories(dir.resolve("metadata")).resolve("product.xml");
        rewrite(xml, "<product/>", 1_000_000_000L);
        final Path imagery = Files.createDirectories(dir.resolve("imagery")).resolve("HH.tif");
        rewrite(imagery, "pixels A", 1_000_000_000L);
        final String first = keyOfFreshProduct(xml.toFile());
        assertNotNull(first);
        rewrite(imagery, "pixels B, longer", 1_000_000_000L);
        assertNotEquals(first, keyOfFreshProduct(xml.toFile()));
    }

    @Test
    @STTM("SNAP-4380")
    public void testVrtIsNotCached() throws Exception {
        // a GDAL virtual raster names source files anywhere
        final Path vrt = folder.newFolder("vrt").toPath().resolve("mosaic.vrt");
        rewrite(vrt, "<VRTDataset/>", 1_000_000_000L);
        assertNull(keyOfFreshProduct(vrt.toFile()));
    }

    @Test
    @STTM("SNAP-4380")
    public void testSidecarAndHiddenFilesDoNotChangeTheKey() throws Exception {
        final Path dir = folder.newFolder("sidecars").toPath();
        final Path hdr = dir.resolve("x.hdr");
        rewrite(hdr, "ENVI\nsamples = 20", 1_000_000_000L);
        rewrite(dir.resolve("x.img"), "pixels", 1_000_000_000L);
        final String first = keyOfFreshProduct(hdr.toFile());
        assertNotNull(first);
        // written by the Finder, Explorer, QGIS/GDAL and editors while the product is looked at
        for (String sidecar : new String[]{".DS_Store", "Thumbs.db", "desktop.ini", "x.img.aux.xml", ".x.img.swp"}) {
            Files.writeString(dir.resolve(sidecar), "sidecar " + sidecar);
        }
        assertTrue(Files.createDirectories(dir.resolve(".git")).resolve("index").toFile().createNewFile());
        assertEquals(first, keyOfFreshProduct(hdr.toFile()));
    }
}
