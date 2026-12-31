import React, { useEffect, useState } from 'react';
import {
  CheckCircle2,
  Copy,
  Download,
  ExternalLink,
  Globe,
  HardDrive,
  Radio,
  RefreshCw,
  Server,
  Smartphone,
  Trash2,
  X,
} from 'lucide-react';
import type {
  AdbDevice,
  AppSettings,
  BackendStatus,
  StorageUsageInfo,
  UpdateCheckResult,
} from '../core/types';

interface SettingsModalProps {
  open: boolean;
  settings: AppSettings;
  backendStatus: BackendStatus;
  nmeaPreview: string[];
  appVersion: string;
  onClose: () => void;
  onSave: (next: AppSettings) => void;
  onLaunchBrowser: () => void;
  onReconnectCdp: () => void;
}

export const SettingsModal: React.FC<SettingsModalProps> = ({
  open,
  settings,
  backendStatus,
  nmeaPreview,
  appVersion,
  onClose,
  onSave,
  onLaunchBrowser,
  onReconnectCdp,
}) => {
  const [draft, setDraft] = useState<AppSettings>(settings);
  const [tab, setTab] = useState<'sim' | 'backends' | 'about'>('sim');
  const [adbDevices, setAdbDevices] = useState<AdbDevice[]>([]);
  const [adbMsg, setAdbMsg] = useState<string>('');
  const [updateResult, setUpdateResult] = useState<UpdateCheckResult | null>(null);
  const [checkingUpdate, setCheckingUpdate] = useState(false);
  const [storageUsage, setStorageUsage] = useState<StorageUsageInfo | null>(null);
  const [storageMsg, setStorageMsg] = useState('');
  const [clearingStorage, setClearingStorage] = useState(false);

  const refreshStorageUsage = async () => {
    try {
      const usage = await window.electronAPI?.getStorageUsage();
      if (usage) setStorageUsage(usage);
    } catch {
      // ignore
    }
  };

  useEffect(() => {
    setDraft(settings);
    if (open) {
      setStorageMsg('');
      refreshStorageUsage();
    }
  }, [settings, open]);

  if (!open) return null;

  const formatBytes = (bytes: number) => {
    if (bytes <= 0) return '0 KB';
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
    return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
  };

  const handleClearAppCache = async () => {
    if (!window.electronAPI) return;
    setClearingStorage(true);
    try {
      const res = await window.electronAPI.clearAppCache();
      setStorageUsage(res.usage);
      setStorageMsg(`已清理地图与界面缓存（释放 ${formatBytes(res.freedBytes)}），路线与收藏未受影响`);
    } finally {
      setClearingStorage(false);
    }
  };

  const handleClearCdpProfile = async () => {
    if (!window.electronAPI) return;
    setClearingStorage(true);
    try {
      const res = await window.electronAPI.clearCdpProfile();
      setStorageUsage(res.usage);
      setStorageMsg(
        res.ok
          ? `已重置调试浏览器缓存目录（释放 ${formatBytes(res.freedBytes)}）`
          : res.error || '清理失败，请先关闭调试浏览器'
      );
    } finally {
      setClearingStorage(false);
    }
  };

  const setNum = (key: keyof AppSettings, raw: string, fallback: number) => {
    const v = Number(raw);
    setDraft((d) => ({ ...d, [key]: Number.isFinite(v) ? v : fallback }));
  };

  const scanAdb = async () => {
    if (!window.electronAPI) return;
    setAdbMsg('正在扫描 ADB 设备...');
    const res = await window.electronAPI.listAdbDevices();
    setAdbDevices(res.devices);
    if (res.error) {
      setAdbMsg(res.error);
    } else if (res.devices.length === 0) {
      setAdbMsg('未检测到已连接的模拟器或设备');
    } else {
      const emu = res.devices.find((d) => d.isEmulator && d.state === 'device');
      if (emu && !draft.adbTargetSerial) {
        setDraft((d) => ({ ...d, adbTargetSerial: emu.serial }));
      }
      setAdbMsg(`检测到 ${res.devices.length} 台设备`);
    }
  };

  const handleCheckUpdate = async () => {
    if (!window.electronAPI) return;
    setCheckingUpdate(true);
    try {
      const res = await window.electronAPI.checkUpdate();
      setUpdateResult(res);
    } finally {
      setCheckingUpdate(false);
    }
  };

  return (
    <div className="fixed inset-0 z-[1000] bg-slate-950/60 backdrop-blur-sm flex items-center justify-center p-4">
      <div className="bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-2xl w-full max-w-2xl max-h-[88vh] flex flex-col shadow-2xl overflow-hidden">
        {/* Header */}
        <div className="flex items-center justify-between px-5 py-3.5 bg-gradient-to-r from-teal-800 to-teal-700 text-white">
          <div>
            <h2 className="text-sm font-bold">LumiLoc Desktop 参数与后端配置</h2>
            <p className="text-[11px] text-teal-100/80">
              定位仿真、高德 Web Key、多通道 PC 输出后端与更新管理
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="p-1.5 rounded-lg hover:bg-white/15 text-white"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        {/* Tabs */}
        <div className="grid grid-cols-3 gap-1 p-2 bg-slate-100 dark:bg-slate-800/80 border-b border-slate-200 dark:border-slate-700">
          {(
            [
              { id: 'sim', label: '定位与仿真参数' },
              { id: 'backends', label: 'PC 输出后端 (4通道)' },
              { id: 'about', label: '存储与检查更新' },
            ] as const
          ).map((t) => (
            <button
              key={t.id}
              type="button"
              onClick={() => setTab(t.id)}
              className={`py-1.5 rounded-xl text-xs font-semibold transition ${
                tab === t.id
                  ? 'bg-teal-700 text-white shadow-sm'
                  : 'text-slate-600 dark:text-slate-300 hover:bg-white/60 dark:hover:bg-slate-700'
              }`}
            >
              {t.label}
            </button>
          ))}
        </div>

        <div className="p-5 overflow-y-auto space-y-5 text-xs text-slate-700 dark:text-slate-200 flex-1">
          {tab === 'sim' && (
            <>
              <section className="space-y-2.5">
                <h3 className="text-[11px] font-bold uppercase tracking-wider text-teal-700 dark:text-teal-300">
                  定位核心 & 移动速度（与 Android 端一致）
                </h3>
                <div className="grid grid-cols-3 gap-3">
                  <label className="space-y-1">
                    <span className="text-slate-500 dark:text-slate-400">步行速度 (m/s)</span>
                    <input
                      type="number"
                      step="0.1"
                      value={draft.walkSpeed}
                      onChange={(e) => setNum('walkSpeed', e.target.value, 1.2)}
                      className="w-full bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl px-2.5 py-1.5"
                    />
                  </label>
                  <label className="space-y-1">
                    <span className="text-slate-500 dark:text-slate-400">跑步速度 (m/s)</span>
                    <input
                      type="number"
                      step="0.1"
                      value={draft.runSpeed}
                      onChange={(e) => setNum('runSpeed', e.target.value, 3.6)}
                      className="w-full bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl px-2.5 py-1.5"
                    />
                  </label>
                  <label className="space-y-1">
                    <span className="text-slate-500 dark:text-slate-400">骑行速度 (m/s)</span>
                    <input
                      type="number"
                      step="0.1"
                      value={draft.bikeSpeed}
                      onChange={(e) => setNum('bikeSpeed', e.target.value, 10.0)}
                      className="w-full bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl px-2.5 py-1.5"
                    />
                  </label>
                  <label className="space-y-1">
                    <span className="text-slate-500 dark:text-slate-400">刷新间隔 (ms)</span>
                    <input
                      type="number"
                      value={draft.updateIntervalMs}
                      onChange={(e) => setNum('updateIntervalMs', e.target.value, 500)}
                      className="w-full bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl px-2.5 py-1.5"
                    />
                  </label>
                  <label className="space-y-1">
                    <span className="text-slate-500 dark:text-slate-400">默认海拔 (m)</span>
                    <input
                      type="number"
                      value={draft.defaultAlt}
                      onChange={(e) => setNum('defaultAlt', e.target.value, 55)}
                      className="w-full bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl px-2.5 py-1.5"
                    />
                  </label>
                  <label className="space-y-1">
                    <span className="text-slate-500 dark:text-slate-400">精度 (m) / 卫星数</span>
                    <div className="flex gap-1.5">
                      <input
                        type="number"
                        value={draft.accuracy}
                        onChange={(e) => setNum('accuracy', e.target.value, 5)}
                        className="w-1/2 bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl px-2 py-1.5"
                      />
                      <input
                        type="number"
                        value={draft.satellites}
                        onChange={(e) => setNum('satellites', e.target.value, 12)}
                        className="w-1/2 bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl px-2 py-1.5"
                      />
                    </div>
                  </label>
                </div>
              </section>

              <section className="space-y-2.5 border-t border-slate-200 dark:border-slate-800 pt-4">
                <div className="flex items-center justify-between">
                  <h3 className="text-[11px] font-bold uppercase tracking-wider text-teal-700 dark:text-teal-300">
                    平滑随机漂移 & 波动仿真
                  </h3>
                  <div className="flex items-center gap-4">
                    <label className="flex items-center gap-1.5 cursor-pointer">
                      <input
                        type="checkbox"
                        checked={draft.accuracyJitterEnabled}
                        onChange={(e) =>
                          setDraft((d) => ({ ...d, accuracyJitterEnabled: e.target.checked }))
                        }
                      />
                      <span>精度 ±20% 微动</span>
                    </label>
                    <label className="flex items-center gap-1.5 cursor-pointer">
                      <input
                        type="checkbox"
                        checked={draft.randomOffsetEnabled}
                        onChange={(e) =>
                          setDraft((d) => ({ ...d, randomOffsetEnabled: e.target.checked }))
                        }
                      />
                      <span>启用平滑随机游走漂移</span>
                    </label>
                  </div>
                </div>
                <div className="grid grid-cols-4 gap-3">
                  <label className="space-y-1">
                    <span className="text-slate-500 dark:text-slate-400">纬度漂移 (m)</span>
                    <input
                      type="number"
                      step="0.5"
                      value={draft.latMaxOffsetMeters}
                      onChange={(e) => setNum('latMaxOffsetMeters', e.target.value, 3.0)}
                      className="w-full bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl px-2.5 py-1.5"
                    />
                  </label>
                  <label className="space-y-1">
                    <span className="text-slate-500 dark:text-slate-400">经度漂移 (m)</span>
                    <input
                      type="number"
                      step="0.5"
                      value={draft.lonMaxOffsetMeters}
                      onChange={(e) => setNum('lonMaxOffsetMeters', e.target.value, 3.0)}
                      className="w-full bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl px-2.5 py-1.5"
                    />
                  </label>
                  <label className="space-y-1">
                    <span className="text-slate-500 dark:text-slate-400">海拔漂移 (m)</span>
                    <input
                      type="number"
                      step="0.5"
                      value={draft.altRandomOffsetMeters}
                      onChange={(e) => setNum('altRandomOffsetMeters', e.target.value, 1.5)}
                      className="w-full bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl px-2.5 py-1.5"
                    />
                  </label>
                  <label className="space-y-1">
                    <span className="text-slate-500 dark:text-slate-400">速度波动 (%)</span>
                    <input
                      type="number"
                      value={draft.speedJitterPercent}
                      onChange={(e) => setNum('speedJitterPercent', e.target.value, 10)}
                      className="w-full bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl px-2.5 py-1.5"
                    />
                  </label>
                </div>
              </section>

              <section className="space-y-2 border-t border-slate-200 dark:border-slate-800 pt-4">
                <h3 className="text-[11px] font-bold uppercase tracking-wider text-teal-700 dark:text-teal-300">
                  高德 Web 服务 API Key（选填）
                </h3>
                <input
                  type="text"
                  value={draft.amapWebKey}
                  onChange={(e) => setDraft((d) => ({ ...d, amapWebKey: e.target.value }))}
                  placeholder="留空默认使用免 Key 的 OSM 路网与 Nominatim 搜索；填入后解锁国内高精度中文 POI 与高德路网"
                  className="w-full bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-xl px-3 py-2"
                />
              </section>
            </>
          )}

          {tab === 'backends' && (
            <>
              {/* 1. Multi-tab Chrome/Edge CDP */}
              <section className="bg-slate-50 dark:bg-slate-800/60 border border-slate-200 dark:border-slate-700 rounded-2xl p-3.5 space-y-2.5">
                <div className="flex items-center justify-between">
                  <div className="flex items-center gap-2 font-bold text-slate-800 dark:text-white">
                    <Globe className="w-4 h-4 text-teal-600" />
                    <span>1. Chrome / Edge 多标签 CDP 定位注入</span>
                  </div>
                  <label className="flex items-center gap-1.5 cursor-pointer">
                    <input
                      type="checkbox"
                      checked={draft.cdpEnabled}
                      onChange={(e) => setDraft((d) => ({ ...d, cdpEnabled: e.target.checked }))}
                    />
                    <span>启用</span>
                  </label>
                </div>
                <div className="flex items-center gap-2">
                  <span className="text-slate-500">调试端口</span>
                  <input
                    type="number"
                    value={draft.cdpPort}
                    onChange={(e) => setNum('cdpPort', e.target.value, 9222)}
                    className="w-24 bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-lg px-2 py-1"
                  />
                  <button
                    type="button"
                    onClick={onLaunchBrowser}
                    className="px-3 py-1 rounded-lg bg-teal-700 hover:bg-teal-600 text-white font-semibold"
                  >
                    启动调试浏览器
                  </button>
                  <button
                    type="button"
                    onClick={onReconnectCdp}
                    className="px-2.5 py-1 rounded-lg bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 hover:bg-slate-100 flex items-center gap-1"
                  >
                    <RefreshCw className="w-3 h-3" /> 扫描重连
                  </button>
                </div>
                <div className="text-[11px] text-slate-500 dark:text-slate-400">
                  状态：
                  {backendStatus.cdpConnected ? (
                    <span className="text-emerald-600 dark:text-emerald-400 font-semibold">
                      已附着 {backendStatus.cdpAttachedCount} 个标签页（
                      {backendStatus.cdpTargetTitles.slice(0, 2).join(' / ')}）
                    </span>
                  ) : (
                    <span>未连接（启动带 --remote-debugging-port={draft.cdpPort} 的浏览器后自动发现全部标签页）</span>
                  )}
                </div>
              </section>

              {/* 2. NMEA-0183 TCP / UDP */}
              <section className="bg-slate-50 dark:bg-slate-800/60 border border-slate-200 dark:border-slate-700 rounded-2xl p-3.5 space-y-2.5">
                <div className="flex items-center justify-between">
                  <div className="flex items-center gap-2 font-bold text-slate-800 dark:text-white">
                    <Radio className="w-4 h-4 text-sky-600" />
                    <span>2. NMEA-0183 TCP / UDP 广播（GIS / 虚拟串口 / 地面站）</span>
                  </div>
                  <span className="text-[11px] text-sky-600 dark:text-sky-400 font-mono">
                    {backendStatus.nmeaTcpRunning
                      ? `TCP 运行中 (${backendStatus.nmeaTcpClients} 客户端)`
                      : 'TCP 未启动'}
                  </span>
                </div>
                <div className="grid grid-cols-2 gap-3">
                  <div className="flex items-center justify-between bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-xl px-3 py-1.5">
                    <label className="flex items-center gap-1.5 cursor-pointer">
                      <input
                        type="checkbox"
                        checked={draft.nmeaTcpEnabled}
                        onChange={(e) =>
                          setDraft((d) => ({ ...d, nmeaTcpEnabled: e.target.checked }))
                        }
                      />
                      <span>TCP 端口</span>
                    </label>
                    <input
                      type="number"
                      value={draft.nmeaTcpPort}
                      onChange={(e) => setNum('nmeaTcpPort', e.target.value, 10110)}
                      className="w-20 bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded px-2 py-0.5 text-right font-mono"
                    />
                  </div>
                  <div className="flex items-center justify-between bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-xl px-3 py-1.5">
                    <label className="flex items-center gap-1.5 cursor-pointer">
                      <input
                        type="checkbox"
                        checked={draft.nmeaUdpEnabled}
                        onChange={(e) =>
                          setDraft((d) => ({ ...d, nmeaUdpEnabled: e.target.checked }))
                        }
                      />
                      <span>UDP 端口</span>
                    </label>
                    <input
                      type="number"
                      value={draft.nmeaUdpPort}
                      onChange={(e) => setNum('nmeaUdpPort', e.target.value, 10111)}
                      className="w-20 bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded px-2 py-0.5 text-right font-mono"
                    />
                  </div>
                </div>
                <div className="relative">
                  <pre className="bg-slate-900 text-emerald-300 font-mono text-[10px] p-2.5 rounded-xl overflow-x-auto max-h-24 leading-relaxed">
                    {nmeaPreview.join('\n')}
                  </pre>
                  <button
                    type="button"
                    onClick={() => navigator.clipboard.writeText(nmeaPreview.join('\n'))}
                    className="absolute top-1.5 right-1.5 px-2 py-0.5 rounded bg-slate-800 hover:bg-slate-700 text-slate-300 text-[10px] flex items-center gap-1"
                  >
                    <Copy className="w-3 h-3" /> 复制
                  </button>
                </div>
              </section>

              {/* 3. Local HTTP JSON + WebSocket API */}
              <section className="bg-slate-50 dark:bg-slate-800/60 border border-slate-200 dark:border-slate-700 rounded-2xl p-3.5 space-y-2">
                <div className="flex items-center justify-between">
                  <div className="flex items-center gap-2 font-bold text-slate-800 dark:text-white">
                    <Server className="w-4 h-4 text-violet-600" />
                    <span>3. 本地 HTTP JSON & WebSocket 遥测服务</span>
                  </div>
                  <label className="flex items-center gap-1.5 cursor-pointer">
                    <input
                      type="checkbox"
                      checked={draft.localApiEnabled}
                      onChange={(e) =>
                        setDraft((d) => ({ ...d, localApiEnabled: e.target.checked }))
                      }
                    />
                    <span>启用</span>
                  </label>
                </div>
                <div className="flex items-center gap-2">
                  <span className="text-slate-500">端口</span>
                  <input
                    type="number"
                    value={draft.localApiPort}
                    onChange={(e) => setNum('localApiPort', e.target.value, 10112)}
                    className="w-24 bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-lg px-2 py-1 font-mono"
                  />
                  <span className="font-mono text-[11px] text-slate-500 dark:text-slate-400">
                    http://127.0.0.1:{draft.localApiPort}/api/location · WS ({backendStatus.localApiWsClients} 连接)
                  </span>
                </div>
              </section>

              {/* 4. Android Emulator / ADB Bridge */}
              <section className="bg-slate-50 dark:bg-slate-800/60 border border-slate-200 dark:border-slate-700 rounded-2xl p-3.5 space-y-2.5">
                <div className="flex items-center justify-between">
                  <div className="flex items-center gap-2 font-bold text-slate-800 dark:text-white">
                    <Smartphone className="w-4 h-4 text-emerald-600" />
                    <span>4. Android 模拟器 / ADB 桥接（adb emu geo fix）</span>
                  </div>
                  <label className="flex items-center gap-1.5 cursor-pointer">
                    <input
                      type="checkbox"
                      checked={draft.adbEnabled}
                      onChange={(e) => setDraft((d) => ({ ...d, adbEnabled: e.target.checked }))}
                    />
                    <span>启用</span>
                  </label>
                </div>
                <div className="flex items-center gap-2">
                  <select
                    value={draft.adbTargetSerial}
                    onChange={(e) =>
                      setDraft((d) => ({ ...d, adbTargetSerial: e.target.value }))
                    }
                    className="flex-1 bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-lg px-2.5 py-1.5"
                  >
                    <option value="">选择目标模拟器 (如 emulator-5554)</option>
                    {adbDevices.map((d) => (
                      <option key={d.serial} value={d.serial}>
                        {d.serial} ({d.model}) {d.isEmulator ? '[模拟器 - 支持 geo fix]' : '[真机]'}
                      </option>
                    ))}
                  </select>
                  <button
                    type="button"
                    onClick={scanAdb}
                    className="px-3 py-1.5 rounded-lg bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 hover:bg-slate-100 flex items-center gap-1"
                  >
                    <RefreshCw className="w-3 h-3" /> 扫描设备
                  </button>
                </div>
                <input
                  type="text"
                  value={draft.adbPath}
                  onChange={(e) => setDraft((d) => ({ ...d, adbPath: e.target.value }))}
                  placeholder="可选：手动指定 adb.exe 路径（留空自动查找 ANDROID_HOME / C:\Android）"
                  className="w-full bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-lg px-2.5 py-1.5 font-mono text-[11px]"
                />
                {adbMsg && <div className="text-[11px] text-teal-700 dark:text-teal-300">{adbMsg}</div>}
              </section>
            </>
          )}

          {tab === 'about' && (
            <section className="space-y-4">
              <div className="bg-gradient-to-br from-teal-900 to-slate-900 text-white rounded-2xl p-5 flex items-center justify-between">
                <div>
                  <div className="text-lg font-bold tracking-tight">LumiLoc Desktop · 浮光桌面版</div>
                  <div className="text-xs text-teal-200 mt-1">
                    版本 v{appVersion} · 与 Android LumiLoc 同源统一仓库管理
                  </div>
                </div>
                <button
                  type="button"
                  onClick={handleCheckUpdate}
                  disabled={checkingUpdate}
                  className="px-3.5 py-2 rounded-xl bg-white/15 hover:bg-white/25 text-xs font-bold flex items-center gap-1.5"
                >
                  <Download className="w-3.5 h-3.5" />
                  {checkingUpdate ? '检查中...' : '检查更新'}
                </button>
              </div>

              {updateResult && (
                <div className="bg-slate-50 dark:bg-slate-800 border border-slate-200 dark:border-slate-700 rounded-2xl p-4 space-y-2">
                  <div className="flex items-center gap-2 font-bold text-slate-800 dark:text-white">
                    <CheckCircle2 className="w-4 h-4 text-teal-600" />
                    <span>{updateResult.message}</span>
                  </div>
                  {updateResult.releaseNotes && (
                    <pre className="text-[11px] text-slate-500 dark:text-slate-400 whitespace-pre-wrap max-h-28 overflow-y-auto">
                      {updateResult.releaseNotes}
                    </pre>
                  )}
                  <button
                    type="button"
                    onClick={() =>
                      window.electronAPI?.openExternal(
                        updateResult.downloadUrl || updateResult.releaseUrl
                      )
                    }
                    className="px-3 py-1.5 rounded-xl bg-teal-700 hover:bg-teal-600 text-white font-semibold inline-flex items-center gap-1.5"
                  >
                    <ExternalLink className="w-3.5 h-3.5" /> 打开 GitHub Releases
                  </button>
                </div>
              )}

              <div className="bg-slate-50 dark:bg-slate-800/70 border border-slate-200 dark:border-slate-700 rounded-2xl p-4 space-y-3">
                <div className="flex items-center justify-between">
                  <div className="flex items-center gap-2 font-bold text-slate-800 dark:text-white">
                    <HardDrive className="w-4 h-4 text-teal-600" />
                    <span>存储与缓存管理</span>
                  </div>
                  <button
                    type="button"
                    onClick={refreshStorageUsage}
                    className="text-[11px] text-teal-700 dark:text-teal-300 hover:underline flex items-center gap-1"
                  >
                    <RefreshCw className="w-3 h-3" /> 刷新
                  </button>
                </div>

                <div className="grid grid-cols-3 gap-2.5 text-center">
                  <div className="bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-xl p-2.5">
                    <div className="text-[10px] text-slate-400">地图与界面缓存</div>
                    <div className="text-sm font-bold font-mono text-slate-800 dark:text-white mt-0.5">
                      {storageUsage ? formatBytes(storageUsage.appCacheBytes) : '--'}
                    </div>
                    <div className="text-[10px] text-slate-400 mt-0.5">上限 20 MB</div>
                  </div>
                  <div className="bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-xl p-2.5">
                    <div className="text-[10px] text-slate-400">调试浏览器缓存</div>
                    <div className="text-sm font-bold font-mono text-slate-800 dark:text-white mt-0.5">
                      {storageUsage ? formatBytes(storageUsage.cdpProfileBytes) : '--'}
                    </div>
                    <div className="text-[10px] text-slate-400 mt-0.5">上限 32 MB</div>
                  </div>
                  <div className="bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 rounded-xl p-2.5">
                    <div className="text-[10px] text-slate-400">路线与收藏数据</div>
                    <div className="text-sm font-bold font-mono text-teal-700 dark:text-teal-300 mt-0.5">
                      {storageUsage ? formatBytes(storageUsage.userDataBytes) : '--'}
                    </div>
                    <div className="text-[10px] text-slate-400 mt-0.5">永久安全保留</div>
                  </div>
                </div>

                <div className="flex gap-2">
                  <button
                    type="button"
                    disabled={clearingStorage}
                    onClick={handleClearAppCache}
                    className="flex-1 py-1.5 rounded-xl bg-white dark:bg-slate-900 hover:bg-slate-100 dark:hover:bg-slate-700 border border-slate-200 dark:border-slate-700 text-xs font-semibold text-slate-700 dark:text-slate-200 flex items-center justify-center gap-1.5 disabled:opacity-50"
                  >
                    <Trash2 className="w-3.5 h-3.5 text-teal-600" /> 一键清理地图缓存
                  </button>
                  <button
                    type="button"
                    disabled={clearingStorage}
                    onClick={handleClearCdpProfile}
                    className="flex-1 py-1.5 rounded-xl bg-white dark:bg-slate-900 hover:bg-slate-100 dark:hover:bg-slate-700 border border-slate-200 dark:border-slate-700 text-xs font-semibold text-slate-700 dark:text-slate-200 flex items-center justify-center gap-1.5 disabled:opacity-50"
                  >
                    <Trash2 className="w-3.5 h-3.5 text-rose-500" /> 清理调试浏览器目录
                  </button>
                </div>

                {storageMsg && (
                  <div className="text-[11px] text-teal-700 dark:text-teal-300">{storageMsg}</div>
                )}
              </div>

              <div className="text-xs text-slate-500 dark:text-slate-400 leading-relaxed">
                仓库地址：
                <button
                  type="button"
                  onClick={() =>
                    window.electronAPI?.openExternal(
                      'https://github.com/Guhong-fks/virtual-positioning'
                    )
                  }
                  className="text-teal-700 dark:text-teal-300 underline ml-1"
                >
                  github.com/Guhong-fks/virtual-positioning
                </button>
              </div>
            </section>
          )}
        </div>

        {/* Footer */}
        <div className="px-5 py-3 border-t border-slate-200 dark:border-slate-800 flex items-center justify-between bg-slate-50 dark:bg-slate-900/90">
          <span className="text-[11px] text-rose-500 truncate max-w-md">
            {backendStatus.lastError || ''}
          </span>
          <div className="flex gap-2">
            <button
              type="button"
              onClick={onClose}
              className="px-4 py-1.5 rounded-xl bg-white dark:bg-slate-800 border border-slate-200 dark:border-slate-700 text-xs text-slate-600 dark:text-slate-300"
            >
              取消
            </button>
            <button
              type="button"
              onClick={() => {
                onSave(draft);
                onClose();
              }}
              className="px-4 py-1.5 rounded-xl bg-teal-700 hover:bg-teal-600 text-xs text-white font-bold"
            >
              保存并立即生效
            </button>
          </div>
        </div>
      </div>
    </div>
  );
};
