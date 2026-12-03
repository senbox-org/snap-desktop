package org.esa.snap.worldwind.model;

import com.bc.ceres.annotation.STTM;
import org.esa.snap.core.datamodel.CrsGeoCoding;
import org.esa.snap.core.datamodel.MetadataAttribute;
import org.esa.snap.core.datamodel.MetadataElement;
import org.esa.snap.core.datamodel.Product;
import org.esa.snap.core.datamodel.ProductData;
import org.esa.snap.core.datamodel.TiePointGeoCoding;
import org.esa.snap.core.datamodel.TiePointGrid;
import org.geotools.referencing.CRS;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.esa.snap.engine_utilities.datamodel.AbstractMetadata;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class TerrainGeometryTest {

    /**
     * A product with an Abstracted_Metadata element, with is_terrain_corrected set to {@code flag} unless null.
     */
    static Product productWithFlag(final Integer flag) {
        final Product product = new Product("p", "T", 10, 10);
        final MetadataElement abs = new MetadataElement(AbstractMetadata.ABSTRACT_METADATA_ROOT);
        if (flag != null) {
            final MetadataAttribute attribute = new MetadataAttribute(AbstractMetadata.is_terrain_corrected,
                                                                      ProductData.TYPE_INT32);
            attribute.getData().setElemInt(flag);
            abs.addAttribute(attribute);
        }
        product.getMetadataRoot().addElement(abs);
        return product;
    }

    @Test
    @STTM("SNAP-4380")
    public void testFlagZeroIsRadar() {
        assertTrue(TerrainGeometry.isRadarGeometry(productWithFlag(0)));
    }

    @Test
    @STTM("SNAP-4380")
    public void testFlagOneIsNotRadar() {
        assertFalse(TerrainGeometry.isRadarGeometry(productWithFlag(1)));
    }

    @Test
    @STTM("SNAP-4380")
    public void testOnlyFlagOneClaimsTerrainCorrection() {
        // Abstracted_Metadata without the flag: nothing claims the product is terrain corrected
        assertTrue(TerrainGeometry.isRadarGeometry(productWithFlag(null)));
        // AbstractMetadata's "no metadata" byte, or any other value
        assertTrue(TerrainGeometry.isRadarGeometry(productWithFlag(2)));
        assertTrue(TerrainGeometry.isRadarGeometry(productWithFlag(-1)));
    }

    /**
     * A product with Abstracted_Metadata flagged not terrain corrected, with the given MISSION and radar frequency
     * (MHz); null leaves the attribute out.
     */
    private static Product withMission(final String mission, final Double radarFrequency) {
        return withMission(mission, radarFrequency, null);
    }

    private static Product withMission(final String mission, final Double radarFrequency, final String productType) {
        final Product product = productWithFlag(0);
        final MetadataElement abs = product.getMetadataRoot().getElement(AbstractMetadata.ABSTRACT_METADATA_ROOT);
        if (mission != null) {
            abs.addAttribute(new MetadataAttribute(AbstractMetadata.MISSION, ProductData.createInstance(mission), false));
        }
        if (productType != null) {
            abs.addAttribute(new MetadataAttribute(AbstractMetadata.PRODUCT_TYPE,
                                                   ProductData.createInstance(productType), false));
        }
        if (radarFrequency != null) {
            abs.addAttribute(new MetadataAttribute(AbstractMetadata.radar_frequency,
                                                   ProductData.createInstance(new double[]{radarFrequency}), false));
        }
        return product;
    }

    @Test
    @STTM("SNAP-4380")
    public void testNonSarProductWithAbstractedMetadataGetsNoNotice() {
        // e.g. OLCI after a Microwave Toolbox operator: MISSION from its reader, radar_frequency AbstractMetadata's 99999
        assertFalse(TerrainGeometry.isRadarGeometry(withMission("Sen3", 99999.0)));
        assertFalse(TerrainGeometry.isRadarGeometry(withMission("SENTINEL-2A", null)));
        assertFalse(TerrainGeometry.isRadarGeometry(withMission("Landsat8", 0.0)));

        // SAR missions, known by name or by a radar frequency
        assertTrue(TerrainGeometry.isRadarGeometry(withMission("SENTINEL-1A", 99999.0)));
        assertTrue(TerrainGeometry.isRadarGeometry(withMission("COSMOSKYMED", null)));
        assertTrue(TerrainGeometry.isRadarGeometry(withMission("RCM", null)));
        assertTrue(TerrainGeometry.isRadarGeometry(withMission("NewSarSat", 5405.0)));
        // unsure (mission unknown or not set): the notice
        assertTrue(TerrainGeometry.isRadarGeometry(withMission(AbstractMetadata.NO_METADATA_STRING, 99999.0)));
        assertTrue(TerrainGeometry.isRadarGeometry(withMission("", null)));
        assertTrue(TerrainGeometry.isRadarGeometry(withMission(null, null)));
    }

    @Test
    @STTM("SNAP-4380")
    public void testMultiSizeProductWithoutSceneGeoCodingUsesTheFirstBand() throws Exception {
        // a multi-size product: no scene geo-coding, each band its own
        final Product mapped = productWithFlag(0);
        // a band smaller than the scene: its geo-coding does not become the scene's
        final org.esa.snap.core.datamodel.Band mappedBand = new org.esa.snap.core.datamodel.Band(
                "b1", ProductData.TYPE_FLOAT32, 5, 5);
        mapped.addBand(mappedBand);
        mappedBand.setGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 5, 5, 10.0, 46.0, 0.2, 0.2, 0.0, 0.0));
        assertNull(mapped.getSceneGeoCoding());
        assertTrue(TerrainGeometry.isMapProjected(mapped));
        assertFalse(TerrainGeometry.isRadarGeometry(mapped));

        final Product swath = withTiePointGeoCoding(productWithFlag(0));
        final org.esa.snap.core.datamodel.GeoCoding tiePoints = swath.getSceneGeoCoding();
        swath.setSceneGeoCoding(null);
        final org.esa.snap.core.datamodel.Band swathBand = new org.esa.snap.core.datamodel.Band(
                "b1", ProductData.TYPE_FLOAT32, 5, 5);
        swath.addBand(swathBand);
        swathBand.setGeoCoding(tiePoints);
        assertNull(swath.getSceneGeoCoding());
        assertSame(tiePoints, TerrainGeometry.geoCoding(swath));
        assertFalse(TerrainGeometry.isMapProjected(swath));
        assertTrue(TerrainGeometry.isRadarGeometry(swath));
    }

    @Test
    @STTM("SNAP-4380")
    public void testNoAbstractedMetadataIsNotRadar() {
        // e.g. an optical product
        assertFalse(TerrainGeometry.isRadarGeometry(new Product("optical", "T", 10, 10)));
        assertFalse(TerrainGeometry.isRadarGeometry(null));
    }

    @Test
    @STTM("SNAP-4380")
    public void testDoesNotCreateAbstractedMetadata() {
        final Product product = new Product("optical", "T", 10, 10);
        TerrainGeometry.isRadarGeometry(product);
        assertNull(product.getMetadataRoot().getElement(AbstractMetadata.ABSTRACT_METADATA_ROOT));
        assertFalse(product.isModified());
    }

    @Test
    @STTM("SNAP-4380")
    public void testLegacyElementNameIsRead() {
        // older products name the element "Abstracted Metadata", with a space
        final Product product = new Product("old", "T", 10, 10);
        final MetadataElement abs = new MetadataElement("Abstracted Metadata");
        final MetadataAttribute attribute = new MetadataAttribute(AbstractMetadata.is_terrain_corrected,
                                                                  ProductData.TYPE_INT32);
        attribute.getData().setElemInt(0);
        abs.addAttribute(attribute);
        product.getMetadataRoot().addElement(abs);
        product.setModified(false);

        assertTrue(TerrainGeometry.isRadarGeometry(product));
        // read only: the element is not renamed or added
        assertNull(product.getMetadataRoot().getElement(AbstractMetadata.ABSTRACT_METADATA_ROOT));
        assertFalse(product.isModified());
    }

    /**
     * A swath on tie-point grids, as SAR products in radar geometry (and ellipsoid-geocoded slant/ground range) are.
     */
    static Product withTiePointGeoCoding(final Product product) {
        final int w = product.getSceneRasterWidth(), h = product.getSceneRasterHeight();
        final TiePointGrid lat = new TiePointGrid("lat", 2, 2, 0.5, 0.5, w - 1, h - 1, new float[]{46, 46.1f, 45, 45.1f});
        final TiePointGrid lon = new TiePointGrid("lon", 2, 2, 0.5, 0.5, w - 1, h - 1, new float[]{10, 11, 10.1f, 11.1f});
        product.addTiePointGrid(lat);
        product.addTiePointGrid(lon);
        product.setSceneGeoCoding(new TiePointGeoCoding(lat, lon));
        return product;
    }

    @Test
    @STTM("SNAP-4380")
    public void testMapProjectedProductNeverGetsTheNotice() throws Exception {
        // terrain corrected or only ellipsoid corrected: a map-projected product is not flagged, whatever the flag
        final Product geographic = productWithFlag(0);
        geographic.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 10, 10, 10.0, 46.0, 0.1, 0.1,
                                                      0.0, 0.0));
        assertTrue(TerrainGeometry.isMapProjected(geographic));
        assertFalse(TerrainGeometry.isRadarGeometry(geographic));

        final Product utm = productWithFlag(0);
        utm.setSceneGeoCoding(new CrsGeoCoding(CRS.decode("EPSG:32632"), 10, 10, 500000.0, 5100000.0, 10.0, 10.0,
                                               0.0, 0.0));
        assertTrue(TerrainGeometry.isMapProjected(utm));
        assertFalse(TerrainGeometry.isRadarGeometry(utm));

        final Product projectedFlagOne = productWithFlag(1);
        projectedFlagOne.setSceneGeoCoding(new CrsGeoCoding(DefaultGeographicCRS.WGS84, 10, 10, 10.0, 46.0, 0.1,
                                                            0.1, 0.0, 0.0));
        assertFalse(TerrainGeometry.isRadarGeometry(projectedFlagOne));
    }

    @Test
    @STTM("SNAP-4380")
    public void testSwathGeometryFollowsTheFlag() {
        final Product swathFlagZero = withTiePointGeoCoding(productWithFlag(0));
        assertFalse(TerrainGeometry.isMapProjected(swathFlagZero));
        assertTrue(TerrainGeometry.isRadarGeometry(swathFlagZero));

        // e.g. a reader that knows its product was orthorectified on a DEM, on tie-point grids
        assertFalse(TerrainGeometry.isRadarGeometry(withTiePointGeoCoding(productWithFlag(1))));
        assertTrue(TerrainGeometry.isRadarGeometry(withTiePointGeoCoding(productWithFlag(null))));
        // no geo-coding: not map-projected either
        assertFalse(TerrainGeometry.isMapProjected(productWithFlag(0)));
        assertFalse(TerrainGeometry.isMapProjected(null));
    }

    @Test
    @STTM("SNAP-4380")
    public void testSentinel1OceanProductsGetNoNotice() {
        // Level-2 OCN: wind, wave and radial velocity fields on a coarse grid, not radar imagery
        assertFalse(TerrainGeometry.isRadarGeometry(withMission("SENTINEL-1A", 5405.0, "OCN")));
        final Product typedOnTheProduct = withMission("SENTINEL-1B", 5405.0);
        typedOnTheProduct.setProductType("OCN");
        assertFalse(TerrainGeometry.isRadarGeometry(typedOnTheProduct));
        // the other Sentinel-1 products still get the notice
        assertTrue(TerrainGeometry.isRadarGeometry(withMission("SENTINEL-1A", 5405.0, "GRD")));
        assertTrue(TerrainGeometry.isRadarGeometry(withMission("SENTINEL-1A", 5405.0, "SLC")));
    }

    @Test
    @STTM("SNAP-4380")
    public void testEnvisatAndErsOpticalProductsGetNoNotice() {
        // MERIS and AATSR readers name the mission ENVISAT, ATSR ERS; a Microwave Toolbox operator adds the SAR element
        assertFalse(TerrainGeometry.isRadarGeometry(withMission("ENVISAT", 99999.0, "MER_RR__1P")));
        assertFalse(TerrainGeometry.isRadarGeometry(withMission("ENVISAT", null, "ATS_TOA_1P")));
        assertFalse(TerrainGeometry.isRadarGeometry(withMission("ERS2", null, "AT2_TOA_1P")));
        assertFalse(TerrainGeometry.isRadarGeometry(withMission("ENVISAT", null, null)));

        // ASAR and ERS SAR: by product type, also where the reader left the radar frequency at 0
        assertTrue(TerrainGeometry.isRadarGeometry(withMission("ENVISAT", 0.0, "ASA_IMP_1P")));
        assertTrue(TerrainGeometry.isRadarGeometry(withMission("ERS1", null, "SAR_IMS_1P")));
        assertTrue(TerrainGeometry.isRadarGeometry(withMission("ERS2", 5300.0, "ERS-2 PRI")));
    }

    @Test
    @STTM("SNAP-4380")
    public void testFirstBandWithAUsableGeoCodingIsTheProducts() throws Exception {
        // a multi-size product without a scene geo-coding whose first band has none, and whose second band's
        // geo-coding cannot map positions to pixels
        final Product product = new Product("multi", "T", 10, 10);
        product.addBand(new org.esa.snap.core.datamodel.Band("plain", ProductData.TYPE_FLOAT32, 10, 10));
        final org.esa.snap.core.datamodel.Band halfWay =
                new org.esa.snap.core.datamodel.Band("halfWay", ProductData.TYPE_FLOAT32, 5, 5);
        product.addBand(halfWay);
        final org.esa.snap.core.datamodel.GeoCoding forwardOnly =
                org.mockito.Mockito.mock(org.esa.snap.core.datamodel.GeoCoding.class);
        org.mockito.Mockito.when(forwardOnly.canGetGeoPos()).thenReturn(true);
        halfWay.setGeoCoding(forwardOnly);
        final org.esa.snap.core.datamodel.Band mapped =
                new org.esa.snap.core.datamodel.Band("mapped", ProductData.TYPE_FLOAT32, 5, 5);
        product.addBand(mapped);
        final CrsGeoCoding geoCoding = new CrsGeoCoding(DefaultGeographicCRS.WGS84, 5, 5, 10.0, 46.0, 0.2, 0.2, 0.0, 0.0);
        mapped.setGeoCoding(geoCoding);
        assertNull(product.getSceneGeoCoding());

        assertSame(mapped, TerrainGeometry.geoCodedBand(product));
        assertSame("the terrain notice and Fly to see the same geo-coding", geoCoding, TerrainGeometry.geoCoding(product));
        assertTrue(TerrainGeometry.isMapProjected(product));

        assertNull(TerrainGeometry.geoCodedBand(null));
        assertNull(TerrainGeometry.geoCodedBand(new Product("empty", "T", 1, 1)));
    }

    @Test
    @STTM("SNAP-4380")
    public void testSentinel1OceanProductTypeAsTheReaderWritesIt() {
        // the Sentinel-1 reader: "OCN" in Abstracted_Metadata, "Level-2 OCN" as the product's type
        final Product product = withMission("SENTINEL-1A", 5405.0);
        product.setProductType("Level-2 OCN");
        assertFalse(TerrainGeometry.isRadarGeometry(product));
        final Product level1 = withMission("SENTINEL-1A", 5405.0);
        level1.setProductType("Level-1 GRD");
        assertTrue(TerrainGeometry.isRadarGeometry(level1));
    }

    @Test
    @STTM("SNAP-4380")
    public void testEtadAndAsarWaveSpectraGetNoNotice() {
        // Sentinel-1 ETAD: timing corrections on a coarse grid
        assertFalse(TerrainGeometry.isRadarGeometry(withMission("SENTINEL-1A", 5405.0, "ETAD")));
        final Product etad = withMission("SENTINEL-1B", 5405.0);
        etad.setProductType("ETAD");
        assertFalse(TerrainGeometry.isRadarGeometry(etad));
        // ASAR wave mode: the cross spectra (WVS) and the level-2 wave spectra (WVW) are not imagery
        assertFalse(TerrainGeometry.isRadarGeometry(withMission("ENVISAT", 5331.0, "ASA_WVW_2P")));
        assertFalse(TerrainGeometry.isRadarGeometry(withMission("ENVISAT", 5331.0, "ASA_WVS_1P")));
        // the imagettes are SLC imagery
        assertTrue(TerrainGeometry.isRadarGeometry(withMission("ENVISAT", 5331.0, "ASA_WVI_1P")));
    }
}
