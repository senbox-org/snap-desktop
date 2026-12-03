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

/**
 * The geophysical values of a tile, uncoloured, for colouring on the GPU: a new colouring then only changes the
 * shader's settings, not the tile. Tile pixel (0, 0) is the north-west corner.
 *
 * @param bands  1, or 3 for RGB
 * @param values the values, band-interleaved, multiplied by the pixel's validity: linear texture filtering then
 *               averages only valid neighbours once divided by the filtered validity
 * @param valid  per pixel 1 if all bands are valid there, 0 otherwise (also outside the raster)
 */
public record RawTile(int bands, int width, int height, float[] values, float[] valid) {

    public RawTile {
        if (bands != 1 && bands != 3) {
            throw new IllegalArgumentException("1 or 3 bands expected, got " + bands);
        }
        if (values.length != bands * width * height || valid.length != width * height) {
            throw new IllegalArgumentException("array sizes do not match " + width + " x " + height);
        }
    }
}
