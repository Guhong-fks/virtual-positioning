package com.zcshou.joystick;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SimpleAdapter;
import android.widget.TextView;
import android.widget.SearchView;

import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;

import com.zcshou.database.DataBaseHistoryLocation;
import com.zcshou.gogogo.HistoryActivity;
import com.zcshou.gogogo.MainActivity;
import com.zcshou.gogogo.R;
import com.zcshou.utils.GoUtils;
import com.zcshou.utils.MapTileSources;
import com.zcshou.utils.MapUtils;

import org.osmdroid.events.MapEventsReceiver;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.MapEventsOverlay;
import org.osmdroid.views.overlay.Marker;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class JoyStick extends View {
    public static final String SPEED_MODE_WALK = "setting_walk";
    public static final String SPEED_MODE_RUN = "setting_run";
    public static final String SPEED_MODE_BIKE = "setting_bike";

    private static final int DivGo = 300;    /* 移动的时间间隔，单位 ms */
    private static final int WINDOW_TYPE_JOYSTICK = 0;
    private static final int WINDOW_TYPE_MAP = 1;
    private static final int WINDOW_TYPE_HISTORY = 2;

    private final Context mContext;
    private WindowManager.LayoutParams mWindowParamCurrent;
    private WindowManager mWindowManager;
    private int mCurWin = WINDOW_TYPE_JOYSTICK;
    private final LayoutInflater inflater;
    private String mSpeedModeKey = SPEED_MODE_WALK;
    private ImageButton btnWalk;
    private ImageButton btnRun;
    private ImageButton btnBike;
    private View mRouteToggleBtn;
    private ImageView mRouteToggleIcon;
    private TextView mRouteToggleText;
    private RockerView mRockerView;
    private ButtonView mButtonView;
    private JoyStickClickListener mListener;

    // 移动
    private View mJoystickLayout;
    private GoUtils.TimeCount mTimer;
    private boolean isMove;
    private double mSpeed = 1.2;        /* 默认的速度，单位 m/s */
    private double mAltitude = 55.0;
    private double mAngle = 0;
    private double mR = 0;
    private double disLng = 0;
    private double disLat = 0;
    private final SharedPreferences sharedPreferences;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final SharedPreferences.OnSharedPreferenceChangeListener mPrefListener = (prefs, key) -> {
        if (SPEED_MODE_WALK.equals(key) || SPEED_MODE_RUN.equals(key) || SPEED_MODE_BIKE.equals(key)) {
            if (mSpeedModeKey.equals(key)) {
                mMainHandler.post(() -> {
                    mSpeed = readSpeedForMode(mSpeedModeKey);
                    if (mListener != null) {
                        mListener.onSpeedModeChanged(mSpeedModeKey, mSpeed);
                    }
                });
            }
        } else if ("setting_joystick_size".equals(key)) {
            mMainHandler.post(this::applyJoystickScale);
        } else if ("setting_joystick_type".equals(key)) {
            mMainHandler.post(this::applyJoystickType);
        }
    };
    /* 历史记录悬浮窗相关 */
    private FrameLayout mHistoryLayout;
    private final List<Map<String, Object>> mAllRecord = new ArrayList<>();
    private List<Map<String, Object>> mDisplayedRecord = new ArrayList<>();
    private TextView noRecordText;
    private ListView mRecordListView;
    /* 地图悬浮窗相关 */
    private FrameLayout mMapLayout;
    private MapView mMapView;
    private Marker mJoyMarker;
    private GeoPoint mCurMapLngLat;
    private GeoPoint mMarkMapLngLat;
    private ListView mSearchList;
    private LinearLayout mSearchLayout;

    public JoyStick(Context context) {
        super(context);
        this.mContext = context;

        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(mContext);

        initWindowManager();

        inflater = LayoutInflater.from(mContext);

        if (inflater != null) {
            initJoyStickView();

            initJoyStickMapView();

            initHistoryView();
        }
    }

    public JoyStick(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        this.mContext = context;

        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(mContext);

        initWindowManager();

        inflater = LayoutInflater.from(mContext);

        if (inflater != null) {
            initJoyStickView();

            initJoyStickMapView();

            initHistoryView();
        }
    }

    public JoyStick(Context context, AttributeSet attrs) {
        super(context, attrs);
        this.mContext = context;

        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(mContext);

        initWindowManager();

        inflater = LayoutInflater.from(mContext);

        if (inflater != null) {
            initJoyStickView();

            initJoyStickMapView();

            initHistoryView();
        }
    }

    public void setCurrentPosition(double lng, double lat, double alt) {
        double[] gcj = MapUtils.wgs2gcj(lng, lat);
        mCurMapLngLat = new GeoPoint(gcj[1], gcj[0]);
        mAltitude = alt;

        resetBaiduMap();
    }

    public void show() {
        switch (mCurWin) {
            case WINDOW_TYPE_MAP:
                if (mJoystickLayout.getParent() != null) {
                    mWindowManager.removeView(mJoystickLayout);
                }
                if (mHistoryLayout.getParent() != null) {
                    mWindowManager.removeView(mHistoryLayout);
                }
                if (mMapLayout.getParent() == null) {
                    resetBaiduMap();
                    mWindowManager.addView(mMapLayout, mWindowParamCurrent);
                }
                break;
            case WINDOW_TYPE_HISTORY:
                if (mMapLayout.getParent() != null) {
                    mWindowManager.removeView(mMapLayout);
                }
                if (mJoystickLayout.getParent() != null) {
                    mWindowManager.removeView(mJoystickLayout);
                }
                fetchAllRecord();
                showHistory(mAllRecord);
                if (mHistoryLayout.getParent() == null) {
                    mWindowManager.addView(mHistoryLayout, mWindowParamCurrent);
                }
                break;
            case WINDOW_TYPE_JOYSTICK:
                if (mMapLayout.getParent() != null) {
                    mWindowManager.removeView(mMapLayout);
                }
                if (mHistoryLayout.getParent() != null) {
                    mWindowManager.removeView(mHistoryLayout);
                }
                if (mJoystickLayout.getParent() == null) {
                    mWindowManager.addView(mJoystickLayout, mWindowParamCurrent);
                }
                break;
        }
    }

    public void hide() {
        if (mMapLayout.getParent() != null) {
            mWindowManager.removeViewImmediate(mMapLayout);
        }

        if (mJoystickLayout.getParent() != null) {
            mWindowManager.removeViewImmediate(mJoystickLayout);
        }

        if (mHistoryLayout.getParent() != null) {
            mWindowManager.removeViewImmediate(mHistoryLayout);
        }
    }

    public void destroy() {
        sharedPreferences.unregisterOnSharedPreferenceChangeListener(mPrefListener);
        mMainHandler.removeCallbacksAndMessages(null);
        if (mTimer != null) {
            mTimer.cancel();
            mTimer.setListener(null);
        }
        mListener = null;

        if (mMapLayout.getParent() != null) {
            mWindowManager.removeViewImmediate(mMapLayout);
        }

        if (mJoystickLayout.getParent() != null) {
            mWindowManager.removeViewImmediate(mJoystickLayout);
        }

        if (mHistoryLayout.getParent() != null) {
            mWindowManager.removeViewImmediate(mHistoryLayout);
        }

        if (mMapView != null) {
            mMapView.onDetach();
        }
    }

    public void setListener(JoyStickClickListener mListener) {
        this.mListener = mListener;
    }

    private void initWindowManager() {
        mWindowManager = (WindowManager) mContext.getSystemService(Context.WINDOW_SERVICE);
        mWindowParamCurrent = new WindowManager.LayoutParams();
        mWindowParamCurrent.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        mWindowParamCurrent.format = PixelFormat.RGBA_8888;
        mWindowParamCurrent.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE      // 不添加这个将导致游戏无法启动（MIUI12）,添加之后导致键盘无法显示
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        mWindowParamCurrent.gravity = Gravity.START | Gravity.TOP;
        mWindowParamCurrent.width = WindowManager.LayoutParams.WRAP_CONTENT;
        mWindowParamCurrent.height = WindowManager.LayoutParams.WRAP_CONTENT;
        mWindowParamCurrent.x = 300;
        mWindowParamCurrent.y = 300;
    }

    @SuppressLint("InflateParams")
    private void initJoyStickView() {
        /* 移动计时器 */
        mTimer = new GoUtils.TimeCount(DivGo, DivGo);
        mTimer.setListener(new GoUtils.TimeCount.TimeCountListener() {
            @Override
            public void onTick(long millisUntilFinished) {

            }

            @Override
            public void onFinish() {
                double dtSec = DivGo / 1000.0;
                double effectiveSpeed = mSpeed * mR;
                disLng = effectiveSpeed * dtSec * Math.cos(Math.toRadians(mAngle)) / 1000.0;
                disLat = effectiveSpeed * dtSec * Math.sin(Math.toRadians(mAngle)) / 1000.0;
                float bearing = ((90.0F - (float) mAngle) % 360.0F + 360.0F) % 360.0F;
                if (mListener != null) {
                    mListener.onMoveInfo(effectiveSpeed, disLng, disLat, bearing);
                }
                mTimer.start();
            }
        });
        sharedPreferences.registerOnSharedPreferenceChangeListener(mPrefListener);
        mJoystickLayout = inflater.inflate(R.layout.joystick, null);

        /* 应用摇杆尺寸缩放 */
        applyJoystickScale();

        /* 整个摇杆拖动事件处理 */
        mJoystickLayout.setOnTouchListener(new JoyStickOnTouchListener());

        /* 位置按钮点击事件处理 */
        ImageButton btnPosition = mJoystickLayout.findViewById(R.id.joystick_position);
        btnPosition.setOnClickListener(v -> {
            if (mMapLayout.getParent() == null) {
                mCurWin = WINDOW_TYPE_MAP;
                show();
            }
        });

        /* 历史按钮点击事件处理 */
        ImageButton btnHistory = mJoystickLayout.findViewById(R.id.joystick_history);
        btnHistory.setOnClickListener(v -> {
            if (mHistoryLayout.getParent() == null) {
                mCurWin = WINDOW_TYPE_HISTORY;
                show();
            }
        });

        /* 三种移动速度档位按键（步行 / 跑步 / 骑行）实时读取设置并双向同步 ServiceGo */
        btnWalk = mJoystickLayout.findViewById(R.id.joystick_walk);
        btnRun = mJoystickLayout.findViewById(R.id.joystick_run);
        btnBike = mJoystickLayout.findViewById(R.id.joystick_bike);

        btnWalk.setOnClickListener(v -> selectSpeedMode(SPEED_MODE_WALK, true, true));
        btnRun.setOnClickListener(v -> selectSpeedMode(SPEED_MODE_RUN, true, true));
        btnBike.setOnClickListener(v -> selectSpeedMode(SPEED_MODE_BIKE, true, true));
        selectSpeedMode(SPEED_MODE_WALK, false, false);

        /* 路线移动模式专属：暂停/继续按钮 */
        mRouteToggleBtn = mJoystickLayout.findViewById(R.id.joystick_route_toggle);
        mRouteToggleIcon = mJoystickLayout.findViewById(R.id.iv_joystick_route_toggle);
        mRouteToggleText = mJoystickLayout.findViewById(R.id.tv_joystick_route_toggle);
        if (mRouteToggleBtn != null) {
            mRouteToggleBtn.setOnClickListener(v -> {
                if (mListener != null) {
                    mListener.onToggleRoutePause();
                }
            });
        }

        /* 方向键点击处理 */
        mRockerView = mJoystickLayout.findViewById(R.id.joystick_rocker);
        mRockerView.setListener(this::processDirection);

        /* 方向键点击处理 */
        mButtonView = mJoystickLayout.findViewById(R.id.joystick_button);
        mButtonView.setListener(this::processDirection);

        /* 这里用来决定摇杆类型 */
        applyJoystickType();
    }

    public void setSpeedMode(String speedModeKey) {
        if (speedModeKey == null) return;
        mMainHandler.post(() -> selectSpeedMode(speedModeKey, false, false));
    }

    /**
     * 更新悬浮窗路线暂停/继续按钮可见性与文案（仅在路线模式活跃时显示）
     */
    public void setRouteState(boolean active, boolean playing) {
        mMainHandler.post(() -> {
            if (mRouteToggleBtn == null) return;
            if (!active) {
                mRouteToggleBtn.setVisibility(GONE);
                return;
            }
            mRouteToggleBtn.setVisibility(VISIBLE);
            if (playing) {
                mRouteToggleBtn.setBackgroundResource(R.drawable.bg_joystick_pause_idle);
                if (mRouteToggleIcon != null) mRouteToggleIcon.setImageResource(R.drawable.ic_pause);
                if (mRouteToggleText != null) {
                    mRouteToggleText.setText("暂停");
                    mRouteToggleText.setTextColor(ContextCompat.getColor(mContext, R.color.colorPrimary));
                }
            } else {
                mRouteToggleBtn.setBackgroundResource(R.drawable.bg_joystick_pause_active);
                if (mRouteToggleIcon != null) mRouteToggleIcon.setImageResource(R.drawable.ic_play);
                if (mRouteToggleText != null) {
                    mRouteToggleText.setText("继续");
                    mRouteToggleText.setTextColor(ContextCompat.getColor(mContext, R.color.white));
                }
            }
        });
    }

    public String getSpeedModeKey() {
        return mSpeedModeKey;
    }

    public double getCurrentSpeedMps() {
        return mSpeed;
    }

    private void selectSpeedMode(String modeKey, boolean notifyListener, boolean showToast) {
        if (!SPEED_MODE_WALK.equals(modeKey) && !SPEED_MODE_RUN.equals(modeKey) && !SPEED_MODE_BIKE.equals(modeKey)) {
            modeKey = SPEED_MODE_WALK;
        }
        mSpeedModeKey = modeKey;
        mSpeed = readSpeedForMode(modeKey);

        int activeColor = getResources().getColor(R.color.colorAccent, mContext.getTheme());
        int idleColor = getResources().getColor(R.color.black, mContext.getTheme());
        if (btnWalk != null) btnWalk.setColorFilter(SPEED_MODE_WALK.equals(modeKey) ? activeColor : idleColor);
        if (btnRun != null) btnRun.setColorFilter(SPEED_MODE_RUN.equals(modeKey) ? activeColor : idleColor);
        if (btnBike != null) btnBike.setColorFilter(SPEED_MODE_BIKE.equals(modeKey) ? activeColor : idleColor);

        if (notifyListener && mListener != null) {
            mListener.onSpeedModeChanged(mSpeedModeKey, mSpeed);
        }
        if (showToast) {
            String label = SPEED_MODE_BIKE.equals(modeKey) ? "骑行"
                    : (SPEED_MODE_RUN.equals(modeKey) ? "跑步" : "步行");
            GoUtils.DisplayToast(mContext, String.format(Locale.US, "移动模式：%s (%.1f m/s)", label, mSpeed));
        }
    }

    private double readSpeedForMode(String modeKey) {
        String defaultStr;
        double fallback;
        if (SPEED_MODE_RUN.equals(modeKey)) {
            defaultStr = getResources().getString(R.string.setting_run_default);
            fallback = 3.6;
        } else if (SPEED_MODE_BIKE.equals(modeKey)) {
            defaultStr = getResources().getString(R.string.setting_bike_default);
            fallback = 10.0;
        } else {
            defaultStr = getResources().getString(R.string.setting_walk_default);
            fallback = 1.2;
        }
        try {
            double v = Double.parseDouble(sharedPreferences.getString(modeKey, defaultStr).trim());
            return Math.max(0.2, v);
        } catch (Exception e) {
            return fallback;
        }
    }

    private void applyJoystickScale() {
        if (mJoystickLayout == null) return;
        float joyScale = 1.0f;
        try {
            joyScale = Float.parseFloat(sharedPreferences.getString("setting_joystick_size", "1.0"));
        } catch (NumberFormatException ignored) {
            joyScale = 1.0f;
        }
        mJoystickLayout.setScaleX(joyScale);
        mJoystickLayout.setScaleY(joyScale);
    }

    private void applyJoystickType() {
        if (mRockerView == null || mButtonView == null) return;
        if ("0".equals(sharedPreferences.getString("setting_joystick_type", "0"))) {
            mRockerView.setVisibility(VISIBLE);
            mButtonView.setVisibility(GONE);
        } else {
            mRockerView.setVisibility(GONE);
            mButtonView.setVisibility(VISIBLE);
        }
    }

    private void processDirection(boolean auto, double angle, double r) {
        if (r <= 0) {
            mTimer.cancel();
            isMove = false;
            if (mListener != null) {
                float bearing = ((90.0F - (float) mAngle) % 360.0F + 360.0F) % 360.0F;
                mListener.onMoveInfo(0.0, 0.0, 0.0, bearing);
            }
        } else {
            mAngle = angle;
            mR = Math.min(1.0, Math.max(0.0, r));
            if (auto) {
                if (!isMove) {
                    mTimer.start();
                    isMove = true;
                }
            } else {
                mTimer.cancel();
                isMove = false;
                double dtSec = DivGo / 1000.0;
                double effectiveSpeed = mSpeed * mR;
                disLng = effectiveSpeed * dtSec * Math.cos(Math.toRadians(mAngle)) / 1000.0;
                disLat = effectiveSpeed * dtSec * Math.sin(Math.toRadians(mAngle)) / 1000.0;
                float bearing = ((90.0F - (float) mAngle) % 360.0F + 360.0F) % 360.0F;
                if (mListener != null) {
                    mListener.onMoveInfo(effectiveSpeed, disLng, disLat, bearing);
                }
            }
        }
    }

    private class JoyStickOnTouchListener implements OnTouchListener {
        private int x;
        private int y;

        @Override
        public boolean onTouch(View view, MotionEvent event) {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    x = (int) event.getRawX();
                    y = (int) event.getRawY();
                    break;
                case MotionEvent.ACTION_MOVE:
                    int nowX = (int) event.getRawX();
                    int nowY = (int) event.getRawY();
                    int movedX = nowX - x;
                    int movedY = nowY - y;
                    x = nowX;
                    y = nowY;

                    mWindowParamCurrent.x += movedX;
                    mWindowParamCurrent.y += movedY;
                    mWindowManager.updateViewLayout(view, mWindowParamCurrent);
                    break;
                case MotionEvent.ACTION_UP:
                    view.performClick();
                    break;
                default:
                    break;
            }
            return false;
        }
    }

    public interface JoyStickClickListener {
        void onMoveInfo(double speed, double disLng, double disLat, double angle);
        void onPositionInfo(double lng, double lat, double alt);
        void onSpeedModeChanged(String speedModeKey, double speedMps);
        void onToggleRoutePause();
    }


    @SuppressLint({"InflateParams", "ClickableViewAccessibility"})
    private void initJoyStickMapView() {
        mMapLayout = (FrameLayout) inflater.inflate(R.layout.joystick_map, null);
        mMapLayout.setOnTouchListener(new JoyStickOnTouchListener());

        mSearchList = mMapLayout.findViewById(R.id.map_search_list_view);
        mSearchLayout = mMapLayout.findViewById(R.id.map_search_linear);

        TextView tips = mMapLayout.findViewById(R.id.joystick_map_tips);
        SearchView mSearchView = mMapLayout.findViewById(R.id.joystick_map_searchView);
        mSearchView.setVisibility(GONE);

        ImageButton btnGo = mMapLayout.findViewById(R.id.btnGo);
        btnGo.setOnClickListener(v -> {
            mWindowParamCurrent.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
            mWindowManager.updateViewLayout(mMapLayout, mWindowParamCurrent);

            tips.setVisibility(VISIBLE);

            if (mMarkMapLngLat == null) {
                GoUtils.DisplayToast(mContext, getResources().getString(R.string.app_error_location));
            } else {
                if (mCurMapLngLat != mMarkMapLngLat) {
                    mCurMapLngLat = mMarkMapLngLat;
                    mMarkMapLngLat = null;

                    double[] wgs = MapUtils.gcj02towgs84(mCurMapLngLat.getLongitude(), mCurMapLngLat.getLatitude());
                    mListener.onPositionInfo(wgs[0], wgs[1], mAltitude);

                    resetBaiduMap();

                    GoUtils.DisplayToast(mContext, getResources().getString(R.string.app_location_ok));
                }
            }
        });
        btnGo.setColorFilter(getResources().getColor(R.color.colorAccent, mContext.getTheme()));

        ImageButton btnClose = mMapLayout.findViewById(R.id.map_close);
        btnClose.setOnClickListener(v -> {
            mWindowParamCurrent.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;

            tips.setVisibility(VISIBLE);
            mSearchLayout.setVisibility(GONE);

            mCurWin = WINDOW_TYPE_JOYSTICK;
            show();
        });

        ImageButton btnBack = mMapLayout.findViewById(R.id.btnBack);
        btnBack.setOnClickListener(v -> resetBaiduMap());
        btnBack.setColorFilter(getResources().getColor(R.color.colorAccent, mContext.getTheme()));

        initBaiduMap();
    }

    private void initBaiduMap() {
        mMapView = mMapLayout.findViewById(R.id.map_joystick);
        mMapView.setTileSource(MapTileSources.GAODE_NORMAL);
        mMapView.setMultiTouchControls(true);
        mMapView.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.NEVER);
        mMapView.getController().setZoom(16.0);

        MapEventsOverlay eventsOverlay = new MapEventsOverlay(new MapEventsReceiver() {
            @Override
            public boolean singleTapConfirmedHelper(GeoPoint p) {
                markBaiduMap(p);
                return true;
            }

            @Override
            public boolean longPressHelper(GeoPoint p) {
                markBaiduMap(p);
                return true;
            }
        });
        mMapView.getOverlays().add(0, eventsOverlay);
    }

    private void resetBaiduMap() {
        if (mMapView == null || mCurMapLngLat == null) return;
        if (mJoyMarker == null) {
            mJoyMarker = new Marker(mMapView);
            mJoyMarker.setIcon(ContextCompat.getDrawable(mContext, R.drawable.ic_map_pin));
            mJoyMarker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
            mJoyMarker.setInfoWindow(null);
            mMapView.getOverlays().add(mJoyMarker);
        }
        mJoyMarker.setPosition(mCurMapLngLat);
        mMapView.getController().setZoom(16.0);
        mMapView.getController().animateTo(mCurMapLngLat);
        mMapView.invalidate();
    }

    private void markBaiduMap(GeoPoint pt) {
        if (mMapView == null || pt == null) return;
        mMarkMapLngLat = pt;
        if (mJoyMarker == null) {
            mJoyMarker = new Marker(mMapView);
            mJoyMarker.setIcon(ContextCompat.getDrawable(mContext, R.drawable.ic_map_pin));
            mJoyMarker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
            mJoyMarker.setInfoWindow(null);
            mMapView.getOverlays().add(mJoyMarker);
        }
        mJoyMarker.setPosition(pt);
        mMapView.getController().animateTo(pt);
        mMapView.invalidate();
    }


    @SuppressLint({"InflateParams", "ClickableViewAccessibility"})
    private void initHistoryView() {
        mHistoryLayout = (FrameLayout)inflater.inflate(R.layout.joystick_history, null);
        mHistoryLayout.setOnTouchListener(new JoyStickOnTouchListener());

        TextView tips = mHistoryLayout.findViewById(R.id.joystick_his_tips);
        SearchView mSearchView = mHistoryLayout.findViewById(R.id.joystick_his_searchView);
        mSearchView.setOnSearchClickListener(v -> {
            tips.setVisibility(GONE);

            // 特殊处理：这里让搜索框获取焦点，以显示输入法
            mWindowParamCurrent.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
            mWindowManager.updateViewLayout(mHistoryLayout, mWindowParamCurrent);
        });
        mSearchView.setOnCloseListener(() -> {
            tips.setVisibility(VISIBLE);

            // 关闭时清除焦点
            mWindowParamCurrent.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
            mWindowManager.updateViewLayout(mHistoryLayout, mWindowParamCurrent);

            return false;       /* 这里必须返回false，否则需要自行处理搜索框的折叠 */
        });
        mSearchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {// 当点击搜索按钮时触发该方法
                return false;
            }

            @Override
            public boolean onQueryTextChange(String newText) {// 当搜索内容改变时触发该方法
                if (TextUtils.isEmpty(newText)) {
                    showHistory(mAllRecord);
                } else {
                    List<Map<String, Object>> searchRet = new ArrayList<>();
                    for (int i = 0; i < mAllRecord.size(); i++){
                        if (mAllRecord.get(i).toString().indexOf(newText) > 0){
                            searchRet.add(mAllRecord.get(i));
                        }
                    }

                    if (searchRet.size() > 0) {
                        showHistory(searchRet);
                    } else {
                        GoUtils.DisplayToast(mContext, getResources().getString(R.string.app_search_null));
                        showHistory(mAllRecord);
                    }
                }

                return false;
            }
        });

        noRecordText = mHistoryLayout.findViewById(R.id.joystick_his_record_no_textview);
        mRecordListView = mHistoryLayout.findViewById(R.id.joystick_his_record_list_view);
        mRecordListView.setOnItemClickListener((adapterView, view, i, l) -> {
            mWindowParamCurrent.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
            mWindowManager.updateViewLayout(mHistoryLayout, mWindowParamCurrent);

            mSearchView.clearFocus();
            mSearchView.onActionViewCollapsed();
            tips.setVisibility(VISIBLE);

            if (i < 0 || i >= mDisplayedRecord.size()) return;
            Map<String, Object> rec = mDisplayedRecord.get(i);
            Object lngObj = rec.get(HistoryActivity.KEY_WGS_LNG);
            Object latObj = rec.get(HistoryActivity.KEY_WGS_LAT);
            if (!(lngObj instanceof Double) || !(latObj instanceof Double)) return;
            double wgsLng = (Double) lngObj;
            double wgsLat = (Double) latObj;

            if (mListener != null) {
                mListener.onPositionInfo(wgsLng, wgsLat, mAltitude);
            }

            double[] gcj = MapUtils.wgs2gcj(wgsLng, wgsLat);
            mCurMapLngLat = new GeoPoint(gcj[1], gcj[0]);

            GoUtils.DisplayToast(mContext, getResources().getString(R.string.app_location_ok));
        });

        fetchAllRecord();

        showHistory(mAllRecord);

        ImageButton btnClose = mHistoryLayout.findViewById(R.id.joystick_his_close);
        btnClose.setOnClickListener(v -> {
            // 关闭时清除焦点
            mWindowParamCurrent.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;

            mSearchView.clearFocus();
            mSearchView.onActionViewCollapsed();
            tips.setVisibility(VISIBLE);

            mCurWin = WINDOW_TYPE_JOYSTICK;
            show();
        });
    }

    private void fetchAllRecord() {
        mAllRecord.clear();
        SQLiteDatabase mHistoryLocationDB = null;
        try {
            DataBaseHistoryLocation hisLocDBHelper = new DataBaseHistoryLocation(mContext.getApplicationContext());
            mHistoryLocationDB = hisLocDBHelper.getReadableDatabase();

            try (Cursor cursor = mHistoryLocationDB.query(DataBaseHistoryLocation.TABLE_NAME, null,
                    DataBaseHistoryLocation.DB_COLUMN_ID + " > ?", new String[]{"0"},
                    null, null,
                    DataBaseHistoryLocation.DB_COLUMN_PINNED + " DESC, " + DataBaseHistoryLocation.DB_COLUMN_TIMESTAMP + " DESC",
                    null)) {
                while (cursor.moveToNext()) {
                    Map<String, Object> item = new HashMap<>();
                    int ID = cursor.getInt(0);
                    String Location = cursor.getString(1);
                    String Longitude = cursor.getString(2);
                    String Latitude = cursor.getString(3);
                    long TimeStamp = cursor.getLong(4);
                    String BD09Longitude = cursor.getString(5);
                    String BD09Latitude = cursor.getString(6);
                    double doubleLongitude = BigDecimal.valueOf(Double.parseDouble(Longitude)).setScale(11, RoundingMode.HALF_UP).doubleValue();
                    double doubleLatitude = BigDecimal.valueOf(Double.parseDouble(Latitude)).setScale(11, RoundingMode.HALF_UP).doubleValue();
                    double doubleBDLongitude = BigDecimal.valueOf(Double.parseDouble(BD09Longitude)).setScale(11, RoundingMode.HALF_UP).doubleValue();
                    double doubleBDLatitude = BigDecimal.valueOf(Double.parseDouble(BD09Latitude)).setScale(11, RoundingMode.HALF_UP).doubleValue();
                    item.put(HistoryActivity.KEY_ID, Integer.toString(ID));
                    item.put(HistoryActivity.KEY_LOCATION, Location);
                    item.put(HistoryActivity.KEY_TIME, GoUtils.timeStamp2Date(Long.toString(TimeStamp)));
                    item.put(HistoryActivity.KEY_LNG_LAT_WGS, "[经度:" + doubleLongitude + " 纬度:" + doubleLatitude + "]");
                    item.put(HistoryActivity.KEY_LNG_LAT_CUSTOM, "[经度:" + doubleBDLongitude + " 纬度:" + doubleBDLatitude + "]");
                    item.put(HistoryActivity.KEY_WGS_LNG, doubleLongitude);
                    item.put(HistoryActivity.KEY_WGS_LAT, doubleLatitude);
                    mAllRecord.add(item);
                }
            }
        } catch (Exception e) {
            Log.e("JOYSTICK", "ERROR - fetchAllRecord");
        } finally {
            if (mHistoryLocationDB != null) mHistoryLocationDB.close();
        }
    }

    private void showHistory(List<Map<String, Object>> list) {
        mDisplayedRecord = list;
        if (list.size() == 0) {
            mRecordListView.setVisibility(View.GONE);
            noRecordText.setVisibility(View.VISIBLE);
        } else {
            noRecordText.setVisibility(View.GONE);
            mRecordListView.setVisibility(View.VISIBLE);

            try {
                SimpleAdapter simAdapt = new SimpleAdapter(
                        mContext,
                        list,
                        R.layout.history_item,
                        new String[]{HistoryActivity.KEY_ID, HistoryActivity.KEY_LOCATION, HistoryActivity.KEY_TIME, HistoryActivity.KEY_LNG_LAT_WGS, HistoryActivity.KEY_LNG_LAT_CUSTOM}, // 与下面数组元素要一一对应
                        new int[]{R.id.LocationID, R.id.LocationText, R.id.TimeText, R.id.WGSLatLngText, R.id.BDLatLngText});
                mRecordListView.setAdapter(simAdapt);
            } catch (Exception e) {
                Log.e("JOYSTICK", "ERROR - showHistory");
            }
        }
    }
}