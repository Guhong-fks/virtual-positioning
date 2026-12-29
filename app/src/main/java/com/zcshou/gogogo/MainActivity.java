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
import android.graphics.Color;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.core.view.GravityCompat;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.elvishew.xlog.XLog;
import com.google.android.material.snackbar.Snackbar;
import com.zcshou.database.DataBaseHistoryLocation;
import com.zcshou.database.DataBaseHistorySearch;
import com.zcshou.database.DataBaseRoute;
import com.zcshou.database.RoutePoint;
import com.zcshou.gogogo.databinding.ActivityMainBinding;
import com.zcshou.gogogo.databinding.MainContentBinding;
import com.zcshou.gogogo.databinding.MainMapBinding;
import com.zcshou.map.MapOverlayManager;
import com.zcshou.network.AppUpdateChecker;
import com.zcshou.network.LocationSearchService;
import com.zcshou.network.RoutePlanService;
import com.zcshou.service.ServiceGo;
import com.zcshou.utils.AppExecutors;
import com.zcshou.utils.GoUtils;
import com.zcshou.utils.MapTileSources;
import com.zcshou.utils.MapUtils;
import com.zcshou.utils.RouteUtils;
import com.zcshou.utils.ShareUtils;

import org.osmdroid.events.MapEventsReceiver;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.overlay.MapEventsOverlay;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends BaseActivity {
    public static final String LAT_MSG_ID = "LAT_VALUE";
    public static final String LNG_MSG_ID = "LNG_VALUE";
    public static final String ALT_MSG_ID = "ALT_VALUE";

    private static final int PAGE_SINGLE = 0;
    private static final int PAGE_ROUTE = 1;
    private static final int PAGE_SETTINGS = 2;

    private ActivityMainBinding mBinding;
    private MainContentBinding mContentBinding;
    private MainMapBinding mMapBinding;

    private SharedPreferences sharedPreferences;
    private MapOverlayManager mOverlayManager;
    private LocationSearchService mSearchService;
    private RoutePlanService mRoutePlanService;
    private SearchResultAdapter mSearchAdapter;

    private int mCurrentPage = PAGE_SINGLE;
    private double mSelectedWgsLat = Double.NaN;
    private double mSelectedWgsLng = Double.NaN;
    private String mSelectedName = "";

    private double mLiveWgsLat = Double.NaN;
    private double mLiveWgsLng = Double.NaN;
    private double mRealWgsLat = Double.NaN;
    private double mRealWgsLng = Double.NaN;
    private boolean mFollowCamera = true;
    private boolean mCenterToggleReal = false;
    private LocationManager mRealLocationManager;
    private boolean mRealLocListening = false;

    private final LocationListener mRealLocationListener = location -> {
        if (location == null || ServiceGo.isRunning()) return;
        boolean isMock = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? location.isMock()
                : location.isFromMockProvider();
        if (isMock) return;
        mRealWgsLat = location.getLatitude();
        mRealWgsLng = location.getLongitude();
        mOverlayManager.updateRealLocationMarker(mRealWgsLat, mRealWgsLng);
    };

    private boolean isMockServStart = false;
    private boolean mServiceBound = false;
    private ServiceGo.ServiceGoBinder mServiceBinder;
    private ServiceConnection mConnection;

    private DataBaseHistoryLocation mLocDbHelper;
    private DataBaseHistorySearch mSearchDbHelper;
    private DataBaseRoute mRouteDb;

    private boolean mPendingStartRoute = false;
    private final List<RoutePoint> mRouteWaypoints = new ArrayList<>();
    private final List<RoutePoint> mSnappedRoutePoints = new ArrayList<>();
    private boolean mSnapToRoadEnabled = false;
    private boolean mSnapInProgress = false;
    private String mSnappedProviderLabel = "";
    private String mActiveSpeedKey = "setting_walk";
    private final Handler mUiHandler = new Handler(Looper.getMainLooper());
    private final Runnable mAutoSnapRunnable = this::executeRoadSnap;

    private final ServiceGo.SpeedModeListener mServiceSpeedModeListener =
            (speedModeKey, speedMps) -> runOnUiThread(() -> {
                if (speedModeKey != null && !speedModeKey.equals(mActiveSpeedKey)) {
                    mActiveSpeedKey = speedModeKey;
                    updateSpeedButtonLabels();
                    if (mCurrentPage == PAGE_ROUTE) {
                        renderRouteOnMap();
                    }
                } else {
                    updateSpeedButtonLabels();
                }
            });

    private final ServiceGo.LocationUpdateListener mLiveLocationListener =
            (wgsLat, wgsLng, alt, bearing, speedMps, routeProgress, routePlaying) -> runOnUiThread(() -> {
                mLiveWgsLat = wgsLat;
                mLiveWgsLng = wgsLng;
                mOverlayManager.updateLivePositionMarker(wgsLat, wgsLng, bearing);

                if (mCurrentPage == PAGE_ROUTE) {
                    boolean routePaused = mServiceBinder != null && mServiceBinder.isRoutePaused();
                    int pct = (int) Math.round(routeProgress * 100.0);
                    mMapBinding.progressRoute.setProgress((int) Math.round(routeProgress * 1000.0));
                    mMapBinding.tvRouteLiveTelemetry.setText(String.format(Locale.US,
                            "%s %d%% · %.1fm/s · %.5f, %.5f",
                            routePlaying ? "移动中" : (routePaused ? "已暂停" : "已定位"), pct, speedMps, wgsLat, wgsLng));
                    mMapBinding.btnRoutePlay.setText(routePlaying ? "暂停移动" : (routePaused ? "继续移动" : "开始移动"));
                    mMapBinding.btnRouteStop.setVisibility(isMockServStart ? View.VISIBLE : View.GONE);
                    if (routePlaying && mFollowCamera) {
                        mOverlayManager.animateToWgs(wgsLat, wgsLng);
                    }
                }
            });

    private final ActivityResultLauncher<Intent> mHistoryActivityLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    double lat = result.getData().getDoubleExtra(HistoryActivity.EXTRA_WGS_LAT, Double.NaN);
                    double lng = result.getData().getDoubleExtra(HistoryActivity.EXTRA_WGS_LNG, Double.NaN);
                    String name = result.getData().getStringExtra(HistoryActivity.EXTRA_NAME);
                    if (!Double.isNaN(lat) && !Double.isNaN(lng)) {
                        mContentBinding.bottomNavigation.setSelectedItemId(R.id.tab_single);
                        switchToPage(PAGE_SINGLE);
                        selectWgsPoint(lat, lng, name != null ? name : "", false);
                        mOverlayManager.centerOnWgs(lat, lng, 16.0);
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
                        cancelPendingSnap();
                        mRouteWaypoints.clear();
                        mRouteWaypoints.addAll(pts);
                        mSnappedRoutePoints.clear();
                        mSnapToRoadEnabled = false;
                        mSnappedProviderLabel = "";
                        mContentBinding.bottomNavigation.setSelectedItemId(R.id.tab_route);
                        switchToPage(PAGE_ROUTE);
                        updateSnapButtonUi();
                        renderRouteOnMap();
                        mOverlayManager.centerOnWgs(pts.get(0).lat, pts.get(0).lng, 16.0);
                        GoUtils.DisplayToast(this, "已加载路线: " + (name != null ? name : ""));
                    }
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mBinding = ActivityMainBinding.inflate(getLayoutInflater());
        mContentBinding = mBinding.mainContent;
        mMapBinding = mContentBinding.mainMap;
        setContentView(mBinding.getRoot());

        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);
        mSearchService = new LocationSearchService();
        mRoutePlanService = new RoutePlanService();
        mLocDbHelper = new DataBaseHistoryLocation(getApplicationContext());
        mSearchDbHelper = new DataBaseHistorySearch(getApplicationContext());
        mRouteDb = new DataBaseRoute(getApplicationContext());

        XLog.i("MainActivity: onCreate (LumiLoc ViewBinding + Dual-Track AMap/OSM)");

        if (savedInstanceState == null) {
            getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.settings_fragment_host, new FragmentSettings())
                    .commit();
        }

        initDrawerAndBottomNav();
        initSearchBar();
        initMap();
        initSinglePointControls();
        initRouteControls();
        initServiceConnection();

        switchToPage(PAGE_SINGLE);
        moveToLastKnownLocation();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (ServiceGo.isRunning()) {
            isMockServStart = true;
            if (!mServiceBound) {
                bindService(new Intent(this, ServiceGo.class), mConnection, 0);
            }
        } else {
            isMockServStart = false;
            mLiveWgsLat = Double.NaN;
            mLiveWgsLng = Double.NaN;
            mOverlayManager.removeLivePositionMarker();
        }
        updateStatusIndicators();
    }

    @Override
    protected void onResume() {
        super.onResume();
        mMapBinding.bdMapView.onResume();
        isMockServStart = ServiceGo.isRunning();
        if (!isMockServStart) {
            mOverlayManager.removeLivePositionMarker();
        }
        startRealLocationUpdates();
        updateSpeedButtonLabels();
        updateStatusIndicators();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopRealLocationUpdates();
        mMapBinding.bdMapView.onPause();
    }

    @Override
    protected void onDestroy() {
        cancelPendingSnap();
        mSearchService.cancelAll();
        if (mServiceBinder != null) {
            mServiceBinder.setLocationUpdateListener(null);
            mServiceBinder.setSpeedModeListener(null);
        }
        if (mServiceBound) {
            try {
                unbindService(mConnection);
            } catch (Exception ignored) {}
            mServiceBound = false;
        }
        if (mLocDbHelper != null) mLocDbHelper.close();
        if (mSearchDbHelper != null) mSearchDbHelper.close();
        if (mRouteDb != null) mRouteDb.close();
        super.onDestroy();
    }

    private void initServiceConnection() {
        mConnection = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                mServiceBinder = (ServiceGo.ServiceGoBinder) service;
                mServiceBound = true;
                isMockServStart = ServiceGo.isRunning();
                mServiceBinder.setLocationUpdateListener(mLiveLocationListener);
                mServiceBinder.setSpeedModeListener(mServiceSpeedModeListener);
                if (mPendingStartRoute) {
                    mPendingStartRoute = false;
                    mServiceBinder.setSpeedMode(mActiveSpeedKey, getActiveRouteSpeed());
                    startCurrentRoutePlayback();
                } else {
                    String serviceMode = mServiceBinder.getActiveSpeedModeKey();
                    if (serviceMode != null && !serviceMode.isEmpty()) {
                        mActiveSpeedKey = serviceMode;
                        updateSpeedButtonLabels();
                    }
                    double[] cur = mServiceBinder.getCurrentLocation();
                    mLiveWgsLat = cur[0];
                    mLiveWgsLng = cur[1];
                    mOverlayManager.updateLivePositionMarker(cur[0], cur[1], (float) cur[3]);
                }
                updateStatusIndicators();
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                mServiceBinder = null;
                mServiceBound = false;
                isMockServStart = ServiceGo.isRunning();
                updateStatusIndicators();
            }
        };
    }

    private void initDrawerAndBottomNav() {
        mBinding.navView.setNavigationItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.nav_history) {
                mHistoryActivityLauncher.launch(new Intent(this, HistoryActivity.class));
            } else if (id == R.id.nav_routes) {
                mRouteActivityLauncher.launch(new Intent(this, RouteActivity.class));
            } else if (id == R.id.nav_settings) {
                mContentBinding.bottomNavigation.setSelectedItemId(R.id.tab_settings);
            } else if (id == R.id.nav_dev) {
                openDeveloperOptions();
            } else if (id == R.id.nav_update) {
                AppUpdateChecker.checkForUpdate(this, true);
            } else if (id == R.id.nav_feedback) {
                File file = new File(getExternalFilesDir("Logs"), GoApplication.LOG_FILE_NAME);
                ShareUtils.shareFile(this, file, String.valueOf(item.getTitle()));
            } else if (id == R.id.nav_contact) {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Guhong-fks/virtual-positioning")));
            }
            mBinding.drawerLayout.closeDrawer(GravityCompat.START);
            return true;
        });

        View header = mBinding.navView.getHeaderView(0);
        TextView appVersion = header.findViewById(R.id.app_version);
        if (appVersion != null) appVersion.setText(GoUtils.getVersionName(this));

        mContentBinding.bottomNavigation.setOnItemSelectedListener(item -> {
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

    private void openDeveloperOptions() {
        if (!GoUtils.isDeveloperOptionsEnabled(this)) {
            GoUtils.DisplayToast(this, getString(R.string.app_error_dev));
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        } catch (Exception e) {
            GoUtils.DisplayToast(this, getString(R.string.app_error_dev));
        }
    }

    private void switchToPage(int page) {
        mCurrentPage = page;
        mContentBinding.searchLinear.setVisibility(View.GONE);
        if (page == PAGE_SINGLE) {
            mContentBinding.mapWorkspaceContainer.setVisibility(View.VISIBLE);
            mContentBinding.settingsPageContainer.setVisibility(View.GONE);
            mMapBinding.singlePointCard.setVisibility(View.VISIBLE);
            mMapBinding.routeControlPanel.setVisibility(View.GONE);
            mOverlayManager.clearRouteOverlays();
            mOverlayManager.showSingleMarker(mSelectedWgsLat, mSelectedWgsLng);
            mOverlayManager.bringLiveMarkerToTop();
        } else if (page == PAGE_ROUTE) {
            mContentBinding.mapWorkspaceContainer.setVisibility(View.VISIBLE);
            mContentBinding.settingsPageContainer.setVisibility(View.GONE);
            mMapBinding.singlePointCard.setVisibility(View.GONE);
            mMapBinding.routeControlPanel.setVisibility(View.VISIBLE);
            mOverlayManager.hideSingleMarker();
            updateSpeedButtonLabels();
            renderRouteOnMap();
        } else {
            mContentBinding.mapWorkspaceContainer.setVisibility(View.GONE);
            mContentBinding.settingsPageContainer.setVisibility(View.VISIBLE);
        }
        updateStatusIndicators();
    }

    private void initSearchBar() {
        mMapBinding.btnOpenDrawer.setOnClickListener(v -> mBinding.drawerLayout.openDrawer(GravityCompat.START));

        mSearchAdapter = new SearchResultAdapter(poi -> {
            if (mCurrentPage == PAGE_ROUTE) {
                addRouteWaypointWgs(poi.wgsLat, poi.wgsLng);
            } else {
                selectWgsPoint(poi.wgsLat, poi.wgsLng, poi.name, false);
            }
            mOverlayManager.centerOnWgs(poi.wgsLat, poi.wgsLng, 16.0);
            mContentBinding.searchLinear.setVisibility(View.GONE);
            mMapBinding.etMapSearch.clearFocus();
        });
        mContentBinding.searchRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        mContentBinding.searchRecyclerView.addItemDecoration(new DividerItemDecoration(this, DividerItemDecoration.VERTICAL));
        mContentBinding.searchRecyclerView.setAdapter(mSearchAdapter);

        mMapBinding.etMapSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                String q = mMapBinding.etMapSearch.getText().toString().trim();
                if (!q.isEmpty()) {
                    hideKeyboard(mMapBinding.etMapSearch);
                    saveSearchHistoryAsync(q);
                    String amapKey = sharedPreferences.getString("setting_amap_web_key", "");
                    mSearchService.search(q, amapKey, new LocationSearchService.SearchCallback() {
                        @Override
                        public void onResults(List<LocationSearchService.PoiItem> items) {
                            if (items.isEmpty()) {
                                GoUtils.DisplayToast(MainActivity.this, getString(R.string.app_search_null));
                                mContentBinding.searchLinear.setVisibility(View.GONE);
                            } else {
                                mSearchAdapter.submit(items);
                                mContentBinding.searchLinear.setVisibility(View.VISIBLE);
                            }
                        }

                        @Override
                        public void onError(String message) {
                            GoUtils.DisplayToast(MainActivity.this, message);
                        }
                    });
                }
                return true;
            }
            return false;
        });
    }

    private void initMap() {
        mMapBinding.bdMapView.setTileSource(MapTileSources.GAODE_NORMAL);
        mMapBinding.bdMapView.setMultiTouchControls(true);
        mMapBinding.bdMapView.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.NEVER);
        mOverlayManager = new MapOverlayManager(this, mMapBinding.bdMapView);
        mOverlayManager.centerOnWgs(39.908722, 116.397499, 15.5);

        mMapBinding.bdMapView.getOverlays().add(0, new MapEventsOverlay(new MapEventsReceiver() {
            @Override
            public boolean singleTapConfirmedHelper(GeoPoint p) {
                if (mContentBinding.searchLinear.getVisibility() == View.VISIBLE) {
                    mContentBinding.searchLinear.setVisibility(View.GONE);
                }
                double[] wgs = mOverlayManager.displayToWgs(p.getLongitude(), p.getLatitude());
                if (mCurrentPage == PAGE_ROUTE) {
                    addRouteWaypointWgs(wgs[1], wgs[0]);
                } else if (mCurrentPage == PAGE_SINGLE) {
                    selectWgsPoint(wgs[1], wgs[0], String.format(Locale.US, "地图选点 (%.4f, %.4f)", wgs[1], wgs[0]), true);
                }
                return true;
            }

            @Override
            public boolean longPressHelper(GeoPoint p) {
                double[] wgs = mOverlayManager.displayToWgs(p.getLongitude(), p.getLatitude());
                if (mCurrentPage == PAGE_SINGLE) {
                    selectWgsPoint(wgs[1], wgs[0], String.format(Locale.US, "地图选点 (%.4f, %.4f)", wgs[1], wgs[0]), true);
                }
                copyCoordsToClipboard(wgs[1], wgs[0]);
                return true;
            }
        }));

        mMapBinding.btnMapLayer.setOnClickListener(v -> {
            int layer = mOverlayManager.cycleLayer();
            if (!Double.isNaN(mRealWgsLat) && !Double.isNaN(mRealWgsLng)) {
                mOverlayManager.updateRealLocationMarker(mRealWgsLat, mRealWgsLng);
            }
            if (mCurrentPage == PAGE_SINGLE) mOverlayManager.showSingleMarker(mSelectedWgsLat, mSelectedWgsLng);
            else if (mCurrentPage == PAGE_ROUTE) renderRouteOnMap();
            if (!Double.isNaN(mLiveWgsLat) && !Double.isNaN(mLiveWgsLng)) {
                mOverlayManager.updateLivePositionMarker(mLiveWgsLat, mLiveWgsLng, 0f);
            }
            GoUtils.DisplayToast(this, "已切换为：" + MapTileSources.getLayerName(layer));
        });

        mMapBinding.curPosition.setOnClickListener(v -> {
            boolean hasLive = isMockServStart && !Double.isNaN(mLiveWgsLat) && !Double.isNaN(mLiveWgsLng);
            boolean hasReal = !Double.isNaN(mRealWgsLat) && !Double.isNaN(mRealWgsLng);
            if (hasLive && hasReal) {
                if (mCenterToggleReal) {
                    mOverlayManager.centerOnWgs(mRealWgsLat, mRealWgsLng, 16.0);
                    GoUtils.DisplayToast(this, "已定位到真实位置（蓝点）");
                } else {
                    mOverlayManager.centerOnWgs(mLiveWgsLat, mLiveWgsLng, 16.5);
                    GoUtils.DisplayToast(this, "已定位到模拟位置（绿标）");
                }
                mCenterToggleReal = !mCenterToggleReal;
            } else if (hasLive) {
                mOverlayManager.centerOnWgs(mLiveWgsLat, mLiveWgsLng, 16.5);
            } else if (hasReal) {
                mOverlayManager.centerOnWgs(mRealWgsLat, mRealWgsLng, 16.0);
            } else {
                moveToLastKnownLocation();
            }
        });

        mMapBinding.zoomIn.setOnClickListener(v -> mMapBinding.bdMapView.getController().zoomIn());
        mMapBinding.zoomOut.setOnClickListener(v -> mMapBinding.bdMapView.getController().zoomOut());
    }

    private void initSinglePointControls() {
        mMapBinding.btnSingleHistory.setOnClickListener(
                v -> mHistoryActivityLauncher.launch(new Intent(this, HistoryActivity.class)));
        mMapBinding.inputPos.setOnClickListener(v -> showInputLocationDialog());
        mMapBinding.btnCopyCoords.setOnClickListener(v -> {
            if (!Double.isNaN(mSelectedWgsLat) && !Double.isNaN(mSelectedWgsLng)) {
                copyCoordsToClipboard(mSelectedWgsLat, mSelectedWgsLng);
            } else if (!Double.isNaN(mLiveWgsLat) && !Double.isNaN(mLiveWgsLng)) {
                copyCoordsToClipboard(mLiveWgsLat, mLiveWgsLng);
            } else {
                GoUtils.DisplayToast(this, "请先选择坐标点");
            }
        });
        mMapBinding.btnSingleStart.setOnClickListener(this::doStartOrMoveSingleLocation);
        mMapBinding.btnSingleStop.setOnClickListener(v -> {
            if (isMockServStart) {
                stopGoLocation();
                Snackbar.make(v, "模拟定位已停止", Snackbar.LENGTH_SHORT).show();
            }
        });
    }

    private void selectWgsPoint(double wgsLat, double wgsLng, String fallbackName, boolean allowRegeo) {
        mSelectedWgsLat = wgsLat;
        mSelectedWgsLng = wgsLng;
        mSelectedName = fallbackName;
        mOverlayManager.showSingleMarker(wgsLat, wgsLng);
        updateStatusIndicators();

        if (allowRegeo) {
            String amapKey = sharedPreferences.getString("setting_amap_web_key", "");
            mSearchService.reverseGeocode(wgsLat, wgsLng, amapKey, resolvedAddress -> {
                if (Math.abs(mSelectedWgsLat - wgsLat) < 1e-6 && Math.abs(mSelectedWgsLng - wgsLng) < 1e-6) {
                    mSelectedName = resolvedAddress;
                    updateStatusIndicators();
                }
            });
        }
    }

    private void doStartOrMoveSingleLocation(View v) {
        if (!ensureMockPrerequisites()) return;
        if (Double.isNaN(mSelectedWgsLat) || Double.isNaN(mSelectedWgsLng)) {
            Snackbar.make(v, "请先轻触地图选择目标位置", Snackbar.LENGTH_SHORT).show();
            return;
        }
        double alt = parseDouble(sharedPreferences.getString("setting_altitude", "55.0"), 55.0);
        if (isMockServStart && mServiceBinder != null) {
            mServiceBinder.setPosition(mSelectedWgsLng, mSelectedWgsLat, alt);
            Snackbar.make(v, "已传送到新位置", Snackbar.LENGTH_SHORT).show();
        } else {
            startGoLocation(mSelectedWgsLat, mSelectedWgsLng);
            Snackbar.make(v, "单点模拟定位已启动", Snackbar.LENGTH_SHORT).show();
        }
        mLiveWgsLat = mSelectedWgsLat;
        mLiveWgsLng = mSelectedWgsLng;
        mOverlayManager.updateLivePositionMarker(mSelectedWgsLat, mSelectedWgsLng, 0f);
        recordWgsLocationAsync(mSelectedWgsLng, mSelectedWgsLat, mSelectedName);
        updateStatusIndicators();
    }

    private boolean ensureMockPrerequisites() {
        if (!GoUtils.isGpsOpened(this)) {
            GoUtils.showEnableGpsDialog(this);
            return false;
        }
        if (!Settings.canDrawOverlays(getApplicationContext())) {
            GoUtils.showEnableFloatWindowDialog(this);
            return false;
        }
        if (!GoUtils.isAllowMockLocation(this)) {
            GoUtils.showEnableMockLocationDialog(this);
            return false;
        }
        return true;
    }

    private void startGoLocation(double wgsLat, double wgsLng) {
        stopRealLocationUpdates();
        double alt = parseDouble(sharedPreferences.getString("setting_altitude", "55.0"), 55.0);
        Intent intent = new Intent(this, ServiceGo.class);
        intent.putExtra(LNG_MSG_ID, wgsLng);
        intent.putExtra(LAT_MSG_ID, wgsLat);
        intent.putExtra(ALT_MSG_ID, alt);
        startForegroundService(intent);
        bindService(intent, mConnection, BIND_AUTO_CREATE);
        isMockServStart = true;
        updateStatusIndicators();
    }

    private void stopGoLocation() {
        if (mServiceBinder != null) {
            mServiceBinder.setLocationUpdateListener(null);
            mServiceBinder.setSpeedModeListener(null);
            mServiceBinder.stopRoute();
        }
        if (mServiceBound) {
            try {
                unbindService(mConnection);
            } catch (Exception ignored) {}
            mServiceBound = false;
        }
        stopService(new Intent(this, ServiceGo.class));
        isMockServStart = false;
        mLiveWgsLat = Double.NaN;
        mLiveWgsLng = Double.NaN;
        mOverlayManager.removeLivePositionMarker();
        mMapBinding.btnRoutePlay.setText("开始移动");
        mMapBinding.progressRoute.setProgress(0);
        startRealLocationUpdates();
        updateStatusIndicators();
    }

    private void initRouteControls() {
        mMapBinding.btnRouteLibrary.setOnClickListener(
                v -> mRouteActivityLauncher.launch(new Intent(this, RouteActivity.class)));

        mMapBinding.btnRouteSnap.setOnClickListener(v -> {
            if (mSnapInProgress) {
                cancelPendingSnap();
                mSnapToRoadEnabled = false;
                mSnappedRoutePoints.clear();
                mSnappedProviderLabel = "";
                updateSnapButtonUi();
                renderRouteOnMap();
                GoUtils.DisplayToast(this, "已取消道路吸附");
                return;
            }
            if (mSnapToRoadEnabled) {
                cancelPendingSnap();
                mSnapToRoadEnabled = false;
                mSnappedRoutePoints.clear();
                mSnappedProviderLabel = "";
                if (mServiceBinder != null) mServiceBinder.stopRoute();
                updateSnapButtonUi();
                renderRouteOnMap();
                GoUtils.DisplayToast(this, "已还原为手动直线路径");
                return;
            }
            if (mRouteWaypoints.size() < 2) {
                GoUtils.DisplayToast(this, getString(R.string.route_need_two_points));
                return;
            }
            mSnapToRoadEnabled = true;
            executeRoadSnap();
        });
        updateSnapButtonUi();

        mMapBinding.tvFollowCamera.setOnClickListener(v -> {
            mFollowCamera = !mFollowCamera;
            mMapBinding.tvFollowCamera.setText(mFollowCamera ? "视角跟随: 开" : "视角跟随: 关");
            mMapBinding.tvFollowCamera.setBackgroundResource(
                    mFollowCamera ? R.drawable.bg_pill_status_active : R.drawable.bg_pill_status_idle);
            mMapBinding.tvFollowCamera.setTextColor(Color.parseColor(mFollowCamera ? "#059669" : "#64748B"));
        });

        mMapBinding.btnSpeedWalk.setOnClickListener(v -> selectRouteSpeedKey("setting_walk"));
        mMapBinding.btnSpeedRun.setOnClickListener(v -> selectRouteSpeedKey("setting_run"));
        mMapBinding.btnSpeedBike.setOnClickListener(v -> selectRouteSpeedKey("setting_bike"));
        updateSpeedButtonLabels();

        mMapBinding.btnRouteUndo.setOnClickListener(v -> {
            if (!mRouteWaypoints.isEmpty()) {
                mRouteWaypoints.remove(mRouteWaypoints.size() - 1);
                mSnappedRoutePoints.clear();
                mSnappedProviderLabel = "";
                if (mServiceBinder != null) mServiceBinder.stopRoute();
                if (mSnapToRoadEnabled && mRouteWaypoints.size() >= 2) {
                    renderRouteOnMap();
                    scheduleAutoSnap(180L);
                } else {
                    cancelPendingSnap();
                    if (mRouteWaypoints.size() < 2) {
                        mSnapToRoadEnabled = false;
                    }
                    updateSnapButtonUi();
                    renderRouteOnMap();
                }
            }
        });

        mMapBinding.btnRouteClear.setOnClickListener(v -> {
            cancelPendingSnap();
            if (mServiceBinder != null) mServiceBinder.stopRoute();
            mRouteWaypoints.clear();
            mSnappedRoutePoints.clear();
            mSnapToRoadEnabled = false;
            mSnappedProviderLabel = "";
            mMapBinding.btnRoutePlay.setText("开始移动");
            mMapBinding.progressRoute.setProgress(0);
            if (!isMockServStart) mOverlayManager.removeLivePositionMarker();
            updateSnapButtonUi();
            renderRouteOnMap();
        });

        mMapBinding.btnRouteStop.setOnClickListener(v -> {
            stopGoLocation();
            Snackbar.make(v, "已停止路线模拟", Snackbar.LENGTH_SHORT).show();
        });

        mMapBinding.btnRouteSave.setOnClickListener(v -> showSaveRouteDialog());

        mMapBinding.btnRoutePlay.setOnClickListener(v -> {
            if (mSnapInProgress) {
                GoUtils.DisplayToast(this, "正在吸附道路轨迹，请稍候...");
                return;
            }
            List<RoutePoint> effective = getEffectiveRoutePoints();
            if (effective.size() < 2) {
                GoUtils.DisplayToast(this, getString(R.string.route_need_two_points));
                return;
            }
            if (mServiceBinder != null && mServiceBinder.isRoutePlaying()) {
                mServiceBinder.pauseRoute();
                mMapBinding.btnRoutePlay.setText("继续移动");
                return;
            }
            if (mServiceBinder != null && mServiceBinder.isRoutePaused()) {
                mServiceBinder.resumeRoute();
                mMapBinding.btnRoutePlay.setText("暂停移动");
                GoUtils.DisplayToast(this, "已从断点继续路线移动");
                return;
            }
            if (!ensureMockPrerequisites()) return;
            if (!isMockServStart) {
                RoutePoint first = effective.get(0);
                mPendingStartRoute = true;
                startGoLocation(first.lat, first.lng);
            } else {
                startCurrentRoutePlayback();
            }
        });
    }

    private List<RoutePoint> getEffectiveRoutePoints() {
        if (mSnapToRoadEnabled && mSnappedRoutePoints.size() >= 2) {
            return mSnappedRoutePoints;
        }
        return mRouteWaypoints;
    }

    private void cancelPendingSnap() {
        mUiHandler.removeCallbacks(mAutoSnapRunnable);
        if (mRoutePlanService != null) {
            mRoutePlanService.cancelAll();
        }
        mSnapInProgress = false;
    }

    private void scheduleAutoSnap(long delayMs) {
        mUiHandler.removeCallbacks(mAutoSnapRunnable);
        if (!mSnapToRoadEnabled || mRouteWaypoints.size() < 2) {
            return;
        }
        mUiHandler.postDelayed(mAutoSnapRunnable, delayMs);
    }

    private void executeRoadSnap() {
        if (!mSnapToRoadEnabled || mRouteWaypoints.size() < 2) {
            mSnapInProgress = false;
            updateSnapButtonUi();
            return;
        }
        mUiHandler.removeCallbacks(mAutoSnapRunnable);
        mSnapInProgress = true;
        updateSnapButtonUi();
        renderRouteOnMap();

        String amapKey = sharedPreferences.getString("setting_amap_web_key", "");
        mRoutePlanService.snapToRoad(mRouteWaypoints, mActiveSpeedKey, amapKey, new RoutePlanService.RoutePlanCallback() {
            @Override
            public void onPlanned(List<RoutePoint> snappedPoints, String providerLabel) {
                mSnapInProgress = false;
                if (!mSnapToRoadEnabled || mRouteWaypoints.size() < 2) {
                    updateSnapButtonUi();
                    return;
                }
                mSnappedRoutePoints.clear();
                mSnappedRoutePoints.addAll(snappedPoints);
                mSnappedProviderLabel = providerLabel;
                if (mServiceBinder != null) mServiceBinder.stopRoute();
                updateSnapButtonUi();
                renderRouteOnMap();
                GoUtils.DisplayToast(MainActivity.this,
                        "已通过" + providerLabel + "吸附道路（" + snappedPoints.size() + " 个轨迹点）");
            }

            @Override
            public void onError(String message) {
                mSnapInProgress = false;
                mSnapToRoadEnabled = false;
                mSnappedRoutePoints.clear();
                mSnappedProviderLabel = "";
                updateSnapButtonUi();
                renderRouteOnMap();
                GoUtils.DisplayToast(MainActivity.this, message);
            }
        });
    }

    private void updateSnapButtonUi() {
        if (mMapBinding == null) return;
        if (mSnapInProgress) {
            mMapBinding.btnRouteSnap.setText("吸附中...");
            mMapBinding.btnRouteSnap.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        } else if (mSnapToRoadEnabled && mSnappedRoutePoints.size() >= 2) {
            mMapBinding.btnRouteSnap.setText("已吸附 ✓");
            mMapBinding.btnRouteSnap.setTextColor(Color.parseColor("#059669"));
        } else if (mSnapToRoadEnabled) {
            mMapBinding.btnRouteSnap.setText("吸附: 开");
            mMapBinding.btnRouteSnap.setTextColor(ContextCompat.getColor(this, R.color.brand_tint));
        } else {
            mMapBinding.btnRouteSnap.setText("吸附道路");
            mMapBinding.btnRouteSnap.setTextColor(ContextCompat.getColor(this, R.color.brand_tint));
        }
    }

    private void addRouteWaypointWgs(double wgsLat, double wgsLng) {
        double alt = parseDouble(sharedPreferences.getString("setting_altitude", "55.0"), 55.0);
        mRouteWaypoints.add(new RoutePoint(wgsLat, wgsLng, alt, "节点" + (mRouteWaypoints.size() + 1)));
        mSnappedRoutePoints.clear();
        mSnappedProviderLabel = "";
        renderRouteOnMap();
        if (mSnapToRoadEnabled && mRouteWaypoints.size() >= 2) {
            scheduleAutoSnap(320L);
        }
    }

    private void renderRouteOnMap() {
        List<RoutePoint> snapped = (mSnapToRoadEnabled && mSnappedRoutePoints.size() >= 2) ? mSnappedRoutePoints : null;
        mOverlayManager.renderRoute(mRouteWaypoints, snapped, new MapOverlayManager.RouteNodeInteractionListener() {
            @Override
            public void onNodeMoved(int index, double newWgsLat, double newWgsLng) {
                if (index >= 0 && index < mRouteWaypoints.size()) {
                    mRouteWaypoints.get(index).lat = newWgsLat;
                    mRouteWaypoints.get(index).lng = newWgsLng;
                    mSnappedRoutePoints.clear();
                    mSnappedProviderLabel = "";
                    if (mServiceBinder != null) mServiceBinder.stopRoute();
                    renderRouteOnMap();
                    if (mSnapToRoadEnabled && mRouteWaypoints.size() >= 2) {
                        scheduleAutoSnap(180L);
                    }
                }
            }

            @Override
            public void onNodeClicked(int index) {
                if (index < 0 || index >= mRouteWaypoints.size()) return;
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("节点 " + (index + 1))
                        .setMessage("长按可拖动调整位置，是否删除该节点？")
                        .setPositiveButton("删除节点", (d, w) -> {
                            mRouteWaypoints.remove(index);
                            mSnappedRoutePoints.clear();
                            mSnappedProviderLabel = "";
                            if (mServiceBinder != null) mServiceBinder.stopRoute();
                            if (mSnapToRoadEnabled && mRouteWaypoints.size() >= 2) {
                                renderRouteOnMap();
                                scheduleAutoSnap(180L);
                            } else {
                                cancelPendingSnap();
                                if (mRouteWaypoints.size() < 2) {
                                    mSnapToRoadEnabled = false;
                                }
                                updateSnapButtonUi();
                                renderRouteOnMap();
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });

        List<RoutePoint> effective = getEffectiveRoutePoints();
        int wpCount = mRouteWaypoints.size();
        if (!isMockServStart) {
            if (effective.size() >= 2) {
                RoutePoint first = effective.get(0);
                RoutePoint second = effective.get(1);
                float bearing = (float) RouteUtils.bearingBetween(first.lat, first.lng, second.lat, second.lng);
                mLiveWgsLat = first.lat;
                mLiveWgsLng = first.lng;
                mOverlayManager.updateLivePositionMarker(first.lat, first.lng, bearing);
            } else {
                mLiveWgsLat = Double.NaN;
                mLiveWgsLng = Double.NaN;
                mOverlayManager.removeLivePositionMarker();
            }
        }

        double dist = RouteUtils.calculateTotalDistance(effective);
        double speed = getActiveRouteSpeed();
        long etaSec = speed > 0 ? Math.round(dist / speed) : 0;
        mMapBinding.tvRouteNodes.setText(String.valueOf(wpCount));
        mMapBinding.tvRouteDist.setText(String.format(Locale.US, "%.2f km", dist / 1000.0));
        mMapBinding.tvRouteEta.setText(String.format(Locale.US, "%d分%d秒", etaSec / 60, etaSec % 60));

        if (!isMockServStart) {
            if (mSnapInProgress) {
                mMapBinding.tvRouteLiveTelemetry.setText("正在匹配真实道路轨迹...");
            } else if (wpCount == 0) {
                mMapBinding.tvRouteLiveTelemetry.setText("轻触地图添加起点与途经点（长按节点可拖动）");
            } else if (wpCount == 1) {
                mMapBinding.tvRouteLiveTelemetry.setText("已设起点，继续点击地图添加终点");
            } else if (snapped != null) {
                mMapBinding.tvRouteLiveTelemetry.setText(String.format(Locale.US,
                        "已吸附(%s) · %d 轨迹点 · 长按节点可微调",
                        mSnappedProviderLabel, snapped.size()));
            } else {
                RoutePoint first = mRouteWaypoints.get(0);
                mMapBinding.tvRouteLiveTelemetry.setText(String.format(Locale.US, "直线路径 · 起点 %.5f, %.5f", first.lat, first.lng));
            }
        }
    }

    private void startCurrentRoutePlayback() {
        List<RoutePoint> effective = getEffectiveRoutePoints();
        if (mServiceBinder == null || effective.size() < 2) return;
        double speed = getActiveRouteSpeed();
        boolean loop = sharedPreferences.getBoolean("setting_route_loop", false);
        mServiceBinder.setSpeedMode(mActiveSpeedKey, speed);
        mServiceBinder.startRoute(effective, speed, loop);
        mMapBinding.btnRoutePlay.setText("暂停移动");
        updateStatusIndicators();
        GoUtils.DisplayToast(this, "路线模拟移动已启动");
    }

    private void selectRouteSpeedKey(String prefKey) {
        boolean wasBike = "setting_bike".equals(mActiveSpeedKey);
        boolean isBike = "setting_bike".equals(prefKey);
        mActiveSpeedKey = prefKey;
        updateSpeedButtonLabels();
        if (mServiceBinder != null) mServiceBinder.setSpeedMode(mActiveSpeedKey, getActiveRouteSpeed());
        if (mSnapToRoadEnabled && mRouteWaypoints.size() >= 2 && wasBike != isBike) {
            mSnappedRoutePoints.clear();
            mSnappedProviderLabel = "";
            renderRouteOnMap();
            scheduleAutoSnap(150L);
        } else {
            renderRouteOnMap();
        }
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
        double walk = parseDouble(sharedPreferences.getString("setting_walk", "1.2"), 1.2);
        double run = parseDouble(sharedPreferences.getString("setting_run", "3.6"), 3.6);
        double bike = parseDouble(sharedPreferences.getString("setting_bike", "10.0"), 10.0);
        mMapBinding.btnSpeedWalk.setText(String.format(Locale.US, "步行 %.1f", walk));
        mMapBinding.btnSpeedRun.setText(String.format(Locale.US, "跑步 %.1f", run));
        mMapBinding.btnSpeedBike.setText(String.format(Locale.US, "骑行 %.1f", bike));

        applySegmentStyle(mMapBinding.btnSpeedWalk, "setting_walk".equals(mActiveSpeedKey));
        applySegmentStyle(mMapBinding.btnSpeedRun, "setting_run".equals(mActiveSpeedKey));
        applySegmentStyle(mMapBinding.btnSpeedBike, "setting_bike".equals(mActiveSpeedKey));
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

    private void updateStatusIndicators() {
        if (isMockServStart) {
            mMapBinding.tvTopStatusPill.setText("● 运行中");
            mMapBinding.tvTopStatusPill.setBackgroundResource(R.drawable.bg_pill_status_active);
            mMapBinding.tvTopStatusPill.setTextColor(Color.parseColor("#059669"));
        } else {
            mMapBinding.tvTopStatusPill.setText("● 待机");
            mMapBinding.tvTopStatusPill.setBackgroundResource(R.drawable.bg_pill_status_idle);
            mMapBinding.tvTopStatusPill.setTextColor(Color.parseColor("#64748B"));
        }

        boolean hasPoint = !Double.isNaN(mSelectedWgsLat) && !Double.isNaN(mSelectedWgsLng);
        if (isMockServStart) {
            mMapBinding.tvSingleStatus.setText("● 定位运行中");
            mMapBinding.tvSingleStatus.setBackgroundResource(R.drawable.bg_pill_status_active);
            mMapBinding.tvSingleStatus.setTextColor(Color.parseColor("#059669"));
            mMapBinding.btnSingleStart.setText(hasPoint ? "传送到选中位置" : "更新模拟位置");
            mMapBinding.btnSingleStop.setVisibility(View.VISIBLE);
        } else {
            mMapBinding.tvSingleStatus.setText("单点选点");
            mMapBinding.tvSingleStatus.setBackgroundResource(R.drawable.bg_pill_status_idle);
            mMapBinding.tvSingleStatus.setTextColor(Color.parseColor("#0F766E"));
            mMapBinding.btnSingleStart.setText("启动单点定位");
            mMapBinding.btnSingleStop.setVisibility(View.GONE);
        }
        mMapBinding.tvSinglePlace.setText(hasPoint && !TextUtils.isEmpty(mSelectedName) ? mSelectedName : "轻触地图任意位置选点");
        mMapBinding.tvSingleCoords.setText(hasPoint
                ? String.format(Locale.US, "WGS84: %.6f, %.6f", mSelectedWgsLat, mSelectedWgsLng)
                : "WGS84: -- , --");
        mMapBinding.btnRouteStop.setVisibility(isMockServStart ? View.VISIBLE : View.GONE);
    }

    @SuppressLint("MissingPermission")
    private void startRealLocationUpdates() {
        if (mRealLocListening || ServiceGo.isRunning()) return;
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        try {
            if (mRealLocationManager == null) {
                mRealLocationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            }
            if (mRealLocationManager == null) return;
            if (mRealLocationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                mRealLocationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3000L, 5f, mRealLocationListener);
            }
            if (mRealLocationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                mRealLocationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 10f, mRealLocationListener);
            }
            mRealLocListening = true;
        } catch (Exception ignored) {}
    }

    private void stopRealLocationUpdates() {
        if (!mRealLocListening || mRealLocationManager == null) return;
        try {
            mRealLocationManager.removeUpdates(mRealLocationListener);
        } catch (Exception ignored) {}
        mRealLocListening = false;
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
                boolean isMock = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        ? loc.isMock()
                        : loc.isFromMockProvider();
                if (!isMock && !ServiceGo.isRunning()) {
                    mRealWgsLat = loc.getLatitude();
                    mRealWgsLng = loc.getLongitude();
                    mOverlayManager.updateRealLocationMarker(mRealWgsLat, mRealWgsLng);
                }
                mOverlayManager.centerOnWgs(loc.getLatitude(), loc.getLongitude(), 16.0);
            }
        } catch (Exception ignored) {}
    }

    private void showSaveRouteDialog() {
        List<RoutePoint> effective = getEffectiveRoutePoints();
        if (effective.size() < 2) {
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
                    final String finalName = name.isEmpty()
                            ? "路线 " + GoUtils.timeStamp2Date(String.valueOf(System.currentTimeMillis() / 1000L))
                            : name;
                    final List<RoutePoint> copy = new ArrayList<>(effective);
                    final double dist = RouteUtils.calculateTotalDistance(copy);
                    AppExecutors.diskIO(() -> {
                        mRouteDb.insertRoute(finalName, copy, dist, "");
                        AppExecutors.mainThread(() -> GoUtils.DisplayToast(this, getString(R.string.route_save_ok)));
                    });
                })
                .setNegativeButton("取消", null)
                .show();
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
                selectWgsPoint(wgsLat, wgsLng, String.format(Locale.US, "坐标定位 (%.4f, %.4f)", wgsLat, wgsLng), true);
                mOverlayManager.centerOnWgs(wgsLat, wgsLng, 16.0);
                alertDialog.dismiss();
            } catch (NumberFormatException e) {
                GoUtils.DisplayToast(this, getString(R.string.app_error_input));
            }
        });
    }

    private void recordWgsLocationAsync(double wgsLng, double wgsLat, String name) {
        AppExecutors.diskIO(() -> {
            double[] bd = MapUtils.wgs2bd09(wgsLng, wgsLat);
            ContentValues cv = new ContentValues();
            cv.put(DataBaseHistoryLocation.DB_COLUMN_LOCATION,
                    !TextUtils.isEmpty(name) ? name : getString(R.string.history_location_default_name));
            cv.put(DataBaseHistoryLocation.DB_COLUMN_LONGITUDE_WGS84, String.valueOf(wgsLng));
            cv.put(DataBaseHistoryLocation.DB_COLUMN_LATITUDE_WGS84, String.valueOf(wgsLat));
            cv.put(DataBaseHistoryLocation.DB_COLUMN_TIMESTAMP, System.currentTimeMillis() / 1000L);
            cv.put(DataBaseHistoryLocation.DB_COLUMN_LONGITUDE_CUSTOM, String.valueOf(bd[0]));
            cv.put(DataBaseHistoryLocation.DB_COLUMN_LATITUDE_CUSTOM, String.valueOf(bd[1]));
            DataBaseHistoryLocation.saveHistoryLocation(mLocDbHelper.getWritableDatabase(), cv);
        });
    }

    private void saveSearchHistoryAsync(String query) {
        AppExecutors.diskIO(() -> {
            ContentValues cv = new ContentValues();
            cv.put(DataBaseHistorySearch.DB_COLUMN_KEY, query);
            cv.put(DataBaseHistorySearch.DB_COLUMN_TIMESTAMP, System.currentTimeMillis() / 1000L);
            DataBaseHistorySearch.saveHistorySearch(mSearchDbHelper.getWritableDatabase(), cv);
        });
    }

    private void copyCoordsToClipboard(double lat, double lng) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("WGS84", String.format(Locale.US, "%.6f, %.6f", lat, lng)));
            GoUtils.DisplayToast(this, getString(R.string.app_location_copy));
        }
    }

    private void hideKeyboard(View v) {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    private static double parseDouble(String raw, double fallback) {
        if (raw == null) return fallback;
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static class SearchResultAdapter extends RecyclerView.Adapter<SearchResultAdapter.VH> {
        interface OnPoiClickListener {
            void onPoiClick(LocationSearchService.PoiItem item);
        }

        private final List<LocationSearchService.PoiItem> items = new ArrayList<>();
        private final OnPoiClickListener listener;

        SearchResultAdapter(OnPoiClickListener listener) {
            this.listener = listener;
        }

        void submit(List<LocationSearchService.PoiItem> next) {
            items.clear();
            items.addAll(next);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_list_card, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            LocationSearchService.PoiItem item = items.get(position);
            holder.title.setText(item.name);
            holder.sub.setText(item.address);
            holder.itemView.setOnClickListener(v -> listener.onPoiClick(item));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class VH extends RecyclerView.ViewHolder {
            final TextView title;
            final TextView sub;

            VH(@NonNull View itemView) {
                super(itemView);
                title = itemView.findViewById(android.R.id.text1);
                sub = itemView.findViewById(android.R.id.text2);
            }
        }
    }
}
