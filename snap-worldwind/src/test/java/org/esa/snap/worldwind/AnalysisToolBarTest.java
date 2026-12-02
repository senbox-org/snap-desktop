package org.esa.snap.worldwind;

import com.bc.ceres.annotation.STTM;
import gov.nasa.worldwind.awt.WorldWindowGLCanvas;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.worldwind.layers.BaseLayer;
import org.esa.snap.worldwind.layers.DefaultProductLayer;
import org.esa.snap.worldwind.layers.ProductImageLayer;
import org.esa.snap.worldwind.layers.WWLayer;
import gov.nasa.worldwind.event.RenderingListener;
import org.junit.Assume;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.GraphicsEnvironment;
import java.awt.event.HierarchyEvent;
import java.awt.event.MouseEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

public class AnalysisToolBarTest {

    /**
     * A layer with a control panel, as the pins and vector data layers.
     */
    private static class ControlledLayer extends BaseLayer implements WWLayer {
        final JPanel panel = new JPanel();

        ControlledLayer(final String name) {
            setName(name);
        }

        @Override
        public Suitability getSuitability(final Product product) {
            return Suitability.SUITABLE;
        }

        @Override
        public void addProduct(final Product product, final WorldWindowGLCanvas wwd) {
        }

        @Override
        public void removeProduct(final Product product) {
        }

        @Override
        public JPanel getControlPanel(final WorldWindowGLCanvas wwd) {
            return panel;
        }
    }

    private static List<String> buttonNames(final AnalysisToolBar toolBar) {
        final List<String> names = new ArrayList<>();
        for (Component component : toolBar.getComponents()) {
            if (component instanceof AbstractButton) {
                names.add(component.getName());
            }
        }
        return names;
    }

    private static AnalysisToolBar create(final List<WWLayer> layers, final boolean debugOverlay) throws Exception {
        final DefaultProductLayer productLayer = new DefaultProductLayer();
        final ProductImageLayer imageLayer = new ProductImageLayer();
        final List<WWLayer> all = new ArrayList<>();
        all.add(productLayer);
        all.add(imageLayer);
        all.addAll(layers);
        final AnalysisToolBar[] toolBar = new AnalysisToolBar[1];
        SwingUtilities.invokeAndWait(() -> toolBar[0] = new AnalysisToolBar(null, productLayer, imageLayer,
                                                                             new GlobeCursorSync(), all, debugOverlay));
        return toolBar[0];
    }

    @Test
    @STTM("SNAP-4380")
    public void testButtonsInOrder() throws Exception {
        final AnalysisToolBar toolBar = create(List.of(new ControlledLayer("Pins")), false);

        assertFalse(toolBar.isFloatable());
        // the product layer's opacity slider is in the layers popup, so the product layer gets no button
        assertEquals(List.of(AnalysisToolBar.LAYERS, AnalysisToolBar.SYNC_CURSOR, AnalysisToolBar.MEASURE,
                             AnalysisToolBar.ADD_DATA, AnalysisToolBar.EXAGGERATION, AnalysisToolBar.FLY_TO,
                             AnalysisToolBar.TOUR, AnalysisToolBar.SCREENSHOT,
                             AnalysisToolBar.LAYER_CONTROL_PREFIX + "Pins"),
                     buttonNames(toolBar));

        // the exaggeration button has its own terrain icon, not a zoom magnifier
        final AbstractButton exaggeration = toolBar.getButton(AnalysisToolBar.EXAGGERATION);
        assertNotNull(exaggeration.getIcon());
        assertEquals(24, exaggeration.getIcon().getIconWidth());

        // the tour button: a movie camera, off until a product with a boundary is selected
        final AbstractButton tourButton = toolBar.getButton(AnalysisToolBar.TOUR);
        assertNotNull(tourButton.getIcon());
        assertFalse(tourButton.isEnabled());
        toolBar.setTourAvailable(true);
        assertTrue(tourButton.isEnabled());

        // during a tour the globe shows, also under the mouse, until it is pressed
        final javax.swing.Icon cameraIcon = tourButton.getIcon();
        final javax.swing.Icon cameraRollover = tourButton.getRolloverIcon();
        assertNotNull(cameraRollover);
        toolBar.showTourState(true);
        assertTrue(tourButton.isEnabled());
        org.junit.Assert.assertNotSame(cameraIcon, tourButton.getIcon());
        org.junit.Assert.assertNotSame(cameraRollover, tourButton.getRolloverIcon());
        assertNotNull(tourButton.getRolloverIcon());
        toolBar.showTourState(false);
        org.junit.Assert.assertSame(cameraIcon, tourButton.getIcon());
        org.junit.Assert.assertSame(cameraRollover, tourButton.getRolloverIcon());

        final AnalysisToolBar withDebug = create(List.of(new ControlledLayer("Pins")), true);
        final List<String> names = buttonNames(withDebug);
        assertEquals(AnalysisToolBar.DEBUG_OVERLAY, names.get(names.size() - 1));
        assertEquals(10, names.size());
    }

    @Test
    @STTM("SNAP-4380")
    public void testLayerControlButtonFollowsPanelVisibility() throws Exception {
        final ControlledLayer layer = new ControlledLayer("Wind");
        final AnalysisToolBar toolBar = create(List.of(layer), false);

        final AbstractButton button = toolBar.getButton(AnalysisToolBar.LAYER_CONTROL_PREFIX + "Wind");
        assertNotNull(button);
        assertEquals("Wind", button.getText());
        assertTrue(button.isVisible());

        SwingUtilities.invokeAndWait(() -> layer.panel.setVisible(false));
        // component events are posted to the event queue
        SwingUtilities.invokeAndWait(() -> { });
        assertFalse(button.isVisible());

        SwingUtilities.invokeAndWait(() -> layer.panel.setVisible(true));
        SwingUtilities.invokeAndWait(() -> { });
        assertTrue(button.isVisible());
    }

    @Test
    @STTM("SNAP-4380")
    public void testLayerControlButtonHiddenWhileLayerHasNothingToControl() throws Exception {
        // the Sentinel-1 OCN layer hides its panel until an OCN product is open: no "S-1 Level-2 OCN" button then
        final ControlledLayer layer = new ControlledLayer("S-1 Level-2 OCN");
        layer.panel.setVisible(false);
        final AnalysisToolBar toolBar = create(List.of(layer), false);

        final AbstractButton button = toolBar.getButton(AnalysisToolBar.LAYER_CONTROL_PREFIX + "S-1 Level-2 OCN");
        assertNotNull(button);
        assertFalse(button.isVisible());

        SwingUtilities.invokeAndWait(() -> layer.panel.setVisible(true));
        SwingUtilities.invokeAndWait(() -> { });
        assertTrue(button.isVisible());
    }

    @Test
    @STTM("SNAP-4380")
    public void testMeasureWindowStaysOpenOnOutsideClick() throws Exception {
        // the measure tool's window is a real window
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        final JPanel content = new JPanel();
        final PopupButton.WindowToggle toggle = new PopupButton.WindowToggle("measure", null, "Measure", "Measure",
                                                                             "Measure", () -> content);
        final JFrame frame = new JFrame();
        final JPanel globe = new JPanel();
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame.getContentPane().add(toggle.getButton(), BorderLayout.NORTH);
                frame.getContentPane().add(globe, BorderLayout.CENTER);
                frame.setSize(300, 200);
                frame.setVisible(true);
                toggle.getButton().doClick();
            });
            assertTrue(toggle.isShown());
            assertTrue(toggle.getButton().isSelected());

            // a click on the globe, as measuring needs
            SwingUtilities.invokeAndWait(() -> {
                final long now = System.currentTimeMillis();
                globe.dispatchEvent(new MouseEvent(globe, MouseEvent.MOUSE_PRESSED, now, 0, 10, 10, 1, false,
                                                   MouseEvent.BUTTON1));
                globe.dispatchEvent(new MouseEvent(globe, MouseEvent.MOUSE_RELEASED, now, 0, 10, 10, 1, false,
                                                   MouseEvent.BUTTON1));
                globe.dispatchEvent(new MouseEvent(globe, MouseEvent.MOUSE_CLICKED, now, 0, 10, 10, 1, false,
                                                   MouseEvent.BUTTON1));
            });
            SwingUtilities.invokeAndWait(() -> { });
            assertTrue("still open", toggle.isShown());
            assertTrue(toggle.getButton().isSelected());

            // the button closes it again
            SwingUtilities.invokeAndWait(() -> toggle.getButton().doClick());
            assertFalse(toggle.isShown());
            assertFalse(toggle.getButton().isSelected());

            // closing the window itself releases the button
            SwingUtilities.invokeAndWait(() -> toggle.getButton().doClick());
            assertTrue(toggle.isShown());
            SwingUtilities.invokeAndWait(() -> SwingUtilities.getWindowAncestor(content).setVisible(false));
            SwingUtilities.invokeAndWait(() -> { });
            assertFalse(toggle.getButton().isSelected());

            // the view closing disposes it
            SwingUtilities.invokeAndWait(() -> toggle.getButton().doClick());
            SwingUtilities.invokeAndWait(toggle::dispose);
            assertFalse(toggle.isShown());
            assertFalse(toggle.getButton().isSelected());
        } finally {
            SwingUtilities.invokeAndWait(frame::dispose);
        }
    }

    /**
     * Stands for the measure panel, which needs a canvas.
     */
    private static class StubMeasuring extends JPanel implements AnalysisToolBar.Measuring {
        boolean armed;

        @Override
        public JComponent getComponent() {
            return this;
        }

        @Override
        public boolean isArmed() {
            return armed;
        }

        @Override
        public void disarm() {
            armed = false;
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testWindowToggleReportsEveryHiding() throws Exception {
        final List<String> hidden = new ArrayList<>();
        final PopupButton.WindowToggle toggle = new PopupButton.WindowToggle("measure", null, "Measure", "Measure",
                                                                             "Measure", JPanel::new);
        toggle.setOnHide(() -> hidden.add("hidden"));
        // switched off before any window was made, e.g. when the view is hidden
        SwingUtilities.invokeAndWait(() -> toggle.setShown(false));
        assertEquals(1, hidden.size());
        SwingUtilities.invokeAndWait(toggle::dispose);
        assertEquals(2, hidden.size());
    }

    @Test
    @STTM("SNAP-4380")
    public void testClosingTheMeasureWindowStopsMeasuring() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        final StubMeasuring measuring = new StubMeasuring();
        final DefaultProductLayer productLayer = new DefaultProductLayer();
        final ProductImageLayer imageLayer = new ProductImageLayer();
        final AnalysisToolBar[] toolBar = new AnalysisToolBar[1];
        SwingUtilities.invokeAndWait(() -> toolBar[0] = new AnalysisToolBar(
                null, productLayer, imageLayer, new GlobeCursorSync(), List.of(productLayer, imageLayer), false,
                () -> measuring));
        final JFrame frame = new JFrame();
        try {
            final AbstractButton button = toolBar[0].getButton(AnalysisToolBar.MEASURE);
            SwingUtilities.invokeAndWait(() -> {
                frame.getContentPane().add(toolBar[0], BorderLayout.NORTH);
                frame.setSize(600, 200);
                frame.setVisible(true);
                button.doClick();
                measuring.armed = true;
            });
            assertTrue(toolBar[0].isMeasuring());

            // the window's own close button
            SwingUtilities.invokeAndWait(() -> SwingUtilities.getWindowAncestor(measuring).setVisible(false));
            SwingUtilities.invokeAndWait(() -> { });
            assertFalse("closing the window disarms", toolBar[0].isMeasuring());
            assertFalse(button.isSelected());

            // the toolbar button
            SwingUtilities.invokeAndWait(() -> {
                button.doClick();
                measuring.armed = true;
            });
            assertTrue(toolBar[0].isMeasuring());
            SwingUtilities.invokeAndWait(button::doClick);
            SwingUtilities.invokeAndWait(() -> { });
            assertFalse("toggling the button off disarms", toolBar[0].isMeasuring());
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                toolBar[0].dispose();
                frame.dispose();
            });
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testHidingTheViewHidesTheMeasureWindow() throws Exception {
        final AnalysisToolBar[] toolBar = new AnalysisToolBar[1];
        final List<String> hidden = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> {
            toolBar[0] = new AnalysisToolBar(null, null, null, new GlobeCursorSync(), List.of(), false,
                                             StubMeasuring::new);
            toolBar[0].getMeasureToggle().setOnHide(() -> hidden.add("hidden"));
            // the view is hidden behind another document: the toolbar stops showing
            toolBar[0].dispatchEvent(new HierarchyEvent(toolBar[0], HierarchyEvent.HIERARCHY_CHANGED, toolBar[0],
                                                        null, HierarchyEvent.SHOWING_CHANGED));
        });
        assertEquals(List.of("hidden"), hidden);
        assertFalse(toolBar[0].getMeasureToggle().getButton().isSelected());

        // other hierarchy changes leave it alone
        SwingUtilities.invokeAndWait(() -> toolBar[0].dispatchEvent(
                new HierarchyEvent(toolBar[0], HierarchyEvent.HIERARCHY_CHANGED, toolBar[0], null,
                                   HierarchyEvent.PARENT_CHANGED)));
        assertEquals(1, hidden.size());
    }

    @Test
    @STTM("SNAP-4380")
    public void testPendingScreenshotIsDroppedWhenTheViewCloses() throws Exception {
        final WorldWindowGLCanvas wwd = mock(WorldWindowGLCanvas.class);
        final AnalysisToolBar[] toolBar = new AnalysisToolBar[1];
        SwingUtilities.invokeAndWait(() -> {
            toolBar[0] = new AnalysisToolBar(wwd, null, null, new GlobeCursorSync(), List.of(), false,
                                             StubMeasuring::new);
            toolBar[0].captureNextFrame(new File("shot.png"));
        });
        final ArgumentCaptor<RenderingListener> listener = ArgumentCaptor.forClass(RenderingListener.class);
        verify(wwd).addRenderingListener(listener.capture());

        // a second request replaces the first, which never got a frame
        SwingUtilities.invokeAndWait(() -> toolBar[0].captureNextFrame(new File("other.png")));
        verify(wwd).removeRenderingListener(listener.getValue());

        // the canvas is closed before it renders again: no listener is left on it
        SwingUtilities.invokeAndWait(() -> toolBar[0].dispose());
        verify(wwd, times(2)).removeRenderingListener(any(RenderingListener.class));
    }

    @Test
    @STTM("SNAP-4380")
    public void testClickThatFinishesAMeasureSelectsNothing() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        final StubMeasuring measuring = new StubMeasuring();
        final AnalysisToolBar[] toolBar = new AnalysisToolBar[1];
        SwingUtilities.invokeAndWait(() -> toolBar[0] = new AnalysisToolBar(
                null, null, null, new GlobeCursorSync(), List.of(), false, () -> measuring));
        final JFrame frame = new JFrame();
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame.getContentPane().add(toolBar[0], BorderLayout.NORTH);
                frame.setSize(600, 200);
                frame.setVisible(true);
                toolBar[0].getButton(AnalysisToolBar.MEASURE).doClick();
                measuring.armed = true;
            });
            // WorldWind's order: armed at the press of the last point, disarmed by the measure tool on the release,
            // then the click reaches the select listener
            SwingUtilities.invokeAndWait(() -> {
                toolBar[0].pressed();
                measuring.armed = false;
            });
            assertTrue("the click finishing the line selects nothing", toolBar[0].isMeasureClick());

            // the next click, not measuring, selects again
            SwingUtilities.invokeAndWait(() -> toolBar[0].pressed());
            assertFalse(toolBar[0].isMeasureClick());
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                toolBar[0].dispose();
                frame.dispose();
            });
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testWmsDialogIsHiddenAndClosedWithTheView() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        final AnalysisToolBar[] toolBar = new AnalysisToolBar[1];
        final JFrame frame = new JFrame();
        try {
            SwingUtilities.invokeAndWait(() -> {
                toolBar[0] = new AnalysisToolBar(null, null, null, new GlobeCursorSync(), List.of(), false,
                                                 StubMeasuring::new);
                toolBar[0].getExternalData().showWmsDialog(frame);
                // the view is hidden behind another document: the toolbar stops showing
                toolBar[0].dispatchEvent(new HierarchyEvent(toolBar[0], HierarchyEvent.HIERARCHY_CHANGED,
                                                            toolBar[0], null, HierarchyEvent.SHOWING_CHANGED));
            });
            assertFalse("hidden with the view", toolBar[0].getExternalData().getWmsDialog().isVisible());

            SwingUtilities.invokeAndWait(() -> {
                toolBar[0].getExternalData().showWmsDialog(frame);
                toolBar[0].dispose();
            });
            assertFalse("closed with the view", toolBar[0].getExternalData().getWmsDialog().isDisplayable());
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                if (toolBar[0] != null && toolBar[0].getExternalData().getWmsDialog() != null) {
                    toolBar[0].getExternalData().getWmsDialog().dispose();
                }
                frame.dispose();
            });
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testMeasureLatchKeepsAClickPressedWhileArmed() {
        // runs headless: the latch is plain logic, the headful test below drives it through the real toolbar
        final boolean[] armed = {true};
        final AnalysisToolBar.MeasureLatch latch = new AnalysisToolBar.MeasureLatch(() -> armed[0]);
        assertFalse("no press yet, not armed", new AnalysisToolBar.MeasureLatch(() -> false).isMeasureClick());

        latch.pressed();
        // the measure tool disarms itself on the release of the click that finishes a line
        armed[0] = false;
        assertTrue("the press latched the measure click", latch.isMeasureClick());

        latch.pressed();
        assertFalse("pressed again, not measuring: selects again", latch.isMeasureClick());
        armed[0] = true;
        assertTrue("armed now", latch.isMeasureClick());
    }

    @Test
    @STTM("SNAP-4380")
    public void testGlobeMouseHandlerForwardsPressesHeadless() {
        final AnalysisToolBar toolBar = mock(AnalysisToolBar.class);
        final List<MouseEvent> popups = new ArrayList<>();
        final int[] exits = new int[1];
        final WWAnalysisToolView.GlobeMouseHandler handler =
                new WWAnalysisToolView.GlobeMouseHandler(() -> toolBar, () -> exits[0]++, popups::add);
        final JPanel globe = new JPanel();

        handler.mousePressed(press(globe));
        verify(toolBar).pressed();
        handler.mouseReleased(release(globe));
        assertEquals("the popup is offered on press and release", 2, popups.size());
        handler.mouseExited(new MouseEvent(globe, MouseEvent.MOUSE_EXITED, 0, 0, 0, 0, 0, false));
        assertEquals(1, exits[0]);

        // no toolbar yet (the view still being built): a press only offers the popup
        new WWAnalysisToolView.GlobeMouseHandler(() -> null, () -> { }, popups::add).mousePressed(press(globe));
        assertEquals(3, popups.size());
    }

    @Test
    @STTM("SNAP-4380")
    public void testGlobePressWhileMeasuringLatches() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        final StubMeasuring measuring = new StubMeasuring();
        final AnalysisToolBar[] toolBar = new AnalysisToolBar[1];
        SwingUtilities.invokeAndWait(() -> toolBar[0] = new AnalysisToolBar(
                null, null, null, new GlobeCursorSync(), List.of(), false, () -> measuring));
        final List<MouseEvent> popups = new ArrayList<>();
        final int[] exits = new int[1];
        // the globe's mouse listener, without a canvas
        final WWAnalysisToolView.GlobeMouseHandler handler =
                new WWAnalysisToolView.GlobeMouseHandler(() -> toolBar[0], () -> exits[0]++, popups::add);
        final JPanel globe = new JPanel();
        final JFrame frame = new JFrame();
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame.getContentPane().add(toolBar[0], BorderLayout.NORTH);
                frame.setSize(600, 200);
                frame.setVisible(true);
                toolBar[0].getButton(AnalysisToolBar.MEASURE).doClick();
                measuring.armed = true;
            });
            // pressed while measuring; the measure tool disarms itself on the release of the finishing click
            SwingUtilities.invokeAndWait(() -> {
                handler.mousePressed(press(globe));
                measuring.armed = false;
                handler.mouseReleased(release(globe));
            });
            assertTrue("the press latched the measure click", toolBar[0].isMeasureClick());
            assertEquals("the popup is offered on press and release", 2, popups.size());

            // pressed again, not measuring: selects again
            SwingUtilities.invokeAndWait(() -> handler.mousePressed(press(globe)));
            assertFalse(toolBar[0].isMeasureClick());

            SwingUtilities.invokeAndWait(() -> handler.mouseExited(
                    new MouseEvent(globe, MouseEvent.MOUSE_EXITED, 0, 0, 0, 0, 0, false)));
            assertEquals(1, exits[0]);
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                toolBar[0].dispose();
                frame.dispose();
            });
        }
        // no toolbar yet (the view still being built): a press does nothing more than offer the popup
        new WWAnalysisToolView.GlobeMouseHandler(() -> null, () -> { }, popups::add).mousePressed(press(globe));
        assertEquals(4, popups.size());
    }

    private static MouseEvent press(final Component source) {
        return new MouseEvent(source, MouseEvent.MOUSE_PRESSED, 0, MouseEvent.BUTTON1_DOWN_MASK, 10, 10, 1, false,
                              MouseEvent.BUTTON1);
    }

    private static MouseEvent release(final Component source) {
        return new MouseEvent(source, MouseEvent.MOUSE_RELEASED, 0, 0, 10, 10, 1, false, MouseEvent.BUTTON1);
    }
}
