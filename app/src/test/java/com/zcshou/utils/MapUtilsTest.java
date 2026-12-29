package com.zcshou.utils;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MapUtilsTest {

    @Test
    public void testDomesticWgsGcjRoundTrip() {
        double lng = 116.397499;
        double lat = 39.908722;
        assertFalse(MapUtils.outOfChina(lng, lat));

        double[] gcj = MapUtils.wgs2gcj(lng, lat);
        double[] back = MapUtils.gcj02towgs84(gcj[0], gcj[1]);
        double errM = RouteUtils.haversineDistance(lat, lng, back[1], back[0]);
        assertTrue("Beijing WGS84<->GCJ02 round-trip error should be < 0.05m, got " + errM, errM < 0.05);
    }

    @Test
    public void testDomesticWgsBd09RoundTrip() {
        double lng = 121.473701;
        double lat = 31.230416;
        double[] bd = MapUtils.wgs2bd09(lng, lat);
        double[] back = MapUtils.bd2wgs(bd[0], bd[1]);
        double errM = RouteUtils.haversineDistance(lat, lng, back[1], back[0]);
        assertTrue("Shanghai WGS84<->BD09 round-trip error should be < 5m, got " + errM, errM < 5.0);
    }

    @Test
    public void testOverseasCoordinatesHaveZeroOffset() {
        double[][] cities = new double[][]{
                {139.6917, 35.6895},   // Tokyo
                {-74.0060, 40.7128},   // New York
                {-0.1276, 51.5072}     // London
        };
        for (double[] city : cities) {
            double lng = city[0];
            double lat = city[1];
            assertTrue(MapUtils.outOfChina(lng, lat));

            double[] gcj = MapUtils.wgs2gcj(lng, lat);
            assertEquals(lng, gcj[0], 1e-9);
            assertEquals(lat, gcj[1], 1e-9);

            double[] back = MapUtils.gcj02towgs84(lng, lat);
            assertEquals(lng, back[0], 1e-9);
            assertEquals(lat, back[1], 1e-9);

            double[] bd = MapUtils.wgs2bd09(lng, lat);
            assertEquals(lng, bd[0], 1e-9);
            assertEquals(lat, bd[1], 1e-9);
        }
    }
}
