package com.zcshou.network;

import androidx.annotation.NonNull;

import com.zcshou.gogogo.BuildConfig;
import com.zcshou.utils.AppExecutors;
import com.zcshou.utils.MapUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 双轨地点搜索与逆地理编码服务：
 * - 配置高德 Web 服务 Key 时：使用高德 REST API（中文高精度，不绑定包名/SHA1），结果自动转 WGS84
 * - 未配置 Key 时：自动降级为免费 Nominatim OpenStreetMap 接口
 */
public class LocationSearchService {
    public static class PoiItem {
        public final String name;
        public final String address;
        public final double wgsLat;
        public final double wgsLng;

        public PoiItem(String name, String address, double wgsLat, double wgsLng) {
            this.name = name;
            this.address = address;
            this.wgsLat = wgsLat;
            this.wgsLng = wgsLng;
        }
    }

    public interface SearchCallback {
        void onResults(List<PoiItem> items);
        void onError(String message);
    }

    public interface ReverseGeocodeCallback {
        void onAddressResolved(String addressName);
    }

    private final OkHttpClient mClient;
    private Call mActiveSearchCall;
    private Call mActiveRegeoCall;

    public LocationSearchService() {
        mClient = new OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .build();
    }

    public void cancelAll() {
        if (mActiveSearchCall != null) {
            mActiveSearchCall.cancel();
            mActiveSearchCall = null;
        }
        if (mActiveRegeoCall != null) {
            mActiveRegeoCall.cancel();
            mActiveRegeoCall = null;
        }
    }

    public void search(String query, String amapWebKey, SearchCallback callback) {
        if (mActiveSearchCall != null) {
            mActiveSearchCall.cancel();
        }
        String key = amapWebKey != null ? amapWebKey.trim() : "";
        if (!key.isEmpty()) {
            searchAmap(query, key, callback);
        } else {
            searchNominatim(query, callback);
        }
    }

    private void searchAmap(String query, String key, SearchCallback callback) {
        try {
            String url = "https://restapi.amap.com/v3/place/text?keywords="
                    + URLEncoder.encode(query, StandardCharsets.UTF_8.name())
                    + "&offset=10&page=1&extensions=base&key="
                    + URLEncoder.encode(key, StandardCharsets.UTF_8.name());
            Request req = new Request.Builder().url(url).get().build();
            mActiveSearchCall = mClient.newCall(req);
            mActiveSearchCall.enqueue(new Callback() {
                @Override
                public void onFailure(@NonNull Call call, @NonNull IOException e) {
                    if (call.isCanceled()) return;
                    AppExecutors.mainThread(() -> callback.onError("高德搜索请求失败"));
                }

                @Override
                public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                    if (call.isCanceled()) return;
                    String body = response.body() != null ? response.body().string() : "{}";
                    List<PoiItem> results = new ArrayList<>();
                    try {
                        JSONObject root = new JSONObject(body);
                        if ("1".equals(root.optString("status"))) {
                            JSONArray pois = root.optJSONArray("pois");
                            if (pois != null) {
                                for (int i = 0; i < pois.length(); i++) {
                                    JSONObject p = pois.getJSONObject(i);
                                    String loc = p.optString("location", "");
                                    String[] parts = loc.split(",");
                                    if (parts.length == 2) {
                                        double gcjLng = Double.parseDouble(parts[0]);
                                        double gcjLat = Double.parseDouble(parts[1]);
                                        double[] wgs = MapUtils.gcj02towgs84(gcjLng, gcjLat);
                                        String name = p.optString("name", "");
                                        String addr = p.optString("pname", "")
                                                + p.optString("cityname", "")
                                                + p.optString("adname", "")
                                                + " " + p.optString("address", "");
                                        results.add(new PoiItem(name, addr.trim(), wgs[1], wgs[0]));
                                    }
                                }
                            }
                        } else {
                            // Key 无效或超限时自动降级为 Nominatim
                            searchNominatim(query, callback);
                            return;
                        }
                    } catch (Exception ignored) {}
                    AppExecutors.mainThread(() -> callback.onResults(results));
                }
            });
        } catch (Exception e) {
            AppExecutors.mainThread(() -> callback.onError("搜索参数编码错误"));
        }
    }

    private void searchNominatim(String query, SearchCallback callback) {
        try {
            String url = "https://nominatim.openstreetmap.org/search?format=json&limit=8&accept-language=zh-CN&q="
                    + URLEncoder.encode(query, StandardCharsets.UTF_8.name());
            Request req = new Request.Builder()
                    .url(url)
                    .header("User-Agent", "LumiLoc/" + BuildConfig.VERSION_NAME)
                    .get()
                    .build();
            mActiveSearchCall = mClient.newCall(req);
            mActiveSearchCall.enqueue(new Callback() {
                @Override
                public void onFailure(@NonNull Call call, @NonNull IOException e) {
                    if (call.isCanceled()) return;
                    AppExecutors.mainThread(() -> callback.onError("搜索失败，请检查网络"));
                }

                @Override
                public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                    if (call.isCanceled()) return;
                    String body = response.body() != null ? response.body().string() : "[]";
                    List<PoiItem> results = new ArrayList<>();
                    try {
                        JSONArray arr = new JSONArray(body);
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject obj = arr.getJSONObject(i);
                            String display = obj.optString("display_name", "");
                            String latStr = obj.optString("lat", "");
                            String lonStr = obj.optString("lon", "");
                            if (!latStr.isEmpty() && !lonStr.isEmpty()) {
                                double lat = Double.parseDouble(latStr);
                                double lng = Double.parseDouble(lonStr);
                                results.add(new PoiItem(display.split(",")[0].trim(), display, lat, lng));
                            }
                        }
                    } catch (Exception ignored) {}
                    AppExecutors.mainThread(() -> callback.onResults(results));
                }
            });
        } catch (Exception e) {
            AppExecutors.mainThread(() -> callback.onError("搜索失败"));
        }
    }

    /**
     * 逆地理编码：配置高德 Web Key 时自动将地图选点解析为真实中文地名
     */
    public void reverseGeocode(double wgsLat, double wgsLng, String amapWebKey, ReverseGeocodeCallback callback) {
        String key = amapWebKey != null ? amapWebKey.trim() : "";
        if (key.isEmpty()) return;
        if (mActiveRegeoCall != null) {
            mActiveRegeoCall.cancel();
        }
        try {
            double[] gcj = MapUtils.wgs2gcj(wgsLng, wgsLat);
            String loc = String.format(Locale.US, "%.6f,%.6f", gcj[0], gcj[1]);
            String url = "https://restapi.amap.com/v3/geocode/regeo?location=" + loc
                    + "&extensions=base&key=" + URLEncoder.encode(key, StandardCharsets.UTF_8.name());
            Request req = new Request.Builder().url(url).get().build();
            mActiveRegeoCall = mClient.newCall(req);
            mActiveRegeoCall.enqueue(new Callback() {
                @Override
                public void onFailure(@NonNull Call call, @NonNull IOException e) {}

                @Override
                public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                    if (call.isCanceled()) return;
                    String body = response.body() != null ? response.body().string() : "{}";
                    try {
                        JSONObject root = new JSONObject(body);
                        if ("1".equals(root.optString("status"))) {
                            JSONObject regeo = root.optJSONObject("regeocode");
                            if (regeo != null) {
                                String formatted = regeo.optString("formatted_address", "").trim();
                                if (!formatted.isEmpty()) {
                                    AppExecutors.mainThread(() -> callback.onAddressResolved(formatted));
                                }
                            }
                        }
                    } catch (Exception ignored) {}
                }
            });
        } catch (Exception ignored) {}
    }
}
