import React, { useMemo, useState } from 'react';
import {
  Check,
  Download,
  Loader2,
  Navigation,
  Pause,
  Pin,
  Play,
  Repeat,
  RotateCcw,
  Route as RouteIcon,
  Save,
  Star,
  Tag,
  Trash2,
  Undo2,
  Upload,
} from 'lucide-react';
import { calculateTotalDistance } from '../core/coords';
import type { RoutePoint, SavedRoute, SpeedMode } from '../core/types';

interface RoutePanelProps {
  waypoints: RoutePoint[];
  snappedTrack: RoutePoint[] | null;
  snapEnabled: boolean;
  snapLoading: boolean;
  snappedProviderLabel: string;
  speedMode: SpeedMode;
  walkSpeed: number;
  runSpeed: number;
  bikeSpeed: number;
  speedMps: number;
  isPlaying: boolean;
  isPaused: boolean;
  loop: boolean;
  followCamera: boolean;
  progress: number; // 0..1
  savedRoutes: SavedRoute[];
  onToggleSnap: () => void;
  onSpeedModeChange: (mode: SpeedMode) => void;
  onTogglePlay: () => void;
  onStopRoute: () => void;
  onUndoWaypoint: () => void;
  onToggleLoop: () => void;
  onToggleFollowCamera: () => void;
  onRemoveWaypoint: (index: number) => void;
  onClearPoints: () => void;
  onSaveRoute: (name: string) => void;
  onLoadRoute: (route: SavedRoute) => void;
  onToggleRouteFav: (id: string) => void;
  onToggleRoutePin: (id: string) => void;
  onRenameRoute: (id: string, name: string) => void;
  onGroupRoute: (id: string, groupName: string) => void;
  onExportSavedRoute: (route: SavedRoute) => void;
  onDeleteSavedRoute: (id: string) => void;
  onImportGpx: () => void;
  onExportGpx: () => void;
}

export const RoutePanel: React.FC<RoutePanelProps> = ({
  waypoints,
  snappedTrack,
  snapEnabled,
  snapLoading,
  snappedProviderLabel,
  speedMode,
  walkSpeed,
  runSpeed,
  bikeSpeed,
  speedMps,
  isPlaying,
  isPaused,
  loop,
  followCamera,
  progress,
  savedRoutes,
  onToggleSnap,
  onSpeedModeChange,
  onTogglePlay,
  onStopRoute,
  onUndoWaypoint,
  onToggleLoop,
  onToggleFollowCamera,
  onRemoveWaypoint,
  onClearPoints,
  onSaveRoute,
  onLoadRoute,
  onToggleRouteFav,
  onToggleRoutePin,
  onRenameRoute,
  onGroupRoute,
  onExportSavedRoute,
  onDeleteSavedRoute,
  onImportGpx,
  onExportGpx,
}) => {
  const [subView, setSubView] = useState<'editor' | 'library'>('editor');
  const [routeName, setRouteName] = useState('');
  const [onlyFav, setOnlyFav] = useState(false);
  const [selectedGroup, setSelectedGroup] = useState('');

  const effectivePoints =
    snapEnabled && snappedTrack && snappedTrack.length >= 2 ? snappedTrack : waypoints;

  const totalDistance = useMemo(() => calculateTotalDistance(effectivePoints), [effectivePoints]);
  const etaSeconds = speedMps > 0 ? totalDistance / speedMps : 0;

  const formatDuration = (sec: number) => {
    const s = Math.round(sec);
    const m = Math.floor(s / 60);
    const r = s % 60;
    return `${m}分${r}秒`;
  };

  const groups = useMemo(() => {
    const set = new Set<string>();
    for (const r of savedRoutes) {
      if (r.groupName) set.add(r.groupName);
    }
    return Array.from(set);
  }, [savedRoutes]);

  const filteredSavedRoutes = useMemo(() => {
    return [...savedRoutes]
      .filter((r) => (!onlyFav || r.favorite) && (!selectedGroup || r.groupName === selectedGroup))
      .sort((a, b) => Number(b.pinned) - Number(a.pinned) || b.createdAt - a.createdAt);
  }, [savedRoutes, onlyFav, selectedGroup]);

  return (
    <div className="flex flex-col gap-2.5 h-full overflow-hidden">
      {/* Sub-view switcher: 路线规划 / 路线库 */}
      <div className="grid grid-cols-2 bg-slate-100 dark:bg-slate-800 p-1 rounded-xl shrink-0">
        <button
          type="button"
          onClick={() => setSubView('editor')}
          className={`py-1.5 rounded-lg text-xs font-semibold transition ${
            subView === 'editor'
              ? 'bg-teal-700 text-white shadow-sm'
              : 'text-slate-500 dark:text-slate-400 hover:text-slate-800 dark:hover:text-slate-200'
          }`}
        >
          线路规划
        </button>
        <button
          type="button"
          onClick={() => setSubView('library')}
          className={`py-1.5 rounded-lg text-xs font-semibold transition ${
            subView === 'library'
              ? 'bg-teal-700 text-white shadow-sm'
              : 'text-slate-500 dark:text-slate-400 hover:text-slate-800 dark:hover:text-slate-200'
          }`}
        >
          路线库 ({savedRoutes.length})
        </button>
      </div>

      {subView === 'editor' ? (
        <>
          {/* Stats & Road Snap Card */}
          <div className="bg-white dark:bg-slate-800/80 border border-slate-200 dark:border-slate-700/80 rounded-2xl p-3 space-y-2.5 shadow-sm shrink-0">
            <div className="flex items-center justify-between gap-2">
              <div className="grid grid-cols-3 gap-2 flex-1">
                <div>
                  <div className="text-[10px] text-slate-400">节点</div>
                  <div className="text-sm font-bold text-slate-900 dark:text-white">
                    {waypoints.length}
                  </div>
                </div>
                <div>
                  <div className="text-[10px] text-slate-400">总距离</div>
                  <div className="text-sm font-bold text-teal-700 dark:text-teal-300 font-mono">
                    {(totalDistance / 1000).toFixed(2)} km
                  </div>
                </div>
                <div>
                  <div className="text-[10px] text-slate-400">预计耗时</div>
                  <div className="text-sm font-bold text-slate-900 dark:text-white">
                    {formatDuration(etaSeconds)}
                  </div>
                </div>
              </div>

              <button
                type="button"
                onClick={onToggleSnap}
                disabled={waypoints.length < 2 && !snapEnabled}
                className={`px-2.5 py-1.5 rounded-xl text-xs font-bold flex items-center gap-1 transition shrink-0 disabled:opacity-40 ${
                  snapLoading
                    ? 'bg-slate-100 dark:bg-slate-700 text-slate-500'
                    : snapEnabled && snappedTrack
                    ? 'bg-emerald-500/15 text-emerald-700 dark:text-emerald-300 border border-emerald-500/40'
                    : 'bg-teal-50 dark:bg-teal-500/15 text-teal-700 dark:text-teal-300 border border-teal-500/30 hover:bg-teal-100 dark:hover:bg-teal-500/25'
                }`}
              >
                {snapLoading ? (
                  <>
                    <Loader2 className="w-3.5 h-3.5 animate-spin" /> 吸附中
                  </>
                ) : snapEnabled && snappedTrack ? (
                  <>
                    <Check className="w-3.5 h-3.5" /> 已吸附
                  </>
                ) : (
                  <>
                    <Navigation className="w-3.5 h-3.5" /> 吸附道路
                  </>
                )}
              </button>
            </div>

            {/* Live strip */}
            <div className="bg-slate-50 dark:bg-slate-900/70 rounded-xl px-2.5 py-2 space-y-1.5">
              <div className="flex items-center justify-between gap-2 text-[11px]">
                <span className="truncate text-slate-600 dark:text-slate-300 font-mono">
                  {snapLoading
                    ? '正在匹配真实道路轨迹...'
                    : isPlaying
                    ? `移动中 ${Math.round(progress * 100)}% · ${speedMps.toFixed(1)}m/s`
                    : isPaused
                    ? `已暂停 ${Math.round(progress * 100)}%`
                    : snapEnabled && snappedTrack
                    ? `已吸附(${snappedProviderLabel}) · ${snappedTrack.length} 轨迹点`
                    : waypoints.length < 2
                    ? '点击地图添加起点与途经点'
                    : '手动直线路径（可点上方吸附道路）'}
                </span>
                <button
                  type="button"
                  onClick={onToggleFollowCamera}
                  className={`px-2 py-0.5 rounded-full text-[10px] font-bold shrink-0 ${
                    followCamera
                      ? 'bg-emerald-500/15 text-emerald-700 dark:text-emerald-300'
                      : 'bg-slate-200 dark:bg-slate-800 text-slate-500'
                  }`}
                >
                  跟随:{followCamera ? '开' : '关'}
                </button>
              </div>
              <div className="w-full h-1.5 bg-slate-200 dark:bg-slate-800 rounded-full overflow-hidden">
                <div
                  className="h-full bg-emerald-500 transition-all duration-200"
                  style={{ width: `${Math.round(progress * 100)}%` }}
                />
              </div>
            </div>

            {/* Speed Segmented Control */}
            <div className="grid grid-cols-3 bg-slate-100 dark:bg-slate-900/80 p-1 rounded-xl gap-1">
              {(
                [
                  { k: 'walk', label: `步行 ${walkSpeed.toFixed(1)}` },
                  { k: 'run', label: `跑步 ${runSpeed.toFixed(1)}` },
                  { k: 'bike', label: `骑行 ${bikeSpeed.toFixed(1)}` },
                ] as Array<{ k: SpeedMode; label: string }>
              ).map((item) => (
                <button
                  key={item.k}
                  type="button"
                  onClick={() => onSpeedModeChange(item.k)}
                  className={`py-1.5 rounded-lg text-[11px] font-semibold transition ${
                    speedMode === item.k
                      ? 'bg-teal-700 text-white shadow-sm'
                      : 'text-slate-500 dark:text-slate-400 hover:text-slate-800 dark:hover:text-slate-200'
                  }`}
                >
                  {item.label}
                </button>
              ))}
            </div>

            {/* Playback Buttons */}
            <div className="flex items-center gap-1.5">
              <button
                type="button"
                disabled={effectivePoints.length < 2 || snapLoading}
                onClick={onTogglePlay}
                className="flex-1 flex items-center justify-center gap-1.5 h-9 rounded-xl bg-teal-700 hover:bg-teal-600 disabled:opacity-40 text-white font-bold text-xs transition"
              >
                {isPlaying ? <Pause className="w-3.5 h-3.5" /> : <Play className="w-3.5 h-3.5" />}
                {isPlaying ? '暂停移动' : isPaused ? '继续移动' : '开始移动'}
              </button>
              <button
                type="button"
                onClick={onStopRoute}
                title="停止并重置路线"
                className="h-9 px-2.5 rounded-xl bg-slate-100 dark:bg-slate-900 hover:bg-slate-200 dark:hover:bg-slate-700 text-rose-600 dark:text-rose-400 border border-slate-200 dark:border-slate-700"
              >
                <RotateCcw className="w-3.5 h-3.5" />
              </button>
              <button
                type="button"
                onClick={onUndoWaypoint}
                disabled={waypoints.length === 0}
                title="撤销上一个节点"
                className="h-9 px-2.5 rounded-xl bg-slate-100 dark:bg-slate-900 hover:bg-slate-200 dark:hover:bg-slate-700 disabled:opacity-40 text-slate-600 dark:text-slate-300 border border-slate-200 dark:border-slate-700"
              >
                <Undo2 className="w-3.5 h-3.5" />
              </button>
              <button
                type="button"
                onClick={onToggleLoop}
                title="循环回放"
                className={`h-9 px-2.5 rounded-xl border transition ${
                  loop
                    ? 'bg-teal-500/15 border-teal-500/50 text-teal-700 dark:text-teal-300'
                    : 'bg-slate-100 dark:bg-slate-900 border-slate-200 dark:border-slate-700 text-slate-400'
                }`}
              >
                <Repeat className="w-3.5 h-3.5" />
              </button>
            </div>
          </div>

          {/* Save & GPX */}
          <div className="flex gap-1.5 shrink-0">
            <input
              type="text"
              value={routeName}
              onChange={(e) => setRouteName(e.target.value)}
              placeholder="输入路线名称保存..."
              className="flex-1 bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-xl px-2.5 py-1.5 text-xs text-slate-800 dark:text-slate-100 placeholder-slate-400 focus:outline-none focus:border-teal-600"
            />
            <button
              type="button"
              disabled={effectivePoints.length < 2}
              onClick={() => {
                onSaveRoute(routeName.trim() || `路线 ${new Date().toLocaleTimeString()}`);
                setRouteName('');
              }}
              className="px-2.5 py-1.5 rounded-xl bg-teal-700 hover:bg-teal-600 disabled:opacity-40 text-xs text-white font-semibold flex items-center gap-1"
            >
              <Save className="w-3.5 h-3.5" /> 保存
            </button>
          </div>

          <div className="flex items-center gap-1.5 shrink-0">
            <button
              type="button"
              onClick={onImportGpx}
              className="flex-1 flex items-center justify-center gap-1 py-1.5 rounded-xl bg-white dark:bg-slate-800 hover:bg-slate-50 dark:hover:bg-slate-700 text-xs text-slate-700 dark:text-slate-200 border border-slate-200 dark:border-slate-700"
            >
              <Upload className="w-3.5 h-3.5" /> 导入 GPX
            </button>
            <button
              type="button"
              onClick={onExportGpx}
              disabled={effectivePoints.length === 0}
              className="flex-1 flex items-center justify-center gap-1 py-1.5 rounded-xl bg-white dark:bg-slate-800 hover:bg-slate-50 dark:hover:bg-slate-700 disabled:opacity-40 text-xs text-slate-700 dark:text-slate-200 border border-slate-200 dark:border-slate-700"
            >
              <Download className="w-3.5 h-3.5" /> 导出 GPX
            </button>
          </div>

          {/* Waypoints list */}
          <div className="flex items-center justify-between text-xs text-slate-500 dark:text-slate-400 shrink-0">
            <span>控制节点 ({waypoints.length})</span>
            {waypoints.length > 0 && (
              <button
                type="button"
                onClick={onClearPoints}
                className="text-rose-500 hover:underline font-medium"
              >
                清空
              </button>
            )}
          </div>
          <div className="flex-1 overflow-y-auto space-y-1.5 pr-1">
            {waypoints.length === 0 ? (
              <p className="text-xs text-slate-400 text-center py-8">
                在右侧地图点击添加起点、途经点与终点
              </p>
            ) : (
              waypoints.map((p, idx) => {
                const isStart = idx === 0;
                const isEnd = waypoints.length >= 2 && idx === waypoints.length - 1;
                const badgeBg = isStart
                  ? 'bg-emerald-600'
                  : isEnd
                  ? 'bg-rose-600'
                  : 'bg-amber-600';
                return (
                  <div
                    key={p.id}
                    className="flex items-center justify-between bg-white dark:bg-slate-800/70 px-2.5 py-2 rounded-xl text-xs border border-slate-200/80 dark:border-slate-700/70"
                  >
                    <div className="flex items-center gap-2 truncate">
                      <span
                        className={`w-5 h-5 rounded-full ${badgeBg} text-white font-bold text-[10px] flex items-center justify-center shrink-0`}
                      >
                        {isStart ? '起' : isEnd ? '终' : idx + 1}
                      </span>
                      <span className="font-mono text-slate-700 dark:text-slate-200 truncate">
                        {p.lat.toFixed(5)}, {p.lng.toFixed(5)}
                      </span>
                    </div>
                    <button
                      type="button"
                      onClick={() => onRemoveWaypoint(idx)}
                      className="text-slate-400 hover:text-rose-500 p-1"
                    >
                      <Trash2 className="w-3.5 h-3.5" />
                    </button>
                  </div>
                );
              })
            )}
          </div>
        </>
      ) : (
        /* 卡片化路线库（与 Android LumiLoc v2.2.3 同源设计） */
        <div className="flex-1 flex flex-col gap-2.5 overflow-hidden">
          <div className="bg-white dark:bg-slate-800/80 border border-slate-200 dark:border-slate-700 rounded-2xl p-2.5 space-y-2 shrink-0">
            <div className="flex items-center gap-2">
              <div className="grid grid-cols-2 flex-1 bg-slate-100 dark:bg-slate-900 p-0.5 rounded-xl">
                <button
                  type="button"
                  onClick={() => setOnlyFav(false)}
                  className={`py-1 rounded-lg text-[11px] font-semibold transition ${
                    !onlyFav
                      ? 'bg-teal-700 text-white'
                      : 'text-slate-500 dark:text-slate-400'
                  }`}
                >
                  全部路线
                </button>
                <button
                  type="button"
                  onClick={() => setOnlyFav(true)}
                  className={`py-1 rounded-lg text-[11px] font-semibold transition ${
                    onlyFav
                      ? 'bg-teal-700 text-white'
                      : 'text-slate-500 dark:text-slate-400'
                  }`}
                >
                  仅收藏
                </button>
              </div>
              <button
                type="button"
                onClick={onImportGpx}
                className="px-2.5 py-1.5 rounded-xl bg-teal-700 hover:bg-teal-600 text-white text-[11px] font-semibold flex items-center gap-1 shrink-0"
              >
                <Upload className="w-3 h-3" /> 导入GPX
              </button>
            </div>

            <div className="flex items-center gap-2">
              <select
                value={selectedGroup}
                onChange={(e) => setSelectedGroup(e.target.value)}
                className="flex-1 bg-slate-100 dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-xl px-2.5 py-1.5 text-xs text-slate-700 dark:text-slate-200"
              >
                <option value="">全部分组</option>
                {groups.map((g) => (
                  <option key={g} value={g}>
                    {g}
                  </option>
                ))}
              </select>
              <span className="px-2.5 py-1 rounded-full bg-slate-100 dark:bg-slate-900 text-[11px] font-bold text-slate-500 dark:text-slate-400">
                {filteredSavedRoutes.length} 条
              </span>
            </div>
          </div>

          <div className="flex-1 overflow-y-auto space-y-2 pr-1">
            {filteredSavedRoutes.length === 0 ? (
              <div className="flex flex-col items-center justify-center py-12 text-center px-4">
                <div className="w-12 h-12 rounded-2xl bg-slate-100 dark:bg-slate-800 flex items-center justify-center text-teal-700 dark:text-teal-300 mb-3">
                  <RouteIcon className="w-6 h-6" />
                </div>
                <div className="text-sm font-bold text-slate-700 dark:text-slate-200">
                  {onlyFav ? '暂无收藏路线' : '暂无保存的路线'}
                </div>
                <div className="text-xs text-slate-400 mt-1">
                  在「线路规划」绘制并保存路线，或导入 GPX 轨迹
                </div>
              </div>
            ) : (
              filteredSavedRoutes.map((r) => {
                const distKm = (
                  (r.totalDistance > 0 ? r.totalDistance : calculateTotalDistance(r.points)) / 1000
                ).toFixed(2);
                const dateStr = new Date(r.createdAt).toLocaleString('zh-CN', {
                  month: '2-digit',
                  day: '2-digit',
                  hour: '2-digit',
                  minute: '2-digit',
                });
                return (
                  <div
                    key={r.id}
                    onClick={() => {
                      onLoadRoute(r);
                      setSubView('editor');
                    }}
                    className="bg-white dark:bg-slate-800/80 hover:border-teal-500/60 border border-slate-200 dark:border-slate-700 rounded-2xl p-3 cursor-pointer transition shadow-sm"
                  >
                    <div className="flex items-start gap-2.5">
                      <div
                        className={`w-9 h-9 rounded-xl flex items-center justify-center shrink-0 ${
                          r.pinned
                            ? 'bg-emerald-500/15 text-emerald-700 dark:text-emerald-300'
                            : 'bg-slate-100 dark:bg-slate-900 text-teal-700 dark:text-teal-300'
                        }`}
                      >
                        <RouteIcon className="w-4 h-4" />
                      </div>
                      <div className="flex-1 min-w-0">
                        <div className="flex items-center gap-1.5">
                          {r.pinned && (
                            <span className="px-1.5 py-0.5 rounded-full bg-emerald-500/15 text-emerald-700 dark:text-emerald-300 text-[9px] font-bold shrink-0">
                              置顶
                            </span>
                          )}
                          <span className="text-xs font-bold text-slate-900 dark:text-white truncate">
                            {r.name}
                          </span>
                          {r.groupName && (
                            <span className="px-1.5 py-0.5 rounded-full bg-slate-100 dark:bg-slate-900 text-slate-500 text-[9px] shrink-0">
                              {r.groupName}
                            </span>
                          )}
                        </div>
                        <div className="flex items-center gap-1.5 mt-1 text-[11px]">
                          <span className="font-mono font-bold text-teal-700 dark:text-teal-300">
                            {distKm} km
                          </span>
                          <span className="text-slate-400 truncate">
                            · {r.points.length}点 · {dateStr}
                          </span>
                        </div>
                      </div>
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          onToggleRouteFav(r.id);
                        }}
                        className={`p-1 rounded-lg ${
                          r.favorite ? 'text-amber-500' : 'text-slate-300 hover:text-amber-400'
                        }`}
                        title="收藏"
                      >
                        <Star className={`w-4 h-4 ${r.favorite ? 'fill-current' : ''}`} />
                      </button>
                    </div>

                    <div
                      className="flex items-center justify-end gap-1 mt-2 pt-2 border-t border-slate-100 dark:border-slate-700/60 text-[11px]"
                      onClick={(e) => e.stopPropagation()}
                    >
                      <button
                        type="button"
                        onClick={() => onToggleRoutePin(r.id)}
                        className="px-2 py-0.5 rounded-lg hover:bg-slate-100 dark:hover:bg-slate-700 text-slate-500 dark:text-slate-300 flex items-center gap-0.5"
                      >
                        <Pin className="w-3 h-3" /> {r.pinned ? '取消置顶' : '置顶'}
                      </button>
                      <button
                        type="button"
                        onClick={() => {
                          const next = window.prompt('输入分组名（留空清除分组）', r.groupName);
                          if (next !== null) onGroupRoute(r.id, next.trim());
                        }}
                        className="px-2 py-0.5 rounded-lg hover:bg-slate-100 dark:hover:bg-slate-700 text-slate-500 dark:text-slate-300 flex items-center gap-0.5"
                      >
                        <Tag className="w-3 h-3" /> 分组
                      </button>
                      <button
                        type="button"
                        onClick={() => {
                          const next = window.prompt('重命名路线', r.name);
                          if (next && next.trim()) onRenameRoute(r.id, next.trim());
                        }}
                        className="px-2 py-0.5 rounded-lg hover:bg-slate-100 dark:hover:bg-slate-700 text-slate-500 dark:text-slate-300"
                      >
                        重命名
                      </button>
                      <button
                        type="button"
                        onClick={() => onExportSavedRoute(r)}
                        className="px-2 py-0.5 rounded-lg hover:bg-slate-100 dark:hover:bg-slate-700 text-teal-700 dark:text-teal-300"
                      >
                        导出
                      </button>
                      <button
                        type="button"
                        onClick={() => {
                          if (window.confirm(`确定删除路线「${r.name}」吗？`)) {
                            onDeleteSavedRoute(r.id);
                          }
                        }}
                        className="px-2 py-0.5 rounded-lg hover:bg-rose-50 dark:hover:bg-rose-950/50 text-rose-500"
                      >
                        删除
                      </button>
                    </div>
                  </div>
                );
              })
            )}
          </div>
        </div>
      )}
    </div>
  );
};
