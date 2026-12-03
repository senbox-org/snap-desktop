package org.esa.snap.worldwind;

import com.bc.ceres.annotation.STTM;
import gov.nasa.worldwind.WorldWindow;
import org.junit.Assume;
import org.junit.Test;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

public class ExternalDataPanelTest {

    @Test
    @STTM("SNAP-4380")
    public void testWmsDialogIsOwnedByTheViewsCurrentWindow() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        final ExternalDataPanel externalData = new ExternalDataPanel(mock(WorldWindow.class));
        final JFrame first = new JFrame();
        final JFrame second = new JFrame();
        final WmsBrowserDialog[] dialogs = new WmsBrowserDialog[3];
        final Container[] contents = new Container[2];
        try {
            SwingUtilities.invokeAndWait(() -> {
                externalData.showWmsDialog(first);
                dialogs[0] = externalData.getWmsDialog();
                contents[0] = dialogs[0].getContentPane();
                dialogs[0].setVisible(false);
                // the view floated: the dialog opens over its new window, with the servers connected so far
                externalData.showWmsDialog(second);
                dialogs[1] = externalData.getWmsDialog();
                contents[1] = dialogs[1].getContentPane();
                externalData.showWmsDialog(second);
                dialogs[2] = externalData.getWmsDialog();
            });
            assertSame(first, dialogs[0].getOwner());
            assertNotSame(dialogs[0], dialogs[1]);
            assertSame(second, dialogs[1].getOwner());
            assertTrue(dialogs[1].isVisible());
            assertFalse("the old dialog is disposed", dialogs[0].isDisplayable());
            assertSame("its servers and layers are kept", contents[0], contents[1]);
            assertSame("same window, same dialog", dialogs[1], dialogs[2]);
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (externalData.getWmsDialog() != null) {
                    externalData.getWmsDialog().dispose();
                }
                first.dispose();
                second.dispose();
            });
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testIsAControllerNotAShownPanel() {
        // its actions are offered by the toolbar; a panel of buttons was never shown
        assertFalse(Component.class.isAssignableFrom(ExternalDataPanel.class));
    }

    @Test
    @STTM("SNAP-4380")
    public void testDialogMovedToAnotherWindowIsReleased() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        final ExternalDataPanel externalData = new ExternalDataPanel(mock(WorldWindow.class));
        final JFrame first = new JFrame();
        final JFrame second = new JFrame();
        final java.lang.ref.WeakReference<?>[] old = new java.lang.ref.WeakReference<?>[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                externalData.showWmsDialog(first);
                old[0] = new java.lang.ref.WeakReference<>(externalData.getWmsDialog());
                externalData.getWmsDialog().setVisible(false);
                externalData.showWmsDialog(second);
                externalData.getWmsDialog().setVisible(false);
            });
            // the moved content (its Connect button among it) must not keep the first dialog
            for (int i = 0; i < 20 && old[0].get() != null; i++) {
                System.gc();
                SwingUtilities.invokeAndWait(() -> { });
                Thread.sleep(50);
            }
            assertTrue("the first dialog is released", old[0].get() == null);
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (externalData.getWmsDialog() != null) {
                    externalData.getWmsDialog().dispose();
                }
                first.dispose();
                second.dispose();
            });
        }
    }
}
