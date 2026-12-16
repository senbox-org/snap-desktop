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

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

/**
 * Disables a component tree while processing and restores it afterwards. Only components that were enabled are
 * disabled and re-enabled, so the operator UIs' own enable logic (fields disabled by other options) is kept.
 */
public final class EditLock {

    private final List<Component> disabled = new ArrayList<>();

    /**
     * Disables every enabled component of the trees and remembers them.
     */
    public void lock(final Component... roots) {
        for (Component root : roots) {
            collect(root);
        }
        for (Component c : disabled) {
            c.setEnabled(false);
        }
    }

    private void collect(final Component c) {
        if (c.isEnabled()) {
            disabled.add(c);
        }
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) {
                collect(child);
            }
        }
    }

    /**
     * Re-enables exactly the components disabled by {@link #lock}.
     */
    public void unlock() {
        for (Component c : disabled) {
            c.setEnabled(true);
        }
        disabled.clear();
    }
}
