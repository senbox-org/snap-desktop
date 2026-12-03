package org.esa.snap.worldwind;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductManager;
import org.junit.Test;
import org.openide.util.lookup.Lookups;

import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenuItem;
import javax.swing.SwingUtilities;
import java.awt.event.ActionEvent;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ShowInWorldWindActionTest {

    /**
     * Stands for the WorldWind Analysis View's window.
     */
    private static class StubView implements ShowInWorldWindAction.ViewOpener {
        boolean open;
        int opened;

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void open() {
            open = true;
            opened++;
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testToggleMultiSelection() throws Exception {
        final ProductManager productManager = new ProductManager();
        final Product a = new Product("a", "T", 10, 10);
        final Product b = new Product("b", "T", 10, 10);
        productManager.addProduct(a);
        productManager.addProduct(b);
        final ProductVisibility visibility = new ProductVisibility(productManager);
        visibility.setVisible(List.of(b), false);

        final StubView view = new StubView();
        view.open = true;
        final ShowInWorldWindAction action = new ShowInWorldWindAction(Lookups.fixed(a, b), visibility, view);
        final JMenuItem[] item = new JMenuItem[1];
        SwingUtilities.invokeAndWait(() -> item[0] = action.getPopupPresenter());
        assertTrue(item[0] instanceof JCheckBoxMenuItem);
        assertEquals("Show in WorldWind Analysis View", item[0].getText());
        assertFalse("one of the products is hidden", item[0].isSelected());

        SwingUtilities.invokeAndWait(() -> action.actionPerformed(new ActionEvent(item[0], 0, null)));
        assertTrue(visibility.isVisible(a));
        assertTrue(visibility.isVisible(b));
        SwingUtilities.invokeAndWait(() -> item[0] = action.getPopupPresenter());
        assertTrue(item[0].isSelected());

        // all shown: the action hides them all
        SwingUtilities.invokeAndWait(() -> action.actionPerformed(new ActionEvent(item[0], 0, null)));
        assertFalse(visibility.isVisible(a));
        assertFalse(visibility.isVisible(b));
    }

    @Test
    @STTM("SNAP-4380")
    public void testShowingOpensTheView() throws Exception {
        final ProductManager productManager = new ProductManager();
        final Product a = new Product("a", "T", 10, 10);
        productManager.addProduct(a);
        final ProductVisibility visibility = new ProductVisibility(productManager);
        final StubView view = new StubView();
        final ShowInWorldWindAction action = new ShowInWorldWindAction(Lookups.fixed(a), visibility, view);
        final JMenuItem[] item = new JMenuItem[1];
        SwingUtilities.invokeAndWait(() -> item[0] = action.getPopupPresenter());
        // shown by default, but nothing is shown while the view is closed: not ticked
        assertFalse(item[0].isSelected());

        // the view is closed: choosing the item opens it with the product shown, rather than hiding the product
        SwingUtilities.invokeAndWait(() -> action.actionPerformed(new ActionEvent(item[0], 0, null)));
        assertEquals(1, view.opened);
        assertTrue(view.isOpen());
        assertTrue(visibility.isVisible(a));
        SwingUtilities.invokeAndWait(() -> item[0] = action.getPopupPresenter());
        assertTrue("open and shown: ticked", item[0].isSelected());

        // open and shown: unticking hides, without bringing the view forward
        SwingUtilities.invokeAndWait(() -> action.actionPerformed(new ActionEvent(item[0], 0, null)));
        assertFalse(visibility.isVisible(a));
        assertEquals(1, view.opened);

        // ticking shows it again and brings the view forward
        SwingUtilities.invokeAndWait(() -> action.actionPerformed(new ActionEvent(item[0], 0, null)));
        assertTrue(visibility.isVisible(a));
        assertEquals(2, view.opened);
    }

    @Test
    @STTM("SNAP-4380")
    public void testNotTickedWhenWorldWindCouldNotBeInitialised() {
        // the view is open but shows a message instead of a globe (no OpenGL): no product is shown
        final WWAnalysisToolView failed = org.mockito.Mockito.mock(WWAnalysisToolView.class);
        assertFalse(ShowInWorldWindAction.showsProducts(true, failed));
        final WWAnalysisToolView working = org.mockito.Mockito.mock(WWAnalysisToolView.class);
        org.mockito.Mockito.when(working.getWwd()).thenReturn(
                org.mockito.Mockito.mock(gov.nasa.worldwind.awt.WorldWindowGLCanvas.class));
        assertTrue(ShowInWorldWindAction.showsProducts(true, working));
        assertFalse("closed", ShowInWorldWindAction.showsProducts(false, working));
        assertFalse("not created", ShowInWorldWindAction.showsProducts(false, null));
    }
}
