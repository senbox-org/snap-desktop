package org.esa.snap.graphbuilder.gpf.ui;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.dataop.barithm.BandMathsVector;
import org.esa.snap.core.dataop.barithm.BandMathsVectorManager;
import org.esa.snap.core.gpf.common.BandMathsOp;
import org.junit.Test;
import org.mockito.MockedStatic;

import javax.swing.SwingUtilities;
import java.util.HashMap;
import java.util.Map;
import java.util.List;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;


public class BandMathsOpUIVectorTest {


    @Test
    @STTM("SNAP-4335")
    public void preservesVectorExpressionAndOtherDescriptors() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Product product = new Product("source", "type", 2, 2);
            product.addBand("B1", ProductData.TYPE_FLOAT32);
            product.addBand("B2", ProductData.TYPE_FLOAT32);
            BandMathsOp.BandDescriptor vector = descriptor("result", "[B1, B2] * 2");
            BandMathsOp.BandDescriptor scalar = descriptor("other", "B1 + 1");
            Map<String, Object> parameters = new HashMap<>();
            parameters.put("targetBands", new BandMathsOp.BandDescriptor[]{vector, scalar});

            BandMathsOpUI ui = new BandMathsOpUI();
            ui.setSourceProducts(new Product[]{product});
            ui.CreateOpTab("BandMaths", parameters, null);
            assertEquals(UIValidation.State.OK, ui.validateParameters().getState());
            ui.updateParameters();

            BandMathsOp.BandDescriptor[] result = (BandMathsOp.BandDescriptor[]) parameters.get("targetBands");
            assertEquals(2, result.length);
            assertEquals("[B1, B2] * 2", result[0].expression);
            assertSame(scalar, result[1]);
            assertSame(result, parameters.get("targetBandDescriptors"));
        });
    }

    @Test
    @STTM("SNAP-4335")
    public void acceptsSavedVectorInGraphParameters() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            BandMathsVectorManager manager = mock(BandMathsVectorManager.class);
            when(manager.getAll()).thenReturn(List.of(new BandMathsVector("test_vector", List.of("B1", "B2"))));

            try (MockedStatic<BandMathsVectorManager> provider = mockStatic(BandMathsVectorManager.class)) {
                provider.when(BandMathsVectorManager::getInstance).thenReturn(manager);
                Product product = new Product("source", "type", 2, 2);
                product.addBand("B1", ProductData.TYPE_FLOAT32);
                product.addBand("B2", ProductData.TYPE_FLOAT32);

                Map<String, Object> parameters = new HashMap<>();
                parameters.put("targetBands", new BandMathsOp.BandDescriptor[]{descriptor("result", "test_vector + 1")});

                BandMathsOpUI ui = new BandMathsOpUI();
                ui.setSourceProducts(new Product[]{product});
                ui.CreateOpTab("BandMaths", parameters, null);
                assertEquals(UIValidation.State.OK, ui.validateParameters().getState());
                ui.updateParameters();
                assertEquals("test_vector + 1", ((BandMathsOp.BandDescriptor[]) parameters.get("targetBands"))[0].expression);
            }
        });
    }


    private static BandMathsOp.BandDescriptor descriptor(String name, String expression) {
        BandMathsOp.BandDescriptor descriptor = new BandMathsOp.BandDescriptor();
        descriptor.name = name;
        descriptor.type = ProductData.TYPESTRING_FLOAT32;
        descriptor.expression = expression;
        descriptor.noDataValue = 0.0;
        return descriptor;
    }
}
