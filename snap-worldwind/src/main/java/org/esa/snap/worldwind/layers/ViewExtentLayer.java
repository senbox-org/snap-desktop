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

import com.bc.ceres.grender.Viewport;
import com.bc.ceres.grender.ViewportListener;
import gov.nasa.worldwind.awt.WorldWindowGLCanvas;
import gov.nasa.worldwind.geom.Position;
import gov.nasa.worldwind.render.Material;
import gov.nasa.worldwind.render.Path;
import org.esa.snap.core.datamodel.GeoPos;
import org.esa.snap.core.datamodel.PixelPos;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.RasterDataNode;
import org.esa.snap.ui.product.ProductSceneView;
import org.esa.snap.worldwind.model.ImageViewGeoUtils;

import javax.swing.JPanel;
import javax.swing.Timer;
import java.awt.Color;
import java.awt.Rectangle;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Outlines on the globe the area the selected image view shows, so that the 2D view and the globe can be related at
 * a glance. A layer of its own (rather than part of the pins and cursor layer) so that it can be switched off by
 * itself.
 * <p>
 * All methods are called on the EDT.
 */
public class ViewExtentLayer extends BaseLayer implements WWLayer {

    // panning and zooming fire many viewport changes
    static final int DEBOUNCE_MS = 100;

    public static final int POINTS_PER_EDGE = 8;

    private static final Material YELLOW = new Material(Color.YELLOW);

    private final Set<Product> products = Collections.newSetFromMap(new IdentityHashMap<>());
    private final ViewportListener viewportListener = (viewport, orientationChanged) -> restartUpdate();
    private final Timer updateTimer;
    private ProductSceneView view;
    // a view selected before the globe had its product (an image view opened with the product): outlined when the
    // product arrives, unless another view was selected first. Held weakly, as SNAP may close it in the meantime
    private WeakReference<ProductSceneView> waitingView;
    private Viewport viewport;
    // the outline, in pieces where edge points have no geo-position
    private final List<Path> outlines = new ArrayList<>();
    private WorldWindowGLCanvas wwd;

    public ViewExtentLayer() {
        setName("Image View Extent");
        setPickEnabled(false);
        updateTimer = new Timer(DEBOUNCE_MS, e -> update());
        updateTimer.setRepeats(false);
    }

    @Override
    public boolean isComplementary() {
        return true;
    }

    @Override
    public Suitability getSuitability(final Product product) {
        return Suitability.SUITABLE;
    }

    @Override
    public void addProduct(final Product product, final WorldWindowGLCanvas wwd) {
        if (wwd != null) {
            this.wwd = wwd;
        }
        products.add(product);
        final ProductSceneView waiting = waitingView != null ? waitingView.get() : null;
        if (waiting != null && waiting.getProduct() == product) {
            waitingView = null;
            setView(waiting);
        }
    }

    @Override
    public void removeProduct(final Product product) {
        if (!products.remove(product)) {
            return;
        }
        if (view != null && view.getProduct() == product) {
            // still the view selected in SNAP: outlined again if the product is added again
            waitingView = new WeakReference<>(view);
            setView(null);
        }
        if (selectedProduct == product) {
            selectedProduct = null;
            selectedRaster = null;
        }
    }

    @Override
    public void setSelectedSceneView(final ProductSceneView view) {
        final boolean known = view != null && products.contains(view.getProduct());
        waitingView = view != null && !known ? new WeakReference<>(view) : null;
        setView(known ? view : null);
    }

    private void setView(final ProductSceneView newView) {
        if (newView == view) {
            return;
        }
        updateTimer.stop();
        if (viewport != null) {
            viewport.removeListener(viewportListener);
        }
        view = newView;
        viewport = null;
        if (view != null && view.getLayerCanvas() != null) {
            viewport = view.getLayerCanvas().getViewport();
            if (viewport != null) {
                viewport.addListener(viewportListener);
            }
        }
        update();
    }

    private void restartUpdate() {
        updateTimer.restart();
    }

    private void update() {
        for (Path outline : outlines) {
            removeRenderable(outline);
        }
        outlines.clear();
        if (view != null) {
            List<GeoPos> extent;
            try {
                extent = extentOf(view, POINTS_PER_EDGE, true);
            } catch (RuntimeException e) {
                // the view was closed (disposed) before it was deselected
                extent = Collections.emptyList();
            }
            for (List<GeoPos> piece : pieces(extent)) {
                final List<Position> positions = new ArrayList<>(piece.size());
                for (GeoPos pos : piece) {
                    positions.add(Position.fromDegrees(pos.lat, pos.lon, 0));
                }
                final Path outline = createPath(positions, YELLOW, YELLOW);
                outline.getAttributes().setOutlineWidth(2);
                outline.getHighlightAttributes().setOutlineWidth(2);
                addRenderable(outline);
                outlines.add(outline);
            }
        }
        if (wwd != null) {
            wwd.redraw();
        }
    }

    /**
     * The outline of the visible image area of a view: points along its edges, clockwise from the upper-left corner,
     * mapped through the raster's geo-coding. Points without a geo-position are left out.
     *
     * @return the positions, or an empty list if nothing of the raster is visible or it has no geo-coding
     */
    public static List<GeoPos> extentOf(final ProductSceneView view, final int pointsPerEdge) {
        return extentOf(view, pointsPerEdge, false);
    }

    /**
     * As {@link #extentOf(ProductSceneView, int)}, but with {@code keepInvalid} a point without a geo-position is a
     * null in its place: Fly to must see where the edge has no positions, as it cannot tell which way round the globe
     * the edge went there (see {@code FlyTo.flyTo}), and the outline is broken there.
     *
     * @return the positions (4 x {@code pointsPerEdge} with {@code keepInvalid}), or an empty list if nothing of the
     * raster is visible or it has no geo-coding
     */
    public static List<GeoPos> extentOf(final ProductSceneView view, final int pointsPerEdge,
                                        final boolean keepInvalid) {
        final RasterDataNode raster = view.getRaster();
        final Rectangle visible = view.getVisibleImageBounds();
        if (raster == null || raster.getGeoCoding() == null || visible == null || visible.isEmpty() ||
                pointsPerEdge < 1) {
            return Collections.emptyList();
        }
        final double x0 = visible.getMinX();
        final double y0 = visible.getMinY();
        final double x1 = visible.getMaxX();
        final double y1 = visible.getMaxY();
        final List<GeoPos> extent = new ArrayList<>(4 * pointsPerEdge);
        for (int i = 0; i < pointsPerEdge; i++) {
            add(extent, raster, x0 + (x1 - x0) * i / pointsPerEdge, y0, keepInvalid);
        }
        for (int i = 0; i < pointsPerEdge; i++) {
            add(extent, raster, x1, y0 + (y1 - y0) * i / pointsPerEdge, keepInvalid);
        }
        for (int i = 0; i < pointsPerEdge; i++) {
            add(extent, raster, x1 - (x1 - x0) * i / pointsPerEdge, y1, keepInvalid);
        }
        for (int i = 0; i < pointsPerEdge; i++) {
            add(extent, raster, x0, y1 - (y1 - y0) * i / pointsPerEdge, keepInvalid);
        }
        return extent;
    }

    private static void add(final List<GeoPos> extent, final RasterDataNode raster, final double x, final double y,
                            final boolean keepInvalid) {
        final GeoPos pos = ImageViewGeoUtils.toGeoPos(raster.getGeoCoding(), new PixelPos(x, y));
        if (pos != null || keepInvalid) {
            extent.add(pos);
        }
    }

    /**
     * @return the outline if it is in one piece, else its first piece; null without one
     */
    Path getOutline() {
        return outlines.isEmpty() ? null : outlines.get(0);
    }

    List<Path> getOutlines() {
        return Collections.unmodifiableList(outlines);
    }

    /**
     * The pieces of a ring of points with nulls where a point has no position. A ring without nulls is one piece,
     * closed back to its first point; otherwise each run of at least two points between nulls is an open piece,
     * starting after the first null and going round, so that the outline is not drawn straight across the points
     * without a position.
     */
    static List<List<GeoPos>> pieces(final List<GeoPos> ring) {
        final List<List<GeoPos>> pieces = new ArrayList<>();
        final int n = ring.size();
        final int firstNull = ring.indexOf(null);
        if (firstNull < 0) {
            if (n >= 2) {
                final List<GeoPos> closed = new ArrayList<>(ring);
                closed.add(ring.get(0));
                pieces.add(closed);
            }
            return pieces;
        }
        List<GeoPos> run = new ArrayList<>();
        for (int k = 1; k <= n; k++) {
            final GeoPos pos = ring.get((firstNull + k) % n);
            if (pos != null) {
                run.add(pos);
            } else {
                if (run.size() >= 2) {
                    pieces.add(run);
                }
                run = new ArrayList<>();
            }
        }
        return pieces;
    }

    @Override
    public JPanel getControlPanel(final WorldWindowGLCanvas wwd) {
        return null;
    }
}
