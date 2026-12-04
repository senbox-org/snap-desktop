package org.esa.snap.worldwind.layers;

import com.bc.ceres.annotation.STTM;
import com.jogamp.common.nio.Buffers;
import com.jogamp.opengl.GL;
import com.jogamp.opengl.GL2;
import com.jogamp.opengl.GLCapabilities;
import com.jogamp.opengl.GLContext;
import com.jogamp.opengl.GLDrawableFactory;
import com.jogamp.opengl.GLOffscreenAutoDrawable;
import com.jogamp.opengl.GLProfile;
import com.jogamp.opengl.util.texture.Texture;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.ColorPaletteDef;
import org.esa.snap.core.datamodel.ImageInfo;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.RGBChannelDef;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.worldwind.model.RawTile;
import org.esa.snap.worldwind.model.ShaderColouring;
import org.junit.Assume;
import org.junit.Test;

import java.awt.Color;
import java.nio.ByteBuffer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * The colour program on a real OpenGL context: what the GPU draws for a pixel against what
 * {@link ShaderColouring#colourOf} computes. Skipped where no OpenGL 2 profile is available.
 */
public class ColourProgramGLTest {

    private static final int SIZE = 4;

    private static Band band(final Product product, final String name) {
        final Band band = new Band(name, ProductData.TYPE_FLOAT32, 1, 1);
        band.setRasterData(ProductData.createInstance(new float[]{0}));
        product.addBand(band);
        return band;
    }

    @Test
    @STTM("SNAP-4380")
    public void testProgramCompilesAndColoursAPixel() {
        final GLProfile profile;
        final GLOffscreenAutoDrawable drawable;
        try {
            Assume.assumeTrue("no OpenGL 2 profile", GLProfile.isAvailable(GLProfile.GL2));
            profile = GLProfile.get(GLProfile.GL2);
            final GLCapabilities capabilities = new GLCapabilities(profile);
            capabilities.setOnscreen(false);
            capabilities.setAlphaBits(8);
            drawable = GLDrawableFactory.getFactory(profile).createOffscreenAutoDrawable(null, capabilities, null,
                                                                                           SIZE, SIZE);
            drawable.display();
        } catch (RuntimeException | LinkageError e) {
            Assume.assumeNoException("no offscreen OpenGL drawable", e);
            return;
        }
        final GLContext context = drawable.getContext();
        context.makeCurrent();
        try {
            final GL2 gl = context.getGL().getGL2();
            Assume.assumeTrue("no float textures", gl.isExtensionAvailable("GL_ARB_texture_float"));
            final ColourProgram program = ColourProgram.get(gl);
            assertNotNull("the program compiles and links", program);

            final Product product = new Product("p", "TEST", 1, 1);
            final Band grey = band(product, "v");
            final ImageInfo palette = new ImageInfo(new ColorPaletteDef(new ColorPaletteDef.Point[]{
                    new ColorPaletteDef.Point(-20, Color.BLUE), new ColorPaletteDef.Point(0, Color.GREEN),
                    new ColorPaletteDef.Point(30, Color.YELLOW), new ColorPaletteDef.Point(40, Color.RED)}));
            final ShaderColouring single = ShaderColouring.of(new RasterDataNode[]{grey}, palette);
            for (float value : new float[]{-17.3f, 4.4f, 22.2f, 38.8f}) {
                assertDrawn(gl, program, single, new RawTile(1, 1, 1, new float[]{value}, new float[]{1}), value);
            }

            final ImageInfo logPalette = new ImageInfo(new ColorPaletteDef(1, 1000));
            logPalette.setLogScaled(true);
            final ShaderColouring log = ShaderColouring.of(new RasterDataNode[]{grey}, logPalette);
            assertDrawn(gl, program, log, new RawTile(1, 1, 1, new float[]{42f}, new float[]{1}), 42f);

            final RGBChannelDef channels = new RGBChannelDef(new String[]{"r", "g", "b"});
            channels.setMaxDisplaySample(0, 100);
            channels.setMinDisplaySample(1, 10);
            channels.setMaxDisplaySample(1, 250);
            channels.setGamma(1, 0.6);
            channels.setMaxDisplaySample(2, 1);
            channels.setGamma(2, 1.8);
            final RasterDataNode[] rgbRasters = {band(product, "r"), band(product, "g"), band(product, "b")};
            final ShaderColouring rgb = ShaderColouring.of(rgbRasters, new ImageInfo(channels));
            final float[] pixel = {55.0f, 140.2f, 0.37f};
            assertDrawn(gl, program, rgb, new RawTile(3, 1, 1, pixel.clone(), new float[]{1}), pixel);
        } finally {
            context.release();
            drawable.destroy();
        }
    }

    /**
     * Draws a quad with a 1 x 1 tile through the program and compares the result with the CPU reference.
     */
    private static void assertDrawn(final GL2 gl, final ColourProgram program, final ShaderColouring colouring,
                                    final RawTile raw, final float... values) {
        final Texture tile = new Texture(gl, GpuColouredTiledLayer.textureData(raw));
        final Texture mask = new Texture(gl, ColourProgram.maskData(gl.getGLProfile()));
        final Texture lut = colouring.getBands() == 1 ? ColourProgram.createLut(gl, colouring) : null;
        try {
            gl.glViewport(0, 0, SIZE, SIZE);
            gl.glDisable(GL.GL_BLEND);
            gl.glDisable(GL.GL_DEPTH_TEST);
            gl.glClearColor(0, 0, 0, 0);
            gl.glClear(GL.GL_COLOR_BUFFER_BIT);
            for (int unit = 0; unit < 3; unit++) {
                gl.glActiveTexture(GL.GL_TEXTURE0 + unit);
                gl.glMatrixMode(GL.GL_TEXTURE);
                gl.glLoadIdentity();
            }
            gl.glMatrixMode(GL2.GL_PROJECTION);
            gl.glLoadIdentity();
            gl.glMatrixMode(GL2.GL_MODELVIEW);
            gl.glLoadIdentity();
            gl.glActiveTexture(GL.GL_TEXTURE0);
            tile.bind(gl);
            gl.glActiveTexture(GL.GL_TEXTURE1);
            mask.bind(gl);
            if (lut != null) {
                gl.glActiveTexture(GL.GL_TEXTURE2);
                lut.bind(gl);
            }
            gl.glActiveTexture(GL.GL_TEXTURE0);
            program.use(gl, colouring, 1f, 1, 2);
            gl.glBegin(GL2.GL_QUADS);
            final float[][] corners = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};
            for (float[] corner : corners) {
                gl.glMultiTexCoord2f(GL.GL_TEXTURE0, corner[0], corner[1]);
                gl.glMultiTexCoord2f(GL.GL_TEXTURE1, corner[0], corner[1]);
                gl.glVertex2f(corner[0] * 2 - 1, corner[1] * 2 - 1);
            }
            gl.glEnd();
            gl.glUseProgram(0);
            gl.glFinish();
            final ByteBuffer pixel = Buffers.newDirectByteBuffer(4);
            gl.glReadPixels(SIZE / 2, SIZE / 2, 1, 1, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, pixel);
            assertEquals("no GL error", GL.GL_NO_ERROR, gl.glGetError());
            final int argb = (pixel.get(3) & 0xFF) << 24 | (pixel.get(0) & 0xFF) << 16 | (pixel.get(1) & 0xFF) << 8 |
                    (pixel.get(2) & 0xFF);
            final int expected = colouring.colourOf(values);
            for (int shift = 0; shift <= 24; shift += 8) {
                assertEquals(String.format("expected %08x, drawn %08x", expected, argb),
                             (expected >>> shift) & 0xFF, (argb >>> shift) & 0xFF, 2);
            }
        } finally {
            tile.destroy(gl);
            mask.destroy(gl);
            if (lut != null) {
                lut.destroy(gl);
            }
        }
    }
}
