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

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Tile geometries of one tiling, least recently used dropped first once their memory exceeds a budget. A colour
 * change creates a new image of the product but the tiles still cover the same raster pixels, so the new image
 * finds its geometry here instead of inverting the geo-coding again.
 * <p>
 * The budget belongs to a {@link Store}, which the caches of all products share ({@link #createShared}), so that
 * many open products do not each hold a full budget: the geometries used least recently, of whichever product, go
 * first. A cache with a budget of its own has a store of its own.
 * <p>
 * The ids only identify a tile within one tiling: a cache must only be shared by images whose rasters have the same
 * geo-coding and size. Thread-safe.
 */
public final class TileGeometryCache {

    /**
     * The memory budget of the tile geometries of all products, and their order of use.
     */
    public static final class Store {

        private record Key(TileGeometryCache owner, TileId id) {
        }

        private final long maxBytes;
        private final LinkedHashMap<Key, TileGeometry> entries = new LinkedHashMap<>(256, 0.75f, true);
        private long bytes;

        public Store(final long maxBytes) {
            this.maxBytes = maxBytes;
        }

        public long getMaxBytes() {
            return maxBytes;
        }

        public synchronized long getSizeInBytes() {
            return bytes;
        }

        private synchronized TileGeometry get(final TileGeometryCache owner, final TileId id) {
            return entries.get(new Key(owner, id));
        }

        private synchronized void put(final TileGeometryCache owner, final TileId id, final TileGeometry geometry,
                                      final long generation) {
            if (generation != owner.generation) {
                return; // computed before the owner was cleared
            }
            final Key key = new Key(owner, id);
            final TileGeometry old = entries.put(key, geometry);
            if (old != null) {
                remove(owner, old);
            }
            bytes += geometry.sizeInBytes();
            owner.bytes += geometry.sizeInBytes();
            owner.ids.add(id);
            final Iterator<Map.Entry<Key, TileGeometry>> it = entries.entrySet().iterator();
            while (bytes > maxBytes && it.hasNext()) {
                final Map.Entry<Key, TileGeometry> eldest = it.next();
                if (eldest.getKey().equals(key)) {
                    continue; // the entry just added stays, even if larger than the budget on its own
                }
                it.remove();
                remove(eldest.getKey().owner(), eldest.getValue());
                eldest.getKey().owner().ids.remove(eldest.getKey().id());
            }
        }

        private void remove(final TileGeometryCache owner, final TileGeometry geometry) {
            bytes -= geometry.sizeInBytes();
            owner.bytes -= geometry.sizeInBytes();
        }

        private synchronized void clear(final TileGeometryCache owner) {
            owner.generation++;
            for (TileId id : owner.ids) {
                final TileGeometry geometry = entries.remove(new Key(owner, id));
                if (geometry != null) {
                    remove(owner, geometry);
                }
            }
            owner.ids.clear();
        }

        private synchronized long sizeOf(final TileGeometryCache owner) {
            return owner.bytes;
        }

        private synchronized long generationOf(final TileGeometryCache owner) {
            return owner.generation;
        }
    }

    private static final Store SHARED = new Store(Math.min(256L << 20, Runtime.getRuntime().maxMemory() / 16));

    private final Store store;
    // the ids and bytes of this cache in the store; guarded by the store
    private final Set<TileId> ids = new HashSet<>();
    private long bytes;
    // counts the clears; guarded by the store
    private long generation;

    /**
     * A cache with a budget of its own.
     */
    public TileGeometryCache(final long maxBytes) {
        this(new Store(maxBytes));
    }

    public TileGeometryCache(final Store store) {
        this.store = store;
    }

    /**
     * A cache in the store shared by all products: at most 256 MiB, or a sixteenth of the heap if that is less.
     */
    public static TileGeometryCache createShared() {
        return new TileGeometryCache(SHARED);
    }

    public static Store sharedStore() {
        return SHARED;
    }

    public Store getStore() {
        return store;
    }

    /**
     * @return the geometry of the tile, or null if not cached
     */
    public TileGeometry get(final TileId id) {
        return store.get(this, id);
    }

    public void put(final TileId id, final TileGeometry geometry) {
        store.put(this, id, geometry, generation());
    }

    /**
     * Caches a geometry computed since {@link #generation()} gave this value; dropped if the cache was cleared since,
     * so that a tile rendered while its product was hidden or removed does not fill the cache again.
     */
    public void put(final TileId id, final TileGeometry geometry, final long generation) {
        store.put(this, id, geometry, generation);
    }

    /**
     * Changes with every {@link #clear()}: taken before a geometry is computed, and given to {@link #put}.
     */
    public long generation() {
        return store.generationOf(this);
    }

    public void clear() {
        store.clear(this);
    }

    /**
     * The bytes of this cache's geometries; the store may hold those of other caches too.
     */
    public long getSizeInBytes() {
        return store.sizeOf(this);
    }
}
