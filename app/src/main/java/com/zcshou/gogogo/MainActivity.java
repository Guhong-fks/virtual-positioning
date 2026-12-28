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
import android.database.Cursor;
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
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SimpleAdapter;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBarDrawerToggle;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.SearchView;
import androidx.appcompat.widget.Toolbar;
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

    // 3-Page Navigation UI
    private int mCurrentPage = PAGE_SINGLE;
    private FrameLayout mMapWorkspaceContainer;
    private FrameLayout mSettingsPageContainer;
    private View mSinglePointCard;
    private View mRouteControlCard;
    private BottomNavigationView mBottomNav;

    // Single-point UI controls
    private TextView mTvSingleStatus;
    private TextView mTvSinglePlace;
    private TextView mTvSingleCoords;
    private MaterialButton mBtnSingleStart;
    private MaterialButton mBtnSingleStop;

    // osmdroid MapView
    private MapView mMapView;
    private IMapController mMapController;
    private Marker mSelectedMarker;
    private final List<Marker> mRouteMarkers = new ArrayList<>();
    private Polyline mRoutePolyline;

    // Selected single-point coordinates (WGS84)
    private double mSelectedWgsLat = Double.NaN;
    private double mSelectedWgsLng = Double.NaN;
    private String mSelectedName = "";

    // Mock location service
    private boolean isMockServStart = false;
    private ServiceGo.ServiceGoBinder mServiceBinder;
    private ServiceConnection mConnection;

    // Databases
    private SQLiteDatabase mLocationHistoryDB;
    private SQLiteDatabase mSearchHistoryDB;
    private DataBaseRoute mRouteDb;

    // Search UI
    private SearchView searchView;
    private ListView mSearchList;
    private LinearLayout mSearchLayout;
    private ListView mSearchHistoryList;
    private LinearLayout mHistoryLayout;
    private MenuItem searchItem;

    // Route editing & playback
    private boolean mPendingStartRoute = false;
    private final List<RoutePoint> mCurrentRoutePoints = new ArrayList<>();
    private TextView mRouteInfoText;
    private MaterialButton mBtnRoutePlay;
    private MaterialButton mBtnSpeedWalk;
    private MaterialButton mBtnSpeedRun;
    private MaterialButton mBtnSpeedBike;
    private String mActiveSpeedKey = "setting_walk";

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

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);

        DrawerLayout drawer = findViewById(R.id.drawer_layout);
        ActionBarDrawerToggle toggle = new ActionBarDrawerToggle(
                this, drawer, toolbar, R.string.nav_drawer_open, R.string.nav_drawer_close);
        drawer.addDrawerListener(toggle);
        toggle.syncState();

        XLog.i("MainActivity: onCreate (3-Page UI + osmdroid)");

        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);
        mOkHttpClient = new OkHttpClient();

        // Mount embedded FragmentSettings for Page 3
        if (savedInstanceState == null) {
            getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.settings_page_container, new FragmentSettings())
                    .commit();
        }

        initNavigationView();
        initBottomNavigation();
        initMap();
        initMapButtons();
        initSinglePointControls();
        initRouteControls();
        initStoreHistory();
        initSearchViews();

        mConnection = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                mServiceBinder = (ServiceGo.ServiceGoBinder) service;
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
        updateSinglePointUi();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mMapView != null) mMapView.onPause();
    }

    @Override
    protected void onDestroy() {
        sInstance = null;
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

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_main, menu);
        searchItem = menu.findItem(R.id.action_search);
        searchItem.setVisible(mCurrentPage != PAGE_SETTINGS);
        searchView = (SearchView) searchItem.getActionView();
        if (searchView != null) {
            searchView.setQueryHint(getString(R.string.app_search_tips));
            searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
                @Override
                public boolean onQueryTextSubmit(String query) {
                    if (!TextUtils.isEmpty(query)) {
                        saveSearchHistory(query);
                        performNominatimSearch(query);
                    }
                    return true;
                }

                @Override
                public boolean onQueryTextChange(String newText) {
                    if (TextUtils.isEmpty(newText)) {
                        mSearchLayout.setVisibility(View.GONE);
                        showSearchHistory();
                    }
                    return false;
                }
            });
            searchView.setOnCloseListener(() -> {
                mSearchLayout.setVisibility(View.GONE);
                mHistoryLayout.setVisibility(View.GONE);
                return false;
            });
        }
        return true;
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
        if (page == PAGE_SINGLE) {
            if (getSupportActionBar() != null) getSupportActionBar().setTitle(R.string.tab_single_location);
            mMapWorkspaceContainer.setVisibility(View.VISIBLE);
            mSettingsPageContainer.setVisibility(View.GONE);
            mSinglePointCard.setVisibility(View.VISIBLE);
            mRouteControlCard.setVisibility(View.GONE);
            clearRouteOverlays();
            restoreSingleMarker();
        } else if (page == PAGE_ROUTE) {
            if (getSupportActionBar() != null) getSupportActionBar().setTitle(R.string.tab_route_mode);
            mMapWorkspaceContainer.setVisibility(View.VISIBLE);
            mSettingsPageContainer.setVisibility(View.GONE);
            mSinglePointCard.setVisibility(View.GONE);
            mRouteControlCard.setVisibility(View.VISIBLE);
            hideSingleMarker();
            updateSpeedButtonLabels();
            renderRouteOnMap();
        } else {
            if (getSupportActionBar() != null) getSupportActionBar().setTitle("定位与 GPS 设置");
            mMapWorkspaceContainer.setVisibility(View.GONE);
            mSettingsPageContainer.setVisibility(View.VISIBLE);
            mSearchLayout.setVisibility(View.GONE);
            mHistoryLayout.setVisibility(View.GONE);
        }
        if (searchItem != null) {
            searchItem.setVisible(page != PAGE_SETTINGS);
        }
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
            DrawerLayout drawer = findViewById(R.id.drawer_layout);
            drawer.closeDrawer(GravityCompat.START);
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
        mMapController.setZoom(15.0);

        double[] defaultGcj = MapUtils.wgs2gcj(116.397499, 39.908722);
        mMapController.setCenter(new GeoPoint(defaultGcj[1], defaultGcj[0]));

        MapEventsOverlay eventsOverlay = new MapEventsOverlay(new MapEventsReceiver() {
            @Override
            public boolean singleTapConfirmedHelper(GeoPoint p) {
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
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("WGS84", String.format(Locale.US, "%.6f, %.6f", wgs[1], wgs[0])));
                    GoUtils.DisplayToast(MainActivity.this, getString(R.string.app_location_copy));
                }
                return true;
            }
        });
        mMapView.getOverlays().add(0, eventsOverlay);
    }

    private void initMapButtons() {
        RadioGroup groupMapType = findViewById(R.id.RadioGroupMapType);
        groupMapType.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.mapNormal) {
                mMapView.setTileSource(MapTileSources.GAODE_NORMAL);
            } else if (checkedId == R.id.mapSatellite) {
                mMapView.setTileSource(MapTileSources.GAODE_SATELLITE);
            }
            mMapView.invalidate();
        });

        ImageButton curPosBtn = findViewById(R.id.cur_position);
        curPosBtn.setOnClickListener(v -> moveToLastKnownLocation());

        ImageButton zoomInBtn = findViewById(R.id.zoom_in);
        zoomInBtn.setOnClickListener(v -> mMapController.zoomIn());

        ImageButton zoomOutBtn = findViewById(R.id.zoom_out);
        zoomOutBtn.setOnClickListener(v -> mMapController.zoomOut());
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

        mBtnSingleStart.setOnClickListener(this::doStartOrMoveSingleLocation);
        mBtnSingleStop.setOnClickListener(v -> {
            if (isMockServStart) {
                stopGoLocation();
                Snackbar.make(v, "模拟位置已终止", Snackbar.LENGTH_SHORT).show();
                updateSinglePointUi();
            }
        });
        updateSinglePointUi();
    }

    private void updateSinglePointUi() {
        if (mTvSingleStatus == null) return;
        boolean hasPoint = !Double.isNaN(mSelectedWgsLat) && !Double.isNaN(mSelectedWgsLng);
        if (isMockServStart) {
            mTvSingleStatus.setText("● 定位模拟运行中");
            mBtnSingleStart.setText(hasPoint ? "传送到选中位置" : "更新当前位置");
            mBtnSingleStop.setVisibility(View.VISIBLE);
        } else {
            mTvSingleStatus.setText("● 待机 · 点击地图选择定位点");
            mBtnSingleStart.setText("启动单点定位");
            mBtnSingleStop.setVisibility(View.GONE);
        }
        if (hasPoint) {
            mTvSinglePlace.setText(TextUtils.isEmpty(mSelectedName) ? "已选目标点" : mSelectedName);
            mTvSingleCoords.setText(String.format(Locale.US, "WGS84: %.6f, %.6f", mSelectedWgsLat, mSelectedWgsLng));
        } else {
            mTvSinglePlace.setText("尚未选择目标位置");
            mTvSingleCoords.setText("WGS84: -- , --");
        }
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
        updateSinglePointUi();
    }

    private void restoreSingleMarker() {
        if (mMapView == null || Double.isNaN(mSelectedWgsLat) || Double.isNaN(mSelectedWgsLng)) return;
        double[] gcj = MapUtils.wgs2gcj(mSelectedWgsLng, mSelectedWgsLat);
        GeoPoint gp = new GeoPoint(gcj[1], gcj[0]);
        if (mSelectedMarker == null) {
            mSelectedMarker = new Marker(mMapView);
            mSelectedMarker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        }
        if (!mMapView.getOverlays().contains(mSelectedMarker)) {
            mMapView.getOverlays().add(mSelectedMarker);
        }
        mSelectedMarker.setPosition(gp);
        mSelectedMarker.setTitle(mSelectedName);
        mSelectedMarker.setSnippet(String.format(Locale.US, "WGS84: %.6f, %.6f", mSelectedWgsLat, mSelectedWgsLng));
        mSelectedMarker.showInfoWindow();
        mMapView.invalidate();
    }

    private void hideSingleMarker() {
        if (mMapView != null && mSelectedMarker != null) {
            mSelectedMarker.closeInfoWindow();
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
            Snackbar.make(v, "请先在地图上点击选择目标位置", Snackbar.LENGTH_SHORT).show();
            return;
        }

        if (isMockServStart) {
            double alt = parseDouble(sharedPreferences.getString("setting_altitude", "55.0"), 55.0);
            if (mServiceBinder != null) {
                mServiceBinder.setPosition(mSelectedWgsLng, mSelectedWgsLat, alt);
            }
            recordWgsLocation(mSelectedWgsLng, mSelectedWgsLat, mSelectedName);
            Snackbar.make(v, "已传送到新位置", Snackbar.LENGTH_SHORT).show();
        } else {
            startGoLocation(mSelectedWgsLat, mSelectedWgsLng);
            recordWgsLocation(mSelectedWgsLng, mSelectedWgsLat, mSelectedName);
            Snackbar.make(v, "单点模拟定位已启动", Snackbar.LENGTH_SHORT).show();
        }
        updateSinglePointUi();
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
    }

    private void stopGoLocation() {
        try {
            unbindService(mConnection);
        } catch (Exception ignored) {}
        stopService(new Intent(MainActivity.this, ServiceGo.class));
        isMockServStart = false;
        if (mBtnRoutePlay != null) mBtnRoutePlay.setText("开始移动");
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

    private void initSearchViews() {
        mSearchLayout = findViewById(R.id.search_linear);
        mSearchList = findViewById(R.id.search_list_view);
        mHistoryLayout = findViewById(R.id.search_history_linear);
        mSearchHistoryList = findViewById(R.id.search_history_list_view);
    }

    private void saveSearchHistory(String query) {
        if (mSearchHistoryDB == null) return;
        ContentValues cv = new ContentValues();
        cv.put(DataBaseHistorySearch.DB_COLUMN_KEY, query);
        cv.put(DataBaseHistorySearch.DB_COLUMN_TIMESTAMP, System.currentTimeMillis() / 1000L);
        DataBaseHistorySearch.saveHistorySearch(mSearchHistoryDB, cv);
    }

    private void showSearchHistory() {
        if (mSearchHistoryDB == null) return;
        List<Map<String, String>> data = new ArrayList<>();
        try (Cursor c = mSearchHistoryDB.query(
                DataBaseHistorySearch.TABLE_NAME, null, null, null, null, null,
                DataBaseHistorySearch.DB_COLUMN_TIMESTAMP + " DESC", "10")) {
            int colKey = c.getColumnIndex(DataBaseHistorySearch.DB_COLUMN_KEY);
            while (c.moveToNext() && colKey >= 0) {
                Map<String, String> row = new HashMap<>();
                row.put("key", c.getString(colKey));
                data.add(row);
            }
        } catch (Exception ignored) {}
        if (data.isEmpty()) {
            mHistoryLayout.setVisibility(View.GONE);
            return;
        }
        mHistoryLayout.setVisibility(View.VISIBLE);
        SimpleAdapter adapter = new SimpleAdapter(this, data, android.R.layout.simple_list_item_1,
                new String[]{"key"}, new int[]{android.R.id.text1});
        mSearchHistoryList.setAdapter(adapter);
        mSearchHistoryList.setOnItemClickListener((parent, view, position, id) -> {
            String key = data.get(position).get("key");
            if (searchView != null && key != null) {
                searchView.setQuery(key, true);
            }
            mHistoryLayout.setVisibility(View.GONE);
        });
    }

    private void performNominatimSearch(String query) {
        mHistoryLayout.setVisibility(View.GONE);
        try {
            String url = "https://nominatim.openstreetmap.org/search?format=json&limit=8&q="
                    + URLEncoder.encode(query, "UTF-8");
            Request req = new Request.Builder()
                    .url(url)
                    .header("User-Agent", "GoGoGo-Android/1.13.0")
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
                            mSearchLayout.setVisibility(View.GONE);
                            return;
                        }
                        mSearchLayout.setVisibility(View.VISIBLE);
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
                            mSearchLayout.setVisibility(View.GONE);
                            if (searchItem != null) searchItem.collapseActionView();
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
        mRouteInfoText = findViewById(R.id.tv_route_info);
        mBtnRoutePlay = findViewById(R.id.btn_route_play);
        mBtnSpeedWalk = findViewById(R.id.btn_speed_walk);
        mBtnSpeedRun = findViewById(R.id.btn_speed_run);
        mBtnSpeedBike = findViewById(R.id.btn_speed_bike);

        findViewById(R.id.btn_route_library).setOnClickListener(
                v -> mRouteActivityLauncher.launch(new Intent(MainActivity.this, RouteActivity.class)));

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
            renderRouteOnMap();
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

        int primary = ContextCompat.getColor(this, R.color.colorPrimary);
        mBtnSpeedWalk.setStrokeWidth("setting_walk".equals(mActiveSpeedKey) ? 4 : 2);
        mBtnSpeedRun.setStrokeWidth("setting_run".equals(mActiveSpeedKey) ? 4 : 2);
        mBtnSpeedBike.setStrokeWidth("setting_bike".equals(mActiveSpeedKey) ? 4 : 2);
        mBtnSpeedWalk.setTextColor("setting_walk".equals(mActiveSpeedKey) ? primary : Color.GRAY);
        mBtnSpeedRun.setTextColor("setting_run".equals(mActiveSpeedKey) ? primary : Color.GRAY);
        mBtnSpeedBike.setTextColor("setting_bike".equals(mActiveSpeedKey) ? primary : Color.GRAY);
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
        for (int i = 0; i < mCurrentRoutePoints.size(); i++) {
            RoutePoint p = mCurrentRoutePoints.get(i);
            double[] gcj = MapUtils.wgs2gcj(p.lng, p.lat);
            GeoPoint gp = new GeoPoint(gcj[1], gcj[0]);
            gcjPoints.add(gp);

            Marker marker = new Marker(mMapView);
            marker.setPosition(gp);
            marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
            marker.setTitle("节点 " + (i + 1));
            mMapView.getOverlays().add(marker);
            mRouteMarkers.add(marker);
        }

        if (gcjPoints.size() >= 2) {
            mRoutePolyline = new Polyline(mMapView);
            mRoutePolyline.setPoints(gcjPoints);
            mRoutePolyline.getOutlinePaint().setColor(Color.parseColor("#F59E0B"));
            mRoutePolyline.getOutlinePaint().setStrokeWidth(10f);
            mMapView.getOverlays().add(mRoutePolyline);
        }
        mMapView.invalidate();

        double dist = RouteUtils.calculateTotalDistance(mCurrentRoutePoints);
        double speed = getActiveRouteSpeed();
        long etaSec = speed > 0 ? Math.round(dist / speed) : 0;
        if (mRouteInfoText != null) {
            mRouteInfoText.setText(String.format(Locale.US,
                    "%d 节点 · %.2f km · 预计 %d分%d秒",
                    mCurrentRoutePoints.size(), dist / 1000.0, etaSec / 60, etaSec % 60));
        }
    }

    private void startCurrentRoutePlayback() {
        if (mServiceBinder == null || mCurrentRoutePoints.size() < 2) return;
        double speed = getActiveRouteSpeed();
        boolean loop = sharedPreferences.getBoolean("setting_route_loop", false);
        mServiceBinder.startRoute(mCurrentRoutePoints, speed, loop);
        if (mBtnRoutePlay != null) mBtnRoutePlay.setText("暂停移动");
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
