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
import org.esa.snap.core.datamodel.ProductNode;
import org.openide.awt.ActionID;
import org.openide.awt.ActionReference;
import org.openide.awt.Actions;
import org.openide.awt.ActionRegistration;
import org.openide.util.ContextAwareAction;
import org.openide.util.Lookup;
import org.openide.util.NbBundle;
import org.openide.util.Utilities;
import org.openide.util.actions.Presenter;
import org.openide.windows.TopComponent;
import org.openide.windows.WindowManager;

import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenuItem;
import java.awt.event.ActionEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Product Explorer context action that shows or hides the selected products in the WorldWind Analysis View, as
 * their check boxes in the view's Layers popup do. The item is checked only while the view is open and all the
 * selected products are shown; choosing it then hides them all, otherwise it shows them all.
 * <p>
 * Products are shown by default, but nothing is shown while the view is closed, so the item is not ticked then;
 * choosing it opens the view with the products shown. Whenever the action shows
 * products, the view is opened and brought to the front.
 */
@ActionID(category = "View", id = "org.esa.snap.worldwind.ShowInWorldWindAction")
@ActionRegistration(displayName = "#CTL_ShowInWorldWindActionName", lazy = false)
@ActionReference(path = "Context/Product/Product", position = 57)
@NbBundle.Messages({"CTL_ShowInWorldWindActionName=Show in WorldWind Analysis View"})
public class ShowInWorldWindAction extends AbstractAction implements ContextAwareAction, Presenter.Popup {

    /**
     * The WorldWind Analysis View's window (replaced in tests).
     */
    interface ViewOpener {

        boolean isOpen();

        /**
         * Opens the view if closed and brings it to the front.
         */
        void open();
    }

    private static final ViewOpener ANALYSIS_VIEW = new ViewOpener() {
        @Override
        public boolean isOpen() {
            final TopComponent view = find();
            return view != null && showsProducts(view.isOpened(), view);
        }

        @Override
        public void open() {
            final TopComponent view = find();
            if (view != null) {
                view.open();
                view.requestActive();
                return;
            }
            // not created yet: the view's own open action, as in the menu, creates, opens and activates it
            final Action open = Actions.forID("Window", WWAnalysisToolView.OPEN_ACTION_ID);
            if (open != null) {
                open.actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, null));
            }
        }

        private TopComponent find() {
            return WindowManager.getDefault().findTopComponent(WWAnalysisToolView.PREFERRED_ID);
        }
    };

    /**
     * Whether the view shows products: it is open and WorldWind could be initialised in it (without OpenGL the view
     * shows a message instead of the globe).
     */
    static boolean showsProducts(final boolean opened, final TopComponent view) {
        return opened && view != null && (!(view instanceof WWBaseToolView) || ((WWBaseToolView) view).getWwd() != null);
    }

    private final Lookup lookup;
    private final ProductVisibility visibility;
    private final ViewOpener view;

    public ShowInWorldWindAction() {
        this(Utilities.actionsGlobalContext(), null, ANALYSIS_VIEW);
    }

    ShowInWorldWindAction(final Lookup lookup, final ProductVisibility visibility, final ViewOpener view) {
        super(Bundle.CTL_ShowInWorldWindActionName());
        this.lookup = lookup;
        this.visibility = visibility;
        this.view = view;
    }

    @Override
    public Action createContextAwareInstance(final Lookup actionContext) {
        return new ShowInWorldWindAction(actionContext, visibility, view);
    }

    // the singleton needs SnapApp, which is not there when the module's actions are registered
    private ProductVisibility getVisibility() {
        return visibility != null ? visibility : ProductVisibility.getInstance();
    }

    /**
     * @return the products of the selected nodes, each once
     */
    private List<Product> getSelectedProducts() {
        final Set<Product> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        final List<Product> products = new ArrayList<>();
        for (ProductNode node : lookup.lookupAll(ProductNode.class)) {
            final Product product = node.getProduct();
            if (product != null && seen.add(product)) {
                products.add(product);
            }
        }
        return products;
    }

    private boolean allVisible(final List<Product> products) {
        final ProductVisibility visibility = getVisibility();
        for (Product product : products) {
            if (!visibility.isVisible(product)) {
                return false;
            }
        }
        return !products.isEmpty();
    }

    @Override
    public boolean isEnabled() {
        return !getSelectedProducts().isEmpty();
    }

    @Override
    public void actionPerformed(final ActionEvent e) {
        final List<Product> products = getSelectedProducts();
        if (products.isEmpty()) {
            return;
        }
        final boolean show = !view.isOpen() || !allVisible(products);
        getVisibility().setVisible(products, show);
        if (show) {
            view.open();
        }
    }

    @Override
    public JMenuItem getPopupPresenter() {
        final List<Product> products = getSelectedProducts();
        final JCheckBoxMenuItem item = new JCheckBoxMenuItem(Bundle.CTL_ShowInWorldWindActionName());
        // nothing is shown while the view is closed
        item.setSelected(view.isOpen() && allVisible(products));
        item.setEnabled(!products.isEmpty());
        item.addActionListener(this);
        return item;
    }
}
