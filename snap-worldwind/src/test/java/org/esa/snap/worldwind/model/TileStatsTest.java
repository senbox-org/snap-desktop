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
import java.util.concurrent.CountDownLatch;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class TileStatsTest {

    @Test
    @STTM("SNAP-4380")
    public void testCountsAndMeans() {
        final TileStats stats = new TileStats();
        for (int i = 0; i < 3; i++) {
            stats.count("rendered");
        }
        stats.time(TileStats.Stage.READ, 1_000_000L);
        stats.time(TileStats.Stage.READ, 3_000_000L);

        assertEquals(3, stats.getCount("rendered"));
        assertEquals(2.0, stats.getMeanMillis(TileStats.Stage.READ), 1e-9);
        assertEquals(0.0, stats.getMeanMillis(TileStats.Stage.UPLOAD), 0.0);
        assertTrue(stats.summary(), stats.summary().contains("rendered=3"));

        stats.addTextureBytes(100);
        stats.addTextureBytes(-40);
        assertEquals(60, stats.getTextureBytes());

        stats.reset();
        assertEquals(0, stats.getCount("rendered"));
        assertEquals(0, stats.getTextureBytes());
    }

    @Test
    @STTM("SNAP-4380")
    public void testConcurrentCounting() throws Exception {
        final TileStats stats = new TileStats();
        final CountDownLatch start = new CountDownLatch(1);
        final List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            final Thread thread = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                for (int i = 0; i < 10_000; i++) {
                    stats.count("queued");
                }
            });
            thread.start();
            threads.add(thread);
        }
        start.countDown();
        for (Thread thread : threads) {
            thread.join();
        }
        assertEquals(80_000, stats.getCount("queued"));
    }

    @Test(expected = IllegalArgumentException.class)
    @STTM("SNAP-4380")
    public void testUnknownCounterIsRejected() {
        new TileStats().count("bogus");
    }

    @Test
    @STTM("SNAP-4380")
    public void testTextureMemoryIsNamedAsInstalled() {
        final TileStats stats = new TileStats();
        stats.addTextureBytes(3L << 20);
        // WorldWind evicts textures without telling the layers: the figure counts what was installed
        assertTrue(stats.summary(), stats.summary().contains("texturesInstalled=3.0MiB"));
    }
}
