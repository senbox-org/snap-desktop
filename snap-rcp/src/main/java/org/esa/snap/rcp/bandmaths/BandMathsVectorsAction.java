package org.esa.snap.rcp.bandmaths;

import org.esa.snap.core.dataop.barithm.BandMathsVectorManager;
import org.esa.snap.rcp.SnapApp;
import org.esa.snap.rcp.util.Dialogs;
import org.openide.awt.ActionID;
import org.openide.awt.ActionReference;
import org.openide.awt.ActionRegistration;
import org.openide.util.NbBundle.Messages;

import javax.swing.AbstractAction;
import java.awt.event.ActionEvent;
import java.io.IOException;


@ActionID(category = "Tools", id = "org.esa.snap.rcp.bandmaths.BandMathsVectorsAction")
@ActionRegistration(displayName = "#CTL_BandMathsVectorsAction", lazy = false)
@ActionReference(path = "Menu/Raster", position = 1)
@Messages("CTL_BandMathsVectorsAction=Band Math Vectors")
public class BandMathsVectorsAction extends AbstractAction {


    private static BandMathsVectorsDialog dialog;

    public BandMathsVectorsAction() {
        super(Bundle.CTL_BandMathsVectorsAction());
    }


    @Override
    public void actionPerformed(ActionEvent event) {
        if (dialog != null && dialog.getJDialog().isVisible()) {
            dialog.getJDialog().toFront();
            dialog.getJDialog().requestFocus();
            return;
        }
        try {
            BandMathsVectorController controller = new BandMathsVectorController(BandMathsVectorManager.getInstance());
            dialog = new BandMathsVectorsDialog(SnapApp.getDefault().getMainFrame(), controller);
            dialog.show();
        } catch (IOException e) {
            Dialogs.showError("Band Math Vectors", "Could not load saved vectors: " + e.getMessage());
        }
    }
}
