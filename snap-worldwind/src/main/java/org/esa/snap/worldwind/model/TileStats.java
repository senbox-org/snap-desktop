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

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

/**
 * Counters and stage timings of the tile pipeline, to find out where the time of a full-resolution image goes.
 * Thread-safe and cheap enough to stay on in production: only adders are touched on the hot path.
 */
public final class TileStats {

    private static final String[] COUNTERS = {"queued", "rendered", "dropped", "failed", "absent",
            "geometryHit", "geometryMiss", "diskHit", "diskMiss", "diskDropped", "diskBypass"};

    /**
     * The global instance used by the renderer and layers unless a test supplies its own.
     */
    public static final TileStats GLOBAL = new TileStats();

    public enum Stage {GEOCODE, READ, COLOUR, UPLOAD, DISK_READ, DISK_WRITE}

    private final Map<String, LongAdder> counters = new LinkedHashMap<>();
    private final LongAdder[] stageNanos = new LongAdder[Stage.values().length];
    private final LongAdder[] stageCounts = new LongAdder[Stage.values().length];
    private final LongAdder textureBytes = new LongAdder();

    public TileStats() {
        for (String name : COUNTERS) {
            counters.put(name, new LongAdder());
        }
        for (int i = 0; i < stageNanos.length; i++) {
            stageNanos[i] = new LongAdder();
            stageCounts[i] = new LongAdder();
        }
    }

    public void count(final String counter) {
        adder(counter).increment();
    }

    public long getCount(final String counter) {
        return adder(counter).sum();
    }

    public void time(final Stage stage, final long nanos) {
        stageNanos[stage.ordinal()].add(nanos);
        stageCounts[stage.ordinal()].increment();
    }

    /**
     * @return the mean duration of a stage in milliseconds, 0 if it was never timed
     */
    public double getMeanMillis(final Stage stage) {
        final long n = stageCounts[stage.ordinal()].sum();
        return n == 0 ? 0.0 : stageNanos[stage.ordinal()].sum() / 1e6 / n;
    }

    public long getTextureBytes() {
        return textureBytes.sum();
    }

    public void addTextureBytes(final long delta) {
        textureBytes.add(delta);
    }

    /**
     * One line, in a fixed order: counters, mean stage times in milliseconds, texture memory in MiB.
     */
    public String summary() {
        final StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, LongAdder> entry : counters.entrySet()) {
            sb.append(entry.getKey()).append('=').append(entry.getValue().sum()).append(' ');
        }
        for (Stage stage : Stage.values()) {
            sb.append(stage.name().toLowerCase()).append('=')
                    .append(String.format(Locale.ROOT, "%.2f", getMeanMillis(stage))).append("ms ");
        }
        // what the layers installed: WorldWind evicts textures from its caches without telling them
        sb.append("texturesInstalled=").append(String.format(Locale.ROOT, "%.1f", getTextureBytes() / 1048576.0)).append("MiB");
        return sb.toString();
    }

    public void reset() {
        counters.values().forEach(LongAdder::reset);
        for (int i = 0; i < stageNanos.length; i++) {
            stageNanos[i].reset();
            stageCounts[i].reset();
        }
        textureBytes.reset();
    }

    private LongAdder adder(final String counter) {
        final LongAdder adder = counters.get(counter);
        if (adder == null) {
            throw new IllegalArgumentException("Unknown counter: " + counter);
        }
        return adder;
    }
}
