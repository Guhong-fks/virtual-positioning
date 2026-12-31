import { app, BrowserWindow, dialog, ipcMain, Menu, nativeImage, session, shell, Tray } from 'electron';
import * as path from 'node:path';
import * as fs from 'node:fs';
import {
  DEFAULT_SETTINGS,
  type AppSettings,
  type LocationState,
  type MiniHudState,
  type RoutePoint,
  type SavedLocation,
  type SavedRoute,
  type SpeedMode,
  type StorageUsageInfo,
} from '../src/core/types';
import { OutputBackendsManager } from './services/backends';
import {
  checkGithubUpdate,
  reverseGeocode,
  searchPoi,
  snapRouteToRoad,
} from './services/network';

let mainWindow: BrowserWindow | null = null;
let miniHudWindow: BrowserWindow | null = null;
let tray: Tray | null = null;
let isQuitting = false;
let latestHudState: MiniHudState | null = null;

let currentSettings: AppSettings = { ...DEFAULT_SETTINGS };
let backends: OutputBackendsManager;

// 限制 Electron 内置 Chromium 地图/HTTP 磁盘缓存上限为 20 MB，防止长期使用后缓存无限膨胀
const DESKTOP_DISK_CACHE_LIMIT_BYTES = 20 * 1024 * 1024;
app.commandLine.appendSwitch('disk-cache-size', String(DESKTOP_DISK_CACHE_LIMIT_BYTES));

function getPathSizeBytes(targetPath: string): number {
  try {
    if (!fs.existsSync(targetPath)) return 0;
    const stat = fs.lstatSync(targetPath);
    if (stat.isFile()) return stat.size;
    if (!stat.isDirectory()) return 0;
    let sum = 0;
    for (const entry of fs.readdirSync(targetPath)) {
      sum += getPathSizeBytes(path.join(targetPath, entry));
    }
    return sum;
  } catch {
    return 0;
  }
}

function getStorageUsage(): StorageUsageInfo {
  const userData = app.getPath('userData');
  const cacheDirs = ['Cache', 'Code Cache', 'GPUCache', 'DawnGraphiteCache', 'DawnWebGPUCache'];
  let appCacheBytes = 0;
  for (const dir of cacheDirs) {
    appCacheBytes += getPathSizeBytes(path.join(userData, dir));
  }
  const cdpProfileBytes = getPathSizeBytes(path.join(userData, 'cdp-browser-profile'));
  const userDataBytes = getPathSizeBytes(getStorePath());
  return { appCacheBytes, cdpProfileBytes, userDataBytes };
}

function getStorePath(): string {
  return path.join(app.getPath('userData'), 'lumiloc-desktop-store.json');
}

function getLegacyStorePath(): string {
  return path.join(app.getPath('userData'), 'gogogo-pc-store.json');
}

function normalizeLocations(raw: unknown): SavedLocation[] {
  if (!Array.isArray(raw)) return [];
  return raw.map((item, idx) => ({
    id: String(item.id || `loc-${idx}`),
    name: String(item.name || '未命名位置'),
    lat: Number(item.lat) || 39.908722,
    lng: Number(item.lng) || 116.397499,
    alt: Number.isFinite(Number(item.alt)) ? Number(item.alt) : 55,
    favorite: Boolean(item.favorite),
    pinned: Boolean(item.pinned),
    groupName: typeof item.groupName === 'string' ? item.groupName : String(item.group || ''),
    createdAt: Number(item.createdAt) || Date.now(),
  }));
}

function normalizeRoutes(raw: unknown): SavedRoute[] {
  if (!Array.isArray(raw)) return [];
  return raw.map((item, idx) => {
    const pts: RoutePoint[] = Array.isArray(item.points)
      ? item.points.map((p: Partial<RoutePoint>, pIdx: number) => ({
          id: String(p.id || `wp-${idx}-${pIdx}`),
          lat: Number(p.lat) || 0,
          lng: Number(p.lng) || 0,
          alt: Number.isFinite(Number(p.alt)) ? Number(p.alt) : 55,
          name: p.name,
        }))
      : [];
    return {
      id: String(item.id || `route-${idx}`),
      name: String(item.name || '未命名路线'),
      points: pts,
      totalDistance: Number(item.totalDistance) || 0,
      favorite: Boolean(item.favorite),
      pinned: Boolean(item.pinned),
      groupName: typeof item.groupName === 'string' ? item.groupName : '',
      createdAt: Number(item.createdAt) || Date.now(),
    };
  });
}

function readStore(): {
  locations: SavedLocation[];
  routes: SavedRoute[];
  settings: AppSettings | null;
} {
  try {
    let file = getStorePath();
    if (!fs.existsSync(file) && fs.existsSync(getLegacyStorePath())) {
      file = getLegacyStorePath();
    }
    if (!fs.existsSync(file)) {
      return { locations: [], routes: [], settings: null };
    }
    const raw = fs.readFileSync(file, 'utf-8');
    const parsed = JSON.parse(raw);
    return {
      locations: normalizeLocations(parsed.locations),
      routes: normalizeRoutes(parsed.routes),
      settings: parsed.settings ? { ...DEFAULT_SETTINGS, ...parsed.settings } : null,
    };
  } catch {
    return { locations: [], routes: [], settings: null };
  }
}

function writeStore(patch: {
  locations?: SavedLocation[];
  routes?: SavedRoute[];
  settings?: AppSettings;
}): void {
  const current = readStore();
  const next = {
    locations: patch.locations ?? current.locations,
    routes: patch.routes ?? current.routes,
    settings: patch.settings ?? current.settings,
  };
  fs.mkdirSync(path.dirname(getStorePath()), { recursive: true });
  fs.writeFileSync(getStorePath(), JSON.stringify(next, null, 2), 'utf-8');
}

function getAppIconPath(): string | undefined {
  const candidates = [
    path.join(__dirname, '../../build/icon.png'),
    path.join(process.resourcesPath || '', 'build/icon.png'),
    path.join(app.getAppPath(), 'build/icon.png'),
  ];
  for (const p of candidates) {
    if (p && fs.existsSync(p)) return p;
  }
  return undefined;
}

function loadPage(win: BrowserWindow, query = ''): void {
  if (process.env.VITE_DEV_SERVER_URL) {
    win.loadURL(`${process.env.VITE_DEV_SERVER_URL}${query}`).catch(() => {});
    return;
  }
  const indexHtml = path.join(__dirname, '../../dist/index.html');
  if (fs.existsSync(indexHtml)) {
    win.loadFile(indexHtml, query ? { search: query.replace(/^\?/, '') } : undefined).catch(() => {});
  } else {
    win.loadURL(`http://localhost:5173${query}`).catch(() => {});
  }
}

function createMainWindow(): void {
  const iconPath = getAppIconPath();
  mainWindow = new BrowserWindow({
    width: 1380,
    height: 860,
    minWidth: 1080,
    minHeight: 700,
    title: 'LumiLoc Desktop · 浮光虚拟定位',
    icon: iconPath,
    autoHideMenuBar: true,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
    },
  });

  loadPage(mainWindow);

  mainWindow.on('closed', () => {
    mainWindow = null;
    if (miniHudWindow && !miniHudWindow.isDestroyed()) {
      miniHudWindow.close();
    }
  });
}

function toggleMiniHudWindow(): boolean {
  if (miniHudWindow && !miniHudWindow.isDestroyed()) {
    miniHudWindow.close();
    miniHudWindow = null;
    return false;
  }

  miniHudWindow = new BrowserWindow({
    width: 244,
    height: 332,
    frame: false,
    transparent: true,
    resizable: false,
    alwaysOnTop: true,
    skipTaskbar: true,
    hasShadow: false,
    title: 'LumiLoc 迷你悬浮摇杆',
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
    },
  });
  miniHudWindow.setAlwaysOnTop(true, 'floating');
  loadPage(miniHudWindow, '?mode=hud');

  miniHudWindow.webContents.on('did-finish-load', () => {
    if (latestHudState && miniHudWindow && !miniHudWindow.isDestroyed()) {
      miniHudWindow.webContents.send('hud:state', latestHudState);
    }
  });
  miniHudWindow.on('closed', () => {
    miniHudWindow = null;
  });
  return true;
}

function initTray(): void {
  const iconPath = getAppIconPath();
  if (!iconPath) return;
  try {
    const icon = nativeImage.createFromPath(iconPath).resize({ width: 16, height: 16 });
    tray = new Tray(icon);
    tray.setToolTip('LumiLoc Desktop · 浮光虚拟定位');
    const menu = Menu.buildFromTemplate([
      {
        label: '显示主窗口',
        click: () => {
          if (mainWindow) {
            mainWindow.show();
            mainWindow.focus();
          }
        },
      },
      {
        label: '打开 / 关闭迷你悬浮窗',
        click: () => toggleMiniHudWindow(),
      },
      { type: 'separator' },
      {
        label: '退出 LumiLoc Desktop',
        click: () => {
          isQuitting = true;
          app.quit();
        },
      },
    ]);
    tray.setContextMenu(menu);
    tray.on('double-click', () => {
      if (mainWindow) {
        mainWindow.show();
        mainWindow.focus();
      }
    });
  } catch {
    // Tray optional
  }
}

app.whenReady().then(() => {
  const stored = readStore();
  if (stored.settings) {
    currentSettings = { ...DEFAULT_SETTINGS, ...stored.settings };
  }
  backends = new OutputBackendsManager(currentSettings);
  backends.syncSettings(currentSettings);

  createMainWindow();
  initTray();

  ipcMain.handle('store:load', () => readStore());
  ipcMain.handle('store:save', (_e, payload) => writeStore(payload));

  ipcMain.handle('settings:update', (_e, settings: AppSettings) => {
    currentSettings = { ...DEFAULT_SETTINGS, ...settings };
    writeStore({ settings: currentSettings });
    return backends.syncSettings(currentSettings);
  });

  ipcMain.handle('backend:status', () => backends.getStatus());

  ipcMain.handle('location:update', (_e, loc: LocationState, nmeaSentences: string[]) => {
    return backends.pushLocation(loc, nmeaSentences);
  });

  ipcMain.handle('cdp:reconnect', () => backends.reconnectCdp());
  ipcMain.handle('cdp:launch', (_e, targetUrl?: string) =>
    backends.launchCdpBrowser(app.getPath('userData'), targetUrl)
  );
  ipcMain.handle('adb:devices', () => backends.listAdbDevices());

  ipcMain.handle('net:search', (_e, query: string, amapKey: string) => searchPoi(query, amapKey));
  ipcMain.handle('net:regeo', (_e, lat: number, lng: number, amapKey: string) =>
    reverseGeocode(lat, lng, amapKey)
  );
  ipcMain.handle('net:snap', (_e, points: RoutePoint[], speedMode: SpeedMode, amapKey: string) =>
    snapRouteToRoad(points, speedMode, amapKey)
  );

  ipcMain.handle('app:version', () => app.getVersion());
  ipcMain.handle('app:checkUpdate', () => checkGithubUpdate(app.getVersion()));
  ipcMain.handle('storage:usage', () => getStorageUsage());
  ipcMain.handle('storage:clearAppCache', async () => {
    const before = getStorageUsage().appCacheBytes;
    await session.defaultSession.clearCache();
    try {
      await session.defaultSession.clearStorageData({
        storages: ['cachestorage', 'shadercache'],
      });
    } catch {
      // ignore optional storage clear failures
    }
    const usage = getStorageUsage();
    return { freedBytes: Math.max(0, before - usage.appCacheBytes), usage };
  });
  ipcMain.handle('storage:clearCdpProfile', () => {
    const before = getStorageUsage().cdpProfileBytes;
    const profileDir = path.join(app.getPath('userData'), 'cdp-browser-profile');
    backends.disconnectCdp();
    if (!fs.existsSync(profileDir)) {
      return { ok: true, freedBytes: 0, usage: getStorageUsage() };
    }
    try {
      fs.rmSync(profileDir, { recursive: true, force: true });
      const usage = getStorageUsage();
      return { ok: true, freedBytes: Math.max(0, before - usage.cdpProfileBytes), usage };
    } catch {
      return {
        ok: false,
        freedBytes: 0,
        usage: getStorageUsage(),
        error: '请先关闭已打开的调试浏览器窗口，再清理调试浏览器缓存',
      };
    }
  });
  ipcMain.handle('app:openExternal', (_e, url: string) => {
    if (/^https?:\/\//i.test(url)) {
      return shell.openExternal(url);
    }
    return Promise.resolve();
  });

  ipcMain.handle('gpx:open', async () => {
    const res = await dialog.showOpenDialog({
      title: '导入 GPX 轨迹',
      filters: [{ name: 'GPX Files', extensions: ['gpx', 'xml'] }],
      properties: ['openFile'],
    });
    if (res.canceled || res.filePaths.length === 0) return { canceled: true };
    const filePath = res.filePaths[0];
    const content = fs.readFileSync(filePath, 'utf-8');
    return {
      canceled: false,
      content,
      name: path.basename(filePath, path.extname(filePath)),
    };
  });

  ipcMain.handle('gpx:save', async (_e, content: string, defaultName: string) => {
    const res = await dialog.showSaveDialog({
      title: '导出 GPX 轨迹',
      defaultPath: `${defaultName}.gpx`,
      filters: [{ name: 'GPX Files', extensions: ['gpx'] }],
    });
    if (res.canceled || !res.filePath) return { canceled: true };
    fs.writeFileSync(res.filePath, content, 'utf-8');
    return { canceled: false, filePath: res.filePath };
  });

  ipcMain.handle('hud:toggle', () => toggleMiniHudWindow());
  ipcMain.handle('hud:isOpen', () => Boolean(miniHudWindow && !miniHudWindow.isDestroyed()));

  ipcMain.on('hud:syncState', (_e, state: MiniHudState) => {
    latestHudState = state;
    if (miniHudWindow && !miniHudWindow.isDestroyed()) {
      miniHudWindow.webContents.send('hud:state', state);
    }
  });

  ipcMain.on('hud:action', (_e, action) => {
    if (action?.type === 'closeHud') {
      if (miniHudWindow && !miniHudWindow.isDestroyed()) {
        miniHudWindow.close();
        miniHudWindow = null;
      }
      return;
    }
    if (action?.type === 'focusMain') {
      if (mainWindow && !mainWindow.isDestroyed()) {
        mainWindow.show();
        mainWindow.focus();
      }
      return;
    }
    if (mainWindow && !mainWindow.isDestroyed()) {
      mainWindow.webContents.send('hud:action', action);
    }
  });
});

app.on('before-quit', () => {
  isQuitting = true;
});

app.on('window-all-closed', () => {
  if (!isQuitting && tray) {
    // Allow clean quit anyway on Windows when main window closes
  }
  backends?.destroy();
  if (tray) {
    tray.destroy();
    tray = null;
  }
  if (process.platform !== 'darwin') app.quit();
});
