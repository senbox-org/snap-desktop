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

import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.worldwind.model.PixelValueReader;

import javax.swing.JLabel;
import java.awt.Dimension;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * The status bar label with the values, under the mouse, of the image shown on the globe: of the top product image
 * that contains the position, at most {@link #MAX_RASTERS} rasters (an RGB image has three).
 * <p>
 * Called on the EDT; the values are read in the background.
 */
class PixelValueStatus extends JLabel {

    static final int MAX_RASTERS = 3;

    static final String SEPARATOR = "   ";

    // the width given to the values: three typical ones fit, and the status bar does not jump as they change
    static final String TYPICAL_VALUES = String.join(SEPARATOR, "B4: 1234.56789 dB", "B3: 1234.56789 dB",
                                                     "B2: 1234.56789 dB");

    // its own thread: reading values must not wait for images being prepared, nor delay them
    private static final ExecutorService readExecutor = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "WorldWind-PixelValues");
        t.setDaemon(true);
        return t;
    });

    private final Supplier<List<RasterDataNode[]>> shownRasters;
    private final PixelValueReader reader;
    private long requested;
    // results of requests made before the last clear are not shown
    private long cleared;

    /**
     * @param shownRasters the rasters of the images seen on the globe, the top one first
     */
    PixelValueStatus(final Supplier<List<RasterDataNode[]>> shownRasters) {
        this(shownRasters, readExecutor);
    }

    PixelValueStatus(final Supplier<List<RasterDataNode[]>> shownRasters, final Executor executor) {
        super(" ");
        this.shownRasters = shownRasters;
        this.reader = new PixelValueReader(executor);
    }

    /**
     * @param pos the position under the mouse, or null when the mouse is not over the globe
     */
    void showValuesAt(final GeoPos pos) {
        if (pos == null || !pos.isValid()) {
            clear();
            return;
        }
        final List<RasterDataNode[]> candidates = new ArrayList<>();
        for (RasterDataNode[] rasters : shownRasters.get()) {
            candidates.add(rasters.length > MAX_RASTERS ? Arrays.copyOf(rasters, MAX_RASTERS) : rasters);
        }
        if (candidates.isEmpty()) {
            clear();
            return;
        }
        final long request = ++requested;
        reader.request(pos, candidates, values -> {
            if (request > cleared) {
                show(values);
            }
        });
    }

    @Override
    public Dimension getPreferredSize() {
        final Dimension size = super.getPreferredSize();
        final Insets insets = getInsets();
        size.width = getFontMetrics(getFont()).stringWidth(TYPICAL_VALUES) + insets.left + insets.right;
        return size;
    }

    @Override
    public Dimension getMinimumSize() {
        return getPreferredSize();
    }

    void clear() {
        cleared = requested;
        show(List.of());
    }

    private void show(final List<String> values) {
        final String text = String.join(SEPARATOR, values);
        // a blank keeps the status bar's height
        setText(text.isEmpty() ? " " : text);
        setToolTipText(text.isEmpty() ? null : text);
    }
}
