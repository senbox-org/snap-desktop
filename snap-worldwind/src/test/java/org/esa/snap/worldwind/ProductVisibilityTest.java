package org.esa.snap.worldwind;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductManager;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ProductVisibilityTest {

    @Test
    @STTM("SNAP-4380")
    public void testDefaultVisibleAndListenerFires() {
        final ProductManager productManager = new ProductManager();
        final Product a = new Product("a", "T", 10, 10);
        final Product b = new Product("b", "T", 10, 10);
        productManager.addProduct(a);
        productManager.addProduct(b);
        final ProductVisibility visibility = new ProductVisibility(productManager);

        assertTrue(visibility.isVisible(a));
        assertTrue(visibility.isVisible(b));

        final List<Object[]> events = new ArrayList<>();
        final BiConsumer<Product, Boolean> listener = (p, v) -> events.add(new Object[]{p, v});
        visibility.addListener(listener);

        visibility.setVisible(List.of(a, b), false);
        assertFalse(visibility.isVisible(a));
        assertFalse(visibility.isVisible(b));
        assertEquals(2, events.size());
        assertSame(a, events.get(0)[0]);
        assertEquals(Boolean.FALSE, events.get(0)[1]);

        // no event for a product whose state does not change
        visibility.setVisible(List.of(a), false);
        assertEquals(2, events.size());

        visibility.setVisible(List.of(a), true);
        assertTrue(visibility.isVisible(a));
        assertFalse(visibility.isVisible(b));
        assertEquals(3, events.size());
        assertEquals(Boolean.TRUE, events.get(2)[1]);

        visibility.removeListener(listener);
        visibility.setVisible(List.of(b), true);
        assertEquals(3, events.size());
    }

    @Test
    @STTM("SNAP-4380")
    public void testForgetsRemovedProducts() {
        final ProductManager productManager = new ProductManager();
        final Product a = new Product("a", "T", 10, 10);
        productManager.addProduct(a);
        final ProductVisibility visibility = new ProductVisibility(productManager);

        visibility.setVisible(List.of(a), false);
        assertEquals(1, visibility.getHiddenCount());

        productManager.removeProduct(a);
        assertEquals("a closed product is not kept alive", 0, visibility.getHiddenCount());
        assertTrue(visibility.isVisible(a));
    }

    @Test
    @STTM("SNAP-4380")
    public void testRemovedProductIsNotHiddenAgain() {
        // e.g. a Layers popup row of a product closed while the popup is open
        final ProductManager productManager = new ProductManager();
        final Product a = new Product("a", "T", 10, 10);
        productManager.addProduct(a);
        final ProductVisibility visibility = new ProductVisibility(productManager);
        final java.util.List<Product> told = new java.util.ArrayList<>();
        visibility.addListener((product, visible) -> told.add(product));
        productManager.removeProduct(a);

        visibility.setVisible(List.of(a), false);
        assertEquals("a closed product is not kept alive", 0, visibility.getHiddenCount());
        assertTrue(told.isEmpty());
    }
}
