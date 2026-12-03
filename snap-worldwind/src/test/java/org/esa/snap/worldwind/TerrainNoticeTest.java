package org.esa.snap.worldwind;

import com.bc.ceres.annotation.STTM;
import gov.nasa.worldwind.SceneController;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.MetadataAttribute;
import org.esa.snap.core.datamodel.MetadataElement;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.ProductManager;
import org.esa.snap.core.datamodel.TiePointGeoCoding;
import org.esa.snap.core.datamodel.TiePointGrid;
import org.esa.snap.engine_utilities.datamodel.AbstractMetadata;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.junit.Test;

import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class TerrainNoticeTest {

    private static final String NOTICE =
            "Not terrain corrected: positions are off in relief. Run Terrain Correction, or flatten the terrain.";

    /**
     * A geo-coded product; with {@code terrainCorrected} null it has no Abstracted_Metadata (optical).
     */
    private static Product product(final String name, final Integer terrainCorrected) throws Exception {
        return product(name, terrainCorrected, false);
    }

    /**
     * A product on tie-point grids (radar geometry) or, with {@code mapProjected}, on a lat/lon map grid.
     */
    private static Product product(final String name, final Integer terrainCorrected, final boolean mapProjected)
            throws Exception {
        final Product product = new Product(name, "T", 10, 10);
        if (mapProjected) {
            product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 10, 10, 10.0, 46.0, 0.1, 0.1,
                                                       0.0, 0.0));
        } else {
            final TiePointGrid lat = new TiePointGrid("lat", 2, 2, 0.5, 0.5, 9, 9, new float[]{46, 46.1f, 45, 45.1f});
            final TiePointGrid lon = new TiePointGrid("lon", 2, 2, 0.5, 0.5, 9, 9, new float[]{10, 11, 10.1f, 11.1f});
            product.addTiePointGrid(lat);
            product.addTiePointGrid(lon);
            product.setSceneGeoCoding(new TiePointGeoCoding(lat, lon));
        }
        if (terrainCorrected != null) {
            final MetadataElement abs = new MetadataElement(AbstractMetadata.ABSTRACT_METADATA_ROOT);
            final MetadataAttribute flag = new MetadataAttribute(AbstractMetadata.is_terrain_corrected,
                                                                 ProductData.TYPE_INT32);
            flag.getData().setElemInt(terrainCorrected);
            abs.addAttribute(flag);
            product.getMetadataRoot().addElement(abs);
        }
        return product;
    }

    private static List<String> messages(final TerrainNotice notice) {
        final List<String> texts = new ArrayList<>();
        collect(notice, texts);
        return texts;
    }

    private static void collect(final Container container, final List<String> texts) {
        for (Component component : container.getComponents()) {
            if (component instanceof JLabel) {
                texts.add(((JLabel) component).getText());
            } else if (component instanceof Container) {
                collect((Container) component, texts);
            }
        }
    }

    private static AbstractButton button(final JComponent row, final String name) {
        for (Component component : row.getComponents()) {
            if (component instanceof AbstractButton && name.equals(component.getName())) {
                return (AbstractButton) component;
            }
            if (component instanceof JComponent) {
                final AbstractButton found = button((JComponent) component, name);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static ExaggerationControl exaggeration(final SceneController sceneController) {
        when(sceneController.getVerticalExaggeration()).thenReturn(1.0);
        return new ExaggerationControl(sceneController, () -> { });
    }

    @Test
    @STTM("SNAP-4380")
    public void testShowsOnlyRadarGeometryVisibleProducts() throws Exception {
        final ProductManager productManager = new ProductManager();
        final ProductVisibility visibility = new ProductVisibility(productManager);
        final Product radar = product("radar", 0);
        final Product corrected = product("corrected", 1);
        final Product optical = product("optical", null);
        final Product hidden = product("hiddenRadar", 0);
        final Product projected = product("projected", 0, true);
        final Product notGeoCoded = product("notGeoCoded", 0);
        notGeoCoded.setSceneGeoCoding(null);
        // open in SNAP: only products in the product manager can be hidden
        productManager.addProduct(radar);
        productManager.addProduct(hidden);
        visibility.setVisible(List.of(hidden), false);
        final TerrainNotice[] notice = new TerrainNotice[1];
        SwingUtilities.invokeAndWait(() -> {
            notice[0] = new TerrainNotice(visibility, exaggeration(mock(SceneController.class)));
            notice[0].connect();
            assertFalse("hidden while empty", notice[0].isVisible());

            notice[0].addProduct(radar);
            notice[0].addProduct(corrected);
            notice[0].addProduct(optical);
            notice[0].addProduct(hidden);
            // map-projected: never a notice, even if only ellipsoid corrected (flag 0)
            notice[0].addProduct(projected);
            // not on the globe at all
            notice[0].addProduct(notGeoCoded);
        });
        assertEquals(List.of("radar: " + NOTICE), messages(notice[0]));
        assertTrue(notice[0].isVisible());

        // visibility changes in the Layers popup or the Product Explorer
        SwingUtilities.invokeAndWait(() -> visibility.setVisible(List.of(hidden), true));
        assertEquals(List.of("radar: " + NOTICE, "hiddenRadar: " + NOTICE), messages(notice[0]));
        SwingUtilities.invokeAndWait(() -> visibility.setVisible(List.of(radar, hidden), false));
        assertEquals(List.of(), messages(notice[0]));
        assertFalse(notice[0].isVisible());
        SwingUtilities.invokeAndWait(() -> visibility.setVisible(List.of(radar), true));
        assertEquals(List.of("radar: " + NOTICE), messages(notice[0]));

        // a closed product goes
        SwingUtilities.invokeAndWait(() -> notice[0].removeProduct(radar));
        assertEquals(List.of(), messages(notice[0]));
        assertFalse(notice[0].isVisible());

        // disconnected, visibility changes no longer reach it
        SwingUtilities.invokeAndWait(() -> {
            notice[0].disconnect();
            visibility.setVisible(List.of(hidden), true);
        });
        assertEquals(List.of(), messages(notice[0]));
    }

    @Test
    @STTM("SNAP-4380")
    public void testMultiSizeProductWithoutSceneGeoCodingGetsTheNotice() throws Exception {
        final ProductVisibility visibility = new ProductVisibility(new ProductManager());
        // a multi-size product in radar geometry: no scene geo-coding, its bands on tie-point grids
        final Product multiSize = product("multiSize", 0);
        final org.esa.snap.core.datamodel.GeoCoding tiePoints = multiSize.getSceneGeoCoding();
        multiSize.setSceneGeoCoding(null);
        final org.esa.snap.core.datamodel.Band band = new org.esa.snap.core.datamodel.Band(
                "b1", ProductData.TYPE_FLOAT32, 5, 5);
        multiSize.addBand(band);
        band.setGeoCoding(tiePoints);
        final TerrainNotice[] notice = new TerrainNotice[1];
        SwingUtilities.invokeAndWait(() -> {
            notice[0] = new TerrainNotice(visibility, exaggeration(mock(SceneController.class)));
            notice[0].connect();
            notice[0].addProduct(multiSize);
        });
        assertEquals(List.of("multiSize: " + NOTICE), messages(notice[0]));
    }

    @Test
    @STTM("SNAP-4380")
    public void testDismissHidesForSession() throws Exception {
        final ProductVisibility visibility = new ProductVisibility(new ProductManager());
        final Product a = product("a", 0);
        final Product b = product("b", 0);
        final TerrainNotice[] notice = new TerrainNotice[2];
        SwingUtilities.invokeAndWait(() -> {
            notice[0] = new TerrainNotice(visibility, exaggeration(mock(SceneController.class)));
            notice[0].addProduct(a);
            notice[0].addProduct(b);
        });
        assertEquals(2, messages(notice[0]).size());

        SwingUtilities.invokeAndWait(() -> {
            final AbstractButton dismiss = button(notice[0].getRow(a), TerrainNotice.DISMISS);
            assertNotNull(dismiss);
            assertEquals("×", dismiss.getText());
            dismiss.doClick();
        });
        assertEquals(List.of("b: " + NOTICE), messages(notice[0]));

        // removed from the view and added again (the view closed and reopened), or shown in a new view: still
        // dismissed. A product closed and opened again is a new instance and gets the notice again.
        SwingUtilities.invokeAndWait(() -> {
            notice[0].removeProduct(a);
            notice[0].addProduct(a);
            notice[1] = new TerrainNotice(visibility, exaggeration(mock(SceneController.class)));
            notice[1].addProduct(a);
            notice[1].addProduct(b);
        });
        assertEquals(List.of("b: " + NOTICE), messages(notice[0]));
        assertEquals(List.of("b: " + NOTICE), messages(notice[1]));
    }

    @Test
    @STTM("SNAP-4380")
    public void testFlattenSetsZero() throws Exception {
        final SceneController sceneController = mock(SceneController.class);
        final ExaggerationControl control = exaggeration(sceneController);
        final Product radar = product("radar", 0);
        SwingUtilities.invokeAndWait(() -> {
            final TerrainNotice notice = new TerrainNotice(new ProductVisibility(new ProductManager()), control);
            notice.addProduct(radar);
            final AbstractButton flatten = button(notice.getRow(radar), TerrainNotice.FLATTEN);
            assertNotNull(flatten);
            assertEquals("Flatten terrain", flatten.getText());
            flatten.doClick();
        });
        assertEquals(0.0, control.get(), 0);
        verify(sceneController).setVerticalExaggeration(ExaggerationControl.MIN);
    }

    @Test
    @STTM("SNAP-4380")
    public void testManyProductsShareOneRow() throws Exception {
        final ProductVisibility visibility = new ProductVisibility(new ProductManager());
        final List<Product> products = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            products.add(product("p" + i, 0));
        }
        final SceneController sceneController = mock(SceneController.class);
        final ExaggerationControl control = exaggeration(sceneController);
        final TerrainNotice[] notice = new TerrainNotice[1];
        SwingUtilities.invokeAndWait(() -> {
            notice[0] = new TerrainNotice(visibility, control);
            for (int i = 0; i < 3; i++) {
                notice[0].addProduct(products.get(i));
            }
        });
        // up to three: one row each
        assertEquals(3, messages(notice[0]).size());

        SwingUtilities.invokeAndWait(() -> {
            notice[0].addProduct(products.get(3));
            notice[0].addProduct(products.get(4));
        });
        assertEquals(List.of("5 products are not terrain corrected (p0, p1, p2, …): positions are off in relief. " +
                             "Run Terrain Correction, or flatten the terrain."), messages(notice[0]));
        final JComponent row = notice[0].getRow(products.get(4));
        assertNotNull(row);
        assertEquals(row, notice[0].getRow(products.get(0)));

        SwingUtilities.invokeAndWait(() -> button(row, TerrainNotice.FLATTEN).doClick());
        assertEquals(0.0, control.get(), 0);

        // one dismiss for all of them
        SwingUtilities.invokeAndWait(() -> {
            control.set(1.0);
            button(row, TerrainNotice.DISMISS).doClick();
        });
        assertEquals(List.of(), messages(notice[0]));
        assertFalse(notice[0].isVisible());
    }

    @Test
    @STTM("SNAP-4380")
    public void testHiddenWhileTheTerrainIsFlat() throws Exception {
        final ExaggerationControl control = exaggeration(mock(SceneController.class));
        final Product radar = product("radar", 0);
        final TerrainNotice[] notice = new TerrainNotice[1];
        SwingUtilities.invokeAndWait(() -> {
            notice[0] = new TerrainNotice(new ProductVisibility(new ProductManager()), control);
            notice[0].connect();
            notice[0].addProduct(radar);
        });
        assertTrue(notice[0].isVisible());

        // flat terrain: the products lie right, nothing to say (the slider is another way to get there)
        SwingUtilities.invokeAndWait(() -> control.set(0.0));
        assertFalse(notice[0].isVisible());
        SwingUtilities.invokeAndWait(() -> control.set(2.0));
        assertTrue(notice[0].isVisible());
        assertEquals(List.of("radar: " + NOTICE), messages(notice[0]));

        // disconnected (the view closed): the exaggeration no longer reaches it
        SwingUtilities.invokeAndWait(() -> {
            notice[0].disconnect();
            control.set(0.0);
        });
        assertTrue(notice[0].isVisible());
    }
}
