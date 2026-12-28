package com.zcshou.utils;

import com.zcshou.database.RoutePoint;

import java.util.List;

public final class RouteUtils {
    private static final double EARTH_RADIUS_M = 6371000.0;

    private RouteUtils() {}

    public static double haversineDistance(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double sinLat = Math.sin(dLat / 2.0);
        double sinLng = Math.sin(dLng / 2.0);
        double h = sinLat * sinLat
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * sinLng * sinLng;
        return 2.0 * EARTH_RADIUS_M * Math.asin(Math.min(1.0, Math.sqrt(h)));
    }

    public static double bearingBetween(double lat1, double lng1, double lat2, double lng2) {
        double rLat1 = Math.toRadians(lat1);
        double rLat2 = Math.toRadians(lat2);
        double dLng = Math.toRadians(lng2 - lng1);
        double y = Math.sin(dLng) * Math.cos(rLat2);
        double x = Math.cos(rLat1) * Math.sin(rLat2)
                - Math.sin(rLat1) * Math.cos(rLat2) * Math.cos(dLng);
        return (Math.toDegrees(Math.atan2(y, x)) + 360.0) % 360.0;
    }

    /**
     * Moves a WGS84 coordinate along bearingDeg (0 = North, 90 = East) by distanceMeters.
     * Returns [lat, lng].
     */
    public static double[] movePoint(double lat, double lng, double distanceMeters, double bearingDeg) {
        if (distanceMeters <= 0.0) {
            return new double[]{lat, lng};
        }
        double angularDist = distanceMeters / EARTH_RADIUS_M;
        double bearing = Math.toRadians(bearingDeg);
        double lat1 = Math.toRadians(lat);
        double lng1 = Math.toRadians(lng);

        double sinLat1 = Math.sin(lat1);
        double cosLat1 = Math.cos(lat1);
        double sinAd = Math.sin(angularDist);
        double cosAd = Math.cos(angularDist);

        double lat2 = Math.asin(sinLat1 * cosAd + cosLat1 * sinAd * Math.cos(bearing));
        double lng2 = lng1 + Math.atan2(
                Math.sin(bearing) * sinAd * cosLat1,
                cosAd - sinLat1 * Math.sin(lat2)
        );
        double outLng = ((Math.toDegrees(lng2) + 540.0) % 360.0) - 180.0;
        return new double[]{Math.toDegrees(lat2), outLng};
    }

    public static double calculateTotalDistance(List<RoutePoint> points) {
        if (points == null || points.size() < 2) return 0.0;
        double sum = 0.0;
        for (int i = 1; i < points.size(); i++) {
            RoutePoint a = points.get(i - 1);
            RoutePoint b = points.get(i);
            sum += haversineDistance(a.lat, a.lng, b.lat, b.lng);
        }
        return sum;
    }
}
