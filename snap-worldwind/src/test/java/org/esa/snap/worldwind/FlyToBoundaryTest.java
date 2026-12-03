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
import org.esa.snap.core.datamodel.GeoCoding;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.PixelPos;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.ui.product.ProductSceneView;
import org.esa.snap.worldwind.layers.ViewExtentLayer;
import org.esa.snap.worldwind.model.GeoBounds;
import org.junit.Test;

import java.awt.Rectangle;
import java.util.List;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Fly to through the boundaries it is given in SNAP: the product boundary ({@code WWAnalysisToolView.boundaryOf}) and
 * the image view extent ({@code ViewExtentLayer.extentOf}), for geo-codings that have no position on part of the edge.
 */
public class FlyToBoundaryTest {

    private static final GeoPos INVALID = new GeoPos(Double.NaN, Double.NaN);

    /**
     * A geo-coding given by a function of the pixel; the function returns null where there is no position.
     */
    private static GeoCoding geoCoding(final Function<PixelPos, GeoPos> f) {
        final GeoCoding gc = mock(GeoCoding.class);
        when(gc.canGetGeoPos()).thenReturn(true);
        when(gc.canGetPixelPos()).thenReturn(true);
        when(gc.getGeoPos(any(PixelPos.class), any())).thenAnswer(invocation -> {
            final GeoPos pos = f.apply(invocation.getArgument(0));
            return pos != null ? new GeoPos(pos.lat, pos.lon) : INVALID;
        });
        return gc;
    }

    /**
     * 200 degrees of longitude at 60..70 N, one degree per pixel; the lower half (the southern edge, the lower ends
     * of the sides) has no positions.
     */
    private static GeoCoding wideSwathWithoutLowerHalf() {
        return geoCoding(p -> p.y > 5 ? null : new GeoPos(70 - p.y, GeoBounds.normalizeLon(p.x)));
    }

    /**
     * A square around the north pole, 0.2 degrees of latitude per pixel from the centre (50, 50); a stretch of the
     * upper edge, 44 degrees of longitude but only about 8 degrees long there (at 79 N), has no positions.
     */
    private static GeoCoding polarSquareWithShortGap() {
        return geoCoding(p -> {
            if (p.y < 2 && p.x > 30 && p.x < 70) {
                return null;
            }
            final double dx = p.x - 50;
            final double dy = p.y - 50;
            return new GeoPos(90 - Math.hypot(dx, dy) * 0.2, Math.toDegrees(Math.atan2(dx, -dy)));
        });
    }

    private static Product productWith(final int width, final int height, final GeoCoding gc) {
        final Product product = new Product("p", "T", width, height);
        final Band band = product.addBand("b", ProductData.TYPE_FLOAT32);
        band.setGeoCoding(gc);
        return product;
    }

    private static ProductSceneView viewOf(final GeoCoding gc, final Rectangle visible) {
        final RasterDataNode raster = mock(RasterDataNode.class);
        when(raster.getGeoCoding()).thenReturn(gc);
        final ProductSceneView view = mock(ProductSceneView.class);
        when(view.getRaster()).thenReturn(raster);
        when(view.getVisibleImageBounds()).thenReturn(visible);
        return view;
    }

    private static boolean hasNull(final GeoPos[] boundary) {
        for (GeoPos pos : boundary) {
            if (pos == null) {
                return true;
            }
        }
        return false;
    }

    @Test
    @STTM("SNAP-4380")
    public void testProductBoundaryKeepsInvalidEdgePointsAndALongGapBreaksTheRing() {
        final GeoPos[] boundary = WWAnalysisToolView.boundaryOf(productWith(200, 10, wideSwathWithoutLowerHalf()));
        assertNotNull(boundary);
        assertTrue("invalid edge points are kept as placeholders", hasNull(boundary));

        final double[] target = FlyTo.target(boundary);
        assertNotNull(target);
        assertTrue("not over the pole: " + target[0], target[0] > 60 && target[0] < 70);
        assertEquals("the middle of the valid positions", 100, target[1], 1.0);
    }

    @Test
    @STTM("SNAP-4380")
    public void testViewExtentKeepsInvalidEdgePointsAndALongGapBreaksTheRing() {
        final ProductSceneView view = viewOf(wideSwathWithoutLowerHalf(), new Rectangle(0, 0, 200, 10));

        final List<GeoPos> extent = ViewExtentLayer.extentOf(view, ViewExtentLayer.POINTS_PER_EDGE, true);
        assertEquals(4 * ViewExtentLayer.POINTS_PER_EDGE, extent.size());
        assertTrue(extent.contains(null));
        // the outline variant still drops them
        assertTrue(ViewExtentLayer.extentOf(view, ViewExtentLayer.POINTS_PER_EDGE).size() < extent.size());

        final GeoPos[] boundary = WWAnalysisToolView.selectionBoundary(view, null);
        final double[] target = FlyTo.target(boundary);
        assertNotNull(target);
        assertTrue("not over the pole: " + target[0], target[0] > 60 && target[0] < 70);
        assertEquals(100, target[1], 13);
    }

    @Test
    @STTM("SNAP-4380")
    public void testPolarProductWithAShortGapStillGoesOverThePole() {
        final GeoCoding gc = polarSquareWithShortGap();
        final GeoPos[] boundary = WWAnalysisToolView.boundaryOf(productWith(100, 100, gc));
        assertNotNull(boundary);
        assertTrue(hasNull(boundary));
        assertEquals("over the pole", 90, FlyTo.target(boundary)[0], 1e-9);

        // the view extent, 8 points per edge: two neighbouring points of the upper edge missing
        final List<GeoPos> extent = ViewExtentLayer.extentOf(viewOf(gc, new Rectangle(0, 0, 100, 100)),
                                                              ViewExtentLayer.POINTS_PER_EDGE, true);
        assertNull(extent.get(3));
        assertNull(extent.get(4));
        assertEquals("over the pole", 90, FlyTo.target(extent.toArray(new GeoPos[0]))[0], 1e-9);
    }

    @Test
    @STTM("SNAP-4380")
    public void testViewWithoutAnyPositionFallsBackToTheProduct() {
        final Product product = productWith(200, 10, wideSwathWithoutLowerHalf());
        // a view of a part with no position at all
        final ProductSceneView view = viewOf(wideSwathWithoutLowerHalf(), new Rectangle(0, 7, 200, 3));
        final GeoPos[] boundary = WWAnalysisToolView.selectionBoundary(view, product);
        assertNotNull(boundary);
        assertNotNull(FlyTo.target(boundary));
    }

    @Test
    @STTM("SNAP-4380")
    public void testLongGapIsMeasuredOnItsParallel() {
        // 40 degrees of longitude missing: long at 20 N, short at 85 N
        assertTrue(FlyTo.isLongGap(40, 20, 20));
        final GeoPos[] ring = new GeoPos[36];
        for (int i = 0; i < ring.length; i++) {
            ring[i] = i == 7 || i == 8 || i == 9 ? null : new GeoPos(85, 175 - 10 * i);
        }
        assertEquals(90, FlyTo.target(ring)[0], 1e-9);
        assertTrue(!FlyTo.isLongGap(40, 85, 85));
        // the neighbour nearer the equator decides
        assertTrue(FlyTo.isLongGap(40, 85, 20));
    }
}
