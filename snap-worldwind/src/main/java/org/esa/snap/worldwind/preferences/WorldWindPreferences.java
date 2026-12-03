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
package org.esa.snap.worldwind.preferences;

import gov.nasa.worldwind.WorldWind;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.runtime.Config;
import org.esa.snap.worldwind.model.TileDiskCache;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.prefs.Preferences;

/**
 * The WorldWind preferences of SNAP.
 */
public final class WorldWindPreferences {

    public static final String WMS_SERVERS = "snap.worldwind.wmsServers";
    public static final String LAST_DATA_DIR = "snap.worldwind.lastDataDir";
    public static final String OFFLINE = "snap.worldwind.offline";
    public static final String CACHE_DIR = "snap.worldwind.cacheDir";
    public static final String LOCAL_DEM = "snap.worldwind.localDem";
    public static final String LOCAL_DEM_DIR = "snap.worldwind.localDemDir";
    /**
     * Size of the texture caches in MB; 0 or absent chooses it from the screen size.
     */
    public static final String TEXTURE_CACHE_MB = "snap.worldwind.textureCacheMB";
    /**
     * Shows the tile pipeline statistics as an overlay on the globe.
     */
    public static final String DEBUG_OVERLAY = "snap.worldwind.debugOverlay";
    /**
     * Keeps rendered full-resolution tiles of saved products on disk.
     */
    public static final String DISK_CACHE = "snap.worldwind.diskCache";
    /**
     * Size limit of the disk cache of product tiles in MB.
     */
    public static final String DISK_CACHE_MB = "snap.worldwind.diskCacheMB";
    static final int DEFAULT_DISK_CACHE_MB = 2048;
    /**
     * The smallest limit, as the options page offers it; a smaller value (e.g. set in snap.properties) is raised to it.
     */
    static final int MIN_DISK_CACHE_MB = 64;
    /**
     * Colours full-resolution product images on the GPU, so that a colour change does not render the tiles again
     * (experimental).
     */
    public static final String GPU_COLOURING = "snap.worldwind.gpuColouring";

    // created once; read without a lock by the images' disk cache supplier, on every tile
    private static volatile TileDiskCache productTileCache;
    /**
     * The DISK_CACHE preference as last read, or null when it must be read again; asked on every tile, so it is not
     * read from the preferences each time. A new holder replaces it on every change (by a preference listener and by
     * setDiskCacheEnabled), and a reader stores what it read only if the holder it started from is still there: an
     * image thread that read the old value cannot store it over a newer switch.
     */
    private record DiskCacheSwitch(Boolean enabled) {
    }

    private static final AtomicReference<DiskCacheSwitch> diskCacheEnabled =
            new AtomicReference<>(new DiskCacheSwitch(null));
    // the preference nodes listened to for the switch
    private static final Set<Preferences> listened = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * System property that makes WorldWind keep its tile cache in {@code <value>/WorldWindData}; read once, when
     * WorldWind creates its file store.
     */
    static final String WORLDWIND_STORE_PROPERTY = "gov.nasa.worldwind.platform.alluser.store";
    /**
     * Name of the folder WorldWind creates in the cache location.
     */
    public static final String WORLDWIND_DATA_FOLDER = "WorldWindData";

    /**
     * WMS servers offered by the "Add WMS Layer" dialog, checked 2026-10-19.
     */
    static final String DEFAULT_WMS_SERVERS = String.join("\n",
            "https://gibs.earthdata.nasa.gov/wms/epsg4326/best/wms.cgi",
            "https://tiles.maps.eox.at/wms");

    private WorldWindPreferences() {
    }

    // the preferences used instead of SNAP's (for tests)
    private static volatile Preferences override;
    // runs after the disk cache switch was read from the preferences, before it is kept (for tests)
    static volatile Runnable afterDiskCacheRead;

    static Preferences preferences() {
        final Preferences node = override;
        return node != null ? node : Config.instance().preferences();
    }

    /**
     * Uses these preferences instead of SNAP's; null for SNAP's again (for tests).
     */
    static void usePreferences(final Preferences node) {
        override = node;
        diskCacheEnabled.set(new DiskCacheSwitch(null));
    }

    public static List<String> getWmsServers() {
        return parseLines(preferences().get(WMS_SERVERS, DEFAULT_WMS_SERVERS));
    }

    /**
     * Stores the WMS servers; the default list is not stored, so that later changes of the default reach the user.
     */
    public static void setWmsServers(final List<String> servers) {
        if (servers.equals(parseLines(DEFAULT_WMS_SERVERS))) {
            preferences().remove(WMS_SERVERS);
        } else {
            preferences().put(WMS_SERVERS, String.join("\n", servers));
        }
    }

    /**
     * Stores the DEM folder; SNAP's DEM folder is not stored, so that it follows a moved auxdata folder.
     */
    public static void setLocalDemDir(final String dir) {
        final String trimmed = dir == null ? "" : dir.trim();
        if (trimmed.isEmpty() || new File(trimmed).equals(defaultLocalDemDir())) {
            preferences().remove(LOCAL_DEM_DIR);
        } else {
            preferences().put(LOCAL_DEM_DIR, trimmed);
        }
    }

    static File defaultLocalDemDir() {
        return SystemUtils.getAuxDataPath().resolve("dem").toFile();
    }

    /**
     * True if the tile cache folder can be used: empty (WorldWind's default), or a folder that exists and is writable,
     * or can be created in a writable folder.
     */
    public static boolean isUsableCacheDir(final String dir) {
        if (dir == null || dir.trim().isEmpty()) {
            return true;
        }
        File folder = new File(dir.trim()).getAbsoluteFile();
        if (folder.exists()) {
            return folder.isDirectory() && folder.canWrite();
        }
        while (folder != null && !folder.exists()) {
            folder = folder.getParentFile();
        }
        return folder != null && folder.isDirectory() && folder.canWrite();
    }

    public static boolean isOffline() {
        return preferences().getBoolean(OFFLINE, false);
    }

    /**
     * The folder chosen for WorldWind's tile cache, or null for WorldWind's default location.
     */
    public static File getCacheDir() {
        final String dir = preferences().get(CACHE_DIR, "").trim();
        return dir.isEmpty() ? null : new File(dir);
    }

    public static int getTextureCacheMB() {
        return Math.max(0, preferences().getInt(TEXTURE_CACHE_MB, 0));
    }

    public static void setTextureCacheMB(final int megabytes) {
        if (megabytes > 0) {
            preferences().putInt(TEXTURE_CACHE_MB, megabytes);
        } else {
            preferences().remove(TEXTURE_CACHE_MB);
        }
    }

    public static boolean isDiskCacheEnabled() {
        final DiskCacheSwitch seen = diskCacheEnabled.get();
        if (seen.enabled() != null) {
            return seen.enabled();
        }
        final Preferences preferences = preferences();
        listenTo(preferences);
        final boolean enabled = preferences.getBoolean(DISK_CACHE, true);
        final Runnable hook = afterDiskCacheRead;
        if (hook != null) {
            hook.run();
        }
        // kept only if nothing changed the switch since it was read
        diskCacheEnabled.compareAndSet(seen, new DiskCacheSwitch(enabled));
        return enabled;
    }

    private static void listenTo(final Preferences preferences) {
        synchronized (listened) {
            if (listened.add(preferences)) {
                preferences.addPreferenceChangeListener(event -> {
                    if (DISK_CACHE.equals(event.getKey())) {
                        diskCacheEnabled.set(new DiskCacheSwitch(null));
                        if (Boolean.parseBoolean(event.getNewValue())) {
                            resumeDiskCacheWriting();
                        }
                    }
                });
            }
        }
    }

    /**
     * Switches the disk cache of product tiles on or off; the images shown stop or start using it with their next
     * tile.
     */
    public static void setDiskCacheEnabled(final boolean enabled) {
        preferences().putBoolean(DISK_CACHE, enabled);
        diskCacheEnabled.set(new DiskCacheSwitch(enabled));
        if (enabled) {
            resumeDiskCacheWriting();
        }
    }

    /**
     * Switching the cache on tries writing again, if failures (a full disk, a read-only folder) switched it off.
     */
    private static void resumeDiskCacheWriting() {
        final TileDiskCache cache = productTileCache;
        if (cache != null) {
            cache.resumeWriting();
        }
    }

    /**
     * Off by default; images shown after a change use the new setting.
     */
    public static boolean isGpuColouringEnabled() {
        return preferences().getBoolean(GPU_COLOURING, false);
    }

    /**
     * The limit in MB: the default if not set or not positive, and at least {@link #MIN_DISK_CACHE_MB}.
     */
    public static int getDiskCacheMB() {
        final int megabytes = preferences().getInt(DISK_CACHE_MB, DEFAULT_DISK_CACHE_MB);
        return megabytes > 0 ? Math.max(MIN_DISK_CACHE_MB, megabytes) : DEFAULT_DISK_CACHE_MB;
    }

    /**
     * Stores the size limit and applies it to the cache; the default is not stored, so that it can change later.
     */
    public static void setDiskCacheMB(final int megabytes) {
        if (megabytes > 0 && megabytes != DEFAULT_DISK_CACHE_MB) {
            preferences().putInt(DISK_CACHE_MB, megabytes);
        } else {
            preferences().remove(DISK_CACHE_MB);
        }
        synchronized (WorldWindPreferences.class) {
            if (productTileCache != null) {
                productTileCache.setMaxBytes((long) getDiskCacheMB() << 20);
            }
        }
    }

    /**
     * The disk cache of product tiles shared by all globes, in SNAP's cache folder; created, with its writer thread,
     * on first use by an image while the cache is enabled.
     */
    public static TileDiskCache getProductTileCache() {
        final TileDiskCache cache = productTileCache;
        if (cache != null) {
            return cache;
        }
        synchronized (WorldWindPreferences.class) {
            if (productTileCache == null) {
                productTileCache = new TileDiskCache(TileDiskCache.defaultRoot(), (long) getDiskCacheMB() << 20,
                                                     TileDiskCache.newWriter());
            }
            return productTileCache;
        }
    }

    /**
     * Uses this cache as the product tile cache; null to drop it (for tests).
     */
    static void useProductTileCache(final TileDiskCache cache) {
        synchronized (WorldWindPreferences.class) {
            productTileCache = cache;
        }
    }

    /**
     * The disk cache of product tiles if an image has created it, else null: the options size and clear its folder
     * without creating it.
     */
    public static TileDiskCache getProductTileCacheIfCreated() {
        return productTileCache;
    }

    public static boolean isDebugOverlayEnabled() {
        return preferences().getBoolean(DEBUG_OVERLAY, false);
    }

    public static boolean isLocalDemEnabled() {
        return preferences().getBoolean(LOCAL_DEM, false);
    }

    /**
     * The folder searched for DEM GeoTIFFs; by default SNAP's DEM folder, where SNAP keeps the tiles it downloads.
     */
    public static File getLocalDemDir() {
        final String dir = preferences().get(LOCAL_DEM_DIR, "").trim();
        return dir.isEmpty() ? defaultLocalDemDir() : new File(dir);
    }

    /**
     * Applies the cache location and the offline mode. Called by the module activator and again before each globe's
     * layers are created, as the activator is started in the background and may come later; it must run before
     * WorldWind creates its file store, and a later change of the cache location needs a restart.
     */
    public static synchronized void applyAtStartup() {
        final File cacheDir = getCacheDir();
        if (cacheDir != null && System.getProperty(WORLDWIND_STORE_PROPERTY) == null) {
            System.setProperty(WORLDWIND_STORE_PROPERTY, cacheDir.getAbsolutePath());
        }
        if (isOffline()) {
            WorldWind.setOfflineMode(true);
        }
    }

    /**
     * Non-empty, trimmed lines of a text, without duplicates.
     */
    static List<String> parseLines(final String text) {
        final List<String> lines = new ArrayList<>();
        if (text == null) {
            return lines;
        }
        for (String line : text.split("\\R")) {
            final String trimmed = line.trim();
            if (!trimmed.isEmpty() && !lines.contains(trimmed)) {
                lines.add(trimmed);
            }
        }
        return lines;
    }
}
