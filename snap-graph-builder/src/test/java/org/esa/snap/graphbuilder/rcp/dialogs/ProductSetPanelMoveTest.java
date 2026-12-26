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

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNull;

/**
 * FT-6: moving several selected rows keeps their order and actually moves them.
 */
public class ProductSetPanelMoveTest {

    @Test
    public void testMoveDownContiguous() {
        // rows 2,3 of 6 move to 3,4 (the old code restored the original order)
        assertArrayEquals(new int[]{3, 4}, ProductSetPanel.computeMove(new int[]{2, 3}, 6, ProductSetPanel.MOVE.DOWN));
    }

    @Test
    public void testMoveUpAtTop() {
        assertArrayEquals(new int[]{0, 2}, ProductSetPanel.computeMove(new int[]{0, 3}, 6, ProductSetPanel.MOVE.UP));
        assertNull(ProductSetPanel.computeMove(new int[]{0, 1}, 6, ProductSetPanel.MOVE.UP));
    }

    @Test
    public void testMoveTopBottom() {
        assertArrayEquals(new int[]{0, 1}, ProductSetPanel.computeMove(new int[]{4, 2}, 6, ProductSetPanel.MOVE.TOP));
        assertArrayEquals(new int[]{4, 5}, ProductSetPanel.computeMove(new int[]{0, 2}, 6, ProductSetPanel.MOVE.BOTTOM));
        assertNull(ProductSetPanel.computeMove(new int[]{5}, 6, ProductSetPanel.MOVE.DOWN));
        assertNull(ProductSetPanel.computeMove(new int[0], 6, ProductSetPanel.MOVE.DOWN));
    }
}
