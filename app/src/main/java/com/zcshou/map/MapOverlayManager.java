package com.zcshou.map;

import android.content.Context;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;

import androidx.core.content.ContextCompat;

import com.zcshou.database.RoutePoint;
import com.zcshou.gogogo.R;
import com.zcshou.utils.MapMarkerFactory;
import com.zcshou.utils.MapTileSources;
import com.zcshou.utils.MapUtils;

import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;

import java.util.ArrayList;
import java.util.List;

/**
 * 统一管理地图标点（单点图钉、路线编号节点、长按拖拽微调、点击删除、折线与实时移动标点）
 */
public class MapOverlayManager {
    public interface RouteNodeInteractionListener {
        void onNodeMoved(int index, double newWgsLat, double newWgsLng);
        void onNodeClicked(int index);
    }

    private final Context mContext;
    private final MapView mMapView;
    private int mLayerIndex = MapTileSources.LAYER_GAODE_NORMAL;

    private Marker mRealLocationMarker;
    private Marker mSelectedMarker;
    private Marker mLivePositionMarker;
    private final List<Marker> mRouteMarkers = new ArrayList<>();
    private Polyline mRoutePolyline;

    public MapOverlayManager(Context context, MapView mapView) {
        this.mContext = context;
        this.mMapView = mapView;
    }

    public int getLayerIndex() {
        return mLayerIndex;
    }

    public int cycleLayer() {
        mLayerIndex = (mLayerIndex + 1) % 3;
        mMapView.setTileSource(MapTileSources.getTileSource(mLayerIndex));
        mMapView.invalidate();
        return mLayerIndex;
    }

    public double[] wgsToDisplay(double wgsLng, double wgsLat) {
        if (MapTileSources.isGcj02Layer(mLayerIndex)) {
            return MapUtils.wgs2gcj(wgsLng, wgsLat);
        }
        return new double[]{wgsLng, wgsLat};
    }

    public double[] displayToWgs(double dispLng, double dispLat) {
        if (MapTileSources.isGcj02Layer(mLayerIndex)) {
            return MapUtils.gcj02towgs84(dispLng, dispLat);
        }
        return new double[]{dispLng, dispLat};
    }

    public void centerOnWgs(double wgsLat, double wgsLng, double zoom) {
        double[] disp = wgsToDisplay(wgsLng, wgsLat);
        mMapView.getController().setZoom(zoom);
        mMapView.getController().animateTo(new GeoPoint(disp[1], disp[0]));
    }

    public void animateToWgs(double wgsLat, double wgsLng) {
        double[] disp = wgsToDisplay(wgsLng, wgsLat);
        mMapView.getController().animateTo(new GeoPoint(disp[1], disp[0]));
    }

    public void updateRealLocationMarker(double wgsLat, double wgsLng) {
        if (Double.isNaN(wgsLat) || Double.isNaN(wgsLng)) return;
        double[] disp = wgsToDisplay(wgsLng, wgsLat);
        GeoPoint gp = new GeoPoint(disp[1], disp[0]);
        if (mRealLocationMarker == null) {
            mRealLocationMarker = new Marker(mMapView);
            mRealLocationMarker.setIcon(ContextCompat.getDrawable(mContext, R.drawable.ic_real_location_dot));
            mRealLocationMarker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
            mRealLocationMarker.setInfoWindow(null);
        }
        if (!mMapView.getOverlays().contains(mRealLocationMarker)) {
            // 放在底层（仅在 MapEventsOverlay 之上），避免遮挡选点图钉与模拟移动标点
            int insertIdx = mMapView.getOverlays().isEmpty() ? 0 : 1;
            mMapView.getOverlays().add(insertIdx, mRealLocationMarker);
        }
        mRealLocationMarker.setPosition(gp);
        mMapView.invalidate();
    }

    public void showSingleMarker(double wgsLat, double wgsLng) {
        if (Double.isNaN(wgsLat) || Double.isNaN(wgsLng)) return;
        double[] disp = wgsToDisplay(wgsLng, wgsLat);
        GeoPoint gp = new GeoPoint(disp[1], disp[0]);
        if (mSelectedMarker == null) {
            mSelectedMarker = new Marker(mMapView);
            mSelectedMarker.setIcon(ContextCompat.getDrawable(mContext, R.drawable.ic_map_pin));
            mSelectedMarker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
            mSelectedMarker.setInfoWindow(null);
        }
        if (!mMapView.getOverlays().contains(mSelectedMarker)) {
            mMapView.getOverlays().add(mSelectedMarker);
        }
        mSelectedMarker.setPosition(gp);
        mMapView.invalidate();
    }

    public void hideSingleMarker() {
        if (mSelectedMarker != null) {
            mMapView.getOverlays().remove(mSelectedMarker);
            mMapView.invalidate();
        }
    }

    public void updateLivePositionMarker(double wgsLat, double wgsLng, float bearingDeg) {
        if (Double.isNaN(wgsLat) || Double.isNaN(wgsLng)) return;
        double[] disp = wgsToDisplay(wgsLng, wgsLat);
        GeoPoint gp = new GeoPoint(disp[1], disp[0]);
        if (mLivePositionMarker == null) {
            mLivePositionMarker = new Marker(mMapView);
            mLivePositionMarker.setIcon(ContextCompat.getDrawable(mContext, R.drawable.ic_live_location_puck));
            mLivePositionMarker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
            mLivePositionMarker.setFlat(true);
            mLivePositionMarker.setInfoWindow(null);
        }
        mLivePositionMarker.setPosition(gp);
        mLivePositionMarker.setRotation(-bearingDeg);
        bringLiveMarkerToTop();
        mMapView.invalidate();
    }

    public void bringLiveMarkerToTop() {
        if (mLivePositionMarker != null) {
            mMapView.getOverlays().remove(mLivePositionMarker);
            mMapView.getOverlays().add(mLivePositionMarker);
        }
    }

    public void removeLivePositionMarker() {
        if (mLivePositionMarker != null) {
            mMapView.getOverlays().remove(mLivePositionMarker);
            mMapView.invalidate();
        }
    }

    public void clearRouteOverlays() {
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

    public void renderRoute(List<RoutePoint> points, RouteNodeInteractionListener listener) {
        renderRoute(points, null, listener);
    }

    /**
     * 渲染路线：
     * - waypoints：用户放置的控制节点（始终保持可见、可长按拖动、可点击删除；仅当导入密集 GPX > 25 点时自动隐藏中间节点）
     * - snappedTrack：可选的道路吸附轨迹；非空时折线按贴路实线绘制，为空时按手动直线虚线绘制
     */
    public void renderRoute(List<RoutePoint> waypoints,
                            List<RoutePoint> snappedTrack,
                            RouteNodeInteractionListener listener) {
        clearRouteOverlays();
        if (waypoints == null || waypoints.isEmpty()) return;

        boolean isSnapped = snappedTrack != null && snappedTrack.size() >= 2;
        List<RoutePoint> lineSource = isSnapped ? snappedTrack : waypoints;

        if (lineSource.size() >= 2) {
            List<GeoPoint> lineGeoPoints = new ArrayList<>(lineSource.size());
            for (int i = 0; i < lineSource.size(); i++) {
                RoutePoint p = lineSource.get(i);
                double[] disp = wgsToDisplay(p.lng, p.lat);
                lineGeoPoints.add(new GeoPoint(disp[1], disp[0]));
            }
            mRoutePolyline = new Polyline(mMapView);
            mRoutePolyline.setPoints(lineGeoPoints);
            // 禁用 osmdroid Polyline 默认空白气泡弹窗，并将点击透传给地图（便于在路线附近或折返时继续加点）
            mRoutePolyline.setInfoWindow(null);
            mRoutePolyline.setOnClickListener((polyline, mapView, eventPos) -> false);
            Paint paint = mRoutePolyline.getOutlinePaint();
            paint.setColor(Color.parseColor(isSnapped ? "#0D9488" : "#0284C7"));
            paint.setStrokeWidth(isSnapped ? 12f : 9f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            if (!isSnapped) {
                paint.setPathEffect(new DashPathEffect(new float[]{20f, 12f}, 0f));
            }
            mMapView.getOverlays().add(mRoutePolyline);
        }

        int wpCount = waypoints.size();
        boolean denseWaypoints = wpCount > 25;
        for (int i = 0; i < wpCount; i++) {
            if (denseWaypoints && i != 0 && i != wpCount - 1) continue;
            RoutePoint wp = waypoints.get(i);
            double[] disp = wgsToDisplay(wp.lng, wp.lat);
            final int nodeIdx = i;
            Marker marker = new Marker(mMapView);
            marker.setPosition(new GeoPoint(disp[1], disp[0]));
            marker.setIcon(MapMarkerFactory.createWaypointMarker(mContext, i, wpCount));
            marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
            marker.setInfoWindow(null);

            if (!denseWaypoints && listener != null) {
                marker.setDraggable(true);
                marker.setOnMarkerDragListener(new Marker.OnMarkerDragListener() {
                    @Override
                    public void onMarkerDrag(Marker m) {}

                    @Override
                    public void onMarkerDragEnd(Marker m) {
                        GeoPoint pos = m.getPosition();
                        double[] wgs = displayToWgs(pos.getLongitude(), pos.getLatitude());
                        listener.onNodeMoved(nodeIdx, wgs[1], wgs[0]);
                    }

                    @Override
                    public void onMarkerDragStart(Marker m) {}
                });
                marker.setOnMarkerClickListener((m, mapView) -> {
                    listener.onNodeClicked(nodeIdx);
                    return true;
                });
            }

            mMapView.getOverlays().add(marker);
            mRouteMarkers.add(marker);
        }

        bringLiveMarkerToTop();
        mMapView.invalidate();
    }
}
