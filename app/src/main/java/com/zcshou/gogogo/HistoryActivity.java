package com.zcshou.gogogo;

import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.PopupMenu;
import android.widget.SearchView;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.zcshou.database.DataBaseHistoryLocation;
import com.zcshou.database.RoutePoint;
import com.zcshou.gogogo.databinding.ActivityHistoryBinding;
import com.zcshou.utils.AppExecutors;
import com.zcshou.utils.GoUtils;
import com.zcshou.utils.GpxUtils;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public class HistoryActivity extends BaseActivity {
    public static final String KEY_ID = "KEY_ID";
    public static final String KEY_LOCATION = "KEY_LOCATION";
    public static final String KEY_TIME = "KEY_TIME";
    public static final String KEY_LNG_LAT_WGS = "KEY_LNG_LAT_WGS";
    public static final String KEY_LNG_LAT_CUSTOM = "KEY_LNG_LAT_CUSTOM";
    public static final String KEY_WGS_LNG = "KEY_WGS_LNG";
    public static final String KEY_WGS_LAT = "KEY_WGS_LAT";

    public static final String EXTRA_WGS_LAT = "EXTRA_WGS_LAT";
    public static final String EXTRA_WGS_LNG = "EXTRA_WGS_LNG";
    public static final String EXTRA_NAME = "EXTRA_NAME";

    private static class HistoryRecord {
        final String id;
        final String rawName;
        final String displayName;
        final String timeText;
        final String wgsText;
        final double wgsLat;
        final double wgsLng;
        final boolean favorite;
        final boolean pinned;
        final String group;

        HistoryRecord(String id, String rawName, String displayName, String timeText, String wgsText,
                      double wgsLat, double wgsLng, boolean favorite, boolean pinned, String group) {
            this.id = id;
            this.rawName = rawName;
            this.displayName = displayName;
            this.timeText = timeText;
            this.wgsText = wgsText;
            this.wgsLat = wgsLat;
            this.wgsLng = wgsLng;
            this.favorite = favorite;
            this.pinned = pinned;
            this.group = group;
        }
    }

    private ActivityHistoryBinding mBinding;
    private DataBaseHistoryLocation mDbHelper;
    private SharedPreferences sharedPreferences;
    private HistoryAdapter mAdapter;
    private List<HistoryRecord> mAllRecords = new ArrayList<>();

    private boolean mOnlyFav = false;
    private String mSelectedGroup = "";
    private String mSearchQuery = "";
    private RoutePoint mPendingExportPoint;

    private final ActivityResultLauncher<String> mExportGpxLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/gpx+xml"), this::handleExportGpxUri);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mBinding = ActivityHistoryBinding.inflate(getLayoutInflater());
        setContentView(mBinding.getRoot());

        setSupportActionBar(mBinding.historyToolbar);
        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
            actionBar.setTitle(R.string.app_history);
        }
        applySystemBarInsets(mBinding.historyTopBar, mBinding.recordRecyclerView, true);

        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);
        mDbHelper = new DataBaseHistoryLocation(getApplicationContext());

        setupRecyclerView();
        setupFilterBar();
        setupSearchView();

        AppExecutors.diskIO(() -> {
            archiveExpiredRecords();
            AppExecutors.mainThread(() -> {
                refreshGroupSpinner();
                loadRecordsAsync();
            });
        });
    }

    @Override
    protected void onDestroy() {
        if (mDbHelper != null) mDbHelper.close();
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
            finish();
            return true;
        } else if (id == R.id.action_delete) {
            new AlertDialog.Builder(this)
                    .setTitle("警告")
                    .setMessage("确定要删除全部历史记录吗?")
                    .setPositiveButton("确定", (dialog, which) -> AppExecutors.diskIO(() -> {
                        try {
                            mDbHelper.getWritableDatabase().delete(DataBaseHistoryLocation.TABLE_NAME, null, null);
                            AppExecutors.mainThread(() -> {
                                GoUtils.DisplayToast(this, getString(R.string.history_delete_ok));
                                refreshGroupSpinner();
                                loadRecordsAsync();
                            });
                        } catch (Exception e) {
                            Log.e("HistoryActivity", "delete all error", e);
                        }
                    }))
                    .setNegativeButton("取消", null)
                    .show();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void setupRecyclerView() {
        mAdapter = new HistoryAdapter();
        mBinding.recordRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        mBinding.recordRecyclerView.addItemDecoration(new DividerItemDecoration(this, DividerItemDecoration.VERTICAL));
        mBinding.recordRecyclerView.setAdapter(mAdapter);
    }

    private void setupFilterBar() {
        mBinding.btnFilterAll.setOnClickListener(v -> {
            mOnlyFav = false;
            loadRecordsAsync();
        });
        mBinding.btnFilterFav.setOnClickListener(v -> {
            mOnlyFav = true;
            loadRecordsAsync();
        });
    }

    private void refreshGroupSpinner() {
        AppExecutors.diskIO(() -> {
            List<String> groups = new ArrayList<>();
            groups.add("全部分组");
            groups.addAll(DataBaseHistoryLocation.queryGroups(mDbHelper.getReadableDatabase()));
            AppExecutors.mainThread(() -> {
                ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, groups);
                adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                mBinding.spinnerGroupFilter.setAdapter(adapter);
                mBinding.spinnerGroupFilter.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                        mSelectedGroup = pos == 0 ? "" : groups.get(pos);
                        loadRecordsAsync();
                    }

                    @Override
                    public void onNothingSelected(AdapterView<?> parent) {}
                });
            });
        });
    }

    private void setupSearchView() {
        mBinding.searchView.onActionViewExpanded();
        mBinding.searchView.setSubmitButtonEnabled(false);
        mBinding.searchView.setFocusable(false);
        mBinding.searchView.clearFocus();
        mBinding.searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {
                return false;
            }

            @Override
            public boolean onQueryTextChange(String newText) {
                mSearchQuery = newText != null ? newText.trim() : "";
                applySearchFilter();
                return false;
            }
        });
    }

    private void archiveExpiredRecords() {
        double limits = 7;
        try {
            limits = Double.parseDouble(sharedPreferences.getString("setting_history_expiration", getString(R.string.history_expiration)));
        } catch (NumberFormatException ignored) {}
        long expireSec = (long) (limits * 24 * 60 * 60);
        try {
            mDbHelper.getWritableDatabase().delete(
                    DataBaseHistoryLocation.TABLE_NAME,
                    DataBaseHistoryLocation.DB_COLUMN_TIMESTAMP + " < ? AND "
                            + DataBaseHistoryLocation.DB_COLUMN_FAVORITE + " = 0 AND "
                            + DataBaseHistoryLocation.DB_COLUMN_PINNED + " = 0",
                    new String[]{Long.toString(System.currentTimeMillis() / 1000L - expireSec)}
            );
        } catch (Exception e) {
            Log.e("HistoryActivity", "archiveExpiredRecords error", e);
        }
    }

    private void loadRecordsAsync() {
        boolean onlyFav = mOnlyFav;
        String group = mSelectedGroup;
        AppExecutors.diskIO(() -> {
            List<HistoryRecord> list = new ArrayList<>();
            SQLiteDatabase db = mDbHelper.getReadableDatabase();
            StringBuilder selection = new StringBuilder(DataBaseHistoryLocation.DB_COLUMN_ID + " > 0");
            List<String> args = new ArrayList<>();
            if (onlyFav) {
                selection.append(" AND ").append(DataBaseHistoryLocation.DB_COLUMN_FAVORITE).append(" = 1");
            }
            if (group != null && !group.isEmpty()) {
                selection.append(" AND ").append(DataBaseHistoryLocation.DB_COLUMN_GROUP).append(" = ?");
                args.add(group);
            }

            try (Cursor c = db.query(
                    DataBaseHistoryLocation.TABLE_NAME, null,
                    selection.toString(), args.toArray(new String[0]),
                    null, null,
                    DataBaseHistoryLocation.DB_COLUMN_PINNED + " DESC, " + DataBaseHistoryLocation.DB_COLUMN_TIMESTAMP + " DESC"
            )) {
                int colId = c.getColumnIndexOrThrow(DataBaseHistoryLocation.DB_COLUMN_ID);
                int colLoc = c.getColumnIndexOrThrow(DataBaseHistoryLocation.DB_COLUMN_LOCATION);
                int colWgsLng = c.getColumnIndexOrThrow(DataBaseHistoryLocation.DB_COLUMN_LONGITUDE_WGS84);
                int colWgsLat = c.getColumnIndexOrThrow(DataBaseHistoryLocation.DB_COLUMN_LATITUDE_WGS84);
                int colTs = c.getColumnIndexOrThrow(DataBaseHistoryLocation.DB_COLUMN_TIMESTAMP);
                int colFav = c.getColumnIndex(DataBaseHistoryLocation.DB_COLUMN_FAVORITE);
                int colPin = c.getColumnIndex(DataBaseHistoryLocation.DB_COLUMN_PINNED);
                int colGroup = c.getColumnIndex(DataBaseHistoryLocation.DB_COLUMN_GROUP);

                while (c.moveToNext()) {
                    String id = String.valueOf(c.getInt(colId));
                    String rawName = c.getString(colLoc);
                    if (rawName == null) rawName = "";
                    double lng = Double.parseDouble(c.getString(colWgsLng));
                    double lat = Double.parseDouble(c.getString(colWgsLat));
                    long ts = c.getLong(colTs);
                    boolean fav = colFav >= 0 && c.getInt(colFav) == 1;
                    boolean pin = colPin >= 0 && c.getInt(colPin) == 1;
                    String grp = colGroup >= 0 && c.getString(colGroup) != null ? c.getString(colGroup) : "";

                    StringBuilder disp = new StringBuilder();
                    if (pin) disp.append("[置顶] ");
                    if (fav) disp.append("★ ");
                    if (!grp.isEmpty()) disp.append("[").append(grp).append("] ");
                    disp.append(rawName);

                    String wgsText = String.format(Locale.US, "WGS84: %.6f, %.6f", lat, lng);
                    list.add(new HistoryRecord(id, rawName, disp.toString(),
                            GoUtils.timeStamp2Date(String.valueOf(ts)), wgsText, lat, lng, fav, pin, grp));
                }
            } catch (Exception e) {
                Log.e("HistoryActivity", "loadRecordsAsync error", e);
            }

            AppExecutors.mainThread(() -> {
                mAllRecords = list;
                applySearchFilter();
            });
        });
    }

    private void applySearchFilter() {
        List<HistoryRecord> filtered;
        if (TextUtils.isEmpty(mSearchQuery)) {
            filtered = new ArrayList<>(mAllRecords);
        } else {
            filtered = new ArrayList<>();
            String q = mSearchQuery.toLowerCase(Locale.ROOT);
            for (HistoryRecord r : mAllRecords) {
                if (r.displayName.toLowerCase(Locale.ROOT).contains(q)
                        || r.wgsText.toLowerCase(Locale.ROOT).contains(q)) {
                    filtered.add(r);
                }
            }
        }

        if (mAllRecords.isEmpty()) {
            mBinding.recordRecyclerView.setVisibility(View.GONE);
            mBinding.searchLinear.setVisibility(View.GONE);
            mBinding.recordNoTextview.setVisibility(View.VISIBLE);
        } else {
            mBinding.recordNoTextview.setVisibility(View.GONE);
            mBinding.recordRecyclerView.setVisibility(View.VISIBLE);
            mBinding.searchLinear.setVisibility(View.VISIBLE);
            mAdapter.submitList(filtered);
        }
    }

    private void showItemMenu(View anchor, HistoryRecord rec) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.setGravity(Gravity.END | Gravity.BOTTOM);
        menu.getMenu().add(rec.pinned ? "取消置顶" : "置顶");
        menu.getMenu().add(rec.favorite ? "取消收藏" : "收藏");
        menu.getMenu().add("设置分组");
        menu.getMenu().add("重命名");
        menu.getMenu().add("导出 GPX");
        menu.getMenu().add("删除");

        menu.setOnMenuItemClickListener(item -> {
            switch (item.getTitle().toString()) {
                case "置顶":
                case "取消置顶":
                    AppExecutors.diskIO(() -> {
                        DataBaseHistoryLocation.setPinned(mDbHelper.getWritableDatabase(), rec.id, !rec.pinned);
                        AppExecutors.mainThread(this::loadRecordsAsync);
                    });
                    return true;
                case "收藏":
                case "取消收藏":
                    AppExecutors.diskIO(() -> {
                        DataBaseHistoryLocation.setFavorite(mDbHelper.getWritableDatabase(), rec.id, !rec.favorite);
                        AppExecutors.mainThread(this::loadRecordsAsync);
                    });
                    return true;
                case "设置分组":
                    showGroupDialog(rec);
                    return true;
                case "重命名":
                    showRenameDialog(rec);
                    return true;
                case "导出 GPX":
                    mPendingExportPoint = new RoutePoint(rec.wgsLat, rec.wgsLng, 55.0, rec.rawName);
                    mExportGpxLauncher.launch((rec.rawName.isEmpty() ? "location" : rec.rawName) + ".gpx");
                    return true;
                case "删除":
                    new AlertDialog.Builder(this)
                            .setTitle("警告")
                            .setMessage("确定要删除该条记录吗？")
                            .setPositiveButton("确定", (d, w) -> AppExecutors.diskIO(() -> {
                                mDbHelper.getWritableDatabase().delete(DataBaseHistoryLocation.TABLE_NAME,
                                        DataBaseHistoryLocation.DB_COLUMN_ID + " = ?", new String[]{rec.id});
                                AppExecutors.mainThread(() -> {
                                    GoUtils.DisplayToast(this, getString(R.string.history_delete_ok));
                                    refreshGroupSpinner();
                                    loadRecordsAsync();
                                });
                            }))
                            .setNegativeButton("取消", null)
                            .show();
                    return true;
                default:
                    return false;
            }
        });
        menu.show();
    }

    private void showRenameDialog(HistoryRecord rec) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(rec.rawName);
        new AlertDialog.Builder(this)
                .setTitle("重命名")
                .setView(input)
                .setPositiveButton("确认", (d, w) -> {
                    String next = input.getText().toString().trim();
                    AppExecutors.diskIO(() -> {
                        DataBaseHistoryLocation.updateHistoryLocation(mDbHelper.getWritableDatabase(), rec.id, next);
                        AppExecutors.mainThread(this::loadRecordsAsync);
                    });
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showGroupDialog(HistoryRecord rec) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint("输入分组名（留空清除分组）");
        input.setText(rec.group);
        new AlertDialog.Builder(this)
                .setTitle("设置分组")
                .setView(input)
                .setPositiveButton("确认", (d, w) -> {
                    String next = input.getText().toString().trim();
                    AppExecutors.diskIO(() -> {
                        DataBaseHistoryLocation.setGroup(mDbHelper.getWritableDatabase(), rec.id, next);
                        AppExecutors.mainThread(() -> {
                            refreshGroupSpinner();
                            loadRecordsAsync();
                        });
                    });
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void handleExportGpxUri(Uri uri) {
        if (uri == null || mPendingExportPoint == null) return;
        RoutePoint pt = mPendingExportPoint;
        mPendingExportPoint = null;
        AppExecutors.diskIO(() -> {
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                if (os != null) {
                    String gpx = GpxUtils.generateGpx(Collections.singletonList(pt), pt.name);
                    os.write(gpx.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                    AppExecutors.mainThread(() -> GoUtils.DisplayToast(this, getString(R.string.gpx_export_ok)));
                }
            } catch (Exception e) {
                AppExecutors.mainThread(() -> GoUtils.DisplayToast(this, getString(R.string.gpx_export_error)));
            }
        });
    }

    private class HistoryAdapter extends ListAdapter<HistoryRecord, HistoryAdapter.VH> {
        HistoryAdapter() {
            super(new DiffUtil.ItemCallback<HistoryRecord>() {
                @Override
                public boolean areItemsTheSame(@NonNull HistoryRecord a, @NonNull HistoryRecord b) {
                    return Objects.equals(a.id, b.id);
                }

                @Override
                public boolean areContentsTheSame(@NonNull HistoryRecord a, @NonNull HistoryRecord b) {
                    return Objects.equals(a.displayName, b.displayName)
                            && Objects.equals(a.wgsText, b.wgsText)
                            && Objects.equals(a.timeText, b.timeText);
                }
            });
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_list_card, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            HistoryRecord rec = getItem(position);
            holder.title.setText(rec.displayName);
            holder.sub.setText(rec.wgsText + "  ·  " + rec.timeText);
            holder.itemView.setOnClickListener(v -> {
                Intent result = new Intent();
                result.putExtra(EXTRA_NAME, rec.rawName);
                result.putExtra(EXTRA_WGS_LAT, rec.wgsLat);
                result.putExtra(EXTRA_WGS_LNG, rec.wgsLng);
                setResult(RESULT_OK, result);
                finish();
            });
            holder.itemView.setOnLongClickListener(v -> {
                showItemMenu(v, rec);
                return true;
            });
        }

        class VH extends RecyclerView.ViewHolder {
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
