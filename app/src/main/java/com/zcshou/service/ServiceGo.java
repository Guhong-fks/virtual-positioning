package com.zcshou.service;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.location.Criteria;
import android.location.Location;
import android.location.LocationManager;
import android.location.provider.ProviderProperties;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Message;
import android.os.Process;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.preference.PreferenceManager;

import com.elvishew.xlog.XLog;
import com.zcshou.database.RoutePoint;
import com.zcshou.gogogo.MainActivity;
import com.zcshou.gogogo.R;
import com.zcshou.joystick.JoyStick;
import com.zcshou.utils.RouteUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

public class ServiceGo extends Service {
    public static final double DEFAULT_LAT = 39.908722;
    public static final double DEFAULT_LNG = 116.397499;
    public static final double DEFAULT_ALT = 55.0D;
    public static final float DEFAULT_BEA = 0.0F;

    private double mCurLat = DEFAULT_LAT;
    private double mCurLng = DEFAULT_LNG;
    private double mCurAlt = DEFAULT_ALT;
    private float mCurBea = DEFAULT_BEA;
    private double mSpeed = 0.0;

    // Configurable GPS / Location / Drift parameters
    private long mUpdateIntervalMs = 500;
    private float mAccuracy = 5.0f;
    private float mVerticalAccuracy = 3.0f;
    private float mSpeedAccuracy = 0.5f;
    private float mBearingAccuracy = 5.0f;
    private int mSatellites = 12;
    private boolean mGpsProviderEnabled = true;
    private boolean mNetworkProviderEnabled = true;
    private boolean mFusedProviderEnabled = true;
    private boolean mAccuracyJitterEnabled = true;

    private boolean mRandomOffsetEnabled = false;
    private double mLatMaxOffsetMeters = 3.0;
    private double mLonMaxOffsetMeters = 3.0;
    private double mAltRandomOffsetMeters = 1.5;
    private double mSpeedJitterPercent = 10.0;

    // Route playback state
    private final Object mRouteLock = new Object();
    private final List<RoutePoint> mRoutePoints = new ArrayList<>();
    private boolean mRoutePlaying = false;
    private boolean mRouteLoop = false;
    private int mRouteSegIndex = 0;
    private double mRouteSegDist = 0.0;
    private double mRouteSpeed = 1.2;

    private static final int HANDLER_MSG_ID = 0;
    private static final String SERVICE_GO_HANDLER_NAME = "ServiceGoLocation";
    private LocationManager mLocManager;
    private HandlerThread mLocHandlerThread;
    private Handler mLocHandler;
    private boolean isStop = false;

    private static final int SERVICE_GO_NOTE_ID = 1;
    private static final String SERVICE_GO_NOTE_ACTION_JOYSTICK_SHOW = "ShowJoyStick";
    private static final String SERVICE_GO_NOTE_ACTION_JOYSTICK_HIDE = "HideJoyStick";
    private static final String SERVICE_GO_NOTE_CHANNEL_ID = "SERVICE_GO_NOTE";
    private static final String SERVICE_GO_NOTE_CHANNEL_NAME = "SERVICE_GO_NOTE";
    private NoteActionReceiver mActReceiver;
    private JoyStick mJoyStick;
    private SharedPreferences mPrefs;

    private final SharedPreferences.OnSharedPreferenceChangeListener mPrefListener =
            (sharedPreferences, key) -> {
                loadPreferences();
                reconfigureProviders();
            };

    private final ServiceGoBinder mBinder = new ServiceGoBinder();
    private volatile LocationUpdateListener mLocationListener;

    public interface LocationUpdateListener {
        void onLocationUpdated(double wgsLat, double wgsLng, double alt, float bearing,
                               double speedMps, double routeProgress, boolean routePlaying);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return mBinder;
    }

    @Override
    public void onCreate() {
        super.onCreate();

        mPrefs = PreferenceManager.getDefaultSharedPreferences(this);
        mPrefs.registerOnSharedPreferenceChangeListener(mPrefListener);
        loadPreferences();

        mLocManager = (LocationManager) this.getSystemService(Context.LOCATION_SERVICE);
        reconfigureProviders();

        initGoLocation();
        initNotification();
        initJoyStick();
    }

    private void loadPreferences() {
        if (mPrefs == null) {
            mPrefs = PreferenceManager.getDefaultSharedPreferences(this);
        }
        mUpdateIntervalMs = Math.max(100L, Math.min(5000L, parseLong(mPrefs.getString("setting_update_interval", "500"), 500L)));
        mAccuracy = Math.max(1.0f, (float) parseDouble(mPrefs.getString("setting_accuracy", "5.0"), 5.0));
        mVerticalAccuracy = Math.max(0.5f, (float) parseDouble(mPrefs.getString("setting_vertical_accuracy", "3.0"), 3.0));
        mSpeedAccuracy = Math.max(0.1f, (float) parseDouble(mPrefs.getString("setting_speed_accuracy", "0.5"), 0.5));
        mBearingAccuracy = Math.max(1.0f, (float) parseDouble(mPrefs.getString("setting_bearing_accuracy", "5.0"), 5.0));
        mSatellites = Math.max(1, Math.min(24, (int) parseLong(mPrefs.getString("setting_satellites", "12"), 12L)));

        mGpsProviderEnabled = mPrefs.getBoolean("setting_gps_enabled", true);
        mNetworkProviderEnabled = mPrefs.getBoolean("setting_network_enabled", true);
        mFusedProviderEnabled = mPrefs.getBoolean("setting_fused_enabled", true);
        mAccuracyJitterEnabled = mPrefs.getBoolean("setting_accuracy_jitter", true);

        if (!mRoutePlaying) {
            mCurBea = (float) parseDouble(mPrefs.getString("setting_bearing", "0.0"), 0.0);
            mCurAlt = parseDouble(mPrefs.getString("setting_altitude", "55.0"), 55.0);
        }
        mRouteLoop = mPrefs.getBoolean("setting_route_loop", false);

        mRandomOffsetEnabled = mPrefs.getBoolean("setting_random_offset", false);
        mLatMaxOffsetMeters = Math.max(0.0, parseDouble(mPrefs.getString("setting_lat_max_offset", "3.0"), 3.0));
        mLonMaxOffsetMeters = Math.max(0.0, parseDouble(mPrefs.getString("setting_lon_max_offset", "3.0"), 3.0));
        mAltRandomOffsetMeters = Math.max(0.0, parseDouble(mPrefs.getString("setting_alt_random_offset", "1.5"), 1.5));
        mSpeedJitterPercent = Math.max(0.0, Math.min(50.0, parseDouble(mPrefs.getString("setting_speed_jitter", "10.0"), 10.0)));
    }

    private void reconfigureProviders() {
        if (mLocManager == null) return;
        removeTestProviderNetwork();
        if (mNetworkProviderEnabled) addTestProviderNetwork();

        removeTestProviderGPS();
        if (mGpsProviderEnabled) addTestProviderGPS();

        removeTestProviderFused();
        if (mFusedProviderEnabled) addTestProviderFused();
    }

    private static double parseDouble(String raw, double fallback) {
        if (raw == null) return fallback;
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static long parseLong(String raw, long fallback) {
        if (raw == null) return fallback;
        try {
            return Math.round(Double.parseDouble(raw.trim()));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        loadPreferences();
        if (intent != null) {
            mCurLng = intent.getDoubleExtra(MainActivity.LNG_MSG_ID, DEFAULT_LNG);
            mCurLat = intent.getDoubleExtra(MainActivity.LAT_MSG_ID, DEFAULT_LAT);
            mCurAlt = intent.getDoubleExtra(MainActivity.ALT_MSG_ID, mCurAlt);
        }

        if (mJoyStick != null) {
            mJoyStick.setCurrentPosition(mCurLng, mCurLat, mCurAlt);
        }

        return super.onStartCommand(intent, flags, startId);
    }

    @Override
    public void onDestroy() {
        isStop = true;
        if (mPrefs != null) {
            mPrefs.unregisterOnSharedPreferenceChangeListener(mPrefListener);
        }
        if (mLocHandler != null) {
            mLocHandler.removeMessages(HANDLER_MSG_ID);
        }
        if (mLocHandlerThread != null) {
            mLocHandlerThread.quit();
        }
        if (mJoyStick != null) {
            mJoyStick.destroy();
        }

        removeTestProviderNetwork();
        removeTestProviderGPS();
        removeTestProviderFused();

        if (mActReceiver != null) {
            unregisterReceiver(mActReceiver);
        }
        stopForeground(STOP_FOREGROUND_REMOVE);

        super.onDestroy();
    }

    private void initNotification() {
        mActReceiver = new NoteActionReceiver();
        IntentFilter filter = new IntentFilter();
        filter.addAction(SERVICE_GO_NOTE_ACTION_JOYSTICK_SHOW);
        filter.addAction(SERVICE_GO_NOTE_ACTION_JOYSTICK_HIDE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(mActReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(mActReceiver, filter);
        }

        NotificationChannel mChannel = new NotificationChannel(
                SERVICE_GO_NOTE_CHANNEL_ID, SERVICE_GO_NOTE_CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT);
        NotificationManager notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (notificationManager != null) {
            notificationManager.createNotificationChannel(mChannel);
        }

        Intent clickIntent = new Intent(this, MainActivity.class);
        PendingIntent clickPI = PendingIntent.getActivity(this, 1, clickIntent, PendingIntent.FLAG_IMMUTABLE);
        Intent showIntent = new Intent(SERVICE_GO_NOTE_ACTION_JOYSTICK_SHOW);
        showIntent.setPackage(getPackageName());
        PendingIntent showPendingPI = PendingIntent.getBroadcast(this, 0, showIntent, PendingIntent.FLAG_IMMUTABLE);
        Intent hideIntent = new Intent(SERVICE_GO_NOTE_ACTION_JOYSTICK_HIDE);
        hideIntent.setPackage(getPackageName());
        PendingIntent hidePendingPI = PendingIntent.getBroadcast(this, 0, hideIntent, PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new NotificationCompat.Builder(this, SERVICE_GO_NOTE_CHANNEL_ID)
                .setChannelId(SERVICE_GO_NOTE_CHANNEL_ID)
                .setContentTitle(getResources().getString(R.string.app_name))
                .setContentText(getResources().getString(R.string.app_service_tips))
                .setContentIntent(clickPI)
                .addAction(new NotificationCompat.Action(null, getResources().getString(R.string.note_show), showPendingPI))
                .addAction(new NotificationCompat.Action(null, getResources().getString(R.string.note_hide), hidePendingPI))
                .setSmallIcon(R.mipmap.ic_launcher)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(SERVICE_GO_NOTE_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        } else {
            startForeground(SERVICE_GO_NOTE_ID, notification);
        }
    }

    private void initJoyStick() {
        mJoyStick = new JoyStick(this);
        mJoyStick.setListener(new JoyStick.JoyStickClickListener() {
            @Override
            public void onMoveInfo(double speed, double disLng, double disLat, double angle) {
                mSpeed = speed;
                mRouteSpeed = speed;
                mCurLng += disLng / (111.320 * Math.cos(Math.abs(mCurLat) * Math.PI / 180));
                mCurLat += disLat / 110.574;
                mCurBea = (float) angle;
            }

            @Override
            public void onPositionInfo(double lng, double lat, double alt) {
                mCurLng = lng;
                mCurLat = lat;
                mCurAlt = alt;
            }
        });
        mJoyStick.show();
    }

    private void stepRoutePlayback() {
        synchronized (mRouteLock) {
            if (!mRoutePlaying || mRoutePoints.size() < 2) {
                return;
            }
            double jitterFactor = 1.0;
            if (mSpeedJitterPercent > 0.0) {
                double ratio = mSpeedJitterPercent / 100.0;
                jitterFactor = 1.0 + (ThreadLocalRandom.current().nextDouble() * 2.0 - 1.0) * ratio;
            }
            double effectiveSpeed = Math.max(0.2, mRouteSpeed * jitterFactor);
            double dt = mUpdateIntervalMs / 1000.0;
            double remain = effectiveSpeed * dt;
            int segIdx = mRouteSegIndex;
            double segDist = mRouteSegDist;

            while (remain > 0.0 && segIdx < mRoutePoints.size() - 1) {
                RoutePoint a = mRoutePoints.get(segIdx);
                RoutePoint b = mRoutePoints.get(segIdx + 1);
                double segLen = RouteUtils.haversineDistance(a.lat, a.lng, b.lat, b.lng);
                if (segLen < 0.01) {
                    segIdx++;
                    segDist = 0.0;
                    continue;
                }
                double left = segLen - segDist;
                if (remain < left) {
                    segDist += remain;
                    remain = 0.0;
                } else {
                    remain -= left;
                    segIdx++;
                    segDist = 0.0;
                }
            }

            if (segIdx >= mRoutePoints.size() - 1) {
                if (mRouteLoop) {
                    segIdx = 0;
                    segDist = 0.0;
                } else {
                    RoutePoint last = mRoutePoints.get(mRoutePoints.size() - 1);
                    mCurLat = last.lat;
                    mCurLng = last.lng;
                    mCurAlt = last.alt;
                    mSpeed = 0.0;
                    mRoutePlaying = false;
                    mRouteSegIndex = segIdx;
                    mRouteSegDist = 0.0;
                    return;
                }
            }

            RoutePoint a = mRoutePoints.get(segIdx);
            RoutePoint b = mRoutePoints.get(segIdx + 1);
            double bearing = RouteUtils.bearingBetween(a.lat, a.lng, b.lat, b.lng);
            double[] pos = RouteUtils.movePoint(a.lat, a.lng, segDist, bearing);
            mCurLat = pos[0];
            mCurLng = pos[1];
            mCurAlt = a.alt;
            mCurBea = (float) bearing;
            mSpeed = effectiveSpeed;
            mRouteSegIndex = segIdx;
            mRouteSegDist = segDist;
        }
    }

    private double computeRouteProgress() {
        synchronized (mRouteLock) {
            if (mRoutePoints.size() < 2) return 0.0;
            double total = 0.0;
            double covered = 0.0;
            for (int i = 0; i < mRoutePoints.size() - 1; i++) {
                RoutePoint a = mRoutePoints.get(i);
                RoutePoint b = mRoutePoints.get(i + 1);
                double segLen = RouteUtils.haversineDistance(a.lat, a.lng, b.lat, b.lng);
                total += segLen;
                if (i < mRouteSegIndex) {
                    covered += segLen;
                } else if (i == mRouteSegIndex) {
                    covered += Math.min(segLen, mRouteSegDist);
                }
            }
            if (mRouteSegIndex >= mRoutePoints.size() - 1) return 1.0;
            return total > 0.0 ? Math.min(1.0, covered / total) : 0.0;
        }
    }

    private void notifyLocationListener(double lat, double lng, double alt) {
        LocationUpdateListener listener = mLocationListener;
        if (listener != null) {
            double progress = computeRouteProgress();
            boolean playing;
            synchronized (mRouteLock) {
                playing = mRoutePlaying;
            }
            listener.onLocationUpdated(lat, lng, alt, mCurBea, mSpeed, progress, playing);
        }
    }

    private double[] getEffectiveCoords() {
        double lat = mCurLat;
        double lng = mCurLng;
        double alt = mCurAlt;
        if (mRandomOffsetEnabled) {
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            double latDeltaM = (rnd.nextDouble() * 2.0 - 1.0) * mLatMaxOffsetMeters;
            double lonDeltaM = (rnd.nextDouble() * 2.0 - 1.0) * mLonMaxOffsetMeters;
            double altDeltaM = (rnd.nextDouble() * 2.0 - 1.0) * mAltRandomOffsetMeters;
            lat += latDeltaM / 110574.0;
            lng += lonDeltaM / (111320.0 * Math.max(0.01, Math.cos(Math.toRadians(Math.abs(lat)))));
            alt += altDeltaM;
        }
        return new double[]{lat, lng, alt};
    }

    private float getEffectiveAccuracy(float baseAcc) {
        if (!mAccuracyJitterEnabled) return baseAcc;
        double factor = 1.0 + (ThreadLocalRandom.current().nextDouble() * 0.4 - 0.2);
        return Math.max(1.0f, (float) (baseAcc * factor));
    }

    private Location buildMockLocation(String provider, double lat, double lng, double alt, float accuracy) {
        Location loc = new Location(provider);
        loc.setLatitude(lat);
        loc.setLongitude(lng);
        loc.setAltitude(alt);
        loc.setAccuracy(accuracy);
        loc.setBearing(mCurBea);
        loc.setSpeed((float) mSpeed);
        loc.setTime(System.currentTimeMillis());
        loc.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            loc.setVerticalAccuracyMeters(mVerticalAccuracy);
            loc.setSpeedAccuracyMetersPerSecond(mSpeedAccuracy);
            loc.setBearingAccuracyDegrees(mBearingAccuracy);
        }

        Bundle bundle = new Bundle();
        bundle.putInt("satellites", mSatellites);
        bundle.putFloat("meanCn0", 32.5f + ThreadLocalRandom.current().nextFloat() * 5.0f);
        bundle.putFloat("maxCn0", 42.0f + ThreadLocalRandom.current().nextFloat() * 4.0f);
        loc.setExtras(bundle);
        return loc;
    }

    private void initGoLocation() {
        mLocHandlerThread = new HandlerThread(SERVICE_GO_HANDLER_NAME, Process.THREAD_PRIORITY_FOREGROUND);
        mLocHandlerThread.start();
        mLocHandler = new Handler(mLocHandlerThread.getLooper()) {
            @Override
            public void handleMessage(@NonNull Message msg) {
                try {
                    Thread.sleep(mUpdateIntervalMs);
                    if (!isStop) {
                        stepRoutePlayback();
                        double[] eff = getEffectiveCoords();
                        if (mNetworkProviderEnabled) {
                            pushProviderLocation(LocationManager.NETWORK_PROVIDER, eff[0], eff[1], eff[2],
                                    getEffectiveAccuracy(Math.max(mAccuracy, 10.0f)));
                        }
                        if (mGpsProviderEnabled) {
                            pushProviderLocation(LocationManager.GPS_PROVIDER, eff[0], eff[1], eff[2],
                                    getEffectiveAccuracy(mAccuracy));
                        }
                        if (mFusedProviderEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            pushProviderLocation(LocationManager.FUSED_PROVIDER, eff[0], eff[1], eff[2],
                                    getEffectiveAccuracy(mAccuracy));
                        }
                        notifyLocationListener(eff[0], eff[1], eff[2]);
                        sendEmptyMessage(HANDLER_MSG_ID);
                    }
                } catch (InterruptedException e) {
                    XLog.e("SERVICEGO: ERROR - handleMessage");
                    Thread.currentThread().interrupt();
                }
            }
        };
        mLocHandler.sendEmptyMessage(HANDLER_MSG_ID);
    }

    private void pushProviderLocation(String provider, double lat, double lng, double alt, float accuracy) {
        try {
            mLocManager.setTestProviderLocation(provider, buildMockLocation(provider, lat, lng, alt, accuracy));
        } catch (Exception e) {
            XLog.e("SERVICEGO: ERROR - pushProviderLocation " + provider);
        }
    }

    private void removeTestProviderGPS() {
        try {
            if (mLocManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                mLocManager.setTestProviderEnabled(LocationManager.GPS_PROVIDER, false);
                mLocManager.removeTestProvider(LocationManager.GPS_PROVIDER);
            }
        } catch (Exception ignored) {}
    }

    @SuppressLint("wrongconstant")
    private void addTestProviderGPS() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                mLocManager.addTestProvider(LocationManager.GPS_PROVIDER, false, true, false,
                        false, true, true, true, ProviderProperties.POWER_USAGE_HIGH, ProviderProperties.ACCURACY_FINE);
            } else {
                mLocManager.addTestProvider(LocationManager.GPS_PROVIDER, false, true, false,
                        false, true, true, true, Criteria.POWER_HIGH, Criteria.ACCURACY_FINE);
            }
            if (!mLocManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                mLocManager.setTestProviderEnabled(LocationManager.GPS_PROVIDER, true);
            }
        } catch (Exception e) {
            XLog.e("SERVICEGO: ERROR - addTestProviderGPS");
        }
    }

    private void removeTestProviderNetwork() {
        try {
            if (mLocManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                mLocManager.setTestProviderEnabled(LocationManager.NETWORK_PROVIDER, false);
                mLocManager.removeTestProvider(LocationManager.NETWORK_PROVIDER);
            }
        } catch (Exception ignored) {}
    }

    @SuppressLint("wrongconstant")
    private void addTestProviderNetwork() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                mLocManager.addTestProvider(LocationManager.NETWORK_PROVIDER, true, false,
                        true, true, true, true,
                        true, ProviderProperties.POWER_USAGE_LOW, ProviderProperties.ACCURACY_COARSE);
            } else {
                mLocManager.addTestProvider(LocationManager.NETWORK_PROVIDER, true, false,
                        true, true, true, true,
                        true, Criteria.POWER_LOW, Criteria.ACCURACY_COARSE);
            }
            if (!mLocManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                mLocManager.setTestProviderEnabled(LocationManager.NETWORK_PROVIDER, true);
            }
        } catch (Exception e) {
            XLog.e("SERVICEGO: ERROR - addTestProviderNetwork");
        }
    }

    private void removeTestProviderFused() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        try {
            mLocManager.setTestProviderEnabled(LocationManager.FUSED_PROVIDER, false);
            mLocManager.removeTestProvider(LocationManager.FUSED_PROVIDER);
        } catch (Exception ignored) {}
    }

    private void addTestProviderFused() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        try {
            mLocManager.addTestProvider(LocationManager.FUSED_PROVIDER, false, false, false,
                    false, true, true, true, ProviderProperties.POWER_USAGE_LOW, ProviderProperties.ACCURACY_FINE);
            mLocManager.setTestProviderEnabled(LocationManager.FUSED_PROVIDER, true);
        } catch (Exception e) {
            XLog.e("SERVICEGO: ERROR - addTestProviderFused");
        }
    }

    public class NoteActionReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (action != null && mJoyStick != null) {
                if (action.equals(SERVICE_GO_NOTE_ACTION_JOYSTICK_SHOW)) {
                    mJoyStick.show();
                }
                if (action.equals(SERVICE_GO_NOTE_ACTION_JOYSTICK_HIDE)) {
                    mJoyStick.hide();
                }
            }
        }
    }

    public class ServiceGoBinder extends Binder {
        public void setLocationUpdateListener(LocationUpdateListener listener) {
            mLocationListener = listener;
            if (listener != null) {
                notifyLocationListener(mCurLat, mCurLng, mCurAlt);
            }
        }

        public double[] getCurrentLocation() {
            return new double[]{mCurLat, mCurLng, mCurAlt, mCurBea, mSpeed};
        }

        public void setPosition(double lng, double lat, double alt) {
            loadPreferences();
            synchronized (mRouteLock) {
                mRoutePlaying = false;
            }
            mLocHandler.removeMessages(HANDLER_MSG_ID);
            mCurLng = lng;
            mCurLat = lat;
            mCurAlt = alt;
            mSpeed = 0.0;
            mLocHandler.sendEmptyMessage(HANDLER_MSG_ID);
            if (mJoyStick != null) {
                mJoyStick.setCurrentPosition(mCurLng, mCurLat, mCurAlt);
            }
        }

        public void startRoute(List<RoutePoint> points, double speedMps, boolean loop) {
            if (points == null || points.size() < 2) return;
            loadPreferences();
            synchronized (mRouteLock) {
                mRoutePoints.clear();
                mRoutePoints.addAll(points);
                mRouteSegIndex = 0;
                mRouteSegDist = 0.0;
                mRouteSpeed = Math.max(0.2, speedMps);
                mRouteLoop = loop;
                mRoutePlaying = true;
                RoutePoint start = points.get(0);
                mCurLat = start.lat;
                mCurLng = start.lng;
                mCurAlt = start.alt;
            }
            if (mJoyStick != null) {
                mJoyStick.setCurrentPosition(mCurLng, mCurLat, mCurAlt);
            }
        }

        public void setRouteSpeed(double speedMps) {
            synchronized (mRouteLock) {
                mRouteSpeed = Math.max(0.2, speedMps);
            }
        }

        public void pauseRoute() {
            synchronized (mRouteLock) {
                mRoutePlaying = false;
            }
        }

        public void resumeRoute() {
            synchronized (mRouteLock) {
                if (mRoutePoints.size() >= 2) {
                    mRoutePlaying = true;
                }
            }
        }

        public void stopRoute() {
            synchronized (mRouteLock) {
                mRoutePlaying = false;
                mRouteSegIndex = 0;
                mRouteSegDist = 0.0;
            }
        }

        public boolean isRoutePlaying() {
            synchronized (mRouteLock) {
                return mRoutePlaying;
            }
        }
    }
}
