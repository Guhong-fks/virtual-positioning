package com.zcshou.gogogo;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.SimpleAdapter;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.preference.PreferenceManager;

import com.elvishew.xlog.XLog;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.navigation.NavigationView;
import com.google.android.material.snackbar.Snackbar;
import com.zcshou.database.DataBaseHistoryLocation;
import com.zcshou.database.DataBaseHistorySearch;
import com.zcshou.database.DataBaseRoute;
import com.zcshou.database.RoutePoint;
import com.zcshou.service.ServiceGo;
import com.zcshou.utils.GoUtils;
import com.zcshou.utils.MapMarkerFactory;
import com.zcshou.utils.MapTileSources;
import com.zcshou.utils.MapUtils;
import com.zcshou.utils.RouteUtils;
import com.zcshou.utils.ShareUtils;

import org.json.JSONArray;
import org.json.JSONObject;
import org.osmdroid.api.IMapController;
import org.osmdroid.events.MapEventsReceiver;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.MapEventsOverlay;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;

import java.io.File;
import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class MainActivity extends BaseActivity {
    public static final String POI_NAME = "KEY_NAME";
    public static final String POI_ADDRESS = "KEY_ADDRESS";
    public static final String POI_LONGITUDE = "KEY_LONGITUDE";
    public static final String POI_LATITUDE = "KEY_LATITUDE";
    public static final String LAT_MSG_ID = "LAT_VALUE";
    public static final String LNG_MSG_ID = "LNG_VALUE";
    public static final String ALT_MSG_ID = "ALT_VALUE";

    private static final int PAGE_SINGLE = 0;
    private static final int PAGE_ROUTE = 1;
    private static final int PAGE_SETTINGS = 2;

    private static MainActivity sInstance;

    private SharedPreferences sharedPreferences;
    private OkHttpClient mOkHttpClient;
    private DrawerLayout mDrawerLayout;

    // 3-Page Navigation UI
    private int mCurrentPage = PAGE_SINGLE;
    private FrameLayout mMapWorkspaceContainer;
    private View mSettingsPageContainer;
    private View mSinglePointCard;
    private View mRouteControlCard;
    private BottomNavigationView mBottomNav;

    // Floating Search Bar & Map Layer
    private EditText mEtMapSearch;
    private TextView mTvTopStatusPill;
    private View mSearchCard;
    private ListView mSearchList;
    private boolean mIsSatelliteMap = false;

    // Single-point UI controls
    private TextView mTvSingleStatus;
    private TextView mTvSinglePlace;
    private TextView mTvSingleCoords;
    private MaterialButton mBtnSingleStart;
    private MaterialButton mBtnSingleStop;

    // osmdroid MapView & Overlays
    private MapView mMapView;
    private IMapController mMapController;
    private Marker mSelectedMarker;
    private Marker mLivePositionMarker;
    private final List<Marker> mRouteMarkers = new ArrayList<>();
    private Polyline mRoutePolyline;

    // Selected single-point coordinates (WGS84)
    private double mSelectedWgsLat = Double.NaN;
    private double mSelectedWgsLng = Double.NaN;
    private String mSelectedName = "";

    // Live simulated coordinates (WGS84)
    private double mLiveWgsLat = Double.NaN;
    private double mLiveWgsLng = Double.NaN;
    private boolean mFollowCamera = true;

    // Mock location service
    private boolean isMockServStart = false;
    private ServiceGo.ServiceGoBinder mServiceBinder;
    private ServiceConnection mConnection;

    // Databases
    private SQLiteDatabase mLocationHistoryDB;
    private SQLiteDatabase mSearchHistoryDB;
    private DataBaseRoute mRouteDb;

    // Route editing & playback UI
    private boolean mPendingStartRoute = false;
    private final List<RoutePoint> mCurrentRoutePoints = new ArrayList<>();
    private TextView mTvRouteNodes;
    private TextView mTvRouteDist;
    private TextView mTvRouteEta;
    private TextView mTvRouteTelemetry;
    private TextView mTvFollowCamera;
    private ProgressBar mProgressRoute;
    private MaterialButton mBtnRoutePlay;
    private MaterialButton mBtnRouteStop;
    private TextView mBtnSpeedWalk;
    private TextView mBtnSpeedRun;
    private TextView mBtnSpeedBike;
    private String mActiveSpeedKey = "setting_walk";

    private final ServiceGo.LocationUpdateListener mLiveLocationListener =
            (wgsLat, wgsLng, alt, bearing, speedMps, routeProgress, routePlaying) -> runOnUiThread(() -> {
                mLiveWgsLat = wgsLat;
                mLiveWgsLng = wgsLng;
                updateLivePositionMarker(wgsLat, wgsLng, bearing);

                if (mCurrentPage == PAGE_ROUTE) {
                    int pct = (int) Math.round(routeProgress * 100.0);
                    if (mProgressRoute != null) {
                        mProgressRoute.setProgress((int) Math.round(routeProgress * 1000.0));
                    }
                    if (mTvRouteTelemetry != null) {
                        mTvRouteTelemetry.setText(String.format(Locale.US,
                                "%s %d%% · %.1fm/s · %.5f, %.5f",
                                routePlaying ? "移动中" : "已定位", pct, speedMps, wgsLat, wgsLng));
                    }
                    if (mBtnRoutePlay != null) {
                        mBtnRoutePlay.setText(routePlaying ? "暂停移动" : "开始移动");
                    }
                    if (mBtnRouteStop != null) {
                        mBtnRouteStop.setVisibility(isMockServStart ? View.VISIBLE : View.GONE);
                    }
                    if (routePlaying && mFollowCamera && mMapController != null) {
                        double[] gcj = MapUtils.wgs2gcj(wgsLng, wgsLat);
                        mMapController.animateTo(new GeoPoint(gcj[1], gcj[0]));
                    }
                }
            });

    private final ActivityResultLauncher<Intent> mRouteActivityLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    String json = result.getData().getStringExtra(RouteActivity.EXTRA_ROUTE_POINTS_JSON);
                    String name = result.getData().getStringExtra(RouteActivity.EXTRA_ROUTE_NAME);
                    List<RoutePoint> pts = DataBaseRoute.deserializePoints(json);
                    if (!pts.isEmpty()) {
                        mCurrentRoutePoints.clear();
                        mCurrentRoutePoints.addAll(pts);
                        switchToPage(PAGE_ROUTE);
                        if (mBottomNav != null) mBottomNav.setSelectedItemId(R.id.tab_route);
                        renderRouteOnMap();
                        RoutePoint first = pts.get(0);
                        centerMapOnWgs(first.lat, first.lng, 16.0);
                        GoUtils.DisplayToast(this, "已加载路线: " + (name != null ? name : ""));
                    }
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sInstance = this;
        setContentView(R.layout.activity_main);

        mDrawerLayout = findViewById(R.id.drawer_layout);
        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);
        mOkHttpClient = new OkHttpClient();

        XLog.i("MainActivity: onCreate (Pro 3-Page HUD + Live Moving Puck)");

        if (savedInstanceState == null) {
            getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.settings_fragment_host, new FragmentSettings())
                    .commit();
        }

        initNavigationView();
        initBottomNavigation();
        initFloatingSearchBar();
        initMap();
        initMapButtons();
        initSinglePointControls();
        initRouteControls();
        initStoreHistory();

        mConnection = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                mServiceBinder = (ServiceGo.ServiceGoBinder) service;
                mServiceBinder.setLocationUpdateListener(mLiveLocationListener);
                if (mPendingStartRoute) {
                    mPendingStartRoute = false;
                    startCurrentRoutePlayback();
                }
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                mServiceBinder = null;
            }
        };

        switchToPage(PAGE_SINGLE);
        moveToLastKnownLocation();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mMapView != null) mMapView.onResume();
        updateSpeedButtonLabels();
        updateStatusIndicators();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mMapView != null) mMapView.onPause();
    }

    @Override
    protected void onDestroy() {
        sInstance = null;
        if (mServiceBinder != null) {
            mServiceBinder.setLocationUpdateListener(null);
        }
        if (isMockServStart) {
            try {
                unbindService(mConnection);
            } catch (Exception ignored) {}
            stopService(new Intent(MainActivity.this, ServiceGo.class));
        }
        if (mLocationHistoryDB != null) mLocationHistoryDB.close();
        if (mSearchHistoryDB != null) mSearchHistoryDB.close();
        if (mRouteDb != null) mRouteDb.close();
        super.onDestroy();
    }

    private void initFloatingSearchBar() {
        mEtMapSearch = findViewById(R.id.et_map_search);
        mTvTopStatusPill = findViewById(R.id.tv_top_status_pill);
        mSearchCard = findViewById(R.id.search_linear);
        mSearchList = findViewById(R.id.search_list_view);

        findViewById(R.id.btn_open_drawer).setOnClickListener(
                v -> mDrawerLayout.openDrawer(GravityCompat.START));

        mEtMapSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                String q = mEtMapSearch.getText().toString().trim();
                if (!q.isEmpty()) {
                    hideKeyboard(mEtMapSearch);
                    saveSearchHistory(q);
                    performNominatimSearch(q);
                }
                return true;
            }
            return false;
        });
    }

    private void hideKeyboard(View v) {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
        }
    }

    private void initBottomNavigation() {
        mMapWorkspaceContainer = findViewById(R.id.map_workspace_container);
        mSettingsPageContainer = findViewById(R.id.settings_page_container);
        mSinglePointCard = findViewById(R.id.single_point_card);
        mRouteControlCard = findViewById(R.id.route_control_panel);
        mBottomNav = findViewById(R.id.bottom_navigation);

        mBottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.tab_single) {
                switchToPage(PAGE_SINGLE);
                return true;
            } else if (id == R.id.tab_route) {
                switchToPage(PAGE_ROUTE);
                return true;
            } else if (id == R.id.tab_settings) {
                switchToPage(PAGE_SETTINGS);
                return true;
            }
            return false;
        });
    }

    private void switchToPage(int page) {
        mCurrentPage = page;
        if (mSearchCard != null) mSearchCard.setVisibility(View.GONE);
        if (page == PAGE_SINGLE) {
            mMapWorkspaceContainer.setVisibility(View.VISIBLE);
            mSettingsPageContainer.setVisibility(View.GONE);
            mSinglePointCard.setVisibility(View.VISIBLE);
            mRouteControlCard.setVisibility(View.GONE);
            clearRouteOverlays();
            restoreSingleMarker();
            ensureLiveMarkerOnTop();
        } else if (page == PAGE_ROUTE) {
            mMapWorkspaceContainer.setVisibility(View.VISIBLE);
            mSettingsPageContainer.setVisibility(View.GONE);
            mSinglePointCard.setVisibility(View.GONE);
            mRouteControlCard.setVisibility(View.VISIBLE);
            hideSingleMarker();
            updateSpeedButtonLabels();
            renderRouteOnMap();
            ensureLiveMarkerOnTop();
        } else {
            mMapWorkspaceContainer.setVisibility(View.GONE);
            mSettingsPageContainer.setVisibility(View.VISIBLE);
        }
        updateStatusIndicators();
    }

    private void initNavigationView() {
        NavigationView navView = findViewById(R.id.nav_view);
        navView.setNavigationItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.nav_history) {
                startActivity(new Intent(MainActivity.this, HistoryActivity.class));
            } else if (id == R.id.nav_routes) {
                mRouteActivityLauncher.launch(new Intent(MainActivity.this, RouteActivity.class));
            } else if (id == R.id.nav_settings) {
                if (mBottomNav != null) mBottomNav.setSelectedItemId(R.id.tab_settings);
            } else if (id == R.id.nav_dev) {
                if (!GoUtils.isDeveloperOptionsEnabled(this)) {
                    GoUtils.DisplayToast(this, getString(R.string.app_error_dev));
                } else {
                    try {
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
                    } catch (Exception e) {
                        GoUtils.DisplayToast(this, getString(R.string.app_error_dev));
                    }
                }
            } else if (id == R.id.nav_feedback) {
                File file = new File(getExternalFilesDir("Logs"), GoApplication.LOG_FILE_NAME);
                ShareUtils.shareFile(this, file, item.getTitle().toString());
            } else if (id == R.id.nav_contact) {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Guhong-fks/virtual-positioning")));
            }
            mDrawerLayout.closeDrawer(GravityCompat.START);
            return true;
        });

        View headerView = navView.getHeaderView(0);
        TextView appVersion = headerView.findViewById(R.id.app_version);
        appVersion.setText(GoUtils.getVersionName(this));
    }

    private void initMap() {
        mMapView = findViewById(R.id.bdMapView);
        mMapView.setTileSource(MapTileSources.GAODE_NORMAL);
        mMapView.setMultiTouchControls(true);
        mMapView.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.NEVER);
        mMapController = mMapView.getController();
        mMapController.setZoom(15.5);

        double[] defaultGcj = MapUtils.wgs2gcj(116.397499, 39.908722);
        mMapController.setCenter(new GeoPoint(defaultGcj[1], defaultGcj[0]));

        MapEventsOverlay eventsOverlay = new MapEventsOverlay(new MapEventsReceiver() {
            @Override
            public boolean singleTapConfirmedHelper(GeoPoint p) {
                if (mSearchCard != null && mSearchCard.getVisibility() == View.VISIBLE) {
                    mSearchCard.setVisibility(View.GONE);
                }
                double[] wgs = MapUtils.gcj02towgs84(p.getLongitude(), p.getLatitude());
                if (mCurrentPage == PAGE_ROUTE) {
                    addRouteWaypointWgs(wgs[1], wgs[0]);
                } else if (mCurrentPage == PAGE_SINGLE) {
                    selectWgsPoint(wgs[1], wgs[0], String.format(Locale.US, "地图选点 (%.4f, %.4f)", wgs[1], wgs[0]));
                }
                return true;
            }

            @Override
            public boolean longPressHelper(GeoPoint p) {
                double[] wgs = MapUtils.gcj02towgs84(p.getLongitude(), p.getLatitude());
                if (mCurrentPage == PAGE_SINGLE) {
                    selectWgsPoint(wgs[1], wgs[0], String.format(Locale.US, "地图选点 (%.4f, %.4f)", wgs[1], wgs[0]));
                }
                copyCoordsToClipboard(wgs[1], wgs[0]);
                return true;
            }
        });
        mMapView.getOverlays().add(0, eventsOverlay);
    }

    private void initMapButtons() {
        ImageButton layerBtn = findViewById(R.id.btn_map_layer);
        layerBtn.setOnClickListener(v -> {
            mIsSatelliteMap = !mIsSatelliteMap;
            mMapView.setTileSource(mIsSatelliteMap ? MapTileSources.GAODE_SATELLITE : MapTileSources.GAODE_NORMAL);
            mMapView.invalidate();
            GoUtils.DisplayToast(this, mIsSatelliteMap ? "已切换为卫星影像图" : "已切换为标准矢量图");
        });

        findViewById(R.id.cur_position).setOnClickListener(v -> {
            if (isMockServStart && !Double.isNaN(mLiveWgsLat) && !Double.isNaN(mLiveWgsLng)) {
                centerMapOnWgs(mLiveWgsLat, mLiveWgsLng, 16.5);
            } else {
                moveToLastKnownLocation();
            }
        });

        findViewById(R.id.zoom_in).setOnClickListener(v -> mMapController.zoomIn());
        findViewById(R.id.zoom_out).setOnClickListener(v -> mMapController.zoomOut());
    }

    private void initSinglePointControls() {
        mTvSingleStatus = findViewById(R.id.tv_single_status);
        mTvSinglePlace = findViewById(R.id.tv_single_place);
        mTvSingleCoords = findViewById(R.id.tv_single_coords);
        mBtnSingleStart = findViewById(R.id.btn_single_start);
        mBtnSingleStop = findViewById(R.id.btn_single_stop);

        findViewById(R.id.btn_single_history).setOnClickListener(
                v -> startActivity(new Intent(MainActivity.this, HistoryActivity.class)));
        findViewById(R.id.input_pos).setOnClickListener(v -> showInputLocationDialog());
        findViewById(R.id.btn_copy_coords).setOnClickListener(v -> {
            if (!Double.isNaN(mSelectedWgsLat) && !Double.isNaN(mSelectedWgsLng)) {
                copyCoordsToClipboard(mSelectedWgsLat, mSelectedWgsLng);
            } else if (!Double.isNaN(mLiveWgsLat) && !Double.isNaN(mLiveWgsLng)) {
                copyCoordsToClipboard(mLiveWgsLat, mLiveWgsLng);
            } else {
                GoUtils.DisplayToast(this, "请先选择坐标点");
            }
        });

        mBtnSingleStart.setOnClickListener(this::doStartOrMoveSingleLocation);
        mBtnSingleStop.setOnClickListener(v -> {
            if (isMockServStart) {
                stopGoLocation();
                Snackbar.make(v, "模拟定位已停止", Snackbar.LENGTH_SHORT).show();
                updateStatusIndicators();
            }
        });
        updateStatusIndicators();
    }

    private void copyCoordsToClipboard(double lat, double lng) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("WGS84", String.format(Locale.US, "%.6f, %.6f", lat, lng)));
            GoUtils.DisplayToast(this, getString(R.string.app_location_copy));
        }
    }

    private void updateStatusIndicators() {
        if (mTvTopStatusPill != null) {
            if (isMockServStart) {
                mTvTopStatusPill.setText("● 运行中");
                mTvTopStatusPill.setBackgroundResource(R.drawable.bg_pill_status_active);
                mTvTopStatusPill.setTextColor(Color.parseColor("#059669"));
            } else {
                mTvTopStatusPill.setText("● 待机");
                mTvTopStatusPill.setBackgroundResource(R.drawable.bg_pill_status_idle);
                mTvTopStatusPill.setTextColor(Color.parseColor("#64748B"));
            }
        }

        if (mTvSingleStatus != null) {
            boolean hasPoint = !Double.isNaN(mSelectedWgsLat) && !Double.isNaN(mSelectedWgsLng);
            if (isMockServStart) {
                mTvSingleStatus.setText("● 定位运行中");
                mTvSingleStatus.setBackgroundResource(R.drawable.bg_pill_status_active);
                mTvSingleStatus.setTextColor(Color.parseColor("#059669"));
                mBtnSingleStart.setText(hasPoint ? "传送到选中位置" : "更新模拟位置");
                mBtnSingleStop.setVisibility(View.VISIBLE);
            } else {
                mTvSingleStatus.setText("单点选点");
                mTvSingleStatus.setBackgroundResource(R.drawable.bg_pill_status_idle);
                mTvSingleStatus.setTextColor(Color.parseColor("#0F766E"));
                mBtnSingleStart.setText("启动单点定位");
                mBtnSingleStop.setVisibility(View.GONE);
            }
            if (hasPoint) {
                mTvSinglePlace.setText(TextUtils.isEmpty(mSelectedName) ? "已选目标点" : mSelectedName);
                mTvSingleCoords.setText(String.format(Locale.US, "WGS84: %.6f, %.6f", mSelectedWgsLat, mSelectedWgsLng));
            } else {
                mTvSinglePlace.setText("轻触地图任意位置选点");
                mTvSingleCoords.setText("WGS84: -- , --");
            }
        }

        if (mBtnRouteStop != null) {
            mBtnRouteStop.setVisibility(isMockServStart ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * Renders or updates the live moving position puck (radar halo + directional arrow) on the map.
     */
    private void updateLivePositionMarker(double wgsLat, double wgsLng, float bearingDeg) {
        if (mMapView == null) return;
        double[] gcj = MapUtils.wgs2gcj(wgsLng, wgsLat);
        GeoPoint gp = new GeoPoint(gcj[1], gcj[0]);
        if (mLivePositionMarker == null) {
            mLivePositionMarker = new Marker(mMapView);
            mLivePositionMarker.setIcon(ContextCompat.getDrawable(this, R.drawable.ic_live_location_puck));
            mLivePositionMarker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
            mLivePositionMarker.setFlat(true);
            mLivePositionMarker.setInfoWindow(null);
        }
        mLivePositionMarker.setPosition(gp);
        // osmdroid Marker rotation is counter-clockwise; negate geographic clockwise bearing
        mLivePositionMarker.setRotation(-bearingDeg);
        ensureLiveMarkerOnTop();
        mMapView.invalidate();
    }

    private void ensureLiveMarkerOnTop() {
        if (mMapView == null || mLivePositionMarker == null) return;
        mMapView.getOverlays().remove(mLivePositionMarker);
        if (isMockServStart || !Double.isNaN(mLiveWgsLat)) {
            mMapView.getOverlays().add(mLivePositionMarker);
        }
    }

    private void removeLivePositionMarker() {
        if (mMapView != null && mLivePositionMarker != null) {
            mMapView.getOverlays().remove(mLivePositionMarker);
            mMapView.invalidate();
        }
        mLiveWgsLat = Double.NaN;
        mLiveWgsLng = Double.NaN;
    }

    @SuppressLint("MissingPermission")
    private void moveToLastKnownLocation() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return;
            Location loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (loc == null) loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            if (loc != null) {
                centerMapOnWgs(loc.getLatitude(), loc.getLongitude(), 16.0);
            }
        } catch (Exception e) {
            XLog.e("MainActivity: moveToLastKnownLocation error");
        }
    }

    private void centerMapOnWgs(double wgsLat, double wgsLng, double zoom) {
        double[] gcj = MapUtils.wgs2gcj(wgsLng, wgsLat);
        mMapController.setZoom(zoom);
        mMapController.animateTo(new GeoPoint(gcj[1], gcj[0]));
    }

    private void selectWgsPoint(double wgsLat, double wgsLng, String name) {
        mSelectedWgsLat = wgsLat;
        mSelectedWgsLng = wgsLng;
        mSelectedName = name != null ? name : "";
        restoreSingleMarker();
        updateStatusIndicators();
    }

    private void restoreSingleMarker() {
        if (mMapView == null || Double.isNaN(mSelectedWgsLat) || Double.isNaN(mSelectedWgsLng)) return;
        double[] gcj = MapUtils.wgs2gcj(mSelectedWgsLng, mSelectedWgsLat);
        GeoPoint gp = new GeoPoint(gcj[1], gcj[0]);
        if (mSelectedMarker == null) {
            mSelectedMarker = new Marker(mMapView);
            mSelectedMarker.setIcon(ContextCompat.getDrawable(this, R.drawable.ic_map_pin));
            mSelectedMarker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
            mSelectedMarker.setInfoWindow(null);
        }
        if (!mMapView.getOverlays().contains(mSelectedMarker)) {
            mMapView.getOverlays().add(mSelectedMarker);
        }
        mSelectedMarker.setPosition(gp);
        mMapView.invalidate();
    }

    private void hideSingleMarker() {
        if (mMapView != null && mSelectedMarker != null) {
            mMapView.getOverlays().remove(mSelectedMarker);
            mMapView.invalidate();
        }
    }

    private void doStartOrMoveSingleLocation(View v) {
        if (!GoUtils.isGpsOpened(this)) {
            GoUtils.showEnableGpsDialog(this);
            return;
        }
        if (!Settings.canDrawOverlays(getApplicationContext())) {
            GoUtils.showEnableFloatWindowDialog(this);
            return;
        }
        if (!GoUtils.isAllowMockLocation(this)) {
            GoUtils.showEnableMockLocationDialog(this);
            return;
        }
        if (Double.isNaN(mSelectedWgsLat) || Double.isNaN(mSelectedWgsLng)) {
            Snackbar.make(v, "请先轻触地图选择目标位置", Snackbar.LENGTH_SHORT).show();
            return;
        }

        if (isMockServStart) {
            double alt = parseDouble(sharedPreferences.getString("setting_altitude", "55.0"), 55.0);
            if (mServiceBinder != null) {
                mServiceBinder.setPosition(mSelectedWgsLng, mSelectedWgsLat, alt);
            }
            updateLivePositionMarker(mSelectedWgsLat, mSelectedWgsLng, 0f);
            recordWgsLocation(mSelectedWgsLng, mSelectedWgsLat, mSelectedName);
            Snackbar.make(v, "已传送到新位置", Snackbar.LENGTH_SHORT).show();
        } else {
            startGoLocation(mSelectedWgsLat, mSelectedWgsLng);
            updateLivePositionMarker(mSelectedWgsLat, mSelectedWgsLng, 0f);
            recordWgsLocation(mSelectedWgsLng, mSelectedWgsLat, mSelectedName);
            Snackbar.make(v, "单点模拟定位已启动", Snackbar.LENGTH_SHORT).show();
        }
        updateStatusIndicators();
    }

    private void startGoLocation(double wgsLat, double wgsLng) {
        double alt = parseDouble(sharedPreferences.getString("setting_altitude", "55.0"), 55.0);
        Intent serviceGoIntent = new Intent(MainActivity.this, ServiceGo.class);
        serviceGoIntent.putExtra(LNG_MSG_ID, wgsLng);
        serviceGoIntent.putExtra(LAT_MSG_ID, wgsLat);
        serviceGoIntent.putExtra(ALT_MSG_ID, alt);
        startForegroundService(serviceGoIntent);
        bindService(serviceGoIntent, mConnection, BIND_AUTO_CREATE);
        isMockServStart = true;
        updateStatusIndicators();
    }

    private void stopGoLocation() {
        if (mServiceBinder != null) {
            mServiceBinder.setLocationUpdateListener(null);
            mServiceBinder.stopRoute();
        }
        try {
            unbindService(mConnection);
        } catch (Exception ignored) {}
        stopService(new Intent(MainActivity.this, ServiceGo.class));
        isMockServStart = false;
        removeLivePositionMarker();
        if (mBtnRoutePlay != null) mBtnRoutePlay.setText("开始移动");
        if (mProgressRoute != null) mProgressRoute.setProgress(0);
        updateStatusIndicators();
    }

    public static boolean showLocation(String name, String bd09Lon, String bd09Lat) {
        if (sInstance == null) return false;
        try {
            double lon = Double.parseDouble(bd09Lon);
            double lat = Double.parseDouble(bd09Lat);
            double[] wgs = MapUtils.bd2wgs(lon, lat);
            sInstance.runOnUiThread(() -> {
                if (sInstance.mBottomNav != null) sInstance.mBottomNav.setSelectedItemId(R.id.tab_single);
                sInstance.switchToPage(PAGE_SINGLE);
                sInstance.selectWgsPoint(wgs[1], wgs[0], name);
                sInstance.centerMapOnWgs(wgs[1], wgs[0], 16.0);
            });
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void showInputLocationDialog() {
        final AlertDialog alertDialog = new AlertDialog.Builder(this).create();
        alertDialog.show();
        Window window = alertDialog.getWindow();
        if (window == null) return;
        window.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        window.setContentView(R.layout.location_input);
        window.setGravity(Gravity.CENTER);

        EditText editLon = window.findViewById(R.id.joystick_longitude);
        EditText editLat = window.findViewById(R.id.joystick_latitude);
        RadioButton rbBd = window.findViewById(R.id.pos_type_bd);
        Button btnOk = window.findViewById(R.id.input_position_ok);
        Button btnCancel = window.findViewById(R.id.input_position_cancel);

        btnCancel.setOnClickListener(v -> alertDialog.dismiss());
        btnOk.setOnClickListener(v -> {
            String lonStr = editLon.getText().toString().trim();
            String latStr = editLat.getText().toString().trim();
            if (lonStr.isEmpty() || latStr.isEmpty()) {
                GoUtils.DisplayToast(this, getString(R.string.app_error_input_null));
                return;
            }
            try {
                double lon = Double.parseDouble(lonStr);
                double lat = Double.parseDouble(latStr);
                if (lon < -180 || lon > 180) {
                    GoUtils.DisplayToast(this, getString(R.string.app_error_longitude));
                    return;
                }
                if (lat < -90 || lat > 90) {
                    GoUtils.DisplayToast(this, getString(R.string.app_error_latitude));
                    return;
                }
                double wgsLng = lon;
                double wgsLat = lat;
                if (rbBd != null && rbBd.isChecked()) {
                    double[] wgs = MapUtils.bd2wgs(lon, lat);
                    wgsLng = wgs[0];
                    wgsLat = wgs[1];
                }
                selectWgsPoint(wgsLat, wgsLng, String.format(Locale.US, "坐标定位 (%.4f, %.4f)", wgsLat, wgsLng));
                centerMapOnWgs(wgsLat, wgsLng, 16.0);
                alertDialog.dismiss();
            } catch (NumberFormatException e) {
                GoUtils.DisplayToast(this, getString(R.string.app_error_input));
            }
        });
    }

    private void initStoreHistory() {
        DataBaseHistoryLocation locDbHelper = new DataBaseHistoryLocation(getApplicationContext());
        mLocationHistoryDB = locDbHelper.getWritableDatabase();
        DataBaseHistorySearch searchDbHelper = new DataBaseHistorySearch(getApplicationContext());
        mSearchHistoryDB = searchDbHelper.getWritableDatabase();
    }

    private void recordWgsLocation(double wgsLng, double wgsLat, String name) {
        if (mLocationHistoryDB == null) return;
        double[] bd = MapUtils.wgs2bd09(wgsLng, wgsLat);
        ContentValues cv = new ContentValues();
        cv.put(DataBaseHistoryLocation.DB_COLUMN_LOCATION,
                !TextUtils.isEmpty(name) ? name : getString(R.string.history_location_default_name));
        cv.put(DataBaseHistoryLocation.DB_COLUMN_LONGITUDE_WGS84, String.valueOf(wgsLng));
        cv.put(DataBaseHistoryLocation.DB_COLUMN_LATITUDE_WGS84, String.valueOf(wgsLat));
        cv.put(DataBaseHistoryLocation.DB_COLUMN_TIMESTAMP, System.currentTimeMillis() / 1000L);
        cv.put(DataBaseHistoryLocation.DB_COLUMN_LONGITUDE_CUSTOM, String.valueOf(bd[0]));
        cv.put(DataBaseHistoryLocation.DB_COLUMN_LATITUDE_CUSTOM, String.valueOf(bd[1]));
        DataBaseHistoryLocation.saveHistoryLocation(mLocationHistoryDB, cv);
    }

    private void saveSearchHistory(String query) {
        if (mSearchHistoryDB == null) return;
        ContentValues cv = new ContentValues();
        cv.put(DataBaseHistorySearch.DB_COLUMN_KEY, query);
        cv.put(DataBaseHistorySearch.DB_COLUMN_TIMESTAMP, System.currentTimeMillis() / 1000L);
        DataBaseHistorySearch.saveHistorySearch(mSearchHistoryDB, cv);
    }

    private void performNominatimSearch(String query) {
        try {
            String url = "https://nominatim.openstreetmap.org/search?format=json&limit=8&q="
                    + URLEncoder.encode(query, "UTF-8");
            Request req = new Request.Builder()
                    .url(url)
                    .header("User-Agent", "VirtualPositioning-Android/1.15.0")
                    .get()
                    .build();
            mOkHttpClient.newCall(req).enqueue(new Callback() {
                @Override
                public void onFailure(@NonNull Call call, @NonNull IOException e) {
                    runOnUiThread(() -> GoUtils.DisplayToast(MainActivity.this, getString(R.string.app_error_search)));
                }

                @Override
                public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                    String body = response.body() != null ? response.body().string() : "[]";
                    List<Map<String, String>> results = new ArrayList<>();
                    try {
                        JSONArray arr = new JSONArray(body);
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject obj = arr.getJSONObject(i);
                            String display = obj.optString("display_name", "");
                            String lat = obj.optString("lat", "");
                            String lon = obj.optString("lon", "");
                            if (!lat.isEmpty() && !lon.isEmpty()) {
                                Map<String, String> row = new HashMap<>();
                                row.put(POI_NAME, display.split(",")[0]);
                                row.put(POI_ADDRESS, display);
                                row.put(POI_LATITUDE, lat);
                                row.put(POI_LONGITUDE, lon);
                                results.add(row);
                            }
                        }
                    } catch (Exception ignored) {}

                    runOnUiThread(() -> {
                        if (results.isEmpty()) {
                            GoUtils.DisplayToast(MainActivity.this, getString(R.string.app_search_null));
                            mSearchCard.setVisibility(View.GONE);
                            return;
                        }
                        mSearchCard.setVisibility(View.VISIBLE);
                        SimpleAdapter adapter = new SimpleAdapter(
                                MainActivity.this,
                                results,
                                android.R.layout.simple_list_item_2,
                                new String[]{POI_NAME, POI_ADDRESS},
                                new int[]{android.R.id.text1, android.R.id.text2});
                        mSearchList.setAdapter(adapter);
                        mSearchList.setOnItemClickListener((parent, view, pos, id) -> {
                            Map<String, String> item = results.get(pos);
                            double lat = parseDouble(item.get(POI_LATITUDE), 39.9087);
                            double lon = parseDouble(item.get(POI_LONGITUDE), 116.3975);
                            if (mCurrentPage == PAGE_ROUTE) {
                                addRouteWaypointWgs(lat, lon);
                            } else {
                                selectWgsPoint(lat, lon, item.get(POI_NAME));
                            }
                            centerMapOnWgs(lat, lon, 16.0);
                            mSearchCard.setVisibility(View.GONE);
                            mEtMapSearch.clearFocus();
                        });
                    });
                }
            });
        } catch (Exception e) {
            GoUtils.DisplayToast(this, getString(R.string.app_error_search));
        }
    }

    /*============================== 页面 2：线路模式 ==============================*/
    private void initRouteControls() {
        mRouteDb = new DataBaseRoute(getApplicationContext());
        mTvRouteNodes = findViewById(R.id.tv_route_nodes);
        mTvRouteDist = findViewById(R.id.tv_route_dist);
        mTvRouteEta = findViewById(R.id.tv_route_eta);
        mTvRouteTelemetry = findViewById(R.id.tv_route_live_telemetry);
        mTvFollowCamera = findViewById(R.id.tv_follow_camera);
        mProgressRoute = findViewById(R.id.progress_route);
        mBtnRoutePlay = findViewById(R.id.btn_route_play);
        mBtnRouteStop = findViewById(R.id.btn_route_stop);
        mBtnSpeedWalk = findViewById(R.id.btn_speed_walk);
        mBtnSpeedRun = findViewById(R.id.btn_speed_run);
        mBtnSpeedBike = findViewById(R.id.btn_speed_bike);

        findViewById(R.id.btn_route_library).setOnClickListener(
                v -> mRouteActivityLauncher.launch(new Intent(MainActivity.this, RouteActivity.class)));

        mTvFollowCamera.setOnClickListener(v -> {
            mFollowCamera = !mFollowCamera;
            mTvFollowCamera.setText(mFollowCamera ? "视角跟随: 开" : "视角跟随: 关");
            mTvFollowCamera.setBackgroundResource(
                    mFollowCamera ? R.drawable.bg_pill_status_active : R.drawable.bg_pill_status_idle);
            mTvFollowCamera.setTextColor(Color.parseColor(mFollowCamera ? "#059669" : "#64748B"));
        });

        mBtnSpeedWalk.setOnClickListener(v -> selectRouteSpeedKey("setting_walk"));
        mBtnSpeedRun.setOnClickListener(v -> selectRouteSpeedKey("setting_run"));
        mBtnSpeedBike.setOnClickListener(v -> selectRouteSpeedKey("setting_bike"));
        updateSpeedButtonLabels();

        findViewById(R.id.btn_route_undo).setOnClickListener(v -> {
            if (!mCurrentRoutePoints.isEmpty()) {
                mCurrentRoutePoints.remove(mCurrentRoutePoints.size() - 1);
                renderRouteOnMap();
            }
        });

        findViewById(R.id.btn_route_clear).setOnClickListener(v -> {
            if (mServiceBinder != null) mServiceBinder.stopRoute();
            mCurrentRoutePoints.clear();
            mBtnRoutePlay.setText("开始移动");
            if (mProgressRoute != null) mProgressRoute.setProgress(0);
            if (!isMockServStart) removeLivePositionMarker();
            renderRouteOnMap();
        });

        mBtnRouteStop.setOnClickListener(v -> {
            stopGoLocation();
            Snackbar.make(v, "已停止路线模拟", Snackbar.LENGTH_SHORT).show();
        });

        findViewById(R.id.btn_route_save).setOnClickListener(v -> showSaveRouteDialog());

        mBtnRoutePlay.setOnClickListener(v -> {
            if (mCurrentRoutePoints.size() < 2) {
                GoUtils.DisplayToast(this, getString(R.string.route_need_two_points));
                return;
            }
            if (mServiceBinder != null && mServiceBinder.isRoutePlaying()) {
                mServiceBinder.pauseRoute();
                mBtnRoutePlay.setText("继续移动");
                return;
            }
            if (!GoUtils.isAllowMockLocation(this)) {
                GoUtils.showEnableMockLocationDialog(this);
                return;
            }
            if (!Settings.canDrawOverlays(getApplicationContext())) {
                GoUtils.showEnableFloatWindowDialog(this);
                return;
            }
            if (!isMockServStart) {
                RoutePoint first = mCurrentRoutePoints.get(0);
                mPendingStartRoute = true;
                startGoLocation(first.lat, first.lng);
            } else {
                startCurrentRoutePlayback();
            }
        });
    }

    private void selectRouteSpeedKey(String prefKey) {
        mActiveSpeedKey = prefKey;
        updateSpeedButtonLabels();
        if (mServiceBinder != null) {
            mServiceBinder.setRouteSpeed(getActiveRouteSpeed());
        }
        renderRouteOnMap();
    }

    private double getActiveRouteSpeed() {
        if ("setting_run".equals(mActiveSpeedKey)) {
            return parseDouble(sharedPreferences.getString("setting_run", "3.6"), 3.6);
        } else if ("setting_bike".equals(mActiveSpeedKey)) {
            return parseDouble(sharedPreferences.getString("setting_bike", "10.0"), 10.0);
        }
        return parseDouble(sharedPreferences.getString("setting_walk", "1.2"), 1.2);
    }

    private void updateSpeedButtonLabels() {
        if (mBtnSpeedWalk == null) return;
        double walk = parseDouble(sharedPreferences.getString("setting_walk", "1.2"), 1.2);
        double run = parseDouble(sharedPreferences.getString("setting_run", "3.6"), 3.6);
        double bike = parseDouble(sharedPreferences.getString("setting_bike", "10.0"), 10.0);
        mBtnSpeedWalk.setText(String.format(Locale.US, "步行 %.1f", walk));
        mBtnSpeedRun.setText(String.format(Locale.US, "跑步 %.1f", run));
        mBtnSpeedBike.setText(String.format(Locale.US, "骑行 %.1f", bike));

        applySegmentStyle(mBtnSpeedWalk, "setting_walk".equals(mActiveSpeedKey));
        applySegmentStyle(mBtnSpeedRun, "setting_run".equals(mActiveSpeedKey));
        applySegmentStyle(mBtnSpeedBike, "setting_bike".equals(mActiveSpeedKey));
    }

    private void applySegmentStyle(TextView tv, boolean active) {
        if (active) {
            tv.setBackgroundResource(R.drawable.bg_segmented_active);
            tv.setTextColor(Color.WHITE);
        } else {
            tv.setBackground(null);
            tv.setTextColor(Color.parseColor("#64748B"));
        }
    }

    private void addRouteWaypointWgs(double wgsLat, double wgsLng) {
        double alt = parseDouble(sharedPreferences.getString("setting_altitude", "55.0"), 55.0);
        mCurrentRoutePoints.add(new RoutePoint(wgsLat, wgsLng, alt, "节点" + (mCurrentRoutePoints.size() + 1)));
        renderRouteOnMap();
    }

    private void clearRouteOverlays() {
        if (mMapView == null) return;
        for (Marker m : mRouteMarkers) {
            mMapView.getOverlays().remove(m);
        }
        mRouteMarkers.clear();
        if (mRoutePolyline != null) {
            mMapView.getOverlays().remove(mRoutePolyline);
            mRoutePolyline = null;
        }
        mMapView.invalidate();
    }

    private void renderRouteOnMap() {
        clearRouteOverlays();
        List<GeoPoint> gcjPoints = new ArrayList<>();
        int count = mCurrentRoutePoints.size();
        for (int i = 0; i < count; i++) {
            RoutePoint p = mCurrentRoutePoints.get(i);
            double[] gcj = MapUtils.wgs2gcj(p.lng, p.lat);
            gcjPoints.add(new GeoPoint(gcj[1], gcj[0]));
        }

        if (gcjPoints.size() >= 2) {
            mRoutePolyline = new Polyline(mMapView);
            mRoutePolyline.setPoints(gcjPoints);
            mRoutePolyline.getOutlinePaint().setColor(Color.parseColor("#0D9488"));
            mRoutePolyline.getOutlinePaint().setStrokeWidth(11f);
            mRoutePolyline.getOutlinePaint().setStrokeCap(android.graphics.Paint.Cap.ROUND);
            mMapView.getOverlays().add(mRoutePolyline);
        }

        for (int i = 0; i < count; i++) {
            Marker marker = new Marker(mMapView);
            marker.setPosition(gcjPoints.get(i));
            marker.setIcon(MapMarkerFactory.createWaypointMarker(this, i, count));
            marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
            marker.setInfoWindow(null);
            mMapView.getOverlays().add(marker);
            mRouteMarkers.add(marker);
        }

        // Show preview live position puck at start point when route is ready (before movement begins)
        if (!isMockServStart && count >= 2) {
            RoutePoint first = mCurrentRoutePoints.get(0);
            RoutePoint second = mCurrentRoutePoints.get(1);
            float initialBearing = (float) RouteUtils.bearingBetween(first.lat, first.lng, second.lat, second.lng);
            mLiveWgsLat = first.lat;
            mLiveWgsLng = first.lng;
            updateLivePositionMarker(first.lat, first.lng, initialBearing);
        } else {
            ensureLiveMarkerOnTop();
        }
        mMapView.invalidate();

        double dist = RouteUtils.calculateTotalDistance(mCurrentRoutePoints);
        double speed = getActiveRouteSpeed();
        long etaSec = speed > 0 ? Math.round(dist / speed) : 0;
        if (mTvRouteNodes != null) mTvRouteNodes.setText(String.valueOf(count));
        if (mTvRouteDist != null) mTvRouteDist.setText(String.format(Locale.US, "%.2f km", dist / 1000.0));
        if (mTvRouteEta != null) mTvRouteEta.setText(String.format(Locale.US, "%d分%d秒", etaSec / 60, etaSec % 60));

        if (mTvRouteTelemetry != null && !isMockServStart) {
            if (count == 0) {
                mTvRouteTelemetry.setText("轻触地图添加起点与途经点");
            } else if (count == 1) {
                mTvRouteTelemetry.setText("已设起点，请继续点击地图添加终点");
            } else {
                RoutePoint first = mCurrentRoutePoints.get(0);
                mTvRouteTelemetry.setText(String.format(Locale.US, "就绪 · 起点 %.5f, %.5f", first.lat, first.lng));
            }
        }
    }

    private void startCurrentRoutePlayback() {
        if (mServiceBinder == null || mCurrentRoutePoints.size() < 2) return;
        double speed = getActiveRouteSpeed();
        boolean loop = sharedPreferences.getBoolean("setting_route_loop", false);
        mServiceBinder.startRoute(mCurrentRoutePoints, speed, loop);
        if (mBtnRoutePlay != null) mBtnRoutePlay.setText("暂停移动");
        updateStatusIndicators();
        GoUtils.DisplayToast(this, "路线模拟移动已启动");
    }

    private void showSaveRouteDialog() {
        if (mCurrentRoutePoints.size() < 2) {
            GoUtils.DisplayToast(this, getString(R.string.route_need_two_points));
            return;
        }
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint("输入路线名称");
        new AlertDialog.Builder(this)
                .setTitle("保存路线")
                .setView(input)
                .setPositiveButton("保存", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        name = "路线 " + GoUtils.timeStamp2Date(String.valueOf(System.currentTimeMillis() / 1000L));
                    }
                    double dist = RouteUtils.calculateTotalDistance(mCurrentRoutePoints);
                    mRouteDb.insertRoute(name, mCurrentRoutePoints, dist, "");
                    GoUtils.DisplayToast(this, getString(R.string.route_save_ok));
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static double parseDouble(String raw, double fallback) {
        if (raw == null) return fallback;
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
