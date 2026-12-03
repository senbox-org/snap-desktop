package org.esa.snap.worldwind;

import gov.nasa.worldwind.util.Logging;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductManager;
import org.esa.snap.core.util.SystemUtils;
import org.esa.snap.rcp.SnapApp;
import org.esa.snap.runtime.Activator;
import org.esa.snap.runtime.Config;
import org.esa.snap.worldwind.model.TileDiskCache;
import org.esa.snap.worldwind.preferences.WorldWindPreferences;
import org.openide.util.Lookup;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * @author Marco Peters
 */
public class WWActivator implements Activator{
    // need to keep it as static field, otherwise it might be removed from logmanager, and therefor the configuration too
    // seems this is a bug and fixed in Java9 (http://bugs.java.com/view_bug.do?bug_id=8030192)
    // Assigned in start(), not in the static initializer: Logging.logger() initialises the whole WorldWind
    // configuration, and the activator class is initialised synchronously while the engine starts.
    private static Logger logger;
    private static final String WORLDWIND_LOGLEVEL_KEY = "snap.worldwind.logLevel";

    @Override
    public void start() {
//        Logger logger = Logger.getLogger(Configuration.DEFAULT_LOGGER_NAME);
        // cache location and offline mode, before WorldWind creates its file store
        WorldWindPreferences.applyAtStartup();
        logger = Logging.logger();
        String level = Config.instance().preferences().get(WORLDWIND_LOGLEVEL_KEY, "OFF");
        logger.setLevel(Level.parse(level));
        followProductData();
    }

    /**
     * Follows the data changes of every product from when it is opened, before an image view's colours mark it
     * modified: the disk cache of product tiles tells colour changes from data changes only for products it follows
     * from the start (see {@link TileDiskCache#trackDataChanges}). {@code SnapApp} is a registered service, so the
     * lookup creates it wherever snap-rcp is on the class path (the desktop application, and also this module's
     * tests); gpt does not load this module. {@code SnapApp.getDefault()} would make one even without the service.
     */
    static void followProductData() {
        try {
            final SnapApp app = Lookup.getDefault().lookup(SnapApp.class);
            if (app == null) {
                return;
            }
            track(app.getProductManager());
        } catch (RuntimeException | LinkageError e) {
            // the disk cache then only follows the products shown on a globe
            SystemUtils.LOG.log(Level.FINE, "WorldWind: unable to follow the opened products", e);
        }
    }

    /**
     * Follows the products open in a product manager and those opened later, and stops following a product when it
     * is closed.
     */
    static void track(final ProductManager manager) {
        manager.addListener(new ProductManager.Listener() {
            @Override
            public void productAdded(final ProductManager.Event event) {
                TileDiskCache.trackDataChanges(event.getProduct());
            }

            @Override
            public void productRemoved(final ProductManager.Event event) {
                TileDiskCache.untrackDataChanges(event.getProduct());
            }
        });
        for (Product product : manager.getProducts()) {
            TileDiskCache.trackDataChanges(product);
        }
    }

    @Override
    public boolean isDeferrable() {
        // sets the WorldWind log level and preferences; the globes apply the preferences themselves if they come first
        return true;
    }

    @Override
    public void stop() {

    }

}
