package com.zcshou.gogogo;

import android.app.Application;
import android.content.SharedPreferences;
import android.database.sqlite.SQLiteDatabase;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.preference.PreferenceManager;

import com.elvishew.xlog.LogConfiguration;
import com.elvishew.xlog.LogLevel;
import com.elvishew.xlog.XLog;
import com.elvishew.xlog.printer.ConsolePrinter;
import com.elvishew.xlog.printer.Printer;
import com.elvishew.xlog.printer.file.FilePrinter;
import com.elvishew.xlog.printer.file.backup.FileSizeBackupStrategy2;
import com.elvishew.xlog.printer.file.clean.FileLastModifiedCleanStrategy;
import com.elvishew.xlog.printer.file.naming.ChangelessFileNameGenerator;
import com.zcshou.database.DataBaseHistoryLocation;
import com.zcshou.utils.AppExecutors;
import com.zcshou.utils.StorageUtils;

import org.osmdroid.config.Configuration;
import org.osmdroid.config.IConfigurationProvider;

import java.io.File;

public class GoApplication extends Application {
    public static final String APP_NAME = "LumiLoc";
    public static final String LOG_FILE_NAME = APP_NAME + ".log";
    private static final long MAX_LOG_AGE_MS = 1000L * 60 * 60 * 24; // 1 day
    private static final long MAX_LOG_FILE_BYTES = 512L * 1024L;     // 512 KB

    @Override
    public void onCreate() {
        super.onCreate();

        SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(this);
        boolean nightMode = sp.getBoolean("setting_night_mode", false);
        AppCompatDelegate.setDefaultNightMode(
                nightMode ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);

        initXlog(sp.getBoolean("setting_log_off", false));
        initOsmdroidStorage(sp);
        pruneExpiredHistoryAsync(sp);
    }

    private void initOsmdroidStorage(SharedPreferences sp) {
        IConfigurationProvider osmCfg = Configuration.getInstance();
        osmCfg.load(this, sp);
        osmCfg.setUserAgentValue("LumiLoc/" + BuildConfig.VERSION_NAME);

        // 将地图瓦片缓存迁移至系统 cacheDir（计入“缓存”而非“用户数据”），并严格限制最大体积 20MB
        File osmBase = StorageUtils.getOsmBaseDir(this);
        File osmTiles = StorageUtils.getOsmTileCacheDir(this);
        if (!osmTiles.exists()) {
            //noinspection ResultOfMethodCallIgnored
            osmTiles.mkdirs();
        }
        osmCfg.setOsmdroidBasePath(osmBase);
        osmCfg.setOsmdroidTileCache(osmTiles);
        osmCfg.setTileFileSystemCacheMaxBytes(StorageUtils.OSM_CACHE_MAX_BYTES);
        osmCfg.setTileFileSystemCacheTrimBytes(StorageUtils.OSM_CACHE_TRIM_BYTES);
        osmCfg.setExpirationOverrideDuration(StorageUtils.OSM_TILE_EXPIRATION_MS);

        // 后台自动清除旧版误存入 externalFilesDir("osmdroid") 的大体积瓦片缓存
        StorageUtils.cleanupLegacyExternalTileCacheAsync(this);
    }

    private void pruneExpiredHistoryAsync(SharedPreferences sp) {
        int days = 7;
        try {
            days = Math.max(1, Integer.parseInt(sp.getString("setting_history_expiration", "7").trim()));
        } catch (Exception ignored) {}
        final long cutoffSec = (System.currentTimeMillis() / 1000L) - (days * 86400L);
        AppExecutors.diskIO(() -> {
            DataBaseHistoryLocation dbHelper = null;
            try {
                dbHelper = new DataBaseHistoryLocation(getApplicationContext());
                SQLiteDatabase db = dbHelper.getWritableDatabase();
                // 仅清理超过有效期且未被收藏/置顶的普通历史记录
                db.delete(
                        DataBaseHistoryLocation.TABLE_NAME,
                        DataBaseHistoryLocation.DB_COLUMN_TIMESTAMP + " < ? AND "
                                + DataBaseHistoryLocation.DB_COLUMN_FAVORITE + " = 0 AND "
                                + DataBaseHistoryLocation.DB_COLUMN_PINNED + " = 0",
                        new String[]{String.valueOf(cutoffSec)}
                );
            } catch (Exception ignored) {
            } finally {
                if (dbHelper != null) dbHelper.close();
            }
        });
    }

    private void initXlog(boolean logOff) {
        int level = logOff ? LogLevel.NONE : (BuildConfig.DEBUG ? LogLevel.INFO : LogLevel.WARN);
        LogConfiguration config = new LogConfiguration.Builder()
                .logLevel(level)
                .tag(APP_NAME)
                .build();

        if (logOff) {
            XLog.init(config);
            File logPath = StorageUtils.getLogDir(this);
            if (logPath != null && logPath.exists()) {
                AppExecutors.diskIO(() -> StorageUtils.clearDirContents(logPath));
            }
            return;
        }

        File logPath = StorageUtils.getLogDir(this);
        if (logPath != null) {
            Printer filePrinter = new FilePrinter
                    .Builder(logPath.getPath())
                    .fileNameGenerator(new ChangelessFileNameGenerator(LOG_FILE_NAME))
                    .backupStrategy(new FileSizeBackupStrategy2(MAX_LOG_FILE_BYTES, 1))
                    .cleanStrategy(new FileLastModifiedCleanStrategy(MAX_LOG_AGE_MS))
                    .build();
            if (BuildConfig.DEBUG) {
                XLog.init(config, new ConsolePrinter(), filePrinter);
            } else {
                XLog.init(config, filePrinter);
            }
        } else {
            XLog.init(config, new ConsolePrinter());
        }
    }
}
