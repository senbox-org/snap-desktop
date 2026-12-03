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
package org.esa.snap.worldwind.layers;

import gov.nasa.worldwind.avlist.AVKey;
import gov.nasa.worldwind.layers.RenderableLayer;
import gov.nasa.worldwind.render.DrawContext;
import gov.nasa.worldwind.render.ScreenAnnotation;
import org.esa.snap.worldwind.model.TileStats;
import org.esa.snap.worldwind.preferences.WorldWindPreferences;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;

/**
 * Debug overlay at the top left of the globe that shows the tile pipeline statistics. It is enabled when the
 * {@link WorldWindPreferences#DEBUG_OVERLAY} preference is on, and can be toggled afterwards.
 */
public class TileStatsLayer extends RenderableLayer {

    private final TileStats stats;
    private final ScreenAnnotation annotation;

    public TileStatsLayer() {
        this(TileStats.GLOBAL, WorldWindPreferences.isDebugOverlayEnabled());
    }

    TileStatsLayer(final TileStats stats, final boolean enabled) {
        this.stats = stats;
        setName("Tile Statistics");
        setPickEnabled(false);
        annotation = new ScreenAnnotation(stats.summary(), new Point(10, 10));
        annotation.getAttributes().setSize(new Dimension(420, 0));
        annotation.getAttributes().setAdjustWidthToText(AVKey.SIZE_FIXED);
        annotation.getAttributes().setTextColor(Color.WHITE);
        annotation.getAttributes().setBackgroundColor(new Color(0f, 0f, 0f, .6f));
        annotation.getAttributes().setInsets(new Insets(4, 4, 4, 4));
        annotation.setPickEnabled(false);
        addRenderable(annotation);
        setEnabled(enabled);
    }

    String getText() {
        return annotation.getText();
    }

    @Override
    protected void doRender(final DrawContext dc) {
        // refresh with every frame while shown; the screen point is the lower left corner of the annotation
        annotation.setText(stats.summary());
        final Rectangle viewport = dc.getView().getViewport();
        final int height = annotation.getAttributes().getSize().height;
        annotation.setScreenPoint(new Point(10, viewport.height - 10 - Math.max(height, 60)));
        super.doRender(dc);
    }
}
