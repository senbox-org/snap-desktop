package org.esa.snap.rcp.spectrum;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.Product;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.junit.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;

import java.util.List;

import static org.junit.Assert.*;

/**
 * @author Sabine Embacher
 */
public class SpectrumProductSelectionTest {

    private final SpectrumProductSelection selection = new SpectrumProductSelection();

    @Test
    @STTM("SNAP-4235")
    public void switchesRolesWithoutDuplicatingTheNewPrimary() throws Exception {
        Product a = product("A", 0);
        Product b = product("B", 2);
        Product c = product("C", 4);
        Product d = product("D", 6);
        select(a, b, c, d);

        selection.setPrimaryProduct(b);

        assertEquals(List.of(a, b, c, d), selection.getSelectedProducts());
        assertEquals(List.of(b, a, c, d), selection.getDisplayedProducts(true));
        assertNull(selection.getProductIntersection(b));
        assertNotNull(selection.getProductIntersection(a));
    }

    @Test
    @STTM("SNAP-4235")
    public void recalculatesIntersectionOutsidePreviousPrimary() throws Exception {
        Product a = product("A", 0);
        Product b = product("B", 5);
        Product c = product("C", 7);
        select(a, b, c);
        Geometry point = new GeometryFactory().createPoint(new Coordinate(12, 5));
        assertFalse(selection.getProductIntersection(c).covers(point));

        selection.setPrimaryProduct(b);

        assertTrue(selection.getProductIntersection(c).covers(point));
    }

    @Test
    @STTM("SNAP-4235")
    public void addsNewPrimaryOverlappingOnlyAPreviousSecondary() throws Exception {
        Product a = product("A", 0);
        Product b = product("B", 5);
        Product c = product("C", 12);
        select(a, b);

        selection.setPrimaryProduct(c);

        assertEquals(List.of(a, b, c), selection.getSelectedProducts());
        assertEquals(List.of(c, b), selection.getDisplayedProducts(true));
        selection.setPrimaryProduct(b);
        assertEquals(List.of(b, a, c), selection.getDisplayedProducts(true));
    }

    @Test
    @STTM("SNAP-4235")
    public void overlapWithPreviousPrimaryAloneDoesNotExtendSelection() throws Exception {
        Product a = product("A", 5);
        Product b = product("B", 0);
        Product c = product("C", 12);
        select(a, b);
        selection.setPrimaryProduct(c);
        assertEquals(List.of(a, b), selection.getSelectedProducts());
        assertEquals(List.of(c, a), selection.getDisplayedProducts(true));
    }

    @Test
    @STTM("SNAP-4235")
    public void isolatedPrimaryDoesNotChangeSelectionAndSwitchingBackRestoresIt() throws Exception {
        Product a = product("A", 0);
        Product b = product("B", 4);
        Product c = product("C", 30);
        select(a, b);
        selection.setPrimaryProduct(c);
        assertEquals(List.of(c), selection.getDisplayedProducts(true));
        assertEquals(List.of(a, b), selection.getSelectedProducts());
        assertFalse(selection.hasCompatibleProducts(new Product[]{a, b, c}));
        selection.setPrimaryProduct(a);
        assertEquals(List.of(a, b), selection.getDisplayedProducts(true));
    }

    @Test
    @STTM("SNAP-4235")
    public void chooserCanDeselectAddedProductWithoutLosingHiddenSelection() throws Exception {
        Product a = product("A", 0);
        Product b = product("B", 5);
        Product c = product("C", 7);
        Product d = product("D", -7);
        select(a, b, d);
        selection.setPrimaryProduct(c);
        selection.setPrimaryProduct(b);
        Product[] open = {a, b, c, d};
        assertTrue(selection.hasCompatibleProducts(open));
        List<Product> offered = selection.getCompatibleProducts(open);
        assertEquals(List.of(a, c), offered);
        selection.applySelection(offered, List.of(a));

        assertEquals(List.of(a, b, d), selection.getSelectedProducts());
        selection.setPrimaryProduct(a);
        assertEquals(List.of(a, b, d), selection.getDisplayedProducts(true));
    }

    @Test
    @STTM("SNAP-4235")
    public void canDeselectLastSecondary() throws Exception {
        Product a = product("A", 0);
        Product b = product("B", 5);
        select(a, b);
        selection.applySelection(List.of(b), List.of());
        assertEquals(List.of(a), selection.getSelectedProducts());
        assertEquals(List.of(a), selection.getDisplayedProducts(true));
        assertNull(selection.getProductIntersection(b));
    }

    @Test
    @STTM("SNAP-4235")
    public void hidingSecondariesDoesNotChangeSelection() throws Exception {
        Product a = product("A", 0);
        Product b = product("B", 2);
        select(a, b);
        assertEquals(List.of(a), selection.getDisplayedProducts(false));
        assertEquals(List.of(a, b), selection.getDisplayedProducts(true));
    }

    @Test
    @STTM("SNAP-4235")
    public void removingSecondaryClearsItsIntersection() throws Exception {
        Product a = product("A", 0);
        Product b = product("B", 2);
        select(a, b);
        assertNotNull(selection.getProductIntersection(b));
        selection.removeProduct(b);
        assertNull(selection.getProductIntersection(b));
        assertEquals(List.of(a), selection.getSelectedProducts());
    }

    @Test
    @STTM("SNAP-4235")
    public void missingPrimaryHidesProductsAndPreservesSelection() throws Exception {
        Product a = product("A", 0);
        Product b = product("B", 2);
        select(a, b);
        selection.setPrimaryProduct(null);
        assertTrue(selection.getDisplayedProducts(true).isEmpty());
        assertEquals(List.of(a, b), selection.getSelectedProducts());
        selection.setPrimaryProduct(b);
        assertEquals(List.of(b, a), selection.getDisplayedProducts(true));
        selection.removeProduct(b);
        assertNull(selection.getPrimaryProduct());
        assertEquals(List.of(a), selection.getSelectedProducts());
    }

    @Test
    @STTM("SNAP-4235")
    public void alignedProductsNeedNoIntersectionGeometry() throws Exception {
        Product a = product("A", 0);
        Product b = product("B", 0);
        select(a, b);
        assertEquals(List.of(b), selection.getSecondaryProducts());
        assertNull(selection.getProductIntersection(b));
    }

    private void select(Product primary, Product... secondaries) {
        selection.setPrimaryProduct(primary);
        selection.applySelection(List.of(secondaries), List.of(secondaries));
    }

    private static Product product(String name, double west) throws Exception {
        Product product = new Product(name, "test", 100, 100);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 100,
                west, 10, 0.1, 0.1, 0, 0));
        return product;
    }
}
