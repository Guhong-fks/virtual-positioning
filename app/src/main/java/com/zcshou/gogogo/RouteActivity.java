package com.zcshou.gogogo;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.SimpleAdapter;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;

import com.zcshou.database.DataBaseRoute;
import com.zcshou.database.RouteModel;
import com.zcshou.database.RoutePoint;
import com.zcshou.utils.GoUtils;
import com.zcshou.utils.GpxUtils;
import com.zcshou.utils.RouteUtils;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class RouteActivity extends BaseActivity {
    public static final String EXTRA_ROUTE_POINTS_JSON = "EXTRA_ROUTE_POINTS_JSON";
    public static final String EXTRA_ROUTE_NAME = "EXTRA_ROUTE_NAME";

    private DataBaseRoute mRouteDb;
    private ListView mListView;
    private TextView mEmptyView;
    private Spinner mGroupSpinner;
    private boolean mOnlyFav = false;
    private String mSelectedGroup = "";
    private List<RouteModel> mRoutes = new ArrayList<>();
    private RouteModel mPendingExportRoute;

    private final ActivityResultLauncher<String[]> mImportGpxLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::handleImportGpxUri);

    private final ActivityResultLauncher<String> mExportGpxLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/gpx+xml"), this::handleExportGpxUri);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(getResources().getColor(R.color.colorPrimary, this.getTheme()));
        setContentView(R.layout.activity_route);

        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
            actionBar.setTitle(R.string.app_routes);
        }

        mRouteDb = new DataBaseRoute(getApplicationContext());
        mListView = findViewById(R.id.route_list_view);
        mEmptyView = findViewById(R.id.route_empty_text);
        mGroupSpinner = findViewById(R.id.spinner_route_group);

        Button btnAll = findViewById(R.id.btn_route_filter_all);
        Button btnFav = findViewById(R.id.btn_route_filter_fav);
        Button btnImport = findViewById(R.id.btn_import_gpx);

        btnAll.setOnClickListener(v -> {
            mOnlyFav = false;
            refreshList();
        });
        btnFav.setOnClickListener(v -> {
            mOnlyFav = true;
            refreshList();
        });
        btnImport.setOnClickListener(v -> mImportGpxLauncher.launch(new String[]{"*/*"}));

        mListView.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= mRoutes.size()) return;
            RouteModel route = mRoutes.get(position);
            Intent result = new Intent();
            result.putExtra(EXTRA_ROUTE_NAME, route.name);
            result.putExtra(EXTRA_ROUTE_POINTS_JSON, DataBaseRoute.serializePoints(route.points));
            setResult(RESULT_OK, result);
            finish();
        });

        mListView.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= mRoutes.size()) return false;
            RouteModel route = mRoutes.get(position);
            PopupMenu menu = new PopupMenu(this, view);
            menu.setGravity(Gravity.END | Gravity.BOTTOM);
            menu.getMenu().add(route.pinned ? "取消置顶" : "置顶");
            menu.getMenu().add(route.favorite ? "取消收藏" : "收藏");
            menu.getMenu().add("设置分组");
            menu.getMenu().add("重命名");
            menu.getMenu().add("导出 GPX");
            menu.getMenu().add("删除");
            menu.setOnMenuItemClickListener(item -> {
                String title = item.getTitle().toString();
                switch (title) {
                    case "置顶":
                    case "取消置顶":
                        mRouteDb.updateRouteMeta(route.id, route.name, route.favorite, !route.pinned, route.groupName);
                        refreshList();
                        return true;
                    case "收藏":
                    case "取消收藏":
                        mRouteDb.updateRouteMeta(route.id, route.name, !route.favorite, route.pinned, route.groupName);
                        refreshList();
                        return true;
                    case "设置分组":
                        showGroupDialog(route);
                        return true;
                    case "重命名":
                        showRenameDialog(route);
                        return true;
                    case "导出 GPX":
                        mPendingExportRoute = route;
                        mExportGpxLauncher.launch(route.name + ".gpx");
                        return true;
                    case "删除":
                        mRouteDb.deleteRoute(route.id);
                        refreshGroups();
                        refreshList();
                        return true;
                    default:
                        return false;
                }
            });
            menu.show();
            return true;
        });

        refreshGroups();
        refreshList();
    }

    @Override
    protected void onDestroy() {
        if (mRouteDb != null) mRouteDb.close();
        super.onDestroy();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void refreshGroups() {
        List<String> groups = new ArrayList<>();
        groups.add("全部分组");
        groups.addAll(mRouteDb.queryGroups());
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, groups);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        mGroupSpinner.setAdapter(adapter);
        mGroupSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                mSelectedGroup = pos == 0 ? "" : groups.get(pos);
                refreshList();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void refreshList() {
        mRoutes = mRouteDb.queryRoutes(mOnlyFav, mSelectedGroup);
        if (mRoutes.isEmpty()) {
            mEmptyView.setVisibility(View.VISIBLE);
            mListView.setVisibility(View.GONE);
            return;
        }
        mEmptyView.setVisibility(View.GONE);
        mListView.setVisibility(View.VISIBLE);

        List<Map<String, String>> rows = new ArrayList<>();
        for (RouteModel r : mRoutes) {
            Map<String, String> row = new HashMap<>();
            StringBuilder prefix = new StringBuilder();
            if (r.pinned) prefix.append("[置顶] ");
            if (r.favorite) prefix.append("★ ");
            if (r.groupName != null && !r.groupName.isEmpty()) prefix.append("[").append(r.groupName).append("] ");
            row.put("title", prefix + r.name);
            row.put("sub", String.format(Locale.US, "节点: %d  ·  距离: %.2f km  ·  %s",
                    r.points.size(), r.totalDistance / 1000.0, GoUtils.timeStamp2Date(String.valueOf(r.timestamp))));
            rows.add(row);
        }

        SimpleAdapter adapter = new SimpleAdapter(
                this,
                rows,
                android.R.layout.simple_list_item_2,
                new String[]{"title", "sub"},
                new int[]{android.R.id.text1, android.R.id.text2}
        );
        mListView.setAdapter(adapter);
    }

    private void showRenameDialog(RouteModel route) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(route.name);
        new AlertDialog.Builder(this)
                .setTitle("重命名路线")
                .setView(input)
                .setPositiveButton("确定", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (!name.isEmpty()) {
                        mRouteDb.updateRouteMeta(route.id, name, route.favorite, route.pinned, route.groupName);
                        refreshList();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showGroupDialog(RouteModel route) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint("输入分组名（留空清除分组）");
        input.setText(route.groupName);
        new AlertDialog.Builder(this)
                .setTitle("设置路线分组")
                .setView(input)
                .setPositiveButton("确定", (d, w) -> {
                    mRouteDb.updateRouteMeta(route.id, route.name, route.favorite, route.pinned, input.getText().toString().trim());
                    refreshGroups();
                    refreshList();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void handleImportGpxUri(Uri uri) {
        if (uri == null) return;
        try (InputStream is = getContentResolver().openInputStream(uri);
             BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
            List<RoutePoint> pts = GpxUtils.parseGpx(sb.toString());
            if (pts.isEmpty()) {
                GoUtils.DisplayToast(this, getString(R.string.gpx_import_error));
                return;
            }
            double dist = RouteUtils.calculateTotalDistance(pts);
            String name = "GPX路线 " + GoUtils.timeStamp2Date(String.valueOf(System.currentTimeMillis() / 1000L));
            mRouteDb.insertRoute(name, pts, dist, "GPX");
            GoUtils.DisplayToast(this, getString(R.string.gpx_import_ok) + " (" + pts.size() + "点)");
            refreshGroups();
            refreshList();
        } catch (Exception e) {
            GoUtils.DisplayToast(this, getString(R.string.gpx_import_error));
        }
    }

    private void handleExportGpxUri(Uri uri) {
        if (uri == null || mPendingExportRoute == null) return;
        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
            if (os != null) {
                String gpx = GpxUtils.generateGpx(mPendingExportRoute.points, mPendingExportRoute.name);
                os.write(gpx.getBytes(StandardCharsets.UTF_8));
                os.flush();
                GoUtils.DisplayToast(this, getString(R.string.gpx_export_ok));
            }
        } catch (Exception e) {
            GoUtils.DisplayToast(this, getString(R.string.gpx_export_error));
        } finally {
            mPendingExportRoute = null;
        }
    }
}
