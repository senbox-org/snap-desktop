package org.esa.snap.rcp.bandmaths;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.dataop.barithm.BandMathsVector;
import org.esa.snap.core.dataop.barithm.BandMathsVectorManager;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;


public class BandMathsVectorControllerTest {


    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    private Path file;
    private BandMathsVectorManager manager;
    private BandMathsVectorController controller;

    @Before
    public void setUp() throws Exception {
        file = temporaryFolder.getRoot().toPath().resolve("vectors.json");
        manager = openManager(file);
        controller = new BandMathsVectorController(manager);
    }


    @Test
    @STTM("SNAP-4335")
    public void addsRenamesAndRemovesPersistedVectors() throws Exception {
        controller.save(null, new BandMathsVector("blue", List.of("B1", "sqrt(B2)")));
        controller.save(null, new BandMathsVector("other", List.of("2.5")));
        controller.save("blue", new BandMathsVector("renamed", List.of("avg(B2, B1)", "B1")));

        BandMathsVectorManager reloaded = openManager(file);
        assertNull(reloaded.get("blue"));
        assertEquals(List.of("avg(B2, B1)", "B1"), reloaded.get("renamed").getComponents());
        assertEquals(List.of("renamed", "other"), reloaded.getAll().stream().map(BandMathsVector::getName).toList());

        controller.remove("renamed");
        assertNull(openManager(file).get("renamed"));
        assertEquals(List.of("2.5"), openManager(file).get("other").getComponents());
        assertThrows(IllegalArgumentException.class, () -> controller.remove("missing"));
    }

    @Test
    @STTM("SNAP-4335")
    public void duplicateNamesDoNotOverwriteExistingVectors() throws Exception {
        controller.save(null, new BandMathsVector("first", List.of("B1")));
        controller.save(null, new BandMathsVector("second", List.of("B2")));

        assertThrows(IllegalArgumentException.class, () -> controller.save(null, new BandMathsVector("first", List.of("B3"))));
        assertThrows(IllegalArgumentException.class, () -> controller.save("first", new BandMathsVector("second", List.of("B3"))));

        BandMathsVectorManager reloaded = openManager(file);
        assertEquals(List.of("B1"), reloaded.get("first").getComponents());
        assertEquals(List.of("B2"), reloaded.get("second").getComponents());
    }

    @Test
    @STTM("SNAP-4335")
    public void restoresManagerStateWhenSavingFails() throws Exception {
        controller.save(null, new BandMathsVector("first", List.of("B1")));
        controller.save(null, new BandMathsVector("second", List.of("B2")));
        String saved = Files.readString(file);
        BandMathsVectorManager failingManager = spy(manager);
        doThrow(new IOException("Cannot save vectors")).when(failingManager).save();
        BandMathsVectorController failingController = new BandMathsVectorController(failingManager);

        assertThrows(IOException.class, () -> failingController.save(null, new BandMathsVector("new", List.of("B3"))));
        assertThrows(IOException.class, () -> failingController.save("first", new BandMathsVector("renamed", List.of("B3"))));
        assertThrows(IOException.class, () -> failingController.remove("first"));

        assertEquals(List.of("first", "second"), failingManager.getAll().stream().map(BandMathsVector::getName).toList());
        assertEquals(List.of("B1"), failingManager.get("first").getComponents());
        assertEquals(saved, Files.readString(file));
    }

    private static BandMathsVectorManager openManager(Path file) throws Exception {
        Constructor<BandMathsVectorManager> constructor = BandMathsVectorManager.class.getDeclaredConstructor(Path.class);
        constructor.setAccessible(true);
        return constructor.newInstance(file);
    }
}
