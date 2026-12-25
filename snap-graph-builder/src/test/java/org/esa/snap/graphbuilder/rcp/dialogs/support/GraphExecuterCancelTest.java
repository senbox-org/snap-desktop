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
package org.esa.snap.graphbuilder.rcp.dialogs.support;

import com.bc.ceres.annotation.STTM;
import com.bc.ceres.core.NullProgressMonitor;
import com.bc.ceres.core.ProgressMonitor;
import org.esa.snap.core.dataio.ProductIO;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.gpf.GPF;
import org.esa.snap.core.gpf.Operator;
import org.esa.snap.core.gpf.OperatorCancelException;
import org.esa.snap.core.gpf.OperatorException;
import org.esa.snap.core.gpf.OperatorSpi;
import org.esa.snap.core.gpf.Tile;
import org.esa.snap.core.gpf.annotations.OperatorMetadata;
import org.esa.snap.core.gpf.annotations.SourceProduct;
import org.esa.snap.core.gpf.annotations.TargetProduct;
import org.esa.snap.graphbuilder.gpf.ui.DefaultUI;
import org.esa.snap.graphbuilder.gpf.ui.UIValidation;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CancellationException;

import static org.junit.Assert.*;

/** What GraphExecuter reports when an operator stops the graph with an exception */
public class GraphExecuterCancelTest {

    private static volatile Runnable onExecute;
    private static volatile Runnable onTile;
    private static volatile Runnable onDispose = () -> { };

    @OperatorMetadata(alias = "GraphCancelTestOp", internal = true)
    public static class TestOp extends Operator {
        @SourceProduct
        private Product sourceProduct;
        @TargetProduct
        private Product target;

        @Override
        public void initialize() {
            target = new Product("target", "t", sourceProduct.getSceneRasterWidth(), sourceProduct.getSceneRasterHeight());
            target.addBand("b", ProductData.TYPE_FLOAT32);
        }

        @Override
        public void doExecute(final ProgressMonitor pm) {
            onExecute.run();
        }

        @Override
        public void computeTile(final Band band, final Tile tile, final ProgressMonitor pm) {
            onTile.run();
        }

        @Override
        public void dispose() {
            onDispose.run();
            super.dispose();
        }

        public static class Spi extends OperatorSpi {
            public Spi() {
                super(TestOp.class);
            }
        }
    }

    /** the check of Batch Processing before a run: used not to ask the operator UIs */
    @Test
    public void testParameterErrorsOfTheOperatorUIs() {
        assertEquals("", graphEx.getParameterErrors());
        for (GraphNode node : graphEx.getGraphNodes()) {
            node.setOperatorUI(new DefaultUI() {
                @Override
                public UIValidation validateParameters() {
                    return new UIValidation(UIValidation.State.ERROR, "nothing selected");
                }
            });
        }
        assertEquals("not the readers and writers", "Op: nothing selected", graphEx.getParameterErrors());
        graphEx.getGraphNodeList().findGraphNode("Op").setOperatorUI(new DefaultUI() {
            @Override
            public UIValidation validateParameters() {
                return new UIValidation(UIValidation.State.WARNING, "careful");
            }
        });
        assertEquals("a warning does not stop the batch", "", graphEx.getParameterErrors());
    }

    private static final class Monitor extends NullProgressMonitor {
        private volatile boolean canceled = false;

        @Override
        public boolean isCanceled() {
            return canceled;
        }

        @Override
        public void setCanceled(final boolean canceled) {
            this.canceled = canceled;
        }
    }

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final OperatorSpi spi = new TestOp.Spi();
    private final Monitor pm = new Monitor();
    private GraphExecuter graphEx;

    @Before
    public void setUp() throws Exception {
        GPF.getDefaultInstance().getOperatorSpiRegistry().loadOperatorSpis();
        GPF.getDefaultInstance().getOperatorSpiRegistry().addOperatorSpi(spi);
        onExecute = () -> { };
        onTile = () -> { };

        final Product product = new Product("p", "t", 4, 4);
        product.addBand("a", ProductData.TYPE_FLOAT32).setData(ProductData.createInstance(new float[16]));
        final File file = new File(tmp.getRoot(), "p.dim");
        ProductIO.writeProduct(product, file, "BEAM-DIMAP", false, ProgressMonitor.NULL);
        product.dispose();

        graphEx = new GraphExecuter();
        final String xml = "<graph id=\"g\"><version>1.0</version>" +
                "<node id=\"Read\"><operator>Read</operator><sources/><parameters><file>" + file.getAbsolutePath() +
                "</file></parameters></node>" +
                "<node id=\"Op\"><operator>GraphCancelTestOp</operator><sources><sourceProduct refid=\"Read\"/></sources>" +
                "<parameters/></node></graph>";
        graphEx.loadGraph(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), null, false, true);
        assertTrue(graphEx.initGraph());
    }

    @After
    public void tearDown() {
        graphEx.disposeGraphContext();
        GPF.getDefaultInstance().getOperatorSpiRegistry().removeOperatorSpi(spi);
    }

    private void cancelAndThrow(final RuntimeException e) {
        pm.setCanceled(true);
        throw e;
    }

    @Test
    public void testCompleted() throws Exception {
        assertEquals(GraphExecuter.ExecutionStatus.COMPLETED, graphEx.executeGraph(pm));
    }

    @Test
    public void testCancelNoticedByAnOperatorIsCancelledNotFailed() throws Exception {
        onExecute = () -> cancelAndThrow(new OperatorCancelException("cancelled"));   // e.g. during a download
        assertEquals(GraphExecuter.ExecutionStatus.CANCELLED, graphEx.executeGraph(pm));
        assertFalse(graphEx.isExecuting());
    }

    @Test
    public void testCancelWrappedInAnotherException() throws Exception {
        onExecute = () -> cancelAndThrow(new OperatorException("op", new CancellationException("cancelled")));
        assertEquals(GraphExecuter.ExecutionStatus.CANCELLED, graphEx.executeGraph(pm));
    }

    @Test
    public void testCancelNoticedByATile() throws Exception {
        onTile = () -> cancelAndThrow(new OperatorCancelException("cancelled"));
        assertEquals(GraphExecuter.ExecutionStatus.CANCELLED, graphEx.executeGraph(pm));
    }

    @Test
    public void testErrorAfterCancelIsStillAFailure() throws Exception {
        onExecute = () -> cancelAndThrow(new OperatorException("disk full"));
        assertFailsWith("disk full");
    }

    @Test
    public void testCancellationTheUserDidNotAskForIsAFailure() throws Exception {
        onExecute = () -> {
            throw new OperatorCancelException("stopped by itself");
        };
        assertFailsWith("stopped by itself");
    }

    private void assertFailsWith(final String message) throws Exception {
        try {
            graphEx.executeGraph(pm);
            fail("OperatorException expected");
        } catch (OperatorException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(message));
        }
        assertFalse(graphEx.isExecuting());
    }

    @Test
    @STTM("SNAP-4409")
    public void testErrorIsReportedWhenDisposingFails() throws Exception {
        onTile = () -> {
            throw new OperatorException("original error");
        };
        try {
            assertTrue(graphEx.initGraph());
            onDispose = () -> {
                throw new IllegalStateException("dispose failed");
            };
            final GraphExecuter.Result result = graphEx.executeAndDispose(pm);
            assertNull(result.status());
            assertTrue(GraphExecuter.messageOf(result.error()), GraphExecuter.messageOf(result.error()).contains("original error"));
            assertEquals("dispose failed", result.error().getSuppressed()[0].getMessage());
        } finally {
            onDispose = () -> { };
        }
    }

    @Test
    @STTM("SNAP-4409")
    public void testInvalidInputOfTheTabs() {
        assertEquals("", graphEx.getInvalidInput());
        final DefaultUI ui = new DefaultUI() {
            @Override
            public java.util.Map<String, Object> getParameters() {
                return new java.util.HashMap<>();
            }

            @Override
            public boolean hasInvalidInput() {
                return true;
            }

            @Override
            public UIValidation validateParameters() {
                return new UIValidation(UIValidation.State.ERROR, "no number");
            }
        };
        graphEx.getGraphNodeList().findGraphNode("Op").setOperatorUI(ui);
        assertEquals("Op: no number", graphEx.getInvalidInput());
    }
}
