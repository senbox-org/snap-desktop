package org.esa.snap.worldwind;

import com.bc.ceres.annotation.STTM;
import gov.nasa.worldwind.Model;
import gov.nasa.worldwind.WorldWindow;
import gov.nasa.worldwind.avlist.AVKey;
import gov.nasa.worldwind.layers.Layer;
import gov.nasa.worldwind.layers.LayerList;
import gov.nasa.worldwind.layers.RenderableLayer;
import gov.nasa.worldwind.layers.ScalebarLayer;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductManager;
import org.esa.snap.worldwind.layers.DefaultProductLayer;
import org.esa.snap.worldwind.layers.NaturalEarthLayers;
import org.esa.snap.worldwind.layers.ProductImageLayer;
import org.junit.Before;
import org.junit.Test;

import javax.swing.JCheckBox;
import javax.swing.SwingUtilities;
import java.time.LocalDate;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class LayersPopupTest {

    private LayerList layers;
    private WorldWindow wwd;
    private ProductManager productManager;
    private ProductVisibility visibility;
    private DefaultProductLayer productLayer;
    private ProductImageLayer imageLayer;
    private ExternalDataPanel externalData;

    @Before
    public void setUp() {
        layers = new LayerList();
        wwd = mock(WorldWindow.class);
        final Model model = mock(Model.class);
        when(wwd.getModel()).thenReturn(model);
        when(model.getLayers()).thenReturn(layers);
        // reference numbers, as the product names in the list carry them
        productManager = new ProductManager();
        visibility = new ProductVisibility(productManager);
        productLayer = new DefaultProductLayer();
        imageLayer = new ProductImageLayer();
        imageLayer.linkTo(productLayer);
        externalData = new ExternalDataPanel(wwd);
    }

    // wave mode products get their outline at once, from metadata
    private Product addWaveProduct(final String name) throws Exception {
        final Product product = new Product(name, "ASA_WVW_2P", 10, 10);
        productManager.addProduct(product);
        SwingUtilities.invokeAndWait(() -> productLayer.addProduct(product, null));
        return product;
    }

    private LayersPopup createPopup() throws Exception {
        final LayersPopup[] popup = new LayersPopup[1];
        SwingUtilities.invokeAndWait(() -> {
            popup[0] = new LayersPopup(wwd, productLayer, imageLayer, visibility, externalData);
            // shown, as the toolbar button shows it
            popup[0].opened();
        });
        return popup[0];
    }

    private static Layer namedLayer(final String name) {
        final RenderableLayer layer = new RenderableLayer();
        layer.setName(name);
        return layer;
    }

    @Test
    @STTM("SNAP-4380")
    public void testGroupsLayers() throws Exception {
        final Layer wms = LayerConfiguration.createLayers(LocalDate.of(2026, 1, 1)).getLayerByName("Bing Imagery");
        assertNotNull(wms);
        layers.add(namedLayer("Stars"));
        layers.add(wms);
        layers.add(productLayer);
        final Product p1 = addWaveProduct("p1");
        final Product p2 = addWaveProduct("p2");
        final ScalebarLayer scalebar = new ScalebarLayer();
        LayerConfiguration.markOverlay(scalebar);
        layers.add(scalebar);
        layers.add(namedLayer(NaturalEarthLayers.BORDERS_NAME));
        final Layer kml = namedLayer("sites.kml");
        SwingUtilities.invokeAndWait(() -> externalData.addLayer(kml));

        final LayersPopup popup = createPopup();

        assertEquals(List.of(LayersPopup.BASE_MAPS, LayersPopup.OVERLAYS, LayersPopup.PRODUCTS,
                             LayersPopup.EXTERNAL_DATA, LayersPopup.REFERENCE), popup.getGroupNames());
        assertEquals(List.of("Bing Imagery"), popup.getRowNames(LayersPopup.BASE_MAPS));
        assertEquals(List.of(scalebar.getName()), popup.getRowNames(LayersPopup.OVERLAYS));
        assertEquals(List.of(p1.getProductRefString() + "p1", p2.getProductRefString() + "p2"),
                     popup.getRowNames(LayersPopup.PRODUCTS));
        assertEquals(List.of("sites.kml"), popup.getRowNames(LayersPopup.EXTERNAL_DATA));
        assertEquals(List.of(NaturalEarthLayers.BORDERS_NAME), popup.getRowNames(LayersPopup.REFERENCE));
        assertNotNull("the products have an opacity slider", popup.getProductOpacitySlider());

        // a layer row switches its layer on and off
        final JCheckBox bing = popup.getCheckBox(LayersPopup.BASE_MAPS, "Bing Imagery");
        final boolean enabled = wms.isEnabled();
        assertEquals(enabled, bing.isSelected());
        SwingUtilities.invokeAndWait(bing::doClick);
        assertEquals(!enabled, wms.isEnabled());

        // the products opacity slider sets the opacity of the product layer
        SwingUtilities.invokeAndWait(() -> popup.getProductOpacitySlider().setValue(40));
        assertEquals(0.4, productLayer.getOpacity(), 1e-9);
    }

    @Test
    @STTM("SNAP-4380")
    public void testProductCheckBoxDrivesVisibility() throws Exception {
        layers.add(productLayer);
        final Product p1 = addWaveProduct("p1");
        final Product p2 = addWaveProduct("p2");
        final LayersPopup popup = createPopup();

        final JCheckBox box1 = popup.getCheckBox(LayersPopup.PRODUCTS, p1.getProductRefString() + "p1");
        assertTrue(box1.isSelected());
        SwingUtilities.invokeAndWait(box1::doClick);
        assertFalse(visibility.isVisible(p1));
        assertTrue("only that product", visibility.isVisible(p2));

        // the check boxes follow changes made elsewhere (the Product Explorer) when the list is rebuilt
        visibility.setVisible(List.of(p2), false);
        SwingUtilities.invokeAndWait(popup::rebuild);
        assertFalse(popup.getCheckBox(LayersPopup.PRODUCTS, p1.getProductRefString() + "p1").isSelected());
        assertFalse(popup.getCheckBox(LayersPopup.PRODUCTS, p2.getProductRefString() + "p2").isSelected());
    }

    @Test
    @STTM("SNAP-4380")
    public void testImageOnlyProductListed() throws Exception {
        layers.add(productLayer);
        layers.add(imageLayer);
        visibility.addListener((product, visible) ->
                                       WWAnalysisToolView.applyVisibility(productLayer, imageLayer, product, visible));
        final Product outlined = addWaveProduct("outlined");
        // drawn by a layer of its own (as S-1 OCN), so not in the product layer, but it may have an image
        final Product ocn = new Product("ocn", "OCN", 10, 10);
        productManager.addProduct(ocn);
        SwingUtilities.invokeAndWait(() -> {
            imageLayer.addProduct(outlined, null);
            imageLayer.addProduct(ocn, null);
        });

        final LayersPopup popup = createPopup();
        final String outlinedName = outlined.getProductRefString() + "outlined";
        final String ocnName = ocn.getProductRefString() + "ocn";
        assertEquals(List.of(outlinedName, ocnName), popup.getRowNames(LayersPopup.PRODUCTS));
        assertTrue(popup.getCheckBox(LayersPopup.PRODUCTS, ocnName).isSelected());

        SwingUtilities.invokeAndWait(() -> popup.getCheckBox(LayersPopup.PRODUCTS, ocnName).doClick());
        assertFalse(imageLayer.isProductVisible(ocn));
        assertTrue("only that product", imageLayer.isProductVisible(outlined));

        // the state survives a rebuild of the list
        SwingUtilities.invokeAndWait(popup::rebuild);
        assertFalse(popup.getCheckBox(LayersPopup.PRODUCTS, ocnName).isSelected());

        // the outlined product is hidden through the product layer, which hides its image too
        SwingUtilities.invokeAndWait(() -> popup.getCheckBox(LayersPopup.PRODUCTS, outlinedName).doClick());
        assertFalse(productLayer.isProductVisible(productLayer.getProductNames()[0]));
        assertFalse(imageLayer.isProductVisible(outlined));
    }

    @Test
    @STTM("SNAP-4380")
    public void testExternalRemoveButtonRemovesLayer() throws Exception {
        final Layer kml = namedLayer("sites.kml");
        final Layer shp = namedLayer("roads.shp");
        SwingUtilities.invokeAndWait(() -> {
            externalData.addLayer(kml);
            externalData.addLayer(shp);
        });
        final LayersPopup popup = createPopup();
        SwingUtilities.invokeAndWait(popup::opened);
        assertEquals(List.of("sites.kml", "roads.shp"), popup.getRowNames(LayersPopup.EXTERNAL_DATA));

        SwingUtilities.invokeAndWait(() -> popup.getRemoveButton("sites.kml").doClick());

        assertFalse(layers.contains(kml));
        assertTrue(layers.contains(shp));
        assertEquals(List.of(shp), externalData.getLayers());
        // rebuilt on the layer list change, after the click
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> { });
        assertEquals(List.of("roads.shp"), popup.getRowNames(LayersPopup.EXTERNAL_DATA));
    }

    private static void flushEDT() throws Exception {
        // the rebuild is queued from an event handled on the EDT
        SwingUtilities.invokeAndWait(() -> { });
        SwingUtilities.invokeAndWait(() -> { });
    }

    @Test
    @STTM("SNAP-4380")
    public void testTileEventsCauseNoRebuild() throws Exception {
        final Layer layer = namedLayer("tiles");
        layers.add(layer);
        final LayersPopup popup = createPopup();
        SwingUtilities.invokeAndWait(popup::opened);
        final int count = popup.getRebuildCount();

        // as BasicTiledImageLayer fires for every loaded tile; the layer list forwards it
        SwingUtilities.invokeAndWait(() -> {
            for (int i = 0; i < 20; i++) {
                layer.firePropertyChange(AVKey.LAYER, null, layer);
                layer.setOpacity(0.5 + i / 100.0);
            }
        });
        flushEDT();
        assertEquals(count, popup.getRebuildCount());
    }

    @Test
    @STTM("SNAP-4380")
    public void testLayerAddWhileOpenRebuildsOnce() throws Exception {
        final LayersPopup popup = createPopup();
        SwingUtilities.invokeAndWait(popup::opened);
        final int count = popup.getRebuildCount();

        SwingUtilities.invokeAndWait(() -> {
            final Layer added = namedLayer("added");
            layers.add(added);
            added.setEnabled(false);
            layers.add(namedLayer("another"));
        });
        flushEDT();
        assertEquals("a burst of changes makes one rebuild", count + 1, popup.getRebuildCount());
        assertEquals(List.of("added", "another"), popup.getRowNames(LayersPopup.OVERLAYS));

        // a row switching its layer updates in place
        final JCheckBox another = popup.getCheckBox(LayersPopup.OVERLAYS, "another");
        SwingUtilities.invokeAndWait(another::doClick);
        flushEDT();
        assertEquals(count + 1, popup.getRebuildCount());
        assertFalse(layers.getLayerByName("another").isEnabled());
    }

    @Test
    @STTM("SNAP-4380")
    public void testClosedPopupHoldsNoRows() throws Exception {
        layers.add(productLayer);
        final Product product = addWaveProduct("p1");
        final LayersPopup[] popup = new LayersPopup[1];
        SwingUtilities.invokeAndWait(() -> popup[0] = new LayersPopup(wwd, productLayer, imageLayer, visibility,
                                                                       externalData));
        assertTrue("not built before it is shown", popup[0].getGroupNames().isEmpty());
        assertEquals(0, popup[0].getContentComponentCount());

        SwingUtilities.invokeAndWait(popup[0]::opened);
        assertEquals(List.of(product.getProductRefString() + "p1"), popup[0].getRowNames(LayersPopup.PRODUCTS));

        // closed: its rows (and their listeners, which hold the products) are dropped, so that a product closed
        // in the meantime is not kept
        SwingUtilities.invokeAndWait(popup[0]::closed);
        assertTrue(popup[0].getGroupNames().isEmpty());
        assertEquals(0, popup[0].getContentComponentCount());
        assertEquals(null, popup[0].getProductOpacitySlider());
    }

    @Test
    @STTM("SNAP-4380")
    public void testNoRebuildWhileClosed() throws Exception {
        final LayersPopup popup = createPopup();
        SwingUtilities.invokeAndWait(popup::opened);
        SwingUtilities.invokeAndWait(popup::closed);
        final int count = popup.getRebuildCount();

        SwingUtilities.invokeAndWait(() -> layers.add(namedLayer("added")));
        flushEDT();
        assertEquals(count, popup.getRebuildCount());

        // it is rebuilt when it opens again
        SwingUtilities.invokeAndWait(popup::opened);
        assertEquals(count + 1, popup.getRebuildCount());
        assertEquals(List.of("added"), popup.getRowNames(LayersPopup.OVERLAYS));
    }

    @Test
    @STTM("SNAP-4380")
    public void testRowOfAProductClosedWhileOpenDoesNotHideIt() throws Exception {
        layers.add(productLayer);
        final Product p1 = addWaveProduct("p1");
        final LayersPopup popup = createPopup();
        final JCheckBox box = popup.getCheckBox(LayersPopup.PRODUCTS, p1.getProductRefString() + "p1");
        // closed in SNAP; the popup is still open with its row
        productManager.removeProduct(p1);
        SwingUtilities.invokeAndWait(box::doClick);
        assertEquals("the closed product is not kept", 0, visibility.getHiddenCount());
    }

    @Test
    @STTM("SNAP-4380")
    public void testOpacitySlidersSetTheOpacityOfTheirOwnValue() throws Exception {
        layers.add(productLayer);
        addWaveProduct("p1");
        final LayersPopup popup = createPopup();
        final javax.swing.JSlider first = popup.getProductOpacitySlider();
        // rebuilt (a layer added elsewhere) while the old slider still fires, e.g. mid-drag
        SwingUtilities.invokeAndWait(popup::rebuild);
        assertNotNull(popup.getProductOpacitySlider());
        assertTrue(first != popup.getProductOpacitySlider());
        SwingUtilities.invokeAndWait(() -> first.setValue(25));
        assertEquals("the value of the slider that moved", 0.25, productLayer.getOpacity(), 1e-9);
    }
}
