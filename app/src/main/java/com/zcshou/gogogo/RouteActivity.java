package com.zcshou.gogogo;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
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
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DiffUtil;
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

        setSupportActionBar(mBinding.routeToolbar);
        ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(true);
            actionBar.setTitle(R.string.app_routes);
        }
        applySystemBarInsets(mBinding.routeTopBar, mBinding.routeRecyclerView, true);

        mRouteDb = new DataBaseRoute(getApplicationContext());
        mAdapter = new RouteAdapter();
        mBinding.routeRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        mBinding.routeRecyclerView.setAdapter(mAdapter);

        mBinding.btnRouteFilterAll.setOnClickListener(v -> {
            if (mOnlyFav) {
                mOnlyFav = false;
                updateFilterSegmentUi();
                refreshListAsync();
            }
        });
        mBinding.btnRouteFilterFav.setOnClickListener(v -> {
            if (!mOnlyFav) {
                mOnlyFav = true;
                updateFilterSegmentUi();
                refreshListAsync();
            }
        });
        mBinding.btnImportGpx.setOnClickListener(v -> mImportGpxLauncher.launch(new String[]{"*/*"}));

        updateFilterSegmentUi();
        refreshGroupsAsync();
        refreshListAsync();
    }

    private void updateFilterSegmentUi() {
        applySegmentStyle(mBinding.btnRouteFilterAll, !mOnlyFav);
        applySegmentStyle(mBinding.btnRouteFilterFav, mOnlyFav);
    }

    private void applySegmentStyle(TextView tv, boolean active) {
        if (active) {
            tv.setBackgroundResource(R.drawable.bg_segmented_active);
            tv.setTextColor(Color.WHITE);
            tv.setTypeface(null, Typeface.BOLD);
        } else {
            tv.setBackground(null);
            tv.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
            tv.setTypeface(null, Typeface.NORMAL);
        }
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
                int selIdx = mSelectedGroup.isEmpty() ? 0 : Math.max(0, groups.indexOf(mSelectedGroup));
                mBinding.spinnerRouteGroup.setSelection(selIdx, false);
                mBinding.spinnerRouteGroup.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                        String nextGroup = pos == 0 ? "" : groups.get(pos);
                        if (!Objects.equals(mSelectedGroup, nextGroup)) {
                            mSelectedGroup = nextGroup;
                            refreshListAsync();
                        }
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
                mBinding.tvRouteCount.setText(String.format(Locale.US, "%d 条", routes.size()));
                if (routes.isEmpty()) {
                    mBinding.routeEmptyText.setText(onlyFav ? "暂无收藏路线" : getString(R.string.route_empty));
                    mBinding.routeEmptyHint.setText(onlyFav
                            ? "点击路线卡片右侧星标即可加入收藏"
                            : "在地图「线路模式」绘制并保存路线，或点击右上角导入 GPX 轨迹");
                    mBinding.routeEmptyContainer.setVisibility(View.VISIBLE);
                    mBinding.routeRecyclerView.setVisibility(View.GONE);
                } else {
                    mBinding.routeEmptyContainer.setVisibility(View.GONE);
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
                    toggleFavorite(route);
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
                    confirmDeleteRoute(route);
                    return true;
                default:
                    return false;
            }
        });
        menu.show();
    }

    private void toggleFavorite(RouteModel route) {
        AppExecutors.diskIO(() -> {
            mRouteDb.updateRouteMeta(route.id, route.name, !route.favorite, route.pinned, route.groupName);
            AppExecutors.mainThread(this::refreshListAsync);
        });
    }

    private void confirmDeleteRoute(RouteModel route) {
        new AlertDialog.Builder(this)
                .setTitle("删除路线")
                .setMessage("确定删除「" + route.name + "」吗？删除后无法恢复。")
                .setPositiveButton("删除", (d, w) -> AppExecutors.diskIO(() -> {
                    mRouteDb.deleteRoute(route.id);
                    AppExecutors.mainThread(() -> {
                        refreshGroupsAsync();
                        refreshListAsync();
                        GoUtils.DisplayToast(this, "已删除路线");
                    });
                }))
                .setNegativeButton("取消", null)
                .show();
    }

    private FrameLayout wrapDialogInput(EditText input) {
        int padH = Math.round(20 * getResources().getDisplayMetrics().density);
        int padV = Math.round(8 * getResources().getDisplayMetrics().density);
        FrameLayout container = new FrameLayout(this);
        container.setPadding(padH, padV, padH, 0);
        container.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return container;
    }

    private void showRenameDialog(RouteModel route) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(route.name);
        input.setSelection(route.name.length());
        new AlertDialog.Builder(this)
                .setTitle("重命名路线")
                .setView(wrapDialogInput(input))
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
        String curGroup = route.groupName != null ? route.groupName : "";
        input.setText(curGroup);
        input.setSelection(curGroup.length());
        new AlertDialog.Builder(this)
                .setTitle("设置路线分组")
                .setView(wrapDialogInput(input))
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

    private static String formatShortDate(long timestampSec) {
        String full = GoUtils.timeStamp2Date(String.valueOf(timestampSec));
        // "yyyy-MM-dd HH:mm:ss" -> "MM-dd HH:mm"
        if (full != null && full.length() >= 16) {
            return full.substring(5, 16);
        }
        return full != null ? full : "";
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
                            && Math.abs(a.totalDistance - b.totalDistance) < 0.01
                            && a.points.size() == b.points.size();
                }
            });
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_route_card, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            RouteModel r = getItem(position);
            holder.name.setText(r.name);
            holder.pinBadge.setVisibility(r.pinned ? View.VISIBLE : View.GONE);
            holder.iconBadge.setBackgroundResource(
                    r.pinned ? R.drawable.bg_pill_status_active : R.drawable.bg_segmented_track);

            if (r.groupName != null && !r.groupName.isEmpty()) {
                holder.groupChip.setText(r.groupName);
                holder.groupChip.setVisibility(View.VISIBLE);
            } else {
                holder.groupChip.setVisibility(View.GONE);
            }

            holder.distance.setText(String.format(Locale.US, "%.2f km", r.totalDistance / 1000.0));
            holder.meta.setText(String.format(Locale.US, "· %d点 · %s",
                    r.points.size(), formatShortDate(r.timestamp)));

            holder.btnFav.setImageResource(r.favorite ? R.drawable.ic_star_filled : R.drawable.ic_star_outline);
            holder.btnFav.setOnClickListener(v -> toggleFavorite(r));
            holder.btnMore.setOnClickListener(v -> showRouteMenu(v, r));

            holder.itemView.setOnClickListener(v -> {
                Intent result = new Intent();
                result.putExtra(EXTRA_ROUTE_NAME, r.name);
                result.putExtra(EXTRA_ROUTE_POINTS_JSON, DataBaseRoute.serializePoints(r.points));
                setResult(RESULT_OK, result);
                finish();
            });
            holder.itemView.setOnLongClickListener(v -> {
                showRouteMenu(holder.btnMore, r);
                return true;
            });
        }

        class VH extends RecyclerView.ViewHolder {
            final FrameLayout iconBadge;
            final TextView pinBadge;
            final TextView name;
            final TextView groupChip;
            final TextView distance;
            final TextView meta;
            final ImageButton btnFav;
            final ImageButton btnMore;

            VH(@NonNull View itemView) {
                super(itemView);
                iconBadge = itemView.findViewById(R.id.route_icon_badge);
                pinBadge = itemView.findViewById(R.id.tv_route_pin_badge);
                name = itemView.findViewById(R.id.tv_route_name);
                groupChip = itemView.findViewById(R.id.tv_route_group_chip);
                distance = itemView.findViewById(R.id.tv_route_distance);
                meta = itemView.findViewById(R.id.tv_route_meta);
                btnFav = itemView.findViewById(R.id.btn_route_fav);
                btnMore = itemView.findViewById(R.id.btn_route_more);
            }
        }
    }
}
