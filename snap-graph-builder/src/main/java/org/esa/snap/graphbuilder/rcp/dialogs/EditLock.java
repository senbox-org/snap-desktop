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
package org.esa.snap.graphbuilder.rcp.dialogs;

import javax.swing.JComponent;
import javax.swing.JLayer;
import javax.swing.JTabbedPane;
import javax.swing.plaf.LayerUI;
import java.awt.AWTEvent;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.InputEvent;

/**
 * Locks the tabs of a dialog while processing: they stay readable but ignore mouse and keyboard. The components are
 * not disabled, because the operator UIs enable and disable their own components when they get the products of a run.
 */
public final class EditLock {

    private JTabbedPane lockedPane;

    /**
     * Locks the tabs from the given index on.
     */
    public void lock(final JTabbedPane tabbedPane, final int firstTab) {
        if (lockedPane != null) {
            return;
        }
        lockedPane = tabbedPane;
        for (int i = firstTab; i < tabbedPane.getTabCount(); i++) {
            final Component tab = tabbedPane.getComponentAt(i);
            if (tab != null) {
                // replaced first: adding the tab to the layer would remove it, and its title, from the pane
                final JLayer<Component> layer = new JLayer<>(null, new BlockingUI());
                tabbedPane.setComponentAt(i, layer);
                layer.setView(tab);
                tab.setVisible(true);       // hidden by the pane if it is not the selected tab
            }
        }
    }

    /**
     * Puts the original tabs back.
     */
    public void unlock() {
        if (lockedPane == null) {
            return;
        }
        for (int i = 0; i < lockedPane.getTabCount(); i++) {
            final Component tab = lockedPane.getComponentAt(i);
            if (tab instanceof JLayer && ((JLayer<?>) tab).getUI() instanceof BlockingUI) {
                final Component view = ((JLayer<?>) tab).getView();
                ((JLayer<?>) tab).setView(null);
                lockedPane.setComponentAt(i, view);
            }
        }
        lockedPane = null;
    }

    private static class BlockingUI extends LayerUI<Component> {

        @Override
        public void installUI(final JComponent c) {
            super.installUI(c);
            ((JLayer<?>) c).setLayerEventMask(AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_MOTION_EVENT_MASK |
                    AWTEvent.MOUSE_WHEEL_EVENT_MASK | AWTEvent.KEY_EVENT_MASK);
        }

        @Override
        public void uninstallUI(final JComponent c) {
            ((JLayer<?>) c).setLayerEventMask(0);
            super.uninstallUI(c);
        }

        @Override
        public void eventDispatched(final AWTEvent e, final JLayer<? extends Component> layer) {
            if (e instanceof InputEvent) {
                ((InputEvent) e).consume();
            }
        }

        @Override
        public void paint(final Graphics g, final JComponent c) {
            super.paint(g, c);
            final Graphics2D g2 = (Graphics2D) g.create();
            g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.4f));
            g2.setColor(c.getBackground() != null ? c.getBackground() : Color.LIGHT_GRAY);
            g2.fillRect(0, 0, c.getWidth(), c.getHeight());
            g2.dispose();
        }
    }
}
