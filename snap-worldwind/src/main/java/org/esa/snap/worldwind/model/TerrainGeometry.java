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
package org.esa.snap.worldwind.model;

import org.esa.snap.core.datamodel.Band;
import org.esa.snap.core.datamodel.GeoCoding;
import org.esa.snap.core.datamodel.MetadataAttribute;
import org.esa.snap.core.datamodel.MetadataElement;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.engine_utilities.datamodel.AbstractMetadata;

import java.awt.geom.AffineTransform;
import java.util.Locale;

/**
 * Whether a product's geo-coding ignores the terrain. A SAR product in radar geometry is geo-coded on the
 * ellipsoid, so draped over WorldWind's terrain its pixels are displaced wherever there is relief.
 */
public final class TerrainGeometry {

    // the element's name in older products, read but never written
    static final String LEGACY_ABSTRACT_METADATA_ROOT = "Abstracted Metadata";

    private TerrainGeometry() {
    }

    /**
     * Mission names (upper case, letters and digits only) that start with one of these are SAR missions: those the
     * Microwave Toolbox readers write into {@code MISSION}. Any name containing "SAR" counts as well.
     */
    private static final String[] SAR_MISSIONS = {
            "SENTINEL1", "ASAR", "RS1", "RS2", "RADARSAT", "RCM", "TSX", "TDX", "TERRASAR",
            "TANDEM", "PAZ", "CSK", "CSG", "COSMO", "ALOS", "PALSAR", "JERS", "SEASAT", "ICEYE", "CAPELLA", "UMBRA",
            "NISAR", "BIOMASS", "SAOCOM", "KOMPSAT5", "K5", "GF3", "GAOFEN3", "RISAT", "EOS04", "STRIX", "SPACETY",
            "HISEA", "LUTAN", "LT1", "SIRC", "UAVSAR"};

    /**
     * True if the product is in radar geometry: not {@link #isMapProjected map-projected}, with an
     * {@code Abstracted_Metadata} element of a {@link #isSar SAR} product whose {@code is_terrain_corrected} is not 1.
     * <p>
     * A map-projected product never counts, terrain corrected or only ellipsoid corrected: on a map grid its pixels
     * are where the map says, and the notice would only be noise for every reprojected product (the user's rule,
     * 2026-12-01). Readers of orthorectified products in swath geometry set the flag to 1 instead.
     * Only the flag 1 claims a terrain correction: a missing flag or any other value counts as not corrected.
     * Products without the element (optical, most non-SAR products) are draped as they are, as are the SAR products
     * that are not imagery whose pixels the relief displaces ({@link #isNotImagery}): Sentinel-1 Level-2 ocean
     * products (wind, wave and radial velocity fields), Sentinel-1 ETAD products (timing corrections) and ASAR wave
     * mode spectra. Older products name the element {@code Abstracted Metadata}, with a space.
     * <p>
     * The element is looked up, never created: {@code AbstractMetadata.getAbstractedMetadata} would add it to the
     * product and mark it modified.
     */
    public static boolean isRadarGeometry(final Product product) {
        if (product == null || isMapProjected(product)) {
            return false;
        }
        final MetadataElement root = product.getMetadataRoot();
        MetadataElement abs = root != null ? root.getElement(AbstractMetadata.ABSTRACT_METADATA_ROOT) : null;
        if (abs == null && root != null) {
            abs = root.getElement(LEGACY_ABSTRACT_METADATA_ROOT);
        }
        if (abs == null || !isSar(abs) || isNotImagery(product, abs)) {
            return false;
        }
        final MetadataAttribute flag = abs.getAttribute(AbstractMetadata.is_terrain_corrected);
        return flag == null || flag.getData() == null || flag.getData().getElemInt() != 1;
    }

    /**
     * Whether an {@code Abstracted_Metadata} element is that of a SAR product. Microwave Toolbox operators give it to
     * any product they process, e.g. an OLCI swath, with the flag at its default 0, and such products are draped as
     * they are. Cheap and conservative, as a wrong "not SAR" hides a needed notice: a product counts as SAR if its
     * radar frequency is set (not 0 or AbstractMetadata's 99999), if its {@code MISSION} names a known SAR mission
     * ({@link #SAR_MISSIONS}; ENVISAT and ERS only with an ASAR or SAR product type, as MERIS and AATSR name the same
     * mission), or if {@code MISSION} is not set at all. Only a product that names another mission and
     * has no radar frequency is not SAR.
     */
    static boolean isSar(final MetadataElement abs) {
        final MetadataAttribute frequency = abs.getAttribute(AbstractMetadata.radar_frequency);
        if (frequency != null && frequency.getData() != null) {
            final double mhz = frequency.getData().getElemDouble();
            if (Double.isFinite(mhz) && mhz > 0 && mhz != AbstractMetadata.NO_METADATA) {
                return true;
            }
        }
        final MetadataAttribute missionAttribute = abs.getAttribute(AbstractMetadata.MISSION);
        final String mission = missionAttribute != null && missionAttribute.getData() != null
                               ? missionAttribute.getData().getElemString().toUpperCase(Locale.ENGLISH)
                                                 .replaceAll("[^A-Z0-9]", "")
                               : "";
        if (mission.isEmpty() || mission.contains("SAR")) {
            return true;
        }
        if (mission.startsWith("ENVISAT") || mission.startsWith("ERS")) {
            // these platforms also carried optical instruments (MERIS, AATSR, ATSR, GOME), whose readers name the
            // same mission; only the SAR product types (ASA_..., SAR_...) count
            return isSarProductType(abs);
        }
        for (String sar : SAR_MISSIONS) {
            if (mission.startsWith(sar)) {
                return true;
            }
        }
        return false;
    }

    /**
     * True for a SAR product that is not imagery, by its product type in {@code Abstracted_Metadata} or on the
     * product: a Sentinel-1 Level-2 ocean product (the Sentinel-1 reader writes {@code OCN} into
     * {@code Abstracted_Metadata} and {@code Level-2 OCN} as the product's type), a Sentinel-1 ETAD product
     * ({@code ETAD}), or ASAR wave mode spectra ({@code ASA_WVW_2P} wave spectra, {@code ASA_WVS_1P} cross spectra;
     * the {@code ASA_WVI_1P} imagettes are SLC imagery and keep the notice). Kept narrow on purpose: other SAR
     * products that are not imagery are not recognised (Known limits).
     */
    private static boolean isNotImagery(final Product product, final MetadataElement abs) {
        final MetadataAttribute type = abs.getAttribute(AbstractMetadata.PRODUCT_TYPE);
        final String absType = type != null && type.getData() != null
                               ? type.getData().getElemString().trim().toUpperCase(Locale.ENGLISH) : "";
        final String productType = product.getProductType() != null
                                   ? product.getProductType().trim().toUpperCase(Locale.ENGLISH) : "";
        for (String name : new String[]{absType, productType}) {
            if (name.equals("OCN") || name.endsWith(" OCN") || name.equals("ETAD") ||
                    name.startsWith("ASA_WVW") || name.startsWith("ASA_WVS")) {
                return true;
            }
        }
        return false;
    }

    // ENVISAT ASAR and ERS SAR product types, e.g. ASA_IMP_1P, SAR_IMS_1P
    private static boolean isSarProductType(final MetadataElement abs) {
        final MetadataAttribute type = abs.getAttribute(AbstractMetadata.PRODUCT_TYPE);
        final String name = type != null && type.getData() != null
                            ? type.getData().getElemString().toUpperCase(Locale.ENGLISH) : "";
        return name.startsWith("ASA") || name.startsWith("SAR");
    }

    /**
     * The first band whose geo-coding maps both ways (pixel to position and back), or null: the band a multi-size
     * product without a scene geo-coding is placed by. The terrain notice and Fly to both use it, so that they agree
     * on where such a product is.
     */
    public static Band geoCodedBand(final Product product) {
        if (product == null) {
            return null;
        }
        for (Band band : product.getBands()) {
            final GeoCoding geoCoding = band.getGeoCoding();
            if (geoCoding != null && geoCoding.canGetGeoPos() && geoCoding.canGetPixelPos()) {
                return band;
            }
        }
        return null;
    }

    /**
     * The band Fly to and the product's centre go by: the {@link #geoCodedBand}, or else the first band whose
     * geo-coding maps pixels to positions only, as both need positions from pixels only. Null if there is none.
     */
    public static Band positionedBand(final Product product) {
        final Band twoWay = geoCodedBand(product);
        if (twoWay != null || product == null) {
            return twoWay;
        }
        for (Band band : product.getBands()) {
            final GeoCoding geoCoding = band.getGeoCoding();
            if (geoCoding != null && geoCoding.canGetGeoPos()) {
                return band;
            }
        }
        return null;
    }

    /**
     * The geo-coding the product is shown with: the scene's or, for a multi-size product without one, that of its
     * {@link #geoCodedBand}; null if there is none.
     */
    public static GeoCoding geoCoding(final Product product) {
        if (product == null) {
            return null;
        }
        final GeoCoding scene = product.getSceneGeoCoding();
        if (scene != null) {
            return scene;
        }
        final Band band = geoCodedBand(product);
        return band != null ? band.getGeoCoding() : null;
    }

    /**
     * True if the product is on a map grid: its {@link #geoCoding geo-coding} maps pixels to its map CRS by an affine
     * transform ({@code CrsGeoCoding}, the old {@code MapGeoCoding}), geographic or projected. This is the test SNAP
     * itself uses to call an image rectified ({@code Product.findModelCRS} / {@code findImageToModelTransform}).
     * Tie-point, pixel and component geo-codings of a swath map pixels through their lat/lon grids, which is not
     * affine, so they are not map-projected even though they report a geographic map CRS.
     */
    public static boolean isMapProjected(final Product product) {
        final GeoCoding geoCoding = geoCoding(product);
        if (geoCoding == null) {
            return false;
        }
        try {
            return geoCoding.getImageToMapTransform() instanceof AffineTransform;
        } catch (RuntimeException e) {
            // no transform to the map CRS can be found: not a map grid
            return false;
        }
    }
}
