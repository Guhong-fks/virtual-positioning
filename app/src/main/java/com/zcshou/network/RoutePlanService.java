package com.zcshou.network;

import com.zcshou.database.RoutePoint;
import com.zcshou.gogogo.BuildConfig;
import com.zcshou.utils.AppExecutors;
import com.zcshou.utils.MapUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 道路吸附 / 真实路网路线规划服务：
 * - 配置高德 Web 服务 Key 时：按速度档位调用高德步行/骑行/驾车路径规划 API，将稀疏端点展开为贴合真实道路的 WGS84 轨迹
 * - 未配置 Key 时：尝试 OSRM 公共路网服务，失败时保留原始折线
 */
public class RoutePlanService {
    public interface RoutePlanCallback {
        void onPlanned(List<RoutePoint> snappedPoints, String providerLabel);
        void onError(String message);
    }

    private final OkHttpClient mClient;

    public RoutePlanService() {
        mClient = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build();
    }

    public void snapToRoad(List<RoutePoint> rawPoints, String speedKey, String amapWebKey, RoutePlanCallback callback) {
        if (rawPoints == null || rawPoints.size() < 2) {
            AppExecutors.mainThread(() -> callback.onError("请至少添加 2 个路线节点"));
            return;
        }
        List<RoutePoint> snapshot = new ArrayList<>(rawPoints);
        String key = amapWebKey != null ? amapWebKey.trim() : "";

        AppExecutors.diskIO(() -> {
            if (!key.isEmpty()) {
                List<RoutePoint> amapPts = planWithAmap(snapshot, speedKey, key);
                if (amapPts != null && amapPts.size() >= 2) {
                    AppExecutors.mainThread(() -> callback.onPlanned(amapPts, "高德路网"));
                    return;
                }
            }
            List<RoutePoint> osrmPts = planWithOsrm(snapshot, speedKey);
            if (osrmPts != null && osrmPts.size() >= 2) {
                AppExecutors.mainThread(() -> callback.onPlanned(osrmPts, "OSRM 路网"));
                return;
            }
            AppExecutors.mainThread(() -> callback.onError("道路规划失败，保留手动直线路径（可在设置中填入高德 Web Key）"));
        });
    }

    private List<RoutePoint> planWithAmap(List<RoutePoint> waypoints, String speedKey, String key) {
        List<RoutePoint> result = new ArrayList<>();
        try {
            String encodedKey = URLEncoder.encode(key, StandardCharsets.UTF_8.name());
            for (int i = 0; i < waypoints.size() - 1; i++) {
                RoutePoint a = waypoints.get(i);
                RoutePoint b = waypoints.get(i + 1);
                double[] gcjA = MapUtils.wgs2gcj(a.lng, a.lat);
                double[] gcjB = MapUtils.wgs2gcj(b.lng, b.lat);
                String origin = String.format(Locale.US, "%.6f,%.6f", gcjA[0], gcjA[1]);
                String dest = String.format(Locale.US, "%.6f,%.6f", gcjB[0], gcjB[1]);

                String url;
                boolean isBike = "setting_bike".equals(speedKey);
                if (isBike) {
                    url = "https://restapi.amap.com/v4/direction/bicycling?origin=" + origin + "&destination=" + dest + "&key=" + encodedKey;
                } else {
                    url = "https://restapi.amap.com/v3/direction/walking?origin=" + origin + "&destination=" + dest + "&key=" + encodedKey;
                }

                Request req = new Request.Builder().url(url).get().build();
                try (Response resp = mClient.newCall(req).execute()) {
                    if (!resp.isSuccessful() || resp.body() == null) return null;
                    JSONObject root = new JSONObject(resp.body().string());
                    JSONArray steps = null;
                    if (isBike) {
                        if (root.optInt("errcode", -1) != 0) return null;
                        JSONObject data = root.optJSONObject("data");
                        JSONArray paths = data != null ? data.optJSONArray("paths") : null;
                        if (paths != null && paths.length() > 0) {
                            steps = paths.getJSONObject(0).optJSONArray("steps");
                        }
                    } else {
                        if (!"1".equals(root.optString("status"))) return null;
                        JSONObject route = root.optJSONObject("route");
                        JSONArray paths = route != null ? route.optJSONArray("paths") : null;
                        if (paths != null && paths.length() > 0) {
                            steps = paths.getJSONObject(0).optJSONArray("steps");
                        }
                    }
                    if (steps == null) return null;
                    for (int s = 0; s < steps.length(); s++) {
                        String polyline = steps.getJSONObject(s).optString("polyline", "");
                        for (String pair : polyline.split(";")) {
                            String[] xy = pair.split(",");
                            if (xy.length == 2) {
                                double gcjLng = Double.parseDouble(xy[0]);
                                double gcjLat = Double.parseDouble(xy[1]);
                                double[] wgs = MapUtils.gcj02towgs84(gcjLng, gcjLat);
                                appendIfDistinct(result, new RoutePoint(wgs[1], wgs[0], a.alt, ""));
                            }
                        }
                    }
                }
            }
            return result;
        } catch (Exception e) {
            return null;
        }
    }

    private List<RoutePoint> planWithOsrm(List<RoutePoint> waypoints, String speedKey) {
        try {
            String profile = "setting_bike".equals(speedKey) ? "bike" : "foot";
            StringBuilder coords = new StringBuilder();
            for (int i = 0; i < waypoints.size(); i++) {
                if (i > 0) coords.append(';');
                RoutePoint p = waypoints.get(i);
                coords.append(String.format(Locale.US, "%.6f,%.6f", p.lng, p.lat));
            }
            String url = "https://router.project-osrm.org/route/v1/" + profile + "/" + coords
                    + "?overview=full&geometries=geojson";
            Request req = new Request.Builder()
                    .url(url)
                    .header("User-Agent", "LumiLoc/" + BuildConfig.VERSION_NAME)
                    .get()
                    .build();
            try (Response resp = mClient.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) return null;
                JSONObject root = new JSONObject(resp.body().string());
                if (!"Ok".equalsIgnoreCase(root.optString("code"))) return null;
                JSONArray routes = root.optJSONArray("routes");
                if (routes == null || routes.length() == 0) return null;
                JSONObject geom = routes.getJSONObject(0).optJSONObject("geometry");
                JSONArray arr = geom != null ? geom.optJSONArray("coordinates") : null;
                if (arr == null || arr.length() < 2) return null;

                double defaultAlt = waypoints.get(0).alt;
                List<RoutePoint> out = new ArrayList<>(arr.length());
                for (int i = 0; i < arr.length(); i++) {
                    JSONArray pt = arr.getJSONArray(i);
                    appendIfDistinct(out, new RoutePoint(pt.getDouble(1), pt.getDouble(0), defaultAlt, ""));
                }
                return out;
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static void appendIfDistinct(List<RoutePoint> list, RoutePoint pt) {
        if (!list.isEmpty()) {
            RoutePoint last = list.get(list.size() - 1);
            if (Math.abs(last.lat - pt.lat) < 1e-6 && Math.abs(last.lng - pt.lng) < 1e-6) {
                return;
            }
        }
        list.add(pt);
    }
}
