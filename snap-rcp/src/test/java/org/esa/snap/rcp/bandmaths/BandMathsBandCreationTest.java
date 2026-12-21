package org.esa.snap.rcp.bandmaths;

import com.bc.ceres.annotation.STTM;
import com.bc.ceres.core.ProgressMonitor;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.VirtualBand;
import org.esa.snap.core.dataop.barithm.BandMathsVector;
import org.esa.snap.core.dataop.barithm.BandMathsVectorManager;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.util.List;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;


public class BandMathsBandCreationTest {


    @Test
    @STTM("SNAP-4335")
    public void createsVirtualBandsWithScalarExpressions() throws Exception {
        Product product = createProduct();
        List<Band> bands = BandMathsDialog.createBands(product, new Product[]{product}, "[B1, B2] * 2", "result", true, (band, mask) -> band.setValidPixelExpression(mask));

        assertEquals(2, bands.size());
        assertEquals("result_1", bands.get(0).getName());
        assertEquals("result_2", bands.get(1).getName());

        for (int i = 0; i < bands.size(); i++) {
            assertTrue(bands.get(i) instanceof VirtualBand);
            String expression = ((VirtualBand) bands.get(i)).getExpression();
            assertFalse(product.parseExpression(expression).isV());

            float[] values = new float[2];
            bands.get(i).readPixels(0, 0, 2, 1, values, ProgressMonitor.NULL);
            assertArrayEquals(i == 0 ? new float[]{2, 4} : new float[]{6, 8}, values, 0.00001f);
        }
    }

    @Test
    @STTM("SNAP-4335")
    public void createsComputedBandsAndPreservesScalarName() throws Exception {
        Product product = createProduct();
        List<Band> vector = BandMathsDialog.createBands(product, new Product[]{product}, "[B1, B2] + 1", "result", false, (band, mask) -> {});
        assertFalse(vector.get(0) instanceof VirtualBand);

        float[] values = new float[2];
        vector.get(1).readPixels(0, 0, 2, 1, values, ProgressMonitor.NULL);
        assertArrayEquals(new float[]{4, 5}, values, 0.00001f);

        List<Band> scalar = BandMathsDialog.createBands(product, new Product[]{product}, "B1 + 1", "single", true, (band, mask) -> {});
        assertEquals("single", scalar.get(0).getName());
        assertEquals("B1 + 1", ((VirtualBand) scalar.get(0)).getExpression());
    }

    @Test
    @STTM("SNAP-4335")
    public void savedVectorIsStoredAsIndependentScalarVirtualBands() throws Exception {
        BandMathsVectorManager manager = mock(BandMathsVectorManager.class);
        when(manager.getAll()).thenReturn(List.of(new BandMathsVector("test_vector", List.of("B1", "B2"))));

        try (MockedStatic<BandMathsVectorManager> provider = mockStatic(BandMathsVectorManager.class)) {
            provider.when(BandMathsVectorManager::getInstance).thenReturn(manager);
            Product product = createProduct();
            List<Band> bands = BandMathsDialog.createBands(product, new Product[]{product}, "test_vector * 2", "result", true, (band, mask) -> {});
            when(manager.getAll()).thenReturn(List.of());

            for (Band band : bands) {
                String expression = ((VirtualBand) band).getExpression();
                assertFalse(expression.contains("test_vector"));
                assertFalse(product.parseExpression(expression).isV());
            }
        }
    }

    @Test
    @STTM("SNAP-4335")
    public void rejectsNameCollisionBeforeAddingAnyBands() {
        Product product = createProduct();
        product.addBand("result_2", ProductData.TYPE_FLOAT32);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> BandMathsDialog.createBands(product, new Product[]{product}, "[B1, B2]", "result", true, (band, mask) -> {}));

        assertTrue(error.getMessage().contains("result_2"));
        assertNull(product.getBand("result_1"));
    }

    @Test
    @STTM("SNAP-4335")
    public void determinesRasterSizeForEachComponent() throws Exception {
        Product product = createProduct();
        Band smaller = new Band("small", ProductData.TYPE_FLOAT32, 1, 1);
        smaller.setData(ProductData.createInstance(new float[]{5}));
        product.addBand(smaller);
        List<Band> bands = BandMathsDialog.createBands(product, new Product[]{product}, "[B1, small]", "result", true, (band, mask) -> {});

        assertEquals(2, bands.get(0).getRasterWidth());
        assertEquals(1, bands.get(1).getRasterWidth());
    }

    @Test
    @STTM("SNAP-4335")
    public void preservesValidityMasksPerVirtualBand() throws Exception {
        Product product = createProduct();
        product.getBand("B1").setValidPixelExpression("B1 > 0");
        product.getBand("B2").setValidPixelExpression("B2 > 1");
        List<Band> bands = BandMathsDialog.createBands(product, new Product[]{product}, "[B1, B2]", "result", true, Band::setValidPixelExpression);

        assertEquals("B1 > 0", bands.get(0).getValidPixelExpression());
        assertEquals("B2 > 1", bands.get(1).getValidPixelExpression());
    }

    @Test
    @STTM("SNAP-4335")
    public void removesPreviouslyCreatedBandsIfCreationFails() {
        Product product = createProduct();

        assertThrows(IllegalStateException.class, () -> BandMathsDialog.createBands(product, new Product[]{product}, "[B1, B2]", "result", true, (band, mask) -> { if (band.getName().endsWith("_2")) throw new IllegalStateException(); }));
        assertNull(product.getBand("result_1"));
        assertNull(product.getBand("result_2"));
    }

    private static Product createProduct() {
        Product product = new Product("source", "type", 2, 1);
        product.addBand("B1", ProductData.TYPE_FLOAT32).setData(ProductData.createInstance(new float[]{1, 2}));
        product.addBand("B2", ProductData.TYPE_FLOAT32).setData(ProductData.createInstance(new float[]{3, 4}));
        return product;
    }
}
