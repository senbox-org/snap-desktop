package org.esa.snap.worldwind.layers;

import com.bc.ceres.annotation.STTM;
import gov.nasa.worldwind.render.DrawContext;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.ColorPaletteDef;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.ImageInfo;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.core.datamodel.VirtualBand;
import org.esa.snap.ui.product.ProductSceneView;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.esa.snap.worldwind.model.GeoBounds;
import org.esa.snap.worldwind.model.ProductTileRenderer;
import org.esa.snap.worldwind.model.TileGeometry;
import org.esa.snap.worldwind.model.TileGeometryCache;
import org.esa.snap.worldwind.model.TileId;
import org.esa.snap.worldwind.model.TileDiskCache;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.ArgumentCaptor;

import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ProductImageLayerTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /**
     * A layer whose images render no tiles by themselves.
     */
    private static ProductImageLayer newLayer() {
        final ProductImageLayer layer = new ProductImageLayer();
        layer.setWarmOverviews(false);
        return layer;
    }

    static Product createProduct(final String name, final boolean geoCoded) throws Exception {
        final Product product = new Product(name, "TEST", 100, 50);
        if (geoCoded) {
            product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 50, 10.0, 50.0,
                                                       0.01, 0.01, 0.0, 0.0));
        }
        for (String bandName : new String[]{"a", "b"}) {
            final Band band = new VirtualBand(bandName, ProductData.TYPE_FLOAT32, 100, 50, "X");
            band.setImageInfo(new ImageInfo(new ColorPaletteDef(0, 100)));
            product.addBand(band);
        }
        return product;
    }

    static ProductSceneView mockView(final RasterDataNode raster) {
        final ProductSceneView view = mock(ProductSceneView.class);
        when(view.getProduct()).thenReturn(raster.getProduct());
        when(view.getRaster()).thenReturn(raster);
        when(view.getRasters()).thenReturn(new RasterDataNode[]{raster});
        when(view.getImageInfo()).thenReturn(raster.getImageInfo());
        return view;
    }

    static void onEDT(final Runnable runnable) throws Exception {
        SwingUtilities.invokeAndWait(runnable);
    }

    private static PropertyChangeListener imageInfoListener(final ProductSceneView view) {
        final ArgumentCaptor<PropertyChangeListener> captor = ArgumentCaptor.forClass(PropertyChangeListener.class);
        verify(view).addPropertyChangeListener(eq(ProductSceneView.PROPERTY_NAME_IMAGE_INFO), captor.capture());
        return captor.getValue();
    }

    @Test
    public void testSelectedViewIsShownAndReplacesTheQuicklook() throws Exception {
        final ProductImageLayer layer = newLayer();
        final List<String> shown = new ArrayList<>();
        layer.setImageShownListener((product, isShown) -> shown.add(product.getName() + "=" + isShown));
        final Product product = createProduct("p", true);
        final ProductSceneView view = mockView(product.getBand("a"));

        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
        });
        assertTrue(layer.awaitPendingImages(10000));

        assertTrue(layer.hasImage(product));
        assertEquals("[p=true]", shown.toString());
        assertSame(product.getBand("a"), layer.getImage(product).rasters[0]);

        onEDT(() -> layer.removeProduct(product));
        assertFalse(layer.hasImage(product));
        assertEquals("[p=true, p=false]", shown.toString());
        verify(view).removePropertyChangeListener(eq(ProductSceneView.PROPERTY_NAME_IMAGE_INFO), any());
    }

    @Test
    public void testSwitchingTheLayerOffShowsTheQuicklookAgain() throws Exception {
        final ProductImageLayer layer = newLayer();
        final List<String> shown = new ArrayList<>();
        layer.setImageShownListener((product, isShown) -> shown.add(String.valueOf(isShown)));
        final Product product = createProduct("p", true);
        final ProductSceneView view = mockView(product.getBand("a"));

        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
        });
        assertTrue(layer.awaitPendingImages(10000));
        assertEquals("[true]", shown.toString());

        onEDT(() -> layer.setEnabled(false));
        assertEquals("the quicklook comes back", "[true, false]", shown.toString());
        onEDT(() -> layer.setEnabled(false));
        assertEquals("no change", "[true, false]", shown.toString());
        onEDT(() -> layer.setEnabled(true));
        assertEquals("[true, false, true]", shown.toString());
    }

    @Test
    public void testImageShownWhileTheLayerIsOffKeepsTheQuicklook() throws Exception {
        final ProductImageLayer layer = newLayer();
        final List<String> shown = new ArrayList<>();
        layer.setImageShownListener((product, isShown) -> shown.add(String.valueOf(isShown)));
        final Product product = createProduct("p", true);
        final ProductSceneView view = mockView(product.getBand("a"));

        onEDT(() -> {
            layer.setEnabled(false);
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
        });
        assertTrue(layer.awaitPendingImages(10000));
        assertFalse("built when switched on", layer.hasImage(product));
        assertTrue("the quicklook stays", shown.isEmpty());

        onEDT(() -> layer.setEnabled(true));
        assertTrue(layer.awaitPendingImages(10000));
        assertTrue(layer.hasImage(product));
        assertEquals("[true]", shown.toString());
    }

    @Test
    public void testAnotherViewOfTheProductReplacesTheImage() throws Exception {
        final ProductImageLayer layer = newLayer();
        final List<String> shown = new ArrayList<>();
        layer.setImageShownListener((product, isShown) -> shown.add(String.valueOf(isShown)));
        final Product product = createProduct("p", true);
        final ProductSceneView viewA = mockView(product.getBand("a"));
        final ProductSceneView viewB = mockView(product.getBand("b"));

        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(viewA);
        });
        assertTrue(layer.awaitPendingImages(10000));
        final ProductImageTiledLayer first = layer.getImage(product).tiledLayer;

        onEDT(() -> layer.setSelectedSceneView(viewB));
        assertTrue(layer.awaitPendingImages(10000));

        assertSame(product.getBand("b"), layer.getImage(product).rasters[0]);
        // drawn under the new image until that is complete, then disposed
        assertSame(first, layer.getImage(product).previous);
        assertFalse(first.isDisposed());
        // still one image for the product: shown once
        assertEquals("[true]", shown.toString());

        // selecting the shown view again keeps the image
        final ProductImageTiledLayer second = layer.getImage(product).tiledLayer;
        onEDT(() -> layer.setSelectedSceneView(viewB));
        assertTrue(layer.awaitPendingImages(10000));
        assertSame(second, layer.getImage(product).tiledLayer);
    }

    @Test
    public void testColourChangeRefreshesTheImage() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product product = createProduct("p", true);
        final ProductSceneView view = mockView(product.getBand("a"));
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
        });
        assertTrue(layer.awaitPendingImages(10000));
        final ProductImageTiledLayer before = layer.getImage(product).tiledLayer;
        final PropertyChangeListener listener = imageInfoListener(view);

        // several changes while a slider is dragged give one refresh
        final ImageInfo newColours = new ImageInfo(new ColorPaletteDef(0, 50));
        when(view.getImageInfo()).thenReturn(newColours);
        onEDT(() -> {
            for (int i = 0; i < 5; i++) {
                listener.propertyChange(new PropertyChangeEvent(view, ProductSceneView.PROPERTY_NAME_IMAGE_INFO, null, newColours));
            }
        });
        Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 3);
        assertTrue(layer.awaitPendingImages(10000));

        final ProductImageLayer.ProductImage after = layer.getImage(product);
        assertNotSame(before, after.tiledLayer);
        assertSame(before, after.previous);
        assertEquals(50, after.imageInfo.getColorPaletteDef().getMaxDisplaySample(), 0.0);
        // a copy: later changes to the view's colours do not change the shown image behind its back
        assertNotSame(newColours, after.imageInfo);
    }

    @Test
    public void testProductRemovedWhileTheImageIsBuilt() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product product = createProduct("p", true);
        final ProductSceneView view = mockView(product.getBand("a"));

        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
            layer.removeProduct(product);
        });
        assertTrue(layer.awaitPendingImages(10000));

        assertFalse(layer.hasImage(product));
        assertTrue(layer.getProductsWithImages().isEmpty());
    }

    @Test
    public void testRemovingTheRasterRemovesTheImage() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product product = createProduct("p", true);
        final Band band = product.getBand("a");
        final ProductSceneView view = mockView(band);
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
        });
        assertTrue(layer.awaitPendingImages(10000));
        assertTrue(layer.hasImage(product));

        onEDT(() -> product.removeBand(band));

        assertFalse(layer.hasImage(product));
    }

    @Test
    public void testProductsWithoutGeoCodingOrUnknownProductsShowNothing() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product plain = createProduct("plain", false);
        final Product unknown = createProduct("unknown", true);

        onEDT(() -> {
            layer.addProduct(plain, null);
            layer.setSelectedSceneView(mockView(plain.getBand("a")));
            // not added to the layer
            layer.setSelectedSceneView(mockView(unknown.getBand("a")));
            layer.setSelectedSceneView(null);
        });
        assertTrue(layer.awaitPendingImages(10000));

        assertTrue(layer.getProductsWithImages().isEmpty());
    }

    @Test
    public void testLevelSetFollowsTheProduct() throws Exception {
        final Product product = createProduct("p", true);
        final ProductImageTiledLayer tiledLayer = ProductImageLayer.createTiledLayer(
                new RasterDataNode[]{product.getBand("a")}, product.getBand("a").getImageInfo());

        assertNotNull(tiledLayer);
        assertEquals(49.5, tiledLayer.getLevels().getSector().getMinLatitude().degrees, 0.011);
        assertEquals(11.0, tiledLayer.getLevels().getSector().getMaxLongitude().degrees, 0.011);
        assertEquals(512, tiledLayer.getLevels().getFirstLevel().getTileWidth());
        // 0.01 degree pixels at 50 N: 0.0064 degree of arc, so one level more than 0.01 degree pixels would get
        assertEquals(GeoBounds.numLevels(0.01 * Math.cos(Math.toRadians(50)), ProductImageTiledLayer.LEVEL_ZERO_DELTA_DEG,
                                         ProductImageTiledLayer.TILE_SIZE, ProductImageTiledLayer.MAX_LEVELS),
                     tiledLayer.getLevels().getNumLevels(), 1);
        assertTrue(tiledLayer.getLevels().getNumLevels() > GeoBounds.numLevels(0.01,
                ProductImageTiledLayer.LEVEL_ZERO_DELTA_DEG, ProductImageTiledLayer.TILE_SIZE, ProductImageTiledLayer.MAX_LEVELS));
        // every image has its own tile cache
        assertFalse(tiledLayer.getLevels().getFirstLevel().getCacheName().equals(
                ProductImageLayer.createTiledLayer(new RasterDataNode[]{product.getBand("a")}, null)
                        .getLevels().getFirstLevel().getCacheName()));
    }

    @Test
    @STTM("SNAP-4380")
    public void testHidingTheProductHidesItsImage() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product product = createProduct("p", true);
        final ProductSceneView view = mockView(product.getBand("a"));
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
        });
        assertTrue(layer.awaitPendingImages(10000));
        assertTrue(layer.getImage(product).tiledLayer.isEnabled());

        onEDT(() -> layer.setProductVisible(product, false));
        assertFalse(layer.isProductVisible(product));
        assertFalse("hidden images are not drawn", layer.getImage(product).tiledLayer.isEnabled());

        onEDT(() -> layer.setProductVisible(product, true));
        assertTrue(layer.isProductVisible(product));
        assertTrue(layer.getImage(product).tiledLayer.isEnabled());
    }

    @Test
    @STTM("SNAP-4380")
    public void testHiddenProductStaysHiddenWhenItsImageIsReplaced() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product product = createProduct("p", true);
        final ProductSceneView viewA = mockView(product.getBand("a"));
        final ProductSceneView viewB = mockView(product.getBand("b"));
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setProductVisible(product, false);
            layer.setSelectedSceneView(viewA);
        });
        assertTrue(layer.awaitPendingImages(10000));
        assertFalse("hidden before its image arrived", layer.getImage(product).tiledLayer.isEnabled());

        onEDT(() -> layer.setSelectedSceneView(viewB));
        assertTrue(layer.awaitPendingImages(10000));
        assertSame(product.getBand("b"), layer.getImage(product).rasters[0]);
        assertFalse(layer.getImage(product).tiledLayer.isEnabled());

        // forgotten with the product
        onEDT(() -> {
            layer.removeProduct(product);
            layer.addProduct(product, null);
        });
        assertTrue(layer.isProductVisible(product));
    }

    @Test
    @STTM("SNAP-4380")
    public void testOneOpacitySliderSetsQuicklooksAndImages() throws Exception {
        final DefaultProductLayer productLayer = new DefaultProductLayer();
        final ProductImageLayer imageLayer = newLayer();
        // as the analysis view sets all its layers before linking them
        productLayer.setOpacity(0.8);
        imageLayer.setOpacity(0.8);
        imageLayer.linkTo(productLayer);
        assertEquals("images start opaque", 1.0, imageLayer.getOpacity(), 1e-9);
        assertEquals(1.0, productLayer.getOpacity(), 1e-9);

        final Product product = createProduct("p", true);
        onEDT(() -> {
            imageLayer.addProduct(product, null);
            imageLayer.setSelectedSceneView(mockView(product.getBand("a")));
        });
        assertTrue(imageLayer.awaitPendingImages(10000));

        final JPanel[] panels = new JPanel[2];
        onEDT(() -> {
            panels[0] = productLayer.getControlPanel(null);
            panels[1] = imageLayer.getControlPanel(null);
        });
        assertNull("no second slider", panels[1]);
        final JSlider slider = findSlider(panels[0]);
        assertNotNull(slider);
        assertEquals("the slider shows the opacity of both layers", 100, slider.getValue());

        onEDT(() -> slider.setValue(40));
        assertEquals(0.4, productLayer.getOpacity(), 1e-9);
        assertEquals(0.4, imageLayer.getOpacity(), 1e-9);
        assertEquals(0.4, imageLayer.getImage(product).tiledLayer.getOpacity(), 1e-9);
    }

    @Test
    @STTM("SNAP-4380")
    public void testNewImageTakesTheCurrentOpacity() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product product = createProduct("p", true);
        layer.setOpacity(0.3);
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(mockView(product.getBand("a")));
        });
        assertTrue(layer.awaitPendingImages(10000));

        assertEquals(0.3, layer.getImage(product).tiledLayer.getOpacity(), 1e-9);
    }

    @Test
    @STTM("SNAP-4380")
    public void testLinkedLayersHideTheImageOfAProductHiddenInTheList() throws Exception {
        final DefaultProductLayer productLayer = new DefaultProductLayer();
        final ProductImageLayer imageLayer = newLayer();
        imageLayer.linkTo(productLayer);
        final Product product = createProduct("p", true);
        onEDT(() -> {
            productLayer.addProduct(product, null);
            imageLayer.addProduct(product, null);
            imageLayer.setSelectedSceneView(mockView(product.getBand("a")));
        });
        assertTrue(productLayer.awaitPendingOutlines(10000));
        assertTrue(imageLayer.awaitPendingImages(10000));
        assertFalse("the image replaces the quicklook", productLayer.isQuicklookVisible(product));

        final String name = productLayer.getProductNames()[0];
        onEDT(() -> productLayer.setProductVisible(name, false));
        assertFalse(imageLayer.getImage(product).tiledLayer.isEnabled());
        onEDT(() -> productLayer.setProductVisible(name, true));
        assertTrue(imageLayer.getImage(product).tiledLayer.isEnabled());
    }

    @Test
    @STTM("SNAP-4380")
    public void testVisibilityOfAnUnknownProductIsIgnored() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product product = createProduct("p", true);
        onEDT(() -> {
            layer.setProductVisible(product, false);
            layer.addProduct(product, null);
            layer.setSelectedSceneView(mockView(product.getBand("a")));
        });
        assertTrue(layer.awaitPendingImages(10000));

        assertTrue(layer.isProductVisible(product));
        assertTrue(layer.getImage(product).tiledLayer.isEnabled());
    }

    @Test
    @STTM("SNAP-4380")
    public void testGeometryCacheSurvivesRecolourAndClearsOnRemove() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product product = createProduct("p", true);
        final ProductSceneView viewA = mockView(product.getBand("a"));
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(viewA);
        });
        assertTrue(layer.awaitPendingImages(10000));
        final TileGeometryCache cache = layer.getGeometryCache(product);
        assertNotNull(cache);
        assertSame("the image renders through the product's cache", cache,
                   layer.getImage(product).tiledLayer.getRenderer().getGeometryCache());
        final TileId id = new TileId(3, 1, 2, 64, 64);
        final TileGeometry geometry = TileGeometry.compute(product.getSceneGeoCoding(), 100, 50, null,
                                                           49.6, 49.9, 10.1, 10.9, 64, 64);
        assertNotNull(geometry);
        cache.put(id, geometry);

        // new colours: a new image, the same geometry
        final PropertyChangeListener listener = imageInfoListener(viewA);
        when(viewA.getImageInfo()).thenReturn(new ImageInfo(new ColorPaletteDef(0, 50)));
        onEDT(() -> listener.propertyChange(new PropertyChangeEvent(viewA, ProductSceneView.PROPERTY_NAME_IMAGE_INFO, null, null)));
        Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 3);
        assertTrue(layer.awaitPendingImages(10000));
        assertEquals(50, layer.getImage(product).imageInfo.getColorPaletteDef().getMaxDisplaySample(), 0.0);
        assertSame(cache, layer.getGeometryCache(product));
        assertSame(cache, layer.getImage(product).tiledLayer.getRenderer().getGeometryCache());
        assertSame(geometry, cache.get(id));

        // another band on the same grid shares it too
        onEDT(() -> layer.setSelectedSceneView(mockView(product.getBand("b"))));
        assertTrue(layer.awaitPendingImages(10000));
        assertSame(cache, layer.getGeometryCache(product));
        assertSame(geometry, cache.get(id));

        onEDT(() -> layer.removeProduct(product));
        assertNull(layer.getGeometryCache(product));
        assertNull("cleared with the product", cache.get(id));
    }

    @Test
    @STTM("SNAP-4380")
    public void testGeometryCacheIsReplacedForAnotherGeoCoding() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product product = createProduct("p", true);
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(mockView(product.getBand("a")));
        });
        assertTrue(layer.awaitPendingImages(10000));
        final TileGeometryCache before = layer.getGeometryCache(product);
        final TileId id = new TileId(3, 1, 2, 64, 64);
        before.put(id, TileGeometry.compute(product.getSceneGeoCoding(), 100, 50, null, 49.6, 49.9, 10.1, 10.9, 64, 64));

        // the product is re-geo-coded (e.g. by a reprojection in place): old pixel positions are wrong
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 50, 11.0, 50.0, 0.01, 0.01, 0.0, 0.0));
        onEDT(() -> layer.setSelectedSceneView(mockView(product.getBand("b"))));
        assertTrue(layer.awaitPendingImages(10000));

        final TileGeometryCache after = layer.getGeometryCache(product);
        assertNotNull(after);
        assertNotSame(before, after);
        assertNull(after.get(id));
        assertNull("the replaced cache is emptied", before.get(id));
    }

    /**
     * A tiled layer that draws nothing and whose view is complete when the test says so.
     */
    private static class StubTiledLayer extends ProductImageTiledLayer {
        private final List<StubTiledLayer> drawn;
        volatile boolean complete;
        // written on the EDT, read by the test thread
        volatile int warmed;

        StubTiledLayer(final List<StubTiledLayer> drawn) {
            super(mock(ProductTileRenderer.class), new GeoBounds(49.5, 50, 10, 11), 0.01);
            this.drawn = drawn;
        }

        @Override
        public boolean isViewComplete() {
            return complete;
        }

        @Override
        public void render(final DrawContext dc) {
            drawn.add(this);
        }

        @Override
        void warmOverview() {
            warmed++;
        }
    }

    /**
     * An image layer whose tiled layers are stubs, listed in the order created.
     */
    private static ProductImageLayer stubbedLayer(final List<StubTiledLayer> created, final List<StubTiledLayer> drawn) {
        final ProductImageLayer layer = new ProductImageLayer();
        layer.setTiledLayerFactory((rasters, imageInfo, geometryCache) -> {
            final StubTiledLayer stub = new StubTiledLayer(drawn);
            synchronized (created) {
                created.add(stub);
            }
            return stub;
        });
        return layer;
    }

    private static void recolour(final ProductImageLayer layer, final ProductSceneView view, final double max) throws Exception {
        // the listener of the image shown last
        final PropertyChangeListener listener = lastImageInfoListener(view);
        when(view.getImageInfo()).thenReturn(new ImageInfo(new ColorPaletteDef(0, max)));
        onEDT(() -> listener.propertyChange(new PropertyChangeEvent(view, ProductSceneView.PROPERTY_NAME_IMAGE_INFO, null, null)));
        Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 3);
        assertTrue(layer.awaitPendingImages(10000));
    }

    private static PropertyChangeListener lastImageInfoListener(final ProductSceneView view) {
        final ArgumentCaptor<PropertyChangeListener> captor = ArgumentCaptor.forClass(PropertyChangeListener.class);
        verify(view, atLeastOnce()).addPropertyChangeListener(eq(ProductSceneView.PROPERTY_NAME_IMAGE_INFO), captor.capture());
        return captor.getValue();
    }

    @Test
    @STTM("SNAP-4380")
    public void testRecolourKeepsPreviousUntilComplete() throws Exception {
        final List<StubTiledLayer> created = Collections.synchronizedList(new ArrayList<>());
        final List<StubTiledLayer> drawn = new ArrayList<>();
        final ProductImageLayer layer = stubbedLayer(created, drawn);
        final Product product = createProduct("p", true);
        final ProductSceneView view = mockView(product.getBand("a"));
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
        });
        assertTrue(layer.awaitPendingImages(10000));
        assertNull("nothing to keep for the first image", layer.getImage(product).previous);

        recolour(layer, view, 50);
        assertEquals(2, created.size());
        final StubTiledLayer before = created.get(0);
        final StubTiledLayer after = created.get(1);
        assertSame(after, layer.getImage(product).tiledLayer);
        assertSame(before, layer.getImage(product).previous);
        assertFalse(before.isDisposed());
        assertEquals("every new image warms its overview", 1, after.warmed);

        // the old colours are drawn under the new ones until the new tiles have arrived
        final DrawContext dc = mock(DrawContext.class);
        onEDT(() -> layer.doRender(dc));
        assertEquals(List.of(before, after), drawn);
        assertFalse(before.isDisposed());
        assertSame(before, layer.getImage(product).previous);

        after.complete = true;
        drawn.clear();
        onEDT(() -> layer.doRender(dc));
        assertTrue(before.isDisposed());
        assertNull(layer.getImage(product).previous);
        assertFalse(after.isDisposed());

        // no longer drawn
        drawn.clear();
        onEDT(() -> layer.doRender(dc));
        assertEquals(List.of(after), drawn);
    }

    @Test
    @STTM("SNAP-4380")
    public void testPreviousDisposedAfterTimeout() throws Exception {
        final List<StubTiledLayer> created = Collections.synchronizedList(new ArrayList<>());
        final ProductImageLayer layer = stubbedLayer(created, new ArrayList<>());
        layer.setOverlapMaxMs(200);
        final Product product = createProduct("p", true);
        final ProductSceneView view = mockView(product.getBand("a"));
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
        });
        assertTrue(layer.awaitPendingImages(10000));

        // the new image never completes (e.g. its product is out of view)
        recolour(layer, view, 50);
        final long end = System.currentTimeMillis() + 5000;
        while (!created.get(0).isDisposed() && System.currentTimeMillis() < end) {
            Thread.sleep(20);
        }
        assertTrue(created.get(0).isDisposed());
        onEDT(() -> { });
        assertNull(layer.getImage(product).previous);
        assertFalse(created.get(1).isDisposed());
    }

    @Test
    @STTM("SNAP-4380")
    public void testRepeatedRecolourKeepsOnlyOnePreviousLayer() throws Exception {
        final List<StubTiledLayer> created = Collections.synchronizedList(new ArrayList<>());
        final List<StubTiledLayer> drawn = new ArrayList<>();
        final ProductImageLayer layer = stubbedLayer(created, drawn);
        final Product product = createProduct("p", true);
        final ProductSceneView view = mockView(product.getBand("a"));
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
        });
        assertTrue(layer.awaitPendingImages(10000));

        recolour(layer, view, 50);
        recolour(layer, view, 40);
        recolour(layer, view, 30);

        assertEquals(4, created.size());
        assertTrue(created.get(0).isDisposed());
        assertTrue(created.get(1).isDisposed());
        assertFalse(created.get(2).isDisposed());
        assertFalse(created.get(3).isDisposed());
        assertSame(created.get(2), layer.getImage(product).previous);
        assertSame(created.get(3), layer.getImage(product).tiledLayer);

        onEDT(() -> layer.doRender(mock(DrawContext.class)));
        assertEquals(List.of(created.get(2), created.get(3)), drawn);
    }

    @Test
    @STTM("SNAP-4380")
    public void testRemoveProductDisposesPreviousToo() throws Exception {
        final List<StubTiledLayer> created = Collections.synchronizedList(new ArrayList<>());
        final ProductImageLayer layer = stubbedLayer(created, new ArrayList<>());
        final Product product = createProduct("p", true);
        final ProductSceneView view = mockView(product.getBand("a"));
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
        });
        assertTrue(layer.awaitPendingImages(10000));
        recolour(layer, view, 50);
        final StubTiledLayer before = created.get(0);
        final StubTiledLayer after = created.get(1);

        // hiding, showing and the opacity apply to both while both are drawn
        onEDT(() -> layer.setProductVisible(product, false));
        assertFalse(before.isEnabled());
        assertFalse(after.isEnabled());
        onEDT(() -> layer.setProductVisible(product, true));
        assertTrue(before.isEnabled());
        assertTrue(after.isEnabled());
        onEDT(() -> layer.setOpacity(0.4));
        assertEquals(0.4, before.getOpacity(), 1e-9);
        assertEquals(0.4, after.getOpacity(), 1e-9);

        onEDT(() -> layer.removeProduct(product));
        assertTrue(before.isDisposed());
        assertTrue(after.isDisposed());
    }

    private static JSlider findSlider(final Container container) {
        for (Component component : container.getComponents()) {
            if (component instanceof JSlider) {
                return (JSlider) component;
            }
            if (component instanceof Container) {
                final JSlider slider = findSlider((Container) component);
                if (slider != null) {
                    return slider;
                }
            }
        }
        return null;
    }

    @Test
    public void testQuicklookVisibility() throws Exception {
        final DefaultProductLayer productLayer = new DefaultProductLayer();
        final Product product = createProduct("p", true);

        assertTrue(productLayer.isQuicklookVisible(product));
        productLayer.setQuicklookVisible(product, false);
        assertFalse(productLayer.isQuicklookVisible(product));
        productLayer.setQuicklookVisible(product, true);
        assertTrue(productLayer.isQuicklookVisible(product));

        productLayer.setQuicklookVisible(product, false);
        onEDT(() -> productLayer.removeProduct(product));
        // forgotten with the product
        assertTrue(productLayer.isQuicklookVisible(product));
    }

    @Test
    @STTM("SNAP-4380")
    public void testDiskCacheBoundPerImageAndClosedWhenDisposed() throws Exception {
        final ProductImageLayer layer = newLayer();
        final TileDiskCache diskCache = new TileDiskCache(folder.newFolder("tiles").toPath(), 1L << 30, Runnable::run);
        layer.setDiskCache(diskCache);
        final Product product = new Product("saved", "TEST", 100, 50);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 50, 10.0, 50.0,
                                                   0.01, 0.01, 0.0, 0.0));
        final Band band = product.addBand("a", ProductData.TYPE_FLOAT32);
        band.setRasterData(ProductData.createInstance(new float[100 * 50]));
        band.setImageInfo(new ImageInfo(new ColorPaletteDef(0, 100)));
        product.setFileLocation(folder.newFile("saved.dim"));
        product.setModified(false);
        final ProductSceneView view = mockView(band);

        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
        });
        assertTrue(layer.awaitPendingImages(10000));
        final TileDiskCache.Binding first = layer.getImage(product).tiledLayer.getRenderer().getDiskCache();
        assertNotNull("a saved product is cached", first);
        assertFalse(first.isClosed());

        // new colours, as Colour Manipulation sets them: on the raster, which marks the product modified. The
        // replaced image no longer writes, the new one has its own binding
        band.setImageInfo(new ImageInfo(new ColorPaletteDef(0, 50)));
        assertTrue(product.isModified());
        recolour(layer, view, 50);
        final TileDiskCache.Binding second = layer.getImage(product).tiledLayer.getRenderer().getDiskCache();
        assertNotNull("colours do not switch the disk cache off", second);
        assertNotSame(first, second);
        final TileId id = new TileId(3, 1, 1, 8, 8);
        second.write(id, new java.awt.image.BufferedImage(8, 8, java.awt.image.BufferedImage.TYPE_INT_ARGB));
        assertTrue("not stale", second.read(id).isPresent());
        onEDT(() -> layer.removeProduct(product));
        assertTrue(first.isClosed());
        assertTrue(second.isClosed());
    }

    @Test
    @STTM("SNAP-4380")
    public void testNoDiskCacheForUnsavedProducts() throws Exception {
        final ProductImageLayer layer = newLayer();
        layer.setDiskCache(new TileDiskCache(folder.newFolder("tiles").toPath(), 1L << 30, Runnable::run));
        // virtual bands, no file
        final Product product = createProduct("p", true);
        final long bypassed = org.esa.snap.worldwind.model.TileStats.GLOBAL.getCount("diskBypass");
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(mockView(product.getBand("a")));
        });
        assertTrue(layer.awaitPendingImages(10000));
        assertNull(layer.getImage(product).tiledLayer.getRenderer().getDiskCache());
        assertEquals("counted as bypassing the disk cache", bypassed + 1,
                     org.esa.snap.worldwind.model.TileStats.GLOBAL.getCount("diskBypass"));
    }

    @Test
    @STTM("SNAP-4380")
    public void testDiskCacheIsNotCreatedForAProductWithoutAKey() throws Exception {
        final ProductImageLayer layer = newLayer();
        final java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();
        // creating the cache starts its writer and walks its folder (SNAP's own, outside tests)
        layer.setDiskCacheSupplier(() -> {
            asked.incrementAndGet();
            return null;
        });
        final Product product = createProduct("unsaved", true);
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(mockView(product.getBand("a")));
        });
        assertTrue(layer.awaitPendingImages(10000));
        assertTrue(layer.hasImage(product));
        assertEquals("not asked for an unsaved product", 0, asked.get());
    }

    @Test
    @STTM("SNAP-4380")
    public void testSelectedBandShownWithoutView() throws Exception {
        final ProductImageLayer layer = newLayer();
        final List<String> shown = new ArrayList<>();
        layer.setImageShownListener((product, isShown) -> shown.add(String.valueOf(isShown)));
        final Product product = createProduct("p", true);
        final Product notInLayer = createProduct("q", true);
        final Product noGeoCoding = createProduct("r", false);

        onEDT(() -> {
            layer.addProduct(product, null);
            layer.addProduct(noGeoCoding, null);
            layer.setSelectedRaster(product.getBand("b"));
            layer.setSelectedRaster(notInLayer.getBand("a"));
            layer.setSelectedRaster(noGeoCoding.getBand("a"));
        });
        assertTrue(layer.awaitPendingImages(10000));

        assertTrue(layer.hasImage(product));
        assertSame(product.getBand("b"), layer.getImage(product).rasters[0]);
        assertNull("no view", layer.getImage(product).view.get());
        assertEquals("[true]", shown.toString());
        // a copy of the band's colours
        assertNotSame(product.getBand("b").getImageInfo(), layer.getImage(product).imageInfo);
        assertEquals(100, layer.getImage(product).imageInfo.getColorPaletteDef().getMaxDisplaySample(), 0.0);
        assertFalse(layer.hasImage(notInLayer));
        assertFalse(layer.hasImage(noGeoCoding));

        // another band replaces it; the same band again keeps it
        onEDT(() -> layer.setSelectedRaster(product.getBand("a")));
        assertTrue(layer.awaitPendingImages(10000));
        final ProductImageTiledLayer bandA = layer.getImage(product).tiledLayer;
        assertSame(product.getBand("a"), layer.getImage(product).rasters[0]);
        onEDT(() -> layer.setSelectedRaster(product.getBand("a")));
        assertTrue(layer.awaitPendingImages(10000));
        assertSame(bandA, layer.getImage(product).tiledLayer);
    }

    @Test
    @STTM("SNAP-4380")
    public void testSelectedBandOfHiddenProductStaysHidden() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product product = createProduct("p", true);
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setProductVisible(product, false);
            layer.setSelectedRaster(product.getBand("a"));
        });
        assertTrue(layer.awaitPendingImages(10000));
        assertTrue(layer.hasImage(product));
        assertFalse(layer.getImage(product).tiledLayer.isEnabled());
        assertFalse(layer.isProductVisible(product));
    }

    @Test
    @STTM("SNAP-4380")
    public void testOpenViewTakesPrecedenceOverBandSelection() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Set<ProductSceneView> open = Collections.newSetFromMap(new IdentityHashMap<>());
        layer.setViewOpen(open::contains);
        final Product product = createProduct("p", true);
        final ProductSceneView view = mockView(product.getBand("a"));
        open.add(view);

        // selected while the view's image is still being built
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
            layer.setSelectedRaster(product.getBand("b"));
        });
        assertTrue(layer.awaitPendingImages(10000));
        assertSame(product.getBand("a"), layer.getImage(product).rasters[0]);
        assertSame(view, layer.getImage(product).view.get());

        // and once it is shown
        final ProductImageTiledLayer viewImage = layer.getImage(product).tiledLayer;
        onEDT(() -> layer.setSelectedRaster(product.getBand("b")));
        assertTrue(layer.awaitPendingImages(10000));
        assertSame(viewImage, layer.getImage(product).tiledLayer);

        // a closed view no longer holds the product
        open.clear();
        onEDT(() -> layer.setSelectedRaster(product.getBand("b")));
        assertTrue(layer.awaitPendingImages(10000));
        assertSame(product.getBand("b"), layer.getImage(product).rasters[0]);
        assertNull(layer.getImage(product).view.get());
    }

    @Test
    @STTM("SNAP-4380")
    public void testBandWithoutImageInfoGetsDefaultOffEdt() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product product = createProduct("p", true);
        final List<Boolean> computedOnEdt = Collections.synchronizedList(new ArrayList<>());
        final Band band = new VirtualBand("c", ProductData.TYPE_FLOAT32, 100, 50, "X") {
            @Override
            public ImageInfo createDefaultImageInfo(final double[] histoSkipAreas,
                                                    final com.bc.ceres.core.ProgressMonitor pm) {
                computedOnEdt.add(SwingUtilities.isEventDispatchThread());
                return new ImageInfo(new ColorPaletteDef(0, 7));
            }
        };
        product.addBand(band);
        assertNull(band.getImageInfo());

        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedRaster(band);
            assertTrue("not computed on the EDT", computedOnEdt.isEmpty());
        });
        assertTrue(layer.awaitPendingImages(10000));

        assertEquals(List.of(false), computedOnEdt);
        assertTrue(layer.hasImage(product));
        assertEquals(7, layer.getImage(product).imageInfo.getColorPaletteDef().getMaxDisplaySample(), 0.0);
        assertNotNull("kept by the band, as SNAP's views do", band.getImageInfo());
    }

    @Test
    @STTM("SNAP-4380")
    public void testShownRastersAt() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product product = createProduct("p", true);
        final Product other = createProduct("q", true);
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.addProduct(other, null);
            layer.setSelectedRaster(product.getBand("a"));
            layer.setSelectedRaster(other.getBand("b"));
        });
        assertTrue(layer.awaitPendingImages(10000));

        final List<RasterDataNode[]>[] shown = new List[1];
        onEDT(() -> shown[0] = layer.getShownRasters());
        assertEquals(2, shown[0].size());

        // hidden products and a switched-off layer show no values
        onEDT(() -> {
            layer.setProductVisible(other, false);
            shown[0] = layer.getShownRasters();
        });
        assertEquals(1, shown[0].size());
        assertSame(product.getBand("a"), shown[0].get(0)[0]);
        onEDT(() -> {
            layer.setEnabled(false);
            shown[0] = layer.getShownRasters();
        });
        assertTrue(shown[0].isEmpty());
    }

    @Test
    @STTM("SNAP-4380")
    public void testSupersededBandStatisticsAreSkipped() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product product = createProduct("p", true);
        final List<String> computed = Collections.synchronizedList(new ArrayList<>());
        final Band[] bands = new Band[3];
        for (int i = 0; i < bands.length; i++) {
            bands[i] = new VirtualBand("s" + i, ProductData.TYPE_FLOAT32, 100, 50, "X") {
                @Override
                public ImageInfo createDefaultImageInfo(final double[] histoSkipAreas,
                                                        final com.bc.ceres.core.ProgressMonitor pm) {
                    computed.add(getName());
                    return new ImageInfo(new ColorPaletteDef(0, 7));
                }
            };
            product.addBand(bands[i]);
        }
        // the image thread is busy while the user arrows through three bands
        final java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        ProductImageLayer.runOnImageThread(() -> {
            try {
                release.await(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            onEDT(() -> {
                layer.addProduct(product, null);
                for (Band band : bands) {
                    layer.setSelectedRaster(band);
                }
            });
        } finally {
            release.countDown();
        }
        assertTrue(layer.awaitPendingImages(10000));

        assertEquals("only the last band's statistics are computed", List.of("s2"), computed);
        assertSame(bands[2], layer.getImage(product).rasters[0]);
        assertNull(bands[0].getImageInfo());
        assertNull(bands[1].getImageInfo());
    }

    @Test
    @STTM("SNAP-4380")
    public void testSelectingBackBeforeTheNewImageIsBuiltKeepsTheShownView() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product product = createProduct("p", true);
        final ProductSceneView viewA = mockView(product.getBand("a"));
        final ProductSceneView viewB = mockView(product.getBand("b"));
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(viewA);
        });
        assertTrue(layer.awaitPendingImages(10000));
        final ProductImageTiledLayer shown = layer.getImage(product).tiledLayer;

        // B is selected while the image thread is busy, and A again before B's image is built
        final java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        ProductImageLayer.runOnImageThread(() -> {
            try {
                release.await(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            onEDT(() -> {
                layer.setSelectedSceneView(viewB);
                layer.setSelectedSceneView(viewA);
            });
        } finally {
            release.countDown();
        }
        assertTrue(layer.awaitPendingImages(10000));

        assertSame("the view selected last is shown", product.getBand("a"), layer.getImage(product).rasters[0]);
        assertSame(shown, layer.getImage(product).tiledLayer);
        assertFalse(shown.isDisposed());
    }

    @Test
    @STTM("SNAP-4380")
    public void testGeometryCachesShareOneBudgetAndHiddenProductsLetGo() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product product = createProduct("p", true);
        final Product other = createProduct("q", true);
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.addProduct(other, null);
            layer.setSelectedRaster(product.getBand("a"));
            layer.setSelectedRaster(other.getBand("a"));
        });
        assertTrue(layer.awaitPendingImages(10000));
        final TileGeometryCache cache = layer.getGeometryCache(product);
        assertSame("one budget for all products", TileGeometryCache.sharedStore(), cache.getStore());
        assertSame(cache.getStore(), layer.getGeometryCache(other).getStore());
        cache.put(new TileId(3, 1, 2, 64, 64), TileGeometry.compute(product.getSceneGeoCoding(), 100, 50, null,
                                                                    49.6, 49.9, 10.1, 10.9, 64, 64));
        assertTrue(cache.getSizeInBytes() > 0);

        onEDT(() -> layer.setProductVisible(product, false));
        assertEquals("a hidden product's geometries are released", 0, cache.getSizeInBytes());
        onEDT(() -> layer.removeProduct(product));
        onEDT(() -> layer.removeProduct(other));
    }

    @Test
    @STTM("SNAP-4380")
    public void testLinkageErrorOfOneImageDoesNotStopTheOthers() throws Exception {
        final List<StubTiledLayer> drawn = Collections.synchronizedList(new ArrayList<>());
        final ProductImageLayer layer = new ProductImageLayer();
        final boolean[] broken = {true};
        layer.setTiledLayerFactory((rasters, imageInfo, geometryCache) -> {
            final boolean fails = broken[0];
            broken[0] = false;
            return new StubTiledLayer(drawn) {
                @Override
                public void render(final DrawContext dc) {
                    super.render(dc);
                    if (fails) {
                        throw new NoClassDefFoundError("com/jogamp/opengl/GL4bc");
                    }
                }
            };
        });
        final Product product = createProduct("p", true);
        final Product other = createProduct("q", true);
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedRaster(product.getBand("a"));
        });
        assertTrue(layer.awaitPendingImages(10000));
        onEDT(() -> {
            layer.addProduct(other, null);
            layer.setSelectedRaster(other.getBand("a"));
        });
        assertTrue(layer.awaitPendingImages(10000));

        onEDT(() -> layer.doRender(mock(DrawContext.class)));
        assertEquals("both drawn", 2, drawn.size());
    }

    /**
     * Holds the image thread until the returned latch is released.
     */
    private static java.util.concurrent.CountDownLatch holdImageThread() {
        final java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        ProductImageLayer.runOnImageThread(() -> {
            try {
                release.await(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        return release;
    }

    @Test
    @STTM("SNAP-4380")
    public void testSelectingBackWhileANewColouringIsBuiltShowsTheNewColours() throws Exception {
        final ProductImageLayer layer = newLayer();
        final Product product = createProduct("p", true);
        final ProductSceneView viewA = mockView(product.getBand("a"));
        final ProductSceneView viewB = mockView(product.getBand("b"));
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(viewA);
        });
        assertTrue(layer.awaitPendingImages(10000));
        final PropertyChangeListener listener = imageInfoListener(viewA);

        // new colours for A, built while the image thread is busy; B and A again are selected before they are
        final java.util.concurrent.CountDownLatch release = holdImageThread();
        try {
            when(viewA.getImageInfo()).thenReturn(new ImageInfo(new ColorPaletteDef(0, 50)));
            onEDT(() -> listener.propertyChange(new PropertyChangeEvent(viewA, ProductSceneView.PROPERTY_NAME_IMAGE_INFO,
                                                                        null, null)));
            Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 3);
            onEDT(() -> {
                layer.setSelectedSceneView(viewB);
                layer.setSelectedSceneView(viewA);
            });
        } finally {
            release.countDown();
        }
        assertTrue(layer.awaitPendingImages(10000));

        assertSame(product.getBand("a"), layer.getImage(product).rasters[0]);
        assertEquals("the new colours are shown", 50,
                     layer.getImage(product).imageInfo.getColorPaletteDef().getMaxDisplaySample(), 0.0);
    }

    @Test
    @STTM("SNAP-4380")
    public void testNothingIsBuiltWhileTheLayerIsOff() throws Exception {
        final List<StubTiledLayer> created = Collections.synchronizedList(new ArrayList<>());
        final ProductImageLayer layer = stubbedLayer(created, new ArrayList<>());
        final List<String> shown = new ArrayList<>();
        layer.setImageShownListener((p, isShown) -> shown.add(String.valueOf(isShown)));
        final Product product = createProduct("p", true);
        final Product other = createProduct("q", true);
        final ProductSceneView viewA = mockView(product.getBand("a"));
        final ProductSceneView viewB = mockView(product.getBand("b"));
        onEDT(() -> {
            layer.setEnabled(false);
            layer.addProduct(product, null);
            layer.addProduct(other, null);
            // the user arrows through bands and views while the layer is off
            layer.setSelectedRaster(product.getBand("a"));
            layer.setSelectedSceneView(viewA);
            layer.setSelectedSceneView(viewB);
            layer.setSelectedRaster(other.getBand("b"));
        });
        assertTrue(layer.awaitPendingImages(10000));
        assertTrue("no image built", created.isEmpty());
        assertFalse(layer.hasImage(product));
        assertTrue("the quicklooks stay", shown.isEmpty());

        // switched on: the latest request of each product is built, and its overview warmed
        onEDT(() -> layer.setEnabled(true));
        assertTrue(layer.awaitPendingImages(10000));
        assertEquals(2, created.size());
        assertSame(product.getBand("b"), layer.getImage(product).rasters[0]);
        assertSame(other.getBand("b"), layer.getImage(other).rasters[0]);
        for (StubTiledLayer stub : created) {
            assertEquals(1, stub.warmed);
        }
        assertEquals("[true, true]", shown.toString());
        assertSame(viewB, layer.getImage(product).view.get());
    }

    @Test
    @STTM("SNAP-4380")
    public void testImageFinishedWhileTheLayerIsOffWarmsItsOverviewWhenSwitchedOn() throws Exception {
        final List<StubTiledLayer> created = Collections.synchronizedList(new ArrayList<>());
        final ProductImageLayer layer = stubbedLayer(created, new ArrayList<>());
        final Product product = createProduct("p", true);
        final java.util.concurrent.CountDownLatch release = holdImageThread();
        try {
            onEDT(() -> {
                layer.addProduct(product, null);
                layer.setSelectedSceneView(mockView(product.getBand("a")));
                // switched off while the image is being built
                layer.setEnabled(false);
            });
        } finally {
            release.countDown();
        }
        assertTrue(layer.awaitPendingImages(10000));
        assertEquals(1, created.size());
        assertEquals("no warm-up while off", 0, created.get(0).warmed);

        onEDT(() -> layer.setEnabled(true));
        assertTrue(layer.awaitPendingImages(10000));
        assertEquals("not built again", 1, created.size());
        assertEquals(1, created.get(0).warmed);
    }

    @Test
    @STTM("SNAP-4380")
    public void testSwitchingTheDiskCacheOffReachesShownImages() throws Exception {
        final ProductImageLayer layer = newLayer();
        final TileDiskCache diskCache = new TileDiskCache(folder.newFolder("tiles").toPath(), 1L << 30, Runnable::run);
        final java.util.concurrent.atomic.AtomicReference<TileDiskCache> enabled =
                new java.util.concurrent.atomic.AtomicReference<>(diskCache);
        layer.setDiskCacheSupplier(enabled::get);
        final Product product = new Product("saved", "TEST", 100, 50);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 50, 10.0, 50.0,
                                                   0.01, 0.01, 0.0, 0.0));
        final Band band = product.addBand("a", ProductData.TYPE_FLOAT32);
        band.setRasterData(ProductData.createInstance(new float[100 * 50]));
        band.setImageInfo(new ImageInfo(new ColorPaletteDef(0, 100)));
        product.setFileLocation(folder.newFile("saved.dim"));
        product.setModified(false);
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(mockView(band));
        });
        assertTrue(layer.awaitPendingImages(10000));
        final TileDiskCache.Binding binding = layer.getImage(product).tiledLayer.getRenderer().getDiskCache();
        assertNotNull(binding);
        final org.esa.snap.worldwind.model.TileId id = new org.esa.snap.worldwind.model.TileId(3, 1, 1, 8, 8);
        binding.write(id, new java.awt.image.BufferedImage(8, 8, java.awt.image.BufferedImage.TYPE_INT_ARGB));
        assertTrue(binding.read(id).isPresent());

        // switched off in the options while the image is shown
        enabled.set(null);
        assertFalse("not read", binding.read(id).isPresent());
        final org.esa.snap.worldwind.model.TileId other = new org.esa.snap.worldwind.model.TileId(3, 1, 2, 8, 8);
        binding.write(other, null);
        enabled.set(diskCache);
        assertFalse("not written while off", binding.read(other).isPresent());
        onEDT(() -> layer.removeProduct(product));
    }

    /**
     * A tiled layer that warms its overview as the real one does (its tiles have no data), counting the warm-ups.
     */
    private static class WarmCountingLayer extends ProductImageTiledLayer {
        volatile int warmed;

        WarmCountingLayer() {
            super(mock(ProductTileRenderer.class), new GeoBounds(49.5, 50, 10, 11), 0.01);
        }

        @Override
        public void render(final DrawContext dc) {
        }

        @Override
        void warmOverview() {
            warmed++;
            super.warmOverview();
        }
    }

    private static ProductImageLayer warmCountingLayer(final List<WarmCountingLayer> created) {
        final ProductImageLayer layer = new ProductImageLayer();
        layer.setTiledLayerFactory((rasters, imageInfo, geometryCache) -> {
            final WarmCountingLayer tiled = new WarmCountingLayer();
            created.add(tiled);
            return tiled;
        });
        return layer;
    }

    @Test
    @STTM("SNAP-4380")
    public void testShowingAProductWhileTheLayerIsOffWarmsNothing() throws Exception {
        final List<WarmCountingLayer> created = Collections.synchronizedList(new ArrayList<>());
        final ProductImageLayer layer = warmCountingLayer(created);
        final Product product = createProduct("p", true);
        try {
            onEDT(() -> {
                layer.addProduct(product, null);
                layer.setSelectedSceneView(mockView(product.getBand("a")));
            });
            assertTrue(layer.awaitPendingImages(10000));
            final WarmCountingLayer tiled = created.get(0);
            assertEquals(1, tiled.warmed);

            onEDT(() -> {
                layer.setProductVisible(product, false);
                layer.setEnabled(false);
                // shown in the product list while the whole layer is off
                layer.setProductVisible(product, true);
            });
            assertEquals("nothing is drawn, nothing is warmed", 1, tiled.warmed);
            assertFalse(tiled.hasOverviewSlot());

            onEDT(() -> layer.setEnabled(true));
            assertEquals(2, tiled.warmed);
            assertTrue(tiled.hasOverviewSlot());
        } finally {
            onEDT(() -> layer.removeProduct(product));
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testSwitchingTheLayerOffReleasesTheOverviewSlots() throws Exception {
        final List<WarmCountingLayer> created = Collections.synchronizedList(new ArrayList<>());
        final ProductImageLayer layer = warmCountingLayer(created);
        final Product product = createProduct("p", true);
        try {
            onEDT(() -> {
                layer.addProduct(product, null);
                layer.setSelectedSceneView(mockView(product.getBand("a")));
            });
            assertTrue(layer.awaitPendingImages(10000));
            assertTrue(created.get(0).hasOverviewSlot());

            onEDT(() -> layer.setEnabled(false));
            assertFalse("a layer that is off holds no overview", created.get(0).hasOverviewSlot());
        } finally {
            onEDT(() -> layer.removeProduct(product));
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testImageAboutToBeReplacedIsNotWarmedWhenSwitchedOn() throws Exception {
        final List<WarmCountingLayer> created = Collections.synchronizedList(new ArrayList<>());
        final ProductImageLayer layer = warmCountingLayer(created);
        final Product product = createProduct("p", true);
        try {
            onEDT(() -> {
                layer.addProduct(product, null);
                layer.setSelectedSceneView(mockView(product.getBand("a")));
            });
            assertTrue(layer.awaitPendingImages(10000));
            final WarmCountingLayer first = created.get(0);
            onEDT(() -> {
                layer.setEnabled(false);
                // another band while off: the image shown is replaced once the layer is on
                layer.setSelectedSceneView(mockView(product.getBand("b")));
            });
            final java.util.concurrent.CountDownLatch release = holdImageThread();
            try {
                onEDT(() -> layer.setEnabled(true));
                assertEquals("no warm-up of the image being replaced", 1, first.warmed);
                assertFalse(first.hasOverviewSlot());
                // nor in the frames drawn until its successor is there
                onEDT(() -> first.keepOverview(null));
                assertFalse(first.hasOverviewSlot());
            } finally {
                release.countDown();
            }
            assertTrue(layer.awaitPendingImages(10000));
            assertEquals(2, created.size());
            assertEquals(1, created.get(1).warmed);
            assertEquals(1, first.warmed);
        } finally {
            onEDT(() -> layer.removeProduct(product));
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testFailedReplacementGivesTheShownImageItsOverviewBack() throws Exception {
        final List<WarmCountingLayer> created = Collections.synchronizedList(new ArrayList<>());
        final java.util.concurrent.atomic.AtomicBoolean fail = new java.util.concurrent.atomic.AtomicBoolean();
        final ProductImageLayer layer = new ProductImageLayer();
        layer.setTiledLayerFactory((rasters, imageInfo, geometryCache) -> {
            if (fail.get()) {
                return null; // e.g. no valid geo-positions
            }
            final WarmCountingLayer tiled = new WarmCountingLayer();
            created.add(tiled);
            return tiled;
        });
        final Product product = createProduct("p", true);
        try {
            onEDT(() -> {
                layer.addProduct(product, null);
                layer.setSelectedSceneView(mockView(product.getBand("a")));
            });
            assertTrue(layer.awaitPendingImages(10000));
            final WarmCountingLayer first = created.get(0);
            fail.set(true);
            onEDT(() -> {
                layer.setEnabled(false);
                layer.setSelectedSceneView(mockView(product.getBand("b")));
                layer.setEnabled(true);
            });
            assertTrue(layer.awaitPendingImages(10000));
            assertEquals("no image replaced it", 1, created.size());
            assertSame(first, layer.getImage(product).tiledLayer);
            assertTrue("the shown image keeps an overview again", first.hasOverviewSlot());
            onEDT(() -> first.keepOverview(null));
            assertTrue(first.hasOverviewSlot());
        } finally {
            onEDT(() -> layer.removeProduct(product));
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testImageBeingReplacedIsNotWarmedWhenShownAgain() throws Exception {
        final List<WarmCountingLayer> created = Collections.synchronizedList(new ArrayList<>());
        final ProductImageLayer layer = warmCountingLayer(created);
        final Product product = createProduct("p", true);
        try {
            onEDT(() -> {
                layer.addProduct(product, null);
                layer.setSelectedSceneView(mockView(product.getBand("a")));
            });
            assertTrue(layer.awaitPendingImages(10000));
            final WarmCountingLayer first = created.get(0);
            final java.util.concurrent.CountDownLatch release = holdImageThread();
            try {
                onEDT(() -> {
                    // another band is being built while the product is hidden and shown again
                    layer.setSelectedSceneView(mockView(product.getBand("b")));
                    layer.setProductVisible(product, false);
                    layer.setProductVisible(product, true);
                    // and while the whole layer is switched off and on
                    layer.setEnabled(false);
                    layer.setEnabled(true);
                });
                assertEquals("the image being replaced warms nothing", 1, first.warmed);
                assertFalse(first.hasOverviewSlot());
            } finally {
                release.countDown();
            }
            assertTrue(layer.awaitPendingImages(10000));
            assertEquals(2, created.size());
            assertEquals(1, created.get(1).warmed);
        } finally {
            onEDT(() -> layer.removeProduct(product));
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testDataSettingsOfAShownRasterRebuildTheImage() throws Exception {
        final List<StubTiledLayer> created = Collections.synchronizedList(new ArrayList<>());
        final ProductImageLayer layer = stubbedLayer(created, new ArrayList<>());
        layer.setWarmOverviews(false);
        final Product product = createProduct("p", true);
        final Band band = product.getBand("a");
        try {
            onEDT(() -> {
                layer.addProduct(product, null);
                layer.setSelectedSceneView(mockView(band));
            });
            assertTrue(layer.awaitPendingImages(10000));
            assertEquals(1, created.size());

            // a band not shown changes nothing
            product.getBand("b").setNoDataValueUsed(true);
            Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 3);
            assertTrue(layer.awaitPendingImages(10000));
            assertEquals(1, created.size());

            // several edits of the shown band in a row: one new image
            band.setNoDataValue(-1);
            band.setNoDataValueUsed(true);
            band.setValidPixelExpression("a > 0");
            band.setScalingFactor(2.0);
            Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 3);
            assertTrue(layer.awaitPendingImages(10000));
            assertEquals("rebuilt once", 2, created.size());
            assertSame(created.get(1), layer.getImage(product).tiledLayer);
            assertSame(band, layer.getImage(product).rasters[0]);

            // a new geo-coding
            band.setGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 50, 20.0, 40.0, 0.01, 0.01, 0.0, 0.0));
            Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 3);
            assertTrue(layer.awaitPendingImages(10000));
            assertEquals(3, created.size());
        } finally {
            onEDT(() -> layer.removeProduct(product));
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testShownViewSelectedAgainWhileItsReplacementIsBuiltTakesItsOverviewBack() throws Exception {
        final List<WarmCountingLayer> created = Collections.synchronizedList(new ArrayList<>());
        final ProductImageLayer layer = warmCountingLayer(created);
        final Product product = createProduct("p", true);
        final ProductSceneView viewA = mockView(product.getBand("a"));
        try {
            onEDT(() -> {
                layer.addProduct(product, null);
                layer.setSelectedSceneView(viewA);
            });
            assertTrue(layer.awaitPendingImages(10000));
            final WarmCountingLayer first = created.get(0);
            final java.util.concurrent.CountDownLatch release = holdImageThread();
            try {
                onEDT(() -> {
                    // another view's image is being built while the product is hidden and shown again: the shown
                    // image gives up its overview for its successor
                    layer.setSelectedSceneView(mockView(product.getBand("b")));
                    layer.setProductVisible(product, false);
                    layer.setProductVisible(product, true);
                });
                assertFalse(first.hasOverviewSlot());
                // the shown view is selected again before the other image is built: it stays, and is the latest again
                onEDT(() -> layer.setSelectedSceneView(viewA));
                assertTrue("the shown image takes its overview back", first.hasOverviewSlot());
            } finally {
                release.countDown();
            }
            assertTrue(layer.awaitPendingImages(10000));
            assertSame(first, layer.getImage(product).tiledLayer);
        } finally {
            onEDT(() -> layer.removeProduct(product));
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testDataSettingChangedWhileTheImageIsBuiltRebuildsItAfterwards() throws Exception {
        final List<StubTiledLayer> created = Collections.synchronizedList(new ArrayList<>());
        final ProductImageLayer layer = stubbedLayer(created, new ArrayList<>());
        layer.setWarmOverviews(false);
        final Product product = createProduct("p", true);
        final Band a = product.getBand("a");
        final Band b = product.getBand("b");
        try {
            // no image installed yet: the first one is being built
            java.util.concurrent.CountDownLatch release = holdImageThread();
            try {
                onEDT(() -> {
                    layer.addProduct(product, null);
                    layer.setSelectedSceneView(mockView(a));
                });
                a.setNoDataValueUsed(true);
                Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 2);
            } finally {
                release.countDown();
            }
            assertTrue(layer.awaitPendingImages(10000));
            Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 3);
            assertTrue(layer.awaitPendingImages(10000));
            assertEquals("built again after the first was installed", 2, created.size());

            // an image of another band is being built while the one shown stays
            release = holdImageThread();
            try {
                onEDT(() -> layer.setSelectedSceneView(mockView(b)));
                b.setScalingFactor(3.0);
                Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 2);
            } finally {
                release.countDown();
            }
            assertTrue(layer.awaitPendingImages(10000));
            Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 3);
            assertTrue(layer.awaitPendingImages(10000));
            assertEquals("the new band's image built again", 4, created.size());
            assertSame(b, layer.getImage(product).rasters[0]);
        } finally {
            onEDT(() -> layer.removeProduct(product));
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testReferencedRastersAndWrittenDataRebuildTheImage() throws Exception {
        final List<StubTiledLayer> created = Collections.synchronizedList(new ArrayList<>());
        final ProductImageLayer layer = stubbedLayer(created, new ArrayList<>());
        layer.setWarmOverviews(false);
        final Product product = createProduct("p", true);
        final Band source = product.addBand("r", ProductData.TYPE_FLOAT32);
        final Band flags = product.addBand("f", ProductData.TYPE_FLOAT32);
        final VirtualBand shown = new VirtualBand("v", ProductData.TYPE_FLOAT32, 100, 50, "r * 2");
        shown.setImageInfo(new ImageInfo(new ColorPaletteDef(0, 100)));
        shown.setValidPixelExpression("f > 0");
        product.addBand(shown);
        try {
            onEDT(() -> {
                layer.addProduct(product, null);
                layer.setSelectedSceneView(mockView(shown));
            });
            assertTrue(layer.awaitPendingImages(10000));
            assertEquals(1, created.size());

            // the scaling of the band the virtual band reads
            source.setScalingFactor(2.0);
            Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 3);
            assertTrue(layer.awaitPendingImages(10000));
            assertEquals("a referenced band's setting", 2, created.size());

            // the band of the valid-pixel expression
            flags.setNoDataValueUsed(true);
            Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 3);
            assertTrue(layer.awaitPendingImages(10000));
            assertEquals("a band of the valid-pixel expression", 3, created.size());

            // samples written into a referenced band
            source.fireProductNodeDataChanged();
            Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 3);
            assertTrue(layer.awaitPendingImages(10000));
            assertEquals("written samples", 4, created.size());

            // a new source image of a referenced band
            source.setSourceImage(new java.awt.image.BufferedImage(100, 50, java.awt.image.BufferedImage.TYPE_BYTE_GRAY));
            Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 3);
            assertTrue(layer.awaitPendingImages(10000));
            assertEquals("a new source image", 5, created.size());

            // a band loaded (its data read) changes no pixel
            source.setRasterData(source.createCompatibleRasterData());
            Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 3);
            assertTrue(layer.awaitPendingImages(10000));
            assertEquals("loading is not an edit", 5, created.size());
        } finally {
            onEDT(() -> layer.removeProduct(product));
        }
    }
}
