package com.zcshou.network;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;

import com.zcshou.gogogo.BuildConfig;
import com.zcshou.utils.AppExecutors;
import com.zcshou.utils.GoUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * GitHub Release 更新检查器（指向 Guhong-fks/virtual-positioning）
 */
public final class AppUpdateChecker {
    public static final String REPO_OWNER = "Guhong-fks";
    public static final String REPO_NAME = "virtual-positioning";
    public static final String LATEST_RELEASE_API =
            "https://api.github.com/repos/" + REPO_OWNER + "/" + REPO_NAME + "/releases/latest";
    public static final String RELEASES_PAGE_URL =
            "https://github.com/" + REPO_OWNER + "/" + REPO_NAME + "/releases";

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build();

    private AppUpdateChecker() {}

    /**
     * 比较语义化版本号：返回 >0 表示 latest 更新，0 表示相同，<0 表示 current 更高
     */
    public static int compareVersions(String latest, String current) {
        int[] a = parseVersionParts(latest);
        int[] b = parseVersionParts(current);
        int len = Math.max(a.length, b.length);
        for (int i = 0; i < len; i++) {
            int va = i < a.length ? a[i] : 0;
            int vb = i < b.length ? b[i] : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    private static int[] parseVersionParts(String raw) {
        if (raw == null) return new int[]{0};
        String cleaned = raw.trim();
        if (cleaned.startsWith("v") || cleaned.startsWith("V")) {
            cleaned = cleaned.substring(1);
        }
        int dash = cleaned.indexOf('-');
        if (dash >= 0) cleaned = cleaned.substring(0, dash);
        String[] parts = cleaned.split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = Integer.parseInt(parts[i].replaceAll("[^0-9]", ""));
            } catch (NumberFormatException ignored) {
                out[i] = 0;
            }
        }
        return out;
    }

    public static void checkForUpdate(Context context, boolean userTriggered) {
        if (userTriggered) {
            GoUtils.DisplayToast(context, "正在检查 GitHub 最新版本...");
        }
        Request req = new Request.Builder()
                .url(LATEST_RELEASE_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "LumiLoc/" + BuildConfig.VERSION_NAME)
                .get()
                .build();

        CLIENT.newCall(req).enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                if (userTriggered) {
                    AppExecutors.mainThread(() ->
                            GoUtils.DisplayToast(context, "检查更新失败，请检查网络连接"));
                }
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                int code = response.code();
                String body = response.body() != null ? response.body().string() : "";

                if (code == 404 || code == 401 || code == 403) {
                    // 私有仓库匿名 API 返回 404，引导在已登录浏览器中打开 Releases 页面
                    if (userTriggered) {
                        AppExecutors.mainThread(() -> new AlertDialog.Builder(context)
                                .setTitle("检查更新 (v" + BuildConfig.VERSION_NAME + ")")
                                .setMessage("仓库当前为私有或受访问限制，无法匿名读取版本信息。可直接前往 GitHub Releases 页面查看并下载最新版本。")
                                .setPositiveButton("打开 Releases 页面", (d, w) -> openUrl(context, RELEASES_PAGE_URL))
                                .setNegativeButton("取消", null)
                                .show());
                    }
                    return;
                }

                if (!response.isSuccessful()) {
                    if (userTriggered) {
                        AppExecutors.mainThread(() -> GoUtils.DisplayToast(context, "检查更新失败 (HTTP " + code + ")"));
                    }
                    return;
                }

                try {
                    JSONObject root = new JSONObject(body);
                    String tagName = root.optString("tag_name", "").trim();
                    String htmlUrl = root.optString("html_url", RELEASES_PAGE_URL);
                    String releaseNotes = root.optString("body", "").trim();
                    String apkDownloadUrl = htmlUrl;

                    JSONArray assets = root.optJSONArray("assets");
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject a = assets.getJSONObject(i);
                            String name = a.optString("name", "");
                            if (name.endsWith("_release.apk")) {
                                apkDownloadUrl = a.optString("browser_download_url", htmlUrl);
                                break;
                            }
                        }
                    }

                    final String finalDownloadUrl = apkDownloadUrl;
                    if (compareVersions(tagName, BuildConfig.VERSION_NAME) > 0) {
                        String msg = "发现新版本：" + tagName + "（当前 v" + BuildConfig.VERSION_NAME + "）"
                                + (releaseNotes.isEmpty() ? "" : "\n\n更新说明：\n" + releaseNotes);
                        AppExecutors.mainThread(() -> new AlertDialog.Builder(context)
                                .setTitle("发现新版本")
                                .setMessage(msg)
                                .setPositiveButton("下载新版 APK", (d, w) -> openUrl(context, finalDownloadUrl))
                                .setNeutralButton("查看 Release 页", (d, w) -> openUrl(context, htmlUrl))
                                .setNegativeButton("稍后", null)
                                .show());
                    } else if (userTriggered) {
                        AppExecutors.mainThread(() ->
                                GoUtils.DisplayToast(context, "当前已是最新版本 (v" + BuildConfig.VERSION_NAME + ")"));
                    }
                } catch (Exception e) {
                    if (userTriggered) {
                        AppExecutors.mainThread(() -> GoUtils.DisplayToast(context, "解析更新信息失败"));
                    }
                }
            }
        });
    }

    private static void openUrl(Context context, String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            context.startActivity(intent);
        } catch (Exception e) {
            GoUtils.DisplayToast(context, "无法打开浏览器");
        }
    }
}
