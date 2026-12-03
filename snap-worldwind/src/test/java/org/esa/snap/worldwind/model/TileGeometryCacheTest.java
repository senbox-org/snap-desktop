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

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class TileGeometryCacheTest {

    private static final TileGeometry GEOMETRY = TileGeometry.NONE;

    private static TileId id(final int i) {
        return new TileId(5, 0, i, 512, 512);
    }

    @Test
    @STTM("SNAP-4380")
    public void testCachesOfManyProductsShareOneBudget() {
        final long size = GEOMETRY.sizeInBytes();
        assertTrue(size > 0);
        final TileGeometryCache.Store store = new TileGeometryCache.Store(10 * size);
        final List<TileGeometryCache> caches = new ArrayList<>();
        for (int product = 0; product < 4; product++) {
            final TileGeometryCache cache = new TileGeometryCache(store);
            caches.add(cache);
            for (int i = 0; i < 5; i++) {
                cache.put(id(i), GEOMETRY);
                assertTrue("total " + store.getSizeInBytes(), store.getSizeInBytes() <= 10 * size);
            }
        }
        long sum = 0;
        for (TileGeometryCache cache : caches) {
            sum += cache.getSizeInBytes();
        }
        assertEquals(store.getSizeInBytes(), sum);
        assertEquals(10 * size, sum);
        // least recently used first, across products
        assertEquals(0, caches.get(0).getSizeInBytes());
        assertEquals(0, caches.get(1).getSizeInBytes());
        assertEquals(5 * size, caches.get(3).getSizeInBytes());

        // a hit makes an entry recent: the next one evicted is another
        assertNotNull(caches.get(2).get(id(0)));
        caches.get(0).put(id(9), GEOMETRY);
        assertSame(GEOMETRY, caches.get(2).get(id(0)));
        assertNull(caches.get(2).get(id(1)));

        // the ids are per cache
        assertNull(caches.get(1).get(id(4)));

        // clearing one product frees its share
        final long before = store.getSizeInBytes();
        final long cleared = caches.get(3).getSizeInBytes();
        caches.get(3).clear();
        assertEquals(0, caches.get(3).getSizeInBytes());
        assertEquals(before - cleared, store.getSizeInBytes());
        assertNull(caches.get(3).get(id(4)));
    }

    @Test
    @STTM("SNAP-4380")
    public void testSharedStoreBudgetFollowsTheHeap() {
        final long budget = TileGeometryCache.sharedStore().getMaxBytes();
        assertTrue(budget > 0);
        assertTrue(budget <= 256L << 20);
        assertTrue(budget <= Runtime.getRuntime().maxMemory() / 16);
        assertSame(TileGeometryCache.sharedStore(), TileGeometryCache.createShared().getStore());
    }

    @Test
    @STTM("SNAP-4380")
    public void testAStandaloneCacheKeepsItsOwnBudget() {
        final long size = GEOMETRY.sizeInBytes();
        final TileGeometryCache cache = new TileGeometryCache(2 * size);
        for (int i = 0; i < 5; i++) {
            cache.put(id(i), GEOMETRY);
        }
        assertEquals(2 * size, cache.getSizeInBytes());
        assertNotNull(cache.get(id(4)));
        assertNull(cache.get(id(0)));
    }

    @Test
    @STTM("SNAP-4380")
    public void testGeometryComputedAcrossAClearIsNotCached() throws Exception {
        final TileGeometryCache cache = new TileGeometryCache(1L << 24);
        final org.esa.snap.core.datamodel.GeoCoding geoCoding = org.mockito.Mockito.spy(
                new org.esa.snap.core.datamodel.CrsGeoCoding(org.geotools.referencing.crs.DefaultGeographicCRS.WGS84,
                                                             200, 100, 10.0, 51.0, 0.01, 0.01, 0.0, 0.0));
        final java.util.concurrent.atomic.AtomicBoolean cleared = new java.util.concurrent.atomic.AtomicBoolean();
        // the product is hidden (its geometries cleared) while a render thread inverts the geo-coding of a tile
        org.mockito.Mockito.doAnswer(invocation -> {
            if (cleared.compareAndSet(false, true)) {
                cache.clear();
            }
            return invocation.callRealMethod();
        }).when(geoCoding).getPixelPos(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        final ProductTileRenderer renderer = new ProductTileRenderer(
                geoCoding, 200, 100, org.mockito.Mockito.mock(com.bc.ceres.multilevel.MultiLevelSource.class), cache);

        final TileId tile = id(1);
        assertNotNull(renderer.geometry(tile, 50.2, 50.8, 10.5, 11.5, 64, 64));
        assertNull("not put back into the cleared cache", cache.get(tile));
        assertEquals(0, cache.getSizeInBytes());

        // a geometry computed after the clear is cached as before
        assertNotNull(renderer.geometry(tile, 50.2, 50.8, 10.5, 11.5, 64, 64));
        assertNotNull(cache.get(tile));
    }
}
