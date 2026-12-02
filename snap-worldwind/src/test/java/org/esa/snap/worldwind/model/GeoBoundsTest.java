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
package org.esa.snap.worldwind.model;

import com.bc.ceres.annotation.STTM;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class GeoBoundsTest {

    @Test(timeout = 5000)
    @STTM("SNAP-4380")
    public void testNormalizeLon() {
        assertEquals(10, GeoBounds.normalizeLon(370), 1e-9);
        assertEquals(-170, GeoBounds.normalizeLon(190), 1e-9);
        assertEquals(170, GeoBounds.normalizeLon(-190), 1e-9);
        assertEquals(180, GeoBounds.normalizeLon(180), 0);
        assertEquals(-180, GeoBounds.normalizeLon(-180), 0);
        assertEquals("as before: from above, 180", 180, GeoBounds.normalizeLon(540), 0);
        assertEquals(0, GeoBounds.normalizeLon(720), 1e-9);
        // a broken geo-coding's huge finite longitude: subtracting 360 never changes it
        final double huge = GeoBounds.normalizeLon(1e300);
        assertTrue(String.valueOf(huge), huge >= -180 && huge <= 180);
        assertTrue(GeoBounds.normalizeLon(-1e300) >= -180);
    }

    @Test
    @STTM("SNAP-4380")
    public void testResolutionFromAnotherPixelWhenTheCentreHasNoPosition() {
        // a swath with a gap in the middle (e.g. a no-data seam in its geo-coding)
        final org.esa.snap.core.datamodel.GeoCoding geoCoding = org.mockito.Mockito.mock(
                org.esa.snap.core.datamodel.GeoCoding.class);
        org.mockito.Mockito.when(geoCoding.getGeoPos(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> {
                    final org.esa.snap.core.datamodel.PixelPos p = invocation.getArgument(0);
                    if (Math.abs(p.x - 50) < 5 && Math.abs(p.y - 50) < 5) {
                        return new org.esa.snap.core.datamodel.GeoPos(Double.NaN, Double.NaN);
                    }
                    return new org.esa.snap.core.datamodel.GeoPos(50 - 0.01 * p.y, 10 + 0.01 * p.x);
                });
        final double resolution = GeoBounds.resolutionDeg(geoCoding, 100, 100);
        assertEquals(0.01 * Math.cos(Math.toRadians(50)), resolution, 1e-3);
    }
}
