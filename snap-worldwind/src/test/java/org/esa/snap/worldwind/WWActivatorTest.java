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
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductManager;
import org.esa.snap.worldwind.model.TileDiskCache;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The activator follows the data changes of the products opened in SNAP, for the disk cache of product tiles.
 */
public class WWActivatorTest {

    @Test
    @STTM("SNAP-4380")
    public void testOpenedProductsAreFollowedAndClosedOnesReleased() {
        final ProductManager manager = new ProductManager();
        final Product alreadyOpen = new Product("open", "TEST", 4, 4);
        manager.addProduct(alreadyOpen);
        try {
            WWActivator.track(manager);
            assertTrue("open before the activator ran", TileDiskCache.isTrackingDataChanges(alreadyOpen));

            final Product opened = new Product("opened", "TEST", 4, 4);
            manager.addProduct(opened);
            assertTrue("opened later", TileDiskCache.isTrackingDataChanges(opened));

            manager.removeProduct(opened);
            assertFalse("closed: released", TileDiskCache.isTrackingDataChanges(opened));
            assertTrue(TileDiskCache.isTrackingDataChanges(alreadyOpen));
        } finally {
            TileDiskCache.untrackDataChanges(alreadyOpen);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testProductsOfSnapsProductManagerAreFollowedThroughTheLookup() {
        // SnapApp is a registered service: the lookup creates it wherever snap-rcp is on the class path, as here
        WWActivator.followProductData();
        final org.esa.snap.rcp.SnapApp app = org.openide.util.Lookup.getDefault().lookup(org.esa.snap.rcp.SnapApp.class);
        org.junit.Assume.assumeNotNull(app);
        final Product opened = new Product("opened in SNAP", "TEST", 4, 4);
        app.getProductManager().addProduct(opened);
        try {
            assertTrue(TileDiskCache.isTrackingDataChanges(opened));
        } finally {
            app.getProductManager().removeProduct(opened);
        }
        assertFalse(TileDiskCache.isTrackingDataChanges(opened));
    }
}
