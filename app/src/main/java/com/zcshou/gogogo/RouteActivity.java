package com.zcshou.gogogo;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.zcshou.database.DataBaseRoute;
import com.zcshou.database.RouteModel;
import com.zcshou.database.RoutePoint;
import com.zcshou.gogogo.databinding.ActivityRouteBinding;
import com.zcshou.utils.AppExecutors;
import com.zcshou.utils.GoUtils;
import com.zcshou.utils.GpxUtils;
import com.zcshou.utils.RouteUtils;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public class RouteActivity extends BaseActivity {
    public static final String EXTRA_ROUTE_POINTS_JSON = "EXTRA_ROUTE_POINTS_JSON";
    public static final String EXTRA_ROUTE_NAME = "EXTRA_ROUTE_NAME";

    private ActivityRouteBinding mBinding;
    private DataBaseRoute mRouteDb;
    private RouteAdapter mAdapter;
    private boolean mOnlyFav = false;
    private String mSelectedGroup = "";
    private RouteModel mPendingExportRoute;

    private final ActivityResultLauncher<String[]> mImportGpxLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::handleImportGpxUri);

    private final ActivityResultLauncher<String> mExportGpxLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("application/gpx+xml"), this::handleExportGpxUri);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mBinding = ActivityRouteBinding.inflate(getLayoutInflater());
        setContentView(mBinding.getRoot());

        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
            actionBar.setTitle(R.string.app_routes);
        }

        mRouteDb = new DataBaseRoute(getApplicationContext());
        mAdapter = new RouteAdapter();
        mBinding.routeRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        mBinding.routeRecyclerView.addItemDecoration(new DividerItemDecoration(this, DividerItemDecoration.VERTICAL));
        mBinding.routeRecyclerView.setAdapter(mAdapter);

        mBinding.btnRouteFilterAll.setOnClickListener(v -> {
            mOnlyFav = false;
            refreshListAsync();
        });
        mBinding.btnRouteFilterFav.setOnClickListener(v -> {
            mOnlyFav = true;
            refreshListAsync();
        });
        mBinding.btnImportGpx.setOnClickListener(v -> mImportGpxLauncher.launch(new String[]{"*/*"}));

        refreshGroupsAsync();
        refreshListAsync();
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

    private void refreshGroupsAsync() {
        AppExecutors.diskIO(() -> {
            List<String> groups = new ArrayList<>();
            groups.add("全部分组");
            groups.addAll(mRouteDb.queryGroups());
            AppExecutors.mainThread(() -> {
                ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, groups);
                adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                mBinding.spinnerRouteGroup.setAdapter(adapter);
                mBinding.spinnerRouteGroup.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                        mSelectedGroup = pos == 0 ? "" : groups.get(pos);
                        refreshListAsync();
                    }

                    @Override
                    public void onNothingSelected(AdapterView<?> parent) {}
                });
            });
        });
    }

    private void refreshListAsync() {
        boolean onlyFav = mOnlyFav;
        String group = mSelectedGroup;
        AppExecutors.diskIO(() -> {
            List<RouteModel> routes = mRouteDb.queryRoutes(onlyFav, group);
            AppExecutors.mainThread(() -> {
                if (routes.isEmpty()) {
                    mBinding.routeEmptyText.setVisibility(View.VISIBLE);
                    mBinding.routeRecyclerView.setVisibility(View.GONE);
                } else {
                    mBinding.routeEmptyText.setVisibility(View.GONE);
                    mBinding.routeRecyclerView.setVisibility(View.VISIBLE);
                    mAdapter.submitList(routes);
                }
            });
        });
    }

    private void showRouteMenu(View anchor, RouteModel route) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.setGravity(Gravity.END | Gravity.BOTTOM);
        menu.getMenu().add(route.pinned ? "取消置顶" : "置顶");
        menu.getMenu().add(route.favorite ? "取消收藏" : "收藏");
        menu.getMenu().add("设置分组");
        menu.getMenu().add("重命名");
        menu.getMenu().add("导出 GPX");
        menu.getMenu().add("删除");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getTitle().toString()) {
                case "置顶":
                case "取消置顶":
                    AppExecutors.diskIO(() -> {
                        mRouteDb.updateRouteMeta(route.id, route.name, route.favorite, !route.pinned, route.groupName);
                        AppExecutors.mainThread(this::refreshListAsync);
                    });
                    return true;
                case "收藏":
                case "取消收藏":
                    AppExecutors.diskIO(() -> {
                        mRouteDb.updateRouteMeta(route.id, route.name, !route.favorite, route.pinned, route.groupName);
                        AppExecutors.mainThread(this::refreshListAsync);
                    });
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
                    AppExecutors.diskIO(() -> {
                        mRouteDb.deleteRoute(route.id);
                        AppExecutors.mainThread(() -> {
                            refreshGroupsAsync();
                            refreshListAsync();
                        });
                    });
                    return true;
                default:
                    return false;
            }
        });
        menu.show();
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
                        AppExecutors.diskIO(() -> {
                            mRouteDb.updateRouteMeta(route.id, name, route.favorite, route.pinned, route.groupName);
                            AppExecutors.mainThread(this::refreshListAsync);
                        });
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
                    String grp = input.getText().toString().trim();
                    AppExecutors.diskIO(() -> {
                        mRouteDb.updateRouteMeta(route.id, route.name, route.favorite, route.pinned, grp);
                        AppExecutors.mainThread(() -> {
                            refreshGroupsAsync();
                            refreshListAsync();
                        });
                    });
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void handleImportGpxUri(Uri uri) {
        if (uri == null) return;
        AppExecutors.diskIO(() -> {
            try (InputStream is = getContentResolver().openInputStream(uri);
                 BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line).append('\n');
                }
                List<RoutePoint> pts = GpxUtils.parseGpx(sb.toString());
                if (pts.isEmpty()) {
                    AppExecutors.mainThread(() -> GoUtils.DisplayToast(this, getString(R.string.gpx_import_error)));
                    return;
                }
                double dist = RouteUtils.calculateTotalDistance(pts);
                String name = "GPX路线 " + GoUtils.timeStamp2Date(String.valueOf(System.currentTimeMillis() / 1000L));
                mRouteDb.insertRoute(name, pts, dist, "GPX");
                AppExecutors.mainThread(() -> {
                    GoUtils.DisplayToast(this, getString(R.string.gpx_import_ok) + " (" + pts.size() + "点)");
                    refreshGroupsAsync();
                    refreshListAsync();
                });
            } catch (Exception e) {
                AppExecutors.mainThread(() -> GoUtils.DisplayToast(this, getString(R.string.gpx_import_error)));
            }
        });
    }

    private void handleExportGpxUri(Uri uri) {
        if (uri == null || mPendingExportRoute == null) return;
        RouteModel route = mPendingExportRoute;
        mPendingExportRoute = null;
        AppExecutors.diskIO(() -> {
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                if (os != null) {
                    String gpx = GpxUtils.generateGpx(route.points, route.name);
                    os.write(gpx.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                    AppExecutors.mainThread(() -> GoUtils.DisplayToast(this, getString(R.string.gpx_export_ok)));
                }
            } catch (Exception e) {
                AppExecutors.mainThread(() -> GoUtils.DisplayToast(this, getString(R.string.gpx_export_error)));
            }
        });
    }

    private class RouteAdapter extends ListAdapter<RouteModel, RouteAdapter.VH> {
        RouteAdapter() {
            super(new DiffUtil.ItemCallback<RouteModel>() {
                @Override
                public boolean areItemsTheSame(@NonNull RouteModel a, @NonNull RouteModel b) {
                    return a.id == b.id;
                }

                @Override
                public boolean areContentsTheSame(@NonNull RouteModel a, @NonNull RouteModel b) {
                    return Objects.equals(a.name, b.name)
                            && a.favorite == b.favorite
                            && a.pinned == b.pinned
                            && Objects.equals(a.groupName, b.groupName)
                            && a.points.size() == b.points.size();
                }
            });
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(android.R.layout.simple_list_item_2, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            RouteModel r = getItem(position);
            StringBuilder prefix = new StringBuilder();
            if (r.pinned) prefix.append("[置顶] ");
            if (r.favorite) prefix.append("★ ");
            if (r.groupName != null && !r.groupName.isEmpty()) prefix.append("[").append(r.groupName).append("] ");
            holder.title.setText(prefix + r.name);
            holder.sub.setText(String.format(Locale.US, "节点: %d  ·  距离: %.2f km  ·  %s",
                    r.points.size(), r.totalDistance / 1000.0, GoUtils.timeStamp2Date(String.valueOf(r.timestamp))));
            holder.itemView.setOnClickListener(v -> {
                Intent result = new Intent();
                result.putExtra(EXTRA_ROUTE_NAME, r.name);
                result.putExtra(EXTRA_ROUTE_POINTS_JSON, DataBaseRoute.serializePoints(r.points));
                setResult(RESULT_OK, result);
                finish();
            });
            holder.itemView.setOnLongClickListener(v -> {
                showRouteMenu(v, r);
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
