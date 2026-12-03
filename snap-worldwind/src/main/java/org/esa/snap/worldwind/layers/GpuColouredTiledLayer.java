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
import com.jogamp.opengl.GLContext;
import com.jogamp.opengl.util.GLPixelBuffer;
import com.jogamp.opengl.util.texture.Texture;
import com.jogamp.opengl.util.texture.TextureData;
import gov.nasa.worldwind.Configuration;
import gov.nasa.worldwind.avlist.AVKey;
import gov.nasa.worldwind.cache.GpuResourceCache;
import gov.nasa.worldwind.layers.TextureTile;
import gov.nasa.worldwind.render.DrawContext;
import gov.nasa.worldwind.render.SurfaceTileRenderer;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.worldwind.model.GeoBounds;
import org.esa.snap.worldwind.model.RawTile;
import org.esa.snap.worldwind.model.RawTileRenderer;
import org.esa.snap.worldwind.model.ShaderColouring;

import java.nio.FloatBuffer;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * A product image whose tiles hold the geophysical values and are coloured by {@link ColourProgram} while drawn, so
 * that new colours take effect in the next frame without rendering a tile again (see docs/WorldWind-Review.md,
 * section 7e). Experimental and off by default (preference {@code snap.worldwind.gpuColouring}).
 * <p>
 * Tiles are float textures: one band as luminance-alpha (value times validity, validity), RGB as RGBA (values times
 * validity, validity), without mipmaps. They are not kept on disk.
 */
class GpuColouredTiledLayer extends ProductImageTiledLayer {

    private final RawTileRenderer rawRenderer;
    private volatile ShaderColouring colouring;
    // the palette texture in WorldWind's GPU cache is keyed by the colouring it was made for; EDT (GL thread) only
    private ShaderColouring lutColouring;
    // set when drawing failed: the layer is then unusable and replaced by a baked one
    private volatile boolean drawFailed;
    private volatile Throwable drawFailure;
    // the first draw failure of the session is logged in full, later ones briefly; both at FINE, as the image layer
    // logs the one warning of the fallback
    private static final AtomicBoolean failureLogged = new AtomicBoolean();
    // whether each context can colour on the GPU, and why not, decided once: a probe texture is created to find out
    private static final Map<GLContext, Support> SUPPORT = new WeakHashMap<>();
    // why this layer's context cannot colour on the GPU, if it is known
    private volatile Throwable unsupportedCause;

    private record Support(boolean supported, Throwable cause) {
    }

    // why the last probe of this layer said no; set while SUPPORT is locked
    private String probedReason;

    GpuColouredTiledLayer(final RawTileRenderer rawRenderer, final ShaderColouring colouring, final GeoBounds bounds,
                          final double resolutionDeg) {
        // no coloured renderer: raw tiles are neither coloured on the CPU nor written to the disk cache
        super(null, bounds, resolutionDeg);
        this.rawRenderer = rawRenderer;
        this.colouring = colouring;
    }

    RawTileRenderer getRawRenderer() {
        return rawRenderer;
    }

    ShaderColouring getColouring() {
        return colouring;
    }

    /**
     * Colours the tiles anew from the next frame on; the tiles are kept.
     */
    void setColouring(final ShaderColouring colouring) {
        this.colouring = colouring;
        firePropertyChange(AVKey.LAYER, null, this);
    }

    /**
     * True if the layer can be drawn: it has not failed to draw, and the context supports it.
     */
    boolean isUsable(final DrawContext dc) {
        return !drawFailed && supportsGpuColouring(dc);
    }

    /**
     * True if this context has float textures, enough texture units and the colour program; decided once per context.
     */
    boolean supportsGpuColouring(final DrawContext dc) {
        final GL gl = dc.getGL();
        if (gl == null) {
            return false;
        }
        final GLContext context = gl.getContext();
        Support support;
        synchronized (SUPPORT) {
            support = SUPPORT.get(context);
            if (support == null) {
                // a driver that throws in the probe is not probed again in every frame, and the frame goes on
                try {
                    probedReason = null;
                    support = computeGpuSupport(gl) ? new Support(true, null) :
                            new Support(false, causeOfNoSupport(context));
                } catch (RuntimeException | LinkageError e) {
                    support = new Support(false, new IllegalStateException(
                            "the OpenGL driver failed while it was probed for float textures", e));
                }
                SUPPORT.put(context, support);
            }
        }
        if (!support.supported()) {
            unsupportedCause = support.cause();
        }
        return support.supported();
    }

    /**
     * Asks the context: the extension and the number of texture units, then a probe texture of each float format,
     * as WorldWind's tile renderer would swallow the failure of a real tile's texture, and the colour program.
     * <p>
     * The probe uploads with {@code glTexImage2D} directly, not through JOGL's {@code TextureIO} as WorldWind does
     * for the tiles: the formats, type and filtering are the same, but a driver that fails only on JOGL's path (its
     * pixel-store settings or mipmap generation) is not found by the probe; the GL error check after each frame
     * ({@link #draw}) catches that case instead.
     */
    boolean computeGpuSupport(final GL gl) {
        final String reason = unsupportedReason(gl);
        probedReason = reason;
        return reason == null;
    }

    /**
     * Why the context cannot colour on the GPU, or null if it can; each reason its own message, for the warning of
     * the fallback.
     */
    static String unsupportedReason(final GL gl) {
        if (!gl.isGL2()) {
            return "the OpenGL context has no GL2 profile";
        }
        if (!gl.isExtensionAvailable("GL_ARB_texture_float")) {
            return "the OpenGL driver lacks the extension GL_ARB_texture_float (float textures)";
        }
        final int[] units = new int[1];
        gl.glGetIntegerv(GL2ES2.GL_MAX_TEXTURE_IMAGE_UNITS, units, 0);
        if (units[0] < 4) {
            return "the graphics card has " + units[0] + " texture units, 4 are needed";
        }
        if (!probeFloatTextures(gl)) {
            return "the OpenGL driver rejects float textures (GL_LUMINANCE_ALPHA32F, GL_RGBA32F)";
        }
        if (ColourProgram.get(gl.getGL2()) == null) {
            return "the colour program could not be built";
        }
        return null;
    }

    /**
     * The cause of the warning when the probe said no: the reason, with the colour program's failure if that was it.
     */
    private Throwable causeOfNoSupport(final GLContext context) {
        final Throwable programFailure = ColourProgram.getFailure(context);
        String reason = probedReason;
        if (reason == null) {
            // decided by an override of computeGpuSupport (tests)
            reason = programFailure != null ? "the colour program could not be built" : "not supported by the context";
        }
        return new IllegalStateException("No GPU colouring: " + reason, programFailure);
    }

    /**
     * Creates and uploads a small texture of each float format the tiles use (luminance-alpha for one band, RGBA for
     * RGB), with linear filtering as WorldWind sets it, and deletes it again.
     *
     * @return true if the driver reported no error
     */
    static boolean probeFloatTextures(final GL gl) {
        clearErrors(gl);
        // the texture WorldWind has bound is bound again afterwards
        final int[] previous = new int[1];
        gl.glGetIntegerv(GL.GL_TEXTURE_BINDING_2D, previous, 0);
        final int[] texture = new int[1];
        gl.glGenTextures(1, texture, 0);
        boolean ok = true;
        try {
            gl.glBindTexture(GL.GL_TEXTURE_2D, texture[0]);
            gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_LINEAR);
            gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_LINEAR);
            final int[][] formats = {{GL.GL_LUMINANCE_ALPHA32F, GL.GL_LUMINANCE_ALPHA, 2}, {GL.GL_RGBA32F, GL.GL_RGBA, 4}};
            for (int[] format : formats) {
                final FloatBuffer pixels = Buffers.newDirectFloatBuffer(2 * 2 * format[2]);
                gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, format[0], 2, 2, 0, format[1], GL.GL_FLOAT, pixels);
                ok &= gl.glGetError() == GL.GL_NO_ERROR;
            }
        } finally {
            gl.glBindTexture(GL.GL_TEXTURE_2D, previous[0]);
            gl.glDeleteTextures(1, texture, 0);
        }
        if (!ok) {
            SystemUtils.LOG.fine("WorldWind: float textures are rejected by the OpenGL driver");
        }
        clearErrors(gl);
        return ok;
    }

    /**
     * Clears the errors left by earlier calls, so that they are not taken for those of the next ones; bounded, as a
     * lost context may report errors for ever.
     */
    private static void clearErrors(final GL gl) {
        for (int i = 0; i < 16 && gl.glGetError() != GL.GL_NO_ERROR; i++) {
            // cleared
        }
    }

    /**
     * Lets support be decided again (for tests).
     */
    static void resetSupport() {
        synchronized (SUPPORT) {
            SUPPORT.clear();
        }
    }

    @Override
    Object renderContent(final TextureTile tile) {
        return rawRenderer.render(tileId(tile), tile.getSector().getMinLatitude().degrees,
                                  tile.getSector().getMaxLatitude().degrees, tile.getSector().getMinLongitude().degrees,
                                  tile.getSector().getMaxLongitude().degrees, tile.getWidth(), tile.getHeight());
    }

    @Override
    void installContent(final TextureTile tile, final Object content) {
        installRawTexture(tile, (RawTile) content);
    }

    /**
     * Turns a raw tile into texture data for WorldWind (replaced in tests).
     */
    void installRawTexture(final TextureTile tile, final RawTile raw) {
        tile.setTextureData(textureData(raw));
        TextureTile.getMemoryCache().add(tile.getTileKey(), tile);
    }

    @Override
    long tileTextureBytes() {
        // 2 or 4 floats per pixel, no mipmaps
        return (long) TILE_SIZE * TILE_SIZE * 4 * (rawRenderer.getBands() == 1 ? 2 : 4);
    }

    /**
     * Float texture data of a raw tile, rows from north to south as WorldWind expects of image data.
     */
    static TextureData textureData(final RawTile raw) {
        final int pixels = raw.width() * raw.height();
        final int channels = raw.bands() == 1 ? 2 : 4;
        final FloatBuffer buffer = Buffers.newDirectFloatBuffer(pixels * channels);
        final float[] values = raw.values();
        final float[] valid = raw.valid();
        for (int i = 0; i < pixels; i++) {
            if (raw.bands() == 1) {
                buffer.put(values[i]);
            } else {
                buffer.put(values[3 * i]).put(values[3 * i + 1]).put(values[3 * i + 2]);
            }
            buffer.put(valid[i]);
        }
        buffer.rewind();
        return new FloatTextureData(raw.width(), raw.height(), raw.bands() == 1, buffer);
    }

    /**
     * Float texture data. JOGL's own constructors only take pixel formats with a {@code PixelFormat} counterpart, which
     * float formats lack; {@code Texture} reads the format and type through the getters overridden here.
     */
    private static final class FloatTextureData extends TextureData {

        private final int pixelFormat;

        FloatTextureData(final int width, final int height, final boolean luminanceAlpha, final FloatBuffer buffer) {
            super(Configuration.getMaxCompatibleGLProfile());
            this.width = width;
            this.height = height;
            this.internalFormat = luminanceAlpha ? GL.GL_LUMINANCE_ALPHA32F : GL.GL_RGBA32F;
            this.pixelFormat = luminanceAlpha ? GL.GL_LUMINANCE_ALPHA : GL.GL_RGBA;
            this.pixelAttributes = GLPixelBuffer.GLPixelAttributes.UNDEF;
            this.mipmap = false;
            this.mustFlipVertically = true;
            this.buffer = buffer;
            this.alignment = 4;
            this.estimatedMemorySize = buffer.capacity() * Float.BYTES;
        }

        @Override
        public int getPixelFormat() {
            return pixelFormat;
        }

        @Override
        public int getPixelType() {
            return GL.GL_FLOAT;
        }
    }

    /**
     * Draws the tiles through the colour program. A failure (a texture or program the driver rejects) is not thrown
     * to WorldWind, which would report it in every frame: the layer becomes unusable, and {@link ProductImageLayer}
     * replaces it by a baked one.
     */
    @Override
    protected void draw(final DrawContext dc) {
        final ShaderColouring colouring = this.colouring;
        if (colouring == null || !isUsable(dc)) {
            return;
        }
        final GL gl = dc.getGL();
        try {
            // errors left by the layers drawn before are not this layer's: cleared before its first GL call
            if (gl != null) {
                drainPendingErrors(gl);
            }
            drawColoured(dc, colouring);
            // WorldWind's tile renderer catches the exceptions of a tile's texture, and the driver raises none: an
            // error after the draw is the only trace of a texture it rejected
            final int error = gl != null ? gl.glGetError() : GL.GL_NO_ERROR;
            if (error != GL.GL_NO_ERROR) {
                drawFailed(new IllegalStateException(String.format("OpenGL error 0x%04x while drawing", error)));
            }
        } catch (RuntimeException e) {
            drawFailed(e);
        }
    }

    /**
     * Clears the GL errors left by earlier calls of the frame (other layers), logged at FINE; bounded, as a lost
     * context may report errors for ever. Usually a single call that finds none.
     */
    private void drainPendingErrors(final GL gl) {
        StringBuilder drained = null;
        for (int i = 0; i < 8; i++) {
            final int error = gl.glGetError();
            if (error == GL.GL_NO_ERROR) {
                break;
            }
            drained = (drained == null ? new StringBuilder() : drained.append(", "))
                    .append(String.format("0x%04x", error));
        }
        if (drained != null) {
            SystemUtils.LOG.fine("WorldWind: OpenGL error(s) " + drained + " left before the product image " +
                                 getName() + " was drawn; not counted against it");
        }
    }

    /**
     * Marks the layer unusable after a failure to draw it. Logged at FINE: {@link ProductImageLayer} logs the
     * fallback to the CPU once, as a warning with this failure.
     */
    void drawFailed(final Throwable e) {
        drawFailed = true;
        drawFailure = e;
        SystemUtils.LOG.log(Level.FINE, "WorldWind: unable to colour the product image " + getName() + " on the GPU; " +
                                        "it is coloured on the CPU instead", failureLogged.compareAndSet(false, true) ? e : null);
        // the next frame replaces the layer
        firePropertyChange(AVKey.LAYER, null, this);
    }

    /**
     * The failure that made the layer unusable (a failed draw, or why its context cannot colour on the GPU: the
     * colour program or the probe failed), or null.
     */
    Throwable getDrawFailure() {
        return drawFailure != null ? drawFailure : unsupportedCause;
    }

    /**
     * Lets the next draw failure be logged in full again, and support be decided again (for tests).
     */
    static void resetFailureLog() {
        failureLogged.set(false);
        resetSupport();
    }

    /**
     * WorldWind's surface tile renderer binds the tile on unit 0 and its sector mask on unit 1 (unit 2 when it draws
     * tile outlines on unit 1), so the palette goes on the next unit; the program and the units are restored
     * afterwards, also after a failure, as WorldWind's attribute stack does not cover them.
     */
    void drawColoured(final DrawContext dc, final ShaderColouring colouring) {
        final GL2 gl = dc.getGL().getGL2();
        final ColourProgram program = ColourProgram.get(gl);
        final SurfaceTileRenderer tileRenderer = dc.getGeographicSurfaceTileRenderer();
        final boolean outlines = tileRenderer != null && tileRenderer.isShowImageTileOutlines() &&
                dc.getGLRuntimeCapabilities().getNumTextureUnits() > 2;
        final int maskUnit = outlines ? 2 : 1;
        final int lutUnit = maskUnit + 1;
        try {
            if (colouring.getBands() == 1) {
                final Texture lut = lutTexture(dc, gl, colouring);
                gl.glActiveTexture(GL.GL_TEXTURE0 + lutUnit);
                lut.bind(gl);
            }
            gl.glActiveTexture(GL.GL_TEXTURE0);
            program.use(gl, colouring, (float) getOpacity(), maskUnit, lutUnit);
            super.draw(dc);
        } finally {
            gl.glUseProgram(0);
            gl.glActiveTexture(GL.GL_TEXTURE0 + lutUnit);
            gl.glBindTexture(GL.GL_TEXTURE_2D, 0);
            gl.glActiveTexture(GL.GL_TEXTURE0);
        }
    }

    /**
     * The palette texture of the colouring, kept in WorldWind's GPU cache, which deletes it when evicted; the texture
     * of the colouring it replaces is removed at once.
     */
    private Texture lutTexture(final DrawContext dc, final GL2 gl, final ShaderColouring colouring) {
        final GpuResourceCache cache = dc.getTextureCache();
        if (lutColouring != null && lutColouring != colouring) {
            cache.remove(lutColouring);
        }
        lutColouring = colouring;
        Texture lut = cache.getTexture(colouring);
        if (lut == null) {
            lut = ColourProgram.createLut(gl, colouring);
            cache.put(colouring, lut);
        }
        return lut;
    }
}
