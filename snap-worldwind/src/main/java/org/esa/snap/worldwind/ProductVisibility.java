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
package org.esa.snap.worldwind;

import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductManager;
import org.esa.snap.rcp.SnapApp;

import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

/**
 * Which products the WorldWind Analysis View shows. Shared by the view's Layers popup and the Product Explorer's
 * "Show in WorldWind Analysis View" action, so that both show the same state; the view applies it to its layers.
 * <p>
 * Products are visible unless hidden. Only hidden products are remembered, and they are forgotten when they are
 * removed from the product manager, so that closed products are not kept alive. Used on the EDT.
 */
public class ProductVisibility {

    private static ProductVisibility instance;

    private final Set<Product> hidden = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
    private final List<BiConsumer<Product, Boolean>> listeners = new CopyOnWriteArrayList<>();
    private final ProductManager productManager;

    public static synchronized ProductVisibility getInstance() {
        if (instance == null) {
            instance = new ProductVisibility(SnapApp.getDefault().getProductManager());
        }
        return instance;
    }

    ProductVisibility(final ProductManager productManager) {
        this.productManager = productManager;
        productManager.addListener(new ProductManager.Listener() {
            @Override
            public void productAdded(final ProductManager.Event event) {
            }

            @Override
            public void productRemoved(final ProductManager.Event event) {
                hidden.remove(event.getProduct());
            }
        });
    }

    public boolean isVisible(final Product product) {
        return !hidden.contains(product);
    }

    /**
     * Shows or hides products; the listeners are told about each product whose state changes. A product no longer
     * in the product manager (closed while a Layers popup row of it was still shown) is not hidden: it would be kept
     * alive.
     */
    public void setVisible(final Collection<Product> products, final boolean visible) {
        for (Product product : products) {
            if (product == null || !visible && !productManager.contains(product)) {
                continue;
            }
            final boolean changed = visible ? hidden.remove(product) : hidden.add(product);
            if (changed) {
                for (BiConsumer<Product, Boolean> listener : listeners) {
                    listener.accept(product, visible);
                }
            }
        }
    }

    public void addListener(final BiConsumer<Product, Boolean> listener) {
        listeners.add(listener);
    }

    public void removeListener(final BiConsumer<Product, Boolean> listener) {
        listeners.remove(listener);
    }

    int getHiddenCount() {
        return hidden.size();
    }
}
