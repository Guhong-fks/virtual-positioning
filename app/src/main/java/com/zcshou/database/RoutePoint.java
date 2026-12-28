package com.zcshou.database;

import org.json.JSONException;
import org.json.JSONObject;

public class RoutePoint {
    public double lat; // WGS84 latitude
    public double lng; // WGS84 longitude
    public double alt; // altitude in meters
    public String name;

    public RoutePoint(double lat, double lng, double alt, String name) {
        this.lat = lat;
        this.lng = lng;
        this.alt = alt;
        this.name = name != null ? name : "";
    }

    public RoutePoint(double lat, double lng) {
        this(lat, lng, 55.0, "");
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("lat", lat);
        obj.put("lng", lng);
        obj.put("alt", alt);
        obj.put("name", name != null ? name : "");
        return obj;
    }

    public static RoutePoint fromJson(JSONObject obj) {
        return new RoutePoint(
                obj.optDouble("lat", 0.0),
                obj.optDouble("lng", 0.0),
                obj.optDouble("alt", 55.0),
                obj.optString("name", "")
        );
    }
}
