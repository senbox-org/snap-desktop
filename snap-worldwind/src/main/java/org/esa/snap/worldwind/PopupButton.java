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
package org.esa.snap.worldwind;

import org.esa.snap.ui.tool.ToolButtonFactory;

import javax.swing.AbstractButton;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.JPopupMenu;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.GraphicsConfiguration;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.ComponentListener;
import java.awt.event.HierarchyEvent;
import java.awt.event.KeyEvent;
import java.util.function.Supplier;

/**
 * Toolbar buttons that show a popup below themselves: a menu, or a panel in a popup.
 * <p>
 * The popup content is created on first use, so that a toolbar can be built before (or, in tests, without) the
 * canvas its panels need, and it is kept afterwards, so that a panel keeps its state between showings.
 */
final class PopupButton {

    private PopupButton() {
    }

    // a click on the button closes its open popup before the button sees it; that click must not reopen it
    private static final long REOPEN_DELAY_MS = 250;

    /**
     * @param icon    the button icon or, if null, the button shows the text
     * @param content creates the popup content once; a {@link JPopupMenu} is shown as it is, any other component
     *                inside a popup
     */
    static AbstractButton create(final String name, final Icon icon, final String text, final String toolTip,
                                 final Supplier<? extends JComponent> content) {
        final AbstractButton button = createButton(icon, text, false);
        button.setName(name);
        button.setToolTipText(toolTip);
        final JPopupMenu[] popup = new JPopupMenu[1];
        final long[] closedAt = new long[1];
        button.addActionListener(e -> {
            if (popup[0] == null) {
                popup[0] = toPopup(content.get());
                popup[0].addPopupMenuListener(new PopupMenuListener() {
                    @Override
                    public void popupMenuWillBecomeVisible(final PopupMenuEvent event) {
                    }

                    @Override
                    public void popupMenuWillBecomeInvisible(final PopupMenuEvent event) {
                        closedAt[0] = System.currentTimeMillis();
                    }

                    @Override
                    public void popupMenuCanceled(final PopupMenuEvent event) {
                    }
                });
            }
            if (popup[0].isVisible() || System.currentTimeMillis() - closedAt[0] < REOPEN_DELAY_MS) {
                popup[0].setVisible(false);
            } else {
                popup[0].show(button, 0, button.getHeight());
            }
        });
        return button;
    }

    /**
     * A toolbar button with the SNAP tool button look for an icon, or a plain button showing the text.
     */
    static AbstractButton createButton(final Icon icon, final String text, final boolean toggle) {
        if (icon != null) {
            return ToolButtonFactory.createButton(icon, toggle);
        }
        final AbstractButton button = toggle ? new JToggleButton(text) : new JButton(text);
        button.setFocusable(false);
        return button;
    }

    static JPopupMenu toPopup(final JComponent content) {
        if (content instanceof JPopupMenu) {
            return (JPopupMenu) content;
        }
        final JPopupMenu popup = new JPopupMenu();
        popup.setLayout(new BorderLayout());
        popup.add(content, BorderLayout.CENTER);
        return popup;
    }

    /**
     * A toggle button showing a panel in a small window below itself, for tools used on the globe (measuring):
     * unlike a popup, the window stays open while the globe is clicked, and such a click is not consumed by closing
     * it. The button stays selected while the window is shown. The panel is created once and kept.
     */
    static final class WindowToggle {

        private final AbstractButton button;
        private final String title;
        private final Supplier<? extends JComponent> contentFactory;
        private JComponent content;
        private JDialog window;
        private Runnable onHide = () -> {
        };
        // shown and not yet reported hidden: a window hidden by setShown(false) also sends its own hidden event
        // later, which must not report the same hide again
        private boolean open;
        private final ComponentListener hiddenListener = new ComponentAdapter() {
            @Override
            public void componentHidden(final ComponentEvent e) {
                if (reportsHide(open, e.getComponent(), window, window != null && window.isVisible())) {
                    hidden();
                }
            }
        };

        WindowToggle(final String name, final Icon icon, final String text, final String toolTip, final String title,
                     final Supplier<? extends JComponent> contentFactory) {
            this.title = title;
            this.contentFactory = contentFactory;
            button = createButton(icon, text, true);
            button.setName(name);
            button.setToolTipText(toolTip);
            button.addActionListener(e -> setShown(button.isSelected()));
            // the view floated or docked again while the window is open: it follows to the view's new window
            button.addHierarchyListener(e -> {
                if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && button.isShowing() &&
                    isShown() && ownerChanged(window.getOwner(), SwingUtilities.getWindowAncestor(button))) {
                    setShown(true);
                }
            });
        }

        /**
         * Whether a window's hidden event reports a hide: only while shown and not yet reported ({@code open}), only
         * from the current window ({@code source == current}), and only if that window is still hidden. A hidden
         * event arrives after the hide: by then the window may have been shown again, or replaced by a new one
         * (another owner), which must not be switched off by it; a hide by {@link #setShown} was reported already.
         */
        static boolean reportsHide(final boolean open, final Object source, final Object current,
                                   final boolean currentVisible) {
            return open && current != null && source == current && !currentVisible;
        }

        AbstractButton getButton() {
            return button;
        }

        /**
         * @param onHide run on the EDT whenever the window is hidden: by the button, by its own close button, or for
         *               good
         */
        void setOnHide(final Runnable onHide) {
            this.onHide = onHide;
        }

        void setShown(final boolean shown) {
            if (shown) {
                if (window != null && ownerChanged(window.getOwner(), SwingUtilities.getWindowAncestor(button))) {
                    disposeWindow();
                }
                if (window == null) {
                    window = createWindow();
                }
                if (button.isShowing()) {
                    final Point location = button.getLocationOnScreen();
                    final GraphicsConfiguration screen = button.getGraphicsConfiguration();
                    final Point clamped = screen != null
                            ? clampToScreen(location.x, location.y + button.getHeight(), window.getSize(),
                                            usableArea(screen.getBounds(),
                                                       Toolkit.getDefaultToolkit().getScreenInsets(screen)))
                            : new Point(location.x, location.y + button.getHeight());
                    window.setLocation(clamped);
                }
                window.setVisible(true);
                open = true;
                button.setSelected(true);
            } else {
                if (window != null) {
                    window.setVisible(false);
                }
                hidden();
            }
        }

        /**
         * Reports a hide once: the button is deselected and {@code onHide} run.
         */
        private void hidden() {
            open = false;
            button.setSelected(false);
            onHide.run();
        }

        boolean isShown() {
            return window != null && window.isVisible();
        }

        /**
         * Closes the window for good, e.g. when the view closes; the panel is kept for a window opened later.
         */
        void dispose() {
            disposeWindow();
            hidden();
        }

        /**
         * Disposes the window without telling anyone it was hidden; its panel is kept for the next window.
         */
        private void disposeWindow() {
            if (window != null) {
                window.removeComponentListener(hiddenListener);
                window.getContentPane().removeAll();
                window.dispose();
                window = null;
            }
        }

        /**
         * A dialog's owner is fixed when it is made. After the view is floated or docked again, the button is in
         * another window: a window owned by the old one would open behind the view, or be owned by a disposed
         * window and leak.
         */
        static boolean ownerChanged(final Window owner, final Window wanted) {
            return owner != wanted;
        }

        /**
         * The location of a window of the given size, moved from (x, y) as little as needed to lie on the screen;
         * a window larger than the screen keeps its top left corner on it.
         */
        static Point clampToScreen(final int x, final int y, final Dimension size, final Rectangle screen) {
            final int maxX = screen.x + screen.width - size.width;
            final int maxY = screen.y + screen.height - size.height;
            return new Point(Math.max(screen.x, Math.min(x, maxX)), Math.max(screen.y, Math.min(y, maxY)));
        }

        /**
         * The part of a screen windows may use: without the taskbar or dock, given as the screen's insets (null if
         * unknown).
         */
        static Rectangle usableArea(final Rectangle screen, final Insets insets) {
            if (insets == null) {
                return screen;
            }
            return new Rectangle(screen.x + insets.left, screen.y + insets.top,
                                 screen.width - insets.left - insets.right, screen.height - insets.top - insets.bottom);
        }

        // test access
        JDialog getWindow() {
            return window;
        }

        private JDialog createWindow() {
            if (content == null) {
                content = contentFactory.get();
            }
            final Window owner = SwingUtilities.getWindowAncestor(button);
            final JDialog dialog = new JDialog(owner, title);
            dialog.setType(Window.Type.UTILITY);
            dialog.setAutoRequestFocus(false);
            dialog.setDefaultCloseOperation(WindowConstants.HIDE_ON_CLOSE);
            dialog.getContentPane().add(content, BorderLayout.CENTER);
            dialog.pack();
            // closed with its own close button or Esc
            dialog.addComponentListener(hiddenListener);
            dialog.getRootPane().registerKeyboardAction(e -> setShown(false),
                                                        KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                                                        JComponent.WHEN_IN_FOCUSED_WINDOW);
            return dialog;
        }
    }
}
