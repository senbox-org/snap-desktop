package org.esa.snap.worldwind;

import com.bc.ceres.annotation.STTM;
import gov.nasa.worldwind.avlist.AVKey;
import gov.nasa.worldwind.geom.Position;
import gov.nasa.worldwind.render.PointPlacemark;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.Placemark;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductManager;
import org.esa.snap.worldwind.layers.DefaultProductLayer;
import org.esa.snap.worldwind.layers.ProductImageLayer;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.junit.Test;
import org.openide.util.HelpCtx;

import javax.swing.SwingUtilities;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

public class WWAnalysisToolViewTest {

    private static String resource(final String path) throws Exception {
        try (InputStream in = WWAnalysisToolView.class.getResourceAsStream(path)) {
            assertNotNull(path, in);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testWindowAndActionIdsArePinned() throws Exception {
        // ShowInWorldWindAction finds the view and its open action by these ids
        assertEquals("WWAnalysisToolView", WWAnalysisToolView.PREFERRED_ID);
        assertEquals("org.esa.snap.worldwind.WWAnalysisToolView", WWAnalysisToolView.OPEN_ACTION_ID);
        // as registered by the annotations
        // this module's own layer, by path: other modules on the test class path have one too
        final java.nio.file.Path classes = java.nio.file.Paths.get(
                WWAnalysisToolView.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        final String layer = new String(java.nio.file.Files.readAllBytes(
                classes.resolve("META-INF").resolve("generated-layer.xml")), StandardCharsets.UTF_8);
        assertTrue(layer.contains("<tc-id id=\"" + WWAnalysisToolView.PREFERRED_ID + "\"/>"));
        final String action = "<file name=\"" + WWAnalysisToolView.OPEN_ACTION_ID.replace('.', '-') + ".instance\">";
        final int actionAt = layer.indexOf(action);
        assertTrue("open action registered under its id", actionAt >= 0);
        final int end = layer.indexOf("</file>", actionAt);
        assertTrue(layer.substring(actionAt, end).contains(
                "<attr name=\"preferredID\" stringvalue=\"" + WWAnalysisToolView.PREFERRED_ID + "\"/>"));
    }

    @Test
    @STTM("SNAP-4380")
    public void testHelpIsTheWorldWindPage() throws Exception {
        final WWAnalysisToolView view = mock(WWAnalysisToolView.class, CALLS_REAL_METHODS);
        final HelpCtx help = view.getHelpCtx();
        assertEquals(WWAnalysisToolView.HELP_ID, help.getHelpID());
        assertTrue("a help id of this module",
                   resource("/org/esa/snap/worldwind/docs/map.jhm").contains("target=\"" + help.getHelpID() + "\""));
    }

    @Test
    @STTM("SNAP-4380")
    public void testClicksWhileMeasuringSelectNothing() {
        final Placemark pin = mock(Placemark.class);
        final PointPlacemark picked = new PointPlacemark(Position.fromDegrees(46, 10));
        picked.setValue(AVKey.CONTEXT, pin);
        final List<Object> selected = new ArrayList<>();

        WWAnalysisToolView.onLeftClick(picked, false, selected::add, selected::add);
        assertEquals(List.of(pin), selected);

        // while measuring, a click on a pin or an outline is a measure point
        selected.clear();
        WWAnalysisToolView.onLeftClick(picked, true, selected::add, selected::add);
        assertEquals(List.of(), selected);
    }

    @Test
    @STTM("SNAP-4380")
    public void testHiddenProductStaysHiddenWhileItsOutlineIsComputed() throws Exception {
        final ProductManager productManager = new ProductManager();
        final ProductVisibility visibility = new ProductVisibility(productManager);
        final DefaultProductLayer productLayer = new DefaultProductLayer();
        final ProductImageLayer imageLayer = new ProductImageLayer();
        imageLayer.linkTo(productLayer);
        final Product product = new Product("p", "T", 10, 10);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 10, 10, 10.0, 46.0, 0.1, 0.1,
                                                   0.0, 0.0));
        productManager.addProduct(product);
        visibility.setVisible(List.of(product), false);

        final boolean[] imageShownBeforeOutline = new boolean[1];
        SwingUtilities.invokeAndWait(() -> {
            WWAnalysisToolView.followHiddenProducts(visibility, productLayer, imageLayer);
            // as the view adds a product: the outline is computed in the background and installed later on the EDT
            productLayer.addProduct(product, null);
            imageLayer.addProduct(product, null);
            WWAnalysisToolView.applyHiddenProducts(visibility, productLayer, imageLayer);
            imageShownBeforeOutline[0] = imageLayer.isProductVisible(product);
        });
        assertFalse("no full-resolution image before the outline", imageShownBeforeOutline[0]);

        // the outline arrives: the change listener hides it as well
        final long deadline = System.currentTimeMillis() + 10_000;
        final String[] names = new String[0];
        String[] installed = names;
        while (installed.length == 0 && System.currentTimeMillis() < deadline) {
            final String[][] holder = new String[1][];
            SwingUtilities.invokeAndWait(() -> holder[0] = productLayer.getProductNames());
            installed = holder[0];
            if (installed.length == 0) {
                Thread.sleep(20);
            }
        }
        assertEquals(1, installed.length);
        final String name = installed[0];
        final boolean[] shown = new boolean[2];
        SwingUtilities.invokeAndWait(() -> {
            shown[0] = productLayer.isProductVisible(name);
            shown[1] = imageLayer.isProductVisible(product);
        });
        assertFalse("outline hidden once installed", shown[0]);
        assertFalse(shown[1]);
    }

    @Test
    @STTM("SNAP-4380")
    public void testTourFallsBackToFirstOpenProduct() throws Exception {
        final Product plain = new Product("plain", "T", 10, 10);
        plain.addBand("b", org.esa.snap.core.datamodel.ProductData.TYPE_FLOAT32);
        final Product alps = geoCodedProduct("alps", 10.0, 46.0);
        final Product andes = geoCodedProduct("andes", -70.0, -33.0);

        org.junit.Assert.assertNull(WWAnalysisToolView.tourBoundary(null, null, null));
        org.junit.Assert.assertNull("nothing with a boundary",
                                    WWAnalysisToolView.tourBoundary(null, plain, new Product[]{plain}));
        // no selection (this view is the active window): the first open product with a boundary
        assertEquals(-70.0, firstLon(WWAnalysisToolView.tourBoundary(null, null, new Product[]{plain, andes, alps})), 0.2);
        // the selected product comes before the open ones
        assertEquals(10.0, firstLon(WWAnalysisToolView.tourBoundary(null, alps, new Product[]{andes, alps})), 0.2);
        // the selected image view's product comes first
        final org.esa.snap.ui.product.ProductSceneView view = mock(org.esa.snap.ui.product.ProductSceneView.class);
        org.mockito.Mockito.when(view.getRaster()).thenReturn(andes.getBandAt(0));
        assertEquals(-70.0, firstLon(WWAnalysisToolView.tourBoundary(view, alps, new Product[]{alps})), 0.2);
    }

    private static Product geoCodedProduct(final String name, final double west, final double north) throws Exception {
        final Product product = new Product(name, "T", 10, 10);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 10, 10, west, north, 0.1, 0.1,
                                                   0.0, 0.0));
        product.addBand("b", org.esa.snap.core.datamodel.ProductData.TYPE_FLOAT32);
        return product;
    }

    private static double firstLon(final org.esa.snap.core.datamodel.GeoPos[] boundary) {
        for (org.esa.snap.core.datamodel.GeoPos pos : boundary) {
            if (pos != null && pos.isValid()) {
                return pos.lon;
            }
        }
        return Double.NaN;
    }

    @Test
    @STTM("SNAP-4380")
    public void testFlyToNeedsAViewOrAGeoCodedBand() throws Exception {
        assertFalse(WWAnalysisToolView.canFlyTo(null, null));
        final Product plain = new Product("plain", "T", 10, 10);
        plain.addBand("b", org.esa.snap.core.datamodel.ProductData.TYPE_FLOAT32);
        assertFalse("nowhere to fly to", WWAnalysisToolView.canFlyTo(null, plain));
        final Product geoCoded = new Product("p", "T", 10, 10);
        geoCoded.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 10, 10, 10.0, 46.0, 0.1, 0.1,
                                                    0.0, 0.0));
        geoCoded.addBand("b", org.esa.snap.core.datamodel.ProductData.TYPE_FLOAT32);
        assertTrue(WWAnalysisToolView.canFlyTo(null, geoCoded));
        final org.esa.snap.ui.product.ProductSceneView geoCodedView = mock(org.esa.snap.ui.product.ProductSceneView.class);
        org.mockito.Mockito.when(geoCodedView.getRaster()).thenReturn(geoCoded.getBandAt(0));
        assertTrue(WWAnalysisToolView.canFlyTo(geoCodedView, plain));
    }

    @Test
    @STTM("SNAP-4380")
    public void testFlyToIsOffForAViewWithoutGeoCoding() throws Exception {
        final Product plain = new Product("plain", "T", 10, 10);
        plain.addBand("b", org.esa.snap.core.datamodel.ProductData.TYPE_FLOAT32);
        final org.esa.snap.ui.product.ProductSceneView view = mock(org.esa.snap.ui.product.ProductSceneView.class);
        org.mockito.Mockito.when(view.getRaster()).thenReturn(plain.getBandAt(0));
        // the view shows nothing on the globe, and its product has nowhere to fly to either
        assertFalse(WWAnalysisToolView.canFlyTo(view, plain));
        assertFalse(WWAnalysisToolView.canFlyTo(mock(org.esa.snap.ui.product.ProductSceneView.class), null));
        // a geo-coded product selected beside it: Fly to goes there
        final Product geoCoded = new Product("p", "T", 10, 10);
        geoCoded.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 10, 10, 10.0, 46.0, 0.1, 0.1,
                                                    0.0, 0.0));
        geoCoded.addBand("b", org.esa.snap.core.datamodel.ProductData.TYPE_FLOAT32);
        assertTrue(WWAnalysisToolView.canFlyTo(view, geoCoded));
    }

    @Test
    @STTM("SNAP-4380")
    public void testBrokenGeoCodingGivesNoBoundary() throws Exception {
        final Product product = new Product("p", "T", 10, 10);
        final org.esa.snap.core.datamodel.Band band =
                product.addBand("b", org.esa.snap.core.datamodel.ProductData.TYPE_FLOAT32);
        final org.esa.snap.core.datamodel.GeoCoding broken = mock(org.esa.snap.core.datamodel.GeoCoding.class);
        org.mockito.Mockito.when(broken.canGetGeoPos()).thenReturn(true);
        org.mockito.Mockito.when(broken.canGetPixelPos()).thenReturn(true);
        org.mockito.Mockito.when(broken.getGeoPos(org.mockito.ArgumentMatchers.any(),
                                                  org.mockito.ArgumentMatchers.any()))
                .thenThrow(new IllegalStateException("broken"));
        band.setGeoCoding(broken);
        // no exception out of the Fly to button
        org.junit.Assert.assertNull(WWAnalysisToolView.boundaryOf(product));
    }

    @Test
    @STTM("SNAP-4380")
    public void testFlyToUsesTheBandTheTerrainNoticeUses() throws Exception {
        // a multi-size product: no scene geo-coding, the first band without one
        final Product product = new Product("multi", "T", 10, 10);
        product.addBand(new org.esa.snap.core.datamodel.Band("plain", org.esa.snap.core.datamodel.ProductData.TYPE_FLOAT32,
                                                             10, 10));
        final org.esa.snap.core.datamodel.Band mapped = new org.esa.snap.core.datamodel.Band(
                "mapped", org.esa.snap.core.datamodel.ProductData.TYPE_FLOAT32, 5, 5);
        product.addBand(mapped);
        mapped.setGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 5, 5, 10.0, 46.0, 0.2, 0.2, 0.0, 0.0));

        assertTrue(WWAnalysisToolView.canFlyTo(null, product));
        final org.esa.snap.core.datamodel.GeoPos[] boundary = WWAnalysisToolView.boundaryOf(product);
        assertNotNull(boundary);
        for (org.esa.snap.core.datamodel.GeoPos pos : boundary) {
            assertTrue(pos.toString(), pos.lon >= 10.0 - 1e-9 && pos.lon <= 11.0 + 1e-9);
        }
        assertEquals(org.esa.snap.worldwind.model.TerrainGeometry.geoCoding(product), mapped.getGeoCoding());
    }

    /**
     * A geo-coding with positions inside the raster only: a full-disk geostationary scene, whose edges are space.
     */
    private static org.esa.snap.core.datamodel.GeoCoding fullDisk(final int size, final boolean inverse) {
        final org.esa.snap.core.datamodel.GeoCoding gc = mock(org.esa.snap.core.datamodel.GeoCoding.class);
        org.mockito.Mockito.when(gc.canGetGeoPos()).thenReturn(true);
        org.mockito.Mockito.when(gc.canGetPixelPos()).thenReturn(inverse);
        org.mockito.Mockito.when(gc.getGeoPos(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> {
                    final org.esa.snap.core.datamodel.PixelPos pixel = invocation.getArgument(0);
                    final double r = Math.hypot(pixel.x - size / 2.0, pixel.y - size / 2.0);
                    if (r > size / 2.0 - 2) {
                        return new org.esa.snap.core.datamodel.GeoPos(Double.NaN, Double.NaN);
                    }
                    return new org.esa.snap.core.datamodel.GeoPos(-(pixel.y - size / 2.0) / size * 140,
                                                                  (pixel.x - size / 2.0) / size * 140);
                });
        return gc;
    }

    @Test
    @STTM("SNAP-4380")
    public void testFlyToIsOffWhenTheProductHasNoBoundary() throws Exception {
        // no edge pixel has a position: Fly to would do nothing, so it is not offered
        final Product disk = new Product("disk", "T", 100, 100);
        disk.addBand("b", org.esa.snap.core.datamodel.ProductData.TYPE_FLOAT32).setGeoCoding(fullDisk(100, true));
        org.junit.Assert.assertNull(WWAnalysisToolView.boundaryOf(disk));
        assertFalse(WWAnalysisToolView.canFlyTo(null, disk));
    }

    @Test
    @STTM("SNAP-4380")
    public void testFlyToWorksWithAForwardOnlyGeoCoding() throws Exception {
        // pixel to position only (e.g. some swath readers): enough for a boundary, as for the product's centre
        final Product product = new Product("forward", "T", 100, 100);
        final org.esa.snap.core.datamodel.GeoCoding forward = mock(org.esa.snap.core.datamodel.GeoCoding.class);
        org.mockito.Mockito.when(forward.canGetGeoPos()).thenReturn(true);
        org.mockito.Mockito.when(forward.canGetPixelPos()).thenReturn(false);
        org.mockito.Mockito.when(forward.getGeoPos(org.mockito.ArgumentMatchers.any(),
                                                   org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> {
                    final org.esa.snap.core.datamodel.PixelPos pixel = invocation.getArgument(0);
                    return new org.esa.snap.core.datamodel.GeoPos(46 - pixel.y * 0.01, 10 + pixel.x * 0.01);
                });
        product.addBand("b", org.esa.snap.core.datamodel.ProductData.TYPE_FLOAT32).setGeoCoding(forward);

        assertNotNull(WWBaseToolView.productCentre(product));
        assertTrue(WWAnalysisToolView.canFlyTo(null, product));
        final org.esa.snap.core.datamodel.GeoPos[] boundary = WWAnalysisToolView.boundaryOf(product);
        assertNotNull(boundary);
        for (org.esa.snap.core.datamodel.GeoPos pos : boundary) {
            assertTrue(pos.toString(), pos.lon >= 10.0 - 1e-9 && pos.lon <= 11.0 + 1e-9);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testProductCentreSurvivesAFailingGeoCoding() throws Exception {
        final Product product = new Product("p", "T", 10, 10);
        final org.esa.snap.core.datamodel.GeoCoding broken = mock(org.esa.snap.core.datamodel.GeoCoding.class);
        org.mockito.Mockito.when(broken.canGetGeoPos()).thenReturn(true);
        org.mockito.Mockito.when(broken.canGetPixelPos()).thenReturn(true);
        org.mockito.Mockito.when(broken.getGeoPos(org.mockito.ArgumentMatchers.any(),
                                                  org.mockito.ArgumentMatchers.any()))
                .thenThrow(new IllegalStateException("broken"));
        product.addBand("b", org.esa.snap.core.datamodel.ProductData.TYPE_FLOAT32).setGeoCoding(broken);
        // asked by the product selection listener (gotoProduct): no exception out of it
        org.junit.Assert.assertNull(WWBaseToolView.productCentre(product));
    }
}
