package org.esa.snap.worldwind;

import com.bc.ceres.annotation.STTM;
import org.junit.Assume;
import org.junit.Test;

import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JRootPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.ActionListener;
import java.awt.event.KeyEvent;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

public class PopupButtonTest {

    @Test
    @STTM("SNAP-4380")
    public void testWindowIsMadeAgainOnlyForAnotherOwner() {
        final Window frame = mock(Window.class);
        final Window other = mock(Window.class);
        assertFalse(PopupButton.WindowToggle.ownerChanged(frame, frame));
        assertTrue("view floated or docked again", PopupButton.WindowToggle.ownerChanged(frame, other));
        assertTrue("view no longer in a window", PopupButton.WindowToggle.ownerChanged(frame, null));
        assertTrue(PopupButton.WindowToggle.ownerChanged(null, frame));
        assertFalse(PopupButton.WindowToggle.ownerChanged(null, null));
    }

    @Test
    @STTM("SNAP-4380")
    public void testWindowIsKeptOnTheScreen() {
        final Rectangle screen = new Rectangle(0, 0, 1000, 800);
        final Dimension size = new Dimension(200, 100);
        assertEquals(new Point(100, 50), PopupButton.WindowToggle.clampToScreen(100, 50, size, screen));
        // a button near the right or bottom edge
        assertEquals(new Point(800, 700), PopupButton.WindowToggle.clampToScreen(950, 790, size, screen));
        // left of a second screen
        final Rectangle right = new Rectangle(1000, 0, 1000, 800);
        assertEquals(new Point(1000, 0), PopupButton.WindowToggle.clampToScreen(990, -20, size, right));
        // larger than the screen: its top left corner stays on it
        assertEquals(new Point(0, 0), PopupButton.WindowToggle.clampToScreen(10, 10, new Dimension(2000, 2000),
                                                                             screen));
    }

    @Test
    @STTM("SNAP-4380")
    public void testWindowFollowsTheViewToAnotherWindow() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        final JPanel content = new JPanel();
        final PopupButton.WindowToggle toggle = new PopupButton.WindowToggle("measure", null, "Measure", "Measure",
                                                                             "Measure", () -> content);
        final int[] hidden = new int[1];
        toggle.setOnHide(() -> hidden[0]++);
        final JFrame first = new JFrame();
        final JFrame second = new JFrame();
        try {
            final Window[] windows = new Window[3];
            SwingUtilities.invokeAndWait(() -> {
                first.getContentPane().add(toggle.getButton(), BorderLayout.NORTH);
                first.setSize(300, 200);
                first.setVisible(true);
                second.setSize(300, 200);
                second.setLocation(400, 0);
                second.setVisible(true);
                toggle.setShown(true);
                windows[0] = SwingUtilities.getWindowAncestor(content);
                toggle.setShown(false);
                // the view is floated: its toolbar moves to another window
                first.getContentPane().remove(toggle.getButton());
                second.getContentPane().add(toggle.getButton(), BorderLayout.NORTH);
                second.validate();
            });
            SwingUtilities.invokeAndWait(() -> { });
            assertSame(first, windows[0].getOwner());
            final int hiddenBefore = hidden[0];
            SwingUtilities.invokeAndWait(() -> {
                toggle.setShown(true);
                windows[1] = SwingUtilities.getWindowAncestor(content);
            });
            SwingUtilities.invokeAndWait(() -> { });
            assertNotSame(windows[0], windows[1]);
            assertSame("owned by the view's new window", second, windows[1].getOwner());
            assertTrue(toggle.isShown());
            assertTrue(toggle.getButton().isSelected());
            assertFalse("the old window is disposed", windows[0].isDisplayable());
            assertEquals("making the window again is no hiding", hiddenBefore, hidden[0]);

            // shown again in the same window: the same window
            SwingUtilities.invokeAndWait(() -> {
                toggle.setShown(true);
                windows[2] = SwingUtilities.getWindowAncestor(content);
            });
            assertSame(windows[1], windows[2]);

            // moved while it is open: it follows at once
            SwingUtilities.invokeAndWait(() -> {
                second.getContentPane().remove(toggle.getButton());
                first.getContentPane().add(toggle.getButton(), BorderLayout.NORTH);
                first.validate();
            });
            SwingUtilities.invokeAndWait(() -> { });
            SwingUtilities.invokeAndWait(() -> windows[2] = SwingUtilities.getWindowAncestor(content));
            assertSame(first, windows[2].getOwner());
            assertTrue(toggle.isShown());
            assertTrue(toggle.getButton().isSelected());
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                toggle.dispose();
                first.dispose();
                second.dispose();
            });
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testEscapeClosesTheWindow() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        final JPanel content = new JPanel();
        final PopupButton.WindowToggle toggle = new PopupButton.WindowToggle("measure", null, "Measure", "Measure",
                                                                             "Measure", () -> content);
        final JFrame frame = new JFrame();
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame.getContentPane().add(toggle.getButton(), BorderLayout.NORTH);
                frame.setSize(300, 200);
                frame.setVisible(true);
                toggle.setShown(true);
            });
            assertTrue(toggle.isShown());
            SwingUtilities.invokeAndWait(() -> {
                final JRootPane rootPane = SwingUtilities.getRootPane(content);
                final ActionListener escape =
                        rootPane.getActionForKeyStroke(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0));
                assertNotNull("Esc is bound", escape);
                escape.actionPerformed(null);
            });
            SwingUtilities.invokeAndWait(() -> { });
            assertFalse(toggle.isShown());
            assertFalse(toggle.getButton().isSelected());
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                toggle.dispose();
                frame.dispose();
            });
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testWindowIsKeptClearOfTheTaskbar() {
        final Rectangle screen = new Rectangle(0, 0, 1000, 800);
        // a taskbar of 40 pixels at the bottom, and one of 50 on the left
        final Rectangle usable = PopupButton.WindowToggle.usableArea(screen, new java.awt.Insets(0, 50, 40, 0));
        assertEquals(new Rectangle(50, 0, 950, 760), usable);
        assertEquals(new Point(800, 660), PopupButton.WindowToggle.clampToScreen(950, 790, new Dimension(200, 100),
                                                                                 usable));
        assertEquals(new Point(50, 10), PopupButton.WindowToggle.clampToScreen(0, 10, new Dimension(200, 100),
                                                                               usable));
        // no insets known
        assertEquals(screen, PopupButton.WindowToggle.usableArea(screen, null));
    }

    @Test
    @STTM("SNAP-4380")
    public void testHiddenEventIsReportedOnlyForTheCurrentWindowStillHidden() {
        // runs headless: the decision is plain logic, the headful tests below drive it through real windows
        final Object current = new Object();
        final Object old = new Object();
        assertTrue("its own close button", PopupButton.WindowToggle.reportsHide(true, current, current, false));
        assertFalse("hidden and at once shown again: a late event",
                    PopupButton.WindowToggle.reportsHide(true, current, current, true));
        assertFalse("from a window replaced after an owner change",
                    PopupButton.WindowToggle.reportsHide(true, old, current, false));
        assertFalse("already reported by setShown(false)",
                    PopupButton.WindowToggle.reportsHide(false, current, current, false));
        assertFalse("no window", PopupButton.WindowToggle.reportsHide(true, current, null, false));
    }

    @Test
    @STTM("SNAP-4380")
    public void testOnHideRunsOncePerHide() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        final java.util.concurrent.atomic.AtomicInteger hides = new java.util.concurrent.atomic.AtomicInteger();
        final PopupButton.WindowToggle toggle = new PopupButton.WindowToggle("measure", null, "Measure", "Measure",
                                                                             "Measure", JPanel::new);
        toggle.setOnHide(hides::incrementAndGet);
        final JFrame frame = new JFrame();
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame.getContentPane().add(toggle.getButton(), BorderLayout.NORTH);
                frame.setSize(300, 100);
                frame.setVisible(true);
                toggle.setShown(true);
            });
            // hidden by the button: the window's own hidden event must not report it again
            SwingUtilities.invokeAndWait(() -> toggle.setShown(false));
            SwingUtilities.invokeAndWait(() -> { });
            SwingUtilities.invokeAndWait(() -> { });
            assertEquals(1, hides.get());

            // closed with its own close button: once
            SwingUtilities.invokeAndWait(() -> toggle.setShown(true));
            SwingUtilities.invokeAndWait(() -> toggle.getWindow().setVisible(false));
            SwingUtilities.invokeAndWait(() -> { });
            SwingUtilities.invokeAndWait(() -> { });
            assertEquals(2, hides.get());
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                toggle.dispose();
                frame.dispose();
            });
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testLateHiddenEventDoesNotSwitchOffAWindowShownAgain() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        final java.util.concurrent.atomic.AtomicInteger hides = new java.util.concurrent.atomic.AtomicInteger();
        final PopupButton.WindowToggle toggle = new PopupButton.WindowToggle("measure", null, "Measure", "Measure",
                                                                             "Measure", JPanel::new);
        toggle.setOnHide(hides::incrementAndGet);
        final JFrame frame = new JFrame();
        try {
            SwingUtilities.invokeAndWait(() -> {
                frame.getContentPane().add(toggle.getButton(), BorderLayout.NORTH);
                frame.setSize(300, 100);
                frame.setVisible(true);
                toggle.setShown(true);
            });
            // hidden and at once shown again: the hidden event of the first hide arrives while the window shows
            SwingUtilities.invokeAndWait(() -> {
                toggle.setShown(false);
                toggle.setShown(true);
            });
            SwingUtilities.invokeAndWait(() -> { });
            SwingUtilities.invokeAndWait(() -> { });
            assertTrue(toggle.isShown());
            assertTrue("the tool stays on", toggle.getButton().isSelected());
            assertEquals(1, hides.get());

            // a hidden event from a window that is not the current one (an owner change made a new window)
            final javax.swing.JDialog current = toggle.getWindow();
            final javax.swing.JDialog old = new javax.swing.JDialog();
            try {
                SwingUtilities.invokeAndWait(() -> {
                    for (java.awt.event.ComponentListener listener : current.getComponentListeners()) {
                        listener.componentHidden(new java.awt.event.ComponentEvent(
                                old, java.awt.event.ComponentEvent.COMPONENT_HIDDEN));
                    }
                });
            } finally {
                old.dispose();
            }
            assertTrue(toggle.getButton().isSelected());
            assertEquals(1, hides.get());

            // its own close button still switches it off, once
            SwingUtilities.invokeAndWait(() -> current.setVisible(false));
            SwingUtilities.invokeAndWait(() -> { });
            SwingUtilities.invokeAndWait(() -> { });
            assertFalse(toggle.getButton().isSelected());
            assertEquals(2, hides.get());
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                toggle.dispose();
                frame.dispose();
            });
        }
    }
}
