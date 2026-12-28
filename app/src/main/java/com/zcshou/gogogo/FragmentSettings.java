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
import com.zcshou.utils.GoUtils;

import java.util.Objects;

public class FragmentSettings extends PreferenceFragmentCompat {

    private void setupDecimalEditTextPreference(EditTextPreference preference) {
        if (preference != null) {
            preference.setSummaryProvider((Preference.SummaryProvider<EditTextPreference>) EditTextPreference::getText);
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

        String[] decimalKeys = new String[]{
                "setting_walk",
                "setting_run",
                "setting_bike",
                "setting_altitude",
                "setting_update_interval",
                "setting_accuracy",
                "setting_vertical_accuracy",
                "setting_speed_accuracy",
                "setting_bearing_accuracy",
                "setting_satellites",
                "setting_bearing",
                "setting_lat_max_offset",
                "setting_lon_max_offset",
                "setting_alt_random_offset",
                "setting_speed_jitter",
                "setting_history_expiration"
        };
        for (String key : decimalKeys) {
            setupDecimalEditTextPreference(findPreference(key));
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
                XLog.d("setting_log_off=" + newValue);
                return true;
            });
        }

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
    }
}
