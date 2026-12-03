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

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.junit.Test;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PixelValueStatusTest {

    private static class ValueBand extends Band {
        ValueBand(final String name) {
            super(name, ProductData.TYPE_FLOAT32, 100, 50);
        }

        @Override
        public String getPixelString(final int x, final int y) {
            return "1.0";
        }
    }

    private static RasterDataNode[] createRasters(final int count) throws Exception {
        final Product product = new Product("p", "TEST", 100, 50);
        product.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 100, 50, 10.0, 50.0,
                                                   0.01, 0.01, 0.0, 0.0));
        final RasterDataNode[] rasters = new RasterDataNode[count];
        for (int i = 0; i < count; i++) {
            rasters[i] = new ValueBand("b" + i);
            product.addBand((Band) rasters[i]);
        }
        return rasters;
    }

    @Test
    @STTM("SNAP-4380")
    public void testShowsAtMostThreeValuesAndClears() throws Exception {
        final List<Runnable> tasks = new ArrayList<>();
        final RasterDataNode[] rasters = createRasters(4);
        final PixelValueStatus[] status = new PixelValueStatus[1];
        SwingUtilities.invokeAndWait(() -> status[0] = new PixelValueStatus(() -> List.<RasterDataNode[]>of(rasters),
                                                                            tasks::add));
        final GeoPos inside = new GeoPos(49.9, 10.1);

        SwingUtilities.invokeAndWait(() -> status[0].showValuesAt(inside));
        tasks.remove(0).run();
        SwingUtilities.invokeAndWait(() -> { });
        assertEquals("b0: 1.0" + PixelValueStatus.SEPARATOR + "b1: 1.0" + PixelValueStatus.SEPARATOR + "b2: 1.0",
                     status[0].getText());

        // the mouse leaves the globe before the values are read: they are not shown
        SwingUtilities.invokeAndWait(() -> {
            status[0].showValuesAt(inside);
            status[0].showValuesAt(null);
        });
        tasks.remove(0).run();
        SwingUtilities.invokeAndWait(() -> { });
        assertEquals(" ", status[0].getText());

        // nothing shown on the globe
        final PixelValueStatus[] empty = new PixelValueStatus[1];
        SwingUtilities.invokeAndWait(() -> {
            empty[0] = new PixelValueStatus(List::of, tasks::add);
            empty[0].showValuesAt(inside);
        });
        assertEquals(" ", empty[0].getText());
        assertEquals(0, tasks.size());
    }

    @Test
    @STTM("SNAP-4380")
    public void testThreeTypicalValuesFitTheStatusBar() throws Exception {
        final String three = String.join(PixelValueStatus.SEPARATOR, "B4: 1234.56789 dB", "B3: 1234.56789 dB",
                                         "B2: 1234.56789 dB");
        final JComponent[] row = new JComponent[1];
        final PixelValueStatus[] status = new PixelValueStatus[1];
        SwingUtilities.invokeAndWait(() -> {
            status[0] = new PixelValueStatus(List::of, Runnable::run);
            // WorldWind's status bar: equal cells for the position, the altitude and the download state
            final JPanel statusBar = new JPanel(new GridLayout(1, 0));
            for (int i = 0; i < 4; i++) {
                statusBar.add(new JLabel("Lat  -45.1234°"));
            }
            row[0] = AppPanel.createStatusRow(statusBar, status[0]);
            // a typical view width
            row[0].setSize(1000, 24);
            row[0].doLayout();
        });
        final int needed = status[0].getFontMetrics(status[0].getFont()).stringWidth(three);
        assertTrue("label " + status[0].getWidth() + " px for " + needed + " px of text",
                   status[0].getWidth() >= needed);
        // and its width does not jump with each value
        final int width = status[0].getPreferredSize().width;
        SwingUtilities.invokeAndWait(() -> status[0].setText("b: 1"));
        assertEquals(width, status[0].getPreferredSize().width);
    }
}
