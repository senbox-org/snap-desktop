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
package org.esa.snap.graphbuilder.gpf.ui;

import com.bc.ceres.annotation.STTM;
import com.bc.ceres.binding.dom.DomElement;
import com.bc.ceres.binding.Property;
import com.bc.ceres.binding.dom.XppDomElement;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.PixelPos;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.ProductManager;
import org.esa.snap.core.gpf.GPF;
import org.esa.snap.core.gpf.common.BandMathsOp;
import org.esa.snap.core.util.DefaultPropertyMap;
import org.esa.snap.core.util.PropertyMap;
import org.esa.snap.ui.AppContext;
import org.esa.snap.ui.product.ProductSceneView;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.io.WKTReader;

import javax.swing.AbstractButton;
import javax.swing.JComboBox;
import javax.swing.JList;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Rectangle;
import java.awt.Window;
import java.io.File;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Runs the operator UIs through the calls of the Graph Builder and the batch dialog: updateParameters is also called
 * before a product is connected, after a failed initialisation and with disposed products, and one UI serves all
 * products of a batch. No product may change what the graph or the user asked for.
 */
public class OperatorUiLifecycleTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @BeforeClass
    public static void loadOperators() {
        GPF.getDefaultInstance().getOperatorSpiRegistry().loadOperatorSpis();
    }

    private interface Action {
        void run() throws Exception;
    }

    private static void onEdt(final Action action) throws Exception {
        final Throwable[] error = new Throwable[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                action.run();
            } catch (Throwable t) {
                error[0] = t;
            }
        });
        if (error[0] instanceof Error) {
            throw (Error) error[0];
        }
        if (error[0] != null) {
            throw (Exception) error[0];
        }
    }

    private static Product product(final String name, final int w, final int h, final String... bands) {
        final Product p = new Product(name, "T", w, h);
        for (String band : bands) {
            p.addBand(band, ProductData.TYPE_FLOAT32);
        }
        return p;
    }

    private static Product multiSize(final String name, final String... bands) {
        final Product p = new Product(name, "T", 100, 100);
        for (int i = 0; i < bands.length; i++) {
            final int size = i % 2 == 0 ? 100 : 50;
            p.addBand(new Band(bands[i], ProductData.TYPE_FLOAT32, size, size));
        }
        return p;
    }

    private static void connect(final BaseOperatorUI ui, final Product... products) {
        ui.updateParameters();
        ui.setSourceProducts(products);
        ui.updateParameters();
    }

    private static UIValidation.State state(final BaseOperatorUI ui) {
        return ui.validateParameters().getState();
    }

    @SuppressWarnings("unchecked")
    private static <T> T field(final Object ui, final String name) throws Exception {
        final Field f = ui.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return (T) f.get(ui);
    }

    private static Map<String, Object> map(final Object... keysAndValues) {
        final Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    /** the parameters with a value, arrays comparable */
    private static Map<String, Object> snapshot(final Map<String, Object> params) {
        final Map<String, Object> copy = new HashMap<>();
        params.forEach((key, value) -> {
            if (value != null) {
                copy.put(key, value instanceof Object[] ? Arrays.asList((Object[]) value) : value);
            }
        });
        return copy;
    }

    // ---- Subset

    private static SubsetUI subset(final Map<String, Object> params) {
        final SubsetUI ui = new SubsetUI();
        ui.CreateOpTab("Subset", params, null);
        return ui;
    }

    @Test
    @STTM("SNAP-4409")
    public void subsetKeepsTheRequestOfTheGraph() throws Exception {
        onEdt(() -> {
            final Map<String, Object> params = map("referenceBand", "b20", "region", new Rectangle(5, 6, 20, 10),
                    "bandNames", new String[]{"b20"}, "subSamplingX", 3, "fullSwath", true, "copyMetadata", false,
                    "tiePointGridNames", new String[]{"lat"});
            final SubsetUI ui = subset(params);
            ui.updateParameters();
            final Map<String, Object> expected = snapshot(params);
            assertEquals("b20", expected.get("referenceBand"));
            assertEquals(new Rectangle(5, 6, 20, 10), expected.get("region"));
            assertEquals(3, expected.get("subSamplingX"));

            final Product a = multiSize("a", "b10", "b20");
            connect(ui, a);
            assertEquals(expected, snapshot(params));
            assertEquals("b20", SubsetUiField.referenceBand(ui));
            final Product freshA = multiSize("a", "b10", "b20");
            connect(ui, freshA);
            assertEquals(expected, snapshot(params));
            freshA.dispose();
            ui.updateParameters();
            assertEquals(expected, snapshot(params));

            // a product without the requested bands
            connect(ui, multiSize("b", "x", "y", "z"));
            assertEquals(expected, snapshot(params));
            assertEquals(UIValidation.State.ERROR, state(ui));
            assertTrue(ui.validateParameters().getMsg(), ui.validateParameters().getMsg().contains("b20"));

            ui.setSourceProducts(null);
            ui.updateParameters();
            assertEquals(expected, snapshot(params));
            connect(ui, multiSize("a", "b10", "b20"));
            assertEquals(expected, snapshot(params));
            assertEquals(UIValidation.State.OK, state(ui));

            // a product of a single size needs no reference band, but the next one and the saved graph do
            connect(ui, product("single", 100, 100, "b20"));
            assertEquals(expected, snapshot(params));
            ui.updateParametersForProcessing();
            assertNull(params.get("referenceBand"));
            connect(ui, multiSize("a", "b10", "b20"));
            assertEquals(expected, snapshot(params));
        });
    }

    private static class SubsetUiField {
        static Object referenceBand(final SubsetUI ui) throws Exception {
            return OperatorUiLifecycleTest.<JComboBox<?>>field(ui, "referenceCombo").getSelectedItem();
        }
    }

    // without a reference band SubsetOp takes the region as pixels of the scene
    @Test
    @STTM("SNAP-4409")
    public void subsetRegionOfTheSceneKeepsItsMeaning() throws Exception {
        onEdt(() -> {
            final Rectangle region = new Rectangle(60, 60, 20, 20);
            final Map<String, Object> params = map("region", new Rectangle(region), "referenceBand", "");
            final SubsetUI ui = subset(params);
            for (int i = 0; i < 2; i++) {
                final Product p = new Product("p", "T", 100, 100);
                p.addBand(new Band("b50", ProductData.TYPE_FLOAT32, 50, 50));
                p.addBand(new Band("b100", ProductData.TYPE_FLOAT32, 100, 100));
                connect(ui, p);
                assertEquals(UIValidation.State.OK, state(ui));
                assertNull(params.get("referenceBand"));
                assertEquals(region, params.get("region"));
            }
            // selecting a band converts the region to its pixels
            OperatorUiLifecycleTest.<JComboBox<?>>field(ui, "referenceCombo").setSelectedItem("b50");
            assertEquals("b50", params.get("referenceBand"));
            assertEquals(new Rectangle(30, 30, 10, 10), params.get("region"));
        });
    }

    // the region refers to the same raster, whatever is selected or connected in between
    @Test
    @STTM("SNAP-4409")
    public void subsetRemembersWhatTheRegionRefersTo() throws Exception {
        for (boolean ofScene : new boolean[]{true, false}) {
            for (int step = 0; step < 3; step++) {
                final int between = step;
                onEdt(() -> {
                    final String message = "scene " + ofScene + " step " + between;
                    final Rectangle region = new Rectangle(10, 10, 20, 20);
                    final Map<String, Object> params = ofScene ? map("region", new Rectangle(region)) : map("bandNames", new String[]{"b20"});
                    final SubsetUI ui = subset(params);
                    connect(ui, multiSize("a", "b10", "b20"));
                    if (!ofScene) {
                        OperatorUiLifecycleTest.<JTextField>field(ui, "regionX").setText("10");
                        OperatorUiLifecycleTest.<JTextField>field(ui, "regionY").setText("10");
                        OperatorUiLifecycleTest.<JTextField>field(ui, "width").setText("20");
                        OperatorUiLifecycleTest.<JTextField>field(ui, "height").setText("20");
                        ui.updateParameters();
                    }
                    final String reference = ofScene ? null : "b20";
                    assertEquals(message, reference, params.get("referenceBand"));
                    if (between == 0) {
                        OperatorUiLifecycleTest.<javax.swing.JRadioButton>field(ui, "geoCoordRadio").setSelected(true);
                        connect(ui, multiSize("b", "b10", "b20"));
                        assertNull(params.get("region"));
                        OperatorUiLifecycleTest.<javax.swing.JRadioButton>field(ui, "pixelCoordRadio").setSelected(true);
                        ui.updateParameters();
                    } else {
                        connect(ui, product("single", 100, 100, "x", "b20"));
                        if (between == 2) {
                            ui.updateParametersForProcessing();
                            assertNull(message, params.get("referenceBand"));
                        } else {
                            assertEquals(message, reference, params.get("referenceBand"));
                        }
                        assertEquals(region, params.get("region"));
                        ui.setSourceProducts(new Product[]{multiSize("b", "b10", "b20")});     // the next product of a run
                        ui.updateParameters();
                    }
                    assertEquals(message, region, params.get("region"));
                    assertEquals(message, reference, params.get("referenceBand"));
                });
            }
        }
    }

    @Test
    @STTM("SNAP-4409")
    public void subsetAutomaticReferenceBandIsKeptForTheNextProduct() throws Exception {
        onEdt(() -> {
            final Map<String, Object> params = map();
            final SubsetUI ui = subset(params);
            connect(ui, multiSize("a", "b10", "b20"));
            OperatorUiLifecycleTest.<JTextField>field(ui, "width").setText("20");
            ui.updateParameters();
            assertEquals("b10", params.get("referenceBand"));
            connect(ui, product("single", 100, 100, "b20"));
            connect(ui, multiSize("b", "b10", "b20"));
            assertEquals("b10", params.get("referenceBand"));
            assertEquals(new Rectangle(0, 0, 20, 100), params.get("region"));
        });
    }

    // entered for a product of a single size: pixels of the scene
    @Test
    @STTM("SNAP-4409")
    public void subsetRegionOfASingleSizeProductRefersToTheScene() throws Exception {
        onEdt(() -> {
            final Map<String, Object> params = map();
            final SubsetUI ui = subset(params);
            connect(ui, product("single", 100, 100, "b20"));
            OperatorUiLifecycleTest.<JTextField>field(ui, "width").setText("20");
            ui.updateParameters();
            assertNull(params.get("referenceBand"));
            connect(ui, multiSize("a", "b10", "b20"));
            assertEquals(new Rectangle(0, 0, 20, 100), params.get("region"));
            assertNull(params.get("referenceBand"));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void subsetReportsAMissingReferenceBand() throws Exception {
        onEdt(() -> {
            final SubsetUI ui = subset(map("referenceBand", "b20"));
            connect(ui, multiSize("b", "x", "y"));
            assertEquals(UIValidation.State.ERROR, state(ui));
            assertTrue(ui.validateParameters().getMsg().contains("b20"));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void subsetRegionIsNotWidenedByAnotherSceneSize() throws Exception {
        onEdt(() -> {
            final Rectangle region = new Rectangle(10, 10, 50, 40);
            final Map<String, Object> params = map("region", new Rectangle(region));
            final SubsetUI ui = subset(params);
            for (int size : new int[]{100, 200, 80, 300}) {
                connect(ui, product("p" + size, size, size, "a"));
                assertEquals(region, params.get("region"));
                assertEquals(UIValidation.State.OK, state(ui));
            }
            connect(ui, product("clipped", 30, 30, "a"));
            assertEquals(region, params.get("region"));
            assertEquals(UIValidation.State.WARNING, state(ui));
            connect(ui, product("tiny", 5, 5, "a"));
            assertEquals(region, params.get("region"));
            assertEquals(UIValidation.State.ERROR, state(ui));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void subsetWithoutARegionFollowsTheProduct() throws Exception {
        onEdt(() -> {
            final Map<String, Object> params = map("copyMetadata", true);
            final SubsetUI ui = subset(params);
            for (int size : new int[]{100, 200, 50}) {
                connect(ui, product("p" + size, size, size, "a"));
                assertNull("no region is the whole product", params.get("region"));
                assertEquals(String.valueOf(size), OperatorUiLifecycleTest.<JTextField>field(ui, "width").getText());
            }
            OperatorUiLifecycleTest.<JTextField>field(ui, "width").setText("20");
            connect(ui, product("big", 500, 500, "a"));
            assertEquals(new Rectangle(0, 0, 20, 50), params.get("region"));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void subsetKeepsInvalidNumbersForTheUser() throws Exception {
        onEdt(() -> {
            final Rectangle region = new Rectangle(1, 2, 30, 40);
            final Map<String, Object> params = map("region", new Rectangle(region));
            final SubsetUI ui = subset(params);
            connect(ui, product("p", 100, 100, "a"));
            final JTextField x = field(ui, "regionX");
            x.setText("abc");
            connect(ui, product("p", 100, 100, "a"));
            assertEquals("abc", x.getText());
            assertEquals(region, params.get("region"));
            assertEquals(UIValidation.State.ERROR, state(ui));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void subsetReferenceBandChosenByTheUserRescalesTheRegion() throws Exception {
        onEdt(() -> {
            final Map<String, Object> params = map("referenceBand", "b10", "region", new Rectangle(10, 20, 40, 30));
            final SubsetUI ui = subset(params);
            connect(ui, multiSize("a", "b10", "b20"));
            OperatorUiLifecycleTest.<JComboBox<?>>field(ui, "referenceCombo").setSelectedItem("b20");
            assertEquals("b20", params.get("referenceBand"));
            assertEquals(new Rectangle(5, 10, 20, 15), params.get("region"));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void subsetBandSelectionOfTheUser() throws Exception {
        onEdt(() -> {
            final Map<String, Object> params = map("bandNames", new String[]{"a"});
            final SubsetUI ui = subset(params);
            connect(ui, product("p", 10, 10, "a", "b"));
            final JList<?> list = field(ui, "bandList");
            assertEquals(0, list.getSelectedIndex());
            list.setSelectedIndex(1);
            connect(ui, product("p", 10, 10, "a", "b"));
            assertArrayEquals(new String[]{"b"}, (String[]) params.get("bandNames"));
            list.clearSelection();
            connect(ui, product("p", 10, 10, "a", "b"));
            assertEquals("all bands", 0, ((String[]) params.get("bandNames")).length);
            assertEquals(UIValidation.State.OK, state(ui));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void subsetPolygonModeNeedsAPolygon() throws Exception {
        onEdt(() -> {
            final SubsetUI ui = subset(map("copyMetadata", true));
            connect(ui, product("p", 10, 10, "a"));
            OperatorUiLifecycleTest.<AbstractButton>field(ui, "vectorFileRadio").doClick();
            assertEquals(UIValidation.State.ERROR, state(ui));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void subsetWritesOneTypeOfRegion() throws Exception {
        final Geometry geometry = new WKTReader().read("POLYGON ((10 50, 12 51, 13 49, 10 50))");
        onEdt(() -> {
            final Map<String, Object> params = map("geoRegion", geometry, "region", new Rectangle(1, 1, 5, 5));
            final SubsetUI ui = subset(params);
            for (int i = 0; i < 3; i++) {
                connect(ui, product("p", 10 + i, 10, "a"));
                assertTrue(geometry.equalsExact((Geometry) params.get("geoRegion"), 0));
                assertNull(params.get("region"));
            }
            final JTextField wkt = field(ui, "geoText");
            wkt.setText("POLYGON ((nonsense");
            connect(ui, product("p", 10, 10, "a"));
            assertEquals("POLYGON ((nonsense", wkt.getText());
            assertTrue(geometry.equalsExact((Geometry) params.get("geoRegion"), 0));
            assertEquals(UIValidation.State.ERROR, state(ui));

            OperatorUiLifecycleTest.<AbstractButton>field(ui, "pixelCoordRadio").doClick();
            connect(ui, product("p", 10, 10, "a"));
            assertNull(params.get("geoRegion"));
            assertEquals(new Rectangle(1, 1, 5, 5), params.get("region"));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void subsetKeepsTheVectorFileUntilAnotherRegionIsChosen() throws Exception {
        onEdt(() -> {
            final File file = new File(tmp.getRoot(), "area.shp");
            final Map<String, Object> params = map("vectorFile", file);
            final SubsetUI ui = subset(params);
            ui.updateParameters();
            ui.setSourceProducts(null);
            ui.updateParameters();
            assertEquals(file, params.get("vectorFile"));
            assertEquals(UIValidation.State.OK, state(ui));
            OperatorUiLifecycleTest.<AbstractButton>field(ui, "pixelCoordRadio").doClick();
            ui.updateParameters();
            assertNull(params.get("vectorFile"));
        });
    }

    // ---- Read

    /** a geocoding whose inverse is not exact, like that of tie-point grids, and that is undefined in one corner */
    private static class InexactGeoCoding extends CrsGeoCoding {
        InexactGeoCoding(final int w, final int h) throws Exception {
            super(DefaultGeographicCRS.WGS84, w, h, 10.0, 50.0, 0.01, 0.01);
        }

        @Override
        public PixelPos getPixelPos(final GeoPos geoPos, final PixelPos pixelPos) {
            final PixelPos p = super.getPixelPos(geoPos, pixelPos);
            p.setLocation(p.x + 3, p.y + 3);
            return p;
        }

        @Override
        public GeoPos getGeoPos(final PixelPos pixelPos, final GeoPos geoPos) {
            final GeoPos g = super.getGeoPos(pixelPos, geoPos);
            if (pixelPos.x < 10 && pixelPos.y < 10) {
                g.setInvalid();
            }
            return g;
        }
    }

    private Product geocoded(final String name, final boolean exact, final String... bands) throws Exception {
        final Product p = product(name, 100, 80, bands);
        p.setSceneGeoCoding(exact ? new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 80, 10.0, 50.0, 0.01, 0.01)
                                    : new InexactGeoCoding(100, 80));
        p.setFileLocation(tmp.newFile(name + ".dim"));
        return p;
    }

    private static class Context implements AppContext {
        private final PropertyMap preferences = new DefaultPropertyMap();
        private final ProductManager productManager = new ProductManager();
        private Product selected = null;

        Context(final Product... products) {
            for (Product p : products) {
                productManager.addProduct(p);
            }
        }

        public Window getApplicationWindow() { return null; }
        public String getApplicationName() { return "test"; }
        public Product getSelectedProduct() { return selected; }
        public void handleError(Throwable e) { }
        public void handleError(String message, Throwable e) { }
        public PropertyMap getPreferences() { return preferences; }
        public ProductManager getProductManager() { return productManager; }
        public ProductSceneView getSelectedProductSceneView() { return null; }
    }

    /** a Read UI whose input was missing and then chosen: the options of the graph are applied to the product */
    private static SourceUI read(final Map<String, Object> params, final Product product, final Product... others) {
        final Context context = new Context(product);
        for (Product other : others) {
            context.productManager.addProduct(other);
        }
        params.put("file", new File("does/not/exist.dim"));
        params.put("useAdvancedOptions", true);
        final SourceUI ui = new SourceUI();
        ui.CreateOpTab("Read", params, context);
        ui.updateParameters();
        ui.setSourceProduct(product);
        ui.updateParameters();
        return ui;
    }

    private static void cycle(final SourceUI ui) {
        ui.setSourceProducts(new Product[0]);   // a Read node has no sources
        ui.updateParameters();
        ui.setSourceProducts(null);             // failed initialisation
        ui.updateParameters();
        ui.updateParameters();
    }

    @Test
    @STTM("SNAP-4409")
    public void readDoesNotConvertThePixelRegion() throws Exception {
        final Product p = geocoded("p", false, "a", "b");
        onEdt(() -> {
            for (Rectangle region : new Rectangle[]{new Rectangle(20, 30, 40, 25), new Rectangle(2, 3, 40, 25)}) {
                final Map<String, Object> params = map("pixelRegion", new Rectangle(region), "bandNames", new String[]{"b"},
                        "copyMetadata", false);
                final SourceUI ui = read(params, p);
                assertEquals(region, params.get("pixelRegion"));
                final Map<String, Object> expected = snapshot(params);
                cycle(ui);
                assertEquals(expected, snapshot(params));
                assertEquals(UIValidation.State.OK, state(ui));

                // an edit by the user counts
                OperatorUiLifecycleTest.<JSpinner>field(ui, "pixelCoordWidthSpinner").setValue(12);
                cycle(ui);
                assertEquals(new Rectangle(region.x, region.y, 12, region.height), params.get("pixelRegion"));
            }
        });
    }

    // the graph keeps the region for larger products; processing gets the clipped one
    @Test
    @STTM("SNAP-4409")
    public void readClipsThePixelRegion() throws Exception {
        final Product p = geocoded("p", false, "a");
        onEdt(() -> {
            final Rectangle[][] cases = {{new Rectangle(0, 0, Integer.MAX_VALUE, Integer.MAX_VALUE), new Rectangle(0, 0, 100, 80)},
                    {new Rectangle(50, 50, 100, 80), new Rectangle(50, 50, 50, 30)}};
            for (Rectangle[] c : cases) {
                final Map<String, Object> params = map("pixelRegion", c[0]);
                final SourceUI ui = read(params, p);
                cycle(ui);
                assertEquals(c[0], params.get("pixelRegion"));
                assertEquals(UIValidation.State.WARNING, state(ui));
                ui.updateParametersForProcessing();
                assertEquals(c[1], params.get("pixelRegion"));
                ui.updateParameters();
                assertEquals(c[0], params.get("pixelRegion"));
            }
        });
    }

    // the options of a graph without input are applied to the product the user selects
    @Test
    @STTM("SNAP-4409")
    public void readKeepsTheOptionsOfAGraphWithoutInput() throws Exception {
        final Product p = geocoded("p", true, "a", "b");
        onEdt(() -> {
            final Map<String, Object> params = map("sourceBands", new String[]{"b"}, "useAdvancedOptions", true,
                    "pixelRegion", new Rectangle(10, 10, 20, 20));
            final SourceUI ui = new SourceUI();
            ui.CreateOpTab("Read", params, new Context(p));
            ui.updateParameters();
            assertEquals(UIValidation.State.ERROR, state(ui));
            ui.setSourceProduct(p);
            ui.updateParameters();
            assertArrayEquals(new String[]{"b"}, (String[]) params.get("bandNames"));
            assertEquals(new Rectangle(10, 10, 20, 20), params.get("pixelRegion"));
            assertEquals(p.getFileLocation(), params.get("file"));
            assertEquals(UIValidation.State.OK, state(ui));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void readKeepsTheGeometryRegion() throws Exception {
        final Product p = geocoded("p", true, "a");
        final Geometry geometry = new WKTReader().read("POLYGON ((10.1 49.9, 10.5 49.8, 10.3 49.5, 10.1 49.9))");
        onEdt(() -> {
            final Map<String, Object> params = map("geometryRegion", geometry);
            final SourceUI ui = read(params, p);
            cycle(ui);
            assertTrue(geometry.equalsExact((Geometry) params.get("geometryRegion"), 0));
            assertNull(params.get("pixelRegion"));
            assertEquals(UIValidation.State.OK, state(ui));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void readUsesTheGeographicBoundsOfTheUser() throws Exception {
        final Product p = geocoded("p", true, "a");
        onEdt(() -> {
            final Map<String, Object> params = map();
            final SourceUI ui = read(params, p);
            OperatorUiLifecycleTest.<AbstractButton>field(ui, "geoCoordRadio").doClick();
            assertEquals("the whole product", UIValidation.State.OK, state(ui));
            OperatorUiLifecycleTest.<JSpinner>field(ui, "geoCoordEastLongSpinner").setValue(10.5);
            cycle(ui);
            final Geometry g = (Geometry) params.get("geometryRegion");
            assertEquals(10.5, g.getEnvelopeInternal().getMaxX(), 0.0);
            final int shownWidth = (Integer) OperatorUiLifecycleTest.<JSpinner>field(ui, "pixelCoordWidthSpinner").getValue();
            assertEquals(50, shownWidth, 1);

            // outside the product: ReadOp would read all of it
            OperatorUiLifecycleTest.<JSpinner>field(ui, "geoCoordWestLongSpinner").setValue(-50.0);
            OperatorUiLifecycleTest.<JSpinner>field(ui, "geoCoordEastLongSpinner").setValue(-40.0);
            assertEquals(UIValidation.State.ERROR, state(ui));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void readReportsRegionsThatYieldNothing() throws Exception {
        final Product p = product("flat", 100, 80, "a");
        p.setFileLocation(tmp.newFile("flat.dim"));
        onEdt(() -> {
            final SourceUI ui = read(map(), p);
            assertEquals(UIValidation.State.OK, state(ui));
            OperatorUiLifecycleTest.<AbstractButton>field(ui, "geoCoordRadio").doClick();
            assertEquals("no geocoding", UIValidation.State.ERROR, state(ui));
            OperatorUiLifecycleTest.<AbstractButton>field(ui, "vectorFileRadio").doClick();
            assertEquals("no polygon", UIValidation.State.ERROR, state(ui));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void readKeepsTheVectorFileUntilAnotherRegionIsChosen() throws Exception {
        final Product p = geocoded("p", true, "a");
        onEdt(() -> {
            final File file = new File(tmp.getRoot(), "area.shp");
            final Map<String, Object> params = map("vectorFile", file);
            final SourceUI ui = read(params, p);
            cycle(ui);
            assertEquals(file, params.get("vectorFile"));
            assertNull(params.get("pixelRegion"));
            assertTrue(OperatorUiLifecycleTest.<AbstractButton>field(ui, "vectorFileRadio").isSelected());
            assertEquals(UIValidation.State.OK, state(ui));

            OperatorUiLifecycleTest.<AbstractButton>field(ui, "pixelCoordRadio").doClick();
            cycle(ui);
            assertNull("ReadOp prefers it to the pixel region", params.get("vectorFile"));
            assertNull("the whole product, whatever its size", params.get("pixelRegion"));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void readReportsMissingBands() throws Exception {
        final Product p = geocoded("p", true, "x", "y");
        onEdt(() -> {
            final Map<String, Object> params = map("bandNames", new String[]{"a"});
            final SourceUI ui = read(params, p);
            cycle(ui);
            assertArrayEquals(new String[]{"a"}, (String[]) params.get("bandNames"));
            assertEquals(UIValidation.State.ERROR, state(ui));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void readRefusesAProductWithoutAFile() throws Exception {
        final Product saved = geocoded("saved", true, "a");
        final Product unsaved = product("unsaved", 10, 10, "a");
        onEdt(() -> {
            final Map<String, Object> params = map();
            final SourceUI ui = read(params, saved, unsaved);
            assertEquals(saved.getFileLocation(), params.get("file"));
            ui.sourceProductSelector.setSelectedProduct(unsaved);
            ui.updateParameters();
            assertEquals(UIValidation.State.ERROR, state(ui));
            assertNull("not the file of the other product", params.get("file"));
            ui.sourceProductSelector.setSelectedProduct(saved);
            assertEquals(saved.getFileLocation(), params.get("file"));
            assertEquals(UIValidation.State.OK, state(ui));
        });
    }

    // ---- Write

    private TargetUI write(final Map<String, Object> params) {
        final TargetUI ui = new TargetUI();
        ui.CreateOpTab("Write", params, new Context());
        return ui;
    }

    private static String targetOf(final Map<String, Object> params) {
        return ((File) params.get("file")).getName();
    }

    @Test
    @STTM("SNAP-4409")
    public void automaticTargetNameFollowsTheSource() throws Exception {
        onEdt(() -> {
            // without a name, with the default name, and with the name of the product the graph was saved with
            for (String saved : new String[]{null, "target.dim", "a.dim"}) {
                final Map<String, Object> params = map();
                if (saved != null) {
                    params.put("file", new File(tmp.getRoot(), saved));
                }
                final TargetUI ui = write(params);
                final Product a = product("a", 10, 10, "x");
                connect(ui, a);
                assertEquals("a.dim", targetOf(params));
                a.dispose();
                ui.updateParameters();
                ui.setSourceProducts(null);
                ui.updateParameters();
                assertEquals("a.dim", targetOf(params));
                connect(ui, product("b", 10, 10, "x"));
                assertEquals("b.dim", targetOf(params));
            }
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void givenTargetNameIsKept() throws Exception {
        onEdt(() -> {
            final Map<String, Object> params = map("file", new File(tmp.getRoot(), "result_1.5.dim"));
            final TargetUI ui = write(params);
            connect(ui, product("a", 10, 10, "x"));
            connect(ui, product("b", 10, 10, "x"));
            assertEquals("result_1.5.dim", targetOf(params));
            ui.targetProductSelector.getModel().setProductName("typed");
            connect(ui, product("c", 10, 10, "x"));
            assertEquals("typed.dim", targetOf(params));
            assertEquals(tmp.getRoot(), ((File) params.get("file")).getParentFile());
            // also if the default name is typed
            ui.targetProductSelector.getModel().setProductName("target");
            connect(ui, product("d", 10, 10, "x"));
            assertEquals("target.dim", targetOf(params));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void aBatchHasOneTargetPerProduct() throws Exception {
        onEdt(() -> {
            final Map<String, Object> params = map("file", new File(tmp.getRoot(), "result.dim"));
            final TargetUI ui = write(params);
            params.remove("file");      // done by the batch dialog after loading the graph
            connect(ui, product("a", 10, 10, "x"));
            assertEquals("a.dim", targetOf(params));
            connect(ui, product("b", 10, 10, "x"));
            assertEquals("b.dim", targetOf(params));

            ui.setNamePerProduct(true);
            ui.targetProductSelector.getModel().setProductName("typed");
            connect(ui, product("c", 10, 10, "x"));
            assertEquals("c.dim", targetOf(params));
        });
    }

    // ---- BandMaths

    private static BandMathsOp.BandDescriptor descriptor(final String name, final String expression) {
        final BandMathsOp.BandDescriptor d = new BandMathsOp.BandDescriptor();
        d.name = name;
        d.type = "float32";
        d.expression = expression;
        return d;
    }

    private static BandMathsOp.Variable variable(final String name, final String type, final String value) {
        final BandMathsOp.Variable v = new BandMathsOp.Variable();
        v.name = name;
        v.type = type;
        v.value = value;
        return v;
    }

    private static BandMathsOpUI bandMaths(final Map<String, Object> params) {
        final BandMathsOpUI ui = new BandMathsOpUI();
        ui.CreateOpTab("BandMaths", params, null);
        return ui;
    }

    @Test
    @STTM("SNAP-4409")
    public void bandMathsKnowsVariablesAndSourcePrefixes() throws Exception {
        onEdt(() -> {
            final String expression = "flag && a < 5 ? k * a : n";
            final Map<String, Object> params = map(
                    "targetBandDescriptors", new BandMathsOp.BandDescriptor[]{descriptor("t", expression), descriptor("u", "a + 1")},
                    "variables", new BandMathsOp.Variable[]{variable("k", "float32", "2.5"), variable("n", "int32", "3"),
                            variable("flag", "boolean", "true")});
            final BandMathsOpUI ui = bandMaths(params);
            final Product a = product("a", 10, 10, "a");
            connect(ui, a);
            assertEquals(ui.validateParameters().getMsg(), UIValidation.State.OK, state(ui));
            a.dispose();
            ui.updateParameters();
            assertEquals("bands of a disposed product are unknown", UIValidation.State.OK, state(ui));
            connect(ui, product("b", 20, 20, "a"));
            final BandMathsOp.BandDescriptor[] bands = (BandMathsOp.BandDescriptor[]) params.get("targetBandDescriptors");
            assertEquals(2, bands.length);
            assertEquals(expression, bands[0].expression);
            assertNull(bands[0].noDataValue);

            final XppDomElement dom = new XppDomElement("parameters");
            ui.convertToDOM(dom);
            assertTrue(dom.toXml(), dom.toXml().contains("flag &amp;&amp; a &lt; 5"));

            connect(ui, product("c", 20, 20, "other"));
            assertEquals(UIValidation.State.ERROR, state(ui));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void bandMathsAcceptsNamedSources() throws Exception {
        onEdt(() -> {
            for (String expression : new String[]{"$sourceProduct.a + $sourceProduct.1.b", "$1.a + $2.b"}) {
                final BandMathsOpUI ui = bandMaths(map("targetBandDescriptors",
                        new BandMathsOp.BandDescriptor[]{descriptor("t", expression)}));
                connect(ui, product("p", 10, 10, "a"), product("q", 10, 10, "b"));
                assertEquals(ui.validateParameters().getMsg(), UIValidation.State.OK, state(ui));
            }
            final BandMathsOpUI ui = bandMaths(map("targetBandDescriptors",
                    new BandMathsOp.BandDescriptor[]{descriptor("t", "$sourceProduct.missing")}));
            connect(ui, product("p", 10, 10, "a"), product("q", 10, 10, "b"));
            assertEquals(UIValidation.State.ERROR, state(ui));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void bandMathsValidatesTheOtherBands() throws Exception {
        onEdt(() -> {
            final BandMathsOpUI ui = bandMaths(map("targetBandDescriptors",
                    new BandMathsOp.BandDescriptor[]{descriptor("t", "a"), descriptor("second", "nothing")}));
            connect(ui, product("p", 10, 10, "a"));
            assertEquals(UIValidation.State.ERROR, state(ui));
            assertTrue(ui.validateParameters().getMsg().contains("second"));
        });
    }

    // ---- generic UI and base class

    private static DomElement sourceBands(final BaseOperatorUI ui) throws Exception {
        final XppDomElement dom = new XppDomElement("parameters");
        ui.convertToDOM(dom);
        return dom.getChild("sourceBands");
    }

    @Test
    @STTM("SNAP-4409")
    public void defaultUiKeepsAllBands() throws Exception {
        onEdt(() -> {
            final Map<String, Object> params = map();
            final DefaultUI ui = new DefaultUI();
            ui.CreateOpTab("Subset", params, null);
            for (String band : new String[]{"a", "b"}) {
                connect(ui, product("p", 10, 10, band));
                assertNull(params.get("bandNames"));
                assertNull(sourceBands(ui).getValue());
                assertEquals(UIValidation.State.OK, state(ui));
            }
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void defaultUiKeepsTheRequestedBands() throws Exception {
        onEdt(() -> {
            final Map<String, Object> params = map("bandNames", new String[]{"a"});
            final DefaultUI ui = new DefaultUI();
            ui.CreateOpTab("Subset", params, null);
            connect(ui, product("p", 10, 10, "a", "b"));
            connect(ui, product("q", 10, 10, "x"));
            assertArrayEquals(new String[]{"a"}, (String[]) params.get("bandNames"));
            assertEquals(UIValidation.State.ERROR, state(ui));
            ui.setSourceProducts(null);
            ui.updateParameters();
            connect(ui, product("p", 10, 10, "a", "b"));
            assertArrayEquals(new String[]{"a"}, (String[]) params.get("bandNames"));
            assertEquals(UIValidation.State.OK, state(ui));
        });
    }

    /** a UI that does not set the defaults of missing parameters, like most operator UIs */
    private static class PlainUI extends DefaultUI {
        @Override
        protected void applyDefaultsForMissingParameters() {
        }
    }

    @Test
    @STTM("SNAP-4409")
    public void missingPrimitiveParametersGetTheirDefaults() throws Exception {
        onEdt(() -> {
            final PlainUI ui = new PlainUI();
            final Map<String, Object> params = map("subSamplingX", 2);
            ui.CreateOpTab("Subset", params, null);
            final XppDomElement dom = new XppDomElement("parameters");
            ui.convertToDOM(dom);
            assertEquals("2", dom.getChild("subSamplingX").getValue());
            assertEquals("the default, not 0", "1", dom.getChild("subSamplingY").getValue());
            assertEquals("the default, not false", "true", dom.getChild("copyMetadata").getValue());
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void productSetKeepsItsFiles() throws Exception {
        UiTestSupport.assumeDisplay();
        onEdt(() -> {
            final String[] files = {new File(tmp.getRoot(), "a.dim").getPath(), new File(tmp.getRoot(), "b,c.dim").getPath()};
            final Map<String, Object> params = map("fileList", files.clone());
            final ProductSetReaderOpUI ui = new ProductSetReaderOpUI();
            ui.CreateOpTab("ProductSet-Reader", params, new Context());
            connect(ui);
            ui.setSourceProducts(null);
            ui.updateParameters();
            assertArrayEquals(files, (String[]) params.get("fileList"));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void readWritesNoRegionForTheWholeProduct() throws Exception {
        final Product p = geocoded("p", true, "a");
        onEdt(() -> {
            final Map<String, Object> params = map();
            final SourceUI ui = read(params, p);
            cycle(ui);
            assertNull(params.get("pixelRegion"));
            OperatorUiLifecycleTest.<AbstractButton>field(ui, "geoCoordRadio").doClick();
            cycle(ui);
            assertNull(params.get("geometryRegion"));
            OperatorUiLifecycleTest.<AbstractButton>field(ui, "pixelCoordRadio").doClick();
            OperatorUiLifecycleTest.<JSpinner>field(ui, "pixelCoordWidthSpinner").setValue(12);
            cycle(ui);
            assertEquals(new Rectangle(0, 0, 12, 80), params.get("pixelRegion"));
            OperatorUiLifecycleTest.<JSpinner>field(ui, "pixelCoordWidthSpinner").setValue(100);
            cycle(ui);
            assertNull(params.get("pixelRegion"));
        });
    }

    // a product opened in SNAP is only a proposal for the missing input of a graph
    @Test
    @STTM("SNAP-4409")
    public void readWaitsForTheUserToReplaceAMissingInput() throws Exception {
        final Product p = geocoded("p", true, "a");
        onEdt(() -> {
            final File missing = new File("does/not/exist.dim");
            final Map<String, Object> params = map("file", missing);
            final Context context = new Context();
            final SourceUI ui = new SourceUI();
            ui.CreateOpTab("Read", params, context);
            context.productManager.addProduct(p);
            ui.updateParameters();
            assertEquals(missing, params.get("file"));
            assertEquals(UIValidation.State.ERROR, state(ui));
            ui.setSourceProduct(p);
            ui.updateParameters();
            assertEquals(p.getFileLocation(), params.get("file"));
            assertEquals("no empty entry left", 1, ui.sourceProductSelector.getProductNameComboBox().getItemCount());
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void missingParametersAreLeftOut() throws Exception {
        onEdt(() -> {
            final PlainUI ui = new PlainUI();
            final Map<String, Object> params = map("targetWidth", 10);
            ui.CreateOpTab("Resample", params, null);
            final XppDomElement dom = new XppDomElement("parameters");
            ui.convertToDOM(dom);
            assertEquals("10", dom.getChild("targetWidth").getValue());
            assertNull("an empty element would replace the default", dom.getChild("upsampling"));
            params.put("upsamplingMethod", null);       // cleared by the user
            final XppDomElement cleared = new XppDomElement("parameters");
            ui.convertToDOM(cleared);
            assertNotNull(cleared.getChild("upsampling"));
        });
    }

    // SubsetOp adds the reference band to the output
    @Test
    @STTM("SNAP-4409")
    public void subsetWritesAnAutomaticReferenceBandOnlyWithARegion() throws Exception {
        onEdt(() -> {
            final Map<String, Object> params = map("bandNames", new String[]{"b20"});
            final SubsetUI ui = subset(params);
            connect(ui, multiSize("p", "b10", "b20", "c10"));
            assertNull(params.get("referenceBand"));
            final XppDomElement config = new XppDomElement("parameters");
            ui.convertToDOM(config);
            assertNull("no region is not 0,0,0,0", config.getChild("region"));

            final JTextField width = field(ui, "width");
            assertEquals("the size of the requested band", "50", width.getText());
            width.setText("20");
            ui.updateParameters();
            assertEquals("b20", params.get("referenceBand"));
            assertEquals(new Rectangle(0, 0, 20, 50), params.get("region"));
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void subsetReportsInvalidInput() throws Exception {
        onEdt(() -> {
            final SubsetUI ui = subset(map("region", new Rectangle(1, 2, 30, 40)));
            connect(ui, product("p", 100, 100, "a"));
            assertFalse(ui.hasInvalidInput());
            OperatorUiLifecycleTest.<JTextField>field(ui, "regionX").setText("abc");
            assertTrue(ui.hasInvalidInput());

            final SubsetUI geo = subset(map("geoRegion", new org.locationtech.jts.io.WKTReader().read("POLYGON((0 0, 1 0, 1 1, 0 0))")));
            connect(geo, product("p", 100, 100, "a"));
            assertFalse(geo.hasInvalidInput());
            OperatorUiLifecycleTest.<javax.swing.text.JTextComponent>field(geo, "geoText").setText("POLYGON((1");
            assertTrue(geo.hasInvalidInput());
        });
    }

    // editors add transient properties, e.g. ExpressionEditor the source product
    @Test
    @STTM("SNAP-4409")
    public void transientPropertiesAreNotWritten() throws Exception {
        final DefaultUI ui = new DefaultUI();
        onEdt(() -> {
            ui.initializeOperatorUI("Subset", map("subSamplingX", 2));
            final Property property = Property.create("SOURCE_PRODUCT", Product.class, null, false);
            property.getDescriptor().setTransient(true);
            ui.getPropertySet().addProperty(property);
            final XppDomElement config = new XppDomElement("parameters");
            ui.convertToDOM(config);
            assertNull(config.getChild("SOURCE_PRODUCT"));
            assertEquals("2", config.getChild("subSamplingX").getValue());
        });
    }

    @Test
    @STTM("SNAP-4409")
    public void readKeepsItsOptionsWhenTheInputIsClosed() throws Exception {
        onEdt(() -> {
            final Product p = product("p", 100, 80, "a", "b");
            p.setFileLocation(tmp.newFile("p.dim"));
            final Rectangle region = new Rectangle(1, 2, 20, 30);
            final Map<String, Object> params = map("file", p.getFileLocation(), "useAdvancedOptions", true,
                    "bandNames", new String[]{"b"}, "pixelRegion", new Rectangle(region));
            final UiTestSupport.TestAppContext context = new UiTestSupport.TestAppContext();
            context.getProductManager().addProduct(p);
            final SourceUI ui = new SourceUI();
            ui.CreateOpTab("Read", params, context);
            ui.setSourceProduct(p);
            ui.updateParameters();
            assertEquals(ui.validateParameters().getMsg(), UIValidation.State.OK, state(ui));
            final Map<String, Object> expected = snapshot(params);

            context.getProductManager().removeProduct(p);
            assertEquals(UIValidation.State.ERROR, state(ui));
            final Product other = product("other", 50, 50, "x");
            other.setFileLocation(tmp.newFile("other.dim"));
            context.getProductManager().addProduct(other);
            ui.updateParameters();
            assertNull("another product is not selected", ui.sourceProductSelector.getSelectedProduct());
            assertEquals(UIValidation.State.ERROR, state(ui));
            assertEquals(expected, snapshot(params));

            context.getProductManager().addProduct(p);
            ui.sourceProductSelector.setSelectedProduct(p);
            ui.updateParameters();
            assertEquals(UIValidation.State.OK, state(ui));
            assertEquals(expected, snapshot(params));

            context.getProductManager().removeProduct(p);
            ui.dispose();
            ui.sourceProductSelector.setSelectedProduct(other);     // a file chosen while the dialog was closed
            context.getProductManager().removeProduct(other);
            assertNotEquals("no longer observed", other.getFileLocation(), OperatorUiLifecycleTest.<Object>field(ui, "missingFile"));
        });
    }

    // the band was chosen by the tab: it must not stay in the output when it is no longer needed
    @Test
    @STTM("SNAP-4409")
    public void subsetForgetsItsAutomaticReferenceBand() throws Exception {
        onEdt(() -> {
            final Product source = multiSize("p", "b10", "b20", "c10");
            final Map<String, Object> params = map("bandNames", new String[]{"b10", "c10"});
            final SubsetUI ui = subset(params);
            connect(ui, source);
            final javax.swing.JList<?> bands = field(ui, "bandList");
            final JTextField width = field(ui, "width");
            bands.setSelectedIndex(2);
            width.setText("20");
            ui.updateParameters();
            assertEquals("a requested band of the same size", "c10", params.get("referenceBand"));

            connect(ui, multiSize("p", "b10", "b20", "c10"));        // every validation initialises the graph
            bands.setSelectedIndex(1);
            for (String name : new String[]{"regionX", "regionY", "width", "height"}) {
                OperatorUiLifecycleTest.<JTextField>field(ui, name).setText("");
            }
            ui.updateParameters();
            assertArrayEquals(new String[]{"b20"}, (String[]) params.get("bandNames"));
            assertNull(params.get("region"));
            assertNull(params.get("referenceBand"));
        });
    }
}
