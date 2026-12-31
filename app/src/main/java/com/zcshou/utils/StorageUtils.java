package com.zcshou.utils;

import android.content.Context;

import java.io.File;
import java.util.Locale;

/**
 * 应用存储与缓存瘦身工具：
 * - 将 osmdroid 地图瓦片缓存统一托管在 app cacheDir（归属系统“缓存”而非“用户数据”）
 * - 自动清理旧版本遗留在 externalFilesDir("osmdroid") 中的大体积瓦片数据库
 * - 提供准确的缓存体积统计与一键清理（绝不删除用户保存的路线、收藏与设置）
 */
public final class StorageUtils {
    public static final long OSM_CACHE_MAX_BYTES = 20L * 1024L * 1024L;   // 上限 20 MB
    public static final long OSM_CACHE_TRIM_BYTES = 12L * 1024L * 1024L;  // 超限时裁剪至 12 MB
    public static final long OSM_TILE_EXPIRATION_MS = 3L * 24L * 60L * 60L * 1000L; // 3 天

    private StorageUtils() {}

    public static File getOsmBaseDir(Context context) {
        return new File(context.getCacheDir(), "osmdroid");
    }

    public static File getOsmTileCacheDir(Context context) {
        return new File(getOsmBaseDir(context), "tiles");
    }

    public static File getLegacyExternalOsmDir(Context context) {
        return context.getExternalFilesDir("osmdroid");
    }

    public static File getLogDir(Context context) {
        return context.getExternalFilesDir("Logs");
    }

    /**
     * 清理旧版（<= v2.2.3）误放在 files/osmdroid（算作用户数据）的地图瓦片缓存
     */
    public static void cleanupLegacyExternalTileCacheAsync(Context context) {
        final File legacyDir = getLegacyExternalOsmDir(context);
        if (legacyDir != null && legacyDir.exists()) {
            AppExecutors.diskIO(() -> deleteRecursively(legacyDir));
        }
    }

    /**
     * 计算当前可清理缓存总大小（地图瓦片缓存 + 外部缓存 + 日志文件）
     */
    public static long calculateClearableCacheBytes(Context context) {
        long total = 0L;
        total += getDirSizeBytes(context.getCacheDir());
        File extCache = context.getExternalCacheDir();
        if (extCache != null) {
            total += getDirSizeBytes(extCache);
        }
        File legacyOsm = getLegacyExternalOsmDir(context);
        if (legacyOsm != null) {
            total += getDirSizeBytes(legacyOsm);
        }
        File logDir = getLogDir(context);
        if (logDir != null) {
            total += getDirSizeBytes(logDir);
        }
        return total;
    }

    /**
     * 清空所有地图瓦片缓存与日志（保留所有数据库：路线、收藏、历史与偏好设置）
     */
    public static long clearMapAndLogCaches(Context context) {
        long before = calculateClearableCacheBytes(context);
        clearDirContents(context.getCacheDir());
        File extCache = context.getExternalCacheDir();
        if (extCache != null) {
            clearDirContents(extCache);
        }
        File legacyOsm = getLegacyExternalOsmDir(context);
        if (legacyOsm != null) {
            deleteRecursively(legacyOsm);
        }
        File logDir = getLogDir(context);
        if (logDir != null) {
            clearDirContents(logDir);
        }
        // 重新建好 osmdroid 瓦片目录供后续使用
        File tileDir = getOsmTileCacheDir(context);
        if (!tileDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            tileDir.mkdirs();
        }
        return before;
    }

    public static long getDirSizeBytes(File target) {
        if (target == null || !target.exists()) return 0L;
        if (target.isFile()) return target.length();
        File[] children = target.listFiles();
        if (children == null) return 0L;
        long sum = 0L;
        for (File child : children) {
            sum += getDirSizeBytes(child);
        }
        return sum;
    }

    public static void clearDirContents(File dir) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            deleteRecursively(child);
        }
    }

    public static boolean deleteRecursively(File target) {
        if (target == null || !target.exists()) return true;
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        return target.delete();
    }

    public static String formatBytes(long bytes) {
        if (bytes <= 0L) return "0 KB";
        if (bytes < 1024L * 1024L) {
            double kb = bytes / 1024.0;
            return String.format(Locale.US, "%.1f KB", kb);
        }
        double mb = bytes / (1024.0 * 1024.0);
        return String.format(Locale.US, "%.2f MB", mb);
    }
}
