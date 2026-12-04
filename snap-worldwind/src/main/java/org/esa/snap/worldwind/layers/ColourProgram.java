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
package org.esa.snap.worldwind.layers;

import com.jogamp.common.nio.Buffers;
import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2;
import com.jogamp.opengl.GL2ES2;
import com.jogamp.opengl.GL2GL3;
import com.jogamp.opengl.GLContext;
import com.jogamp.opengl.GLProfile;
import com.jogamp.opengl.util.texture.Texture;
import com.jogamp.opengl.util.texture.TextureData;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.worldwind.model.ShaderColouring;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.logging.Level;

/**
 * The GLSL program that colours raw product tiles (see {@link GpuColouredTiledLayer}) while WorldWind's surface tile
 * renderer draws them, computing what {@link ShaderColouring#colourOf} computes.
 * <p>
 * A fragment program replaces WorldWind's fixed-function texture environment, so the program does that part of its
 * work too: it multiplies by the sector mask WorldWind binds on the texture unit after the tile's (see
 * docs/WorldWind-Review.md, section 7e). The colour is pre-multiplied, as WorldWind blends image layers with
 * {@code GL_ONE, GL_ONE_MINUS_SRC_ALPHA}.
 */
final class ColourProgram {

    /**
     * The tile texture: WorldWind binds it on unit 0, with its texture matrix.
     */
    static final int TILE_UNIT = 0;

    /**
     * GLSL 1.20, compatibility profile: the texture coordinates of WorldWind's terrain geometry go through the texture
     * matrices it sets per tile; ftransform keeps the depth equal to the fixed-function path's.
     */
    static final String VERTEX_SHADER = """
            #version 120
            void main() {
                gl_TexCoord[0] = gl_TextureMatrix[0] * gl_MultiTexCoord0;
                gl_TexCoord[1] = gl_TextureMatrix[1] * gl_MultiTexCoord1;
                gl_Position = ftransform();
            }
            """;

    /**
     * One band: a luminance-alpha tile of value times validity and validity, stretched to a byte index and looked up
     * in the 256 x 1 palette. RGB: an RGBA tile of values times validity and validity, each channel stretched and
     * passed through SNAP's gamma curve. WorldWind gives the sector mask the same coordinates and texture matrix on
     * unit 1 and, with tile outlines, unit 2, so its coordinates are always those of unit 1.
     */
    static final String FRAGMENT_SHADER = """
            #version 120
            uniform sampler2D tile;
            uniform sampler2D lut;
            uniform sampler2D mask;
            uniform int bands;
            uniform vec3 minValue;
            uniform vec3 maxValue;
            uniform vec3 logScaled;
            uniform vec3 gamma;
            uniform vec3 rounding;
            uniform float opacity;

            float byteIndex(float value, float minV, float maxV, float logS, float roundOff) {
                float v = value;
                if (logS > 0.5) {
                    if (value <= 0.0) {
                        return 0.0;
                    }
                    v = log(value) / log(10.0);
                }
                float range = maxV - minV;
                float t = range != 0.0 ? clamp((v - minV) / range, 0.0, 1.0) : 0.0;
                return min(255.0, floor(t * 255.0 + roundOff));
            }

            float gammaCorrected(float index, float g) {
                return min(255.0, floor(pow(index / 255.0, g) * 256.0)) / 255.0;
            }

            void main() {
                vec4 texel = texture2D(tile, gl_TexCoord[0].st);
                float a = texel.a;
                if (a < 0.5) {
                    discard;
                }
                vec4 colour;
                if (bands == 1) {
                    float index = byteIndex(texel.r / a, minValue.r, maxValue.r, logScaled.r, rounding.r);
                    colour = texture2D(lut, vec2((index + 0.5) / 256.0, 0.5));
                } else {
                    vec3 v = texel.rgb / a;
                    colour = vec4(
                        gammaCorrected(byteIndex(v.r, minValue.r, maxValue.r, logScaled.r, rounding.r), gamma.r),
                        gammaCorrected(byteIndex(v.g, minValue.g, maxValue.g, logScaled.g, rounding.g), gamma.g),
                        gammaCorrected(byteIndex(v.b, minValue.b, maxValue.b, logScaled.b, rounding.b), gamma.b),
                        1.0);
                }
                float alpha = colour.a * texture2D(mask, gl_TexCoord[1].st).a * opacity;
                gl_FragColor = vec4(colour.rgb * alpha, alpha);
            }
            """;

    // a failed context maps to an empty program, so that it is not compiled again in every frame
    private static final Map<GLContext, Optional<ColourProgram>> PROGRAMS = new WeakHashMap<>();
    // why a context's program could not be made; guarded by PROGRAMS
    private static final Map<GLContext, Throwable> FAILURES = new WeakHashMap<>();

    private final int program;
    private final int tileLocation;
    private final int lutLocation;
    private final int maskLocation;
    private final int bandsLocation;
    private final int minLocation;
    private final int maxLocation;
    private final int logLocation;
    private final int gammaLocation;
    private final int roundingLocation;
    private final int opacityLocation;

    private ColourProgram(final GL2 gl, final int program) {
        this.program = program;
        tileLocation = gl.glGetUniformLocation(program, "tile");
        lutLocation = gl.glGetUniformLocation(program, "lut");
        maskLocation = gl.glGetUniformLocation(program, "mask");
        bandsLocation = gl.glGetUniformLocation(program, "bands");
        minLocation = gl.glGetUniformLocation(program, "minValue");
        maxLocation = gl.glGetUniformLocation(program, "maxValue");
        logLocation = gl.glGetUniformLocation(program, "logScaled");
        gammaLocation = gl.glGetUniformLocation(program, "gamma");
        roundingLocation = gl.glGetUniformLocation(program, "rounding");
        opacityLocation = gl.glGetUniformLocation(program, "opacity");
    }

    /**
     * The program of the current context, compiled on first use.
     *
     * @return the program, or null if it does not compile or link here (logged once)
     */
    static ColourProgram get(final GL2 gl) {
        final GLContext context = gl.getContext();
        synchronized (PROGRAMS) {
            Optional<ColourProgram> program = PROGRAMS.get(context);
            if (program == null) {
                program = Optional.ofNullable(compile(gl));
                PROGRAMS.put(context, program);
            }
            return program.orElse(null);
        }
    }

    /**
     * Notes why a context's program could not be made. Logged at FINE: {@link ProductImageLayer} logs the one warning
     * of the fallback to the CPU, with this cause (see {@link GpuColouredTiledLayer#getDrawFailure}).
     */
    static void compileFailed(final GLContext context, final RuntimeException e) {
        SystemUtils.LOG.log(Level.FINE, "WorldWind: the GPU colour program is not available", e);
        synchronized (PROGRAMS) {
            FAILURES.put(context, e);
        }
    }

    /**
     * Why the context's program could not be made, or null.
     */
    static Throwable getFailure(final GLContext context) {
        synchronized (PROGRAMS) {
            return FAILURES.get(context);
        }
    }

    private static ColourProgram compile(final GL2 gl) {
        int vertex = 0;
        int fragment = 0;
        int program = 0;
        try {
            vertex = compileShader(gl, GL2ES2.GL_VERTEX_SHADER, VERTEX_SHADER);
            fragment = compileShader(gl, GL2ES2.GL_FRAGMENT_SHADER, FRAGMENT_SHADER);
            program = gl.glCreateProgram();
            gl.glAttachShader(program, vertex);
            gl.glAttachShader(program, fragment);
            gl.glLinkProgram(program);
            final int[] status = new int[1];
            gl.glGetProgramiv(program, GL2ES2.GL_LINK_STATUS, status, 0);
            if (status[0] == GL.GL_FALSE) {
                throw new IllegalStateException("link failed: " + programLog(gl, program));
            }
            // flagged for deletion with the program
            gl.glDeleteShader(vertex);
            gl.glDeleteShader(fragment);
            return new ColourProgram(gl, program);
        } catch (RuntimeException e) {
            if (program != 0) {
                gl.glDeleteProgram(program);
            }
            if (vertex != 0) {
                gl.glDeleteShader(vertex);
            }
            if (fragment != 0) {
                gl.glDeleteShader(fragment);
            }
            compileFailed(gl.getContext(), e);
            return null;
        }
    }

    private static int compileShader(final GL2 gl, final int type, final String source) {
        final int shader = gl.glCreateShader(type);
        gl.glShaderSource(shader, 1, new String[]{source}, null);
        gl.glCompileShader(shader);
        final int[] status = new int[1];
        gl.glGetShaderiv(shader, GL2ES2.GL_COMPILE_STATUS, status, 0);
        if (status[0] == GL.GL_FALSE) {
            final int[] length = new int[1];
            gl.glGetShaderiv(shader, GL2ES2.GL_INFO_LOG_LENGTH, length, 0);
            final byte[] log = new byte[Math.max(1, length[0])];
            gl.glGetShaderInfoLog(shader, log.length, null, 0, log, 0);
            gl.glDeleteShader(shader);
            throw new IllegalStateException("compile failed: " + new String(log).trim());
        }
        return shader;
    }

    private static String programLog(final GL2 gl, final int program) {
        final int[] length = new int[1];
        gl.glGetProgramiv(program, GL2ES2.GL_INFO_LOG_LENGTH, length, 0);
        final byte[] log = new byte[Math.max(1, length[0])];
        gl.glGetProgramInfoLog(program, log.length, null, 0, log, 0);
        return new String(log).trim();
    }

    /**
     * Makes the program current with the colouring's settings.
     *
     * @param opacity  the layer's opacity
     * @param maskUnit the texture unit of WorldWind's sector mask: 1, or 2 when tile outlines are drawn on unit 1
     * @param lutUnit  the texture unit of the palette, unused by WorldWind
     */
    void use(final GL2 gl, final ShaderColouring colouring, final float opacity, final int maskUnit, final int lutUnit) {
        gl.glUseProgram(program);
        gl.glUniform1i(tileLocation, TILE_UNIT);
        gl.glUniform1i(lutLocation, lutUnit);
        gl.glUniform1i(maskLocation, maskUnit);
        final int bands = colouring.getBands();
        gl.glUniform1i(bandsLocation, bands);
        final float[] min = new float[3];
        final float[] max = new float[3];
        final float[] log = new float[3];
        final float[] gamma = new float[3];
        final float[] rounding = new float[3];
        for (int c = 0; c < bands; c++) {
            min[c] = colouring.getMin(c);
            max[c] = colouring.getMax(c);
            log[c] = colouring.isLogScaled(c) ? 1f : 0f;
            gamma[c] = colouring.getGamma(c);
            rounding[c] = colouring.getRounding(c);
        }
        gl.glUniform3f(minLocation, min[0], min[1], min[2]);
        gl.glUniform3f(maxLocation, max[0], max[1], max[2]);
        gl.glUniform3f(logLocation, log[0], log[1], log[2]);
        gl.glUniform3f(gammaLocation, gamma[0], gamma[1], gamma[2]);
        gl.glUniform3f(roundingLocation, rounding[0], rounding[1], rounding[2]);
        gl.glUniform1f(opacityLocation, opacity);
    }

    /**
     * The palette of a one-band colouring as a 256 x 1 texture, sampled at texel centres without filtering.
     */
    static Texture createLut(final GL2 gl, final ShaderColouring colouring) {
        final IntBuffer argb = Buffers.newDirectIntBuffer(colouring.getLut());
        // GL_UNSIGNED_INT_8_8_8_8_REV with GL_BGRA reads an int as ARGB whatever the byte order
        final TextureData data = new TextureData(gl.getGLProfile(), GL.GL_RGBA8, 256, 1, 0, GL.GL_BGRA,
                                                 GL2GL3.GL_UNSIGNED_INT_8_8_8_8_REV, false, false, false, argb, null);
        final Texture lut = new Texture(gl, data);
        lut.setTexParameteri(gl, GL.GL_TEXTURE_MIN_FILTER, GL.GL_NEAREST);
        lut.setTexParameteri(gl, GL.GL_TEXTURE_MAG_FILTER, GL.GL_NEAREST);
        lut.setTexParameteri(gl, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE);
        lut.setTexParameteri(gl, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE);
        return lut;
    }

    /**
     * A 1 x 1 opaque mask, standing in for WorldWind's sector mask where the program is used without WorldWind.
     */
    static TextureData maskData(final GLProfile profile) {
        final ByteBuffer alpha = Buffers.newDirectByteBuffer(new byte[]{(byte) 0xFF, 0, 0, 0});
        return new TextureData(profile, GL.GL_ALPHA, 1, 1, 0, GL.GL_ALPHA, GL.GL_UNSIGNED_BYTE, false, false, false,
                               alpha, null);
    }
}
