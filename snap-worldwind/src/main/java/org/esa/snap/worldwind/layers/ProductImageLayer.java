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

import com.bc.ceres.core.ProgressMonitor;
import gov.nasa.worldwind.avlist.AVKey;
import gov.nasa.worldwind.awt.WorldWindowGLCanvas;
import gov.nasa.worldwind.render.DrawContext;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.DataNode;
import org.esa.snap.core.datamodel.GeoCoding;
import org.esa.snap.core.datamodel.ImageInfo;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductNode;
import org.esa.snap.core.datamodel.ProductNodeEvent;
import org.esa.snap.core.datamodel.ProductNodeListenerAdapter;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.core.datamodel.VirtualBand;
import org.esa.snap.core.dataop.barithm.BandArithmetic;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.rcp.windows.ProductSceneViewTopComponent;
import org.esa.snap.ui.product.ProductSceneView;
import org.esa.snap.worldwind.model.GeoBounds;
import org.esa.snap.worldwind.model.ImageInfoKey;
import org.esa.snap.worldwind.model.ProductTileRenderer;
import org.esa.snap.worldwind.model.RawTileRenderer;
import org.esa.snap.worldwind.model.ShaderColouring;
import org.esa.snap.worldwind.model.TileDiskCache;
import org.esa.snap.worldwind.model.TileGeometryCache;
import org.esa.snap.worldwind.model.TileStats;
import org.esa.snap.worldwind.preferences.WorldWindPreferences;
import org.openide.windows.TopComponent;
import org.openide.windows.WindowManager;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.beans.PropertyChangeListener;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.WeakHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Level;

/**
 * Shows product images at full resolution, placed through the products' geo-codings and coloured like SNAP's
 * image views (see docs/WorldWind-Review.md, section 6.1).
 * <p>
 * Each product shows the image of its last selected image view: the view's rasters with its colour settings.
 * Colour changes in the view refresh the image. A band selected in the product tree is shown too, unless an image
 * view of its product is open (see {@link #setSelectedRaster}). The tiles are rendered on demand by a
 * {@link ProductImageTiledLayer} per product. Products are added and removed, and views selected, on the EDT.
 * <p>
 * The layer state is not synchronized: it is changed on the EDT and read by {@link #doRender}, which WorldWind calls
 * on the EDT too, as its AWT canvas (JOGL's default AWT threading) draws on the EDT.
 * <p>
 * This layer is independent of the "Products" layer: switching that layer off hides the outlines and quicklooks, not
 * the full-resolution images, which have their own entry in the layer list. Hiding a single product in the product
 * list hides both (see {@link #linkTo}).
 */
public class ProductImageLayer extends BaseLayer implements WWLayer {

    // colour manipulation fires many changes while a slider is dragged
    static final int IMAGE_INFO_DELAY_MS = 300;

    /**
     * The settings of a raster that change its pixels on the globe without a new colouring: an image showing the
     * raster is built again when one of them changes (after {@link #IMAGE_INFO_DELAY_MS}, as an edit fires several).
     */
    static final Set<String> DATA_SETTINGS = Set.of(
            RasterDataNode.PROPERTY_NAME_NO_DATA_VALUE, RasterDataNode.PROPERTY_NAME_NO_DATA_VALUE_USED,
            RasterDataNode.PROPERTY_NAME_VALID_PIXEL_EXPRESSION, RasterDataNode.PROPERTY_NAME_SCALING_FACTOR,
            RasterDataNode.PROPERTY_NAME_SCALING_OFFSET, RasterDataNode.PROPERTY_NAME_LOG_10_SCALED,
            RasterDataNode.PROPERTY_NAME_GEO_CODING, RasterDataNode.PROPERTY_NAME_IMAGE_TO_MODEL_TRANSFORM,
            VirtualBand.PROPERTY_NAME_EXPRESSION, Product.PROPERTY_NAME_SCENE_GEO_CODING, "sourceImage");

    /**
     * A raster whose data was loaded or released is expected to report the data change that follows within this
     * time: that change is a load, not an edit.
     */
    private static final long LOADING_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(10);

    // tile geometries kept for an image made outside a layer (all products of a layer share one budget, see
    // TileGeometryCache#createShared): about 2000 interior tiles of 512 pixels
    static final long MAX_GEOMETRY_BYTES = 64L << 20;

    /**
     * Longest time a replaced image is drawn under its successor, for a successor that never completes its view (it
     * is out of view, hidden, or its tiles fail).
     */
    static final int OVERLAP_MAX_MS = 5000;

    /**
     * Creates the tiled layer of a product image (replaced in tests).
     */
    interface TiledLayerFactory {
        ProductImageTiledLayer create(RasterDataNode[] rasters, ImageInfo imageInfo, TileGeometryCache geometryCache);
    }

    private static final AtomicInteger threadCount = new AtomicInteger();
    private static final ExecutorService imageExecutor = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "WorldWind-ProductImage-" + threadCount.incrementAndGet());
        t.setDaemon(true);
        return t;
    });

    /**
     * The tile geometries of a product, valid for rasters with this geo-coding and size.
     */
    private record GeometryCacheEntry(GeoCoding geoCoding, int width, int height, TileGeometryCache cache) {

        boolean isFor(final RasterDataNode raster) {
            return raster.getGeoCoding() == geoCoding && raster.getRasterWidth() == width &&
                    raster.getRasterHeight() == height;
        }
    }

    /**
     * The rasters and view (none for a band selected in the product tree) an image was requested for.
     */
    private record Request(RasterDataNode[] rasters, WeakReference<ProductSceneView> view) {
    }

    static class ProductImage {
        final RasterDataNode[] rasters;
        // the colours shown; replaced when a GPU-coloured image is recoloured in place
        ImageInfo imageInfo;
        final WeakReference<ProductSceneView> view;
        // the request that built the image, or the later one that selected it again while another was being built
        int generation;
        // a GPU-coloured image found unusable is being replaced by a baked one
        boolean bakedRequested;
        // the overview of the image was asked for (not while the layer was off)
        boolean overviewWarmed;
        ProductImageTiledLayer tiledLayer;
        // the image this one replaced, drawn under it until its view is complete, so that new colours never start
        // from a blank image
        ProductImageTiledLayer previous;
        Timer overlapTimer;
        PropertyChangeListener imageInfoListener;
        Timer imageInfoTimer;
        // rebuilds the image once the data settings of its rasters have stopped changing
        Timer dataSettingsTimer;
        // the rasters the image's pixels come from: the shown ones and those their expressions refer to
        final Set<RasterDataNode> dependencies;

        ProductImage(final RasterDataNode[] rasters, final ImageInfo imageInfo, final ProductSceneView view,
                     final int generation) {
            this.rasters = rasters;
            this.imageInfo = imageInfo;
            this.view = new WeakReference<>(view);
            this.generation = generation;
            this.dependencies = dependenciesOf(rasters);
        }
    }

    /**
     * The rasters whose pixels or settings make those of the shown rasters: the rasters themselves, and, transitively,
     * the rasters their virtual-band expressions and valid-pixel expressions refer to. An expression that cannot be
     * parsed adds nothing.
     */
    static Set<RasterDataNode> dependenciesOf(final RasterDataNode[] rasters) {
        final Set<RasterDataNode> dependencies = Collections.newSetFromMap(new IdentityHashMap<>());
        final ArrayDeque<RasterDataNode> todo = new ArrayDeque<>(Arrays.asList(rasters));
        while (!todo.isEmpty()) {
            final RasterDataNode raster = todo.pop();
            if (!dependencies.add(raster) || raster.getProduct() == null) {
                continue;
            }
            final List<String> expressions = new ArrayList<>();
            if (raster instanceof VirtualBand virtual) {
                expressions.add(virtual.getExpression());
            }
            expressions.add(raster.getValidPixelExpression());
            for (String expression : expressions) {
                if (expression == null || expression.isBlank()) {
                    continue;
                }
                try {
                    todo.addAll(Arrays.asList(BandArithmetic.getRefRasters(expression, raster.getProduct())));
                } catch (Exception e) {
                    // not followed
                }
            }
        }
        return dependencies;
    }

    private final Set<Product> products = Collections.newSetFromMap(new IdentityHashMap<>());
    // in drawing order: a newly installed image is drawn last, on top (products have identity equality)
    private final Map<Product, ProductImage> images = new LinkedHashMap<>();
    // the latest requested image of each product; an image built for an older request is discarded
    private final Map<Product, Integer> generations = new IdentityHashMap<>();
    // the latest generation again, readable by the image thread: the map is changed on the EDT, its values are read
    // by queued tasks to skip work that is already superseded
    private final Map<Product, AtomicInteger> latestGenerations = new IdentityHashMap<>();
    // what the latest request of each product shows, so that a band selected while a view's image is being built
    // does not replace it
    private final Map<Product, Request> requests = new IdentityHashMap<>();
    private final Map<Product, ProductNodeListenerAdapter> nodeListeners = new IdentityHashMap<>();
    // products whose image being built may have read settings that changed meanwhile: rebuilt once it is installed
    private final Set<Product> rebuildAfterInstall = Collections.newSetFromMap(new IdentityHashMap<>());
    // shared by the images of a product, so that a colour change does not invert the geo-coding again; on the EDT
    private final Map<Product, GeometryCacheEntry> geometryCaches = new IdentityHashMap<>();
    // products switched off in the product list: their image is kept but not drawn
    private final Set<Product> hiddenProducts = Collections.newSetFromMap(new IdentityHashMap<>());
    // the latest image requested of each product while the layer is off: built when it is switched on
    private final Map<Product, Runnable> deferredRequests = new LinkedHashMap<>();
    private final AtomicInteger pendingTasks = new AtomicInteger();
    private BiConsumer<Product, Boolean> imageShownListener;
    private WorldWindowGLCanvas wwd;
    private TiledLayerFactory tiledLayerFactory = ProductImageLayer::createTiledLayer;
    private TiledLayerFactory gpuLayerFactory = ProductImageLayer::createGpuLayer;
    // the experimental GPU colouring; asked for each new image
    private BooleanSupplier gpuColouring = WorldWindPreferences::isGpuColouringEnabled;
    // set when a GPU-coloured image could not be drawn: no GPU colouring is tried again in this session
    private static volatile boolean gpuUnavailable;
    // the first failure to draw a baked image is logged as a warning, later ones at FINE
    private final AtomicBoolean renderFailureLogged = new AtomicBoolean();
    private int overlapMaxMs = OVERLAP_MAX_MS;
    private Predicate<ProductSceneView> viewOpen = ProductImageLayer::isOpenInSnap;
    private boolean warmOverviews = true;
    // the disk cache of the images, or null if switched off; asked for on the image thread
    private volatile Supplier<TileDiskCache> diskCacheSupplier = () ->
            WorldWindPreferences.isDiskCacheEnabled() ? WorldWindPreferences.getProductTileCache() : null;

    public ProductImageLayer() {
        setName("Product Images");
        setPickEnabled(false);
    }

    /**
     * @param listener called on the EDT with true when a product starts showing a full-resolution image, and with
     *                 false when it stops
     */
    public void setImageShownListener(final BiConsumer<Product, Boolean> listener) {
        this.imageShownListener = listener;
    }

    /**
     * Makes this layer and the product layer of a view work as one:
     * <ul>
     * <li>a full-resolution image replaces the quicklook of its product,</li>
     * <li>hiding a product in the product list also hides its image,</li>
     * <li>the product layer's opacity slider sets the opacity of the images too; both start opaque.</li>
     * </ul>
     */
    public void linkTo(final DefaultProductLayer productLayer) {
        setImageShownListener((product, shown) -> productLayer.setQuicklookVisible(product, !shown));
        productLayer.setProductVisibilityListener(this::setProductVisible);
        productLayer.setOpacityListener(this::setOpacity);
        productLayer.setOpacity(1.0);
    }

    /**
     * @return the products of this layer, whether or not they show an image
     */
    public List<Product> getProducts() {
        return new ArrayList<>(products);
    }

    @Override
    public boolean isComplementary() {
        return true;
    }

    @Override
    public Suitability getSuitability(final Product product) {
        return Suitability.SUITABLE;
    }

    @Override
    public void addProduct(final Product product, final WorldWindowGLCanvas wwd) {
        if (wwd != null) {
            this.wwd = wwd;
        }
        if (!products.add(product)) {
            return;
        }
        final ProductNodeListenerAdapter listener = new ProductNodeListenerAdapter() {
            // rasters whose data was just loaded or released, with when: the data event that follows is not an edit
            private final Map<ProductNode, Long> loading = Collections.synchronizedMap(new WeakHashMap<>());

            @Override
            public void nodeChanged(final ProductNodeEvent event) {
                final ProductNode source = event.getSourceNode();
                if (DataNode.PROPERTY_NAME_DATA.equals(event.getPropertyName()) && source instanceof RasterDataNode) {
                    if (event.getOldValue() == null || event.getNewValue() == null) {
                        loading.put(source, System.nanoTime());
                    } else {
                        runOnEDT(() -> dataSettingsChanged(product, source));
                    }
                } else if (DATA_SETTINGS.contains(event.getPropertyName())) {
                    runOnEDT(() -> dataSettingsChanged(product, source));
                }
            }

            @Override
            public void nodeDataChanged(final ProductNodeEvent event) {
                final ProductNode source = event.getSourceNode();
                // a virtual band reports the data changes of the rasters it reads, which are followed themselves
                if (!(source instanceof RasterDataNode) || source instanceof VirtualBand) {
                    return;
                }
                final Long loadedAt = loading.remove(source);
                if (loadedAt == null || System.nanoTime() - loadedAt > LOADING_TIMEOUT_NANOS) {
                    // samples written into the raster (pixel editing, a tool writing into the band)
                    runOnEDT(() -> dataSettingsChanged(product, source));
                }
            }

            @Override
            public void nodeRemoved(final ProductNodeEvent event) {
                // the image cannot be shown without its rasters. Node events may come from any thread, and the
                // images are only accessed on the EDT.
                runOnEDT(() -> {
                    final ProductImage image = images.get(product);
                    if (image != null && Arrays.asList(image.rasters).contains(event.getSourceNode())) {
                        removeImage(product);
                    }
                });
            }
        };
        product.addProductNodeListener(listener);
        nodeListeners.put(product, listener);
        // colour changes mark the product modified, data changes make its cached tiles stale (see TileDiskCache)
        TileDiskCache.trackDataChanges(product);
    }

    /**
     * Builds the shown image of the product again once a setting that changes its pixels has stopped changing: the
     * no-data, valid-pixel expression, scaling, geo-coding (or the product's), virtual-band expression or source image
     * of a shown raster or of a raster their expressions refer to, or samples written into one of them. The tiles
     * show the old pixels otherwise. While an image of the product is being built (none is installed yet, or a newer
     * one is on its way) it may have read the old settings: it is built again once installed. On the EDT.
     */
    private void dataSettingsChanged(final Product product, final ProductNode source) {
        if (!products.contains(product)) {
            return;
        }
        final ProductImage image = images.get(product);
        final Request latest = requests.get(product);
        final boolean shownIsLatest = image != null && Integer.valueOf(image.generation).equals(generations.get(product));
        if (!shownIsLatest) {
            // an image is being built (a deferred one reads the settings when it is built)
            if (latest != null && !deferredRequests.containsKey(product) &&
                    (source instanceof Product || dependenciesOf(latest.rasters()).contains(source))) {
                rebuildAfterInstall.add(product);
            }
            return;
        }
        if (source instanceof Product || image.dependencies.contains(source)) {
            scheduleRebuild(product, image);
        }
    }

    /**
     * Builds the image again after {@link #IMAGE_INFO_DELAY_MS}, restarted by each call, unless another image of the
     * product is requested meanwhile. On the EDT.
     */
    private void scheduleRebuild(final Product product, final ProductImage image) {
        if (image.dataSettingsTimer == null) {
            image.dataSettingsTimer = new Timer(IMAGE_INFO_DELAY_MS, e -> {
                if (images.get(product) != image || !products.contains(product) ||
                        !Integer.valueOf(image.generation).equals(generations.get(product))) {
                    return;
                }
                final ProductSceneView view = image.view.get();
                if (view != null) {
                    showImage(product, view);
                } else {
                    showImage(product, null, image.rasters, image.imageInfo != null ? image.imageInfo.clone() : null);
                }
            });
            image.dataSettingsTimer.setRepeats(false);
        }
        image.dataSettingsTimer.restart();
    }

    @Override
    public void removeProduct(final Product product) {
        if (!products.remove(product)) {
            return;
        }
        final ProductNodeListenerAdapter listener = nodeListeners.remove(product);
        if (listener != null) {
            product.removeProductNodeListener(listener);
        }
        generations.remove(product);
        final AtomicInteger latest = latestGenerations.remove(product);
        if (latest != null) {
            // queued tasks of the removed product are skipped
            latest.set(-1);
        }
        requests.remove(product);
        deferredRequests.remove(product);
        rebuildAfterInstall.remove(product);
        hiddenProducts.remove(product);
        final GeometryCacheEntry geometry = geometryCaches.remove(product);
        if (geometry != null) {
            geometry.cache().clear();
        }
        removeImage(product);
        if (selectedProduct == product) {
            selectedProduct = null;
            selectedRaster = null;
        }
    }

    @Override
    public void setSelectedSceneView(final ProductSceneView view) {
        if (view == null || view.getRaster() == null) {
            return;
        }
        final Product product = view.getProduct();
        if (product == null || !products.contains(product)) {
            return;
        }
        final ProductImage current = images.get(product);
        if (current != null && current.view.get() == view &&
                Arrays.equals(current.rasters, view.getRasters()) && showsColoursOf(current, view)) {
            deferredRequests.remove(product);
            final Request latest = requests.get(product);
            if (latest == null || latest.view().get() != view || !Arrays.equals(latest.rasters(), current.rasters)) {
                // another image is being built (another view was selected and this one again before it finished):
                // it is superseded, and the shown image is the latest request again
                current.generation = nextGeneration(product);
                requests.put(product, new Request(current.rasters, new WeakReference<>(view)));
                // it may have given up its overview for the superseded image (hidden and shown meanwhile)
                rewarm(product, current);
                if (rebuildAfterInstall.remove(product)) {
                    scheduleRebuild(product, current);
                }
            }
            return;
        }
        showImage(product, view);
    }

    /**
     * True if the image shows the view's current colours: a view recoloured while another view was selected needs
     * the image of its new colours, which may be being built.
     */
    private static boolean showsColoursOf(final ProductImage image, final ProductSceneView view) {
        return ImageInfoKey.of(image.rasters, image.imageInfo).equals(ImageInfoKey.of(image.rasters, view.getImageInfo()));
    }

    /**
     * Shows a band selected in the product tree, so that any band can be seen on the globe without opening an image
     * view: with its own colours, or default colours computed in the background (they need the band's statistics).
     * An image view of the product that is still open keeps showing; hidden products stay hidden.
     */
    @Override
    public void setSelectedRaster(final RasterDataNode raster) {
        super.setSelectedRaster(raster);
        if (!(raster instanceof Band) || raster.getGeoCoding() == null || !raster.getGeoCoding().canGetPixelPos()) {
            return;
        }
        final Product product = raster.getProduct();
        if (product == null || !products.contains(product)) {
            return;
        }
        final Request latest = requests.get(product);
        if (latest != null) {
            final ProductSceneView view = latest.view().get();
            if (view != null ? viewOpen.test(view) : Arrays.equals(latest.rasters(), new RasterDataNode[]{raster})) {
                return;
            }
        }
        final RasterDataNode[] rasters = {raster};
        final ImageInfo imageInfo = raster.getImageInfo();
        if (imageInfo != null) {
            showImage(product, null, rasters, imageInfo.clone());
            return;
        }
        if (!isEnabled()) {
            // the statistics are computed when the layer is switched on
            nextGeneration(product);
            requests.put(product, new Request(rasters, new WeakReference<>(null)));
            deferredRequests.put(product, () -> showBandWithDefaultColours(product, raster));
            return;
        }
        deferredRequests.remove(product);
        showBandWithDefaultColours(product, raster);
    }

    /**
     * Computes a band's default colours in the background (they need its statistics), then shows it.
     */
    private void showBandWithDefaultColours(final Product product, final RasterDataNode raster) {
        final RasterDataNode[] rasters = {raster};
        final int generation = nextGeneration(product);
        final AtomicInteger latestGeneration = latestGenerations.get(product);
        requests.put(product, new Request(rasters, new WeakReference<>(null)));
        pendingTasks.incrementAndGet();
        imageExecutor.execute(() -> {
            ImageInfo computed = null;
            // a band selected after this one (arrowing through the product tree) makes this statistics pass useless;
            // skipped before it starts, so that it does not hold up the images queued behind it
            if (latestGeneration.get() == generation) {
                try {
                    // also kept by the band, as SNAP's image views do
                    computed = raster.getImageInfo(ProgressMonitor.NULL);
                } catch (Throwable e) {
                    SystemUtils.LOG.log(Level.WARNING, "WorldWind: no colours for " + raster.getDisplayName(), e);
                }
            }
            final ImageInfo result = computed != null ? computed.clone() : null;
            SwingUtilities.invokeLater(() -> {
                try {
                    if (Integer.valueOf(generation).equals(generations.get(product)) && products.contains(product)) {
                        if (result != null) {
                            showImage(product, null, rasters, result);
                        } else {
                            keepShownImage(product, generation);
                        }
                    }
                } finally {
                    pendingTasks.decrementAndGet();
                }
            });
        });
    }

    /**
     * Starts a new request for an image of the product, which supersedes all earlier ones. On the EDT.
     */
    private int nextGeneration(final Product product) {
        final int generation = generations.merge(product, 1, Integer::sum);
        latestGenerations.computeIfAbsent(product, p -> new AtomicInteger()).set(generation);
        return generation;
    }

    /**
     * Builds the image of a view in the background and installs it on the EDT.
     */
    private void showImage(final Product product, final ProductSceneView view) {
        showImage(product, view, view.getRasters().clone(),
                  view.getImageInfo() != null ? view.getImageInfo().clone() : null);
    }

    private void showImage(final Product product, final ProductSceneView view, final RasterDataNode[] rasters,
                           final ImageInfo imageInfo) {
        if (!isEnabled()) {
            deferImage(product, view, rasters, imageInfo);
            return;
        }
        deferredRequests.remove(product);
        final int generation = nextGeneration(product);
        requests.put(product, new Request(rasters, new WeakReference<>(view)));
        // taken here, as the map is only accessed on the EDT
        final TileGeometryCache geometryCache = geometryCacheFor(product, rasters[0]);
        final boolean gpu = !gpuUnavailable && gpuColouring.getAsBoolean() &&
                ShaderColouring.isSupported(rasters, imageInfo);
        final TiledLayerFactory factory = gpu ? gpuLayerFactory : tiledLayerFactory;
        final Supplier<TileDiskCache> diskCache = diskCacheSupplier;

        pendingTasks.incrementAndGet();
        imageExecutor.execute(() -> {
            ProductImageTiledLayer tiledLayer = null;
            try {
                tiledLayer = factory.create(rasters, imageInfo, geometryCache);
                // raw tiles of the GPU colouring are not kept on disk
                if (tiledLayer != null && !gpu) {
                    bindDiskCache(product, rasters, imageInfo, tiledLayer.getRenderer(), diskCache);
                }
            } catch (Throwable e) {
                SystemUtils.LOG.log(Level.WARNING, "WorldWind: unable to show the image of " + product.getName(), e);
            }
            final ProductImageTiledLayer result = tiledLayer;
            SwingUtilities.invokeLater(() -> {
                try {
                    final Integer latest = generations.get(product);
                    if (result == null || latest == null || latest != generation || !products.contains(product)) {
                        // the product was removed, or another view selected, in the meantime
                        if (result != null) {
                            dispose(result);
                        } else if (latest != null && latest == generation && products.contains(product)) {
                            // no image could be made: the one shown stays
                            keepShownImage(product, generation);
                        }
                        return;
                    }
                    installImage(product, new ProductImage(rasters, imageInfo, view, generation), result);
                } finally {
                    pendingTasks.decrementAndGet();
                }
            });
        });
    }

    /**
     * Notes the image requested while the layer is off, which shows nothing: it supersedes the images being built,
     * and is built when the layer is switched on, unless another is requested before. The view is held weakly; a view
     * closed in the meantime is not shown.
     */
    private void deferImage(final Product product, final ProductSceneView view, final RasterDataNode[] rasters,
                            final ImageInfo imageInfo) {
        final int generation = nextGeneration(product);
        requests.put(product, new Request(rasters, new WeakReference<>(view)));
        final WeakReference<ProductSceneView> viewRef = new WeakReference<>(view);
        // the view is not held strongly here, or a closed view would stay in memory until the layer is switched on
        final boolean forView = view != null;
        deferredRequests.put(product, () -> {
            final ProductSceneView v = viewRef.get();
            if (!forView || v != null) {
                showImage(product, v, rasters, imageInfo);
            } else {
                keepShownImage(product, generation);
            }
        });
    }

    /**
     * After a request that made no image (its view was closed, the statistics for its colours failed, or no image
     * could be built): the image shown is the latest again, and takes back the overview it gave up for its successor.
     * Nothing changes if a newer request is under way. On the EDT.
     */
    private void keepShownImage(final Product product, final int generation) {
        if (!Integer.valueOf(generation).equals(generations.get(product))) {
            return;
        }
        final ProductImage image = images.get(product);
        if (image == null) {
            return;
        }
        image.generation = generation;
        final Request shown = new Request(image.rasters, image.view);
        requests.put(product, shown);
        rewarm(product, image);
        if (rebuildAfterInstall.remove(product)) {
            scheduleRebuild(product, image);
        }
    }

    /**
     * Gives the shown image, the latest again, back the overview it gave up for a successor that is not coming, if it
     * can be seen. On the EDT.
     */
    private void rewarm(final Product product, final ProductImage image) {
        if (image.tiledLayer != null && warmOverviews && isEnabled() && !hiddenProducts.contains(product) &&
                !image.tiledLayer.hasOverviewSlot()) {
            image.tiledLayer.warmOverview();
            image.overviewWarmed = true;
        }
    }

    /**
     * True if a newer image of the product is requested (deferred, or being built): the image shown will be replaced,
     * so it does not warm its overview or take a slot back. On the EDT.
     */
    private boolean isBeingReplaced(final Product product, final ProductImage image) {
        return deferredRequests.containsKey(product) ||
                !Integer.valueOf(image.generation).equals(generations.get(product));
    }

    /**
     * Gives an image its tiles on disk. Off the EDT, as the product key looks at the product file. Images of unsaved
     * products, of virtual bands or masks, or with colours that depend on more than the key holds, are not cached:
     * their content is not identified by the file and the colour settings. The keys come first, so that the cache
     * (its writer thread and the walk of its folder) is only created for an image it can hold.
     */
    private static void bindDiskCache(final Product product, final RasterDataNode[] rasters, final ImageInfo imageInfo,
                                      final ProductTileRenderer renderer, final Supplier<TileDiskCache> diskCache) {
        if (renderer == null || imageInfo == null) {
            return;
        }
        try {
            final String productKey = TileDiskCache.productKey(product, rasters);
            final String imageKey = productKey != null ? ImageInfoKey.forDiskCache(rasters, imageInfo) : null;
            if (imageKey == null) {
                TileStats.GLOBAL.count("diskBypass");
                return;
            }
            final TileDiskCache cache = diskCache.get();
            if (cache == null) {
                return;
            }
            // product edits, "Save As" and switching the cache off in the options do not rebuild the image, so the
            // binding checks for them on each tile
            final BooleanSupplier productStale = TileDiskCache.staleGuard(product);
            // what the image levels made later read from the rasters (a channel's own log scaling, an uncertainty band)
            final BooleanSupplier coloursStale = ImageInfoKey.watch(rasters);
            renderer.setDiskCache(cache.bind(productKey, imageKey,
                                             () -> diskCache.get() != cache || productStale.getAsBoolean() ||
                                                     coloursStale.getAsBoolean()));
        } catch (RuntimeException e) {
            // the image is shown without the disk cache
            SystemUtils.LOG.log(Level.FINE, "WorldWind: no disk cache for the image of " + product.getName(), e);
        }
    }

    /**
     * Disposes a tiled layer; its tiles still queued for the disk are dropped.
     */
    private static void dispose(final ProductImageTiledLayer tiledLayer) {
        final ProductTileRenderer renderer = tiledLayer.getRenderer();
        if (renderer != null && renderer.getDiskCache() != null) {
            renderer.getDiskCache().close();
        }
        tiledLayer.dispose();
    }

    /**
     * The geometry cache of the product for images of this raster; a cache built for another geo-coding or raster
     * size (the product was re-geo-coded, or a band of another resolution is shown) is replaced, as its tiles would
     * map to the wrong pixels.
     */
    private TileGeometryCache geometryCacheFor(final Product product, final RasterDataNode raster) {
        final GeometryCacheEntry current = geometryCaches.get(product);
        if (current != null && current.isFor(raster)) {
            return current.cache();
        }
        if (current != null) {
            current.cache().clear();
        }
        // one budget for the geometries of all products, the least recently used going first
        final GeometryCacheEntry entry = new GeometryCacheEntry(raster.getGeoCoding(), raster.getRasterWidth(),
                                                                raster.getRasterHeight(),
                                                                TileGeometryCache.createShared());
        geometryCaches.put(product, entry);
        return entry.cache();
    }

    static ProductImageTiledLayer createTiledLayer(final RasterDataNode[] rasters, final ImageInfo imageInfo) {
        return createTiledLayer(rasters, imageInfo, new TileGeometryCache(MAX_GEOMETRY_BYTES));
    }

    /**
     * Prepares the colour settings (which may compute statistics) and the pyramid of a product image.
     *
     * @param geometryCache the product's tile geometries, for the first raster's geo-coding and size
     * @return the layer, or null if the rasters have no geo-coding that can compute pixel positions
     */
    static ProductImageTiledLayer createTiledLayer(final RasterDataNode[] rasters, final ImageInfo imageInfo,
                                                   final TileGeometryCache geometryCache) {
        final RasterDataNode raster = rasters[0];
        if (raster.getGeoCoding() == null || !raster.getGeoCoding().canGetPixelPos()) {
            SystemUtils.LOG.info("WorldWind: no full-resolution image of " + raster.getDisplayName() +
                                         ": its geo-coding cannot compute pixel positions");
            return null;
        }
        final GeoBounds bounds = GeoBounds.of(raster);
        if (bounds == null) {
            SystemUtils.LOG.info("WorldWind: no full-resolution image of " + raster.getDisplayName() +
                                         ": no valid geo-positions");
            return null;
        }
        final double resolution = GeoBounds.resolutionDeg(raster.getGeoCoding(), raster.getRasterWidth(),
                                                          raster.getRasterHeight());
        final ProductTileRenderer renderer = new ProductTileRenderer(rasters, imageInfo, geometryCache);
        return new ProductImageTiledLayer(renderer, bounds, resolution);
    }

    /**
     * Prepares a product image coloured on the GPU (see {@link GpuColouredTiledLayer}).
     *
     * @param imageInfo     colour settings the GPU supports ({@link ShaderColouring#isSupported})
     * @param geometryCache the product's tile geometries, for the first raster's geo-coding and size
     * @return the layer, or null if the rasters have no geo-coding that can compute pixel positions
     */
    static ProductImageTiledLayer createGpuLayer(final RasterDataNode[] rasters, final ImageInfo imageInfo,
                                                 final TileGeometryCache geometryCache) {
        final RasterDataNode raster = rasters[0];
        if (raster.getGeoCoding() == null || !raster.getGeoCoding().canGetPixelPos()) {
            SystemUtils.LOG.info("WorldWind: no full-resolution image of " + raster.getDisplayName() +
                                         ": its geo-coding cannot compute pixel positions");
            return null;
        }
        final GeoBounds bounds = GeoBounds.of(raster);
        if (bounds == null) {
            SystemUtils.LOG.info("WorldWind: no full-resolution image of " + raster.getDisplayName() +
                                         ": no valid geo-positions");
            return null;
        }
        final double resolution = GeoBounds.resolutionDeg(raster.getGeoCoding(), raster.getRasterWidth(),
                                                          raster.getRasterHeight());
        return new GpuColouredTiledLayer(new RawTileRenderer(rasters, geometryCache),
                                         ShaderColouring.of(rasters, imageInfo), bounds, resolution);
    }

    /**
     * Shows a new image of a product. An image it replaces stays drawn under it until the new one has the tiles of the
     * view (see {@link #doRender}), or for {@link #OVERLAP_MAX_MS} at most; only the latest replaced image is kept.
     */
    private void installImage(final Product product, final ProductImage image, final ProductImageTiledLayer tiledLayer) {
        final ProductImage replaced = images.remove(product);
        final boolean wasShown = replaced != null;
        ProductImageTiledLayer previous = null;
        // a GPU-coloured image that cannot be drawn has nothing to show while its successor fills in
        if (replaced != null && !replaced.bakedRequested) {
            previous = replaced.tiledLayer;
            replaced.tiledLayer = null;
        }
        // also disposes an older image still drawn under the replaced one
        disposeImage(replaced);

        image.tiledLayer = tiledLayer;
        tiledLayer.setName(getName() + " " + product.getName());
        tiledLayer.setOpacity(getOpacity());
        // a layer that is off shows none of its images: they ask for no tiles and hold no overview slot
        tiledLayer.setEnabled(isEnabled() && !hiddenProducts.contains(product));
        // tiles are rendered on WorldWind's task threads; redraw when one arrives
        tiledLayer.addPropertyChangeListener(evt -> firePropertyChange(AVKey.LAYER, null, this));
        if (previous != null) {
            // first, so that the new image takes the overview slot of the one it replaces
            previous.suspendRequests();
        }
        if (warmOverviews && isEnabled()) {
            // an image installed while the layer is off is warmed when it is switched on
            tiledLayer.warmOverview();
            image.overviewWarmed = true;
        }
        if (previous != null) {
            image.previous = previous;
            image.overlapTimer = new Timer(overlapMaxMs, e -> {
                disposePrevious(image);
                redraw();
            });
            image.overlapTimer.setRepeats(false);
            image.overlapTimer.start();
        }
        images.put(product, image);

        final ProductSceneView view = image.view.get();
        if (view != null) {
            image.imageInfoTimer = new Timer(IMAGE_INFO_DELAY_MS, e -> {
                final ProductSceneView v = image.view.get();
                if (images.get(product) == image && v != null && products.contains(product) &&
                        !recolourInPlace(product, image, v)) {
                    showImage(product, v);
                }
            });
            image.imageInfoTimer.setRepeats(false);
            image.imageInfoListener = evt -> image.imageInfoTimer.restart();
            view.addPropertyChangeListener(ProductSceneView.PROPERTY_NAME_IMAGE_INFO, image.imageInfoListener);
        }

        // the quicklook is only hidden while the full-resolution image can be seen
        if (!wasShown && imageShownListener != null && isEnabled()) {
            imageShownListener.accept(product, true);
        }
        // settings changed while it was being built
        if (rebuildAfterInstall.remove(product)) {
            scheduleRebuild(product, image);
        }
        redraw();
    }

    /**
     * Gives a GPU-coloured image the view's new colours, without rendering a tile and without keeping the old image
     * drawn underneath. Not done for other rasters, for colours the GPU cannot show, or while a newer image of the
     * product is being built (it would replace the recoloured one with the colours it was requested with).
     *
     * @return true if the image was recoloured
     */
    private boolean recolourInPlace(final Product product, final ProductImage image, final ProductSceneView view) {
        if (!(image.tiledLayer instanceof GpuColouredTiledLayer gpu) || image.bakedRequested ||
                !Arrays.equals(image.rasters, view.getRasters()) ||
                !Integer.valueOf(image.generation).equals(generations.get(product))) {
            return false;
        }
        final ImageInfo imageInfo = view.getImageInfo() != null ? view.getImageInfo().clone() : null;
        if (!ShaderColouring.isSupported(image.rasters, imageInfo)) {
            return false;
        }
        gpu.setColouring(ShaderColouring.of(image.rasters, imageInfo));
        image.imageInfo = imageInfo;
        redraw();
        return true;
    }

    /**
     * Switching the layer off shows the quicklooks again, switching it on hides those of products with an image.
     */
    @Override
    public void setEnabled(final boolean enabled) {
        final boolean changed = enabled != isEnabled();
        super.setEnabled(enabled);
        // called by the super constructor, before the fields are set
        if (!changed || images == null) {
            return;
        }
        if (imageShownListener != null) {
            for (Product product : new ArrayList<>(images.keySet())) {
                imageShownListener.accept(product, enabled);
            }
        }
        if (!enabled) {
            // the images draw nothing: their queued tiles are dropped and their overview slots go to other globes
            for (Map.Entry<Product, ProductImage> entry : images.entrySet()) {
                showTiledLayers(entry.getValue(), false, false);
            }
            return;
        }
        // nothing was built or warmed while the layer was off: the latest request of each product is now. An image
        // that a request will replace is shown meanwhile, but not warmed, as its successor needs the overview slot
        final Set<Product> replaced = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Map.Entry<Product, ProductImage> entry : images.entrySet()) {
            if (isBeingReplaced(entry.getKey(), entry.getValue())) {
                replaced.add(entry.getKey());
            }
        }
        for (Map.Entry<Product, ProductImage> entry : images.entrySet()) {
            if (!hiddenProducts.contains(entry.getKey())) {
                showTiledLayers(entry.getValue(), true, warmOverviews && !replaced.contains(entry.getKey()));
            }
        }
        final List<Runnable> deferred = new ArrayList<>(deferredRequests.values());
        deferredRequests.clear();
        deferred.forEach(Runnable::run);
        for (Map.Entry<Product, ProductImage> entry : images.entrySet()) {
            final ProductImage image = entry.getValue();
            if (warmOverviews && !image.overviewWarmed && image.tiledLayer != null &&
                    !replaced.contains(entry.getKey())) {
                image.tiledLayer.warmOverview();
                image.overviewWarmed = true;
            }
        }
    }

    /**
     * Shows or hides the image of one product, as its entry in the product list does. A hidden product keeps its
     * image (and gets new ones when its view's colours change), so that showing it again needs no re-rendering.
     */
    public void setProductVisible(final Product product, final boolean visible) {
        if (!products.contains(product)) {
            return;
        }
        if (visible) {
            hiddenProducts.remove(product);
        } else {
            hiddenProducts.add(product);
        }
        final GeometryCacheEntry geometry = geometryCaches.get(product);
        if (!visible && geometry != null) {
            // a hidden product renders no tiles: its geometries make room for those of the products shown
            geometry.cache().clear();
        }
        final ProductImage image = images.get(product);
        if (image != null && image.tiledLayer != null) {
            // while the whole layer is off, the image stays off (and warms nothing) until the layer is switched on; an
            // image being replaced warms nothing either, as its successor will need the overview slot
            showTiledLayers(image, visible && isEnabled(), warmOverviews && !isBeingReplaced(product, image));
            redraw();
        }
    }

    /**
     * Shows or hides the tiled layers of an image: the image and the one it replaces, still drawn under it.
     *
     * @param warm false to show the image without warming its overview
     */
    private static void showTiledLayers(final ProductImage image, final boolean enabled, final boolean warm) {
        if (image.tiledLayer != null) {
            image.tiledLayer.setEnabled(enabled, warm);
        }
        if (image.previous != null) {
            image.previous.setEnabled(enabled, false);
        }
    }

    public boolean isProductVisible(final Product product) {
        return !hiddenProducts.contains(product);
    }

    private void removeImage(final Product product) {
        final ProductImage image = images.remove(product);
        if (image == null) {
            return;
        }
        disposeImage(image);
        if (imageShownListener != null) {
            imageShownListener.accept(product, false);
        }
        redraw();
    }

    private static void disposeImage(final ProductImage image) {
        if (image == null) {
            return;
        }
        if (image.imageInfoTimer != null) {
            image.imageInfoTimer.stop();
        }
        if (image.dataSettingsTimer != null) {
            image.dataSettingsTimer.stop();
        }
        final ProductSceneView view = image.view.get();
        if (view != null && image.imageInfoListener != null) {
            view.removePropertyChangeListener(ProductSceneView.PROPERTY_NAME_IMAGE_INFO, image.imageInfoListener);
        }
        if (image.tiledLayer != null) {
            dispose(image.tiledLayer);
        }
        disposePrevious(image);
    }

    private static void disposePrevious(final ProductImage image) {
        if (image.overlapTimer != null) {
            image.overlapTimer.stop();
            image.overlapTimer = null;
        }
        if (image.previous != null) {
            dispose(image.previous);
            image.previous = null;
        }
    }

    private void redraw() {
        if (wwd != null) {
            wwd.redraw();
        }
    }

    private static void runOnEDT(final Runnable runnable) {
        if (SwingUtilities.isEventDispatchThread()) {
            runnable.run();
        } else {
            SwingUtilities.invokeLater(runnable);
        }
    }

    @Override
    public void setOpacity(final double opacity) {
        super.setOpacity(opacity);
        for (ProductImage image : images.values()) {
            if (image.tiledLayer != null) {
                image.tiledLayer.setOpacity(opacity);
            }
            if (image.previous != null) {
                image.previous.setOpacity(opacity);
            }
        }
    }

    @Override
    protected void doRender(final DrawContext dc) {
        super.doRender(dc);
        for (Map.Entry<Product, ProductImage> entry : new ArrayList<>(images.entrySet())) {
            final ProductImage image = entry.getValue();
            if (image.tiledLayer instanceof GpuColouredTiledLayer gpu && !gpu.isUsable(dc)) {
                replaceByBaked(entry.getKey(), image);
                continue;
            }
            if (image.previous != null) {
                renderTiledLayer(image.previous, dc);
            }
            if (image.tiledLayer != null) {
                renderTiledLayer(image.tiledLayer, dc);
                // the new image covers the view: the old one is no longer seen
                if (image.previous != null && image.tiledLayer.isViewComplete()) {
                    disposePrevious(image);
                }
            }
        }
    }

    /**
     * Renders one image, so that its failure does not keep the images of the other products from being drawn. A
     * GPU-coloured image that fails becomes unusable and is replaced by a baked one in the next frame. A missing
     * class (a driver's GL profile, for instance) is caught too; errors such as running out of memory are not.
     */
    private void renderTiledLayer(final ProductImageTiledLayer tiledLayer, final DrawContext dc) {
        try {
            tiledLayer.render(dc);
        } catch (RuntimeException | LinkageError e) {
            if (tiledLayer instanceof GpuColouredTiledLayer gpu) {
                gpu.drawFailed(e);
            } else {
                final Level level = renderFailureLogged.compareAndSet(false, true) ? Level.WARNING : Level.FINE;
                SystemUtils.LOG.log(level, "WorldWind: unable to draw the product image " + tiledLayer.getName(), e);
            }
        }
    }

    /**
     * Replaces a GPU-coloured image this context cannot draw by a baked one, and colours all later images on the CPU.
     */
    private void replaceByBaked(final Product product, final ProductImage image) {
        if (!gpuUnavailable) {
            gpuUnavailable = true;
            // the one warning of the fallback; the layer logged its failure, if any, at FINE
            final Throwable cause = image.tiledLayer instanceof GpuColouredTiledLayer gpu ? gpu.getDrawFailure() : null;
            final String reason = cause != null && cause.getMessage() != null ? cause.getMessage() :
                    "no float textures, no colour program, or drawing failed";
            SystemUtils.LOG.log(Level.WARNING, "WorldWind: product images cannot be coloured on the GPU here (" +
                                               reason + "); they are coloured on the CPU for the rest of the " +
                                               "session", cause);
        }
        if (image.bakedRequested) {
            return;
        }
        image.bakedRequested = true;
        showImage(product, image.view.get(), image.rasters, image.imageInfo);
    }

    @Override
    public JPanel getControlPanel(final WorldWindowGLCanvas wwd) {
        // the opacity is set by the product layer's slider
        return null;
    }

    /**
     * The rasters of the images that can be seen, the image drawn on top first: what the pixel values under the
     * mouse are read from. On the EDT.
     */
    public List<RasterDataNode[]> getShownRasters() {
        final List<RasterDataNode[]> shown = new ArrayList<>();
        if (!isEnabled()) {
            return shown;
        }
        for (Map.Entry<Product, ProductImage> entry : images.entrySet()) {
            if (!hiddenProducts.contains(entry.getKey())) {
                shown.add(0, entry.getValue().rasters.clone());
            }
        }
        return shown;
    }

    /**
     * How a view is found to be open: an image shown for an open view is not replaced by a selected band.
     */
    void setViewOpen(final Predicate<ProductSceneView> viewOpen) {
        this.viewOpen = viewOpen;
    }

    void setTiledLayerFactory(final TiledLayerFactory factory) {
        this.tiledLayerFactory = factory;
    }

    void setGpuLayerFactory(final TiledLayerFactory factory) {
        this.gpuLayerFactory = factory;
    }

    /**
     * Whether new images are coloured on the GPU; the preference by default.
     */
    void setGpuColouring(final BooleanSupplier enabled) {
        this.gpuColouring = enabled;
    }

    /**
     * A view is open while its window is: a closed view is disposed, but the image keeps a reference to it until it
     * is replaced.
     */
    private static boolean isOpenInSnap(final ProductSceneView view) {
        try {
            for (TopComponent component : WindowManager.getDefault().getRegistry().getOpened()) {
                if (component instanceof ProductSceneViewTopComponent &&
                        ((ProductSceneViewTopComponent) component).getView() == view) {
                    return true;
                }
            }
        } catch (RuntimeException e) {
            SystemUtils.LOG.log(Level.FINE, "WorldWind: unable to find the open image views", e);
        }
        return false;
    }

    static boolean isGpuUnavailable() {
        return gpuUnavailable;
    }

    /**
     * Lets GPU colouring be tried again (for tests).
     */
    static void resetGpuUnavailable() {
        gpuUnavailable = false;
    }

    /**
     * The disk cache of the images shown from now on; null for none.
     */
    void setDiskCache(final TileDiskCache diskCache) {
        this.diskCacheSupplier = () -> diskCache;
    }

    /**
     * Where the disk cache is asked for, also by the images already shown; null from it means switched off.
     */
    void setDiskCacheSupplier(final Supplier<TileDiskCache> supplier) {
        this.diskCacheSupplier = supplier;
    }

    void setOverlapMaxMs(final int millis) {
        this.overlapMaxMs = millis;
    }

    /**
     * Off in tests of the layer's bookkeeping: warming renders tiles into OpenGL texture data on the shared render
     * threads.
     */
    void setWarmOverviews(final boolean warm) {
        this.warmOverviews = warm;
    }

    boolean hasImage(final Product product) {
        return images.containsKey(product);
    }

    ProductImage getImage(final Product product) {
        return images.get(product);
    }

    TileGeometryCache getGeometryCache(final Product product) {
        final GeometryCacheEntry entry = geometryCaches.get(product);
        return entry != null ? entry.cache() : null;
    }

    List<Product> getProductsWithImages() {
        return new ArrayList<>(images.keySet());
    }

    /**
     * Runs a task on the image thread, after the images already queued. For tests, to hold the thread.
     */
    static void runOnImageThread(final Runnable task) {
        imageExecutor.execute(task);
    }

    /**
     * Waits until all queued images have been installed on the EDT. For tests.
     */
    boolean awaitPendingImages(final long timeoutMillis) throws Exception {
        if (SwingUtilities.isEventDispatchThread()) {
            throw new IllegalStateException("must not be called on the EDT");
        }
        final long end = System.currentTimeMillis() + timeoutMillis;
        while (pendingTasks.get() > 0) {
            if (System.currentTimeMillis() > end) {
                return false;
            }
            SwingUtilities.invokeAndWait(() -> { });
            TimeUnit.MILLISECONDS.sleep(10);
        }
        return true;
    }
}
