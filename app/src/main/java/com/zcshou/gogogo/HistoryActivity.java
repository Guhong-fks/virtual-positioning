package com.zcshou.gogogo;

import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Bundle;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.preference.PreferenceManager;

import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.SearchView;
import android.widget.SimpleAdapter;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import com.zcshou.database.DataBaseHistoryLocation;
import com.zcshou.database.RoutePoint;
import com.zcshou.utils.GoUtils;
import com.zcshou.utils.GpxUtils;

public class HistoryActivity extends BaseActivity {
    public static final String KEY_ID = "KEY_ID";
    public static final String KEY_LOCATION = "KEY_LOCATION";
    public static final String KEY_RAW_LOCATION = "KEY_RAW_LOCATION";
    public static final String KEY_TIME = "KEY_TIME";
    public static final String KEY_LNG_LAT_WGS = "KEY_LNG_LAT_WGS";
    public static final String KEY_LNG_LAT_CUSTOM = "KEY_LNG_LAT_CUSTOM";
    public static final String KEY_FAVORITE = "KEY_FAVORITE";
    public static final String KEY_PINNED = "KEY_PINNED";
    public static final String KEY_GROUP = "KEY_GROUP";
    public static final String KEY_WGS_LNG = "KEY_WGS_LNG";
    public static final String KEY_WGS_LAT = "KEY_WGS_LAT";

    private ListView mRecordListView;
    private TextView noRecordText;
    private LinearLayout mSearchLayout;
    private Spinner mGroupSpinner;
    private SQLiteDatabase mHistoryLocationDB;
    private List<Map<String, Object>> mAllRecord = new ArrayList<>();
    private List<Map<String, Object>> mDisplayedRecord = new ArrayList<>();
    private SharedPreferences sharedPreferences;

    private boolean mOnlyFav = false;
    private String mSelectedGroup = "";
    private RoutePoint mPendingExportPoint;

    private final ActivityResultLauncher<String> mExportGpxLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/gpx+xml"), this::handleExportGpxUri);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().setStatusBarColor(getResources().getColor(R.color.colorPrimary, this.getTheme()));

        setContentView(R.layout.activity_history);

        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
        }

        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);

        initLocationDataBase();
        initFilterBar();
        initSearchView();
        initRecordListView();
    }

    @Override
    protected void onDestroy() {
        if (mHistoryLocationDB != null) {
            mHistoryLocationDB.close();
        }
        super.onDestroy();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_history, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();

        if (id == android.R.id.home) {
            this.finish();
            return true;
        } else if (id == R.id.action_delete) {
            new AlertDialog.Builder(HistoryActivity.this)
                    .setTitle("警告")
                    .setMessage("确定要删除全部历史记录吗?")
                    .setPositiveButton("确定",
                            (dialog, which) -> {
                                if (deleteRecord(-1)) {
                                    GoUtils.DisplayToast(this, getResources().getString(R.string.history_delete_ok));
                                    refreshGroupSpinner();
                                    updateRecordList();
                                }
                            })
                    .setNegativeButton("取消", null)
                    .show();
            return true;
        }

        return super.onOptionsItemSelected(item);
    }

    private void initLocationDataBase() {
        try {
            DataBaseHistoryLocation hisLocDBHelper = new DataBaseHistoryLocation(getApplicationContext());
            mHistoryLocationDB = hisLocDBHelper.getWritableDatabase();
        } catch (Exception e) {
            Log.e("HistoryActivity", "ERROR - initLocationDataBase");
        }

        recordArchive();
    }

    private void initFilterBar() {
        Button btnAll = findViewById(R.id.btn_filter_all);
        Button btnFav = findViewById(R.id.btn_filter_fav);
        mGroupSpinner = findViewById(R.id.spinner_group_filter);

        btnAll.setOnClickListener(v -> {
            mOnlyFav = false;
            updateRecordList();
        });
        btnFav.setOnClickListener(v -> {
            mOnlyFav = true;
            updateRecordList();
        });

        refreshGroupSpinner();
    }

    private void refreshGroupSpinner() {
        if (mGroupSpinner == null || mHistoryLocationDB == null) return;
        List<String> groups = new ArrayList<>();
        groups.add("全部分组");
        groups.addAll(DataBaseHistoryLocation.queryGroups(mHistoryLocationDB));
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, groups);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        mGroupSpinner.setAdapter(adapter);
        mGroupSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                mSelectedGroup = pos == 0 ? "" : groups.get(pos);
                updateRecordList();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private List<Map<String, Object>> fetchAllRecord() {
        List<Map<String, Object>> data = new ArrayList<>();
        if (mHistoryLocationDB == null) return data;

        StringBuilder selection = new StringBuilder(DataBaseHistoryLocation.DB_COLUMN_ID + " > 0");
        List<String> args = new ArrayList<>();
        if (mOnlyFav) {
            selection.append(" AND ").append(DataBaseHistoryLocation.DB_COLUMN_FAVORITE).append(" = 1");
        }
        if (mSelectedGroup != null && !mSelectedGroup.isEmpty()) {
            selection.append(" AND ").append(DataBaseHistoryLocation.DB_COLUMN_GROUP).append(" = ?");
            args.add(mSelectedGroup);
        }

        try (Cursor cursor = mHistoryLocationDB.query(
                DataBaseHistoryLocation.TABLE_NAME,
                null,
                selection.toString(),
                args.toArray(new String[0]),
                null,
                null,
                DataBaseHistoryLocation.DB_COLUMN_PINNED + " DESC, " + DataBaseHistoryLocation.DB_COLUMN_TIMESTAMP + " DESC",
                null)) {

            int colId = cursor.getColumnIndexOrThrow(DataBaseHistoryLocation.DB_COLUMN_ID);
            int colLoc = cursor.getColumnIndexOrThrow(DataBaseHistoryLocation.DB_COLUMN_LOCATION);
            int colWgsLng = cursor.getColumnIndexOrThrow(DataBaseHistoryLocation.DB_COLUMN_LONGITUDE_WGS84);
            int colWgsLat = cursor.getColumnIndexOrThrow(DataBaseHistoryLocation.DB_COLUMN_LATITUDE_WGS84);
            int colTs = cursor.getColumnIndexOrThrow(DataBaseHistoryLocation.DB_COLUMN_TIMESTAMP);
            int colBdLng = cursor.getColumnIndexOrThrow(DataBaseHistoryLocation.DB_COLUMN_LONGITUDE_CUSTOM);
            int colBdLat = cursor.getColumnIndexOrThrow(DataBaseHistoryLocation.DB_COLUMN_LATITUDE_CUSTOM);
            int colFav = cursor.getColumnIndex(DataBaseHistoryLocation.DB_COLUMN_FAVORITE);
            int colPin = cursor.getColumnIndex(DataBaseHistoryLocation.DB_COLUMN_PINNED);
            int colGroup = cursor.getColumnIndex(DataBaseHistoryLocation.DB_COLUMN_GROUP);

            while (cursor.moveToNext()) {
                Map<String, Object> item = new HashMap<>();
                int ID = cursor.getInt(colId);
                String rawLoc = cursor.getString(colLoc);
                String Longitude = cursor.getString(colWgsLng);
                String Latitude = cursor.getString(colWgsLat);
                long TimeStamp = cursor.getLong(colTs);
                String BD09Longitude = cursor.getString(colBdLng);
                String BD09Latitude = cursor.getString(colBdLat);
                boolean favorite = colFav >= 0 && cursor.getInt(colFav) == 1;
                boolean pinned = colPin >= 0 && cursor.getInt(colPin) == 1;
                String group = colGroup >= 0 ? cursor.getString(colGroup) : "";

                double doubleLongitude = BigDecimal.valueOf(Double.parseDouble(Longitude)).setScale(11, RoundingMode.HALF_UP).doubleValue();
                double doubleLatitude = BigDecimal.valueOf(Double.parseDouble(Latitude)).setScale(11, RoundingMode.HALF_UP).doubleValue();
                double doubleBDLongitude = BigDecimal.valueOf(Double.parseDouble(BD09Longitude)).setScale(11, RoundingMode.HALF_UP).doubleValue();
                double doubleBDLatitude = BigDecimal.valueOf(Double.parseDouble(BD09Latitude)).setScale(11, RoundingMode.HALF_UP).doubleValue();

                StringBuilder displayName = new StringBuilder();
                if (pinned) displayName.append("[置顶] ");
                if (favorite) displayName.append("★ ");
                if (group != null && !group.isEmpty()) displayName.append("[").append(group).append("] ");
                displayName.append(rawLoc != null ? rawLoc : "");

                item.put(KEY_ID, Integer.toString(ID));
                item.put(KEY_LOCATION, displayName.toString());
                item.put(KEY_RAW_LOCATION, rawLoc != null ? rawLoc : "");
                item.put(KEY_TIME, GoUtils.timeStamp2Date(Long.toString(TimeStamp)));
                item.put(KEY_LNG_LAT_WGS, "[经度:" + doubleLongitude + " 纬度:" + doubleLatitude + "]");
                item.put(KEY_LNG_LAT_CUSTOM, "[经度:" + doubleBDLongitude + " 纬度:" + doubleBDLatitude + "]");
                item.put(KEY_FAVORITE, favorite);
                item.put(KEY_PINNED, pinned);
                item.put(KEY_GROUP, group != null ? group : "");
                item.put(KEY_WGS_LNG, doubleLongitude);
                item.put(KEY_WGS_LAT, doubleLatitude);
                data.add(item);
            }
        } catch (Exception e) {
            data.clear();
            Log.e("HistoryActivity", "ERROR - fetchAllRecord");
        }

        return data;
    }

    private void recordArchive() {
        double limits;
        try {
            limits = Double.parseDouble(sharedPreferences.getString("setting_history_expiration", getResources().getString(R.string.history_expiration)));
        } catch (NumberFormatException e) {
            limits = 7;
        }
        final long weekSecond = (long) (limits * 24 * 60 * 60);

        try {
            // 仅清理未收藏且未置顶的过期历史记录
            mHistoryLocationDB.delete(DataBaseHistoryLocation.TABLE_NAME,
                    DataBaseHistoryLocation.DB_COLUMN_TIMESTAMP + " < ? AND "
                            + DataBaseHistoryLocation.DB_COLUMN_FAVORITE + " = 0 AND "
                            + DataBaseHistoryLocation.DB_COLUMN_PINNED + " = 0",
                    new String[]{Long.toString(System.currentTimeMillis() / 1000 - weekSecond)});
        } catch (Exception e) {
            Log.e("HistoryActivity", "ERROR - recordArchive");
        }
    }

    private boolean deleteRecord(int ID) {
        boolean deleteRet = true;
        try {
            if (ID <= -1) {
                mHistoryLocationDB.delete(DataBaseHistoryLocation.TABLE_NAME, null, null);
            } else {
                mHistoryLocationDB.delete(DataBaseHistoryLocation.TABLE_NAME,
                        DataBaseHistoryLocation.DB_COLUMN_ID + " = ?", new String[]{Integer.toString(ID)});
            }
        } catch (Exception e) {
            deleteRet = false;
            Log.e("HistoryActivity", "ERROR - deleteRecord");
        }
        return deleteRet;
    }

    private void bindAdapter(List<Map<String, Object>> records) {
        mDisplayedRecord = records;
        SimpleAdapter simAdapt = new SimpleAdapter(
                HistoryActivity.this,
                records,
                R.layout.history_item,
                new String[]{KEY_ID, KEY_LOCATION, KEY_TIME, KEY_LNG_LAT_WGS, KEY_LNG_LAT_CUSTOM},
                new int[]{R.id.LocationID, R.id.LocationText, R.id.TimeText, R.id.WGSLatLngText, R.id.BDLatLngText});
        mRecordListView.setAdapter(simAdapt);
    }

    private void initSearchView() {
        SearchView mSearchView = findViewById(R.id.searchView);
        mSearchView.onActionViewExpanded();
        mSearchView.setSubmitButtonEnabled(false);
        mSearchView.setFocusable(false);
        mSearchView.clearFocus();
        mSearchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {
                return false;
            }

            @Override
            public boolean onQueryTextChange(String newText) {
                if (TextUtils.isEmpty(newText)) {
                    bindAdapter(mAllRecord);
                } else {
                    List<Map<String, Object>> searchRet = new ArrayList<>();
                    for (Map<String, Object> record : mAllRecord) {
                        if (record.toString().contains(newText)) {
                            searchRet.add(record);
                        }
                    }
                    if (!searchRet.isEmpty()) {
                        bindAdapter(searchRet);
                    } else {
                        GoUtils.DisplayToast(HistoryActivity.this, getResources().getString(R.string.history_error_search));
                        bindAdapter(mAllRecord);
                    }
                }
                return false;
            }
        });
    }

    private void showDeleteDialog(String locID) {
        new AlertDialog.Builder(this)
                .setTitle("警告")
                .setMessage("确定要删除该项历史记录吗?")
                .setPositiveButton("确定", (dialog, whichButton) -> {
                    if (deleteRecord(Integer.parseInt(locID))) {
                        GoUtils.DisplayToast(HistoryActivity.this, getResources().getString(R.string.history_delete_ok));
                        refreshGroupSpinner();
                        updateRecordList();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showInputDialog(String locID, String name) {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(name);

        new AlertDialog.Builder(this)
                .setTitle("名称")
                .setView(input)
                .setPositiveButton("确认", (dialog, whichButton) -> {
                    DataBaseHistoryLocation.updateHistoryLocation(mHistoryLocationDB, locID, input.getText().toString());
                    updateRecordList();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showGroupDialog(String locID, String currentGroup) {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint("输入分组名（留空清除分组）");
        input.setText(currentGroup);

        new AlertDialog.Builder(this)
                .setTitle("设置分组")
                .setView(input)
                .setPositiveButton("确认", (dialog, whichButton) -> {
                    DataBaseHistoryLocation.setGroup(mHistoryLocationDB, locID, input.getText().toString());
                    refreshGroupSpinner();
                    updateRecordList();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void handleExportGpxUri(Uri uri) {
        if (uri == null || mPendingExportPoint == null) return;
        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
            if (os != null) {
                String gpx = GpxUtils.generateGpx(Collections.singletonList(mPendingExportPoint), mPendingExportPoint.name);
                os.write(gpx.getBytes(StandardCharsets.UTF_8));
                os.flush();
                GoUtils.DisplayToast(this, getString(R.string.gpx_export_ok));
            }
        } catch (Exception e) {
            GoUtils.DisplayToast(this, getString(R.string.gpx_export_error));
        } finally {
            mPendingExportPoint = null;
        }
    }

    private String[] randomOffset(String longitude, String latitude) {
        String max_offset_default = getResources().getString(R.string.setting_random_offset_default);
        double lon_max_offset = Double.parseDouble(Objects.requireNonNull(sharedPreferences.getString("setting_lon_max_offset", max_offset_default)));
        double lat_max_offset = Double.parseDouble(Objects.requireNonNull(sharedPreferences.getString("setting_lat_max_offset", max_offset_default)));
        double lon = Double.parseDouble(longitude);
        double lat = Double.parseDouble(latitude);

        double randomLonOffset = (Math.random() * 2 - 1) * lon_max_offset;
        double randomLatOffset = (Math.random() * 2 - 1) * lat_max_offset;

        lon += randomLonOffset / 111320;
        lat += randomLatOffset / 110574;

        String offsetMessage = String.format(Locale.US, "经度偏移: %.2f米\n纬度偏移: %.2f米", randomLonOffset, randomLatOffset);
        GoUtils.DisplayToast(this, offsetMessage);

        return new String[]{String.valueOf(lon), String.valueOf(lat)};
    }

    private void initRecordListView() {
        noRecordText = findViewById(R.id.record_no_textview);
        mSearchLayout = findViewById(R.id.search_linear);
        mRecordListView = findViewById(R.id.record_list_view);
        mRecordListView.setOnItemClickListener((adapterView, view, i, l) -> {
            String bd09Longitude;
            String bd09Latitude;
            String name = (String) ((TextView) view.findViewById(R.id.LocationText)).getText();
            String bd09LatLng = (String) ((TextView) view.findViewById(R.id.BDLatLngText)).getText();
            bd09LatLng = bd09LatLng.substring(bd09LatLng.indexOf('[') + 1, bd09LatLng.indexOf(']'));
            String[] latLngStr = bd09LatLng.split(" ");
            bd09Longitude = latLngStr[0].substring(latLngStr[0].indexOf(':') + 1);
            bd09Latitude = latLngStr[1].substring(latLngStr[1].indexOf(':') + 1);

            if (sharedPreferences.getBoolean("setting_random_offset", false)) {
                String[] offsetResult = randomOffset(bd09Longitude, bd09Latitude);
                bd09Longitude = offsetResult[0];
                bd09Latitude = offsetResult[1];
            }

            if (!MainActivity.showLocation(name, bd09Longitude, bd09Latitude)) {
                GoUtils.DisplayToast(this, getResources().getString(R.string.history_error_location));
            }
            this.finish();
        });

        mRecordListView.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= mDisplayedRecord.size()) return false;
            Map<String, Object> rec = mDisplayedRecord.get(position);
            String locID = String.valueOf(rec.get(KEY_ID));
            String rawName = String.valueOf(rec.get(KEY_RAW_LOCATION));
            boolean fav = Boolean.TRUE.equals(rec.get(KEY_FAVORITE));
            boolean pinned = Boolean.TRUE.equals(rec.get(KEY_PINNED));
            String group = String.valueOf(rec.get(KEY_GROUP));

            PopupMenu popupMenu = new PopupMenu(HistoryActivity.this, view);
            popupMenu.setGravity(Gravity.END | Gravity.BOTTOM);
            popupMenu.getMenu().add(pinned ? "取消置顶" : "置顶");
            popupMenu.getMenu().add(fav ? "取消收藏" : "收藏");
            popupMenu.getMenu().add("设置分组");
            popupMenu.getMenu().add("编辑");
            popupMenu.getMenu().add("导出 GPX");
            popupMenu.getMenu().add("删除");

            popupMenu.setOnMenuItemClickListener(item -> {
                switch (item.getTitle().toString()) {
                    case "置顶":
                    case "取消置顶":
                        DataBaseHistoryLocation.setPinned(mHistoryLocationDB, locID, !pinned);
                        updateRecordList();
                        return true;
                    case "收藏":
                    case "取消收藏":
                        DataBaseHistoryLocation.setFavorite(mHistoryLocationDB, locID, !fav);
                        updateRecordList();
                        return true;
                    case "设置分组":
                        showGroupDialog(locID, group);
                        return true;
                    case "编辑":
                        showInputDialog(locID, rawName);
                        return true;
                    case "导出 GPX":
                        double lat = (Double) Objects.requireNonNull(rec.get(KEY_WGS_LAT));
                        double lng = (Double) Objects.requireNonNull(rec.get(KEY_WGS_LNG));
                        mPendingExportPoint = new RoutePoint(lat, lng, 55.0, rawName);
                        mExportGpxLauncher.launch((rawName.isEmpty() ? "location" : rawName) + ".gpx");
                        return true;
                    case "删除":
                        showDeleteDialog(locID);
                        return true;
                    default:
                        return false;
                }
            });

            popupMenu.show();
            return true;
        });

        updateRecordList();
    }

    private void updateRecordList() {
        mAllRecord = fetchAllRecord();

        if (mAllRecord.isEmpty()) {
            mRecordListView.setVisibility(View.GONE);
            mSearchLayout.setVisibility(View.GONE);
            noRecordText.setVisibility(View.VISIBLE);
        } else {
            noRecordText.setVisibility(View.GONE);
            mRecordListView.setVisibility(View.VISIBLE);
            mSearchLayout.setVisibility(View.VISIBLE);
            bindAdapter(mAllRecord);
        }
    }
}
