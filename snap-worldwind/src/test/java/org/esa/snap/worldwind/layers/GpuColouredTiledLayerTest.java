package org.esa.snap.worldwind.layers;

import com.bc.ceres.annotation.STTM;
import com.jogamp.opengl.GL;
import com.jogamp.opengl.GLContext;
import gov.nasa.worldwind.geom.Sector;
import gov.nasa.worldwind.layers.TextureTile;
import gov.nasa.worldwind.render.DrawContext;
import org.esa.snap.core.datamodel.ColorPaletteDef;
import org.esa.snap.core.datamodel.ImageInfo;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.ui.product.ProductSceneView;
import org.esa.snap.worldwind.model.GeoBounds;
import org.esa.snap.worldwind.model.ProductTileRenderer;
import org.esa.snap.worldwind.model.RawTile;
import org.esa.snap.worldwind.model.RawTileRenderer;
import org.esa.snap.worldwind.model.ShaderColouring;
import org.esa.snap.worldwind.model.TileId;
import org.esa.snap.worldwind.model.TileStats;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;

import static org.esa.snap.worldwind.layers.ProductImageLayerTest.createProduct;
import static org.esa.snap.worldwind.layers.ProductImageLayerTest.mockView;
import static org.esa.snap.worldwind.layers.ProductImageLayerTest.onEDT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The GPU-coloured image layer and how the image layer chooses between it and the baked one, without OpenGL.
 */
public class GpuColouredTiledLayerTest {

    /**
     * A GPU layer whose texture step is replaced, usable or not as the test says, and drawing nothing.
     */
    private static class TestGpuLayer extends GpuColouredTiledLayer {
        final List<TextureTile> installed = new ArrayList<>();
        final boolean usable;

        TestGpuLayer(final RawTileRenderer renderer, final ShaderColouring colouring, final boolean usable) {
            super(renderer, colouring, new GeoBounds(49.5, 50, 10, 11), 0.01);
            this.usable = usable;
        }

        @Override
        void installRawTexture(final TextureTile tile, final RawTile raw) {
            installed.add(tile);
        }

        @Override
        boolean supportsGpuColouring(final DrawContext dc) {
            return usable;
        }

        @Override
        public void render(final DrawContext dc) {
        }

        @Override
        void warmOverview() {
        }
    }

    /**
     * A baked layer drawing nothing.
     */
    private static class StubBakedLayer extends ProductImageTiledLayer {
        StubBakedLayer() {
            super(mock(ProductTileRenderer.class), new GeoBounds(49.5, 50, 10, 11), 0.01);
        }

        @Override
        public void render(final DrawContext dc) {
        }

        @Override
        void warmOverview() {
        }
    }

    private static RawTileRenderer rawRenderer() {
        final RawTileRenderer renderer = mock(RawTileRenderer.class);
        when(renderer.render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(), anyInt(), anyInt()))
                .thenReturn(new RawTile(1, 512, 512, new float[512 * 512], new float[512 * 512]));
        when(renderer.getBands()).thenReturn(1);
        return renderer;
    }

    private static ShaderColouring colouring(final double max) throws Exception {
        final Product product = createProduct("c", true);
        final RasterDataNode band = product.getBand("a");
        return ShaderColouring.of(new RasterDataNode[]{band}, new ImageInfo(new ColorPaletteDef(0, max)));
    }

    @Before
    @After
    public void resetGpuAvailability() {
        ProductImageLayer.resetGpuUnavailable();
        GpuColouredTiledLayer.resetFailureLog();
    }

    /**
     * A usable GPU layer whose colour program fails while drawing; it is drawn as WorldWind draws it, through
     * {@code draw}.
     */
    private static class FailingGpuLayer extends TestGpuLayer {
        final List<Object> rendered;

        FailingGpuLayer(final List<Object> rendered, final ShaderColouring colouring) {
            super(rawRenderer(), colouring, true);
            this.rendered = rendered;
        }

        @Override
        public void render(final DrawContext dc) {
            rendered.add(this);
            draw(dc);
        }

        @Override
        void drawColoured(final DrawContext dc, final ShaderColouring colouring) {
            throw new IllegalStateException("texture rejected by the driver");
        }
    }

    /**
     * A baked layer that fails after being asked to render.
     */
    private static class FailingBakedLayer extends StubBakedLayer {
        final List<Object> rendered;

        FailingBakedLayer(final List<Object> rendered) {
            this.rendered = rendered;
        }

        @Override
        public void render(final DrawContext dc) {
            rendered.add(this);
            throw new IllegalStateException("broken");
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testRecolourDoesNotReRenderTiles() throws Exception {
        final RawTileRenderer renderer = rawRenderer();
        final TestGpuLayer layer = new TestGpuLayer(renderer, colouring(100), true);
        final TileStats stats = new TileStats();
        layer.setStats(stats);
        final TextureTile tile = new TextureTile(Sector.fromDegrees(36, 72, 0, 36), layer.getLevels().getFirstLevel(), 3, 5);
        layer.createRenderTask(tile).run();
        assertEquals(1, layer.installed.size());
        assertTrue(layer.hasInstalledTile(tile.getTileKey()));
        final AtomicInteger redraws = new AtomicInteger();
        layer.addPropertyChangeListener(evt -> redraws.incrementAndGet());
        final long queued = stats.getCount("queued");

        final ShaderColouring brighter = colouring(50);
        layer.setColouring(brighter);

        assertSame(brighter, layer.getColouring());
        assertEquals("a redraw is requested", 1, redraws.get());
        assertEquals("no tile is queued", queued, stats.getCount("queued"));
        verify(renderer, times(1)).render(any(TileId.class), anyDouble(), anyDouble(), anyDouble(), anyDouble(),
                                          anyInt(), anyInt());
        assertEquals(1, layer.installed.size());
        assertTrue("the raw tile stays", layer.hasInstalledTile(tile.getTileKey()));
        // raw renders are timed like baked ones
        assertEquals(1, stats.getCount("rendered"));
    }

    @Test
    @STTM("SNAP-4380")
    public void testRawTilesAreNotKeptOnDisk() throws Exception {
        final TestGpuLayer layer = new TestGpuLayer(rawRenderer(), colouring(100), true);

        assertEquals(null, layer.getRenderer());
    }

    /**
     * An image layer with GPU colouring on, whose GPU and baked layers are stubs listed in the order created.
     */
    private static ProductImageLayer gpuLayer(final List<ProductImageTiledLayer> created, final boolean usable) {
        final ProductImageLayer layer = new ProductImageLayer();
        layer.setGpuColouring(() -> true);
        layer.setGpuLayerFactory((rasters, imageInfo, geometryCache) -> {
            final TestGpuLayer gpu = new TestGpuLayer(rawRenderer(), ShaderColouring.of(rasters, imageInfo), usable);
            created.add(gpu);
            return gpu;
        });
        layer.setTiledLayerFactory((rasters, imageInfo, geometryCache) -> {
            final StubBakedLayer baked = new StubBakedLayer();
            created.add(baked);
            return baked;
        });
        return layer;
    }

    private static PropertyChangeListener lastImageInfoListener(final ProductSceneView view) {
        final ArgumentCaptor<PropertyChangeListener> captor = ArgumentCaptor.forClass(PropertyChangeListener.class);
        verify(view, atLeastOnce()).addPropertyChangeListener(eq(ProductSceneView.PROPERTY_NAME_IMAGE_INFO),
                                                              captor.capture());
        return captor.getValue();
    }

    @Test
    @STTM("SNAP-4380")
    public void testRecolourUpdatesTheGpuLayerInPlace() throws Exception {
        final List<ProductImageTiledLayer> created = Collections.synchronizedList(new ArrayList<>());
        final ProductImageLayer layer = gpuLayer(created, true);
        final Product product = createProduct("p", true);
        final ProductSceneView view = mockView(product.getBand("a"));
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
        });
        assertTrue(layer.awaitPendingImages(10000));
        assertEquals(1, created.size());
        final GpuColouredTiledLayer gpu = (GpuColouredTiledLayer) created.get(0);
        assertSame(gpu, layer.getImage(product).tiledLayer);

        final PropertyChangeListener listener = lastImageInfoListener(view);
        when(view.getImageInfo()).thenReturn(new ImageInfo(new ColorPaletteDef(0, 50)));
        onEDT(() -> listener.propertyChange(new PropertyChangeEvent(view, ProductSceneView.PROPERTY_NAME_IMAGE_INFO,
                                                                    null, null)));
        Thread.sleep(ProductImageLayer.IMAGE_INFO_DELAY_MS * 3);
        assertTrue(layer.awaitPendingImages(10000));

        assertEquals("no new layer", 1, created.size());
        assertSame(gpu, layer.getImage(product).tiledLayer);
        assertEquals("no overlap with a previous layer", null, layer.getImage(product).previous);
        assertEquals(50, gpu.getColouring().getMax(), 1e-6);
        assertFalse(gpu.isDisposed());

        // other bands need a new layer
        onEDT(() -> layer.setSelectedSceneView(mockView(product.getBand("b"))));
        assertTrue(layer.awaitPendingImages(10000));
        assertEquals(2, created.size());
        assertTrue(created.get(1) instanceof GpuColouredTiledLayer);
    }

    @Test
    @STTM("SNAP-4380")
    public void testFallsBackToBakedWhenProgramUnavailable() throws Exception {
        final List<ProductImageTiledLayer> created = Collections.synchronizedList(new ArrayList<>());
        final ProductImageLayer layer = gpuLayer(created, false);
        final Product first = createProduct("first", true);
        onEDT(() -> {
            layer.addProduct(first, null);
            layer.setSelectedSceneView(mockView(first.getBand("a")));
        });
        assertTrue(layer.awaitPendingImages(10000));
        final ProductImageTiledLayer gpu = layer.getImage(first).tiledLayer;
        assertTrue(gpu instanceof GpuColouredTiledLayer);

        // the first frame finds the program unusable
        onEDT(() -> layer.doRender(mock(DrawContext.class)));
        assertTrue(layer.awaitPendingImages(10000));

        final ProductImageTiledLayer replacement = layer.getImage(first).tiledLayer;
        assertTrue(replacement instanceof StubBakedLayer);
        assertTrue(gpu.isDisposed());
        assertTrue(ProductImageLayer.isGpuUnavailable());

        // GPU colouring is not tried again in this session
        final Product second = createProduct("second", true);
        onEDT(() -> {
            layer.addProduct(second, null);
            layer.setSelectedSceneView(mockView(second.getBand("a")));
        });
        assertTrue(layer.awaitPendingImages(10000));
        assertNotNull(layer.getImage(second));
        assertTrue(layer.getImage(second).tiledLayer instanceof StubBakedLayer);
        assertEquals(3, created.size());
    }

    @Test
    @STTM("SNAP-4380")
    public void testDrawFailureFallsBackToBakedWithoutStoppingOtherImages() throws Exception {
        final List<Object> rendered = Collections.synchronizedList(new ArrayList<>());
        final List<ProductImageTiledLayer> baked = Collections.synchronizedList(new ArrayList<>());
        final Product gpuProduct = createProduct("gpu", true);
        final Product otherProduct = createProduct("other", true);
        final ProductImageLayer layer = new ProductImageLayer();
        layer.setGpuColouring(() -> true);
        final ShaderColouring colouring = colouring(100);
        layer.setGpuLayerFactory((rasters, imageInfo, geometryCache) -> new FailingGpuLayer(rendered, colouring));
        layer.setTiledLayerFactory((rasters, imageInfo, geometryCache) -> {
            final StubBakedLayer stub = new StubBakedLayer();
            baked.add(stub);
            return stub;
        });
        onEDT(() -> {
            layer.addProduct(gpuProduct, null);
            layer.setSelectedSceneView(mockView(gpuProduct.getBand("a")));
        });
        assertTrue(layer.awaitPendingImages(10000));
        final GpuColouredTiledLayer gpu = (GpuColouredTiledLayer) layer.getImage(gpuProduct).tiledLayer;
        // the other product fails too, so that whichever is drawn first, the loop must go on to the other
        layer.setGpuColouring(() -> false);
        layer.setTiledLayerFactory((rasters, imageInfo, geometryCache) -> new FailingBakedLayer(rendered));
        onEDT(() -> {
            layer.addProduct(otherProduct, null);
            layer.setSelectedSceneView(mockView(otherProduct.getBand("a")));
        });
        assertTrue(layer.awaitPendingImages(10000));
        final ProductImageTiledLayer other = layer.getImage(otherProduct).tiledLayer;
        layer.setTiledLayerFactory((rasters, imageInfo, geometryCache) -> {
            final StubBakedLayer stub = new StubBakedLayer();
            baked.add(stub);
            return stub;
        });
        final DrawContext dc = mock(DrawContext.class);
        final List<String> warnings = Collections.synchronizedList(new ArrayList<>());
        final Handler handler = new Handler() {
            @Override
            public void publish(final LogRecord record) {
                if (record.getLevel() == Level.WARNING && record.getMessage().contains("GPU")) {
                    warnings.add(record.getMessage() + (record.getThrown() != null ? " cause" : ""));
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        SystemUtils.LOG.addHandler(handler);
        try {
            onEDT(() -> layer.doRender(dc));

            assertTrue("both images were drawn", rendered.contains(gpu) && rendered.contains(other));
            assertFalse("a failed layer is unusable", gpu.isUsable(dc));

            // the next frame replaces it by a baked image
            onEDT(() -> layer.doRender(dc));
            assertTrue(layer.awaitPendingImages(10000));
            assertTrue(layer.getImage(gpuProduct).tiledLayer instanceof StubBakedLayer);
            assertTrue(gpu.isDisposed());
            assertTrue(ProductImageLayer.isGpuUnavailable());
            onEDT(() -> layer.doRender(dc));
            assertEquals("logged once: " + warnings, 1, warnings.size());
            assertTrue("with the cause", warnings.get(0).endsWith(" cause"));
        } finally {
            SystemUtils.LOG.removeHandler(handler);
        }
    }

    /**
     * A GL answering the named calls, with 0, false or null for all others (Mockito cannot mock the JOGL interfaces,
     * which are too large).
     */
    private static GL gl(final java.util.Map<String, java.util.function.Function<Object[], Object>> answers) {
        return (GL) java.lang.reflect.Proxy.newProxyInstance(GL.class.getClassLoader(), new Class<?>[]{GL.class},
                                                             (proxy, method, args) -> {
            final java.util.function.Function<Object[], Object> answer = answers.get(method.getName());
            if (answer != null) {
                return answer.apply(args);
            }
            if (method.getName().equals("hashCode")) {
                return System.identityHashCode(proxy);
            }
            if (method.getName().equals("equals")) {
                return proxy == args[0];
            }
            final Class<?> type = method.getReturnType();
            if (type == boolean.class) {
                return false;
            }
            if (type == int.class) {
                return 0;
            }
            if (type == long.class) {
                return 0L;
            }
            if (type == float.class) {
                return 0f;
            }
            if (type == double.class) {
                return 0.0;
            }
            return null;
        });
    }

    /**
     * A GL whose float textures fail as the driver says: glGetError reports the error of the last glTexImage2D.
     */
    private static GL glRejectingFloatTextures(final boolean reject, final List<String> calls) {
        final int[] error = {GL.GL_NO_ERROR};
        return gl(java.util.Map.of(
                "glGenTextures", args -> {
                    ((int[]) args[1])[(Integer) args[2]] = 42;
                    calls.add("gen");
                    return null;
                },
                "glTexImage2D", args -> {
                    calls.add("image " + args[2]);
                    if (reject) {
                        error[0] = GL.GL_INVALID_ENUM;
                    }
                    return null;
                },
                "glDeleteTextures", args -> {
                    calls.add("delete");
                    return null;
                },
                "glGetError", args -> {
                    final int e = error[0];
                    error[0] = GL.GL_NO_ERROR;
                    return e;
                }));
    }

    @Test
    @STTM("SNAP-4380")
    public void testProbeUploadsBothFloatFormatsAndDeletesTheTexture() {
        final List<String> calls = new ArrayList<>();
        assertTrue(GpuColouredTiledLayer.probeFloatTextures(glRejectingFloatTextures(false, calls)));
        assertTrue(calls.toString(), calls.contains("image " + GL.GL_LUMINANCE_ALPHA32F));
        assertTrue(calls.toString(), calls.contains("image " + GL.GL_RGBA32F));
        assertEquals("deleted", "delete", calls.get(calls.size() - 1));

        final List<String> rejected = new ArrayList<>();
        assertFalse("a driver error is found", GpuColouredTiledLayer.probeFloatTextures(
                glRejectingFloatTextures(true, rejected)));
        assertEquals("deleted after a failure too", "delete", rejected.get(rejected.size() - 1));
    }

    @Test
    @STTM("SNAP-4380")
    public void testGpuSupportIsDecidedOncePerContext() throws Exception {
        final AtomicInteger decided = new AtomicInteger();
        final GpuColouredTiledLayer layer = new GpuColouredTiledLayer(rawRenderer(), colouring(100),
                                                                      new GeoBounds(49.5, 50, 10, 11), 0.01) {
            @Override
            boolean computeGpuSupport(final GL gl) {
                decided.incrementAndGet();
                return true;
            }
        };
        final GLContext context = mock(GLContext.class);
        final GL gl = gl(java.util.Map.of("getContext", args -> context));
        final DrawContext dc = mock(DrawContext.class);
        when(dc.getGL()).thenReturn(gl);

        assertTrue(layer.isUsable(dc));
        assertTrue(layer.isUsable(dc));
        assertTrue(layer.supportsGpuColouring(dc));
        assertEquals(1, decided.get());

        // another context decides anew
        final GLContext otherContext = mock(GLContext.class);
        when(dc.getGL()).thenReturn(gl(java.util.Map.of("getContext", args -> otherContext)));
        assertTrue(layer.isUsable(dc));
        assertEquals(2, decided.get());
        layer.dispose();
    }

    @Test
    @STTM("SNAP-4380")
    public void testGlErrorWhileDrawingMakesTheLayerUnusable() throws Exception {
        final int[] error = {GL.GL_NO_ERROR};
        final GL gl = gl(java.util.Map.of("glGetError", args -> {
            final int e = error[0];
            error[0] = GL.GL_NO_ERROR;
            return e;
        }));
        final DrawContext dc = mock(DrawContext.class);
        when(dc.getGL()).thenReturn(gl);
        final TestGpuLayer layer = new TestGpuLayer(rawRenderer(), colouring(100), true) {
            @Override
            void drawColoured(final DrawContext dc, final ShaderColouring colouring) {
                // WorldWind's tile renderer swallows the failure of a texture the driver rejects; GL reports it
                error[0] = GL.GL_OUT_OF_MEMORY;
            }
        };
        layer.draw(dc);
        assertFalse(layer.isUsable(dc));
        layer.dispose();
    }

    @Test
    @STTM("SNAP-4380")
    public void testBakedWhenThePreferenceIsOff() throws Exception {
        final List<ProductImageTiledLayer> created = Collections.synchronizedList(new ArrayList<>());
        final ProductImageLayer layer = gpuLayer(created, true);
        layer.setGpuColouring(() -> false);
        final Product product = createProduct("p", true);
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(mockView(product.getBand("a")));
        });
        assertTrue(layer.awaitPendingImages(10000));

        assertTrue(layer.getImage(product).tiledLayer instanceof StubBakedLayer);
    }

    @Test
    @STTM("SNAP-4380")
    public void testProbeFailureIsDecidedOnceAndTheFrameGoesOn() throws Exception {
        final AtomicInteger decided = new AtomicInteger();
        final GpuColouredTiledLayer layer = new GpuColouredTiledLayer(rawRenderer(), colouring(100),
                                                                      new GeoBounds(49.5, 50, 10, 11), 0.01) {
            @Override
            boolean computeGpuSupport(final GL gl) {
                decided.incrementAndGet();
                throw new IllegalStateException("driver crashed in the probe");
            }
        };
        final GLContext context = mock(GLContext.class);
        final DrawContext dc = mock(DrawContext.class);
        when(dc.getGL()).thenReturn(gl(java.util.Map.of("getContext", args -> context)));
        try {
            assertFalse(layer.isUsable(dc));
            assertFalse(layer.isUsable(dc));
            assertEquals("not probed in every frame", 1, decided.get());
            assertNotNull("the cause is kept for the warning", layer.getDrawFailure());
        } finally {
            layer.dispose();
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testColourProgramFailureLogsOneWarningWithItsCause() throws Exception {
        final ProductImageLayer layer = new ProductImageLayer();
        layer.setWarmOverviews(false);
        layer.setGpuColouring(() -> true);
        final ShaderColouring colouring = colouring(100);
        // the context's colour program does not compile, as ColourProgram.get reports it (a real GL2 cannot be
        // proxied: its interface is too large)
        layer.setGpuLayerFactory((rasters, imageInfo, geometryCache) ->
                new GpuColouredTiledLayer(rawRenderer(), colouring, new GeoBounds(49.5, 50, 10, 11), 0.01) {
                    @Override
                    boolean computeGpuSupport(final GL gl) {
                        ColourProgram.compileFailed(gl.getContext(), new IllegalStateException("link failed"));
                        return false;
                    }

                    @Override
                    public void render(final DrawContext dc) {
                    }
                });
        layer.setTiledLayerFactory((rasters, imageInfo, geometryCache) -> new StubBakedLayer());
        final Product product = createProduct("p", true);
        onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(mockView(product.getBand("a")));
        });
        assertTrue(layer.awaitPendingImages(10000));
        final DrawContext dc = mock(DrawContext.class);
        final GLContext context = mock(GLContext.class);
        when(dc.getGL()).thenReturn(gl(java.util.Map.of("getContext", args -> context)));
        final List<LogRecord> warnings = Collections.synchronizedList(new ArrayList<>());
        final Handler handler = new Handler() {
            @Override
            public void publish(final LogRecord record) {
                if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                    warnings.add(record);
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        SystemUtils.LOG.addHandler(handler);
        try {
            onEDT(() -> layer.doRender(dc));
            assertTrue(layer.awaitPendingImages(10000));
            onEDT(() -> layer.doRender(dc));
            assertTrue(layer.getImage(product).tiledLayer instanceof StubBakedLayer);
            assertEquals("one warning: " + warnings.size(), 1, warnings.size());
            assertNotNull("with the cause", warnings.get(0).getThrown());
            assertTrue("the reason in the text: " + warnings.get(0).getMessage(),
                       warnings.get(0).getMessage().contains(warnings.get(0).getThrown().getMessage()));
        } finally {
            SystemUtils.LOG.removeHandler(handler);
            onEDT(() -> layer.removeProduct(product));
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testProbeRestoresTheBoundTexture() {
        final List<Integer> bound = new ArrayList<>();
        final GL gl = gl(java.util.Map.of(
                "glGetIntegerv", args -> {
                    if ((Integer) args[0] == GL.GL_TEXTURE_BINDING_2D) {
                        ((int[]) args[1])[(Integer) args[2]] = 7;
                    }
                    return null;
                },
                "glGenTextures", args -> {
                    ((int[]) args[1])[(Integer) args[2]] = 42;
                    return null;
                },
                "glBindTexture", args -> {
                    bound.add((Integer) args[1]);
                    return null;
                }));

        assertTrue(GpuColouredTiledLayer.probeFloatTextures(gl));

        assertEquals(Integer.valueOf(42), bound.get(0));
        assertEquals("the texture bound before", Integer.valueOf(7), bound.get(bound.size() - 1));
    }

    @Test
    @STTM("SNAP-4380")
    public void testDrawAsksForGlErrorsOnce() throws Exception {
        final AtomicInteger asked = new AtomicInteger();
        final AtomicInteger askedAfterTheDraw = new AtomicInteger();
        final boolean[] drawn = {false};
        final GL gl = gl(java.util.Map.of("glGetError", args -> {
            asked.incrementAndGet();
            if (drawn[0]) {
                askedAfterTheDraw.incrementAndGet();
            }
            return GL.GL_NO_ERROR;
        }));
        final DrawContext dc = mock(DrawContext.class);
        when(dc.getGL()).thenReturn(gl);
        final TestGpuLayer layer = new TestGpuLayer(rawRenderer(), colouring(100), true) {
            @Override
            void drawColoured(final DrawContext dc, final ShaderColouring colouring) {
                drawn[0] = true;
            }
        };
        try {
            layer.draw(dc);
            assertEquals("once after the draw", 1, askedAfterTheDraw.get());
            assertEquals("once before: nothing pending", 2, asked.get());
            assertTrue(layer.isUsable(dc));
        } finally {
            layer.dispose();
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testGlErrorLeftByAnEarlierLayerKeepsTheLayerUsable() throws Exception {
        // an earlier layer of the frame left an error; this layer's draw raises none
        final java.util.Deque<Integer> errors = new java.util.ArrayDeque<>(List.of(GL.GL_INVALID_OPERATION));
        final GL gl = gl(java.util.Map.of("glGetError", args -> {
            final Integer e = errors.poll();
            return e != null ? e : GL.GL_NO_ERROR;
        }));
        final DrawContext dc = mock(DrawContext.class);
        when(dc.getGL()).thenReturn(gl);
        final TestGpuLayer layer = new TestGpuLayer(rawRenderer(), colouring(100), true) {
            @Override
            void drawColoured(final DrawContext dc, final ShaderColouring colouring) {
            }
        };
        try {
            layer.draw(dc);
            assertTrue("not blamed for another layer's error", layer.isUsable(dc));
            assertNull(layer.getDrawFailure());
        } finally {
            layer.dispose();
        }
    }

    /**
     * Why a context with this GL cannot colour on the GPU, as the warning of the fallback reports it.
     */
    private static String unsupportedReason(final GL gl) throws Exception {
        final GpuColouredTiledLayer layer = new GpuColouredTiledLayer(rawRenderer(), colouring(100),
                                                                      new GeoBounds(49.5, 50, 10, 11), 0.01);
        try {
            final DrawContext dc = mock(DrawContext.class);
            when(dc.getGL()).thenReturn(gl);
            assertFalse(layer.isUsable(dc));
            final Throwable cause = layer.getDrawFailure();
            assertNotNull("a cause for the warning", cause);
            return cause.getMessage();
        } finally {
            layer.dispose();
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testEachReasonForNoGpuColouringHasItsOwnMessage() throws Exception {
        final GLContext noExtension = mock(GLContext.class);
        final String extension = unsupportedReason(gl(java.util.Map.of(
                "getContext", args -> noExtension,
                "isGL2", args -> true)));
        assertTrue(extension, extension.contains("GL_ARB_texture_float"));

        final GLContext fewUnits = mock(GLContext.class);
        final String units = unsupportedReason(gl(java.util.Map.of(
                "getContext", args -> fewUnits,
                "isGL2", args -> true,
                "isExtensionAvailable", args -> true,
                "glGetIntegerv", args -> {
                    ((int[]) args[1])[(Integer) args[2]] = 2;
                    return null;
                })));
        assertTrue(units, units.contains("texture units"));

        final GLContext rejecting = mock(GLContext.class);
        final int[] error = {GL.GL_NO_ERROR};
        final String rejected = unsupportedReason(gl(java.util.Map.of(
                "getContext", args -> rejecting,
                "isGL2", args -> true,
                "isExtensionAvailable", args -> true,
                "glGetIntegerv", args -> {
                    ((int[]) args[1])[(Integer) args[2]] = 16;
                    return null;
                },
                "glTexImage2D", args -> {
                    error[0] = GL.GL_INVALID_ENUM;
                    return null;
                },
                "glGetError", args -> {
                    final int e = error[0];
                    error[0] = GL.GL_NO_ERROR;
                    return e;
                })));
        assertTrue(rejected, rejected.contains("float textures"));
        assertNotEquals(extension, units);
        assertNotEquals(units, rejected);
    }
}
