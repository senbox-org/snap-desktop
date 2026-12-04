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
package org.esa.snap.worldwind;

import gov.nasa.worldwind.View;
import gov.nasa.worldwind.WorldWindow;
import gov.nasa.worldwind.avlist.AVKey;
import gov.nasa.worldwind.avlist.AVList;
import gov.nasa.worldwind.avlist.AVListImpl;
import gov.nasa.worldwind.event.RenderingEvent;
import gov.nasa.worldwind.event.RenderingListener;
import gov.nasa.worldwind.geom.Matrix;
import gov.nasa.worldwind.geom.LatLon;
import gov.nasa.worldwind.geom.Position;
import gov.nasa.worldwind.geom.Sector;
import gov.nasa.worldwind.globes.ElevationModel;
import gov.nasa.worldwind.globes.Globe;
import gov.nasa.worldwind.render.DrawContext;
import gov.nasa.worldwind.terrain.CompoundElevationModel;
import gov.nasa.worldwind.terrain.LocalElevationModel;
import gov.nasa.worldwind.view.orbit.OrbitView;
import org.esa.snap.core.dataio.ProductIO;
import org.esa.snap.core.dataio.ProductIOPlugInManager;
import org.esa.snap.core.dataio.ProductReader;
import org.esa.snap.core.dataio.ProductReaderPlugIn;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.rcp.util.Dialogs;
import org.esa.snap.worldwind.model.DemGrid;
import org.esa.snap.worldwind.preferences.WorldWindPreferences;

import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Component;
import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedByInterruptException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local DEM files (e.g. the Copernicus tiles SNAP downloads) as terrain of the globes, replacing WorldWind's own
 * elevations where they have data. The files are read in the background: the index of the usable files first, so
 * that detail terrain can be read at once, then the coarse terrain in batches of {@link #coarseBatch} files, nearest
 * the view first, each batch shown as soon as it is read.
 * <p>
 * All files are sampled coarsely, within {@link #coarseBudget}. When a view comes to rest over a small area (at most
 * {@link #DETAIL_MAX_SPAN_DEG} across), the files under it are also read at native resolution, within
 * {@link #detailBudget}, as a detail model that takes precedence over the coarse one. Only one detail model is
 * kept: the next replaces it. Only the views passed to {@link #watchForDetail} request it, and it is dropped when
 * the last of them is {@link #unwatch unwatched}. Detail terrain is read on a thread of its own, so that it never
 * waits for the coarse terrain of a large folder.
 * <p>
 * DEM files are read through their product reader, not through the band images, so that they do not fill JAI's
 * shared tile cache (see {@code DemGrid.readStrip}).
 * <p>
 * All methods except {@link #load}, {@link #scan}, {@link #loadDetail} and the pure helpers are called on the EDT.
 */
public final class LocalDemTerrain {

    /**
     * Memory for the heights of all files at most (see {@link #coarseBudget}): with many files, each is sampled more
     * coarsely.
     */
    static final long MAX_BYTES = 128L * 1024 * 1024;
    /**
     * Samples per row and column of one file at most; 1024 keeps a 1° Copernicus 30 m tile at about 100 m and 4 MB.
     */
    static final int MAX_SAMPLES = 1024;
    /**
     * Samples per row and column of one file at least (about 400 m for a 1° tile).
     */
    static final int MIN_SAMPLES = 256;
    static final float MISSING_DATA = DemGrid.NO_DATA;
    /**
     * Views showing more than this many degrees of latitude or longitude get no detail model.
     */
    static final double DETAIL_MAX_SPAN_DEG = 2.0;
    /**
     * Memory for the heights of the detail model: four 1 degree Copernicus 30 m tiles at native resolution.
     */
    static final long DETAIL_MAX_BYTES = 256L << 20;
    /**
     * A view whose eye is farther than this from its centre gets no detail model: about what a nadir view spanning
     * {@link #DETAIL_MAX_SPAN_DEG} needs.
     */
    static final double DETAIL_MAX_EYE_DISTANCE = 250_000.0;
    /**
     * How long a view must rest before the detail model for it is read.
     */
    static final int DETAIL_DELAY_MS = 1000;
    static final String GEOTIFF_FORMAT = "GeoTIFF";

    /**
     * Tells the user that the chosen folder gives no terrain; replaced in tests.
     */
    static Consumer<String> noTerrainMessage =
            message -> Dialogs.showWarning("Local DEM Terrain", message, "worldwind.localDem.noTerrain");

    // one coarse load at a time: a reload cancels the running one, which stops before its next file
    private static final ExecutorService LOADER = loader("WorldWind local DEM");
    // one detail read at a time, beside the coarse load: a newer request cancels the running one
    private static final ExecutorService DETAIL_LOADER = loader("WorldWind local DEM detail");

    /**
     * Reads a DEM file; replaced in tests.
     */
    interface DemReader {
        Product read(File file) throws IOException;
    }

    static DemReader demReader = LocalDemTerrain::readDemFile;
    /**
     * Files per batch of the coarse terrain: each batch is shown once read (replaced in tests).
     */
    static int coarseBatch = 16;

    // the globes with their windows, to redraw them when the terrain arrives; both weakly held
    private static final Map<Globe, WeakReference<WorldWindow>> globes = new WeakHashMap<>();
    // the coarse terrain: one model per batch of files
    private static final List<LocalElevationModel> terrain = new ArrayList<>();
    private static Future<?> loader;
    // the folder last loaded, also when it gave no terrain, so that new views do not read it again
    private static File loadedFolder;
    // read by the loader thread to notice that it was superseded, also when a reader swallowed the interrupt
    private static volatile int generation;

    // the usable files of the loaded folder and their bounds, from which detail models are read
    private static List<File> indexFiles = Collections.emptyList();
    private static List<double[]> indexBounds = Collections.emptyList();
    private static Map<File, List<File>> indexFallbacks = Collections.emptyMap();
    private static DetailElevationModel detail;
    // the files of the detail model being read, or else shown
    private static List<File> detailFiles;
    // the files of the detail model shown
    private static List<File> shownDetailFiles = Collections.emptyList();
    // counts, for tests
    private static int detailRequests;
    private static int detailInstalls;
    // the maximum heap, replaced in tests
    static LongSupplier maxHeap = () -> Runtime.getRuntime().maxMemory();
    private static Future<?> detailLoader;
    // read by the detail loader thread to notice that it was superseded, also when a reader swallowed the interrupt
    private static volatile int detailGeneration;
    // the windows whose view is followed, with their rendering listener; weakly held
    private static final Map<WorldWindow, RenderingListener> watched = new WeakHashMap<>();

    private LocalDemTerrain() {
    }

    private static ExecutorService loader(final String name) {
        return Executors.newSingleThreadExecutor(runnable -> {
            final Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            thread.setPriority(Thread.MIN_PRIORITY);
            return thread;
        });
    }

    /**
     * Gives a globe the local terrain, now or once it is loaded, as long as the preference is set.
     */
    static void attach(final Globe globe, final WorldWindow wwd) {
        globes.put(globe, new WeakReference<>(wwd));
        if (detail != null) {
            addTo(globe, detail);
        }
        for (LocalElevationModel model : terrain) {
            addTo(globe, model);
        }
        if (terrain.isEmpty() && loader == null && !WorldWindPreferences.getLocalDemDir().equals(loadedFolder)) {
            reload();
        }
    }

    /**
     * Reloads the terrain after the preferences changed.
     */
    public static void reload() {
        dropDetail();
        indexFiles = Collections.emptyList();
        indexBounds = Collections.emptyList();
        indexFallbacks = Collections.emptyMap();
        if (!terrain.isEmpty()) {
            for (Globe globe : globes.keySet()) {
                for (LocalElevationModel model : terrain) {
                    removeFrom(globe, model);
                }
            }
            terrain.clear();
            redrawAll();
        }
        final int thisGeneration = ++generation;
        if (loader != null) {
            // a load of the previous settings is still running: stop it, its result is discarded anyway
            loader.cancel(true);
            loader = null;
        }
        loadedFolder = null;
        if (!WorldWindPreferences.isLocalDemEnabled() || globes.isEmpty()) {
            return;
        }
        final File folder = WorldWindPreferences.getLocalDemDir();
        final LatLon center = viewCenter();
        loader = LOADER.submit(() -> loadInBackground(folder, center, thisGeneration));
    }

    /**
     * Scans the folder, publishes its index, then reads and publishes the coarse terrain batch by batch; on the
     * loader thread. Everything published is dropped on the EDT if a reload came in between.
     */
    private static void loadInBackground(final File folder, final LatLon center, final int thisGeneration) {
        Index index = null;
        boolean failed = false;
        try {
            // detail terrain can be read as soon as the first files are known
            final Consumer<Index> publishIndex = published -> SwingUtilities.invokeLater(() -> {
                if (thisGeneration == generation) {
                    indexFiles = published.files;
                    indexBounds = published.bounds;
                    indexFallbacks = published.fallbacks;
                    // a view that came to rest while the folder was scanned would otherwise wait for its next move
                    requestDetailForWatched();
                }
            });
            final BooleanSupplier superseded = () -> thisGeneration != generation;
            index = scan(folder, publishIndex, superseded);
            if (index != null) {
                publishIndex.accept(index);
                load(index, folder, center, coarseBatch, model -> SwingUtilities.invokeLater(() -> {
                    if (thisGeneration == generation) {
                        terrain.add(model);
                        for (Globe globe : globes.keySet()) {
                            addTo(globe, model);
                        }
                        redrawAll();
                    }
                }), superseded);
            }
        } catch (Throwable e) {
            // also errors such as OutOfMemoryError: the next reload must be able to start
            logFailure("WorldWind: unable to load the DEM files of " + folder + " as terrain", e);
            failed = true;
        }
        final Index resultIndex = index;
        final boolean interrupted = Thread.currentThread().isInterrupted() || thisGeneration != generation;
        final boolean loadFailed = failed;
        SwingUtilities.invokeLater(() -> {
            if (thisGeneration != generation) {
                return;
            }
            loader = null;
            loadedFolder = folder;
            if (terrain.isEmpty() && !interrupted) {
                noTerrainMessage.accept(noTerrainText(folder, resultIndex, loadFailed));
            }
        });
    }

    /**
     * Why a folder gave no terrain: the load failed, no GeoTIFFs were found, or those found could not be used.
     */
    static String noTerrainText(final File folder, final Index index, final boolean failed) {
        final String fallback = "\nThe globes show WorldWind's own elevations. " +
                                "Choose another folder in the WorldWind options.";
        if (failed) {
            return "The DEM files in " + folder + " could not be loaded as terrain (see the log)." + fallback;
        }
        final int found = index != null ? index.found : 0;
        if (found == 0) {
            return "No DEM GeoTIFFs were found in " + folder + "." + fallback;
        }
        return "The " + found + (found == 1 ? " GeoTIFF" : " GeoTIFFs") + " in " + folder + " could not be used " +
               "as terrain: unreadable, not a DEM on a lat/lon grid within -180..180 degrees, or without heights " +
               "(see the log)." + fallback;
    }

    /**
     * The centre of the view of a globe, to choose the DEM files when there are too many; null if unknown.
     */
    private static LatLon viewCenter() {
        for (WeakReference<WorldWindow> reference : globes.values()) {
            final WorldWindow wwd = reference.get();
            if (wwd == null || wwd.getView() == null) {
                continue;
            }
            final View view = wwd.getView();
            final Position position = view instanceof OrbitView ? ((OrbitView) view).getCenterPosition() : view.getEyePosition();
            if (position != null) {
                return position;
            }
        }
        return null;
    }

    private static void redrawAll() {
        for (WeakReference<WorldWindow> reference : globes.values()) {
            final WorldWindow wwd = reference.get();
            if (wwd != null) {
                wwd.redraw();
            }
        }
    }

    static LocalElevationModel load(final File folder) {
        return load(folder, null);
    }

    /**
     * Reads the DEM GeoTIFFs of a folder. Files that cannot be read, are not on a lat/lon grid or cross the
     * antimeridian are skipped. Of more than {@link #maxFiles} usable files, those nearest {@code center} are used.
     * Returns null if no file could be used, or if the thread was interrupted.
     */
    static LocalElevationModel load(final File folder, final LatLon center) {
        return load(scan(folder), folder, center);
    }

    /**
     * Reads the files of an index into one model, as {@link #load(Index, File, LatLon, int, Consumer)}; null if no
     * file could be used or the thread was interrupted.
     */
    static LocalElevationModel load(final Index index, final File folder, final LatLon center) {
        final LocalElevationModel[] model = new LocalElevationModel[1];
        final int used = load(index, folder, center, Integer.MAX_VALUE, m -> model[0] = m);
        return used > 0 && !Thread.currentThread().isInterrupted() ? model[0] : null;
    }

    /**
     * The usable DEM files of a folder and where they lie, as {minLat, maxLat, minLon, maxLon}.
     */
    static final class Index {
        final List<File> files;
        final List<double[]> bounds;
        // the GeoTIFFs found, usable or not
        final int found;
        // for a tile indexed at its finest of several resolutions, the coarser files of the same tile, finest first:
        // read instead if the finest cannot be (a partial download, say)
        final Map<File, List<File>> fallbacks;

        Index(final List<File> files, final List<double[]> bounds, final int found) {
            this(files, bounds, found, Collections.emptyMap());
        }

        Index(final List<File> files, final List<double[]> bounds, final int found,
              final Map<File, List<File>> fallbacks) {
            this.files = files;
            this.bounds = bounds;
            this.found = found;
            this.fallbacks = fallbacks;
        }
    }

    /**
     * Headers read between two publications of the index while a folder is scanned.
     */
    static final int INDEX_PUBLISH_EVERY = 16;

    // Copernicus DEM tiles (30 m COG_10, 90 m COG_30: the resolution in tenths of an arc-second), e.g.
    // Copernicus_DSM_COG_10_N45_00_E006_00_DEM.tif: 1 x 1 degree
    private static final Pattern COPERNICUS_NAME = Pattern.compile(
            "Copernicus_DSM(?:_COG)?_(\\d+)_([NS])(\\d{2})_00_([EW])(\\d{3})_00(?:_DEM)?\\.tiff?", Pattern.CASE_INSENSITIVE);
    // SRTM tiles named as their HGT files, e.g. N45E006.tif or N45E006.SRTMGL1.tif (GL1: 1 arc-second, GL3: 3):
    // 1 x 1 degree; the empty first group keeps the groups of the bounds where the Copernicus pattern has them
    private static final Pattern HGT_NAME = Pattern.compile(
            "()([NS])(\\d{2})([EW])(\\d{3})(?:\\.SRTMGL([13]))?\\.tiff?", Pattern.CASE_INSENSITIVE);
    // CGIAR SRTM 3 arc-second tiles, e.g. srtm_38_03.tif: 5 x 5 degrees, column 1 at 180 W, row 1 at 60 N
    private static final Pattern CGIAR_NAME = Pattern.compile("srtm_(\\d{2})_(\\d{2})\\.tiff?",Pattern.CASE_INSENSITIVE);

    /**
     * The bounds {minLat, maxLat, minLon, maxLon} a DEM tile's file name encodes, for the names SNAP's DEM auxdata
     * folders use (Copernicus 30 m and 90 m, SRTM 1 arc-second as HGT names, CGIAR SRTM 3 arc-second); null for
     * other names. The bounds are those of the tile's cell: the file's outer pixels may reach half a pixel further,
     * which does not matter for choosing the files under a view or nearest it.
     */
    static double[] boundsFromName(final String name) {
        Matcher matcher = COPERNICUS_NAME.matcher(name);
        if (!matcher.matches()) {
            matcher = HGT_NAME.matcher(name);
        }
        if (matcher.matches()) {
            final int lat = Integer.parseInt(matcher.group(3)) * (matcher.group(2).equalsIgnoreCase("S") ? -1 : 1);
            final int lon = Integer.parseInt(matcher.group(5)) * (matcher.group(4).equalsIgnoreCase("W") ? -1 : 1);
            if (lat < -90 || lat > 89 || lon < -180 || lon > 179) {
                return null;
            }
            return new double[]{lat, lat + 1, lon, lon + 1};
        }
        matcher = CGIAR_NAME.matcher(name);
        if (matcher.matches()) {
            final int column = Integer.parseInt(matcher.group(1));
            final int row = Integer.parseInt(matcher.group(2));
            if (column < 1 || column > 72 || row < 1 || row > 24) {
                return null;
            }
            final double north = 60.0 - (row - 1) * 5.0;
            final double west = -180.0 + (column - 1) * 5.0;
            return new double[]{north - 5.0, north, west, west + 5.0};
        }
        return null;
    }

    /**
     * The resolution in arc-seconds a DEM tile's file name tells: Copernicus 30 m 1, 90 m 3; SRTM HGT names with
     * {@code .SRTMGL1} or {@code .SRTMGL3} 1 or 3; CGIAR SRTM 3. Infinite if the name does not tell.
     */
    static double resolutionFromName(final String name) {
        Matcher matcher = COPERNICUS_NAME.matcher(name);
        if (matcher.matches()) {
            return Integer.parseInt(matcher.group(1)) / 10.0;
        }
        matcher = HGT_NAME.matcher(name);
        if (matcher.matches()) {
            return matcher.group(6) != null ? Integer.parseInt(matcher.group(6)) : Double.POSITIVE_INFINITY;
        }
        return CGIAR_NAME.matcher(name).matches() ? 3.0 : Double.POSITIVE_INFINITY;
    }

    static Index scan(final File folder) {
        return scan(folder, index -> { });
    }

    /**
     * Indexes the DEM GeoTIFFs of a folder, skipping files that cannot be read, are not on a lat/lon grid or cross
     * the antimeridian. Tiles whose names encode their bounds ({@link #boundsFromName}) are indexed from the name
     * alone and published to {@code progress} at once, before any file is opened; the headers of the other files are
     * read after, and the index is published again every {@link #INDEX_PUBLISH_EVERY} of them, so that detail terrain
     * never waits for a whole folder of headers. A named tile that turns out unreadable is skipped when it is read.
     * Returns null if the thread was interrupted.
     */
    static Index scan(final File folder, final Consumer<Index> progress) {
        return scan(folder, progress, () -> false);
    }

    /**
     * As {@link #scan(File, Consumer)}, also stopping before the next header when {@code cancelled} says so: a reader
     * may swallow the interrupt of a reload. Of tiles named with the same bounds (the same tile in SNAP's 30 m and
     * 90 m Copernicus folders, say) only the finest by {@link #resolutionFromName} is indexed, the first by path among
     * equals, so that a duplicate takes neither a file slot nor a share of the detail budget. The others are kept as
     * its {@link Index#fallbacks}, read instead if the finest cannot be read (a partial download, say), as the name
     * alone decided. The folder walk stops too when {@code cancelled} says so.
     */
    static Index scan(final File folder, final Consumer<Index> progress, final BooleanSupplier cancelled) {
        final List<File> usable = new ArrayList<>();
        final List<double[]> bounds = new ArrayList<>();
        final List<File> found = DemGrid.findDemFiles(folder, Integer.MAX_VALUE, cancelled);
        if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean()) {
            return null; // superseded by a reload during the walk
        }
        final List<File> unnamed = new ArrayList<>();
        // the index in usable of each tile named, by its bounds
        final Map<String, Integer> named = new HashMap<>();
        // the files of a tile named that lost to a finer (or earlier) one, by its bounds
        final Map<String, List<File>> losers = new HashMap<>();
        for (File file : found) {
            final double[] fileBounds = boundsFromName(file.getName());
            if (fileBounds == null) {
                unnamed.add(file);
                continue;
            }
            final String key = Arrays.toString(fileBounds);
            final Integer known = named.get(key);
            if (known == null) {
                named.put(key, usable.size());
                usable.add(file);
                bounds.add(fileBounds);
                continue;
            }
            final File kept = usable.get(known);
            final List<File> lost = losers.computeIfAbsent(key, k -> new ArrayList<>());
            if (resolutionFromName(file.getName()) < resolutionFromName(kept.getName())) {
                usable.set(known, file);
                lost.add(kept);
                SystemUtils.LOG.fine("WorldWind: " + kept + " kept in reserve, " + file + " is the same tile finer");
            } else {
                lost.add(file);
                SystemUtils.LOG.fine("WorldWind: " + file + " kept in reserve, " + kept + " is the same tile");
            }
        }
        final Map<File, List<File>> fallbacks = new HashMap<>();
        for (Map.Entry<String, List<File>> entry : losers.entrySet()) {
            final List<File> reserve = entry.getValue();
            // finest first; a stable sort keeps the path order among equals
            reserve.sort(Comparator.comparingDouble(f -> resolutionFromName(f.getName())));
            fallbacks.put(usable.get(named.get(entry.getKey())), Collections.unmodifiableList(reserve));
        }
        final Map<File, List<File>> readOnlyFallbacks = Collections.unmodifiableMap(fallbacks);
        if (!usable.isEmpty()) {
            progress.accept(snapshot(usable, bounds, found.size(), readOnlyFallbacks));
        }
        int sincePublished = 0;
        for (File file : unnamed) {
            if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean()) {
                return null; // superseded by a reload
            }
            Product product = null;
            try {
                product = readDem(file);
                if (product == null) {
                    SystemUtils.LOG.info("WorldWind: no reader for " + file.getName() + ", not used as terrain");
                    continue;
                }
                final double[] fileBounds = DemGrid.bounds(product);
                if (fileBounds == null) {
                    SystemUtils.LOG.info("WorldWind: " + file.getName() + " is not a DEM on a lat/lon grid within " +
                                         "-180..180 degrees, not used as terrain");
                    continue;
                }
                usable.add(file);
                bounds.add(fileBounds);
                if (++sincePublished >= INDEX_PUBLISH_EVERY) {
                    sincePublished = 0;
                    progress.accept(snapshot(usable, bounds, found.size(), readOnlyFallbacks));
                }
            } catch (Exception e) {
                logFailure("WorldWind: unable to use " + file + " as terrain", e);
            } finally {
                if (product != null) {
                    product.dispose();
                }
            }
        }
        return new Index(usable, bounds, found.size(), readOnlyFallbacks);
    }

    private static Index snapshot(final List<File> files, final List<double[]> bounds, final int found,
                                  final Map<File, List<File>> fallbacks) {
        return new Index(new ArrayList<>(files), new ArrayList<>(bounds), found, fallbacks);
    }

    /**
     * Makes the heights of a DEM product, or null if it holds none.
     */
    interface GridMaker {
        DemGrid make(Product product) throws IOException;
    }

    /**
     * Reads a file's heights, or else those of the first of its {@code fallbacks} (the same tile, coarser) that can be
     * read: a file that fails to open or read, or holds no heights, is logged and the next is tried. Each product is
     * disposed once its heights are made. Stops trying when the thread is interrupted.
     *
     * @return the heights, or null if no file gave any
     */
    static DemGrid readGrid(final File file, final Map<File, List<File>> fallbacks, final GridMaker maker,
                            final String use) {
        return readGrid(file, fallbacks, maker, use, () -> false);
    }

    /**
     * As {@link #readGrid(File, Map, GridMaker, String)}, also stopping before the next fallback when
     * {@code cancelled} says so: a reader may swallow the interrupt of a reload.
     */
    static DemGrid readGrid(final File file, final Map<File, List<File>> fallbacks, final GridMaker maker,
                            final String use, final BooleanSupplier cancelled) {
        final List<File> candidates = new ArrayList<>();
        candidates.add(file);
        candidates.addAll(fallbacks.getOrDefault(file, Collections.emptyList()));
        for (File candidate : candidates) {
            if (candidate != file) {
                if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean()) {
                    return null;
                }
                SystemUtils.LOG.info("WorldWind: " + candidate.getName() + " used as " + use + " instead of " +
                                     file.getName());
            }
            Product product = null;
            try {
                product = readDem(candidate);
                final DemGrid grid = product != null ? maker.make(product) : null;
                if (grid != null) {
                    return grid;
                }
                SystemUtils.LOG.info("WorldWind: " + candidate.getName() + " holds no heights, not used as " + use);
            } catch (Exception e) {
                logFailure("WorldWind: unable to use " + candidate + " as " + use, e);
            } finally {
                if (product != null) {
                    product.dispose();
                }
            }
        }
        return null;
    }

    /**
     * Reads the files of an index, coarsely sampled, nearest {@code center} first, and hands each batch of
     * {@code batch} files read to {@code publish} as a model of its own. Of more than {@link #maxFiles} files,
     * those nearest {@code center} are used. Stops before the next file if the thread is interrupted.
     *
     * @return the number of files used
     */
    static int load(final Index index, final File folder, final LatLon center, final int batch,
                    final Consumer<LocalElevationModel> publish) {
        return load(index, folder, center, batch, publish, () -> false);
    }

    /**
     * As {@link #load(Index, File, LatLon, int, Consumer)}, also stopping before the next file when {@code cancelled}
     * says so: a reader may swallow the interrupt of a reload, and the superseded load would read the folder on.
     */
    static int load(final Index index, final File folder, final LatLon center, final int batch,
                    final Consumer<LocalElevationModel> publish, final BooleanSupplier cancelled) {
        if (index == null) {
            return 0;
        }
        final List<File> usable = index.files;
        final List<File> files = nearest(usable, index.bounds, center, maxFiles());
        if (files.size() < usable.size()) {
            SystemUtils.LOG.warning("WorldWind: " + files.size() + " of the " + usable.size() + " DEM files of " + folder +
                                    " are used as terrain, those nearest the view" +
                                    (center != null ? " at " + center : ""));
        }
        final int samples = samplesPerFile(files.size());
        LocalElevationModel model = null;
        int inModel = 0;
        int used = 0;
        for (File file : files) {
            if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean()) {
                SystemUtils.LOG.fine("WorldWind: loading the DEM files of " + folder + " cancelled");
                return used;
            }
            final DemGrid grid = readGrid(file, index.fallbacks, product -> DemGrid.fromProduct(product, samples),
                                          "terrain", cancelled);
            if (grid == null) {
                continue;
            }
            if (model == null) {
                model = new DemElevationModel();
                model.setName("Local DEM");
            }
            addGrid(model, grid);
            used++;
            if (++inModel >= batch) {
                publish.accept(model);
                model = null;
                inModel = 0;
            }
        }
        if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean()) {
            // a newer reload superseded this one while its last file was read
            SystemUtils.LOG.fine("WorldWind: loading the DEM files of " + folder + " cancelled");
            return used;
        }
        if (model != null) {
            publish.accept(model);
        }
        SystemUtils.LOG.log(used > 0 ? Level.INFO : Level.WARNING,
                            "WorldWind: " + used + " DEM files of " + folder + " used as terrain");
        return used;
    }

    /**
     * Requests detail terrain for the view of a window whenever it has rested for {@link #DETAIL_DELAY_MS}. Only the
     * WorldWind Analysis View calls this: there is one detail model, and the World View (whole continents, and
     * usually not the view worked in) must not replace it.
     */
    static void watchForDetail(final WorldWindow wwd) {
        if (wwd == null || watched.containsKey(wwd)) {
            return;
        }
        // held weakly: the listener is kept as the value of the weak map, keyed by the window
        final WeakReference<WorldWindow> reference = new WeakReference<>(wwd);
        final Timer rest = new Timer(DETAIL_DELAY_MS, e -> {
            final WorldWindow window = reference.get();
            // a timer started just before the view closed fires once more
            if (window != null && watched.containsKey(window) && isDisplayable(window)) {
                requestDetail(detailSector(window));
            }
        });
        rest.setRepeats(false);
        final Matrix[] last = new Matrix[1];
        // a frame with an unchanged model-view matrix (tiles arriving) is not movement
        final RenderingListener listener = event -> {
            final WorldWindow window = reference.get();
            if (window == null || !RenderingEvent.AFTER_BUFFER_SWAP.equals(event.getStage())) {
                return;
            }
            final View view = window.getView();
            final Matrix modelView = view != null ? view.getModelviewMatrix() : null;
            if (modelView != null && !modelView.equals(last[0])) {
                last[0] = modelView;
                // Timer.restart may be called from the rendering thread; the action runs on the EDT
                rest.restart();
            }
        };
        watched.put(wwd, listener);
        wwd.addRenderingListener(listener);
        // the index may already be there
        requestDetail(detailSector(wwd));
    }

    /**
     * Stops following the view of a window, e.g. when the WorldWind Analysis View closes. When no view is followed
     * any more, the detail model is dropped: its native-resolution heights (up to {@link #DETAIL_MAX_BYTES}) are
     * of no use to the World View. The coarse terrain stays.
     */
    static void unwatch(final WorldWindow wwd) {
        final RenderingListener listener = wwd != null ? watched.remove(wwd) : null;
        if (listener != null) {
            wwd.removeRenderingListener(listener);
        }
        if (watched.isEmpty()) {
            dropDetail();
        }
    }

    private static boolean isDisplayable(final WorldWindow window) {
        return !(window instanceof Component) || ((Component) window).isDisplayable();
    }

    /**
     * Requests detail terrain for every watched view; called when the index of the files arrives, as the views may
     * have come to rest while it was read.
     */
    private static void requestDetailForWatched() {
        for (WorldWindow window : new ArrayList<>(watched.keySet())) {
            if (window != null && isDisplayable(window)) {
                requestDetail(detailSector(window));
            }
        }
    }

    /**
     * The sector of a window's view to read detail terrain for, or null.
     */
    private static Sector detailSector(final WorldWindow wwd) {
        final View view = wwd.getView();
        if (view == null || wwd.getSceneController() == null) {
            return null;
        }
        final DrawContext dc = wwd.getSceneController().getDrawContext();
        final Sector visible = dc != null ? dc.getVisibleSector() : null;
        if (view instanceof OrbitView) {
            final OrbitView orbitView = (OrbitView) view;
            return detailSector(orbitView.getCenterPosition(), visible, orbitView.getZoom());
        }
        return detailSector(null, visible, Double.NaN);
    }

    /**
     * The sector to read detail terrain for: the visible sector if it spans at most {@link #DETAIL_MAX_SPAN_DEG};
     * otherwise, when the eye is within {@link #DETAIL_MAX_EYE_DISTANCE} of the view centre, a square of that span
     * around the centre, clipped to the visible sector. A tilted view sees up to the horizon, so its visible sector
     * is always too large, yet the area worked on is around its centre. Returns null for a distant view.
     *
     * @param centre      the position the view looks at, or null
     * @param visible     the visible sector, or null if unknown
     * @param eyeDistance the distance in metres from the eye to the centre, or NaN
     */
    static Sector detailSector(final LatLon centre, final Sector visible, final double eyeDistance) {
        if (visible != null && visible.getDeltaLatDegrees() <= DETAIL_MAX_SPAN_DEG &&
                visible.getDeltaLonDegrees() <= DETAIL_MAX_SPAN_DEG) {
            return visible;
        }
        if (centre == null || !(eyeDistance <= DETAIL_MAX_EYE_DISTANCE)) {
            return null;
        }
        final double half = DETAIL_MAX_SPAN_DEG / 2.0;
        final double lat = centre.getLatitude().degrees;
        final double lon = centre.getLongitude().degrees;
        final Sector around = Sector.fromDegrees(Math.max(-90.0, lat - half), Math.min(90.0, lat + half),
                                                 Math.max(-180.0, lon - half), Math.min(180.0, lon + half));
        return visible != null ? around.intersection(visible) : around;
    }

    /**
     * Reads the detail model for a sector in the background, unless the sector is too large, holds no files, or
     * its files are those of the detail model already shown or being read. A running read for another sector is
     * cancelled. While the new model is read, the shown one stays if it shares files with it (the terrain under
     * the view does not drop to the coarse model); otherwise it is removed first, so that the two are never held
     * together.
     */
    static void requestDetail(final Sector sector) {
        if (sector == null || indexFiles.isEmpty() || !WorldWindPreferences.isLocalDemEnabled() ||
                sector.getDeltaLatDegrees() > DETAIL_MAX_SPAN_DEG || sector.getDeltaLonDegrees() > DETAIL_MAX_SPAN_DEG) {
            return;
        }
        final List<File> files = filesFor(sector, indexFiles, indexBounds);
        if (files.isEmpty() || files.equals(detailFiles)) {
            return;
        }
        if (detailLoader != null) {
            detailLoader.cancel(true);
            detailLoader = null;
        }
        if (detail != null && files.equals(shownDetailFiles)) {
            // back over the files shown: the read in progress (if any) is of no use, and nothing needs reading
            detailGeneration++;
            detailFiles = files;
            return;
        }
        if (detail != null && Collections.disjoint(files, shownDetailFiles)) {
            removeDetail();
        }
        // kept also if the read fails, so that the same files are not read again at every rest
        detailFiles = files;
        detailRequests++;
        final int thisGeneration = ++detailGeneration;
        final long budget = detailBudget();
        final Map<File, List<File>> fallbacks = indexFallbacks;
        detailLoader = DETAIL_LOADER.submit(() -> {
            DetailElevationModel model = null;
            try {
                model = loadDetail(files, budget, fallbacks, () -> thisGeneration != detailGeneration);
            } catch (Throwable e) {
                logFailure("WorldWind: unable to load the detail terrain of " + files, e);
            }
            final DetailElevationModel result = model;
            SwingUtilities.invokeLater(() -> {
                if (thisGeneration != detailGeneration) {
                    return;
                }
                detailLoader = null;
                if (result != null) {
                    replaceDetail(result, files);
                }
            });
        });
    }

    /**
     * Logs a failed read at WARNING, or at FINE if it failed because a newer request interrupted it.
     */
    private static void logFailure(final String message, final Throwable e) {
        boolean interrupted = Thread.currentThread().isInterrupted();
        for (Throwable cause = e; cause != null && !interrupted; cause = cause.getCause()) {
            interrupted = cause instanceof InterruptedException || cause instanceof InterruptedIOException ||
                          cause instanceof ClosedByInterruptException;
        }
        SystemUtils.LOG.log(interrupted ? Level.FINE : Level.WARNING, message, e);
    }

    private static void replaceDetail(final DetailElevationModel model, final List<File> files) {
        for (Globe globe : globes.keySet()) {
            if (detail != null) {
                removeFrom(globe, detail);
            }
            addTo(globe, model);
        }
        detail = model;
        shownDetailFiles = files;
        detailInstalls++;
        redrawAll();
    }

    private static void removeDetail() {
        if (detail != null) {
            for (Globe globe : globes.keySet()) {
                removeFrom(globe, detail);
            }
            detail = null;
            redrawAll();
        }
        shownDetailFiles = Collections.emptyList();
    }

    private static void dropDetail() {
        detailGeneration++;
        if (detailLoader != null) {
            detailLoader.cancel(true);
            detailLoader = null;
        }
        detailFiles = null;
        removeDetail();
    }

    /**
     * The files whose bounds {minLat, maxLat, minLon, maxLon} overlap a sector, in their order.
     */
    static List<File> filesFor(final Sector sector, final List<File> files, final List<double[]> bounds) {
        final List<File> overlapping = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            final double[] b = bounds.get(i);
            if (b[0] < sector.getMaxLatitude().degrees && b[1] > sector.getMinLatitude().degrees &&
                    b[2] < sector.getMaxLongitude().degrees && b[3] > sector.getMinLongitude().degrees) {
                overlapping.add(files.get(i));
            }
        }
        return overlapping;
    }

    /**
     * Memory for the heights of the detail model: {@link #DETAIL_MAX_BYTES}, or a sixteenth of the maximum heap if
     * that is less, as the model is held besides the coarse one and everything else SNAP holds.
     */
    static long detailBudget() {
        return Math.min(DETAIL_MAX_BYTES, maxHeap.getAsLong() / 16);
    }

    /**
     * Samples per row and column of each of {@code fileCount} files for the detail model: native resolution if all
     * fit in {@link #detailBudget}, otherwise evenly fewer, so that they do.
     */
    static int detailSamples(final int nativeSamples, final int fileCount) {
        return detailSamples(nativeSamples, fileCount, detailBudget());
    }

    static int detailSamples(final int nativeSamples, final int fileCount, final long budgetBytes) {
        final long budget = budgetBytes / Float.BYTES / Math.max(1, fileCount);
        if ((long) nativeSamples * nativeSamples <= budget) {
            return nativeSamples;
        }
        long samples = (long) Math.sqrt((double) budget);
        while (samples * samples > budget) {
            samples--;
        }
        return (int) Math.max(2, samples);
    }

    static DetailElevationModel loadDetail(final List<File> files) {
        return loadDetail(files, detailBudget());
    }

    static DetailElevationModel loadDetail(final List<File> files, final long budget) {
        return loadDetail(files, budget, Collections.emptyMap(), () -> false);
    }

    /**
     * Reads the given files at up to native resolution, as {@link #detailSamples} allows within {@code budget}; a file
     * that cannot be read is replaced by the first of its {@code fallbacks} that can. Returns null if no file could be
     * used, or if a newer request superseded this one: the thread was interrupted, or {@code cancelled} says so
     * (checked before every file, as a reader may swallow the interrupt).
     */
    static DetailElevationModel loadDetail(final List<File> files, final long budget,
                                           final Map<File, List<File>> fallbacks, final BooleanSupplier cancelled) {
        final DetailElevationModel model = new DetailElevationModel();
        model.setName("Local DEM (detail)");
        int used = 0;
        final GridMaker maker = product -> {
            if (product.getNumBands() == 0) {
                return null;
            }
            final Band band = product.getBandAt(0);
            final int nativeSamples = Math.max(band.getRasterWidth(), band.getRasterHeight());
            return DemGrid.fromProduct(product, detailSamples(nativeSamples, files.size(), budget));
        };
        for (File file : files) {
            if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean()) {
                return null;
            }
            final DemGrid grid = readGrid(file, fallbacks, maker, "detail terrain", cancelled);
            if (grid != null) {
                addGrid(model, grid);
                used++;
            }
        }
        if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean()) {
            return null;
        }
        SystemUtils.LOG.fine("WorldWind: " + used + " DEM files read as detail terrain");
        return used > 0 ? model : null;
    }

    // test access: waits until the loaders and the EDT tasks they queued have run; not on the EDT
    static void drainLoader() throws Exception {
        LOADER.submit(() -> { }).get();
        // publishing the index may request detail terrain
        SwingUtilities.invokeAndWait(() -> { });
        DETAIL_LOADER.submit(() -> { }).get();
        SwingUtilities.invokeAndWait(() -> { });
    }

    // test access: waits until the loaders have run what was submitted so far
    static void awaitLoader() throws Exception {
        LOADER.submit(() -> { }).get();
        DETAIL_LOADER.submit(() -> { }).get();
    }

    static List<File> getIndexFiles() {
        return indexFiles;
    }

    static DetailElevationModel getDetail() {
        return detail;
    }

    static int getDetailRequests() {
        return detailRequests;
    }

    static int getDetailInstalls() {
        return detailInstalls;
    }

    /**
     * Memory for the heights of the coarse terrain: {@link #MAX_BYTES}, or a thirty-second of the maximum heap if that
     * is less (32 MB of a 1 GB heap), as the detail model ({@link #detailBudget}) and everything else SNAP holds come
     * on top.
     */
    static long coarseBudget() {
        return Math.min(MAX_BYTES, maxHeap.getAsLong() / 32);
    }

    /**
     * Files at most, each at {@link #MIN_SAMPLES} within {@link #coarseBudget}; beyond, those nearest the view are
     * used.
     */
    static int maxFiles() {
        return (int) Math.max(1, coarseBudget() / (4L * MIN_SAMPLES * MIN_SAMPLES));
    }

    /**
     * Samples per row and column of each of {@code fileCount} files, within {@link #coarseBudget}.
     */
    static int samplesPerFile(final int fileCount) {
        final int samples = (int) Math.sqrt(coarseBudget() / (double) Float.BYTES / Math.max(1, fileCount));
        return Math.max(MIN_SAMPLES, Math.min(MAX_SAMPLES, samples));
    }

    /**
     * The {@code max} files whose bounds are nearest a position, nearest first, or the first {@code max} without a
     * position.
     */
    static List<File> nearest(final List<File> files, final List<double[]> bounds, final LatLon center, final int max) {
        if (center == null && files.size() <= max) {
            return files;
        }
        final List<Integer> order = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            order.add(i);
        }
        if (center != null) {
            order.sort(Comparator.comparingDouble(i -> distance(bounds.get(i), center)));
        }
        final List<File> nearest = new ArrayList<>();
        for (int i = 0; i < Math.min(max, files.size()); i++) {
            nearest.add(files.get(order.get(i)));
        }
        return nearest;
    }

    /**
     * Squared distance in degrees, shrinking longitude towards the poles, from a position to the nearest point of
     * bounds {minLat, maxLat, minLon, maxLon}.
     */
    private static double distance(final double[] bounds, final LatLon center) {
        final double lat = center.getLatitude().degrees;
        final double lon = center.getLongitude().degrees;
        final double dLat = lat < bounds[0] ? bounds[0] - lat : lat > bounds[1] ? lat - bounds[1] : 0.0;
        double dLon = 0.0;
        if (lon < bounds[2] || lon > bounds[3]) {
            final double toWest = ((bounds[2] - lon) % 360.0 + 360.0) % 360.0;
            final double fromEast = ((lon - bounds[3]) % 360.0 + 360.0) % 360.0;
            dLon = Math.min(toWest, fromEast) * Math.cos(Math.toRadians(lat));
        }
        return dLat * dLat + dLon * dLon;
    }

    private static Product readDem(final File file) throws IOException {
        return demReader.read(file);
    }

    /**
     * Reads a DEM GeoTIFF with SNAP's GeoTIFF reader directly, as SNAP's DEM module does: auto-detection would let
     * every reader plug-in open the file to qualify it, and the GeoTIFF reader declines Copernicus DEM tiles
     * (cloud-optimised GeoTIFFs) in its qualification although it reads them, so they were opened twice. Only a file
     * the GeoTIFF reader fails on is handed to auto-detection (e.g. a BigTIFF another reader takes).
     */
    static Product readDemFile(final File file) throws IOException {
        return readDemFile(file, ProductIOPlugInManager.getInstance().getReaderPlugIns(GEOTIFF_FORMAT),
                           ProductIO::readProduct);
    }

    /**
     * Reads with a reader of the first of {@code plugIns}; a file it gives no product for, or fails on, goes to
     * {@code fallback}, and that reader is closed, as it may keep the file open (Windows keeps open files locked).
     */
    static Product readDemFile(final File file, final Iterator<ProductReaderPlugIn> plugIns, final DemReader fallback)
            throws IOException {
        if (plugIns.hasNext()) {
            final ProductReader reader = plugIns.next().createReaderInstance();
            Product product = null;
            try {
                product = reader.readProductNodes(file, null);
            } catch (IOException | RuntimeException e) {
                SystemUtils.LOG.fine("WorldWind: the GeoTIFF reader cannot read " + file.getName() + ": " + e);
            } finally {
                if (product == null) {
                    closeQuietly(reader, file);
                }
            }
            if (product != null) {
                return product;
            }
        }
        return fallback.read(file);
    }

    /**
     * Closes a reader that gave no product; a failure to close is logged, so that the file still goes to the fallback.
     */
    private static void closeQuietly(final ProductReader reader, final File file) {
        try {
            reader.close();
        } catch (IOException | RuntimeException e) {
            SystemUtils.LOG.fine("WorldWind: the GeoTIFF reader of " + file.getName() + " could not be closed: " + e);
        }
    }

    /**
     * Hands the grid's heights to the model as they are: the model keeps the grid's storage, so a file costs its
     * heights once, not twice while it is added.
     */
    static void addGrid(final LocalElevationModel model, final DemGrid grid) {
        final ByteBuffer buffer = grid.elevations();
        final AVList params = new AVListImpl();
        params.setValue(AVKey.DATA_TYPE, AVKey.FLOAT32);
        params.setValue(AVKey.BYTE_ORDER, AVKey.LITTLE_ENDIAN);
        params.setValue(AVKey.MISSING_DATA_SIGNAL, (double) MISSING_DATA);
        model.addElevations(buffer, Sector.fromDegrees(grid.minLat, grid.maxLat, grid.minLon, grid.maxLon),
                            grid.width, grid.height, params);
    }

    static void addTo(final Globe globe, final ElevationModel model) {
        final ElevationModel current = globe.getElevationModel();
        if (current instanceof LocalFirstElevationModel) {
            if (!((LocalFirstElevationModel) current).containsElevationModel(model)) {
                ((LocalFirstElevationModel) current).addElevationModel(model);
            }
            return;
        }
        final LocalFirstElevationModel compound = new LocalFirstElevationModel(current);
        compound.addElevationModel(model);
        globe.setElevationModel(compound);
    }

    static void removeFrom(final Globe globe, final ElevationModel model) {
        final ElevationModel current = globe.getElevationModel();
        if (current instanceof LocalFirstElevationModel) {
            final LocalFirstElevationModel compound = (LocalFirstElevationModel) current;
            compound.removeElevationModel(model);
            if (compound.getElevationModels().size() == 1 && compound.original != null) {
                globe.setElevationModel(compound.original);
            }
        }
    }

    /**
     * The globe's own elevations plus local DEMs, the local DEMs taking precedence wherever they have data.
     * WorldWind's compound model sorts its models by resolution and lets the finest win, so a local DEM sampled
     * coarser than WorldWind's 30 m elevations would otherwise never be used.
     */
    static final class LocalFirstElevationModel extends CompoundElevationModel {

        final ElevationModel original;

        LocalFirstElevationModel(final ElevationModel original) {
            this.original = original;
            if (original != null) {
                addElevationModel(original);
            }
        }

        /**
         * Orders the models in one step: the models are looked up from last to first, so the globe's own come first
         * (coarse before fine, as WorldWind orders them), then the local DEMs, the detail model the very last.
         * WorldWind's own re-sort, and removing and adding the local models after it, would each publish a list the
         * rendering thread may read in between, without some of the models.
         */
        @Override
        protected void sortElevationModels() {
            if (elevationModels.size() > 1) {
                elevationModels.sort(Comparator.comparingInt(LocalFirstElevationModel::rank)
                                               .thenComparing(Comparator.comparingDouble(
                                                       (ElevationModel m) -> m.getBestResolution(null)).reversed()));
            }
        }

        private static int rank(final ElevationModel model) {
            return model instanceof DetailElevationModel ? 2 : model instanceof LocalElevationModel ? 1 : 0;
        }

        // test access: a list that records its changes
        void useModelList(final java.util.concurrent.CopyOnWriteArrayList<ElevationModel> list) {
            elevationModels = list;
        }
    }

    /**
     * The local DEM files under a resting view at up to native resolution; takes precedence over the coarse model.
     */
    static final class DetailElevationModel extends DemElevationModel {
    }

    /**
     * Local DEM files as terrain. A file read at native resolution reaches half a pixel into its neighbours, with its
     * own outer row or column repeated there ({@link DemGrid}); WorldWind takes the first tile that contains a
     * position, so in that overlap a neighbour's repeated edge could stand in for the real pixel, a step of up to
     * half a pixel. A position is therefore looked up first in the tile whose inner part, half a sample step inside
     * its sector, contains it: the tile of the pixel. Only where no tile has it there (the outer edges of the files)
     * does any tile containing it serve. Tiles of different models (coarse batches) are not compared.
     */
    static class DemElevationModel extends LocalElevationModel {

        /**
         * A tile and its inner part, in radians {minLat, maxLat, minLon, maxLon}; the tile's own fields are protected
         * in a class of WorldWind's, so they are noted when the tile is added.
         */
        private static final class Inner {
            final LocalTile tile;
            final double[] bounds;

            Inner(final LocalTile tile, final double[] bounds) {
                this.tile = tile;
                this.bounds = bounds;
            }
        }

        // read on the rendering thread while tiles are added on the loader thread
        private final List<Inner> inner = new java.util.concurrent.CopyOnWriteArrayList<>();

        @Override
        public void addElevations(final ByteBuffer byteBuffer, final Sector sector, final int width, final int height,
                                  final AVList parameters) {
            final int before = tiles.size();
            super.addElevations(byteBuffer, sector, width, height, parameters);
            if (tiles.size() == before + 1) {
                final double halfLat = sector.getDeltaLatRadians() / Math.max(1, height - 1) / 2.0;
                final double halfLon = sector.getDeltaLonRadians() / Math.max(1, width - 1) / 2.0;
                inner.add(new Inner(tiles.get(before), new double[]{
                        sector.getMinLatitude().radians + halfLat, sector.getMaxLatitude().radians - halfLat,
                        sector.getMinLongitude().radians + halfLon, sector.getMaxLongitude().radians - halfLon}));
            }
        }

        @Override
        protected LocalTile findTile(final double latRadians, final double lonRadians) {
            for (Inner candidate : inner) {
                final double[] b = candidate.bounds;
                if (latRadians >= b[0] && latRadians <= b[1] && lonRadians >= b[2] && lonRadians <= b[3]) {
                    return candidate.tile;
                }
            }
            return super.findTile(latRadians, lonRadians);
        }
    }
}
