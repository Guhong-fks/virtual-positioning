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

    private static volatile boolean sIsRunning = false;

    public static boolean isRunning() {
        return sIsRunning;
    }

    private final Object mStateLock = new Object();
    private volatile double mCurLat = DEFAULT_LAT;
    private volatile double mCurLng = DEFAULT_LNG;
    private volatile double mCurAlt = DEFAULT_ALT;
    private volatile float mCurBea = DEFAULT_BEA;
    private volatile double mSpeed = 0.0;

    // Smooth mean-reverting random walk drift state (meters)
    private double mDriftLatM = 0.0;
    private double mDriftLngM = 0.0;
    private double mDriftAltM = 0.0;

    // Configurable GPS / Location / Drift parameters
    private volatile long mUpdateIntervalMs = 500;
    private volatile float mAccuracy = 5.0f;
    private volatile float mVerticalAccuracy = 3.0f;
    private volatile float mSpeedAccuracy = 0.5f;
    private volatile float mBearingAccuracy = 5.0f;
    private volatile int mSatellites = 12;
    private volatile float mMeanCn0 = 34.0f;
    private volatile float mMaxCn0 = 43.0f;
    private volatile float mCn0Jitter = 2.5f;
    private volatile boolean mGpsProviderEnabled = true;
    private volatile boolean mNetworkProviderEnabled = true;
    private volatile boolean mFusedProviderEnabled = true;
    private volatile boolean mAccuracyJitterEnabled = true;

    private volatile boolean mRandomOffsetEnabled = false;
    private volatile double mLatMaxOffsetMeters = 3.0;
    private volatile double mLonMaxOffsetMeters = 3.0;
    private volatile double mAltRandomOffsetMeters = 1.5;
    private volatile double mSpeedJitterPercent = 10.0;

    // Route playback state (guarded by mStateLock)
    private final List<RoutePoint> mRoutePoints = new ArrayList<>();
    private boolean mRoutePlaying = false;
    private boolean mRoutePaused = false;
    private boolean mRouteLoop = false;
    private int mRouteSegIndex = 0;
    private double mRouteSegDist = 0.0;
    private double mRouteSpeed = 1.2;
    private volatile String mActiveSpeedModeKey = JoyStick.SPEED_MODE_WALK;
    private long mLastTickElapsedMs = 0L;

    private static final int HANDLER_MSG_ID = 0;
    private static final String SERVICE_GO_HANDLER_NAME = "ServiceGoLocation";
    private LocationManager mLocManager;
    private HandlerThread mLocHandlerThread;
    private Handler mLocHandler;
    private volatile boolean isStop = false;

    private static final int SERVICE_GO_NOTE_ID = 1;
    private static final String SERVICE_GO_NOTE_ACTION_JOYSTICK_SHOW = "ShowJoyStick";
    private static final String SERVICE_GO_NOTE_ACTION_JOYSTICK_HIDE = "HideJoyStick";
    private static final String SERVICE_GO_NOTE_ACTION_STOP = "StopMockLocation";
    private static final String SERVICE_GO_NOTE_CHANNEL_ID = "SERVICE_GO_NOTE";
    private static final String SERVICE_GO_NOTE_CHANNEL_NAME = "LumiLoc Location Service";
    private NoteActionReceiver mActReceiver;
    private JoyStick mJoyStick;
    private SharedPreferences mPrefs;

    private final SharedPreferences.OnSharedPreferenceChangeListener mPrefListener =
            (sharedPreferences, key) -> {
                loadPreferences();
                // 仅当具体 Provider 开关变化时单独调整该 Provider，避免无关设置触发重建导致定位闪回
                if ("setting_gps_enabled".equals(key)) {
                    if (mGpsProviderEnabled) addTestProviderGPS();
                    else removeTestProviderGPS();
                } else if ("setting_network_enabled".equals(key)) {
                    if (mNetworkProviderEnabled) addTestProviderNetwork();
                    else removeTestProviderNetwork();
                } else if ("setting_fused_enabled".equals(key)) {
                    if (mFusedProviderEnabled) addTestProviderFused();
                    else removeTestProviderFused();
                }
            };

    private final ServiceGoBinder mBinder = new ServiceGoBinder();
    private volatile LocationUpdateListener mLocationListener;
    private volatile SpeedModeListener mSpeedModeListener;

    public interface LocationUpdateListener {
        void onLocationUpdated(double wgsLat, double wgsLng, double alt, float bearing,
                               double speedMps, double routeProgress, boolean routePlaying);
    }

    public interface SpeedModeListener {
        void onSpeedModeChanged(String speedModeKey, double speedMps);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return mBinder;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sIsRunning = true;
        isStop = false;

        mPrefs = PreferenceManager.getDefaultSharedPreferences(this);
        mPrefs.registerOnSharedPreferenceChangeListener(mPrefListener);
        loadPreferences();

        mLocManager = (LocationManager) this.getSystemService(Context.LOCATION_SERVICE);
        initAllProviders();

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
        mMeanCn0 = (float) clamp(parseDouble(mPrefs.getString("setting_mean_cn0", "34.0"), 34.0), 0.0, 60.0);
        mMaxCn0 = (float) clamp(parseDouble(mPrefs.getString("setting_max_cn0", "43.0"), 43.0), mMeanCn0, 65.0);
        mCn0Jitter = (float) clamp(parseDouble(mPrefs.getString("setting_cn0_jitter", "2.5"), 2.5), 0.0, 15.0);

        mGpsProviderEnabled = mPrefs.getBoolean("setting_gps_enabled", true);
        mNetworkProviderEnabled = mPrefs.getBoolean("setting_network_enabled", true);
        mFusedProviderEnabled = mPrefs.getBoolean("setting_fused_enabled", true);
        mAccuracyJitterEnabled = mPrefs.getBoolean("setting_accuracy_jitter", true);

        synchronized (mStateLock) {
            if (!mRoutePlaying) {
                mCurBea = normalizeBearing((float) parseDouble(mPrefs.getString("setting_bearing", "0.0"), 0.0));
                mCurAlt = parseDouble(mPrefs.getString("setting_altitude", "55.0"), 55.0);
            }
            mRouteLoop = mPrefs.getBoolean("setting_route_loop", false);
            mRouteSpeed = Math.max(0.2, readConfiguredSpeed(mActiveSpeedModeKey));
        }

        mRandomOffsetEnabled = mPrefs.getBoolean("setting_random_offset", false);
        mLatMaxOffsetMeters = Math.max(0.0, parseDouble(mPrefs.getString("setting_lat_max_offset", "3.0"), 3.0));
        mLonMaxOffsetMeters = Math.max(0.0, parseDouble(mPrefs.getString("setting_lon_max_offset", "3.0"), 3.0));
        mAltRandomOffsetMeters = Math.max(0.0, parseDouble(mPrefs.getString("setting_alt_random_offset", "1.5"), 1.5));
        mSpeedJitterPercent = Math.max(0.0, Math.min(50.0, parseDouble(mPrefs.getString("setting_speed_jitter", "10.0"), 10.0)));
    }

    private double readConfiguredSpeed(String modeKey) {
        if (mPrefs == null) return 1.2;
        if (JoyStick.SPEED_MODE_RUN.equals(modeKey)) {
            return parseDouble(mPrefs.getString("setting_run", "3.6"), 3.6);
        } else if (JoyStick.SPEED_MODE_BIKE.equals(modeKey)) {
            return parseDouble(mPrefs.getString("setting_bike", "10.0"), 10.0);
        }
        return parseDouble(mPrefs.getString("setting_walk", "1.2"), 1.2);
    }

    private void initAllProviders() {
        if (mLocManager == null) return;
        removeTestProviderNetwork();
        if (mNetworkProviderEnabled) addTestProviderNetwork();

        removeTestProviderGPS();
        if (mGpsProviderEnabled) addTestProviderGPS();

        removeTestProviderFused();
        if (mFusedProviderEnabled) addTestProviderFused();
    }

    private static float normalizeBearing(float deg) {
        return ((deg % 360f) + 360f) % 360f;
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
        if (intent != null && intent.hasExtra(MainActivity.LAT_MSG_ID) && intent.hasExtra(MainActivity.LNG_MSG_ID)) {
            synchronized (mStateLock) {
                mCurLng = intent.getDoubleExtra(MainActivity.LNG_MSG_ID, DEFAULT_LNG);
                mCurLat = intent.getDoubleExtra(MainActivity.LAT_MSG_ID, DEFAULT_LAT);
                mCurAlt = intent.getDoubleExtra(MainActivity.ALT_MSG_ID, mCurAlt);
            }
        }

        if (mJoyStick != null) {
            mJoyStick.setCurrentPosition(mCurLng, mCurLat, mCurAlt);
        }

        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        sIsRunning = false;
        isStop = true;
        mLocationListener = null;
        mSpeedModeListener = null;

        if (mPrefs != null) {
            mPrefs.unregisterOnSharedPreferenceChangeListener(mPrefListener);
        }
        if (mLocHandler != null) {
            mLocHandler.removeMessages(HANDLER_MSG_ID);
        }
        if (mLocHandlerThread != null) {
            mLocHandlerThread.quitSafely();
        }
        if (mJoyStick != null) {
            mJoyStick.destroy();
            mJoyStick = null;
        }

        removeTestProviderNetwork();
        removeTestProviderGPS();
        removeTestProviderFused();

        if (mActReceiver != null) {
            try {
                unregisterReceiver(mActReceiver);
            } catch (Exception ignored) {}
        }
        stopForeground(STOP_FOREGROUND_REMOVE);

        super.onDestroy();
    }

    private void initNotification() {
        mActReceiver = new NoteActionReceiver();
        IntentFilter filter = new IntentFilter();
        filter.addAction(SERVICE_GO_NOTE_ACTION_JOYSTICK_SHOW);
        filter.addAction(SERVICE_GO_NOTE_ACTION_JOYSTICK_HIDE);
        filter.addAction(SERVICE_GO_NOTE_ACTION_STOP);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(mActReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(mActReceiver, filter);
        }

        NotificationChannel mChannel = new NotificationChannel(
                SERVICE_GO_NOTE_CHANNEL_ID, SERVICE_GO_NOTE_CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW);
        NotificationManager notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (notificationManager != null) {
            notificationManager.createNotificationChannel(mChannel);
        }

        Intent clickIntent = new Intent(this, MainActivity.class);
        PendingIntent clickPI = PendingIntent.getActivity(this, 1, clickIntent, PendingIntent.FLAG_IMMUTABLE);

        Intent showIntent = new Intent(SERVICE_GO_NOTE_ACTION_JOYSTICK_SHOW).setPackage(getPackageName());
        PendingIntent showPendingPI = PendingIntent.getBroadcast(this, 0, showIntent, PendingIntent.FLAG_IMMUTABLE);

        Intent hideIntent = new Intent(SERVICE_GO_NOTE_ACTION_JOYSTICK_HIDE).setPackage(getPackageName());
        PendingIntent hidePendingPI = PendingIntent.getBroadcast(this, 2, hideIntent, PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(SERVICE_GO_NOTE_ACTION_STOP).setPackage(getPackageName());
        PendingIntent stopPendingPI = PendingIntent.getBroadcast(this, 3, stopIntent, PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new NotificationCompat.Builder(this, SERVICE_GO_NOTE_CHANNEL_ID)
                .setChannelId(SERVICE_GO_NOTE_CHANNEL_ID)
                .setContentTitle(getResources().getString(R.string.app_name))
                .setContentText(getResources().getString(R.string.app_service_tips))
                .setContentIntent(clickPI)
                .addAction(new NotificationCompat.Action(null, getResources().getString(R.string.note_show), showPendingPI))
                .addAction(new NotificationCompat.Action(null, getResources().getString(R.string.note_hide), hidePendingPI))
                .addAction(new NotificationCompat.Action(null, getResources().getString(R.string.note_stop), stopPendingPI))
                .setSmallIcon(R.mipmap.ic_launcher)
                .setOngoing(true)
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
                synchronized (mStateLock) {
                    mSpeed = speed;
                    if (speed > 0.0) {
                        mCurLng += disLng / (111.320 * Math.max(0.01, Math.cos(Math.toRadians(Math.abs(mCurLat)))));
                        mCurLat += disLat / 110.574;
                        mCurBea = normalizeBearing((float) angle);
                    }
                }
            }

            @Override
            public void onPositionInfo(double lng, double lat, double alt) {
                synchronized (mStateLock) {
                    mRoutePlaying = false;
                    mRoutePaused = false;
                    mCurLng = lng;
                    mCurLat = lat;
                    mCurAlt = alt;
                    mSpeed = 0.0;
                }
                updateJoyStickRouteState();
            }

            @Override
            public void onSpeedModeChanged(String speedModeKey, double speedMps) {
                double safeSpeed = Math.max(0.2, speedMps);
                synchronized (mStateLock) {
                    mActiveSpeedModeKey = speedModeKey;
                    mRouteSpeed = safeSpeed;
                    if (mRoutePlaying) {
                        mSpeed = safeSpeed;
                    }
                }
                SpeedModeListener listener = mSpeedModeListener;
                if (listener != null) {
                    listener.onSpeedModeChanged(speedModeKey, safeSpeed);
                }
            }

            @Override
            public void onToggleRoutePause() {
                boolean nowPlaying;
                boolean changed = false;
                synchronized (mStateLock) {
                    if (mRoutePlaying) {
                        mRoutePlaying = false;
                        mRoutePaused = true;
                        mSpeed = 0.0;
                        nowPlaying = false;
                        changed = true;
                    } else if (mRoutePaused && mRoutePoints.size() >= 2 && mRouteSegIndex < mRoutePoints.size() - 1) {
                        mLastTickElapsedMs = SystemClock.elapsedRealtime();
                        mRoutePlaying = true;
                        mRoutePaused = false;
                        nowPlaying = true;
                        changed = true;
                    } else {
                        nowPlaying = false;
                    }
                }
                if (changed) {
                    updateJoyStickRouteState();
                    notifyLocationListener(mCurLat, mCurLng, mCurAlt);
                    com.zcshou.utils.GoUtils.DisplayToast(ServiceGo.this,
                            nowPlaying ? "已继续路线移动" : "已暂停路线移动");
                }
            }
        });
        mJoyStick.show();
    }

    private void updateJoyStickRouteState() {
        if (mJoyStick == null) return;
        boolean active;
        boolean playing;
        synchronized (mStateLock) {
            active = mRoutePoints.size() >= 2 && (mRoutePlaying || mRoutePaused);
            playing = mRoutePlaying;
        }
        mJoyStick.setRouteState(active, playing);
    }

    private void stepRoutePlayback(double dtSec) {
        synchronized (mStateLock) {
            if (!mRoutePlaying || mRoutePoints.size() < 2) {
                return;
            }
            double jitterFactor = 1.0;
            if (mSpeedJitterPercent > 0.0) {
                double ratio = mSpeedJitterPercent / 100.0;
                jitterFactor = 1.0 + (ThreadLocalRandom.current().nextDouble() * 2.0 - 1.0) * ratio;
            }
            double effectiveSpeed = Math.max(0.2, mRouteSpeed * jitterFactor);
            double remain = effectiveSpeed * dtSec;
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
                    mRoutePaused = false;
                    mRouteSegIndex = segIdx;
                    mRouteSegDist = 0.0;
                    updateJoyStickRouteState();
                    return;
                }
            }

            RoutePoint a = mRoutePoints.get(segIdx);
            RoutePoint b = mRoutePoints.get(segIdx + 1);
            double segLen = Math.max(0.01, RouteUtils.haversineDistance(a.lat, a.lng, b.lat, b.lng));
            double segRatio = Math.min(1.0, Math.max(0.0, segDist / segLen));
            double bearing = RouteUtils.bearingBetween(a.lat, a.lng, b.lat, b.lng);
            double[] pos = RouteUtils.movePoint(a.lat, a.lng, segDist, bearing);

            mCurLat = pos[0];
            mCurLng = pos[1];
            // 沿当前路段线性插值海拔，模拟坡度变化
            mCurAlt = a.alt + (b.alt - a.alt) * segRatio;
            mCurBea = normalizeBearing((float) bearing);
            mSpeed = effectiveSpeed;
            mRouteSegIndex = segIdx;
            mRouteSegDist = segDist;
        }
    }

    /**
     * 平滑随机游走（带均值回归阻尼），避免每帧白噪声大幅横跳
     */
    private double[] getEffectiveCoords() {
        double lat;
        double lng;
        double alt;
        synchronized (mStateLock) {
            lat = mCurLat;
            lng = mCurLng;
            alt = mCurAlt;
        }

        if (mRandomOffsetEnabled) {
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            double damping = 0.72;
            double stepLat = (rnd.nextDouble() * 2.0 - 1.0) * mLatMaxOffsetMeters * 0.35;
            double stepLng = (rnd.nextDouble() * 2.0 - 1.0) * mLonMaxOffsetMeters * 0.35;
            double stepAlt = (rnd.nextDouble() * 2.0 - 1.0) * mAltRandomOffsetMeters * 0.35;

            mDriftLatM = clamp(mDriftLatM * damping + stepLat, -mLatMaxOffsetMeters, mLatMaxOffsetMeters);
            mDriftLngM = clamp(mDriftLngM * damping + stepLng, -mLonMaxOffsetMeters, mLonMaxOffsetMeters);
            mDriftAltM = clamp(mDriftAltM * damping + stepAlt, -mAltRandomOffsetMeters, mAltRandomOffsetMeters);

            lat += mDriftLatM / 110574.0;
            lng += mDriftLngM / (111320.0 * Math.max(0.01, Math.cos(Math.toRadians(Math.abs(lat)))));
            alt += mDriftAltM;
        } else {
            mDriftLatM = 0.0;
            mDriftLngM = 0.0;
            mDriftAltM = 0.0;
        }
        return new double[]{lat, lng, alt};
    }

    private static double clamp(double val, double min, double max) {
        return Math.max(min, Math.min(max, val));
    }

    private double computeRouteProgress() {
        synchronized (mStateLock) {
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
            float bea;
            double spd;
            synchronized (mStateLock) {
                playing = mRoutePlaying;
                bea = mCurBea;
                spd = mSpeed;
            }
            listener.onLocationUpdated(lat, lng, alt, bea, spd, progress, playing);
        }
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
        bundle.putInt("satellitesInFix", mSatellites);
        float jitterMean = mCn0Jitter > 0f
                ? (ThreadLocalRandom.current().nextFloat() * 2.0f - 1.0f) * mCn0Jitter
                : 0f;
        float jitterMax = mCn0Jitter > 0f
                ? (ThreadLocalRandom.current().nextFloat() * 2.0f - 1.0f) * mCn0Jitter
                : 0f;
        float effMeanCn0 = (float) clamp(mMeanCn0 + jitterMean, 0.0, 60.0);
        float effMaxCn0 = (float) clamp(Math.max(effMeanCn0, mMaxCn0 + jitterMax), effMeanCn0, 65.0);
        bundle.putFloat("meanCn0", effMeanCn0);
        bundle.putFloat("maxCn0", effMaxCn0);
        loc.setExtras(bundle);
        return loc;
    }

    private void initGoLocation() {
        mLastTickElapsedMs = SystemClock.elapsedRealtime();
        mLocHandlerThread = new HandlerThread(SERVICE_GO_HANDLER_NAME, Process.THREAD_PRIORITY_FOREGROUND);
        mLocHandlerThread.start();
        mLocHandler = new Handler(mLocHandlerThread.getLooper()) {
            @Override
            public void handleMessage(@NonNull Message msg) {
                if (isStop) return;

                long now = SystemClock.elapsedRealtime();
                double dtSec = mLastTickElapsedMs > 0L ? (now - mLastTickElapsedMs) / 1000.0 : (mUpdateIntervalMs / 1000.0);
                dtSec = clamp(dtSec, 0.05, 2.0);
                mLastTickElapsedMs = now;

                stepRoutePlayback(dtSec);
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

                if (!isStop) {
                    sendEmptyMessageDelayed(HANDLER_MSG_ID, mUpdateIntervalMs);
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
            if (action == null) return;
            if (SERVICE_GO_NOTE_ACTION_STOP.equals(action)) {
                stopSelf();
                return;
            }
            if (mJoyStick != null) {
                if (SERVICE_GO_NOTE_ACTION_JOYSTICK_SHOW.equals(action)) {
                    mJoyStick.show();
                } else if (SERVICE_GO_NOTE_ACTION_JOYSTICK_HIDE.equals(action)) {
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

        public void setSpeedModeListener(SpeedModeListener listener) {
            mSpeedModeListener = listener;
        }

        public String getActiveSpeedModeKey() {
            return mActiveSpeedModeKey;
        }

        public void setSpeedMode(String speedModeKey, double speedMps) {
            double safeSpeed = Math.max(0.2, speedMps);
            synchronized (mStateLock) {
                mActiveSpeedModeKey = speedModeKey;
                mRouteSpeed = safeSpeed;
                if (mRoutePlaying) {
                    mSpeed = safeSpeed;
                }
            }
            if (mJoyStick != null) {
                mJoyStick.setSpeedMode(speedModeKey);
            }
        }

        public double[] getCurrentLocation() {
            synchronized (mStateLock) {
                return new double[]{mCurLat, mCurLng, mCurAlt, mCurBea, mSpeed};
            }
        }

        public void setPosition(double lng, double lat, double alt) {
            loadPreferences();
            synchronized (mStateLock) {
                mRoutePlaying = false;
                mRoutePaused = false;
                mCurLng = lng;
                mCurLat = lat;
                mCurAlt = alt;
                mSpeed = 0.0;
            }
            if (mLocHandler != null) {
                mLocHandler.removeMessages(HANDLER_MSG_ID);
                mLocHandler.sendEmptyMessage(HANDLER_MSG_ID);
            }
            if (mJoyStick != null) {
                mJoyStick.setCurrentPosition(mCurLng, mCurLat, mCurAlt);
            }
            updateJoyStickRouteState();
        }

        public void startRoute(List<RoutePoint> points, double speedMps, boolean loop) {
            if (points == null || points.size() < 2) return;
            loadPreferences();
            synchronized (mStateLock) {
                mRoutePoints.clear();
                mRoutePoints.addAll(points);
                mRouteSegIndex = 0;
                mRouteSegDist = 0.0;
                mRouteSpeed = Math.max(0.2, speedMps);
                mRouteLoop = loop;
                mRoutePlaying = true;
                mRoutePaused = false;
                mLastTickElapsedMs = SystemClock.elapsedRealtime();
                RoutePoint start = points.get(0);
                mCurLat = start.lat;
                mCurLng = start.lng;
                mCurAlt = start.alt;
            }
            if (mJoyStick != null) {
                mJoyStick.setCurrentPosition(mCurLng, mCurLat, mCurAlt);
            }
            updateJoyStickRouteState();
        }

        public void setRouteSpeed(double speedMps) {
            synchronized (mStateLock) {
                mRouteSpeed = Math.max(0.2, speedMps);
            }
        }

        public void pauseRoute() {
            synchronized (mStateLock) {
                if (mRoutePlaying) {
                    mRoutePlaying = false;
                    mRoutePaused = true;
                    mSpeed = 0.0;
                }
            }
            updateJoyStickRouteState();
            notifyLocationListener(mCurLat, mCurLng, mCurAlt);
        }

        public void resumeRoute() {
            synchronized (mStateLock) {
                if (mRoutePoints.size() >= 2 && mRouteSegIndex < mRoutePoints.size() - 1) {
                    mLastTickElapsedMs = SystemClock.elapsedRealtime();
                    mRoutePlaying = true;
                    mRoutePaused = false;
                }
            }
            updateJoyStickRouteState();
            notifyLocationListener(mCurLat, mCurLng, mCurAlt);
        }

        public void stopRoute() {
            synchronized (mStateLock) {
                mRoutePlaying = false;
                mRoutePaused = false;
                mRouteSegIndex = 0;
                mRouteSegDist = 0.0;
                mSpeed = 0.0;
            }
            updateJoyStickRouteState();
        }

        public boolean isRoutePlaying() {
            synchronized (mStateLock) {
                return mRoutePlaying;
            }
        }

        public boolean isRoutePaused() {
            synchronized (mStateLock) {
                return mRoutePaused;
            }
        }

        public boolean hasActiveRoute() {
            synchronized (mStateLock) {
                return mRoutePoints.size() >= 2 && (mRoutePlaying || mRoutePaused);
            }
        }
    }
}
