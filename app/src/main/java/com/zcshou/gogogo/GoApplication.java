package com.zcshou.gogogo;

import android.app.Application;
import android.content.SharedPreferences;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.preference.PreferenceManager;

import com.elvishew.xlog.LogConfiguration;
import com.elvishew.xlog.LogLevel;
import com.elvishew.xlog.XLog;
import com.elvishew.xlog.printer.ConsolePrinter;
import com.elvishew.xlog.printer.Printer;
import com.elvishew.xlog.printer.file.FilePrinter;
import com.elvishew.xlog.printer.file.backup.NeverBackupStrategy;
import com.elvishew.xlog.printer.file.clean.FileLastModifiedCleanStrategy;
import com.elvishew.xlog.printer.file.naming.ChangelessFileNameGenerator;

import org.osmdroid.config.Configuration;

import java.io.File;

public class GoApplication extends Application {
    public static final String APP_NAME = "LumiLoc";
    public static final String LOG_FILE_NAME = APP_NAME + ".log";
    private static final long MAX_TIME = 1000L * 60 * 60 * 24 * 3; // 3 days

    @Override
    public void onCreate() {
        super.onCreate();

        SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(this);
        boolean nightMode = sp.getBoolean("setting_night_mode", false);
        AppCompatDelegate.setDefaultNightMode(
                nightMode ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);

        initXlog(sp.getBoolean("setting_log_off", false));

        // 初始化免 Key 的 osmdroid 地图配置
        Configuration.getInstance().load(this, sp);
        Configuration.getInstance().setUserAgentValue("LumiLoc/" + BuildConfig.VERSION_NAME);
        File osmdroidBase = getExternalFilesDir("osmdroid");
        if (osmdroidBase != null) {
            Configuration.getInstance().setOsmdroidBasePath(osmdroidBase);
            Configuration.getInstance().setOsmdroidTileCache(new File(osmdroidBase, "tiles"));
        }
    }

    private void initXlog(boolean logOff) {
        LogConfiguration config = new LogConfiguration.Builder()
                .logLevel(logOff ? LogLevel.NONE : LogLevel.ALL)
                .tag(APP_NAME)
                .enableThreadInfo()
                .enableStackTrace(2)
                .enableBorder()
                .build();

        if (logOff) {
            XLog.init(config);
            return;
        }

        File logPath = getExternalFilesDir("Logs");
        if (logPath != null) {
            Printer consolePrinter = new ConsolePrinter();
            Printer filePrinter = new FilePrinter
                    .Builder(logPath.getPath())
                    .fileNameGenerator(new ChangelessFileNameGenerator(LOG_FILE_NAME))
                    .backupStrategy(new NeverBackupStrategy())
                    .cleanStrategy(new FileLastModifiedCleanStrategy(MAX_TIME))
                    .build();
            XLog.init(config, consolePrinter, filePrinter);
        } else {
            XLog.init(config, new ConsolePrinter());
        }
    }
}
