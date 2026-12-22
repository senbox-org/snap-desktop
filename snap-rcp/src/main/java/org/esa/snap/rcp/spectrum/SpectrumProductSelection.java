package org.esa.snap.rcp.spectrum;

import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.util.FeatureUtils;
import org.locationtech.jts.geom.Geometry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Keeps the comparison selection across changes of the active product.
 *
 * @author Sabine Embacher
 */
final class SpectrumProductSelection {

    private static final float COMPATIBILITY_EPSILON = 1e-8f;

    private final Set<Product> selected = new LinkedHashSet<>();
    private final Map<Product, Coverage> coverage = new HashMap<>();
    private Product primary;
    private Geometry primaryBoundary;

    // Compatible rasters need no geographic transformation. Disjoint rasters must be excluded.
    private record Coverage(boolean compatible, Geometry intersection) {}

    Product getPrimaryProduct() {
        return primary;
    }

    void setPrimaryProduct(Product product) {
        if (primary == product) {
            return;
        }
        List<Product> previousSecondaries = getSecondaryProducts();
        primary = product;
        primaryBoundary = null;
        coverage.clear();
        if (primary != null && !selected.contains(primary)
                && previousSecondaries.stream().anyMatch(this::isCompatible)) {
            selected.add(primary);
        }
    }

    List<Product> getSelectedProducts() {
        return List.copyOf(selected);
    }

    // Only products offered in the chooser can be deselected there.
    void applySelection(Collection<Product> offered, Collection<Product> checked) {
        selected.removeIf(product -> offered.contains(product) && !checked.contains(product));
        if (primary != null && !checked.isEmpty()) {
            selected.add(primary);
        }
        selected.addAll(checked);
    }

    List<Product> getSecondaryProducts() {
        return selected.stream().filter(this::isCompatible).toList();
    }

    List<Product> getDisplayedProducts(boolean showSecondaryProducts) {
        if (primary == null) {
            return List.of();
        }
        if (!showSecondaryProducts) {
            return List.of(primary);
        }
        List<Product> displayed = new ArrayList<>();
        displayed.add(primary);
        displayed.addAll(getSecondaryProducts());
        return displayed;
    }

    List<Product> getCompatibleProducts(Product[] products) {
        return Arrays.stream(products).filter(this::isCompatible).toList();
    }

    boolean hasCompatibleProducts(Product[] products) {
        return Arrays.stream(products).anyMatch(this::isCompatible);
    }

    Geometry getProductIntersection(Product product) {
        return selected.contains(product) && isCompatible(product) ? coverage.get(product).intersection() : null;
    }

    void removeProduct(Product product) {
        selected.remove(product);
        coverage.remove(product);
        if (product == primary) {
            setPrimaryProduct(null);
        }
    }

    private boolean isCompatible(Product product) {
        return primary != null && product != primary
                && coverage.computeIfAbsent(product, this::computeCoverage).compatible();
    }

    private Coverage computeCoverage(Product product) {
        if (primary.isCompatibleProduct(product, COMPATIBILITY_EPSILON)) {
            return new Coverage(true, null);
        }
        if (primary.getSceneGeoCoding() == null || product.getSceneGeoCoding() == null) {
            return new Coverage(false, null);
        }
        if (primaryBoundary == null) {
            primaryBoundary = FeatureUtils.createGeoBoundaryPolygon(primary);
        }
        Geometry intersection = primaryBoundary.intersection(FeatureUtils.createGeoBoundaryPolygon(product));
        return intersection.getArea() > 0 ? new Coverage(true, intersection) : new Coverage(false, null);
    }
}
