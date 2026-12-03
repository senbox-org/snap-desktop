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

import com.bc.ceres.core.ProgressMonitor;
import org.esa.snap.core.dataio.ProductReader;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.GeoCoding;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.PixelPos;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.VirtualBand;
import org.esa.snap.core.util.SystemUtils;
import org.opengis.referencing.crs.GeographicCRS;
import org.opengis.referencing.operation.MathTransform;

import java.awt.geom.AffineTransform;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;

/**
 * A DEM as a regular lat/lon grid of heights, for use as globe terrain: the first row is the northernmost, the outer
 * rows and columns lie on the edges of the bounds (as WorldWind's {@code LocalElevationModel} places them). Large DEMs
 * are subsampled.
 * <p>
 * A DEM product's pixels are areas: a Copernicus 1 degree tile of 3600 pixels reaches from one degree line to the
 * next, but its outer pixel centres lie half a pixel inside. A grid through those centres would leave a gap of one
 * pixel between neighbouring tiles, where the globe falls back to WorldWind's own elevations (a seam or trench). So
 * the grid reaches the pixel edges: at native resolution by repeating the outer rows and columns one pixel further
 * out (the samples stay exactly at their pixel centres; neighbouring tiles overlap by half a pixel each), and when
 * subsampled by spreading the samples from edge to edge (the samples move by at most half a native pixel, less than
 * the rounding of the subsampling itself). Repeating a subsampled row would reach a whole subsampled step, many
 * pixels, into the neighbouring tile with made-up heights.
 */
public final class DemGrid {

    static final int STRIP_HEIGHT = 256;

    public final double minLat;
    public final double maxLat;
    public final double minLon;
    public final double maxLon;
    public final int width;
    public final int height;
    /**
     * Heights in metres as little-endian 32-bit floats, row by row from north to south; {@link #NO_DATA} where there
     * is no data. Kept in the form WorldWind's elevation models take, so that the heights are handed to them as they
     * are, not copied (a copy would double the memory of each file while it is added).
     */
    private final ByteBuffer elevations;

    /**
     * Marks a sample without data in {@link #elevations()}; also the missing-data signal given to WorldWind.
     */
    public static final float NO_DATA = -32768f;

    DemGrid(double minLat, double maxLat, double minLon, double maxLon, int width, int height, ByteBuffer elevations) {
        this.minLat = minLat;
        this.maxLat = maxLat;
        this.minLon = minLon;
        this.maxLon = maxLon;
        this.width = width;
        this.height = height;
        this.elevations = elevations;
    }

    /**
     * A grid of the given heights; {@link Float#NaN} for no data.
     */
    static DemGrid of(double minLat, double maxLat, double minLon, double maxLon, int width, int height,
                      float[] heights) {
        final ByteBuffer elevations = allocate(heights.length);
        for (int i = 0; i < heights.length; i++) {
            put(elevations, i, heights[i]);
        }
        return new DemGrid(minLat, maxLat, minLon, maxLon, width, height, elevations);
    }

    private static ByteBuffer allocate(final int samples) {
        return ByteBuffer.allocate(samples * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static void put(final ByteBuffer elevations, final int index, final float height) {
        elevations.putFloat(index * Float.BYTES, Float.isNaN(height) ? NO_DATA : height);
    }

    /**
     * @return the number of samples, width times height
     */
    public int size() {
        return elevations.capacity() / Float.BYTES;
    }

    /**
     * @return the height of a sample in metres, row by row from north to south; {@link Float#NaN} where there is no
     * data
     */
    public float height(final int index) {
        final float value = elevations.getFloat(index * Float.BYTES);
        return value == NO_DATA ? Float.NaN : value;
    }

    /**
     * The heights as WorldWind's elevation models take them: little-endian floats, {@link #NO_DATA} where there is no
     * data. A view of the grid's own storage, not a copy.
     */
    public ByteBuffer elevations() {
        return elevations.duplicate().order(ByteOrder.LITTLE_ENDIAN);
    }

    /**
     * Where a DEM product lies: the positions of its outer pixel centres, longitudes in -180..180, and the
     * direction of its rows and columns.
     */
    private static final class Placement {
        double minLat;
        double maxLat;
        double minLon;
        double maxLon;
        boolean northUp;
        boolean westFirst;
    }

    /**
     * The bounds of a DEM product, as {minLat, maxLat, minLon, maxLon} through the outer edges of its pixels, with
     * longitudes in -180..180. Returns null if the product is not on a lat/lon grid or crosses the antimeridian.
     */
    public static double[] bounds(final Product product) {
        final Placement placement = placement(product);
        if (placement == null) {
            return null;
        }
        final Band band = product.getBandAt(0);
        final double halfLat = pixelSize(placement.minLat, placement.maxLat, band.getRasterHeight()) / 2.0;
        final double halfLon = pixelSize(placement.minLon, placement.maxLon, band.getRasterWidth()) / 2.0;
        return new double[]{clampLat(placement.minLat - halfLat), clampLat(placement.maxLat + halfLat),
                            clampLon(placement.minLon - halfLon), clampLon(placement.maxLon + halfLon)};
    }

    /**
     * The size of a pixel in degrees, from the positions of the outer pixel centres.
     */
    private static double pixelSize(final double firstCentre, final double lastCentre, final int pixels) {
        return (lastCentre - firstCentre) / (pixels - 1);
    }

    private static double clampLat(final double lat) {
        return Math.max(-90.0, Math.min(90.0, lat));
    }

    private static double clampLon(final double lon) {
        return Math.max(-180.0, Math.min(180.0, lon));
    }

    private static Placement placement(final Product product) {
        if (product.getNumBands() == 0) {
            return null;
        }
        final Band band = product.getBandAt(0);
        final GeoCoding geoCoding = band.getGeoCoding() != null ? band.getGeoCoding() : product.getSceneGeoCoding();
        if (!isLatLonGrid(geoCoding)) {
            return null;
        }
        final int rasterWidth = band.getRasterWidth();
        final int rasterHeight = band.getRasterHeight();
        if (rasterWidth < 2 || rasterHeight < 2) {
            return null;
        }
        final GeoPos first = geoCoding.getGeoPos(new PixelPos(0.5, 0.5), null);
        final GeoPos second = geoCoding.getGeoPos(new PixelPos(1.5, 0.5), null);
        final GeoPos last = geoCoding.getGeoPos(new PixelPos(rasterWidth - 0.5, rasterHeight - 0.5), null);
        if (first == null || second == null || last == null || !first.isValid() || !second.isValid() || !last.isValid()) {
            return null;
        }
        final Placement placement = new Placement();
        placement.northUp = first.lat > last.lat;
        // from neighbouring columns: comparing the outer ones fails for longitudes beyond 180
        placement.westFirst = wrap(second.lon - first.lon) > 0;
        final double west = placement.westFirst ? first.lon : last.lon;
        final double east = placement.westFirst ? last.lon : first.lon;
        // longitudes as in 0..360 are moved to -180..180, both by the same amount
        final double shift = wrap(west) - west;
        placement.minLon = west + shift;
        placement.maxLon = east + shift;
        if (placement.maxLon < placement.minLon || placement.maxLon > 180.0 + 1e-9) {
            return null; // across the antimeridian: WorldWind sectors do not wrap
        }
        placement.minLat = Math.min(first.lat, last.lat);
        placement.maxLat = Math.max(first.lat, last.lat);
        return placement;
    }

    /**
     * A longitude difference or longitude in -180..180.
     */
    private static double wrap(final double degrees) {
        return ((degrees + 180.0) % 360.0 + 360.0) % 360.0 - 180.0;
    }

    /**
     * Reads the first band of a DEM product in geographic coordinates (e.g. a Copernicus or SRTM tile), keeping at most
     * {@code maxSize} samples per row and column. Returns null if the product is not on a lat/lon grid, crosses the
     * antimeridian or holds no data.
     */
    public static DemGrid fromProduct(final Product product, final int maxSize) throws IOException {
        final Placement placement = placement(product);
        if (placement == null) {
            return null;
        }
        final Band band = product.getBandAt(0);
        final int rasterWidth = band.getRasterWidth();
        final int rasterHeight = band.getRasterHeight();
        int[] columns = samples(rasterWidth, maxSize);
        int[] rows = samples(rasterHeight, maxSize);
        // out to the pixel edges (see the class comment)
        final double pixelLon = pixelSize(placement.minLon, placement.maxLon, rasterWidth);
        final double pixelLat = pixelSize(placement.minLat, placement.maxLat, rasterHeight);
        final boolean nativeColumns = columns.length == rasterWidth;
        final boolean nativeRows = rows.length == rasterHeight;
        if (nativeColumns) {
            columns = padded(columns);
        }
        if (nativeRows) {
            rows = padded(rows);
        }
        final double extendLon = nativeColumns ? pixelLon : pixelLon / 2.0;
        final double extendLat = nativeRows ? pixelLat : pixelLat / 2.0;
        final boolean northUp = placement.northUp;
        final boolean westFirst = placement.westFirst;

        // the heights are read as floats: compare with the no-data value as a float. Without one, the voids DEMs
        // commonly use count as missing (SRTM and many GeoTIFFs that declare no no-data value)
        final boolean declared = band.isNoDataValueUsed();
        final float noData = declared ? (float) band.getGeophysicalNoDataValue() : Float.NaN;
        final ByteBuffer heights = allocate(columns.length * rows.length);
        // rows are read in strips: reading them one by one decodes each image tile many times
        final int stripHeight = Math.min(STRIP_HEIGHT, rasterHeight);
        final float[] strip = new float[rasterWidth * stripHeight];
        // the raw values of a strip, reused from strip to strip like the strip itself
        final ProductData raw = ProductData.createInstance(band.getDataType(), rasterWidth * stripHeight);
        int stripStart = -1;
        boolean anyData = false;
        for (int r = 0; r < rows.length; r++) {
            // output row 0 is the north
            final int sourceRow = northUp ? rows[r] : rows[rows.length - 1 - r];
            if (stripStart < 0 || sourceRow < stripStart || sourceRow >= stripStart + stripHeight) {
                // the strip extends in the direction of the following rows
                stripStart = northUp ? Math.min(sourceRow, rasterHeight - stripHeight)
                                     : Math.max(0, sourceRow - stripHeight + 1);
                readStrip(band, stripStart, rasterWidth, stripHeight, strip, raw);
            }
            final int offset = (sourceRow - stripStart) * rasterWidth;
            for (int c = 0; c < columns.length; c++) {
                // output column 0 is the west
                final int sourceColumn = westFirst ? columns[c] : columns[columns.length - 1 - c];
                final float value = strip[offset + sourceColumn];
                final boolean missing = Float.isNaN(value) || value == noData || !declared && isCommonVoid(value);
                put(heights, r * columns.length + c, missing ? Float.NaN : value);
                anyData |= !missing;
            }
        }
        if (!anyData) {
            return null;
        }
        return new DemGrid(clampLat(placement.minLat - extendLat), clampLat(placement.maxLat + extendLat),
                           clampLon(placement.minLon - extendLon), clampLon(placement.maxLon + extendLon),
                           columns.length, rows.length, heights);
    }

    /**
     * The void values DEMs commonly use without declaring them: -32767 and -32768 (SRTM's void).
     */
    static boolean isCommonVoid(final float value) {
        return value == -32767f || value == -32768f;
    }

    /**
     * The sample indices with the first and the last repeated once more outside.
     */
    private static int[] padded(final int[] indices) {
        final int[] padded = new int[indices.length + 2];
        System.arraycopy(indices, 0, padded, 1, indices.length);
        padded[0] = indices[0];
        padded[padded.length - 1] = indices[indices.length - 1];
        return padded;
    }

    /**
     * Reads rows of geophysical heights. A band read from a file is read through its product reader directly:
     * {@code Band.readPixels} goes through the band's source image, whose tiles land in JAI's shared tile cache, so
     * that reading DEM folders of hundreds of tiles would push the tiles of the image views out of it. Bands without
     * a reader (virtual bands, data in memory) are read as usual. {@code raw}, of the band's data type and
     * {@code width * height} elements, takes the raw values: given by the caller, so that reading a file allocates it
     * once, not per strip.
     */
    static void readStrip(final Band band, final int y, final int width, final int height, final float[] strip,
                          final ProductData raw) throws IOException {
        final ProductReader reader = band.getProductReader();
        if (reader == null || band instanceof VirtualBand || band.hasRasterData()) {
            band.readPixels(0, y, width, height, strip);
            return;
        }
        try {
            reader.readBandRasterData(band, 0, y, width, height, raw, ProgressMonitor.NULL);
        } catch (RuntimeException e) {
            // a reader that only reads through its own image: read as usual
            band.readPixels(0, y, width, height, strip);
            return;
        }
        final boolean scaled = band.isScalingApplied();
        for (int i = 0; i < width * height; i++) {
            strip[i] = scaled ? (float) band.scale(raw.getElemDoubleAt(i)) : raw.getElemFloatAt(i);
        }
    }

    /**
     * True for a map geo-coding in geographic coordinates whose rows and columns follow the parallels and meridians.
     * Tie-point and pixel geo-codings also report a geographic map CRS, but their pixels are not on a regular grid.
     */
    static boolean isLatLonGrid(final GeoCoding geoCoding) {
        if (!(geoCoding instanceof CrsGeoCoding) || !(geoCoding.getMapCRS() instanceof GeographicCRS)) {
            return false;
        }
        final MathTransform imageToMap = geoCoding.getImageToMapTransform();
        if (!(imageToMap instanceof AffineTransform)) {
            return false;
        }
        final AffineTransform affine = (AffineTransform) imageToMap;
        return affine.getShearX() == 0 && affine.getShearY() == 0 && affine.getScaleX() != 0 && affine.getScaleY() != 0;
    }

    /**
     * Indices of at most {@code maxSize} evenly spaced samples of {@code size}, always including the first and last.
     */
    static int[] samples(final int size, final int maxSize) {
        final int count = Math.max(2, Math.min(size, maxSize));
        final int[] indices = new int[count];
        for (int i = 0; i < count; i++) {
            indices[i] = (int) Math.round(i * (size - 1) / (double) (count - 1));
        }
        return indices;
    }

    /**
     * GeoTIFF files in a folder and its sub-folders, sorted by path, at most {@code max}. Of the Copernicus DEM's
     * files (names starting with {@code Copernicus_DSM}) only the heights are taken, those ending in {@code _DEM.tif}
     * or {@code _DEM.tiff} (the DGED and COG names): the auxiliary rasters ({@code _EDM}, {@code _FLM}, {@code _HEM},
     * {@code _WBM}: editing, filling and water masks and the height error) and the quicklooks ({@code _QL}) of the
     * official download are not heights, and the masks sort before the tile's {@code _DEM} file.
     * <p>
     * Folders reached through a link or junction are followed once, unless their target lies inside the folder
     * searched (where it is found anyway) or inside a target already followed: a link back to a folder above it
     * would otherwise be searched round and round. Only links are resolved; plain folders are not.
     */
    public static List<File> findDemFiles(final File folder, final int max) {
        return findDemFiles(folder, max, () -> false);
    }

    /**
     * As {@link #findDemFiles(File, int)}, stopping when {@code cancelled} says so (checked at every entry), so that a
     * reload does not wait for the walk of a large folder it superseded: the files found so far are returned. Folders
     * that cannot be listed and entries whose attributes cannot be read are skipped, and logged once per walk at INFO.
     */
    public static List<File> findDemFiles(final File folder, final int max, final BooleanSupplier cancelled) {
        final List<File> files = new ArrayList<>();
        final Walk walk = new Walk(folder.toPath(), cancelled);
        Path start = folder.toPath();
        if (Files.isSymbolicLink(start)) {
            // the folder searched is itself a link: its target is walked
            final Path target = realPath.apply(start);
            start = target != null ? target : start;
        }
        collect(start, files, walk);
        if (!walk.unreadable.isEmpty()) {
            SystemUtils.LOG.info("WorldWind: " + walk.unreadable.size() + " folder(s) or file(s) in " + folder +
                                 " could not be read and were not searched for DEM files, the first " +
                                 walk.unreadable.get(0));
        }
        Collections.sort(files);
        return files.size() > max ? new ArrayList<>(files.subList(0, max)) : files;
    }

    /**
     * Resolves a link to the real path of its target; replaced in tests.
     */
    static UnaryOperator<Path> realPath = path -> {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            return null;
        }
    };

    /**
     * The real paths of the folder searched (resolved only when the first link is met) and of the link targets
     * followed.
     */
    private static final class Walk {
        final Path root;
        final BooleanSupplier cancelled;
        Path realRoot;
        final List<Path> followed = new ArrayList<>();
        // folders that could not be listed and entries whose attributes could not be read
        final List<Path> unreadable = new ArrayList<>();
        // the walk was cancelled: a link's walk stops the walk it was found in
        boolean stopped;

        Walk(final Path root, final BooleanSupplier cancelled) {
            this.root = root;
            this.cancelled = cancelled;
        }

        /**
         * True if the target of a link is to be searched: it lies neither in the folder searched nor in a target
         * already followed. Remembers it.
         */
        boolean follow(final Path link) {
            final Path target = realPath.apply(link);
            if (target == null) {
                return false;
            }
            if (realRoot == null) {
                realRoot = realPath.apply(root);
                if (realRoot == null) {
                    return false;
                }
            }
            if (target.startsWith(realRoot)) {
                return false;
            }
            for (Path path : followed) {
                if (target.startsWith(path)) {
                    return false;
                }
            }
            followed.add(target);
            return true;
        }
    }

    /**
     * Walks a folder with {@link Files#walkFileTree}, which takes each entry's attributes from the folder listing
     * (on Windows the one call per folder that lists it) instead of asking for them entry by entry: a large DEM folder
     * on a network drive is walked in as many calls as it has folders. Links are not followed by the walk itself: a
     * symbolic link to a folder is walked on its own once {@link Walk#follow} allows it, and a junction (which the
     * walk sees as a folder that is also "other") is entered only then.
     */
    private static void collect(final Path folder, final List<File> files, final Walk walk) {
        try {
            Files.walkFileTree(folder, EnumSet.noneOf(FileVisitOption.class), Integer.MAX_VALUE,
                               new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(final Path dir, final BasicFileAttributes attributes) {
                    if (walk.cancelled.getAsBoolean()) {
                        walk.stopped = true;
                        return FileVisitResult.TERMINATE;
                    }
                    // a junction or other reparse point below the folder walked: entered once, as a link
                    if (!dir.equals(folder) && (attributes.isOther() || attributes.isSymbolicLink()) &&
                            !walk.follow(dir)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(final Path file, final BasicFileAttributes attributes) {
                    if (walk.cancelled.getAsBoolean()) {
                        walk.stopped = true;
                        return FileVisitResult.TERMINATE;
                    }
                    if (attributes.isSymbolicLink() || attributes.isOther()) {
                        // only for a link is the target asked whether it is a folder
                        if (Files.isDirectory(file) && walk.follow(file)) {
                            final Path target = realPath.apply(file);
                            if (target != null) {
                                collect(target, files, walk);
                            }
                            return walk.stopped ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
                        }
                        if (Files.isDirectory(file)) {
                            return FileVisitResult.CONTINUE;
                        }
                    }
                    final Path name = file.getFileName();
                    if (name != null && isDemFileName(name.toString().toLowerCase(Locale.ENGLISH))) {
                        files.add(file.toFile());
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(final Path file, final IOException e) {
                    SystemUtils.LOG.fine("WorldWind: cannot read " + file + ", not searched for DEM files: " + e);
                    walk.unreadable.add(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(final Path dir, final IOException e) {
                    if (e != null) {
                        // listing failed part way
                        SystemUtils.LOG.fine("WorldWind: cannot list all of " + dir + ": " + e);
                        walk.unreadable.add(dir);
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException | RuntimeException e) {
            SystemUtils.LOG.fine("WorldWind: cannot walk " + folder + ": " + e);
            walk.unreadable.add(folder);
        }
    }

    /**
     * True for a GeoTIFF name (in lower case) that may hold heights: any {@code .tif} or {@code .tiff}, except that of
     * the Copernicus DEM's files only the heights, {@code ..._dem.tif(f)}, are taken.
     */
    static boolean isDemFileName(final String name) {
        if (!name.endsWith(".tif") && !name.endsWith(".tiff")) {
            return false;
        }
        return !name.startsWith("copernicus_dsm") || name.endsWith("_dem.tif") || name.endsWith("_dem.tiff");
    }
}
