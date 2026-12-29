package com.zcshou.network;

import com.zcshou.database.RoutePoint;
import com.zcshou.utils.MapUtils;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class RoutePlanServiceTest {

    @Test
    public void testBuildOsmModeUrlsUseTrueFootAndBikeProfiles() {
        List<RoutePoint> pts = Arrays.asList(
                new RoutePoint(39.908722, 116.397499, 50.0, "起点"),
                new RoutePoint(39.912000, 116.402500, 60.0, "终点")
        );

        String footUrl = RoutePlanService.buildOsmModeUrl(pts, false);
        assertTrue(footUrl.startsWith("https://routing.openstreetmap.de/routed-foot/route/v1/foot/"));
        assertTrue(footUrl.contains("continue_straight=false"));
        assertTrue(footUrl.contains("116.397499,39.908722;116.402500,39.912000"));

        String bikeUrl = RoutePlanService.buildOsmModeUrl(pts, true);
        assertTrue(bikeUrl.startsWith("https://routing.openstreetmap.de/routed-bike/route/v1/bike/"));
        assertTrue(bikeUrl.contains("continue_straight=false"));

        String fallbackUrl = RoutePlanService.buildOsrmFallbackUrl(pts);
        assertTrue(fallbackUrl.startsWith("https://router.project-osrm.org/route/v1/driving/"));
        assertTrue(fallbackUrl.contains("continue_straight=false"));
    }

    @Test
    public void testParseOsrmResponseAndAltitudeInterpolation() {
        String json = "{"
                + "\"code\":\"Ok\","
                + "\"routes\":[{"
                + "  \"geometry\":{"
                + "    \"type\":\"LineString\","
                + "    \"coordinates\":["
                + "      [116.4000, 39.9000],"
                + "      [116.4000, 39.9000],"
                + "      [116.4050, 39.9000],"
                + "      [116.4100, 39.9000]"
                + "    ]"
                + "  }"
                + "}]"
                + "}";
        List<RoutePoint> waypoints = Arrays.asList(
                new RoutePoint(39.9000, 116.4000, 40.0, "起"),
                new RoutePoint(39.9000, 116.4100, 80.0, "终")
        );

        List<RoutePoint> parsed = RoutePlanService.parseOsrmResponse(json, waypoints);
        assertNotNull(parsed);
        assertEquals(3, parsed.size()); // duplicate point deduplicated
        assertEquals(40.0, parsed.get(0).alt, 0.1);
        assertEquals(60.0, parsed.get(1).alt, 0.5);
        assertEquals(80.0, parsed.get(2).alt, 0.1);
    }

    @Test
    public void testParseAmapWalkingAndBicyclingResponses() {
        double[] gcj1 = MapUtils.wgs2gcj(116.4000, 39.9000);
        double[] gcj2 = MapUtils.wgs2gcj(116.4050, 39.9000);
        double[] gcj3 = MapUtils.wgs2gcj(116.4100, 39.9000);
        String poly = String.format(Locale.US, "%.6f,%.6f;%.6f,%.6f;%.6f,%.6f",
                gcj1[0], gcj1[1], gcj2[0], gcj2[1], gcj3[0], gcj3[1]);

        String walkJson = "{\"status\":\"1\",\"route\":{\"paths\":[{\"steps\":[{\"polyline\":\"" + poly + "\"}]}]}}";
        List<RoutePoint> walkPts = RoutePlanService.parseAmapSegmentResponse(walkJson, false, 50.0, 70.0);
        assertNotNull(walkPts);
        assertEquals(3, walkPts.size());
        assertEquals(39.9000, walkPts.get(0).lat, 1e-4);
        assertEquals(116.4000, walkPts.get(0).lng, 1e-4);
        assertEquals(60.0, walkPts.get(1).alt, 0.5);

        String bikeJson = "{\"errcode\":0,\"data\":{\"paths\":[{\"steps\":[{\"polyline\":\"" + poly + "\"}]}]}}";
        List<RoutePoint> bikePts = RoutePlanService.parseAmapSegmentResponse(bikeJson, true, 10.0, 30.0);
        assertNotNull(bikePts);
        assertEquals(3, bikePts.size());
        assertEquals(20.0, bikePts.get(1).alt, 0.5);

        assertNull(RoutePlanService.parseAmapSegmentResponse("{\"status\":\"0\"}", false, 0, 0));
    }

    @Test
    public void testSimplifyDenseWaypointsPreservesEndpoints() {
        List<RoutePoint> dense = new ArrayList<>();
        for (int i = 0; i <= 120; i++) {
            double lng = 116.30 + i * 0.0005;
            double lat = 39.90 + Math.sin(i / 15.0) * 0.002;
            dense.add(new RoutePoint(lat, lng, 50.0, "P" + i));
        }

        List<RoutePoint> simplified = RoutePlanService.simplifyWaypoints(dense, RoutePlanService.MAX_ROUTING_WAYPOINTS);
        assertTrue("Expected <= 25 waypoints, got " + simplified.size(),
                simplified.size() <= RoutePlanService.MAX_ROUTING_WAYPOINTS);
        assertTrue("Expected >= 2 waypoints", simplified.size() >= 2);
        assertEquals(dense.get(0).lat, simplified.get(0).lat, 1e-9);
        assertEquals(dense.get(0).lng, simplified.get(0).lng, 1e-9);
        assertEquals(dense.get(dense.size() - 1).lat, simplified.get(simplified.size() - 1).lat, 1e-9);
        assertEquals(dense.get(dense.size() - 1).lng, simplified.get(simplified.size() - 1).lng, 1e-9);
    }
}
