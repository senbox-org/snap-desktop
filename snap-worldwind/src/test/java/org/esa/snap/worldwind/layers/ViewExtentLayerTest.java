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

import com.bc.ceres.annotation.STTM;
import com.bc.ceres.glayer.swing.LayerCanvas;
import com.bc.ceres.grender.Viewport;
import com.bc.ceres.grender.ViewportListener;
import gov.nasa.worldwind.geom.Position;
import gov.nasa.worldwind.render.Path;
import org.esa.snap.core.datamodel.GeoCoding;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.PixelPos;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.ui.product.ProductSceneView;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.awt.Color;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ViewExtentLayerTest {

    private static ProductSceneView mockView(final RasterDataNode raster, final Rectangle visible,
                                             final Viewport viewport) {
        // taken before stubbing: the raster may be a mock itself
        final Product product = raster.getProduct();
        final ProductSceneView view = mock(ProductSceneView.class);
        when(view.getProduct()).thenReturn(product);
        when(view.getRaster()).thenReturn(raster);
        when(view.getVisibleImageBounds()).thenReturn(visible);
        final LayerCanvas canvas = mock(LayerCanvas.class);
        when(canvas.getViewport()).thenReturn(viewport);
        when(view.getLayerCanvas()).thenReturn(canvas);
        return view;
    }

    private static void assertAt(final GeoPos expected, final GeoPos actual) {
        assertEquals(expected.lat, actual.lat, 1e-9);
        assertEquals(expected.lon, actual.lon, 1e-9);
    }

    @Test
    @STTM("SNAP-4380")
    public void testExtentCornersMatchGeoCoding() throws Exception {
        final Product product = ProductImageLayerTest.createProduct("p", true);
        final RasterDataNode band = product.getBand("a");
        final GeoCoding geoCoding = band.getGeoCoding();
        final ProductSceneView view = mockView(band, new Rectangle(10, 5, 40, 20), mock(Viewport.class));

        final List<GeoPos> extent = ViewExtentLayer.extentOf(view, 8);

        assertEquals(32, extent.size());
        // the corners of the visible area, clockwise from the upper left
        assertAt(geoCoding.getGeoPos(new PixelPos(10, 5), null), extent.get(0));
        assertAt(geoCoding.getGeoPos(new PixelPos(50, 5), null), extent.get(8));
        assertAt(geoCoding.getGeoPos(new PixelPos(50, 25), null), extent.get(16));
        assertAt(geoCoding.getGeoPos(new PixelPos(10, 25), null), extent.get(24));
        // points along the top edge
        assertAt(geoCoding.getGeoPos(new PixelPos(15, 5), null), extent.get(1));
    }

    @Test
    @STTM("SNAP-4380")
    public void testExtentSkipsPointsWithoutGeoPosition() throws Exception {
        final Product product = ProductImageLayerTest.createProduct("p", true);
        final RasterDataNode raster = mock(RasterDataNode.class);
        final GeoCoding real = product.getSceneGeoCoding();
        final GeoCoding halfValid = mock(GeoCoding.class);
        when(halfValid.canGetGeoPos()).thenReturn(true);
        // no geo-position for the left half
        when(halfValid.getGeoPos(any(PixelPos.class), any())).thenAnswer(invocation -> {
            final PixelPos p = invocation.getArgument(0);
            return p.x < 30 ? new GeoPos(Double.NaN, Double.NaN) : real.getGeoPos(p, null);
        });
        when(raster.getGeoCoding()).thenReturn(halfValid);
        final ProductSceneView view = mockView(raster, new Rectangle(10, 5, 40, 20), mock(Viewport.class));

        final List<GeoPos> extent = ViewExtentLayer.extentOf(view, 8);

        assertFalse(extent.isEmpty());
        assertTrue(extent.size() < 32);
        for (GeoPos pos : extent) {
            assertTrue(pos.isValid());
        }
    }

    @Test
    @STTM("SNAP-4380")
    public void testOutlineIsBrokenAtPointsWithoutGeoPosition() throws Exception {
        final Product product = ProductImageLayerTest.createProduct("p", true);
        final GeoCoding real = product.getSceneGeoCoding();
        final GeoCoding leftHalfInvalid = mock(GeoCoding.class);
        when(leftHalfInvalid.canGetGeoPos()).thenReturn(true);
        when(leftHalfInvalid.getGeoPos(any(PixelPos.class), any())).thenAnswer(invocation -> {
            final PixelPos p = invocation.getArgument(0);
            return p.x < 30 ? new GeoPos(Double.NaN, Double.NaN) : real.getGeoPos(p, null);
        });
        final RasterDataNode raster = mock(RasterDataNode.class);
        when(raster.getGeoCoding()).thenReturn(leftHalfInvalid);
        when(raster.getProduct()).thenReturn(product);
        final ProductSceneView view = mockView(raster, new Rectangle(10, 5, 40, 20), mock(Viewport.class));
        final ViewExtentLayer layer = new ViewExtentLayer();

        ProductImageLayerTest.onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
        });

        // the valid points run from x = 30 on the upper edge round the right to x = 30 on the lower edge: one open
        // outline, not closed straight across the left half that has no positions
        final List<Path> outlines = layer.getOutlines();
        assertEquals(1, outlines.size());
        final List<Position> positions = new ArrayList<>();
        outlines.get(0).getPositions().forEach(positions::add);
        assertEquals(17, positions.size());
        assertFalse(positions.get(0).equals(positions.get(positions.size() - 1)));
        assertEquals(10 + 30 * 0.01, positions.get(0).getLongitude().degrees, 1e-9);

        // the extent with placeholders, for Fly to
        final List<GeoPos> extent = ViewExtentLayer.extentOf(view, 8, true);
        assertEquals(32, extent.size());
        assertNull(extent.get(0));
        assertNotNull(extent.get(4));
    }

    @Test
    @STTM("SNAP-4380")
    public void testOutlineInTwoPiecesAndAClosedOneWhenAllIsValid() throws Exception {
        final List<GeoPos> ring = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            ring.add(i == 2 || i == 6 ? null : new GeoPos(i, i));
        }
        final List<List<GeoPos>> pieces = ViewExtentLayer.pieces(ring);
        assertEquals(2, pieces.size());
        // from after the first gap round to before it: 3, 4, 5 and 7, 0, 1
        assertEquals(3, pieces.get(0).size());
        assertEquals(3.0, pieces.get(0).get(0).lat, 0.0);
        assertEquals(3, pieces.get(1).size());
        assertEquals(7.0, pieces.get(1).get(0).lat, 0.0);
        assertEquals(1.0, pieces.get(1).get(2).lat, 0.0);

        ring.set(2, new GeoPos(2, 2));
        ring.set(6, new GeoPos(6, 6));
        final List<List<GeoPos>> closed = ViewExtentLayer.pieces(ring);
        assertEquals(1, closed.size());
        // closed: back to the first point
        assertEquals(9, closed.get(0).size());
        assertEquals(closed.get(0).get(0), closed.get(0).get(8));

        // a lone valid point between gaps draws nothing
        final List<GeoPos> lone = new ArrayList<>();
        lone.add(new GeoPos(1, 1));
        lone.add(null);
        lone.add(null);
        assertTrue(ViewExtentLayer.pieces(lone).isEmpty());
    }

    @Test
    @STTM("SNAP-4380")
    public void testNoExtentWithoutVisibleArea() throws Exception {
        final Product product = ProductImageLayerTest.createProduct("p", true);
        assertTrue(ViewExtentLayer.extentOf(mockView(product.getBand("a"), new Rectangle(), mock(Viewport.class)),
                                            8).isEmpty());
        assertTrue(ViewExtentLayer.extentOf(mockView(product.getBand("a"), null, mock(Viewport.class)),
                                            8).isEmpty());
        final Product noGeoCoding = ProductImageLayerTest.createProduct("q", false);
        assertTrue(ViewExtentLayer.extentOf(mockView(noGeoCoding.getBand("a"), new Rectangle(0, 0, 10, 10),
                                                     mock(Viewport.class)), 8).isEmpty());
    }

    @Test
    @STTM("SNAP-4380")
    public void testOutlineFollowsTheSelectedViewAndIsClearedWithout() throws Exception {
        final ViewExtentLayer layer = new ViewExtentLayer();
        final Product product = ProductImageLayerTest.createProduct("p", true);
        final Viewport viewport = mock(Viewport.class);
        final Rectangle visible = new Rectangle(10, 5, 40, 20);
        final ProductSceneView view = mockView(product.getBand("a"), visible, viewport);

        assertTrue(layer.isComplementary());
        assertEquals(BaseLayer.Suitability.SUITABLE, layer.getSuitability(product));

        ProductImageLayerTest.onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
        });
        final Path outline = layer.getOutline();
        assertNotNull(outline);
        assertEquals(Color.YELLOW, outline.getAttributes().getOutlineMaterial().getDiffuse());
        assertEquals(2.0, outline.getAttributes().getOutlineWidth(), 0.0);
        assertTrue(outline.isFollowTerrain());
        final List<Position> positions = new ArrayList<>();
        outline.getPositions().forEach(positions::add);
        // closed
        assertEquals(33, positions.size());
        assertEquals(positions.get(0), positions.get(32));

        // panning the view moves the outline, after the debounce
        final ArgumentCaptor<ViewportListener> listener = ArgumentCaptor.forClass(ViewportListener.class);
        verify(viewport).addListener(listener.capture());
        visible.setLocation(60, 25);
        ProductImageLayerTest.onEDT(() -> listener.getValue().handleViewportChanged(viewport, false));
        Thread.sleep(ViewExtentLayer.DEBOUNCE_MS * 4);
        ProductImageLayerTest.onEDT(() -> { });
        final Position first = layer.getOutline().getPositions().iterator().next();
        assertEquals(50 - 25 * 0.01, first.getLatitude().degrees, 1e-9);
        assertEquals(10 + 60 * 0.01, first.getLongitude().degrees, 1e-9);

        // no view selected
        ProductImageLayerTest.onEDT(() -> layer.setSelectedSceneView(null));
        assertNull(layer.getOutline());
        verify(viewport).removeListener(listener.getValue());

        // a view of a product the globe does not show
        final Product other = ProductImageLayerTest.createProduct("q", true);
        ProductImageLayerTest.onEDT(() -> layer.setSelectedSceneView(mockView(other.getBand("a"), visible,
                                                                              mock(Viewport.class))));
        assertNull(layer.getOutline());

        // the product is removed
        ProductImageLayerTest.onEDT(() -> {
            layer.setSelectedSceneView(view);
            layer.removeProduct(product);
        });
        assertNull(layer.getOutline());
    }

    @Test
    @STTM("SNAP-4380")
    public void testViewSelectedBeforeItsProductArrivesIsOutlinedWhenItDoes() throws Exception {
        final ViewExtentLayer layer = new ViewExtentLayer();
        final Product product = ProductImageLayerTest.createProduct("p", true);
        final ProductSceneView view = mockView(product.getBand("a"), new Rectangle(10, 5, 40, 20),
                                               mock(Viewport.class));
        // an image view opened with the product: SNAP selects the view before the globe has added the product
        ProductImageLayerTest.onEDT(() -> layer.setSelectedSceneView(view));
        assertNull(layer.getOutline());
        ProductImageLayerTest.onEDT(() -> layer.addProduct(product, null));
        assertNotNull("outlined once the product is there", layer.getOutline());

        // a view deselected in the meantime is not outlined later
        final ViewExtentLayer second = new ViewExtentLayer();
        final Product other = ProductImageLayerTest.createProduct("q", true);
        ProductImageLayerTest.onEDT(() -> {
            second.setSelectedSceneView(mockView(other.getBand("a"), new Rectangle(10, 5, 40, 20),
                                                 mock(Viewport.class)));
            second.setSelectedSceneView(null);
            second.addProduct(other, null);
        });
        assertNull(second.getOutline());
    }

    @Test
    @STTM("SNAP-4380")
    public void testViewWaitsWhileItsProductIsRemovedAndAddedAgain() throws Exception {
        final ViewExtentLayer layer = new ViewExtentLayer();
        final Product product = ProductImageLayerTest.createProduct("p", true);
        final ProductSceneView view = mockView(product.getBand("a"), new Rectangle(10, 5, 40, 20),
                                               mock(Viewport.class));
        ProductImageLayerTest.onEDT(() -> {
            layer.addProduct(product, null);
            layer.setSelectedSceneView(view);
        });
        assertNotNull(layer.getOutline());

        // e.g. the globe drops the product and adds it again: the view is still the one selected in SNAP
        ProductImageLayerTest.onEDT(() -> layer.removeProduct(product));
        assertNull(layer.getOutline());
        ProductImageLayerTest.onEDT(() -> layer.addProduct(product, null));
        assertNotNull("outlined again", layer.getOutline());

        // unless another view was selected in the meantime
        final Product other = ProductImageLayerTest.createProduct("q", true);
        ProductImageLayerTest.onEDT(() -> {
            layer.removeProduct(product);
            layer.setSelectedSceneView(mockView(other.getBand("a"), new Rectangle(10, 5, 40, 20),
                                                mock(Viewport.class)));
            layer.addProduct(product, null);
        });
        assertNull(layer.getOutline());
    }
}
