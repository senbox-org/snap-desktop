package org.esa.snap.rcp.spectrum;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.Product;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * @author Tonio Fincke
 */
public class SpectrumTopComponentTest {

    @Test
    @STTM("SNAP-4235")
    public void hidingSecondaryProductsRefreshesChartAndPreservesSelection() {
        SpectrumTopComponent component = mock(SpectrumTopComponent.class);
        Product primary = new Product("primary", "test", 1, 1);
        Product second = new Product("second", "test", 1, 1);
        Product third = new Product("third", "test", 1, 1);
        Product fourth = new Product("fourth", "test", 1, 1);
        List<Product> all = List.of(primary, second, third, fourth);
        when(component.getCurrentProduct()).thenReturn(primary);
        SpectrumProductSelection selection = new SpectrumProductSelection();
        selection.setPrimaryProduct(primary);
        selection.applySelection(all.subList(1, 4), all.subList(1, 4));
        when(component.getProductSelection()).thenReturn(selection);
        when(component.showSecondaryProductSpectra()).thenReturn(true);
        when(component.getDisplayedProducts()).thenCallRealMethod();
        doCallRealMethod().when(component).selectSecondaryProduct();

        assertEquals(all, component.getDisplayedProducts());
        when(component.showSecondaryProductSpectra()).thenReturn(false);
        component.selectSecondaryProduct();

        verify(component).recreateChart();
        assertEquals(List.of(primary), component.getDisplayedProducts());
        when(component.showSecondaryProductSpectra()).thenReturn(true);
        assertEquals(all, component.getDisplayedProducts());
    }

    @Test
    @STTM("SNAP-4235")
    public void displayedProductsRequireAPrimaryProductAndIncludeItOnlyOnce() {
        SpectrumTopComponent component = mock(SpectrumTopComponent.class);
        Product primary = new Product("primary", "test", 1, 1);
        Product secondary = new Product("secondary", "test", 1, 1);
        when(component.getDisplayedProducts()).thenCallRealMethod();
        when(component.showSecondaryProductSpectra()).thenReturn(true);
        SpectrumProductSelection selection = new SpectrumProductSelection();
        when(component.getProductSelection()).thenReturn(selection);

        assertTrue(component.getDisplayedProducts().isEmpty());
        selection.setPrimaryProduct(primary);
        selection.applySelection(List.of(secondary), List.of(secondary));
        assertEquals(List.of(primary, secondary), component.getDisplayedProducts());
    }
}
