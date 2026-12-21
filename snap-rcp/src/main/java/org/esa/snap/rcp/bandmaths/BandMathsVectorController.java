package org.esa.snap.rcp.bandmaths;

import org.esa.snap.core.dataop.barithm.BandMathsVector;
import org.esa.snap.core.dataop.barithm.BandMathsVectorManager;

import java.io.IOException;
import java.util.List;


final class BandMathsVectorController {


    private final BandMathsVectorManager manager;


    BandMathsVectorController(BandMathsVectorManager manager) {
        this.manager = manager;
    }


    List<BandMathsVector> getVectors() {
        return manager.getAll();
    }

    void save(String existingName, BandMathsVector vector) throws IOException {
        synchronized (manager) {
            List<BandMathsVector> previous = manager.getAll();

            if (existingName == null) {
                manager.add(vector);
            } else {
                manager.update(existingName, vector);
            }
            saveOrRestore(previous);
        }
    }

    void remove(String name) throws IOException {
        synchronized (manager) {
            List<BandMathsVector> previous = manager.getAll();

            if (!manager.remove(name)) {
                throw new IllegalArgumentException("Vector does not exist: " + name);
            }
            saveOrRestore(previous);
        }
    }

    private void saveOrRestore(List<BandMathsVector> previous) throws IOException {
        try {
            manager.save();
        } catch (IOException e) {
            for (BandMathsVector vector : manager.getAll()) {
                manager.remove(vector.getName());
            }

            for (BandMathsVector vector : previous) {
                manager.add(vector);
            }
            throw e;
        }
    }
}
