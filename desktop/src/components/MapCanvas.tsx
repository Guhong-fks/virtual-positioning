import React, { useEffect, useRef } from 'react';
import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import { convertCoord } from '../core/coords';
import type { LocationState, MapLayer, RoutePoint } from '../core/types';

interface MapCanvasProps {
  location: LocationState;
  isRunning: boolean;
  mode: 'point' | 'route';
  waypoints: RoutePoint[];
  snappedTrack: RoutePoint[] | null;
  mapLayer: MapLayer;
  followCamera: boolean;
  flyToTrigger: number;
  onMapClick: (wgsLat: number, wgsLng: number) => void;
  onWaypointMoved: (index: number, wgsLat: number, wgsLng: number) => void;
  onWaypointDelete: (index: number) => void;
}

const TILE_LAYERS: Record<
  MapLayer,
  { url: string; overlayUrl?: string; attribution: string; isGcj02?: boolean; subdomains: string[] }
> = {
  gaode: {
    url: 'https://webrd0{s}.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x={x}&y={y}&z={z}',
    attribution: '&copy; 高德地图',
    isGcj02: true,
    subdomains: ['1', '2', '3', '4'],
  },
  gaode_sat: {
    url: 'https://webst0{s}.is.autonavi.com/appmaptile?style=6&x={x}&y={y}&z={z}',
    overlayUrl: 'https://webst0{s}.is.autonavi.com/appmaptile?style=8&x={x}&y={y}&z={z}',
    attribution: '&copy; 高德卫星影像',
    isGcj02: true,
    subdomains: ['1', '2', '3', '4'],
  },
  osm: {
    url: 'https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png',
    attribution: '&copy; OpenStreetMap contributors',
    subdomains: ['a', 'b', 'c'],
  },
  dark: {
    url: 'https://{s}.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}{r}.png',
    attribution: '&copy; OpenStreetMap &copy; CARTO',
    subdomains: ['a', 'b', 'c'],
  },
};

export const MapCanvas: React.FC<MapCanvasProps> = ({
  location,
  isRunning,
  mode,
  waypoints,
  snappedTrack,
  mapLayer,
  followCamera,
  flyToTrigger,
  onMapClick,
  onWaypointMoved,
  onWaypointDelete,
}) => {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const mapRef = useRef<L.Map | null>(null);
  const tileRef = useRef<L.TileLayer | null>(null);
  const overlayTileRef = useRef<L.TileLayer | null>(null);
  const markerRef = useRef<L.Marker | null>(null);
  const circleRef = useRef<L.Circle | null>(null);
  const routeLayerRef = useRef<L.LayerGroup | null>(null);

  const onMapClickRef = useRef(onMapClick);
  onMapClickRef.current = onMapClick;
  const onWaypointMovedRef = useRef(onWaypointMoved);
  onWaypointMovedRef.current = onWaypointMoved;
  const onWaypointDeleteRef = useRef(onWaypointDelete);
  onWaypointDeleteRef.current = onWaypointDelete;
  const mapLayerRef = useRef(mapLayer);
  mapLayerRef.current = mapLayer;

  const toMapDisplay = (wgsLat: number, wgsLng: number, layer: MapLayer): [number, number] => {
    if (TILE_LAYERS[layer].isGcj02) {
      const gcj = convertCoord(wgsLng, wgsLat, 'WGS84', 'GCJ02');
      return [gcj.lat, gcj.lng];
    }
    return [wgsLat, wgsLng];
  };

  const toWgsFromDisplay = (dispLat: number, dispLng: number, layer: MapLayer): [number, number] => {
    if (TILE_LAYERS[layer].isGcj02) {
      const wgs = convertCoord(dispLng, dispLat, 'GCJ02', 'WGS84');
      return [wgs.lat, wgs.lng];
    }
    return [dispLat, dispLng];
  };

  useEffect(() => {
    if (!containerRef.current || mapRef.current) return;

    const initDisp = toMapDisplay(location.lat, location.lng, mapLayer);
    const map = L.map(containerRef.current, {
      center: initDisp,
      zoom: 15,
      zoomControl: false,
    });

    L.control.zoom({ position: 'bottomright' }).addTo(map);
    routeLayerRef.current = L.layerGroup().addTo(map);

    map.on('click', (e: L.LeafletMouseEvent) => {
      const [wgsLat, wgsLng] = toWgsFromDisplay(e.latlng.lat, e.latlng.lng, mapLayerRef.current);
      onMapClickRef.current(wgsLat, wgsLng);
    });

    mapRef.current = map;

    return () => {
      map.remove();
      mapRef.current = null;
    };
  }, []);

  // Switch tile layer
  useEffect(() => {
    const map = mapRef.current;
    if (!map) return;
    if (tileRef.current) {
      map.removeLayer(tileRef.current);
      tileRef.current = null;
    }
    if (overlayTileRef.current) {
      map.removeLayer(overlayTileRef.current);
      overlayTileRef.current = null;
    }
    const cfg = TILE_LAYERS[mapLayer];
    tileRef.current = L.tileLayer(cfg.url, {
      attribution: cfg.attribution,
      subdomains: cfg.subdomains,
      maxZoom: 19,
    }).addTo(map);
    if (cfg.overlayUrl) {
      overlayTileRef.current = L.tileLayer(cfg.overlayUrl, {
        subdomains: cfg.subdomains,
        maxZoom: 19,
        opacity: 0.85,
      }).addTo(map);
    }
  }, [mapLayer]);

  // Update live simulated puck & accuracy halo
  useEffect(() => {
    const map = mapRef.current;
    if (!map) return;

    const [dispLat, dispLng] = toMapDisplay(location.lat, location.lng, mapLayer);
    const color = isRunning ? '#059669' : '#0284C7';

    const icon = L.divIcon({
      className: 'lumiloc-live-puck',
      html: `<div style="width:32px;height:32px;display:flex;align-items:center;justify-content:center;transform:rotate(${location.bearing}deg);">
        <div style="width:20px;height:20px;border-radius:50%;background:${color};border:3px solid #ffffff;box-shadow:0 0 14px ${color};position:relative;">
          <div style="position:absolute;top:-8px;left:50%;transform:translateX(-50%);width:0;height:0;border-left:5px solid transparent;border-right:5px solid transparent;border-bottom:8px solid ${color};"></div>
        </div>
      </div>`,
      iconSize: [32, 32],
      iconAnchor: [16, 16],
    });

    if (!markerRef.current) {
      markerRef.current = L.marker([dispLat, dispLng], { icon, zIndexOffset: 900 }).addTo(map);
    } else {
      markerRef.current.setLatLng([dispLat, dispLng]);
      markerRef.current.setIcon(icon);
    }

    if (!circleRef.current) {
      circleRef.current = L.circle([dispLat, dispLng], {
        radius: location.accuracy,
        color,
        fillColor: color,
        fillOpacity: 0.14,
        weight: 1.2,
      }).addTo(map);
    } else {
      circleRef.current.setLatLng([dispLat, dispLng]);
      circleRef.current.setRadius(location.accuracy);
      circleRef.current.setStyle({ color, fillColor: color });
    }

    if (followCamera && location.speed > 0.05) {
      map.panTo([dispLat, dispLng], { animate: true, duration: 0.35 });
    }
  }, [location.lat, location.lng, location.bearing, location.accuracy, location.speed, isRunning, mapLayer, followCamera]);

  // Explicit flyTo
  useEffect(() => {
    const map = mapRef.current;
    if (!map || flyToTrigger === 0) return;
    const [dispLat, dispLng] = toMapDisplay(location.lat, location.lng, mapLayer);
    map.flyTo([dispLat, dispLng], Math.max(map.getZoom(), 15), { duration: 0.45 });
  }, [flyToTrigger]);

  // Non-destructive dual-layer route rendering (waypoints + snappedTrack)
  useEffect(() => {
    const group = routeLayerRef.current;
    if (!group) return;
    group.clearLayers();
    if (waypoints.length === 0) return;

    const isSnapped = Boolean(snappedTrack && snappedTrack.length >= 2);
    const linePts = isSnapped ? snappedTrack! : waypoints;

    if (linePts.length >= 2) {
      const latLngs = linePts.map((p) => toMapDisplay(p.lat, p.lng, mapLayer));
      L.polyline(latLngs, {
        color: isSnapped ? '#0D9488' : '#0284C7',
        weight: isSnapped ? 5 : 4,
        opacity: 0.9,
        lineCap: 'round',
        lineJoin: 'round',
        dashArray: isSnapped ? undefined : '10, 7',
        interactive: false,
      }).addTo(group);
    }

    const wpCount = waypoints.length;
    const dense = wpCount > 25;
    waypoints.forEach((wp, index) => {
      if (dense && index !== 0 && index !== wpCount - 1) return;
      const ll = toMapDisplay(wp.lat, wp.lng, mapLayer);
      const isStart = index === 0;
      const isEnd = wpCount >= 2 && index === wpCount - 1;
      const bg = isStart ? '#059669' : isEnd ? '#E11D48' : '#D97706';
      const label = isStart ? '起' : isEnd ? '终' : String(index + 1);

      const wpIcon = L.divIcon({
        className: 'lumiloc-wp-marker',
        html: `<div style="width:26px;height:26px;border-radius:50%;background:${bg};color:#ffffff;font-size:11px;font-weight:700;display:flex;align-items:center;justify-content:center;border:2.5px solid #ffffff;box-shadow:0 3px 8px rgba(0,0,0,0.32);cursor:grab;">${label}</div>`,
        iconSize: [26, 26],
        iconAnchor: [13, 13],
      });

      const marker = L.marker(ll, {
        icon: wpIcon,
        draggable: !dense,
        zIndexOffset: 500 + index,
      }).addTo(group);

      if (!dense) {
        marker.on('dragend', () => {
          const pos = marker.getLatLng();
          const [wgsLat, wgsLng] = toWgsFromDisplay(pos.lat, pos.lng, mapLayerRef.current);
          onWaypointMovedRef.current(index, wgsLat, wgsLng);
        });
        marker.on('contextmenu', () => {
          onWaypointDeleteRef.current(index);
        });
        marker.bindTooltip(`节点 ${index + 1}（可拖动 · 右键删除）`, {
          direction: 'top',
          offset: [0, -12],
        });
      }
    });
  }, [waypoints, snappedTrack, mapLayer]);

  return (
    <div className="relative w-full h-full">
      <div ref={containerRef} className="w-full h-full z-0" />
      <div className="pointer-events-none absolute top-3 left-1/2 -translate-x-1/2 z-[400] bg-white/90 dark:bg-slate-900/85 backdrop-blur px-3.5 py-1.5 rounded-full border border-slate-200 dark:border-slate-700/80 shadow-sm text-xs text-slate-600 dark:text-slate-300">
        {mode === 'point'
          ? '点击地图选择单点位置 · 支持 WASD / 方向键实时漫游'
          : '线路模式：点击地图加点 · 拖动标点微调 · 右键标点删除'}
      </div>
    </div>
  );
};
