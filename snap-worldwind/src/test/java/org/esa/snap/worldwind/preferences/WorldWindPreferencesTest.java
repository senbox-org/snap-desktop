package org.esa.snap.worldwind.preferences;

import com.bc.ceres.annotation.STTM;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WorldWindPreferencesTest {

    @Test
    public void testParseLines() {
        assertEquals(List.of("a", "b"), WorldWindPreferences.parseLines(" a \r\n\n b\na\n"));
        assertTrue(WorldWindPreferences.parseLines(null).isEmpty());
        assertTrue(WorldWindPreferences.parseLines("  \n").isEmpty());
    }

    @Test
    public void testUsableCacheDir() throws Exception {
        assertTrue("empty is WorldWind's default", WorldWindPreferences.isUsableCacheDir(" "));
        final java.io.File folder = java.nio.file.Files.createTempDirectory("cache").toFile();
        try {
            assertTrue(WorldWindPreferences.isUsableCacheDir(folder.getPath()));
            assertTrue("created when needed", WorldWindPreferences.isUsableCacheDir(new java.io.File(folder, "a/b").getPath()));
            final java.io.File file = new java.io.File(folder, "file.txt");
            assertTrue(file.createNewFile());
            assertFalse("a file is not a folder", WorldWindPreferences.isUsableCacheDir(file.getPath()));
            file.delete();
        } finally {
            folder.delete();
        }
    }

    @Test
    public void testDefaultServers() {
        final List<String> servers = WorldWindPreferences.parseLines(WorldWindPreferences.DEFAULT_WMS_SERVERS);
        assertEquals(2, servers.size());
        for (String server : servers) {
            assertTrue(server, server.startsWith("https://"));
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testDiskCacheSwitchTakesEffectAtOnce() {
        // in memory: the developer's SNAP preferences are not touched
        WorldWindPreferences.usePreferences(new MemoryPreferences());
        try {
            WorldWindPreferences.setDiskCacheEnabled(false);
            assertFalse(WorldWindPreferences.isDiskCacheEnabled());
            WorldWindPreferences.setDiskCacheEnabled(true);
            assertTrue(WorldWindPreferences.isDiskCacheEnabled());
        } finally {
            WorldWindPreferences.usePreferences(null);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testSwitchingTheDiskCacheOnResumesWriting() throws Exception {
        final java.nio.file.Path blocked = java.nio.file.Files.createTempFile("blocked", ".file");
        final org.esa.snap.worldwind.model.TileDiskCache cache = new org.esa.snap.worldwind.model.TileDiskCache(
                blocked.resolve("tiles"), 1L << 30, Runnable::run);
        WorldWindPreferences.usePreferences(new MemoryPreferences());
        WorldWindPreferences.useProductTileCache(cache);
        try {
            final java.awt.image.BufferedImage tile = new java.awt.image.BufferedImage(
                    4, 4, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            for (int i = 0; i < 20; i++) {
                cache.write("p", "i", new org.esa.snap.worldwind.model.TileId(1, 0, i, 4, 4), tile);
            }
            assertTrue(cache.isWritingDisabled());
            WorldWindPreferences.setDiskCacheEnabled(false);
            WorldWindPreferences.setDiskCacheEnabled(true);
            assertFalse("switched off and on: writing is tried again", cache.isWritingDisabled());
        } finally {
            WorldWindPreferences.useProductTileCache(null);
            WorldWindPreferences.usePreferences(null);
            java.nio.file.Files.deleteIfExists(blocked);
        }
    }

    /**
     * Preferences in memory, so that the tests change no preference of the developer's SNAP.
     */
    private static final class MemoryPreferences extends java.util.prefs.AbstractPreferences {
        private final java.util.Map<String, String> values = new java.util.HashMap<>();

        MemoryPreferences() {
            super(null, "");
        }

        @Override
        protected void putSpi(final String key, final String value) {
            values.put(key, value);
        }

        @Override
        protected String getSpi(final String key) {
            return values.get(key);
        }

        @Override
        protected void removeSpi(final String key) {
            values.remove(key);
        }

        @Override
        protected void removeNodeSpi() {
        }

        @Override
        protected String[] keysSpi() {
            return values.keySet().toArray(new String[0]);
        }

        @Override
        protected String[] childrenNamesSpi() {
            return new String[0];
        }

        @Override
        protected java.util.prefs.AbstractPreferences childSpi(final String name) {
            throw new UnsupportedOperationException(name);
        }

        @Override
        protected void syncSpi() {
        }

        @Override
        protected void flushSpi() {
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testDiskCacheLimitBelowTheMinimumIsRaisedToIt() {
        final MemoryPreferences node = new MemoryPreferences();
        WorldWindPreferences.usePreferences(node);
        try {
            // e.g. snap.worldwind.diskCacheMB=10 in snap.properties
            node.putInt(WorldWindPreferences.DISK_CACHE_MB, 10);
            assertEquals(WorldWindPreferences.MIN_DISK_CACHE_MB, WorldWindPreferences.getDiskCacheMB());
            node.putInt(WorldWindPreferences.DISK_CACHE_MB, 0);
            assertEquals(WorldWindPreferences.DEFAULT_DISK_CACHE_MB, WorldWindPreferences.getDiskCacheMB());
            node.putInt(WorldWindPreferences.DISK_CACHE_MB, 4096);
            assertEquals(4096, WorldWindPreferences.getDiskCacheMB());
        } finally {
            WorldWindPreferences.usePreferences(null);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testDiskCacheSwitchFollowsThePreferenceNode() throws Exception {
        final MemoryPreferences node = new MemoryPreferences();
        WorldWindPreferences.usePreferences(node);
        try {
            assertTrue("on by default", WorldWindPreferences.isDiskCacheEnabled());
            // set elsewhere (the options of another component, or a script): the listener drops the cached value
            node.putBoolean(WorldWindPreferences.DISK_CACHE, false);
            final long end = System.currentTimeMillis() + 5000;
            while (WorldWindPreferences.isDiskCacheEnabled() && System.currentTimeMillis() < end) {
                Thread.sleep(10);
            }
            assertFalse(WorldWindPreferences.isDiskCacheEnabled());
        } finally {
            WorldWindPreferences.usePreferences(null);
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testReadOfTheOldValueDoesNotUndoANewerSwitch() {
        final MemoryPreferences node = new MemoryPreferences();
        node.putBoolean(WorldWindPreferences.DISK_CACHE, false);
        WorldWindPreferences.usePreferences(node);
        try {
            // an image thread has read "off" when the options switch the cache on
            WorldWindPreferences.afterDiskCacheRead = () -> {
                WorldWindPreferences.afterDiskCacheRead = null;
                WorldWindPreferences.setDiskCacheEnabled(true);
            };
            WorldWindPreferences.isDiskCacheEnabled();
            assertTrue("the newer switch stands", WorldWindPreferences.isDiskCacheEnabled());
        } finally {
            WorldWindPreferences.afterDiskCacheRead = null;
            WorldWindPreferences.usePreferences(null);
        }
    }
}
