package org.esa.snap.rcp.spectrum;

import eu.esa.snap.core.datamodel.group.BandGroup;
import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.util.StringUtils;
import org.esa.snap.ui.product.spectrum.DisplayableSpectrum;
import org.esa.snap.ui.product.spectrum.SpectrumBand;
import org.esa.snap.ui.product.spectrum.SpectrumShapeProvider;
import org.esa.snap.ui.product.spectrum.SpectrumStrokeProvider;
import org.jspecify.annotations.NonNull;

import java.util.*;
import java.util.stream.Stream;

final class ProductSpectra {
    private enum Type { USER, AUTO, UNIT, UNGROUPED }

    private record SpectrumKey(Type type, String id) {}

    private final Product product;
    private final List<SpectrumBand> bands = new ArrayList<>();
    private final Map<SpectrumKey, DisplayableSpectrum> spectra = new LinkedHashMap<>();
    // Remember exclusions without keeping removed product bands alive.
    private final Map<DisplayableSpectrum, Set<Band>> excluded = new IdentityHashMap<>();

    ProductSpectra(Product product) {
        this.product = product;
    }

    private Stream<DisplayableSpectrum> getSpectraWithBands() {
        return spectra.values().stream().filter(DisplayableSpectrum::hasBands);
    }

    List<DisplayableSpectrum> getSpectra() {
        return getSpectraWithBands().toList();
    }

    List<DisplayableSpectrum> getSelectedSpectra() {
        return getSpectraWithBands()
                .filter(DisplayableSpectrum::isSelected)
                .toList();
    }

    void update(BandGroup[] userGroups, String rasterName, boolean primary) {
        reconcileBands(product, bands);
        boolean initial = spectra.isEmpty();
        for (DisplayableSpectrum spectrum : spectra.values()) {
            clearBands(spectrum);
        }
        if (bands.isEmpty()) {
            return;
        }

        Map<SpectrumKey, DisplayableSpectrum> active = new LinkedHashMap<>();
        String prefix = "[" + product.getRefNo() + "]";
        Map<String, SpectrumBand> byName = new HashMap<>();
        for (SpectrumBand band : bands) {
            byName.put(band.getName(), band);
        }
        int index = 0;
        for (BandGroup group : userGroups) {
            DisplayableSpectrum candidate = new DisplayableSpectrum(prefix + group.getName(),
                    SpectrumShapeProvider.getValidIndex(index, false));
            candidate.setSelected(false);
            candidate.setLineStyle(SpectrumStrokeProvider.getStroke(index++));
            for (String name : group.getMatchingBandNames(product)) {
                if (byName.containsKey(name)) {
                    candidate.addBand(byName.get(name));
                }
            }
            include(active, new SpectrumKey(Type.USER, group.getName()), candidate);
        }

        BandGroup auto = product.getAutoGrouping();
        List<SpectrumBand> remaining = new ArrayList<>();
        List<DisplayableSpectrum> groups = new ArrayList<>();
        if (auto != null) {
            int selected = rasterName == null ? -1 : auto.indexOf(rasterName);
            for (String[] parts : auto) {
                DisplayableSpectrum group = new DisplayableSpectrum(prefix + String.join("_", parts),
                        SpectrumShapeProvider.getValidIndex(index++, false));
                group.setSelected(groups.size() == selected);
                groups.add(group);
            }
        }
        for (SpectrumBand band : bands) {
            int group = auto == null ? -1 : auto.indexOf(band.getName());
            if (group < 0) {
                remaining.add(band);
            } else {
                groups.get(group).addBand(band);
            }
        }
        int stroke = 0;
        for (DisplayableSpectrum group : groups) {
            if (group.hasBands()) {
                group.setLineStyle(SpectrumStrokeProvider.getStroke(stroke++));
                include(active, new SpectrumKey(Type.AUTO, group.getName()), group);
            }
        }
        if (!remaining.isEmpty()) {
            int symbol = auto == null ? 1 : SpectrumShapeProvider.getValidIndex(index, false);
            for (DisplayableSpectrum group : createSpectraFromUngroupedBands(
                    remaining.toArray(new SpectrumBand[0]), symbol, groups.size())) {
                if (group.hasBands()) {
                    String unit = group.getSpectralBands()[0].getUnit();
                    SpectrumKey key = StringUtils.isNullOrEmpty(unit)
                            ? new SpectrumKey(Type.UNGROUPED, "") : new SpectrumKey(Type.UNIT, unit);
                    include(active, key, group);
                }
            }
        }
        if (initial && primary && !active.isEmpty() && active.values().stream().noneMatch(DisplayableSpectrum::isSelected)) {
            active.values().iterator().next().setSelected(true);
        }
        // Keep the current group order followed by the empty spectra for later reuse.
        spectra.forEach(active::putIfAbsent);
        spectra.clear();
        spectra.putAll(active);
    }

    private void clearBands(DisplayableSpectrum spectrum) {
        Set<Band> deselected = excluded.get(spectrum);
        Band[] previous = spectrum.getSpectralBands();
        for (int i = previous.length - 1; i >= 0; i--) {
            if (spectrum.isBandSelected(i)) {
                deselected.remove(previous[i]);
            } else {
                deselected.add(previous[i]);
            }
            spectrum.remove(i);
        }
    }

    private void include(Map<SpectrumKey, DisplayableSpectrum> active, SpectrumKey key, DisplayableSpectrum candidate) {
        if (!candidate.hasBands()) {
            return;
        }
        DisplayableSpectrum spectrum = spectra.get(key);
        if (spectrum == null) {
            spectrum = DisplayableSpectrum.createClone(candidate);
            excluded.put(spectrum, Collections.newSetFromMap(new WeakHashMap<>()));
        } else {
            spectrum.setName(candidate.getName());
            Set<Band> deselected = excluded.get(spectrum);
            for (Band band : candidate.getSpectralBands()) {
                spectrum.addBand(new SpectrumBand(band, !deselected.contains(band)));
            }
        }
        active.put(key, spectrum);
    }

    static void applySettings(DisplayableSpectrum target, DisplayableSpectrum edited) {
        target.setSelected(edited.isSelected());
        target.setColor(edited.getColor());
        target.setLineStyle(edited.getLineStyle());
        target.setSymbolIndex(edited.getSymbolIndex());
        target.setSymbolSize(edited.getSymbolSize());
        Map<Band, Boolean> selections = new IdentityHashMap<>();
        Band[] bands = edited.getSpectralBands();
        for (int i = 0; i < bands.length; i++) {
            selections.put(bands[i], edited.isBandSelected(i));
        }
        Band[] current = target.getSpectralBands();
        for (int i = 0; i < current.length; i++) {
            if (selections.containsKey(current[i])) {
                target.setBandSelected(i, selections.get(current[i]));
            }
        }
    }

    static void reconcileBands(Product product, List<SpectrumBand> bands) {
        Map<Band, SpectrumBand> existing = new IdentityHashMap<>();
        for (SpectrumBand band : bands) {
            existing.put(band.getOriginalBand(), band);
        }
        bands.clear();
        for (Band band : product.getBands()) {
            if (isSpectralBand(band) && !band.isFlagBand()) {
                SpectrumBand previous = existing.get(band);
                bands.add(previous != null ? previous : new SpectrumBand(band, true));
            }
        }
    }

    static boolean isSpectralBand(@NonNull Band band) {
        return band.getSpectralWavelength() > 0.0;
    }

    static DisplayableSpectrum[] createSpectraFromUngroupedBands(SpectrumBand[] ungroupedBands, int symbolIndex, int strokeIndex) {
        List<String> knownUnits = new ArrayList<>();
        List<DisplayableSpectrum> displayableSpectrumList = new ArrayList<>();
        DisplayableSpectrum defaultSpectrum = new DisplayableSpectrum("tbd", -1);

        String namePrefix = null;
        for (SpectrumBand ungroupedBand : ungroupedBands) {
            if (namePrefix == null) {
                namePrefix = "[" + ungroupedBand.getOriginalBand().getProduct().getRefNo() + "]";
            }

            final String unit = ungroupedBand.getOriginalBand().getUnit();
            if (StringUtils.isNullOrEmpty(unit)) {
                defaultSpectrum.addBand(ungroupedBand);
            } else if (knownUnits.contains(unit)) {
                displayableSpectrumList.get(knownUnits.indexOf(unit)).addBand(ungroupedBand);
            } else {
                knownUnits.add(unit);
                final DisplayableSpectrum spectrum = new DisplayableSpectrum(namePrefix + "Bands measured in " + unit, symbolIndex);
                symbolIndex++;
                spectrum.setLineStyle(SpectrumStrokeProvider.getStroke(strokeIndex));
                strokeIndex++;
                spectrum.addBand(ungroupedBand);
                displayableSpectrumList.add(spectrum);
            }
        }
        if (strokeIndex == 0) {
            defaultSpectrum.setName(namePrefix + DisplayableSpectrum.DEFAULT_SPECTRUM_NAME);
        } else {
            defaultSpectrum.setName(namePrefix + DisplayableSpectrum.REMAINING_BANDS_NAME);
        }
        defaultSpectrum.setSymbolIndex(symbolIndex);
        defaultSpectrum.setLineStyle(SpectrumStrokeProvider.getStroke(strokeIndex));
        displayableSpectrumList.add(defaultSpectrum);
        return displayableSpectrumList.toArray(new DisplayableSpectrum[0]);
    }
}
