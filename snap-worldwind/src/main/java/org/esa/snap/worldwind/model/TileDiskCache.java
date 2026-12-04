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

import org.esa.snap.core.dataio.ProductReader;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.DataNode;
import org.esa.snap.core.datamodel.GeoCoding;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.Mask;
import org.esa.snap.core.datamodel.PixelPos;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductNode;
import org.esa.snap.core.datamodel.ProductNodeEvent;
import org.esa.snap.core.datamodel.ProductNodeListenerAdapter;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.core.datamodel.TiePointGrid;
import org.esa.snap.core.datamodel.VirtualBand;
import org.esa.snap.core.dataop.barithm.BandArithmetic;
import org.esa.snap.core.image.ImageManager;
import org.esa.snap.core.jexp.ParseException;
import org.esa.snap.core.util.SystemUtils;
import org.openide.modules.ModuleInfo;
import org.openide.modules.Modules;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.WeakHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.zip.CRC32;

/**
 * Keeps rendered product tiles on disk, so that a product opened again (also after a restart) shows at once instead
 * of being read, geo-coded and coloured again.
 * <p>
 * Tiles are PNG files at {@code <root>/<productKey>/<imageKey>/<level>/<row>_<col>.png}; a tile that does not touch
 * the product is an empty {@code .none} marker. The tiling ({@link #TILING_VERSION}) is part of the product key, not of
 * the folder: folders of an earlier, versioned layout ({@code v1}, {@code v2}) are deleted in the background when the
 * cache starts ({@link #deleteLegacyFolders}). The product key
 * changes with the product's files (see {@link #productKey}), the shown rasters' size and geo-coding, the SNAP version
 * and the code that makes the pixels (reader, snap-core's image code, this renderer), the image key with the colour
 * settings ({@link ImageInfoKey}), so a stale tile is never found. The cache is a cache: any disk error is a
 * miss, logged at FINE, and the tile is rendered instead.
 * <p>
 * Writes run on the writer executor and never block the render threads. Each file is written to a temporary file and
 * moved into place, so a reader never sees half a tile and two layers writing the same tile cannot collide. The
 * cache is kept under its cap by deleting the least recently used tiles: reading a tile touches its modification time.
 * The bytes on disk are counted as tiles are written, so the folder is only walked at start, when the cap changes and
 * when the count exceeds the cap; an eviction then deletes down to {@link #LOW_WATER} of the cap, so that the next
 * writes fit without another walk. The count covers this SNAP's writes only: two SNAP instances sharing the folder
 * each count their own, and each walk counts the folder anew.
 * <p>
 * Whether a product's tiles may be cached follows its data, not its "modified" flag, which colour changes set too
 * (see {@link #trackDataChanges}).
 */
public class TileDiskCache {

    /**
     * Returned by {@link #read} for a tile that does not touch the product; the renderer gives null for it.
     */
    public static final BufferedImage EMPTY = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);

    /**
     * The layout and rendering of the cached tiles: bump it when the tiling or the renderer changes, so that tiles
     * of the old kind are never read. Part of the product key; tiles of an older version are evicted with the others.
     */
    static final int TILING_VERSION = 2;
    /**
     * The tiling version written into the product keys; {@link #TILING_VERSION} but for tests.
     */
    static volatile int tilingVersionForKeys = TILING_VERSION;
    /**
     * The most files looked at to fingerprint the files that hold a product's pixels; a product with more is not
     * cached. Also the folders are looked at {@link #MAX_DATA_DEPTH} deep at most.
     */
    static volatile int maxDataFiles = 2000;
    static final int MAX_DATA_DEPTH = 3;
    /**
     * Bytes read at the start and at the end of a file for its content probe: tells a copy of the same length and
     * modification time (FAT32 keeps times to 2 s) from the original.
     */
    static final int PROBE_BYTES = 64 * 1024;
    /**
     * Single-file formats: their entry file holds the pixels. Any other entry file (a header, a manifest, metadata)
     * is fingerprinted with the files of its folder.
     */
    private static final Set<String> SINGLE_FILE_EXTENSIONS = Set.of(
            "tif", "tiff", "gtif", "btf", "nc", "nc4", "cdf", "h5", "he5", "hdf", "hdf5", "h4", "n1", "e1", "e2",
            "zip", "tgz", "tar", "gz", "jp2", "ntf", "nitf", "grb", "grib", "grb2", "grib2", "png", "jpg", "jpeg",
            "bmp", "gif");
    /**
     * File names of the files that hold no pixels and that other programs write beside a product while it is looked
     * at: the Finder's, Explorer's, GDAL's (QGIS) and editors' files. Left out of the data files, as are any files and
     * folders whose name starts with a dot.
     */
    private static final Set<String> SIDECAR_NAMES = Set.of(".ds_store", "thumbs.db", "desktop.ini");
    private static final String SIDECAR_SUFFIX = ".aux.xml";
    /**
     * The files of the products are looked at on this executor's threads: a small, bounded pool of daemon threads of
     * its own, so that a slow drive holds up neither the common pool nor SNAP's exit. A task it cannot take is
     * dropped: the product is then not cacheable, or its check is tried again later.
     */
    private static volatile ThreadPoolExecutor fileExecutor;
    private static final int FILE_THREADS = 2;
    private static final int FILE_QUEUE_CAPACITY = 256;
    private static final AtomicInteger fileThreadCount = new AtomicInteger();
    /**
     * Where the files of a product opened on the EDT are looked at (by {@link #trackDataChanges}); for tests.
     */
    static volatile Executor baselineExecutor = task -> fileExecutor().execute(task);
    /**
     * The longest a key waits, off the EDT, for the file identity being taken in the background; once waited for in
     * vain, the identity is not waited for again: the product is not cacheable until it is known.
     */
    static volatile long baselineWaitNanos = TimeUnit.SECONDS.toNanos(30);
    // the walks of data files, for tests
    private static final AtomicInteger DATA_WALKS = new AtomicInteger();
    /**
     * After writing was switched off, one write is tried this often: the disk may have room again.
     */
    static final long DEFAULT_WRITE_PROBE_NANOS = TimeUnit.MINUTES.toNanos(5);
    // the code identity of each class, computed once
    private static final ClassValue<String> CODE_IDENTITIES = new ClassValue<>() {
        @Override
        protected String computeValue(final Class<?> type) {
            return computeCodeIdentity(type);
        }
    };
    private static volatile Function<Class<?>, String> codeIdentityOverride;

    /**
     * Tiles waiting for the writer at most; each holds a rendered tile (1 MiB at 512 px) in memory.
     */
    static final int WRITER_QUEUE_CAPACITY = 32;

    private static final String PNG = ".png";
    private static final String ABSENT = ".none";
    private static final String TEMP = ".tmp";
    // a temporary file older than this was left by a crash; a younger one may be being written
    private static final long STALE_TEMP_MILLIS = 60_000L;
    private static final AtomicInteger writerCount = new AtomicInteger();
    // a binding looks at the product's entry file at most this often
    private static final long STAT_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(1);
    // and walks its data files (a folder of up to maxDataFiles files) at most this often
    static final long DATA_WALK_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(10);
    /**
     * An eviction deletes down to this share of the cap.
     */
    static final double LOW_WATER = 0.9;
    /**
     * After an eviction that could not get the cache under its cap (tiles in use by another SNAP, say), the folder is
     * walked again only after this many writes and {@link #DEFAULT_EVICT_RETRY_NANOS}.
     */
    static final int DEFAULT_EVICT_RETRY_WRITES = 64;
    static final long DEFAULT_EVICT_RETRY_NANOS = TimeUnit.SECONDS.toNanos(10);
    /**
     * Writes failing in a row (a read-only folder, a full disk) after which writing is switched off, logged once as a
     * warning; tiles are still read. Writing is resumed by {@link #clear}, {@link #resumeWriting} (the cache switched
     * on in the options) and a write tried every {@link #DEFAULT_WRITE_PROBE_NANOS} that succeeds.
     */
    static final int MAX_WRITE_FAILURES = 8;
    /**
     * Every file counts as a whole number of these towards the cap: the file system gives each file at least one
     * cluster, so the empty {@code .none} markers are not free.
     */
    static final long MIN_FILE_BYTES = 4096;
    /**
     * A raster whose data was loaded or released is expected to report the data change that follows at once; one
     * reported later is an edit.
     */
    static volatile long loadingTimeoutNanos = TimeUnit.SECONDS.toNanos(10);
    // the products whose data changes are followed, with whether their data changed since; weak, as the listener is
    // held by the product
    private static final Map<Product, DataChanges> DATA_CHANGES = Collections.synchronizedMap(new WeakHashMap<>());
    private static volatile String snapVersion;

    private final Path root;
    private volatile long maxBytes;
    private final Executor writer;
    // the bytes of the files in the cache, as counted since the last walk of the folder. Changed under the lock of the
    // cache only, together with the files: a write's move and its count, an eviction or a clear and their recount
    private final AtomicLong totalBytes = new AtomicLong();
    // folder walks, for tests
    private final AtomicInteger walks = new AtomicInteger();
    // set when the last eviction could not get under the cap: no walk before the given writes and time; guarded by this
    private boolean evictionFutile;
    private int writesSinceFutileEviction;
    private long futileEvictionNanos;
    private int evictRetryWrites = DEFAULT_EVICT_RETRY_WRITES;
    private long evictRetryNanos = DEFAULT_EVICT_RETRY_NANOS;
    // writes failed in a row, and whether writing is off for the session after too many
    private final AtomicInteger writeFailures = new AtomicInteger();
    private final AtomicBoolean writingDisabled = new AtomicBoolean();
    // when a write was last tried while writing is off
    private final AtomicLong lastWriteProbeNanos = new AtomicLong();
    private volatile long writeProbeIntervalNanos = DEFAULT_WRITE_PROBE_NANOS;

    /**
     * Also enforces the cap on the writer, as the previous session may have left more than it.
     */
    public TileDiskCache(final Path root, final long maxBytes, final Executor writer) {
        this.root = root;
        this.maxBytes = maxBytes;
        this.writer = writer;
        // one task: the writer's queue is the cache's to fill with tiles
        final Runnable start = () -> {
            deleteLegacyFolders();
            evictToCap();
        };
        if (!submit(start)) {
            runOnFileExecutor(start);
        }
    }

    /**
     * The folder of the product tiles in SNAP's cache folder, which all installed SNAP versions share. Neither the
     * tiling version nor the SNAP version is part of it but of the product key, so that the tiles of an older SNAP
     * are evicted with the others rather than left behind.
     */
    public static Path defaultRoot() {
        File cacheDir = SystemUtils.getCacheDir();
        if (cacheDir == null) {
            cacheDir = new File(SystemUtils.getApplicationDataDir(), "var/cache");
        }
        return cacheDir.toPath().resolve("worldwind").resolve("product-tiles");
    }

    /**
     * Deletes the folders of the earlier, versioned layout ({@code <root>/v1}, {@code <root>/v2}), whose tiles are
     * never read again; logged once at INFO if there were any. Product keys are hexadecimal, so no folder of the
     * current layout is named so.
     */
    private void deleteLegacyFolders() {
        final List<Path> legacy = new ArrayList<>();
        try (java.nio.file.DirectoryStream<Path> children = Files.newDirectoryStream(root)) {
            for (Path child : children) {
                if (child.getFileName().toString().matches("v\\d+") && Files.isDirectory(child)) {
                    legacy.add(child);
                }
            }
        } catch (IOException | RuntimeException e) {
            // no cache folder yet, or it cannot be listed: nothing to delete
            return;
        }
        if (legacy.isEmpty()) {
            return;
        }
        long bytes = 0;
        final StringJoiner names = new StringJoiner(", ");
        synchronized (this) {
            for (Path folder : legacy) {
                bytes += sizeOf(folder);
                clear(folder);
                try {
                    Files.deleteIfExists(folder);
                } catch (IOException e) {
                    // a file in use is left; the eviction counts it
                }
                names.add(folder.getFileName().toString());
            }
        }
        SystemUtils.LOG.info("WorldWind: deleted the product tiles of an earlier cache layout (" + names + ", " +
                             (bytes >> 20) + " MB) in " + root);
    }

    /**
     * The executor the product files are looked at on: two daemon threads, named, with a bounded queue.
     */
    static ThreadPoolExecutor fileExecutor() {
        ThreadPoolExecutor executor = fileExecutor;
        if (executor == null) {
            synchronized (TileDiskCache.class) {
                executor = fileExecutor;
                if (executor == null) {
                    executor = new ThreadPoolExecutor(FILE_THREADS, FILE_THREADS, 30, TimeUnit.SECONDS,
                                                      new ArrayBlockingQueue<>(FILE_QUEUE_CAPACITY), r -> {
                        final Thread t = new Thread(r, "WorldWind-TileDiskCache-files-" +
                                                       fileThreadCount.incrementAndGet());
                        t.setDaemon(true);
                        t.setPriority(Thread.MIN_PRIORITY);
                        return t;
                    });
                    executor.allowCoreThreadTimeOut(true);
                    fileExecutor = executor;
                }
            }
        }
        return executor;
    }

    private static void runOnFileExecutor(final Runnable task) {
        try {
            fileExecutor().execute(task);
        } catch (RejectedExecutionException e) {
            SystemUtils.LOG.fine("WorldWind: tile disk cache file task dropped, the queue is full");
        }
    }

    /**
     * A single background thread with a bounded queue that drops writes when the disk cannot keep up: a dropped
     * tile is only rendered again next time, whereas a blocked render thread would stall the globe.
     */
    public static ExecutorService newWriter() {
        final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                                                                   new ArrayBlockingQueue<>(WRITER_QUEUE_CAPACITY), r -> {
            final Thread t = new Thread(r, "WorldWind-TileDiskCache-" + writerCount.incrementAndGet());
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        // the default policy rejects with an exception: the cache drops the write and counts it as "diskDropped"
        return executor;
    }

    /**
     * Identifies the content of a product for the cache: its files (see {@link FileIdentity}), the size and geo-coding
     * of the shown rasters (tile ids are global, so two products of one file that differ in either must not share
     * tiles), the SNAP version and the code that makes the pixels: the reader plug-in's, snap-core's image code and
     * this module's renderer, each by its module version and its jar (see {@link #codeIdentity}), so that a module
     * updated from the update centre, or a developer's rebuild under an unexpanded version, renders anew.
     *
     * @param rasters the rasters shown
     * The settings that turn the file's samples into the shown values (scaling, no-data, valid-pixel expression) and
     * the reader are part of it too.
     *
     * @return the hexadecimal SHA-1, or null if the tiles must not be cached: the product has no file or its data
     * changed in this session ({@link #trackDataChanges}), its files on disk are no longer the ones it was read from
     * (another file, or another length or modification time of a file than when it was first followed), it is a
     * folder (a file inside may be rewritten without the folder's length or time changing), its files cannot be
     * fingerprinted (too many, too deep, unreadable), its files are still being looked at (on the EDT), it was read
     * with a subset (its pixels are
     * not simply those of the file), a shown raster is a virtual band or a mask (their expressions, which the Mask
     * Manager and vector drawing edit, are not part of the file), or a shown raster's valid-pixel expression refers,
     * directly or through other rasters' valid-pixel expressions, to a mask or a virtual band
     */
    public static String productKey(final Product product, final RasterDataNode[] rasters) {
        final File file = product.getFileLocation();
        if (file == null) {
            return null;
        }
        final DataChanges changes = trackDataChangesOf(product);
        final FileIdentity baseline = changes.baseline(product);
        if (changes.isChanged(product) || baseline == null || !baseline.location().equals(file.getAbsoluteFile()) ||
                !baseline.matchesDisk()) {
            // also when the file was rewritten since the product was opened: its pixels in memory are the old ones
            return null;
        }
        final ProductReader reader = product.getProductReader();
        if (reader != null && reader.getSubsetDef() != null) {
            return null;
        }
        for (RasterDataNode raster : rasters) {
            if (raster instanceof VirtualBand || raster instanceof Mask || validMaskUsesExpressions(raster, product)) {
                return null;
            }
        }
        final StringBuilder identity = new StringBuilder();
        identity.append("tiling ").append(tilingVersionForKeys).append('\n');
        identity.append(baseline.canonicalPath()).append('\n').append(baseline.length()).append('\n')
                .append(baseline.lastModified()).append('\n').append(baseline.data()).append('\n')
                .append(baseline.probe()).append('\n').append(snapVersion());
        if (reader != null) {
            final Class<?> readerCode = reader.getReaderPlugIn() != null ? reader.getReaderPlugIn().getClass() :
                    reader.getClass();
            identity.append('\n').append(readerCode.getName()).append(' ').append(codeIdentity(readerCode));
        }
        identity.append('\n').append(codeIdentity(ImageManager.class));
        identity.append('\n').append(codeIdentity(ProductTileRenderer.class));
        for (RasterDataNode raster : rasters) {
            identity.append('\n').append(raster.getRasterWidth()).append('x').append(raster.getRasterHeight());
            identity.append(String.format(Locale.ROOT, " scale %s %s nodata %b %s valid %s",
                                          raster.getScalingFactor(), raster.getScalingOffset(),
                                          raster.isNoDataValueUsed(), raster.getNoDataValue(),
                                          raster.getValidPixelExpression()));
            appendGeoFingerprint(identity, raster);
        }
        return ImageInfoKey.sha1(identity.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * True if the raster's valid-pixel expression refers to a mask or a virtual band, also through the valid-pixel
     * expressions of the rasters it refers to: their pixels follow expressions that are edited without a data change of
     * the raster, so the key could not tell. An expression that cannot be parsed counts as such too.
     */
    private static boolean validMaskUsesExpressions(final RasterDataNode raster, final Product product) {
        final Set<RasterDataNode> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        final Deque<RasterDataNode> todo = new ArrayDeque<>();
        todo.push(raster);
        while (!todo.isEmpty()) {
            final RasterDataNode node = todo.pop();
            if (!seen.add(node)) {
                continue;
            }
            final String expression = node.getValidPixelExpression();
            if (expression == null || expression.isBlank()) {
                continue;
            }
            final RasterDataNode[] referenced;
            try {
                referenced = BandArithmetic.getRefRasters(expression, product);
            } catch (ParseException | RuntimeException e) {
                return true;
            }
            for (RasterDataNode reference : referenced) {
                if (reference instanceof Mask || reference instanceof VirtualBand) {
                    return true;
                }
                todo.push(reference);
            }
        }
        return false;
    }

    /**
     * The geo-positions of the raster's corners and centre: tells a region subset, or a re-geo-coded product, from
     * the product it was made from.
     */
    private static void appendGeoFingerprint(final StringBuilder identity, final RasterDataNode raster) {
        final GeoCoding geoCoding = raster.getGeoCoding();
        if (geoCoding == null) {
            identity.append(" no geo-coding");
            return;
        }
        final double w = raster.getRasterWidth(), h = raster.getRasterHeight();
        final double[][] pixels = {{0.5, 0.5}, {w - 0.5, 0.5}, {0.5, h - 0.5}, {w - 0.5, h - 0.5}, {w / 2, h / 2}};
        final GeoPos geoPos = new GeoPos();
        for (double[] pixel : pixels) {
            final GeoPos pos = geoCoding.getGeoPos(new PixelPos(pixel[0], pixel[1]), geoPos);
            identity.append(' ');
            if (pos == null || !pos.isValid()) {
                identity.append('-');
            } else {
                identity.append(String.format(Locale.ROOT, "%.7f,%.7f", pos.lat, pos.lon));
            }
        }
    }

    /**
     * The real path, so that one file reached by two paths (a link, "." or a drive mapping) has one key.
     */
    private static String canonicalPath(final File file) {
        try {
            return file.toPath().toRealPath().toString();
        } catch (IOException | RuntimeException e) {
            return file.getPath();
        }
    }

    private static String snapVersion() {
        String version = snapVersion;
        if (version == null) {
            try {
                version = String.valueOf(SystemUtils.getReleaseVersion());
            } catch (RuntimeException e) {
                version = "unknown";
            }
            snapVersion = version;
        }
        return version;
    }

    /**
     * Uses this code identity instead of the modules' and jars' (for tests); null for the real one.
     */
    static void setCodeIdentity(final Function<Class<?>, String> provider) {
        codeIdentityOverride = provider;
    }

    /**
     * The identity of the code of a class: its NetBeans module's code name and versions where it is in a module, and
     * the file it was loaded from (its jar, or its class file) by path, length and modification time, which tells a
     * rebuilt jar from the old one when the version is not (a development build's unexpanded version). Computed once
     * per class.
     */
    static String codeIdentity(final Class<?> type) {
        final Function<Class<?>, String> override = codeIdentityOverride;
        return override != null ? override.apply(type) : CODE_IDENTITIES.get(type);
    }

    private static String computeCodeIdentity(final Class<?> type) {
        final StringBuilder identity = new StringBuilder();
        try {
            // only for a class of a module: asked outside SNAP (a test, a script), Modules would start the module system
            final ModuleInfo module = isInModule(type) ? Modules.getDefault().ownerOf(type) : null;
            if (module != null) {
                identity.append("module ").append(module.getCodeNameBase()).append(' ')
                        .append(module.getSpecificationVersion()).append(' ').append(module.getImplementationVersion())
                        .append(' ').append(module.getBuildVersion()).append("; ");
            }
        } catch (RuntimeException | LinkageError e) {
            // not in a module system: the file tells
        }
        final Path location = codeLocation(type);
        identity.append("code ").append(location != null ? codeLocationIdentity(location) : "unknown");
        return identity.toString();
    }

    /**
     * True if the class was loaded by the NetBeans module system.
     */
    private static boolean isInModule(final Class<?> type) {
        final ClassLoader loader = type.getClassLoader();
        return loader != null && loader.getClass().getName().startsWith("org.netbeans.");
    }

    /**
     * The jar a class was loaded from, or its class file when it comes from a folder; null if neither is a file.
     */
    private static Path codeLocation(final Class<?> type) {
        try {
            final String name = type.getName();
            final URL resource = type.getResource(name.substring(name.lastIndexOf('.') + 1) + ".class");
            if (resource != null) {
                if ("jar".equals(resource.getProtocol())) {
                    final String path = resource.getPath();
                    final int separator = path.indexOf("!/");
                    if (separator > 0) {
                        return Path.of(new URI(path.substring(0, separator)));
                    }
                } else if ("file".equals(resource.getProtocol())) {
                    return Path.of(resource.toURI());
                }
            }
            final java.security.CodeSource source = type.getProtectionDomain().getCodeSource();
            if (source != null && source.getLocation() != null && "file".equals(source.getLocation().getProtocol())) {
                return Path.of(source.getLocation().toURI());
            }
        } catch (Exception e) {
            // unknown: the module version and the class name are all there is
        }
        return null;
    }

    /**
     * A code file by its path, length and modification time.
     */
    static String codeLocationIdentity(final Path file) {
        try {
            final BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
            return file.toAbsolutePath() + " " + attributes.size() + " " + attributes.lastModifiedTime().toMillis();
        } catch (IOException | RuntimeException e) {
            return file.toAbsolutePath() + " unreadable";
        }
    }

    /**
     * The files a product was read from, as they were when the product was first followed: the pixels in memory are
     * those of these files. The entry file (the one opened) by its path, length and modification time; the files that
     * hold the pixels by their number, total length, newest modification time and names ({@link #data}); and a probe
     * of the content of the entry file and of the largest data file ({@link #probe}), which tells a copy of the same
     * length and time.
     * <p>
     * The data files are those of a BEAM-DIMAP product's {@code .data} folder, none for a single-file format (GeoTIFF,
     * NetCDF, HDF, a zipped product, ...), and for any other entry file (a SAFE manifest, an {@code MTD_*.xml}, an
     * ENVI header, a CEOS volume file, a {@code .dim} without a {@code .data} folder such as SPOT's
     * {@code METADATA.DIM}) the files of its folder, or of the folder above for an entry file in a {@code metadata}
     * folder (RCM's {@code metadata/product.xml}), {@link #MAX_DATA_DEPTH} folders deep and {@link #maxDataFiles}
     * files at most: a product beyond that, or with a file that cannot be read, is not cached. Sidecar files other
     * programs write beside a product ({@link #SIDECAR_NAMES}, {@code *.aux.xml}, hidden files) are left out. A GDAL
     * virtual raster ({@code .vrt}) is not cached: its source files may be anywhere.
     */
    private record FileIdentity(File location, String canonicalPath, long length, long lastModified, String data,
                                String probe) {

        /**
         * @return null if the file does not exist or is a folder (a folder-based product, e.g. ZNAP, whose files may
         * be rewritten without the folder's length or modification time changing), or its data files cannot be
         * fingerprinted
         */
        static FileIdentity of(final File file) {
            try {
                final File absolute = file.getAbsoluteFile();
                if (!absolute.isFile()) {
                    return null;
                }
                final DataFiles data = DataFiles.of(absolute.toPath());
                if (data == null) {
                    return null;
                }
                final String entryProbe = contentProbe(absolute.toPath());
                final String dataProbe = data.largest() != null ? contentProbe(data.largest()) : "";
                if (entryProbe == null || dataProbe == null) {
                    return null;
                }
                return new FileIdentity(absolute, TileDiskCache.canonicalPath(absolute), absolute.length(),
                                        absolute.lastModified(), data.summary(), entryProbe + " " + dataProbe);
            } catch (RuntimeException e) {
                SystemUtils.LOG.log(Level.FINE, "WorldWind: unable to fingerprint the product file " + file, e);
                return null;
            }
        }

        /**
         * True if the entry file and the data files have the length and times they had; the content is not probed
         * again.
         */
        boolean matchesDisk() {
            return matchesEntry() && matchesData();
        }

        /**
         * True if the entry file has the length and time it had: one look at the file.
         */
        boolean matchesEntry() {
            return location.exists() && location.length() == length && location.lastModified() == lastModified;
        }

        /**
         * True if the data files have the number, lengths, times and names they had: a walk of their folder.
         */
        boolean matchesData() {
            final DataFiles now = DataFiles.of(location.toPath());
            return now != null && now.summary().equals(data);
        }
    }

    /**
     * The length and modification time of a product's entry file when its data changes were first followed: one cheap
     * look at the file for every product opened, whereas its {@link FileIdentity} (a walk of its folder and a probe of
     * its content) is only taken when WorldWind first shows it. An identity taken from a file that no longer has this
     * length and time is that of a file rewritten since the product was read.
     */
    private record EntryStat(File location, long length, long lastModified) {

        /**
         * @return null if the file does not exist or is a folder
         */
        static EntryStat of(final File file) {
            final File absolute = file.getAbsoluteFile();
            if (!absolute.isFile()) {
                return null;
            }
            return new EntryStat(absolute, absolute.length(), absolute.lastModified());
        }

        boolean matches(final FileIdentity identity) {
            return identity.location().equals(location) && identity.length() == length &&
                    identity.lastModified() == lastModified;
        }
    }

    /**
     * The files that hold the pixels of a product besides its entry file: their number, total length, newest
     * modification time and names, and the largest of them.
     */
    private record DataFiles(String summary, Path largest) {

        static final DataFiles NONE = new DataFiles("", null);

        /**
         * @return the data files of the entry file, or null if they cannot be fingerprinted
         */
        static DataFiles of(final Path entry) {
            final String name = entry.getFileName().toString().toLowerCase(Locale.ROOT);
            final int dot = name.lastIndexOf('.');
            final String extension = dot >= 0 ? name.substring(dot + 1) : "";
            if (extension.equals("vrt")) {
                // its sources may lie anywhere
                return null;
            }
            if (extension.equals("dim")) {
                final Path dataDir = entry.resolveSibling(entry.getFileName().toString().substring(0, dot) + ".data");
                if (Files.isDirectory(dataDir)) {
                    // the band images and, one level down, vector data and tie-point grids
                    return walk(dataDir, 2, false);
                }
                // not BEAM-DIMAP (SPOT's METADATA.DIM): the images lie beside it
            } else if (SINGLE_FILE_EXTENSIONS.contains(extension)) {
                return NONE;
            }
            Path folder = entry.toAbsolutePath().getParent();
            if (folder != null && folder.getFileName() != null &&
                    folder.getFileName().toString().equalsIgnoreCase("metadata") && folder.getParent() != null) {
                // the header in the product's metadata folder (RCM): the images lie in the folders beside it
                folder = folder.getParent();
            }
            return folder != null ? walk(folder, MAX_DATA_DEPTH, true) : null;
        }

        /**
         * True for a file or folder that holds no pixels of the product: a sidecar file of another program or a
         * hidden file.
         */
        static boolean isIgnored(final Path path) {
            final Path fileName = path.getFileName();
            if (fileName == null) {
                return false;
            }
            final String name = fileName.toString().toLowerCase(Locale.ROOT);
            return name.startsWith(".") || SIDECAR_NAMES.contains(name) || name.endsWith(SIDECAR_SUFFIX);
        }

        /**
         * @param tooDeepBypasses true if a folder deeper than {@code depth} makes the product uncacheable, false if
         *                        it is ignored
         */
        private static DataFiles walk(final Path folder, final int depth, final boolean tooDeepBypasses) {
            final int maxFiles = maxDataFiles;
            final long[] counts = new long[4]; // files, bytes, newest time, hash of the names
            final Path[] largest = new Path[1];
            final long[] largestSize = {-1};
            final boolean[] refused = new boolean[1];
            DATA_WALKS.incrementAndGet();
            try {
                Files.walkFileTree(folder, EnumSet.noneOf(FileVisitOption.class), depth, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(final Path dir, final BasicFileAttributes attributes) {
                        return !dir.equals(folder) && isIgnored(dir) ? FileVisitResult.SKIP_SUBTREE :
                                FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(final Path file, final BasicFileAttributes attributes) {
                        if (isIgnored(file)) {
                            return FileVisitResult.CONTINUE;
                        }
                        if (attributes.isDirectory()) {
                            // a folder at the depth limit: its files are not looked at
                            if (tooDeepBypasses) {
                                refused[0] = true;
                                return FileVisitResult.TERMINATE;
                            }
                            return FileVisitResult.CONTINUE;
                        }
                        if (++counts[0] > maxFiles) {
                            refused[0] = true;
                            return FileVisitResult.TERMINATE;
                        }
                        counts[1] += attributes.size();
                        counts[2] = Math.max(counts[2], attributes.lastModifiedTime().toMillis());
                        counts[3] += folder.relativize(file).toString().hashCode();
                        if (attributes.size() > largestSize[0]) {
                            largestSize[0] = attributes.size();
                            largest[0] = file;
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(final Path file, final IOException e) {
                        refused[0] = true;
                        return FileVisitResult.TERMINATE;
                    }
                });
            } catch (IOException | RuntimeException e) {
                return null;
            }
            if (refused[0]) {
                return null;
            }
            return new DataFiles(String.format(Locale.ROOT, "%d files %d bytes newest %d names %x", counts[0],
                                               counts[1], counts[2], counts[3]), largest[0]);
        }
    }

    /**
     * A CRC-32 of the first and the last {@link #PROBE_BYTES} of a file, or null if it cannot be read.
     */
    static String contentProbe(final Path file) {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            final long size = channel.size();
            final CRC32 crc = new CRC32();
            final ByteBuffer buffer = ByteBuffer.allocate(PROBE_BYTES);
            readFully(channel, buffer, 0);
            crc.update(buffer.flip());
            if (size > PROBE_BYTES) {
                buffer.clear();
                readFully(channel, buffer, Math.max(PROBE_BYTES, size - PROBE_BYTES));
                crc.update(buffer.flip());
            }
            return Long.toHexString(crc.getValue());
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static void readFully(final FileChannel channel, final ByteBuffer buffer, final long position)
            throws IOException {
        long at = position;
        while (buffer.hasRemaining()) {
            final int read = channel.read(buffer, at);
            if (read < 0) {
                return;
            }
            at += read;
        }
    }

    /**
     * Notes the length and time of the product's entry file, in the background when called on the EDT (a product
     * opened or added to a globe).
     */
    private static CompletableFuture<EntryStat> entryStatOf(final File location) {
        if (!SwingUtilities.isEventDispatchThread()) {
            return CompletableFuture.completedFuture(EntryStat.of(location));
        }
        final CompletableFuture<EntryStat> stat = new CompletableFuture<>();
        try {
            baselineExecutor.execute(() -> {
                try {
                    stat.complete(EntryStat.of(location));
                } catch (Throwable e) {
                    stat.complete(null);
                }
            });
        } catch (RejectedExecutionException e) {
            stat.complete(null);
        }
        return stat;
    }

    /**
     * Takes the identity of the product's files once its entry file was looked at: in the background when called on
     * the EDT, else on this thread or, while the entry file is still being looked at, on the thread that looks at it.
     * An identity of a file that no longer has the entry file's length and time is none: the file was rewritten
     * since the product was read.
     */
    private static CompletableFuture<FileIdentity> identityOf(final CompletableFuture<EntryStat> entry) {
        final Function<EntryStat, FileIdentity> take = stat -> {
            try {
                if (stat == null) {
                    return null;
                }
                final FileIdentity identity = FileIdentity.of(stat.location());
                return identity != null && stat.matches(identity) ? identity : null;
            } catch (Throwable e) {
                return null;
            }
        };
        if (SwingUtilities.isEventDispatchThread()) {
            return entry.thenApplyAsync(take, baselineExecutor).exceptionally(e -> null);
        }
        if (entry.isDone()) {
            return CompletableFuture.completedFuture(take.apply(nowOrNull(entry)));
        }
        return entry.thenApply(take).exceptionally(e -> null);
    }

    /**
     * The value of a completed future, or null if it is not completed or completed exceptionally.
     */
    private static <T> T nowOrNull(final CompletableFuture<T> future) {
        try {
            return future.getNow(null);
        } catch (java.util.concurrent.CompletionException | java.util.concurrent.CancellationException e) {
            return null;
        }
    }

    private static boolean isNone(final CompletableFuture<?> future) {
        return future == null || future.isDone() && nowOrNull(future) == null;
    }

    /**
     * The discontinuity modes of the product's tie-point grids by name: set without an event, they change how a
     * tie-point geo-coding interpolates longitudes.
     */
    private static Map<String, Integer> discontinuitiesOf(final Product product) {
        final Map<String, Integer> modes = new java.util.HashMap<>();
        for (TiePointGrid grid : product.getTiePointGrids()) {
            modes.put(grid.getName(), grid.getDiscontinuity());
        }
        return modes;
    }

    /**
     * The walks of data files so far (for tests).
     */
    static int dataWalks() {
        return DATA_WALKS.get();
    }

    /**
     * Whether a product's data changed since its changes are followed, and the file it was read from. Written by the
     * product's listener, which may fire on any thread.
     * <p>
     * The events of masks (whose colour, transparency and expression the Mask Manager and vector drawing change) and of
     * vector data are ignored: a mask can be shown on the globe, but {@link #productKey} gives no key for a shown mask
     * nor for a raster whose valid-pixel expression refers to one, so no cached tile depends on a mask, and its edits
     * need not make the whole product stale. A virtual band's data events follow those of the rasters it refers to
     * (its image resets when they load), so only its expression counts for it. A raster renamed counts as a data
     * change: the key names the shown rasters, and two bands swapped by name would otherwise find each other's tiles.
     */
    private static final class DataChanges extends ProductNodeListenerAdapter {

        private static final Set<String> DATA_PROPERTIES = Set.of(
                RasterDataNode.PROPERTY_NAME_NO_DATA_VALUE, RasterDataNode.PROPERTY_NAME_NO_DATA_VALUE_USED,
                RasterDataNode.PROPERTY_NAME_VALID_PIXEL_EXPRESSION, RasterDataNode.PROPERTY_NAME_SCALING_FACTOR,
                RasterDataNode.PROPERTY_NAME_SCALING_OFFSET, RasterDataNode.PROPERTY_NAME_LOG_10_SCALED,
                RasterDataNode.PROPERTY_NAME_GEO_CODING, RasterDataNode.PROPERTY_NAME_IMAGE_TO_MODEL_TRANSFORM,
                VirtualBand.PROPERTY_NAME_EXPRESSION, Band.PROPERTY_NAME_SAMPLE_CODING, ProductNode.PROPERTY_NAME_NAME,
                // the uncertainty band the image levels made later blend in (ImageManager.getUncertaintyBand)
                RasterDataNode.PROPERTY_NAME_ANCILLARY_VARIABLES, RasterDataNode.PROPERTY_NAME_ANCILLARY_RELATIONS,
                "sourceImage");

        volatile boolean changed;
        // why the data counts as changed, said once at INFO when the cache is first refused for it
        private volatile String reason;
        private final AtomicBoolean reasonLogged = new AtomicBoolean();
        // rasters whose data was loaded or released, with when (System.nanoTime): the data event that follows changes
        // no pixel. Weak, as this listener is the value of a weak map keyed by the product the rasters refer to
        private final Map<ProductNode, Long> loading = Collections.synchronizedMap(new WeakHashMap<>());
        // the length and time of the entry file, noted when following starts (in the background on the EDT) or
        // when a file is first seen
        private CompletableFuture<EntryStat> entry;
        // the files the product was read from: taken when first asked for (WorldWind shows the product), from the
        // entry file noted
        private CompletableFuture<FileIdentity> baseline;
        // the identity waited for in vain: not waited for again until it is known
        private volatile CompletableFuture<FileIdentity> timedOut;
        // the location last looked at for a baseline, so that a folder or a missing file is not looked at again
        private File triedLocation;
        // the tie-point grids' discontinuity modes, by name: AUTO until the grid resolves it from its data
        private final Map<String, Integer> discontinuities;
        private final String productName;

        DataChanges(final boolean changed, final File location, final CompletableFuture<EntryStat> entry,
                    final Map<String, Integer> discontinuities, final String productName) {
            this.changed = changed;
            this.reason = changed ? "it was modified when first followed" : null;
            this.entry = entry;
            this.triedLocation = location;
            this.discontinuities = discontinuities;
            this.productName = productName;
        }

        /**
         * Marks the data changed for the rest of the session.
         */
        private void latch(final String why) {
            if (!changed) {
                reason = why;
                changed = true;
            }
        }

        /**
         * True if the data changed since following started; a tie-point grid's new discontinuity mode, which fires no
         * event, counts too and is latched here (see {@link #discontinuityChange}). The first time it is true the
         * product's tiles are said, once at INFO, to be kept off the disk cache, and why.
         */
        boolean isChanged(final Product product) {
            if (!changed) {
                final String change = discontinuityChange(product);
                if (change != null) {
                    latch(change);
                }
            }
            if (changed && reasonLogged.compareAndSet(false, true)) {
                SystemUtils.LOG.info("WorldWind: the tiles of " + productName + " are not kept in the disk cache " +
                                     "this session: " + (reason != null ? reason : "its data changed"));
            }
            return changed;
        }

        /**
         * A grid stored with {@link TiePointGrid#DISCONT_AUTO} resolves it to 180 or 360 when its data is first read
         * (by its geo-coding, or WorldWind's bounds of the product): that is no change, and the resolved mode is
         * noted. Any other new mode, also AUTO set to NONE (which AUTO never resolves to) or a resolved mode changed
         * again, is.
         *
         * @return what changed, or null
         */
        private synchronized String discontinuityChange(final Product product) {
            for (TiePointGrid grid : product.getTiePointGrids()) {
                final int now = grid.getDiscontinuity();
                final Integer known = discontinuities.get(grid.getName());
                if (known == null) {
                    // added or renamed since, which the events latch
                    discontinuities.put(grid.getName(), now);
                } else if (known != now) {
                    if (known == TiePointGrid.DISCONT_AUTO &&
                            (now == TiePointGrid.DISCONT_AT_180 || now == TiePointGrid.DISCONT_AT_360)) {
                        discontinuities.put(grid.getName(), now);
                    } else {
                        return "the discontinuity of the tie-point grid " + grid.getName() + " changed";
                    }
                }
            }
            return null;
        }

        /**
         * The files the pixels in memory come from, taken at the first call. A product without a file when it was
         * first followed (made in this session) takes the file it is first seen with, while its data is unchanged.
         */
        FileIdentity baseline(final Product product) {
            final CompletableFuture<FileIdentity> identity;
            synchronized (this) {
                final File location = product.getFileLocation();
                final boolean none = baseline != null ? isNone(baseline) : isNone(entry);
                if (none && !changed && location != null && !location.equals(triedLocation)) {
                    triedLocation = location;
                    entry = entryStatOf(location);
                    baseline = null;
                }
                if (baseline == null && entry != null) {
                    baseline = identityOf(entry);
                }
                identity = baseline;
            }
            // waited for outside the lock
            return resolve(identity);
        }

        /**
         * The identity once known: at once on the EDT (null while it is being taken), waited for elsewhere, but only
         * once: a slow drive must not hold up every key for {@link #baselineWaitNanos}.
         */
        private FileIdentity resolve(final CompletableFuture<FileIdentity> identity) {
            if (identity == null) {
                return null;
            }
            if (identity.isDone() || SwingUtilities.isEventDispatchThread()) {
                return nowOrNull(identity);
            }
            if (identity == timedOut) {
                return null;
            }
            try {
                return identity.get(baselineWaitNanos, TimeUnit.NANOSECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                timedOut = identity;
                SystemUtils.LOG.fine("WorldWind: the files of " + productName + " are still being looked at; " +
                                     "not cached until they are known");
                return null;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            } catch (Exception e) {
                return null;
            }
        }

        private static boolean isShowable(final ProductNode node) {
            return node instanceof RasterDataNode && !(node instanceof Mask);
        }

        @Override
        public void nodeChanged(final ProductNodeEvent event) {
            final ProductNode source = event.getSourceNode();
            final String property = event.getPropertyName();
            if (source instanceof Product) {
                if (Product.PROPERTY_NAME_SCENE_GEO_CODING.equals(property)) {
                    latch("its geo-coding changed");
                }
                return;
            }
            if (!isShowable(source)) {
                return;
            }
            if (DataNode.PROPERTY_NAME_DATA.equals(property)) {
                if (event.getOldValue() != null && event.getNewValue() != null) {
                    latch("the data of " + source.getName() + " was replaced");
                } else {
                    loading.put(source, System.nanoTime());
                }
            } else if (DATA_PROPERTIES.contains(property)) {
                latch("the " + property + " of " + source.getName() + " changed");
            }
            // colours (imageInfo), statistics, names and descriptions change no pixel
        }

        @Override
        public void nodeDataChanged(final ProductNodeEvent event) {
            final ProductNode source = event.getSourceNode();
            if (!isShowable(source)) {
                return;
            }
            final Long loadedAt = loading.remove(source);
            final boolean followsALoad = loadedAt != null && System.nanoTime() - loadedAt <= loadingTimeoutNanos;
            if (!followsALoad && !(source instanceof VirtualBand)) {
                latch("samples were written into " + source.getName());
            }
        }

        @Override
        public void nodeAdded(final ProductNodeEvent event) {
            nodeAddedOrRemoved(event.getSourceNode());
        }

        @Override
        public void nodeRemoved(final ProductNodeEvent event) {
            nodeAddedOrRemoved(event.getSourceNode());
        }

        private void nodeAddedOrRemoved(final ProductNode node) {
            // masks come and go with the vector data drawn in the views; they are not shown on the globe
            if (node instanceof Band && !(node instanceof Mask) || node instanceof TiePointGrid) {
                latch("the band or tie-point grid " + node.getName() + " was added or removed");
            }
        }
    }

    /**
     * Starts following the data changes of a product: edits of the rasters' samples, of the settings that turn them
     * into values (no-data, valid-pixel expression, scaling), of the geo-coding, and bands added or removed. Colour
     * changes are not data changes, although SNAP marks the product modified for them. Once changed, the data stays
     * changed for the session: saved edits change the file, and the keys made before name the old one.
     * <p>
     * A product already modified when it is first followed counts as changed, as what was modified is not known; the
     * globes follow each product as it is added to them. Called again, it changes nothing.
     * <p>
     * Cheap, as every product opened in SNAP is followed: only the entry file's length and time are noted (in the
     * background on the EDT). The files' identity (a walk of their folder and a content probe) is taken when a key is
     * first asked for.
     */
    public static void trackDataChanges(final Product product) {
        trackDataChangesOf(product);
    }

    private static DataChanges trackDataChangesOf(final Product product) {
        final DataChanges known = DATA_CHANGES.get(product);
        if (known != null) {
            return known;
        }
        // the entry file is looked at outside the lock, which all products share: a slow drive holds up this product
        // only; on the EDT (a product opened or added to a globe) in the background. Its data files are only looked
        // at when WorldWind first asks for the product's key
        final File location = product.getFileLocation();
        final CompletableFuture<EntryStat> entry = location != null ? entryStatOf(location) : null;
        synchronized (DATA_CHANGES) {
            DataChanges changes = DATA_CHANGES.get(product);
            if (changes == null) {
                changes = new DataChanges(product.isModified(), location, entry, discontinuitiesOf(product),
                                          product.getName());
                product.addProductNodeListener(changes);
                DATA_CHANGES.put(product, changes);
            }
            return changes;
        }
    }

    /**
     * True if the data changes of a product are followed.
     */
    public static boolean isTrackingDataChanges(final Product product) {
        return DATA_CHANGES.containsKey(product);
    }

    /**
     * Stops following a product, e.g. when it is closed; following it again starts from its current "modified" flag
     * and file.
     */
    public static void untrackDataChanges(final Product product) {
        synchronized (DATA_CHANGES) {
            final DataChanges changes = DATA_CHANGES.remove(product);
            if (changes != null) {
                product.removeProductNodeListener(changes);
            }
        }
    }

    /**
     * The staleness of a product's tiles for {@link #bind(String, String, BooleanSupplier)}: a data change (see
     * {@link #trackDataChanges}), a "Save As" to another file, after which the edits are no longer those of the file
     * the key names, or a change of the file on disk since the product was first followed (its length or modification
     * time). Once stale, it stays stale: the key names the file as it was.
     * <p>
     * The guard is asked on the render threads, so the files are looked at on a {@link #fileExecutor} thread, never
     * twice at a time: the entry file no more than once a second, its data files (a walk of their folder) no more
     * than every {@link #DATA_WALK_INTERVAL_NANOS ten seconds}. A slow drive delays the answer, not the tiles.
     */
    public static BooleanSupplier staleGuard(final Product product) {
        return staleGuard(product, STAT_INTERVAL_NANOS, DATA_WALK_INTERVAL_NANOS, TileDiskCache::runOnFileExecutor,
                          System::nanoTime);
    }

    /**
     * As {@link #staleGuard(Product)}, looking at the entry file and walking the data files at most every
     * {@code statIntervalNanos} (for tests).
     */
    static BooleanSupplier staleGuard(final Product product, final long statIntervalNanos, final Executor statExecutor) {
        return staleGuard(product, statIntervalNanos, statIntervalNanos, statExecutor, System::nanoTime);
    }

    static BooleanSupplier staleGuard(final Product product, final long statIntervalNanos,
                                      final long walkIntervalNanos, final Executor statExecutor,
                                      final java.util.function.LongSupplier clock) {
        final DataChanges changes = trackDataChangesOf(product);
        final FileIdentity baseline = changes.baseline(product);
        final File location = product.getFileLocation();
        final long created = clock.getAsLong();
        final AtomicLong lastStat = new AtomicLong(created);
        final AtomicLong lastWalk = new AtomicLong(created);
        final AtomicBoolean statRunning = new AtomicBoolean();
        final AtomicBoolean fileChanged = new AtomicBoolean();
        final AtomicBoolean seenStale = new AtomicBoolean();
        return () -> {
            if (seenStale.get()) {
                return true;
            }
            boolean stale = changes.isChanged(product) || baseline == null ||
                    !Objects.equals(product.getFileLocation(), location) || fileChanged.get();
            final long now = clock.getAsLong();
            if (!stale && now - lastStat.get() >= statIntervalNanos && statRunning.compareAndSet(false, true)) {
                lastStat.set(now);
                final boolean walk = now - lastWalk.get() >= walkIntervalNanos;
                if (walk) {
                    lastWalk.set(now);
                }
                try {
                    statExecutor.execute(() -> {
                        try {
                            if (!baseline.matchesEntry() || walk && !baseline.matchesData()) {
                                fileChanged.set(true);
                            }
                        } finally {
                            statRunning.set(false);
                        }
                    });
                } catch (RejectedExecutionException e) {
                    statRunning.set(false);
                }
                // known at once when the check ran on this thread
                stale = fileChanged.get();
            }
            if (stale) {
                seenStale.set(true);
            }
            return stale;
        };
    }

    /**
     * True once {@link #MAX_WRITE_FAILURES} writes failed in a row: no tile is written for the rest of the session.
     */
    public boolean isWritingDisabled() {
        return writingDisabled.get();
    }

    /**
     * Writes tiles again after writing was switched off by failures: when the cache is switched on in the options,
     * and by {@link #clear}.
     */
    public void resumeWriting() {
        writeFailures.set(0);
        writingDisabled.set(false);
    }

    /**
     * How often a write is tried while writing is off (for tests).
     */
    void setWriteProbeIntervalNanos(final long nanos) {
        this.writeProbeIntervalNanos = nanos;
    }

    /**
     * True if a write may be tried now: writing is on, or it is off and no write was tried for the probe interval.
     */
    private boolean mayWrite() {
        if (!writingDisabled.get()) {
            return true;
        }
        final long last = lastWriteProbeNanos.get();
        final long now = System.nanoTime();
        return now - last >= writeProbeIntervalNanos && lastWriteProbeNanos.compareAndSet(last, now);
    }

    public Path getRoot() {
        return root;
    }

    public long getMaxBytes() {
        return maxBytes;
    }

    /**
     * Evicts to the new cap on the writer, or on a pool thread if the writer's queue is full: a smaller cap is never
     * left unenforced.
     */
    public void setMaxBytes(final long maxBytes) {
        this.maxBytes = maxBytes;
        evictInBackground();
    }

    private void evictInBackground() {
        if (!submit(this::evictToCap)) {
            runOnFileExecutor(this::evictToCap);
        }
    }

    /**
     * The bytes in the cache as counted (for tests).
     */
    long trackedBytes() {
        return totalBytes.get();
    }

    /**
     * The tiles of one image; closed when the image is disposed, after which its writes are dropped.
     */
    public Binding bind(final String productKey, final String imageKey) {
        return bind(productKey, imageKey, () -> false);
    }

    /**
     * @param stale true while the image's content no longer matches the keys, e.g. the product has unsaved changes:
     *              its tiles are then neither read nor written
     */
    public Binding bind(final String productKey, final String imageKey, final BooleanSupplier stale) {
        return new Binding(productKey, imageKey, stale);
    }

    /**
     * @return the tile, {@link #EMPTY} if the tile does not touch the product, or empty if the tile is not cached
     * or cannot be read
     */
    public Optional<BufferedImage> read(final String productKey, final String imageKey, final TileId id) {
        final Path png = tilePath(productKey, imageKey, id, PNG);
        try {
            if (Files.isRegularFile(png)) {
                // from the file: a stream would be buffered through a temporary file for each tile
                final BufferedImage image = ImageIO.read(png.toFile());
                if (image == null || image.getWidth() != id.width() || image.getHeight() != id.height()) {
                    return Optional.empty();
                }
                touch(png);
                return Optional.of(toArgb(image));
            }
            final Path absent = tilePath(productKey, imageKey, id, ABSENT);
            if (Files.isRegularFile(absent)) {
                touch(absent);
                return Optional.of(EMPTY);
            }
        } catch (NoSuchFileException e) {
            // evicted meanwhile
        } catch (IOException | RuntimeException e) {
            SystemUtils.LOG.log(Level.FINE, "WorldWind: unable to read the cached tile " + png, e);
        }
        return Optional.empty();
    }

    /**
     * Writes a tile in the background.
     *
     * @param tileOrNull the tile, or null for a tile that does not touch the product
     */
    public void write(final String productKey, final String imageKey, final TileId id, final BufferedImage tileOrNull) {
        write(productKey, imageKey, id, tileOrNull, () -> false, TileStats.GLOBAL);
    }

    private void write(final String productKey, final String imageKey, final TileId id, final BufferedImage tileOrNull,
                       final BooleanSupplier dropped, final TileStats stats) {
        if (dropped.getAsBoolean() || !mayWrite()) {
            return;
        }
        final boolean probe = writingDisabled.get();
        final boolean queued = submit(() -> {
            if (dropped.getAsBoolean() || writingDisabled.get() && !probe) {
                return;
            }
            final long start = System.nanoTime();
            if (writeNow(productKey, imageKey, id, tileOrNull)) {
                stats.time(TileStats.Stage.DISK_WRITE, System.nanoTime() - start);
            }
            if (isEvictionDue()) {
                evictToCap();
            }
        });
        if (!queued) {
            stats.count("diskDropped");
        }
    }

    private boolean writeNow(final String productKey, final String imageKey, final TileId id,
                             final BufferedImage tileOrNull) {
        final Path target = tilePath(productKey, imageKey, id, tileOrNull != null ? PNG : ABSENT);
        Path temp = null;
        try {
            Files.createDirectories(target.getParent());
            temp = Files.createTempFile(target.getParent(), target.getFileName().toString(), TEMP);
            if (tileOrNull != null && !ImageIO.write(tileOrNull, "png", temp.toFile())) {
                throw new IOException("No PNG writer");
            }
            final long size = onDisk(Files.size(temp));
            // with the count, so that an eviction or a clear never counts a file the write counts again
            synchronized (this) {
                final long replaced = Files.isRegularFile(target) ? onDisk(Files.size(target)) : 0;
                try {
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                }
                totalBytes.addAndGet(size - replaced);
            }
            writeFailures.set(0);
            if (writingDisabled.compareAndSet(true, false)) {
                SystemUtils.LOG.info("WorldWind: product tiles are written to the disk cache " + root + " again");
            }
            return true;
        } catch (IOException | RuntimeException e) {
            SystemUtils.LOG.log(Level.FINE, "WorldWind: unable to cache the tile " + target, e);
            if (writeFailures.incrementAndGet() >= MAX_WRITE_FAILURES && writingDisabled.compareAndSet(false, true)) {
                lastWriteProbeNanos.set(System.nanoTime());
                // a read-only folder or a full disk: said once, instead of failing quietly on every tile
                SystemUtils.LOG.log(Level.WARNING, "WorldWind: unable to write product tiles to the disk cache " + root +
                                                   " (" + MAX_WRITE_FAILURES + " failures in a row); tiles are " +
                                                   "written again after Clear Cache, after switching the cache off " +
                                                   "and on, or when a write tried every few minutes succeeds", e);
            }
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // left for the eviction
                }
            }
            return false;
        }
    }

    /**
     * True if the count exceeds the cap, unless the last eviction could not get under it and fewer than
     * {@link #DEFAULT_EVICT_RETRY_WRITES} writes or less than {@link #DEFAULT_EVICT_RETRY_NANOS} have passed since:
     * the walk would find the same files again.
     */
    private synchronized boolean isEvictionDue() {
        if (totalBytes.get() <= maxBytes) {
            return false;
        }
        if (evictionFutile) {
            writesSinceFutileEviction++;
            return writesSinceFutileEviction >= evictRetryWrites &&
                    System.nanoTime() - futileEvictionNanos >= evictRetryNanos;
        }
        return true;
    }

    /**
     * How long an eviction that could not get under the cap holds off the next (for tests).
     */
    synchronized void setEvictRetry(final long nanos, final int writes) {
        this.evictRetryNanos = nanos;
        this.evictRetryWrites = writes;
    }

    /**
     * Folder walks so far (for tests).
     */
    int walkCount() {
        return walks.get();
    }

    /**
     * Counts the bytes in the cache anew (another SNAP may share the folder) and, if they exceed the cap, deletes the
     * least recently used tiles down to {@link #LOW_WATER} of it. Holds the lock of the cache, so that no write moves
     * a tile into place meanwhile.
     */
    public synchronized void evictToCap() {
        final List<Entry> entries = list();
        long total = 0;
        for (Entry entry : entries) {
            total += entry.size;
        }
        final long cap = maxBytes;
        evictionFutile = false;
        if (total <= cap) {
            totalBytes.set(total);
            return;
        }
        final long lowWater = (long) (cap * LOW_WATER);
        entries.sort(Comparator.comparingLong(e -> e.lastModified));
        final long now = System.currentTimeMillis();
        // the files that cannot be evicted: temporary files still being written (by this or another SNAP)
        long pinned = 0;
        for (Entry entry : entries) {
            if (isYoungTemp(entry, now)) {
                pinned += entry.size;
            }
        }
        // the evictable files are kept to what fits beside the pinned ones under the low water; if nothing does, to
        // the share of the cap above the low water, so that an eviction that cannot reach the cap does not wipe the
        // cache each time it is retried
        final long evictableTarget = Math.max(lowWater - pinned, cap - lowWater);
        long evictable = total - pinned;
        boolean deleted = false;
        for (Entry entry : entries) {
            if (total <= lowWater || evictable <= evictableTarget) {
                break;
            }
            if (isYoungTemp(entry, now)) {
                continue;
            }
            try {
                Files.deleteIfExists(entry.path);
                total -= entry.size;
                evictable -= entry.size;
                deleted = true;
            } catch (IOException e) {
                SystemUtils.LOG.log(Level.FINE, "WorldWind: unable to evict the cached tile " + entry.path, e);
            }
        }
        totalBytes.set(total);
        if (total > cap) {
            evictionFutile = true;
            writesSinceFutileEviction = 0;
            futileEvictionNanos = System.nanoTime();
        }
        if (deleted) {
            deleteEmptyFolders();
        }
    }

    private static boolean isYoungTemp(final Entry entry, final long now) {
        return entry.path.getFileName().toString().endsWith(TEMP) && now - entry.lastModified < STALE_TEMP_MILLIS;
    }

    /**
     * The bytes a file of this size counts for: whole {@link #MIN_FILE_BYTES}, at least one.
     */
    static long onDisk(final long size) {
        return Math.max(1, (size + MIN_FILE_BYTES - 1) / MIN_FILE_BYTES) * MIN_FILE_BYTES;
    }

    /**
     * @return the bytes of all files in the cache, each counted as {@link #onDisk}
     */
    public long size() {
        return sizeOf(root);
    }

    /**
     * The bytes of all files in a cache folder, without a cache (and its writer) for it.
     */
    public static long sizeOf(final Path root) {
        long total = 0;
        for (Entry entry : list(root)) {
            total += entry.size;
        }
        return total;
    }

    /**
     * Deletes all cached tiles; a file in use is skipped.
     */
    public synchronized void clear() {
        clear(root);
        totalBytes.set(sizeOf(root));
        // a fresh start: writing switched off by failures is tried again
        resumeWriting();
    }

    /**
     * Deletes all tiles of a cache folder, without a cache (and its writer) for it; a file in use is skipped.
     */
    public static void clear(final Path root) {
        for (Entry entry : list(root)) {
            try {
                Files.deleteIfExists(entry.path);
            } catch (IOException e) {
                SystemUtils.LOG.log(Level.FINE, "WorldWind: unable to delete the cached tile " + entry.path, e);
            }
        }
        deleteEmptyFolders(root);
    }

    Path tilePath(final String productKey, final String imageKey, final TileId id, final String suffix) {
        return root.resolve(productKey).resolve(imageKey).resolve(Integer.toString(id.level()))
                .resolve(id.row() + "_" + id.column() + suffix);
    }

    /**
     * @return false if the writer is shut down or its queue is full: the task is dropped
     */
    private boolean submit(final Runnable task) {
        try {
            writer.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException e) {
                    SystemUtils.LOG.log(Level.FINE, "WorldWind: tile disk cache task failed", e);
                }
            });
            return true;
        } catch (RejectedExecutionException e) {
            // the tile is rendered again next time
            return false;
        }
    }

    private static void touch(final Path file) {
        try {
            Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis()));
        } catch (IOException e) {
            // only the eviction order suffers
        }
    }

    private static BufferedImage toArgb(final BufferedImage image) {
        if (image.getType() == BufferedImage.TYPE_INT_ARGB) {
            return image;
        }
        // pixel by pixel rather than drawn, which would blend away the colour of transparent pixels
        final int width = image.getWidth();
        final int height = image.getHeight();
        final BufferedImage argb = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        argb.setRGB(0, 0, width, height, image.getRGB(0, 0, width, height, null, 0, width), 0, width);
        return argb;
    }

    private record Entry(Path path, long size, long lastModified) {
    }

    private List<Entry> list() {
        walks.incrementAndGet();
        return list(root);
    }

    private static List<Entry> list(final Path root) {
        final List<Entry> entries = new ArrayList<>();
        if (!Files.isDirectory(root)) {
            return entries;
        }
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    if (attributes.isRegularFile()) {
                        entries.add(new Entry(file, onDisk(attributes.size()),
                                              attributes.lastModifiedTime().toMillis()));
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            SystemUtils.LOG.log(Level.FINE, "WorldWind: unable to list the tile cache " + root, e);
        }
        return entries;
    }

    private void deleteEmptyFolders() {
        walks.incrementAndGet();
        deleteEmptyFolders(root);
    }

    private static void deleteEmptyFolders(final Path root) {
        if (!Files.isDirectory(root)) {
            return;
        }
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException e) {
                    if (!dir.equals(root)) {
                        try {
                            // fails while a writer puts a tile into it, which is fine
                            Files.deleteIfExists(dir);
                        } catch (IOException ignored) {
                            // not empty
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            // folders are left
        }
    }

    /**
     * The tiles of one image. Writes queued before {@link #close}, or before the content became stale, and run after
     * it are dropped too, so that a disposed or edited image never adds tiles.
     */
    public final class Binding {

        private final String productKey;
        private final String imageKey;
        private final BooleanSupplier stale;
        private volatile boolean closed;

        private Binding(final String productKey, final String imageKey, final BooleanSupplier stale) {
            this.productKey = productKey;
            this.imageKey = imageKey;
            this.stale = stale;
        }

        /**
         * Closed, or the content changed since the keys were made: an edited product rendered under the key of its
         * unchanged file would show the edits when the file is opened again.
         */
        private boolean isUnusable() {
            return closed || stale.getAsBoolean();
        }

        public Optional<BufferedImage> read(final TileId id) {
            return isUnusable() ? Optional.empty() : TileDiskCache.this.read(productKey, imageKey, id);
        }

        public void write(final TileId id, final BufferedImage tileOrNull) {
            write(id, tileOrNull, TileStats.GLOBAL);
        }

        public void write(final TileId id, final BufferedImage tileOrNull, final TileStats stats) {
            TileDiskCache.this.write(productKey, imageKey, id, tileOrNull, this::isUnusable, stats);
        }

        public void close() {
            closed = true;
        }

        public boolean isClosed() {
            return closed;
        }
    }
}
