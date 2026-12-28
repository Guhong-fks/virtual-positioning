package com.zcshou.utils;

import com.zcshou.database.RoutePoint;

import org.junit.Test;

import java.util.Arrays;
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
    public void testTotalDistance() {
        List<RoutePoint> pts = Arrays.asList(
                new RoutePoint(39.9000, 116.4000),
                new RoutePoint(39.9000, 116.4100),
                new RoutePoint(39.9100, 116.4100)
        );
        double total = RouteUtils.calculateTotalDistance(pts);
        assertTrue("Total distance should be > 1500m", total > 1500.0 && total < 2500.0);
    }

    @Test
    public void testGpxRoundTrip() {
        List<RoutePoint> original = Arrays.asList(
                new RoutePoint(39.9042, 116.4074, 50.0, "起点"),
                new RoutePoint(39.9142, 116.4174, 62.5, "终点")
        );
        String xml = GpxUtils.generateGpx(original, "测试路线");
        List<RoutePoint> parsed = GpxUtils.parseGpx(xml);
        assertEquals(2, parsed.size());
        assertEquals("起点", parsed.get(0).name);
        assertEquals(39.9142, parsed.get(1).lat, 1e-5);
        assertEquals(116.4174, parsed.get(1).lng, 1e-5);
        assertEquals(62.5, parsed.get(1).alt, 0.1);
    }
}
