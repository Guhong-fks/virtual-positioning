import { contextBridge, ipcRenderer } from 'electron';
import type {
  AdbDevice,
  AppSettings,
  BackendStatus,
  LocationState,
  MiniHudState,
  PoiItem,
  RoutePoint,
  RouteSnapResult,
  SavedLocation,
  SavedRoute,
  SpeedMode,
  StorageUsageInfo,
  UpdateCheckResult,
} from '../src/core/types';

export type HudAction =
  | { type: 'setSpeedMode'; mode: SpeedMode }
  | { type: 'toggleRoutePause' }
  | { type: 'toggleRunning' }
  | { type: 'joystickVector'; bearing: number | null; factor: number }
  | { type: 'focusMain' }
  | { type: 'closeHud' };

export interface ElectronAPI {
  pushLocation: (loc: LocationState, nmeaSentences: string[]) => Promise<BackendStatus>;
  getStatus: () => Promise<BackendStatus>;
  updateSettings: (settings: AppSettings) => Promise<BackendStatus>;
  launchCdpBrowser: (url?: string) => Promise<{ ok: boolean; error?: string }>;
  reconnectCdp: () => Promise<BackendStatus>;
  listAdbDevices: () => Promise<{ devices: AdbDevice[]; adbFound: boolean; error?: string }>;
  searchPoi: (query: string, amapKey: string) => Promise<PoiItem[]>;
  reverseGeocode: (lat: number, lng: number, amapKey: string) => Promise<string | null>;
  snapToRoad: (
    points: RoutePoint[],
    speedMode: SpeedMode,
    amapKey: string
  ) => Promise<RouteSnapResult>;
  checkUpdate: () => Promise<UpdateCheckResult>;
  getStorageUsage: () => Promise<StorageUsageInfo>;
  clearAppCache: () => Promise<{ freedBytes: number; usage: StorageUsageInfo }>;
  clearCdpProfile: () => Promise<{
    ok: boolean;
    freedBytes: number;
    usage: StorageUsageInfo;
    error?: string;
  }>;
  openExternal: (url: string) => Promise<void>;
  getAppVersion: () => Promise<string>;
  loadData: () => Promise<{
    locations: SavedLocation[];
    routes: SavedRoute[];
    settings: AppSettings | null;
  }>;
  saveData: (payload: {
    locations?: SavedLocation[];
    routes?: SavedRoute[];
    settings?: AppSettings;
  }) => Promise<void>;
  openGpxFile: () => Promise<{ canceled: boolean; content?: string; name?: string }>;
  saveGpxFile: (
    content: string,
    defaultName: string
  ) => Promise<{ canceled: boolean; filePath?: string }>;
  toggleMiniHud: () => Promise<boolean>;
  isMiniHudOpen: () => Promise<boolean>;
  syncMiniHudState: (state: MiniHudState) => void;
  sendHudAction: (action: HudAction) => void;
  onMiniHudState: (cb: (state: MiniHudState) => void) => () => void;
  onHudAction: (cb: (action: HudAction) => void) => () => void;
}

const api: ElectronAPI = {
  pushLocation: (loc, nmeaSentences) => ipcRenderer.invoke('location:update', loc, nmeaSentences),
  getStatus: () => ipcRenderer.invoke('backend:status'),
  updateSettings: (settings) => ipcRenderer.invoke('settings:update', settings),
  launchCdpBrowser: (url) => ipcRenderer.invoke('cdp:launch', url),
  reconnectCdp: () => ipcRenderer.invoke('cdp:reconnect'),
  listAdbDevices: () => ipcRenderer.invoke('adb:devices'),
  searchPoi: (query, amapKey) => ipcRenderer.invoke('net:search', query, amapKey),
  reverseGeocode: (lat, lng, amapKey) => ipcRenderer.invoke('net:regeo', lat, lng, amapKey),
  snapToRoad: (points, speedMode, amapKey) =>
    ipcRenderer.invoke('net:snap', points, speedMode, amapKey),
  checkUpdate: () => ipcRenderer.invoke('app:checkUpdate'),
  getStorageUsage: () => ipcRenderer.invoke('storage:usage'),
  clearAppCache: () => ipcRenderer.invoke('storage:clearAppCache'),
  clearCdpProfile: () => ipcRenderer.invoke('storage:clearCdpProfile'),
  openExternal: (url) => ipcRenderer.invoke('app:openExternal', url),
  getAppVersion: () => ipcRenderer.invoke('app:version'),
  loadData: () => ipcRenderer.invoke('store:load'),
  saveData: (payload) => ipcRenderer.invoke('store:save', payload),
  openGpxFile: () => ipcRenderer.invoke('gpx:open'),
  saveGpxFile: (content, defaultName) => ipcRenderer.invoke('gpx:save', content, defaultName),
  toggleMiniHud: () => ipcRenderer.invoke('hud:toggle'),
  isMiniHudOpen: () => ipcRenderer.invoke('hud:isOpen'),
  syncMiniHudState: (state) => ipcRenderer.send('hud:syncState', state),
  sendHudAction: (action) => ipcRenderer.send('hud:action', action),
  onMiniHudState: (cb) => {
    const handler = (_e: Electron.IpcRendererEvent, state: MiniHudState) => cb(state);
    ipcRenderer.on('hud:state', handler);
    return () => ipcRenderer.removeListener('hud:state', handler);
  },
  onHudAction: (cb) => {
    const handler = (_e: Electron.IpcRendererEvent, action: HudAction) => cb(action);
    ipcRenderer.on('hud:action', handler);
    return () => ipcRenderer.removeListener('hud:action', handler);
  },
};

contextBridge.exposeInMainWorld('electronAPI', api);
