package com.zcshou.network;

import com.zcshou.database.RoutePoint;
import com.zcshou.gogogo.BuildConfig;
import com.zcshou.utils.AppExecutors;
import com.zcshou.utils.MapUtils;
import com.zcshou.utils.RouteUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 道路吸附 / 真实路网路线规划服务：
 * - 国内且配置高德 Web 服务 Key 时：按速度档位调用高德步行/骑行路径规划 API，将稀疏控制点展开为贴合真实道路的 WGS84 轨迹
 * - 未配置 Key 或境外坐标时：优先调用按出行模式区分的 OpenStreetMap 路网（routing.openstreetmap.de 的 routed-foot / routed-bike），
 *   仅在主服务不可达时降级到 router.project-osrm.org，避免步行/跑步被错误地按汽车单行线绕路
 * - 支持多点自动抽稀（避免密集 GPX 重复吸附超长）、海拔沿程插值与请求取消
 */
public class RoutePlanService {
    public static final int MAX_ROUTING_WAYPOINTS = 25;
    private static final double MIN_SEGMENT_SNAP_METERS = 6.0;

    public interface RoutePlanCallback {
        void onPlanned(List<RoutePoint> snappedPoints, String providerLabel);
        void onError(String message);
    }

    private final OkHttpClient mClient;
    private final AtomicInteger mRequestSeq = new AtomicInteger(0);
    private volatile Call mActiveCall;

    public RoutePlanService() {
        mClient = new OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .build();
    }

    public void cancelAll() {
        mRequestSeq.incrementAndGet();
        Call call = mActiveCall;
        if (call != null) {
            call.cancel();
            mActiveCall = null;
        }
    }

    public void snapToRoad(List<RoutePoint> rawPoints, String speedKey, String amapWebKey, RoutePlanCallback callback) {
        if (rawPoints == null || rawPoints.size() < 2) {
            AppExecutors.mainThread(() -> callback.onError("请至少添加 2 个路线节点"));
            return;
        }

        cancelAll();
        final int seq = mRequestSeq.get();
        final List<RoutePoint> waypoints = simplifyWaypoints(copyPoints(rawPoints), MAX_ROUTING_WAYPOINTS);
        final String key = amapWebKey != null ? amapWebKey.trim() : "";
        final boolean isBike = "setting_bike".equals(speedKey);
        final String modeLabel = isBike ? "骑行" : "步行";

        AppExecutors.diskIO(() -> {
            if (isCancelled(seq)) return;

            // 1. 若配置了高德 Web Key 且全部途经点位于中国大陆，优先走高德真实路网（与高德底图完全一致）
            if (!key.isEmpty() && allPointsInChina(waypoints)) {
                List<RoutePoint> amapPts = planWithAmap(waypoints, isBike, key, seq);
                if (isCancelled(seq)) return;
                if (amapPts != null && amapPts.size() >= 2) {
                    AppExecutors.mainThread(() -> {
                        if (!isCancelled(seq)) callback.onPlanned(amapPts, "高德" + modeLabel + "路网");
                    });
                    return;
                }
            }

            // 2. 优先走按出行模式独立建模的 OSM 路网（routed-foot / routed-bike），避免被汽车单行线绕大圈
            String primaryUrl = buildOsmModeUrl(waypoints, isBike);
            List<RoutePoint> osmPts = planWithOsrmUrl(primaryUrl, waypoints, seq);
            if (isCancelled(seq)) return;
            if (osmPts != null && osmPts.size() >= 2) {
                AppExecutors.mainThread(() -> {
                    if (!isCancelled(seq)) callback.onPlanned(osmPts, "OSM " + modeLabel + "路网");
                });
                return;
            }

            // 3. 降级到 OSRM 公共备用节点（仅在主路网服务不可达时触发）
            String fallbackUrl = buildOsrmFallbackUrl(waypoints);
            List<RoutePoint> fallbackPts = planWithOsrmUrl(fallbackUrl, waypoints, seq);
            if (isCancelled(seq)) return;
            if (fallbackPts != null && fallbackPts.size() >= 2) {
                AppExecutors.mainThread(() -> {
                    if (!isCancelled(seq)) callback.onPlanned(fallbackPts, "OSRM 备用路网");
                });
                return;
            }

            AppExecutors.mainThread(() -> {
                if (!isCancelled(seq)) {
                    callback.onError("道路规划失败，保留手动直线路径（可在设置中填入高德 Web Key 获得更佳国内路网）");
                }
            });
        });
    }

    private boolean isCancelled(int seq) {
        return mRequestSeq.get() != seq;
    }

    private List<RoutePoint> planWithAmap(List<RoutePoint> waypoints, boolean isBike, String key, int seq) {
        List<RoutePoint> result = new ArrayList<>();
        int snappedSegments = 0;
        try {
            String encodedKey = URLEncoder.encode(key, StandardCharsets.UTF_8.name());
            for (int i = 0; i < waypoints.size() - 1; i++) {
                if (isCancelled(seq)) return null;
                RoutePoint a = waypoints.get(i);
                RoutePoint b = waypoints.get(i + 1);
                double segStraight = RouteUtils.haversineDistance(a.lat, a.lng, b.lat, b.lng);
                if (segStraight < MIN_SEGMENT_SNAP_METERS) {
                    appendIfDistinct(result, new RoutePoint(a.lat, a.lng, a.alt, a.name));
                    appendIfDistinct(result, new RoutePoint(b.lat, b.lng, b.alt, b.name));
                    continue;
                }

                double[] gcjA = MapUtils.wgs2gcj(a.lng, a.lat);
                double[] gcjB = MapUtils.wgs2gcj(b.lng, b.lat);
                String origin = String.format(Locale.US, "%.6f,%.6f", gcjA[0], gcjA[1]);
                String dest = String.format(Locale.US, "%.6f,%.6f", gcjB[0], gcjB[1]);

                String url = isBike
                        ? "https://restapi.amap.com/v4/direction/bicycling?origin=" + origin + "&destination=" + dest + "&key=" + encodedKey
                        : "https://restapi.amap.com/v3/direction/walking?origin=" + origin + "&destination=" + dest + "&key=" + encodedKey;

                String body = executeGet(url, seq);
                List<RoutePoint> segPts = body != null ? parseAmapSegmentResponse(body, isBike, a.alt, b.alt) : null;
                if (segPts != null && segPts.size() >= 2) {
                    snappedSegments++;
                    for (RoutePoint pt : segPts) {
                        appendIfDistinct(result, pt);
                    }
                } else {
                    // 单段失败时局部保留该段直线，不丢弃其他已成功贴路的路段
                    appendIfDistinct(result, new RoutePoint(a.lat, a.lng, a.alt, a.name));
                    appendIfDistinct(result, new RoutePoint(b.lat, b.lng, b.alt, b.name));
                }
            }
            if (snappedSegments == 0 || result.size() < 2) {
                return null;
            }
            preserveEndpointNames(waypoints, result);
            return result;
        } catch (Exception e) {
            return null;
        }
    }

    private List<RoutePoint> planWithOsrmUrl(String url, List<RoutePoint> waypoints, int seq) {
        try {
            String body = executeGet(url, seq);
            if (body == null) return null;
            List<RoutePoint> out = parseOsrmResponse(body, waypoints);
            if (out != null && out.size() >= 2) {
                preserveEndpointNames(waypoints, out);
                return out;
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private String executeGet(String url, int seq) throws IOException {
        if (isCancelled(seq)) return null;
        Request req = new Request.Builder()
                .url(url)
                .header("User-Agent", "LumiLoc/" + BuildConfig.VERSION_NAME)
                .get()
                .build();
        Call call = mClient.newCall(req);
        mActiveCall = call;
        try (Response resp = call.execute()) {
            if (!resp.isSuccessful() || resp.body() == null) return null;
            return resp.body().string();
        } finally {
            if (mActiveCall == call) {
                mActiveCall = null;
            }
        }
    }

    static String buildOsmModeUrl(List<RoutePoint> waypoints, boolean isBike) {
        String service = isBike ? "routed-bike" : "routed-foot";
        String profile = isBike ? "bike" : "foot";
        return "https://routing.openstreetmap.de/" + service + "/route/v1/" + profile + "/"
                + formatOsrmCoords(waypoints)
                + "?overview=full&geometries=geojson&continue_straight=false&steps=false";
    }

    static String buildOsrmFallbackUrl(List<RoutePoint> waypoints) {
        return "https://router.project-osrm.org/route/v1/driving/"
                + formatOsrmCoords(waypoints)
                + "?overview=full&geometries=geojson&continue_straight=false&steps=false";
    }

    private static String formatOsrmCoords(List<RoutePoint> waypoints) {
        StringBuilder coords = new StringBuilder();
        for (int i = 0; i < waypoints.size(); i++) {
            if (i > 0) coords.append(';');
            RoutePoint p = waypoints.get(i);
            coords.append(String.format(Locale.US, "%.6f,%.6f", p.lng, p.lat));
        }
        return coords.toString();
    }

    static List<RoutePoint> parseAmapSegmentResponse(String json, boolean isBike, double startAlt, double endAlt) {
        try {
            JSONObject root = new JSONObject(json);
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

            List<RoutePoint> rawSeg = new ArrayList<>();
            for (int s = 0; s < steps.length(); s++) {
                String polyline = steps.getJSONObject(s).optString("polyline", "");
                if (polyline.isEmpty()) continue;
                for (String pair : polyline.split(";")) {
                    String[] xy = pair.split(",");
                    if (xy.length == 2) {
                        double gcjLng = Double.parseDouble(xy[0].trim());
                        double gcjLat = Double.parseDouble(xy[1].trim());
                        double[] wgs = MapUtils.gcj02towgs84(gcjLng, gcjLat);
                        appendIfDistinct(rawSeg, new RoutePoint(wgs[1], wgs[0], startAlt, ""));
                    }
                }
            }
            if (rawSeg.size() < 2) return null;
            interpolateAltitudes(rawSeg, startAlt, endAlt);
            return rawSeg;
        } catch (Exception e) {
            return null;
        }
    }

    static List<RoutePoint> parseOsrmResponse(String json, List<RoutePoint> waypoints) {
        try {
            JSONObject root = new JSONObject(json);
            if (!"Ok".equalsIgnoreCase(root.optString("code"))) return null;
            JSONArray routes = root.optJSONArray("routes");
            if (routes == null || routes.length() == 0) return null;
            JSONObject geom = routes.getJSONObject(0).optJSONObject("geometry");
            JSONArray arr = geom != null ? geom.optJSONArray("coordinates") : null;
            if (arr == null || arr.length() < 2) return null;

            double startAlt = waypoints.get(0).alt;
            double endAlt = waypoints.get(waypoints.size() - 1).alt;
            List<RoutePoint> out = new ArrayList<>(arr.length());
            for (int i = 0; i < arr.length(); i++) {
                JSONArray pt = arr.getJSONArray(i);
                appendIfDistinct(out, new RoutePoint(pt.getDouble(1), pt.getDouble(0), startAlt, ""));
            }
            if (out.size() < 2) return null;
            interpolateAltitudes(out, startAlt, endAlt);
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 当输入轨迹点过多（如已导入的密集 GPX）时，先通过 Douglas-Peucker 抽稀到不超过 maxPoints 个关键拐点，
     * 防止路网规划接口 URL 过长或触发限流。
     */
    static List<RoutePoint> simplifyWaypoints(List<RoutePoint> points, int maxPoints) {
        if (points == null || points.size() <= maxPoints || maxPoints < 2) {
            return points != null ? points : new ArrayList<>();
        }
        double totalDist = RouteUtils.calculateTotalDistance(points);
        double tolerance = Math.max(5.0, totalDist / 200.0);
        List<RoutePoint> simplified = points;
        for (int iter = 0; iter < 12; iter++) {
            simplified = douglasPeucker(points, tolerance);
            if (simplified.size() <= maxPoints) {
                return simplified;
            }
            tolerance *= 1.65;
        }
        // 兜底均匀采样，确保始终保留首尾节点且不超过 maxPoints
        List<RoutePoint> sampled = new ArrayList<>(maxPoints);
        int n = simplified.size();
        for (int i = 0; i < maxPoints - 1; i++) {
            int idx = (int) Math.round(i * (n - 1.0) / (maxPoints - 1.0));
            sampled.add(simplified.get(idx));
        }
        sampled.add(simplified.get(n - 1));
        return sampled;
    }

    private static List<RoutePoint> douglasPeucker(List<RoutePoint> pts, double toleranceMeters) {
        int n = pts.size();
        if (n <= 2) return new ArrayList<>(pts);
        boolean[] keep = new boolean[n];
        keep[0] = true;
        keep[n - 1] = true;
        dpRecurse(pts, 0, n - 1, toleranceMeters, keep);
        List<RoutePoint> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (keep[i]) out.add(pts.get(i));
        }
        return out;
    }

    private static void dpRecurse(List<RoutePoint> pts, int start, int end, double tolMeters, boolean[] keep) {
        if (end <= start + 1) return;
        double maxDist = -1.0;
        int maxIdx = -1;
        RoutePoint a = pts.get(start);
        RoutePoint b = pts.get(end);
        for (int i = start + 1; i < end; i++) {
            double d = pointToSegmentDistanceMeters(pts.get(i), a, b);
            if (d > maxDist) {
                maxDist = d;
                maxIdx = i;
            }
        }
        if (maxDist > tolMeters && maxIdx > start && maxIdx < end) {
            keep[maxIdx] = true;
            dpRecurse(pts, start, maxIdx, tolMeters, keep);
            dpRecurse(pts, maxIdx, end, tolMeters, keep);
        }
    }

    private static double pointToSegmentDistanceMeters(RoutePoint p, RoutePoint a, RoutePoint b) {
        double cosLat = Math.cos(Math.toRadians((a.lat + b.lat) * 0.5));
        double ax = a.lng * 111320.0 * cosLat;
        double ay = a.lat * 110574.0;
        double bx = b.lng * 111320.0 * cosLat;
        double by = b.lat * 110574.0;
        double px = p.lng * 111320.0 * cosLat;
        double py = p.lat * 110574.0;

        double dx = bx - ax;
        double dy = by - ay;
        double lenSq = dx * dx + dy * dy;
        if (lenSq < 1e-6) {
            return Math.hypot(px - ax, py - ay);
        }
        double t = Math.max(0.0, Math.min(1.0, ((px - ax) * dx + (py - ay) * dy) / lenSq));
        double projX = ax + t * dx;
        double projY = ay + t * dy;
        return Math.hypot(px - projX, py - projY);
    }

    static void interpolateAltitudes(List<RoutePoint> pts, double startAlt, double endAlt) {
        if (pts == null || pts.isEmpty()) return;
        if (pts.size() == 1 || Math.abs(endAlt - startAlt) < 1e-6) {
            for (RoutePoint p : pts) p.alt = startAlt;
            return;
        }
        double total = RouteUtils.calculateTotalDistance(pts);
        if (total < 1e-3) {
            for (RoutePoint p : pts) p.alt = startAlt;
            return;
        }
        double acc = 0.0;
        pts.get(0).alt = startAlt;
        for (int i = 1; i < pts.size(); i++) {
            RoutePoint prev = pts.get(i - 1);
            RoutePoint cur = pts.get(i);
            acc += RouteUtils.haversineDistance(prev.lat, prev.lng, cur.lat, cur.lng);
            double ratio = Math.min(1.0, Math.max(0.0, acc / total));
            cur.alt = startAlt + (endAlt - startAlt) * ratio;
        }
    }

    private static boolean allPointsInChina(List<RoutePoint> pts) {
        for (RoutePoint p : pts) {
            if (MapUtils.outOfChina(p.lng, p.lat)) {
                return false;
            }
        }
        return true;
    }

    private static void preserveEndpointNames(List<RoutePoint> waypoints, List<RoutePoint> out) {
        if (!waypoints.isEmpty() && !out.isEmpty()) {
            out.get(0).name = waypoints.get(0).name;
            out.get(out.size() - 1).name = waypoints.get(waypoints.size() - 1).name;
        }
    }

    private static List<RoutePoint> copyPoints(List<RoutePoint> src) {
        List<RoutePoint> copy = new ArrayList<>(src.size());
        for (RoutePoint p : src) {
            copy.add(new RoutePoint(p.lat, p.lng, p.alt, p.name));
        }
        return copy;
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
