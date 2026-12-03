package org.esa.snap.worldwind;

import com.bc.ceres.annotation.STTM;
import gov.nasa.worldwind.Model;
import gov.nasa.worldwind.View;
import gov.nasa.worldwind.awt.WorldWindowGLCanvas;
import gov.nasa.worldwind.geom.Position;
import gov.nasa.worldwind.layers.LayerList;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.worldwind.layers.DefaultProductLayer;
import org.junit.Test;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class WWBaseToolViewTest {

    /**
     * The selection logic of a view on a mocked canvas, recording where it would move the camera. Not a real view:
     * constructing a {@code WWBaseToolView} (a {@code ToolTopComponent}) starts NetBeans' window and module systems
     * in the test JVM, whose start-up can end the forked test VM.
     */
    private static class TestView {
        final WorldWindowGLCanvas wwd = mock(WorldWindowGLCanvas.class);
        final List<Product> centredOn = new ArrayList<>();
        final GlobeSelection selection;

        TestView(final LayerList layers) {
            final Model model = mock(Model.class);
            final View view = mock(View.class);
            when(wwd.getModel()).thenReturn(model);
            when(model.getLayers()).thenReturn(layers);
            when(wwd.getView()).thenReturn(view);
            when(view.getEyePosition()).thenReturn(Position.fromDegrees(10, 20, 1e6));
            selection = new GlobeSelection(() -> wwd, () -> true, centredOn::add, raster -> { });
        }

        void setSelectedProduct(final Product product, final boolean centre) {
            selection.setSelectedProduct(product, centre);
        }

        void setSelectedProduct(final Product product) {
            // as WWBaseToolView.setSelectedProduct(Product): selected elsewhere in SNAP
            selection.setSelectedProduct(product, true);
        }

        void setSelectedRaster(final RasterDataNode raster) {
            selection.setSelectedRaster(raster);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testGlobeClickSelectionKeepsTheCamera() throws Exception {
        final LayerList layers = new LayerList();
        final DefaultProductLayer productLayer = new DefaultProductLayer();
        layers.add(productLayer);
        final Product a = new Product("a", "T", 10, 10);
        final Product b = new Product("b", "T", 10, 10);
        final TestView[] view = new TestView[1];
        SwingUtilities.invokeAndWait(() -> view[0] = new TestView(layers));

        // picked on the globe: selected and highlighted, the camera stays
        SwingUtilities.invokeAndWait(() -> view[0].setSelectedProduct(a, false));
        assertSame(a, productLayer.getSelectedProduct());
        assertEquals(List.of(), view[0].centredOn);

        // selected elsewhere in SNAP: the camera moves over the product, as before
        SwingUtilities.invokeAndWait(() -> view[0].setSelectedProduct(b));
        assertSame(b, productLayer.getSelectedProduct());
        assertEquals(List.of(b), view[0].centredOn);
    }

    /**
     * Records the selected raster; or fails, as a layer with a defect would.
     */
    private static class RasterLayer extends DefaultProductLayer {
        final boolean fails;
        final List<RasterDataNode> selected = new ArrayList<>();

        RasterLayer(final boolean fails) {
            this.fails = fails;
        }

        @Override
        public void setSelectedRaster(final RasterDataNode raster) {
            if (fails) {
                throw new IllegalStateException("test");
            }
            selected.add(raster);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testFailingLayerDoesNotKeepOthersFromTheSelectedRaster() throws Exception {
        final LayerList layers = new LayerList();
        final RasterLayer failing = new RasterLayer(true);
        final RasterLayer following = new RasterLayer(false);
        layers.add(failing);
        layers.add(following);
        final Product product = new Product("a", "T", 10, 10);
        final RasterDataNode band = product.addBand("b", ProductData.TYPE_FLOAT32);
        final TestView[] view = new TestView[1];
        SwingUtilities.invokeAndWait(() -> view[0] = new TestView(layers));

        SwingUtilities.invokeAndWait(() -> view[0].setSelectedRaster(band));

        assertEquals(List.of(band), following.selected);
    }

    @Test
    @STTM("SNAP-4380")
    public void testSelectionAccessorsCannotBeOverridden() throws Exception {
        // GlobeSelection reads the layers and the selected product itself: an override would not be seen
        assertTrue(java.lang.reflect.Modifier.isFinal(
                WWBaseToolView.class.getDeclaredMethod("getWWLayers").getModifiers()));
        assertTrue(java.lang.reflect.Modifier.isFinal(
                WWBaseToolView.class.getDeclaredMethod("getSelectedProduct").getModifiers()));
    }

    @Test
    @STTM("SNAP-4380")
    public void testSameSelectionWithAnUnmovedCameraIsNotAppliedAgain() throws Exception {
        final LayerList layers = new LayerList();
        final List<Product> selectedInLayer = new ArrayList<>();
        final DefaultProductLayer productLayer = new DefaultProductLayer() {
            @Override
            public void setSelectedProduct(final Product product) {
                selectedInLayer.add(product);
                super.setSelectedProduct(product);
            }
        };
        layers.add(productLayer);
        final Product a = new Product("a", "T", 10, 10);
        final TestView[] view = new TestView[1];
        SwingUtilities.invokeAndWait(() -> view[0] = new TestView(layers));

        SwingUtilities.invokeAndWait(() -> view[0].setSelectedProduct(a));
        assertEquals(List.of(a), selectedInLayer);
        assertEquals(List.of(a), view[0].centredOn);

        // selected again, the camera where the selection left it: nothing to do
        SwingUtilities.invokeAndWait(() -> view[0].setSelectedProduct(a));
        assertEquals(List.of(a), selectedInLayer);
        assertEquals(List.of(a), view[0].centredOn);

        // the user moved the camera: selecting it again brings the camera back
        when(view[0].wwd.getView().getEyePosition()).thenReturn(Position.fromDegrees(-30, 50, 1e6));
        SwingUtilities.invokeAndWait(() -> view[0].setSelectedProduct(a));
        assertEquals(List.of(a, a), selectedInLayer);
        assertEquals(List.of(a, a), view[0].centredOn);
    }

    @Test
    @STTM("SNAP-4380")
    public void testProductCentreUsesTheBandThatMapsBothWays() throws Exception {
        // a multi-size product without scene geo-coding: the first band's geo-coding only maps pixels to positions
        // (not of the scene size, or setting it would make it the scene geo-coding)
        final Product product = new Product("multi", "T", 10, 10);
        final org.esa.snap.core.datamodel.Band forwardOnly =
                new org.esa.snap.core.datamodel.Band("swath", ProductData.TYPE_FLOAT32, 8, 8);
        product.addBand(forwardOnly);
        final org.esa.snap.core.datamodel.GeoCoding forward = mock(org.esa.snap.core.datamodel.GeoCoding.class);
        when(forward.canGetGeoPos()).thenReturn(true);
        when(forward.getGeoPos(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(new org.esa.snap.core.datamodel.GeoPos(0, 0));
        forwardOnly.setGeoCoding(forward);
        final org.esa.snap.core.datamodel.Band mapped =
                new org.esa.snap.core.datamodel.Band("mapped", ProductData.TYPE_FLOAT32, 5, 5);
        product.addBand(mapped);
        mapped.setGeoCoding(new org.esa.snap.core.datamodel.CrsGeoCoding(
                org.geotools.referencing.crs.DefaultGeographicCRS.WGS84, 5, 5, 10.0, 46.0, 0.2, 0.2, 0.0, 0.0));

        final org.esa.snap.core.datamodel.GeoPos centre = WWBaseToolView.productCentre(product);
        org.junit.Assert.assertNotNull(centre);
        assertEquals(45.5, centre.lat, 1e-9);
        assertEquals(10.5, centre.lon, 1e-9);
        org.junit.Assert.assertNull(WWBaseToolView.productCentre(new Product("plain", "T", 4, 4)));
    }
}
