package com.zcshou.gogogo;

import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.preference.EditTextPreference;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.SwitchPreferenceCompat;

import com.elvishew.xlog.XLog;
import com.zcshou.network.AppUpdateChecker;
import com.zcshou.utils.AppExecutors;
import com.zcshou.utils.GoUtils;
import com.zcshou.utils.StorageUtils;

import java.io.File;
import java.util.Objects;

public class FragmentSettings extends PreferenceFragmentCompat {

    private void setupDecimalPref(String key, String unitSuffix) {
        EditTextPreference preference = findPreference(key);
        if (preference != null) {
            preference.setSummaryProvider((Preference.SummaryProvider<EditTextPreference>) pref -> {
                String text = pref.getText();
                if (text == null || text.trim().isEmpty()) return "--";
                return text.trim() + (unitSuffix != null ? " " + unitSuffix : "");
            });
            preference.setOnBindEditTextListener(editText -> {
                editText.setInputType(InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_CLASS_NUMBER);
                editText.setSelection(editText.length());
            });
            preference.setOnPreferenceChangeListener((pref, newValue) -> {
                String val = newValue.toString().trim();
                if (val.isEmpty()) {
                    GoUtils.DisplayToast(this.getContext(), getResources().getString(R.string.app_error_input_null));
                    return false;
                }
                try {
                    Double.parseDouble(val);
                    return true;
                } catch (NumberFormatException e) {
                    GoUtils.DisplayToast(this.getContext(), getResources().getString(R.string.app_error_input));
                    return false;
                }
            });
        }
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        addPreferencesFromResource(R.xml.preferences_main);

        ListPreference pfJoystick = findPreference("setting_joystick_type");
        if (pfJoystick != null) {
            pfJoystick.setSummaryProvider((Preference.SummaryProvider<ListPreference>) preference -> Objects.requireNonNull(preference.getEntry()));
            pfJoystick.setOnPreferenceChangeListener((preference, newValue) -> !newValue.toString().trim().isEmpty());
        }

        ListPreference pfJoystickSize = findPreference("setting_joystick_size");
        if (pfJoystickSize != null) {
            pfJoystickSize.setSummaryProvider((Preference.SummaryProvider<ListPreference>) preference -> Objects.requireNonNull(preference.getEntry()));
            pfJoystickSize.setOnPreferenceChangeListener((preference, newValue) -> !newValue.toString().trim().isEmpty());
        }

        setupDecimalPref("setting_accuracy", "米");
        setupDecimalPref("setting_altitude", "米");
        setupDecimalPref("setting_bearing", "°");
        setupDecimalPref("setting_update_interval", "毫秒");

        setupDecimalPref("setting_walk", "米/秒");
        setupDecimalPref("setting_run", "米/秒");
        setupDecimalPref("setting_bike", "米/秒");

        setupDecimalPref("setting_lat_max_offset", "米");
        setupDecimalPref("setting_lon_max_offset", "米");
        setupDecimalPref("setting_alt_random_offset", "米");
        setupDecimalPref("setting_speed_jitter", "%");

        setupDecimalPref("setting_satellites", "颗");
        setupDecimalPref("setting_mean_cn0", "dB-Hz");
        setupDecimalPref("setting_max_cn0", "dB-Hz");
        setupDecimalPref("setting_cn0_jitter", "dB-Hz");
        setupDecimalPref("setting_vertical_accuracy", "米");
        setupDecimalPref("setting_speed_accuracy", "米/秒");
        setupDecimalPref("setting_bearing_accuracy", "°");
        setupDecimalPref("setting_history_expiration", "天");

        ListPreference pfSignalPreset = findPreference("setting_gps_signal_preset");
        if (pfSignalPreset != null) {
            pfSignalPreset.setSummaryProvider((Preference.SummaryProvider<ListPreference>) preference ->
                    preference.getEntry() != null ? preference.getEntry() : "标准信号");
            pfSignalPreset.setOnPreferenceChangeListener((preference, newValue) -> {
                String preset = newValue.toString();
                applySignalPreset(preset);
                return true;
            });
        }

        EditTextPreference pfAmapKey = findPreference("setting_amap_web_key");
        if (pfAmapKey != null) {
            pfAmapKey.setSummaryProvider((Preference.SummaryProvider<EditTextPreference>) pref -> {
                String k = pref.getText();
                if (k == null || k.trim().isEmpty()) {
                    return "未配置（使用免费 Nominatim 搜索与 OSRM 路网）";
                }
                String trimmed = k.trim();
                if (trimmed.length() <= 8) return "已配置 (****)";
                return "已配置 (" + trimmed.substring(0, 4) + "****" + trimmed.substring(trimmed.length() - 4) + ")";
            });
        }

        SwitchPreferenceCompat pNightMode = findPreference("setting_night_mode");
        if (pNightMode != null) {
            pNightMode.setOnPreferenceChangeListener((preference, newValue) -> {
                boolean enabled = Boolean.parseBoolean(newValue.toString());
                AppCompatDelegate.setDefaultNightMode(
                        enabled ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
                return true;
            });
        }

        SwitchPreferenceCompat pLog = findPreference("setting_log_off");
        if (pLog != null) {
            pLog.setOnPreferenceChangeListener((preference, newValue) -> {
                boolean logOff = Boolean.parseBoolean(newValue.toString());
                if (logOff && getContext() != null) {
                    File logDir = StorageUtils.getLogDir(getContext());
                    AppExecutors.diskIO(() -> {
                        StorageUtils.clearDirContents(logDir);
                        AppExecutors.mainThread(this::refreshCacheSummary);
                    });
                } else {
                    XLog.i("setting_log_off=false");
                }
                return true;
            });
        }

        Preference pClearCache = findPreference("setting_clear_cache");
        if (pClearCache != null) {
            pClearCache.setOnPreferenceClickListener(preference -> {
                if (getContext() == null) return false;
                final android.content.Context appCtx = getContext().getApplicationContext();
                pClearCache.setSummary("正在清理...");
                AppExecutors.diskIO(() -> {
                    long freed = StorageUtils.clearMapAndLogCaches(appCtx);
                    AppExecutors.mainThread(() -> {
                        refreshCacheSummary();
                        if (getContext() != null) {
                            GoUtils.DisplayToast(getContext(),
                                    "已清理缓存（释放 " + StorageUtils.formatBytes(freed) + "），路线与收藏不受影响");
                        }
                    });
                });
                return true;
            });
        }
        refreshCacheSummary();

        Preference pDev = findPreference("setting_open_dev");
        if (pDev != null) {
            pDev.setOnPreferenceClickListener(preference -> {
                if (getContext() == null) return false;
                if (!GoUtils.isDeveloperOptionsEnabled(getContext())) {
                    GoUtils.DisplayToast(getContext(), getString(R.string.app_error_dev));
                } else {
                    try {
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
                    } catch (Exception e) {
                        GoUtils.DisplayToast(getContext(), getString(R.string.app_error_dev));
                    }
                }
                return true;
            });
        }

        String verName = GoUtils.getVersionName(FragmentSettings.this.getContext());
        Preference pfVersion = findPreference("setting_version");
        if (pfVersion != null) {
            pfVersion.setSummary(verName);
        }

        Preference pfUpdate = findPreference("setting_check_update");
        if (pfUpdate != null) {
            pfUpdate.setOnPreferenceClickListener(preference -> {
                if (getContext() != null) {
                    AppUpdateChecker.checkForUpdate(getContext(), true);
                }
                return true;
            });
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshCacheSummary();
    }

    private void applySignalPreset(String preset) {
        String acc;
        String sats;
        String meanCn0;
        String maxCn0;
        switch (preset) {
            case "strong":
                acc = "3.0";
                sats = "16";
                meanCn0 = "38.0";
                maxCn0 = "46.0";
                break;
            case "normal":
                acc = "5.0";
                sats = "12";
                meanCn0 = "34.0";
                maxCn0 = "43.0";
                break;
            case "medium":
                acc = "15.0";
                sats = "7";
                meanCn0 = "24.0";
                maxCn0 = "32.0";
                break;
            case "weak":
                acc = "35.0";
                sats = "4";
                meanCn0 = "16.0";
                maxCn0 = "23.0";
                break;
            default:
                return;
        }
        setEditTextPrefValue("setting_accuracy", acc);
        setEditTextPrefValue("setting_satellites", sats);
        setEditTextPrefValue("setting_mean_cn0", meanCn0);
        setEditTextPrefValue("setting_max_cn0", maxCn0);
        if (getContext() != null) {
            GoUtils.DisplayToast(getContext(),
                    "已应用信号预设（精度 " + acc + "m · " + sats + " 颗星 · " + meanCn0 + " dB-Hz）");
        }
    }

    private void setEditTextPrefValue(String key, String value) {
        EditTextPreference pref = findPreference(key);
        if (pref != null) {
            pref.setText(value);
        }
    }

    private void refreshCacheSummary() {
        Preference pClearCache = findPreference("setting_clear_cache");
        if (pClearCache == null || getContext() == null) return;
        final android.content.Context appCtx = getContext().getApplicationContext();
        AppExecutors.diskIO(() -> {
            long bytes = StorageUtils.calculateClearableCacheBytes(appCtx);
            String label = "当前占用 " + StorageUtils.formatBytes(bytes) + "（自动上限 20 MB，不影响路线与收藏）";
            AppExecutors.mainThread(() -> {
                if (isAdded()) {
                    pClearCache.setSummary(label);
                }
            });
        });
    }
}
