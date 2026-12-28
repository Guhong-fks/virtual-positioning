package com.zcshou.utils;

import com.zcshou.database.RoutePoint;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class RouteAndGpxTest {

    @Test
    public void testMovePointAndBearing() {
        double[] moved = RouteUtils.movePoint(39.9, 116.4, 1000.0, 90.0);
        double dist = RouteUtils.haversineDistance(39.9, 116.4, moved[0], moved[1]);
        double bearing = RouteUtils.bearingBetween(39.9, 116.4, moved[0], moved[1]);
        assertTrue("Expected ~1000m, got " + dist, Math.abs(dist - 1000.0) < 2.0);
        assertTrue("Expected ~90deg, got " + bearing, Math.abs(bearing - 90.0) < 0.5);
    }

    @Test
    public void testMovePointZeroDistanceAndAntimeridian() {
        double[] same = RouteUtils.movePoint(35.0, 179.99, 0.0, 90.0);
        assertEquals(35.0, same[0], 1e-9);
        assertEquals(179.99, same[1], 1e-9);

        double[] crossed = RouteUtils.movePoint(0.0, 179.995, 2000.0, 90.0);
        assertTrue("Expected wrapped negative longitude across 180 deg, got " + crossed[1], crossed[1] < -179.0);
    }

    @Test
    public void testTotalDistance() {
        List<RoutePoint> pts = Arrays.asList(
                new RoutePoint(39.9000, 116.4000),
                new RoutePoint(39.9000, 116.4100),
                new RoutePoint(39.9100, 116.4100)
        );
        double total = RouteUtils.calculateTotalDistance(pts);
        assertTrue("Total distance should be > 1500m", total > 1500.0 && total < 2500.0);
        assertEquals(0.0, RouteUtils.calculateTotalDistance(Collections.singletonList(pts.get(0))), 1e-6);
    }

    @Test
    public void testGpxRoundTripWithSpecialChars() {
        List<RoutePoint> original = Arrays.asList(
                new RoutePoint(39.9042, 116.4074, 50.0, "起点 & <A>"),
                new RoutePoint(39.9142, 116.4174, 62.5, "终点 \"B\"")
        );
        String xml = GpxUtils.generateGpx(original, "测试 <路线> & 1");
        List<RoutePoint> parsed = GpxUtils.parseGpx(xml);
        assertEquals(2, parsed.size());
        assertEquals("起点 & <A>", parsed.get(0).name);
        assertEquals("终点 \"B\"", parsed.get(1).name);
        assertEquals(39.9142, parsed.get(1).lat, 1e-5);
        assertEquals(116.4174, parsed.get(1).lng, 1e-5);
        assertEquals(62.5, parsed.get(1).alt, 0.1);
    }

    @Test
    public void testGpxMultilineAndInvalidCoordinates() {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<gpx:gpx xmlns:gpx=\"http://www.topografix.com/GPX/1/1\" version=\"1.1\">\n"
                + "  <gpx:wpt\n"
                + "      lat=\"31.2304\"\n"
                + "      lon=\"121.4737\">\n"
                + "    <gpx:ele>12.5</gpx:ele>\n"
                + "    <gpx:name>Shanghai</gpx:name>\n"
                + "  </gpx:wpt>\n"
                + "  <gpx:trkpt lat=\"999.0\" lon=\"121.0\"><gpx:ele>10</gpx:ele></gpx:trkpt>\n"
                + "  <gpx:rtept lat=\"35.6895\" lon=\"139.6917\" />\n"
                + "</gpx:gpx>";
        List<RoutePoint> parsed = GpxUtils.parseGpx(xml);
        assertEquals(2, parsed.size());
        assertEquals("Shanghai", parsed.get(0).name);
        assertEquals(12.5, parsed.get(0).alt, 0.01);
        assertEquals(35.6895, parsed.get(1).lat, 1e-4);
    }

    @Test
    public void testGpxEmptyOrMalformed() {
        assertTrue(GpxUtils.parseGpx("").isEmpty());
        assertTrue(GpxUtils.parseGpx(null).isEmpty());
        assertTrue(GpxUtils.parseGpx("<not-valid-xml").isEmpty());
    }
}
