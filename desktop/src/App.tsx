import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Bookmark,
  Compass,
  Copy,
  Globe,
  History,
  MapPin,
  Moon,
  PictureInPicture2,
  Pin,
  Play,
  Radio,
  Route,
  Search,
  Server,
  Settings,
  Square,
  Star,
  Sun,
  Trash2,
} from 'lucide-react';
import { calculateTotalDistance, convertCoord, haversineDistance } from './core/coords';
import { generateGpx, parseGpx } from './core/gpx';
import { generateNmeaSentences } from './core/nmea';
import { SimulationEngine } from './core/simulation';
import {
  DEFAULT_SETTINGS,
  type AppSettings,
  type BackendStatus,
  type CoordSystem,
  type LocationState,
  type MapLayer,
  type PoiItem,
  type RoutePoint,
  type SavedLocation,
  type SavedRoute,
  type SpeedMode,
} from './core/types';
import { MapCanvas } from './components/MapCanvas';
import { JoystickPad } from './components/JoystickPad';
import { RoutePanel } from './components/RoutePanel';
import { SettingsModal } from './components/SettingsModal';

const DEFAULT_LOC: LocationState = {
  lat: 39.908722,
  lng: 116.397499,
  alt: 55,
  bearing: 0,
  speed: 0,
  accuracy: 5,
  satellites: 12,
  timestamp: Date.now(),
};

export function App() {
  const [settings, setSettings] = useState<AppSettings>(DEFAULT_SETTINGS);
  const [appVersion, setAppVersion] = useState('2.3.0');
  const [location, setLocation] = useState<LocationState>(DEFAULT_LOC);
  const [selectedPlaceName, setSelectedPlaceName] = useState('轻触地图任意位置选点');
  const [isRunning, setIsRunning] = useState(true);
  const [activeTab, setActiveTab] = useState<'location' | 'route'>('location');
  const [followCamera, setFollowCamera] = useState(true);
  const [flyToTrigger, setFlyToTrigger] = useState(0);
  const [miniHudOpen, setMiniHudOpen] = useState(false);

  // Search & direct coordinate input
  const [searchQuery, setSearchQuery] = useState('');
  const [searchResults, setSearchResults] = useState<PoiItem[]>([]);
  const [searching, setSearching] = useState(false);
  const [coordInput, setCoordInput] = useState('');
  const [inputCoordSys, setInputCoordSys] = useState<CoordSystem>('WGS84');

  // Saved locations & routes
  const [savedLocations, setSavedLocations] = useState<SavedLocation[]>([]);
  const [savedRoutes, setSavedRoutes] = useState<SavedRoute[]>([]);
  const [favFilter, setFavFilter] = useState<'all' | 'fav'>('all');

  // Non-destructive dual-layer route state
  const [routeWaypoints, setRouteWaypoints] = useState<RoutePoint[]>([]);
  const [snappedTrack, setSnappedTrack] = useState<RoutePoint[] | null>(null);
  const [snapEnabled, setSnapEnabled] = useState(false);
  const [snapLoading, setSnapLoading] = useState(false);
  const [snappedProviderLabel, setSnappedProviderLabel] = useState('');
  const snapSeqRef = useRef(0);
  const autoSnapTimerRef = useRef<number | null>(null);

  // Route playback state (synced from SimulationEngine)
  const engineRef = useRef<SimulationEngine>(
    new SimulationEngine(DEFAULT_LOC.lat, DEFAULT_LOC.lng, DEFAULT_LOC.alt)
  );
  const [routePlaying, setRoutePlaying] = useState(false);
  const [routePaused, setRoutePaused] = useState(false);
  const [routeProgress, setRouteProgress] = useState(0);

  // Speed & joystick
  const [speedMode, setSpeedMode] = useState<SpeedMode>('walk');
  const joystickVectorRef = useRef<{ bearing: number | null; factor: number }>({
    bearing: null,
    factor: 0,
  });

  // Backend & settings UI
  const [showSettings, setShowSettings] = useState(false);
  const [backendStatus, setBackendStatus] = useState<BackendStatus>({
    nmeaTcpRunning: false,
    nmeaTcpClients: 0,
    nmeaUdpActive: false,
    cdpConnected: false,
    cdpAttachedCount: 0,
    cdpTargetTitles: [],
    localApiRunning: false,
    localApiWsClients: 0,
    adbEnabled: false,
    adbActiveSerial: '',
    adbLastSyncOk: false,
  });
  const [toast, setToast] = useState<string | null>(null);

  const notify = useCallback((msg: string) => {
    setToast(msg);
    window.setTimeout(() => setToast((prev) => (prev === msg ? null : prev)), 2800);
  }, []);

  // Apply DayNight class
  useEffect(() => {
    document.documentElement.classList.toggle('dark', settings.theme === 'dark');
  }, [settings.theme]);

  // Load persisted data on startup
  useEffect(() => {
    window.electronAPI
      ?.loadData()
      .then((data) => {
        if (data.locations) setSavedLocations(data.locations);
        if (data.routes) setSavedRoutes(data.routes);
        if (data.settings) setSettings({ ...DEFAULT_SETTINGS, ...data.settings });
      })
      .catch(() => {});

    window.electronAPI?.getStatus().then(setBackendStatus).catch(() => {});
    window.electronAPI?.getAppVersion().then(setAppVersion).catch(() => {});
  }, []);

  const currentSpeedMps = useMemo(
    () => SimulationEngine.speedForMode(settings, speedMode),
    [settings, speedMode]
  );

  const effectiveRoutePoints = useMemo(() => {
    if (snapEnabled && snappedTrack && snappedTrack.length >= 2) {
      return snappedTrack;
    }
    return routeWaypoints;
  }, [snapEnabled, snappedTrack, routeWaypoints]);

  const nmeaPreview = useMemo(() => generateNmeaSentences(location), [location]);

  // Refs for simulation loop
  const settingsRef = useRef(settings);
  settingsRef.current = settings;
  const speedModeRef = useRef(speedMode);
  speedModeRef.current = speedMode;
  const lastTickMsRef = useRef<number>(performance.now());

  // Main real-dt simulation loop
  useEffect(() => {
    if (!isRunning) return;
    lastTickMsRef.current = performance.now();
    const intervalMs = Math.max(100, Math.min(5000, settings.updateIntervalMs));

    const timer = window.setInterval(() => {
      const nowPerf = performance.now();
      const dtSec = (nowPerf - lastTickMsRef.current) / 1000;
      lastTickMsRef.current = nowPerf;

      const snap = engineRef.current.step(
        dtSec,
        settingsRef.current,
        speedModeRef.current,
        joystickVectorRef.current,
        Date.now()
      );
      setLocation(snap.location);
      setRoutePlaying(snap.routePlaying);
      setRoutePaused(snap.routePaused);
      setRouteProgress(snap.routeProgress);

      const sentences = generateNmeaSentences(snap.location);
      window.electronAPI
        ?.pushLocation(snap.location, sentences)
        .then(setBackendStatus)
        .catch(() => {});
    }, intervalMs);

    return () => window.clearInterval(timer);
  }, [isRunning, settings.updateIntervalMs]);

  // Sync Mini HUD state whenever key telemetry changes
  useEffect(() => {
    if (!miniHudOpen) return;
    window.electronAPI?.syncMiniHudState({
      isRunning,
      speedMode,
      speedMps: location.speed > 0.05 ? location.speed : currentSpeedMps,
      walkSpeed: settings.walkSpeed,
      runSpeed: settings.runSpeed,
      bikeSpeed: settings.bikeSpeed,
      routeActive: routePlaying || routePaused,
      routePlaying,
      routePaused,
      routeProgress,
      lat: location.lat,
      lng: location.lng,
      bearing: location.bearing,
      theme: settings.theme,
    });
  }, [
    miniHudOpen,
    isRunning,
    speedMode,
    currentSpeedMps,
    settings.walkSpeed,
    settings.runSpeed,
    settings.bikeSpeed,
    settings.theme,
    routePlaying,
    routePaused,
    routeProgress,
    location.lat,
    location.lng,
    location.bearing,
    location.speed,
  ]);

  // Road snapping runner with request-sequence guard
  const executeRoadSnap = useCallback(
    async (waypoints: RoutePoint[], mode: SpeedMode, amapKey: string, silentError = false) => {
      if (waypoints.length < 2) {
        setSnapLoading(false);
        return;
      }
      const seq = ++snapSeqRef.current;
      setSnapLoading(true);
      try {
        const res = await window.electronAPI?.snapToRoad(waypoints, mode, amapKey);
        if (snapSeqRef.current !== seq) return;
        setSnapLoading(false);
        if (res && res.ok && res.points.length >= 2) {
          setSnappedTrack(res.points);
          setSnappedProviderLabel(res.providerLabel);
          engineRef.current.stopRoute();
          setRoutePlaying(false);
          setRoutePaused(false);
          setRouteProgress(0);
          notify(`已通过${res.providerLabel}吸附道路（${res.points.length} 个轨迹点）`);
        } else {
          setSnapEnabled(false);
          setSnappedTrack(null);
          setSnappedProviderLabel('');
          if (!silentError) notify(res?.error || '道路吸附失败，保留直线路径');
        }
      } catch {
        if (snapSeqRef.current !== seq) return;
        setSnapLoading(false);
        setSnapEnabled(false);
        setSnappedTrack(null);
        if (!silentError) notify('道路吸附请求异常，保留直线路径');
      }
    },
    [notify]
  );

  const scheduleAutoSnap = useCallback(
    (waypoints: RoutePoint[], mode: SpeedMode, delayMs = 280) => {
      if (autoSnapTimerRef.current !== null) {
        window.clearTimeout(autoSnapTimerRef.current);
      }
      if (waypoints.length < 2) return;
      autoSnapTimerRef.current = window.setTimeout(() => {
        autoSnapTimerRef.current = null;
        executeRoadSnap(waypoints, mode, settingsRef.current.amapWebKey);
      }, delayMs);
    },
    [executeRoadSnap]
  );

  const cancelPendingSnap = useCallback(() => {
    snapSeqRef.current++;
    if (autoSnapTimerRef.current !== null) {
      window.clearTimeout(autoSnapTimerRef.current);
      autoSnapTimerRef.current = null;
    }
    setSnapLoading(false);
  }, []);

  const handleToggleRoutePause = useCallback(() => {
    if (snapLoading) {
      notify('正在吸附道路轨迹，请稍候...');
      return;
    }
    if (engineRef.current.isRoutePlaying()) {
      engineRef.current.pauseRoute();
      setRoutePlaying(false);
      setRoutePaused(true);
      notify('已暂停路线移动');
      return;
    }
    if (engineRef.current.isRoutePaused()) {
      engineRef.current.resumeRoute();
      setRoutePlaying(true);
      setRoutePaused(false);
      setIsRunning(true);
      notify('已从断点继续路线移动');
      return;
    }
    if (effectiveRoutePoints.length < 2) {
      notify('请至少添加 2 个路线节点');
      return;
    }
    engineRef.current.startRoute(effectiveRoutePoints);
    setRoutePlaying(true);
    setRoutePaused(false);
    setRouteProgress(0);
    setIsRunning(true);
    notify('路线模拟移动已启动');
  }, [effectiveRoutePoints, notify, snapLoading]);

  const handleSpeedModeChange = useCallback(
    (nextMode: SpeedMode) => {
      const wasBike = speedModeRef.current === 'bike';
      const isBike = nextMode === 'bike';
      setSpeedMode(nextMode);
      const spd = SimulationEngine.speedForMode(settingsRef.current, nextMode);
      const label = nextMode === 'bike' ? '骑行' : nextMode === 'run' ? '跑步' : '步行';
      notify(`移动模式：${label} (${spd.toFixed(1)} m/s)`);
      if (snapEnabled && routeWaypoints.length >= 2 && wasBike !== isBike) {
        setSnappedTrack(null);
        scheduleAutoSnap(routeWaypoints, nextMode, 150);
      }
    },
    [notify, routeWaypoints, scheduleAutoSnap, snapEnabled]
  );

  // Listen to Mini HUD actions
  useEffect(() => {
    const off = window.electronAPI?.onHudAction((action) => {
      if (action.type === 'setSpeedMode') {
        handleSpeedModeChange(action.mode);
      } else if (action.type === 'toggleRoutePause') {
        handleToggleRoutePause();
      } else if (action.type === 'toggleRunning') {
        setIsRunning((v) => !v);
      } else if (action.type === 'joystickVector') {
        joystickVectorRef.current = { bearing: action.bearing, factor: action.factor };
      }
    });
    return () => {
      off?.();
    };
  }, [handleSpeedModeChange, handleToggleRoutePause]);

  const jumpToWgsLocation = useCallback(
    (lat: number, lng: number, name?: string, allowRegeo = false) => {
      const alt = settingsRef.current.defaultAlt;
      engineRef.current.setPosition(lat, lng, alt, true);
      setRoutePlaying(false);
      setRoutePaused(false);
      setRouteProgress(0);
      const base = engineRef.current.getBaseCoords();
      setLocation((prev) => ({
        ...prev,
        lat: base.lat,
        lng: base.lng,
        alt: base.alt,
        speed: 0,
        timestamp: Date.now(),
      }));
      const initialName = name || `地图选点 (${lat.toFixed(4)}, ${lng.toFixed(4)})`;
      setSelectedPlaceName(initialName);
      setFlyToTrigger((n) => n + 1);

      const entryId = `loc-${Date.now()}`;
      const entry: SavedLocation = {
        id: entryId,
        name: initialName,
        lat,
        lng,
        alt,
        favorite: false,
        pinned: false,
        groupName: '',
        createdAt: Date.now(),
      };
      setSavedLocations((prev) => {
        const updated = [
          entry,
          ...prev.filter((p) => p.favorite || p.pinned || haversineDistance(p, entry) > 20),
        ].slice(0, 80);
        window.electronAPI?.saveData({ locations: updated }).catch(() => {});
        return updated;
      });

      if (allowRegeo) {
        window.electronAPI
          ?.reverseGeocode(lat, lng, settingsRef.current.amapWebKey)
          .then((addr) => {
            if (!addr) return;
            setSelectedPlaceName(addr);
            setSavedLocations((prev) => {
              const updated = prev.map((x) => (x.id === entryId ? { ...x, name: addr } : x));
              window.electronAPI?.saveData({ locations: updated }).catch(() => {});
              return updated;
            });
          })
          .catch(() => {});
      }
    },
    []
  );

  const handleMapClick = useCallback(
    (wgsLat: number, wgsLng: number) => {
      setSearchResults([]);
      if (activeTab === 'route') {
        const alt = settingsRef.current.defaultAlt;
        setRouteWaypoints((prev) => {
          const next = [
            ...prev,
            {
              id: `wp-${Date.now()}-${prev.length}`,
              lat: wgsLat,
              lng: wgsLng,
              alt,
              name: `节点${prev.length + 1}`,
            },
          ];
          if (snapEnabled) {
            setSnappedTrack(null);
            if (next.length >= 2) scheduleAutoSnap(next, speedModeRef.current, 320);
          }
          return next;
        });
      } else {
        jumpToWgsLocation(wgsLat, wgsLng, undefined, true);
      }
    },
    [activeTab, jumpToWgsLocation, scheduleAutoSnap, snapEnabled]
  );

  const handleWaypointMoved = useCallback(
    (index: number, wgsLat: number, wgsLng: number) => {
      engineRef.current.stopRoute();
      setRoutePlaying(false);
      setRoutePaused(false);
      setRouteProgress(0);
      setRouteWaypoints((prev) => {
        if (index < 0 || index >= prev.length) return prev;
        const next = prev.map((p, i) => (i === index ? { ...p, lat: wgsLat, lng: wgsLng } : p));
        if (snapEnabled && next.length >= 2) {
          setSnappedTrack(null);
          scheduleAutoSnap(next, speedModeRef.current, 180);
        }
        return next;
      });
    },
    [scheduleAutoSnap, snapEnabled]
  );

  const handleRemoveWaypoint = useCallback(
    (index: number) => {
      engineRef.current.stopRoute();
      setRoutePlaying(false);
      setRoutePaused(false);
      setRouteProgress(0);
      setRouteWaypoints((prev) => {
        const next = prev.filter((_, i) => i !== index);
        setSnappedTrack(null);
        if (snapEnabled && next.length >= 2) {
          scheduleAutoSnap(next, speedModeRef.current, 180);
        } else {
          cancelPendingSnap();
          if (next.length < 2) setSnapEnabled(false);
        }
        return next;
      });
    },
    [cancelPendingSnap, scheduleAutoSnap, snapEnabled]
  );

  const handleSearch = async (e: React.FormEvent) => {
    e.preventDefault();
    const q = searchQuery.trim();
    if (!q || !window.electronAPI) return;
    setSearching(true);
    try {
      const items = await window.electronAPI.searchPoi(q, settings.amapWebKey);
      setSearchResults(items);
      if (items.length === 0) notify('未搜索到匹配地点');
    } catch {
      notify('地点搜索失败，请检查网络连接');
    } finally {
      setSearching(false);
    }
  };

  const handleParseCoordInput = (e: React.FormEvent) => {
    e.preventDefault();
    const parts = coordInput
      .trim()
      .split(/[\s,，]+/)
      .map(Number);
    if (parts.length < 2 || !Number.isFinite(parts[0]) || !Number.isFinite(parts[1])) {
      notify('请输入有效的经纬度，例如: 39.9087, 116.3975');
      return;
    }
    const [latVal, lngVal] = parts;
    const wgs = convertCoord(lngVal, latVal, inputCoordSys, 'WGS84');
    jumpToWgsLocation(wgs.lat, wgs.lng, `坐标跳转 (${inputCoordSys})`, true);
  };

  const gcjDisplay = useMemo(
    () => convertCoord(location.lng, location.lat, 'WGS84', 'GCJ02'),
    [location.lat, location.lng]
  );
  const bdDisplay = useMemo(
    () => convertCoord(location.lng, location.lat, 'WGS84', 'BD09'),
    [location.lat, location.lng]
  );

  const handleImportGpx = async () => {
    if (!window.electronAPI) return;
    const res = await window.electronAPI.openGpxFile();
    if (res.canceled || !res.content) return;
    const pts = parseGpx(res.content, settings.defaultAlt);
    if (pts.length === 0) {
      notify('GPX 文件中未解析到有效轨迹点');
      return;
    }
    cancelPendingSnap();
    setSnapEnabled(false);
    setSnappedTrack(null);
    setRouteWaypoints(pts);
    engineRef.current.setPosition(pts[0].lat, pts[0].lng, pts[0].alt, true);
    setRoutePlaying(false);
    setRoutePaused(false);
    setRouteProgress(0);
    setFlyToTrigger((n) => n + 1);
    const saved: SavedRoute = {
      id: `route-gpx-${Date.now()}`,
      name: res.name || `GPX路线 ${new Date().toLocaleTimeString()}`,
      points: pts,
      totalDistance: calculateTotalDistance(pts),
      favorite: false,
      pinned: false,
      groupName: 'GPX',
      createdAt: Date.now(),
    };
    setSavedRoutes((prev) => {
      const updated = [saved, ...prev];
      window.electronAPI?.saveData({ routes: updated }).catch(() => {});
      return updated;
    });
    notify(`已导入 ${pts.length} 个轨迹点并存入路线库`);
  };

  const handleExportGpx = async (pts = effectiveRoutePoints, name = 'lumiloc-route') => {
    if (!window.electronAPI || pts.length === 0) return;
    const xml = generateGpx(pts, name);
    const res = await window.electronAPI.saveGpxFile(xml, name);
    if (!res.canceled) notify('GPX 轨迹导出成功');
  };

  const updateSavedRoutes = useCallback((updater: (prev: SavedRoute[]) => SavedRoute[]) => {
    setSavedRoutes((prev) => {
      const next = updater(prev);
      window.electronAPI?.saveData({ routes: next }).catch(() => {});
      return next;
    });
  }, []);

  const visibleLocations = useMemo(() => {
    return [...savedLocations]
      .filter((l) => favFilter === 'all' || l.favorite)
      .sort((a, b) => Number(b.pinned) - Number(a.pinned) || b.createdAt - a.createdAt);
  }, [savedLocations, favFilter]);

  const persistSettings = useCallback((next: AppSettings) => {
    setSettings(next);
    window.electronAPI?.updateSettings(next).then(setBackendStatus).catch(() => {});
  }, []);

  return (
    <div className="h-screen w-screen flex flex-col bg-[#F3F6F8] dark:bg-[#0B1120] text-slate-900 dark:text-slate-100 select-none">
      {/* Top Aurora Bar */}
      <header className="h-14 border-b border-slate-200 dark:border-slate-800 bg-white/95 dark:bg-[#152033]/95 backdrop-blur px-4 flex items-center justify-between gap-3 shrink-0 z-20">
        <div className="flex items-center gap-2.5 shrink-0">
          <div className="w-9 h-9 rounded-xl bg-gradient-to-br from-teal-700 to-teal-500 flex items-center justify-center shadow-md shadow-teal-700/25">
            <Compass className="w-5 h-5 text-white" />
          </div>
          <div>
            <div className="text-sm font-bold tracking-tight text-slate-900 dark:text-white leading-none">
              LumiLoc <span className="text-teal-700 dark:text-teal-400">Desktop</span>
            </div>
            <div className="text-[10px] text-slate-500 dark:text-slate-400 mt-0.5">
              浮光 · 桌面虚拟定位工作台
            </div>
          </div>
        </div>

        {/* Search & Coordinate Jump */}
        <div className="flex items-center gap-2 flex-1 max-w-2xl relative">
          <form onSubmit={handleSearch} className="flex-1 flex items-center relative">
            <Search className="w-3.5 h-3.5 text-slate-400 absolute left-3" />
            <input
              type="text"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="搜索地点、地址或 POI（回车搜索）..."
              className="w-full bg-slate-100 dark:bg-slate-900/90 border border-slate-200 dark:border-slate-700 rounded-xl pl-8 pr-16 py-1.5 text-xs text-slate-900 dark:text-slate-100 placeholder-slate-400 focus:outline-none focus:border-teal-600"
            />
            <button
              type="submit"
              disabled={searching}
              className="absolute right-1.5 px-2.5 py-0.5 rounded-lg bg-teal-700 hover:bg-teal-600 text-[11px] font-semibold text-white"
            >
              {searching ? '...' : '搜索'}
            </button>
          </form>

          {searchResults.length > 0 && (
            <div className="absolute top-10 left-0 w-[420px] bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-2xl shadow-2xl z-[900] max-h-64 overflow-y-auto p-1">
              {searchResults.map((item, idx) => (
                <button
                  key={idx}
                  type="button"
                  onClick={() => {
                    if (activeTab === 'route') {
                      handleMapClick(item.wgsLat, item.wgsLng);
                    } else {
                      jumpToWgsLocation(item.wgsLat, item.wgsLng, item.name, false);
                    }
                    setSearchResults([]);
                  }}
                  className="w-full text-left px-3 py-2 rounded-xl hover:bg-slate-100 dark:hover:bg-slate-800 transition"
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-xs font-bold text-slate-900 dark:text-white truncate">
                      {item.name}
                    </span>
                    <span className="text-[10px] px-1.5 py-0.5 rounded bg-teal-500/10 text-teal-700 dark:text-teal-300 shrink-0">
                      {item.source}
                    </span>
                  </div>
                  <div className="text-[11px] text-slate-500 dark:text-slate-400 truncate mt-0.5">
                    {item.address}
                  </div>
                </button>
              ))}
            </div>
          )}

          <form onSubmit={handleParseCoordInput} className="hidden lg:flex items-center gap-1">
            <select
              value={inputCoordSys}
              onChange={(e) => setInputCoordSys(e.target.value as CoordSystem)}
              className="bg-slate-100 dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-xl px-2 py-1.5 text-xs text-slate-700 dark:text-slate-200"
            >
              <option value="WGS84">WGS84</option>
              <option value="GCJ02">GCJ02</option>
              <option value="BD09">BD09</option>
            </select>
            <input
              type="text"
              value={coordInput}
              onChange={(e) => setCoordInput(e.target.value)}
              placeholder="纬度, 经度"
              className="w-36 bg-slate-100 dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-xl px-2.5 py-1.5 text-xs text-slate-900 dark:text-slate-100 placeholder-slate-400 focus:outline-none focus:border-teal-600"
            />
            <button
              type="submit"
              className="px-2.5 py-1.5 rounded-xl bg-slate-100 dark:bg-slate-800 hover:bg-slate-200 dark:hover:bg-slate-700 border border-slate-200 dark:border-slate-700 text-xs font-medium"
            >
              跳转
            </button>
          </form>
        </div>

        {/* Right Controls */}
        <div className="flex items-center gap-1.5 shrink-0">
          <select
            value={settings.mapLayer}
            onChange={(e) => persistSettings({ ...settings, mapLayer: e.target.value as MapLayer })}
            className="bg-slate-100 dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-xl px-2 py-1.5 text-xs text-slate-700 dark:text-slate-200"
          >
            <option value="gaode">高德标准</option>
            <option value="gaode_sat">高德卫星</option>
            <option value="osm">OSM 标准</option>
            <option value="dark">暗色底图</option>
          </select>

          <button
            type="button"
            onClick={async () => {
              if (!window.electronAPI) return;
              const open = await window.electronAPI.toggleMiniHud();
              setMiniHudOpen(open);
            }}
            title="独立置顶迷你悬浮窗"
            className={`flex items-center gap-1 px-2.5 py-1.5 rounded-xl border text-xs font-semibold transition ${
              miniHudOpen
                ? 'bg-teal-700 border-teal-700 text-white'
                : 'bg-slate-100 dark:bg-slate-800 border-slate-200 dark:border-slate-700 text-slate-700 dark:text-slate-200 hover:bg-slate-200 dark:hover:bg-slate-700'
            }`}
          >
            <PictureInPicture2 className="w-3.5 h-3.5" />
            <span className="hidden xl:inline">悬浮窗</span>
          </button>

          <button
            type="button"
            onClick={async () => {
              if (!window.electronAPI) return;
              const res = await window.electronAPI.launchCdpBrowser();
              if (!res.ok) notify(res.error || '启动浏览器失败');
              else notify('已启动调试浏览器，自动附着所有标签页...');
            }}
            className={`flex items-center gap-1.5 px-2.5 py-1.5 rounded-xl border text-xs font-semibold transition ${
              backendStatus.cdpConnected
                ? 'bg-emerald-500/15 border-emerald-500/40 text-emerald-700 dark:text-emerald-300'
                : 'bg-slate-100 dark:bg-slate-800 border-slate-200 dark:border-slate-700 text-slate-700 dark:text-slate-200 hover:bg-slate-200 dark:hover:bg-slate-700'
            }`}
          >
            <Globe className="w-3.5 h-3.5" />
            <span>
              {backendStatus.cdpConnected
                ? `CDP (${backendStatus.cdpAttachedCount}页)`
                : '调试浏览器'}
            </span>
          </button>

          <button
            type="button"
            onClick={() =>
              persistSettings({
                ...settings,
                theme: settings.theme === 'dark' ? 'light' : 'dark',
              })
            }
            className="p-2 rounded-xl bg-slate-100 dark:bg-slate-800 hover:bg-slate-200 dark:hover:bg-slate-700 border border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-300"
            title="切换浅色 / 深色主题"
          >
            {settings.theme === 'dark' ? <Sun className="w-4 h-4" /> : <Moon className="w-4 h-4" />}
          </button>

          <button
            type="button"
            onClick={() => setShowSettings(true)}
            className="p-2 rounded-xl bg-slate-100 dark:bg-slate-800 hover:bg-slate-200 dark:hover:bg-slate-700 border border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-300"
            title="设置与 PC 后端"
          >
            <Settings className="w-4 h-4" />
          </button>
        </div>
      </header>

      {/* Workspace */}
      <div className="flex-1 flex overflow-hidden relative">
        {/* Left Sidebar */}
        <aside className="w-[348px] border-r border-slate-200 dark:border-slate-800 bg-[#F3F6F8] dark:bg-[#0F172A] flex flex-col shrink-0 z-10">
          {/* Mode Tabs */}
          <div className="grid grid-cols-2 p-2.5 gap-1.5 border-b border-slate-200 dark:border-slate-800 bg-white dark:bg-[#152033]">
            <button
              type="button"
              onClick={() => setActiveTab('location')}
              className={`flex items-center justify-center gap-1.5 py-2 rounded-xl text-xs font-bold transition ${
                activeTab === 'location'
                  ? 'bg-teal-700 text-white shadow-sm'
                  : 'text-slate-500 dark:text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800'
              }`}
            >
              <MapPin className="w-3.5 h-3.5" /> 单点与收藏
            </button>
            <button
              type="button"
              onClick={() => setActiveTab('route')}
              className={`flex items-center justify-center gap-1.5 py-2 rounded-xl text-xs font-bold transition ${
                activeTab === 'route'
                  ? 'bg-teal-700 text-white shadow-sm'
                  : 'text-slate-500 dark:text-slate-400 hover:bg-slate-100 dark:hover:bg-slate-800'
              }`}
            >
              <Route className="w-3.5 h-3.5" /> 线路与路线库
            </button>
          </div>

          <div className="flex-1 p-3 overflow-hidden flex flex-col gap-3">
            {/* Live Telemetry Card */}
            <div className="bg-white dark:bg-[#152033] border border-slate-200 dark:border-slate-700/80 rounded-2xl p-3 space-y-2 shadow-sm shrink-0">
              <div className="flex items-center justify-between">
                <span className="text-xs font-bold flex items-center gap-1.5 text-slate-900 dark:text-white">
                  <span
                    className={`w-2 h-2 rounded-full ${
                      isRunning ? 'bg-emerald-500 animate-pulse' : 'bg-slate-400'
                    }`}
                  />
                  {isRunning ? '位置仿真运行中' : '仿真已暂停'}
                </span>
                <button
                  type="button"
                  onClick={() => setIsRunning((v) => !v)}
                  className={`flex items-center gap-1 px-2.5 py-1 rounded-xl text-xs font-bold transition ${
                    isRunning
                      ? 'bg-rose-500/15 hover:bg-rose-500/25 text-rose-600 dark:text-rose-400 border border-rose-500/30'
                      : 'bg-teal-700 hover:bg-teal-600 text-white'
                  }`}
                >
                  {isRunning ? <Square className="w-3 h-3" /> : <Play className="w-3 h-3" />}
                  {isRunning ? '停止' : '启动'}
                </button>
              </div>

              <div className="text-xs font-semibold text-slate-800 dark:text-slate-100 truncate">
                {selectedPlaceName}
              </div>

              <div className="text-[11px] font-mono space-y-0.5 text-slate-600 dark:text-slate-300 bg-slate-50 dark:bg-slate-900/80 rounded-xl p-2">
                <div className="flex justify-between">
                  <span className="text-slate-400">WGS84</span>
                  <span>
                    {location.lat.toFixed(6)}, {location.lng.toFixed(6)}
                  </span>
                </div>
                <div className="flex justify-between">
                  <span className="text-slate-400">GCJ02</span>
                  <span>
                    {gcjDisplay.lat.toFixed(6)}, {gcjDisplay.lng.toFixed(6)}
                  </span>
                </div>
                <div className="flex justify-between">
                  <span className="text-slate-400">BD09</span>
                  <span>
                    {bdDisplay.lat.toFixed(6)}, {bdDisplay.lng.toFixed(6)}
                  </span>
                </div>
                <div className="flex justify-between pt-1 mt-1 border-t border-slate-200 dark:border-slate-800 text-slate-500 dark:text-slate-400">
                  <span>航向 {location.bearing.toFixed(0)}°</span>
                  <span>速度 {location.speed.toFixed(1)}m/s</span>
                  <span>海拔 {location.alt.toFixed(0)}m</span>
                </div>
              </div>

              {/* Compact backend badges */}
              <div className="flex flex-wrap gap-1.5 text-[10px]">
                <span
                  className={`px-2 py-0.5 rounded-full flex items-center gap-1 ${
                    backendStatus.nmeaTcpRunning
                      ? 'bg-sky-500/15 text-sky-700 dark:text-sky-300'
                      : 'bg-slate-100 dark:bg-slate-800 text-slate-400'
                  }`}
                >
                  <Radio className="w-3 h-3" /> NMEA:{settings.nmeaTcpPort} ({backendStatus.nmeaTcpClients})
                </span>
                <span
                  className={`px-2 py-0.5 rounded-full flex items-center gap-1 ${
                    backendStatus.localApiRunning
                      ? 'bg-violet-500/15 text-violet-700 dark:text-violet-300'
                      : 'bg-slate-100 dark:bg-slate-800 text-slate-400'
                  }`}
                >
                  <Server className="w-3 h-3" /> API:{settings.localApiPort}
                </span>
                {settings.adbEnabled && (
                  <span
                    className={`px-2 py-0.5 rounded-full ${
                      backendStatus.adbLastSyncOk
                        ? 'bg-emerald-500/15 text-emerald-700 dark:text-emerald-300'
                        : 'bg-amber-500/15 text-amber-700 dark:text-amber-300'
                    }`}
                  >
                    ADB:{settings.adbTargetSerial || '未选设备'}
                  </span>
                )}
              </div>

              <div className="flex gap-1.5">
                <button
                  type="button"
                  onClick={() => {
                    navigator.clipboard.writeText(
                      `${location.lat.toFixed(6)}, ${location.lng.toFixed(6)}`
                    );
                    notify('已复制 WGS84 坐标');
                  }}
                  className="flex-1 flex items-center justify-center gap-1 py-1.5 rounded-xl bg-slate-100 dark:bg-slate-800 hover:bg-slate-200 dark:hover:bg-slate-700 text-[11px] font-medium text-slate-700 dark:text-slate-200"
                >
                  <Copy className="w-3 h-3" /> 复制坐标
                </button>
                <button
                  type="button"
                  onClick={() => {
                    const entry: SavedLocation = {
                      id: `fav-${Date.now()}`,
                      name:
                        selectedPlaceName !== '轻触地图任意位置选点'
                          ? selectedPlaceName
                          : `收藏点 ${new Date().toLocaleTimeString()}`,
                      lat: location.lat,
                      lng: location.lng,
                      alt: location.alt,
                      favorite: true,
                      pinned: false,
                      groupName: '',
                      createdAt: Date.now(),
                    };
                    setSavedLocations((prev) => {
                      const updated = [entry, ...prev];
                      window.electronAPI?.saveData({ locations: updated }).catch(() => {});
                      return updated;
                    });
                    notify('已添加到收藏');
                  }}
                  className="flex-1 flex items-center justify-center gap-1 py-1.5 rounded-xl bg-amber-500/15 hover:bg-amber-500/25 text-[11px] font-semibold text-amber-700 dark:text-amber-300"
                >
                  <Bookmark className="w-3 h-3" /> 收藏当前点
                </button>
              </div>
            </div>

            {activeTab === 'location' ? (
              <div className="flex-1 flex flex-col overflow-hidden">
                <div className="flex items-center justify-between mb-2">
                  <span className="text-xs font-semibold text-slate-500 dark:text-slate-400 flex items-center gap-1">
                    <History className="w-3.5 h-3.5" /> 历史与收藏 ({visibleLocations.length})
                  </span>
                  <div className="flex bg-slate-200/80 dark:bg-slate-800 p-0.5 rounded-lg text-[11px]">
                    <button
                      type="button"
                      onClick={() => setFavFilter('all')}
                      className={`px-2 py-0.5 rounded-md font-semibold ${
                        favFilter === 'all'
                          ? 'bg-teal-700 text-white'
                          : 'text-slate-500 dark:text-slate-400'
                      }`}
                    >
                      全部
                    </button>
                    <button
                      type="button"
                      onClick={() => setFavFilter('fav')}
                      className={`px-2 py-0.5 rounded-md font-semibold ${
                        favFilter === 'fav'
                          ? 'bg-teal-700 text-white'
                          : 'text-slate-500 dark:text-slate-400'
                      }`}
                    >
                      仅收藏
                    </button>
                  </div>
                </div>

                <div className="flex-1 overflow-y-auto space-y-1.5 pr-1">
                  {visibleLocations.length === 0 ? (
                    <p className="text-xs text-slate-400 text-center py-8">
                      点击地图选点或搜索地点后将自动记录在这里
                    </p>
                  ) : (
                    visibleLocations.map((item) => (
                      <div
                        key={item.id}
                        onClick={() => jumpToWgsLocation(item.lat, item.lng, item.name, false)}
                        className="group flex items-center justify-between bg-white dark:bg-[#152033] hover:border-teal-500/60 border border-slate-200 dark:border-slate-700/80 rounded-xl px-2.5 py-2 cursor-pointer transition"
                      >
                        <div className="min-w-0 pr-2">
                          <div className="flex items-center gap-1">
                            {item.pinned && (
                              <span className="px-1.5 py-0.2 rounded-full bg-emerald-500/15 text-emerald-700 dark:text-emerald-300 text-[9px] font-bold">
                                置顶
                              </span>
                            )}
                            <span className="text-xs text-slate-800 dark:text-slate-100 font-semibold truncate">
                              {item.name}
                            </span>
                          </div>
                          <div className="text-[11px] font-mono text-slate-400 mt-0.5">
                            {item.lat.toFixed(5)}, {item.lng.toFixed(5)}
                          </div>
                        </div>
                        <div className="flex items-center gap-0.5 shrink-0">
                          <button
                            type="button"
                            title="置顶"
                            onClick={(e) => {
                              e.stopPropagation();
                              setSavedLocations((prev) => {
                                const updated = prev.map((x) =>
                                  x.id === item.id ? { ...x, pinned: !x.pinned } : x
                                );
                                window.electronAPI?.saveData({ locations: updated }).catch(() => {});
                                return updated;
                              });
                            }}
                            className={`p-1 rounded ${
                              item.pinned
                                ? 'text-teal-600 dark:text-teal-400'
                                : 'text-slate-300 hover:text-teal-600'
                            }`}
                          >
                            <Pin className="w-3.5 h-3.5" />
                          </button>
                          <button
                            type="button"
                            title="收藏"
                            onClick={(e) => {
                              e.stopPropagation();
                              setSavedLocations((prev) => {
                                const updated = prev.map((x) =>
                                  x.id === item.id ? { ...x, favorite: !x.favorite } : x
                                );
                                window.electronAPI?.saveData({ locations: updated }).catch(() => {});
                                return updated;
                              });
                            }}
                            className={`p-1 rounded ${
                              item.favorite
                                ? 'text-amber-500'
                                : 'text-slate-300 hover:text-amber-400'
                            }`}
                          >
                            <Star className={`w-3.5 h-3.5 ${item.favorite ? 'fill-current' : ''}`} />
                          </button>
                          <button
                            type="button"
                            title="删除"
                            onClick={(e) => {
                              e.stopPropagation();
                              setSavedLocations((prev) => {
                                const updated = prev.filter((x) => x.id !== item.id);
                                window.electronAPI?.saveData({ locations: updated }).catch(() => {});
                                return updated;
                              });
                            }}
                            className="p-1 rounded text-slate-300 hover:text-rose-500"
                          >
                            <Trash2 className="w-3.5 h-3.5" />
                          </button>
                        </div>
                      </div>
                    ))
                  )}
                </div>
              </div>
            ) : (
              <RoutePanel
                waypoints={routeWaypoints}
                snappedTrack={snapEnabled ? snappedTrack : null}
                snapEnabled={snapEnabled}
                snapLoading={snapLoading}
                snappedProviderLabel={snappedProviderLabel}
                speedMode={speedMode}
                walkSpeed={settings.walkSpeed}
                runSpeed={settings.runSpeed}
                bikeSpeed={settings.bikeSpeed}
                speedMps={currentSpeedMps}
                isPlaying={routePlaying}
                isPaused={routePaused}
                loop={settings.routeLoop}
                followCamera={followCamera}
                progress={routeProgress}
                savedRoutes={savedRoutes}
                onToggleSnap={() => {
                  if (snapLoading) {
                    cancelPendingSnap();
                    setSnapEnabled(false);
                    setSnappedTrack(null);
                    setSnappedProviderLabel('');
                    notify('已取消道路吸附');
                    return;
                  }
                  if (snapEnabled) {
                    cancelPendingSnap();
                    setSnapEnabled(false);
                    setSnappedTrack(null);
                    setSnappedProviderLabel('');
                    engineRef.current.stopRoute();
                    setRoutePlaying(false);
                    setRoutePaused(false);
                    setRouteProgress(0);
                    notify('已还原为手动直线路径');
                    return;
                  }
                  if (routeWaypoints.length < 2) {
                    notify('请至少添加 2 个路线节点');
                    return;
                  }
                  setSnapEnabled(true);
                  executeRoadSnap(routeWaypoints, speedMode, settings.amapWebKey);
                }}
                onSpeedModeChange={handleSpeedModeChange}
                onTogglePlay={handleToggleRoutePause}
                onStopRoute={() => {
                  engineRef.current.stopRoute();
                  setRoutePlaying(false);
                  setRoutePaused(false);
                  setRouteProgress(0);
                  if (effectiveRoutePoints.length > 0) {
                    const p0 = effectiveRoutePoints[0];
                    engineRef.current.setPosition(p0.lat, p0.lng, p0.alt, true);
                    setFlyToTrigger((n) => n + 1);
                  }
                }}
                onUndoWaypoint={() => {
                  if (routeWaypoints.length > 0) {
                    handleRemoveWaypoint(routeWaypoints.length - 1);
                  }
                }}
                onToggleLoop={() =>
                  persistSettings({ ...settings, routeLoop: !settings.routeLoop })
                }
                onToggleFollowCamera={() => setFollowCamera((f) => !f)}
                onRemoveWaypoint={handleRemoveWaypoint}
                onClearPoints={() => {
                  cancelPendingSnap();
                  engineRef.current.stopRoute();
                  setRoutePlaying(false);
                  setRoutePaused(false);
                  setRouteProgress(0);
                  setRouteWaypoints([]);
                  setSnappedTrack(null);
                  setSnapEnabled(false);
                  setSnappedProviderLabel('');
                }}
                onSaveRoute={(name) => {
                  const pts = effectiveRoutePoints.map((p) => ({ ...p }));
                  const newRoute: SavedRoute = {
                    id: `route-${Date.now()}`,
                    name,
                    points: pts,
                    totalDistance: calculateTotalDistance(pts),
                    favorite: false,
                    pinned: false,
                    groupName: '',
                    createdAt: Date.now(),
                  };
                  updateSavedRoutes((prev) => [newRoute, ...prev]);
                  notify('路线已保存到路线库');
                }}
                onLoadRoute={(r) => {
                  cancelPendingSnap();
                  engineRef.current.stopRoute();
                  setRoutePlaying(false);
                  setRoutePaused(false);
                  setRouteProgress(0);
                  setSnapEnabled(false);
                  setSnappedTrack(null);
                  setSnappedProviderLabel('');
                  setRouteWaypoints(r.points.map((p) => ({ ...p })));
                  if (r.points.length > 0) {
                    engineRef.current.setPosition(r.points[0].lat, r.points[0].lng, r.points[0].alt, true);
                    setSelectedPlaceName(r.name);
                    setFlyToTrigger((n) => n + 1);
                  }
                  notify(`已加载路线：${r.name}`);
                }}
                onToggleRouteFav={(id) =>
                  updateSavedRoutes((prev) =>
                    prev.map((r) => (r.id === id ? { ...r, favorite: !r.favorite } : r))
                  )
                }
                onToggleRoutePin={(id) =>
                  updateSavedRoutes((prev) =>
                    prev.map((r) => (r.id === id ? { ...r, pinned: !r.pinned } : r))
                  )
                }
                onRenameRoute={(id, name) =>
                  updateSavedRoutes((prev) => prev.map((r) => (r.id === id ? { ...r, name } : r)))
                }
                onGroupRoute={(id, groupName) =>
                  updateSavedRoutes((prev) =>
                    prev.map((r) => (r.id === id ? { ...r, groupName } : r))
                  )
                }
                onExportSavedRoute={(r) => handleExportGpx(r.points, r.name)}
                onDeleteSavedRoute={(id) =>
                  updateSavedRoutes((prev) => prev.filter((r) => r.id !== id))
                }
                onImportGpx={handleImportGpx}
                onExportGpx={() => handleExportGpx()}
              />
            )}
          </div>
        </aside>

        {/* Map Canvas + In-window Floating Joystick */}
        <main className="flex-1 relative">
          <MapCanvas
            location={location}
            isRunning={isRunning}
            mode={activeTab === 'route' ? 'route' : 'point'}
            waypoints={routeWaypoints}
            snappedTrack={snapEnabled ? snappedTrack : null}
            mapLayer={settings.mapLayer}
            followCamera={followCamera}
            flyToTrigger={flyToTrigger}
            onMapClick={handleMapClick}
            onWaypointMoved={handleWaypointMoved}
            onWaypointDelete={handleRemoveWaypoint}
          />

          <div className="absolute bottom-5 left-5 z-[450]">
            <JoystickPad
              enabled={isRunning}
              speedMode={speedMode}
              walkSpeed={settings.walkSpeed}
              runSpeed={settings.runSpeed}
              bikeSpeed={settings.bikeSpeed}
              routeActive={routePlaying || routePaused}
              routePlaying={routePlaying}
              onSpeedModeChange={handleSpeedModeChange}
              onToggleRoutePause={handleToggleRoutePause}
              onVectorChange={(bearing, factor) => {
                joystickVectorRef.current = { bearing, factor };
              }}
            />
          </div>

          {toast && (
            <div className="absolute top-14 left-1/2 -translate-x-1/2 z-[600] px-4 py-2 rounded-full bg-slate-900/90 text-white text-xs font-medium shadow-xl border border-slate-700">
              {toast}
            </div>
          )}
        </main>
      </div>

      <SettingsModal
        open={showSettings}
        settings={settings}
        backendStatus={backendStatus}
        nmeaPreview={nmeaPreview}
        appVersion={appVersion}
        onClose={() => setShowSettings(false)}
        onSave={persistSettings}
        onLaunchBrowser={async () => {
          const res = await window.electronAPI?.launchCdpBrowser();
          if (res && !res.ok) notify(res.error || '启动失败');
          else notify('已启动调试浏览器');
        }}
        onReconnectCdp={async () => {
          const st = await window.electronAPI?.reconnectCdp();
          if (st) setBackendStatus(st);
          notify(st?.cdpConnected ? `已附着 ${st.cdpAttachedCount} 个标签页` : '未检测到调试浏览器');
        }}
      />
    </div>
  );
}

export default App;
