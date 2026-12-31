import * as fs from 'node:fs';
import * as path from 'node:path';
import * as net from 'node:net';
import * as dgram from 'node:dgram';
import * as http from 'node:http';
import { execFile, spawn } from 'node:child_process';
import WebSocket, { WebSocketServer } from 'ws';
import { convertCoord } from '../../src/core/coords';
import type {
  AdbDevice,
  AppSettings,
  BackendStatus,
  LocationState,
} from '../../src/core/types';

interface CdpTargetInfo {
  id: string;
  type: string;
  title: string;
  webSocketDebuggerUrl?: string;
}

export class OutputBackendsManager {
  private settings: AppSettings;
  private lastLocation: LocationState | null = null;
  private lastNmea: string[] = [];

  // 1. NMEA TCP & UDP
  private tcpServer: net.Server | null = null;
  private tcpClients = new Set<net.Socket>();
  private udpSocket: dgram.Socket | null = null;

  // 2. Multi-tab Chrome/Edge CDP
  private cdpSockets = new Map<string, { ws: WebSocket; title: string }>();
  private cdpMsgId = 1;
  private cdpScanTimer: NodeJS.Timeout | null = null;

  // 3. Local HTTP JSON + WebSocket telemetry server
  private apiServer: http.Server | null = null;
  private apiWss: WebSocketServer | null = null;
  private apiWsClients = new Set<WebSocket>();

  // 4. ADB Emulator Bridge
  private adbBusy = false;
  private adbLastPushMs = 0;
  private adbLastSyncOk = false;

  private lastError: string | undefined;

  constructor(initialSettings: AppSettings) {
    this.settings = { ...initialSettings };
  }

  public syncSettings(next: AppSettings): BackendStatus {
    const prev = this.settings;
    this.settings = { ...next };
    this.lastError = undefined;

    // NMEA TCP
    if (next.nmeaTcpEnabled) {
      if (!this.tcpServer?.listening || prev.nmeaTcpPort !== next.nmeaTcpPort) {
        this.startTcpServer(next.nmeaTcpPort);
      }
    } else {
      this.stopTcpServer();
    }

    // NMEA UDP
    if (next.nmeaUdpEnabled) {
      if (!this.udpSocket) {
        this.udpSocket = dgram.createSocket('udp4');
        this.udpSocket.on('error', (err) => {
          this.lastError = `NMEA UDP 错误: ${err.message}`;
        });
      }
    } else if (this.udpSocket) {
      try {
        this.udpSocket.close();
      } catch {
        // ignore
      }
      this.udpSocket = null;
    }

    // Local HTTP + WebSocket API
    if (next.localApiEnabled) {
      if (!this.apiServer?.listening || prev.localApiPort !== next.localApiPort) {
        this.startApiServer(next.localApiPort);
      }
    } else {
      this.stopApiServer();
    }

    // Multi-tab CDP scanner
    if (next.cdpEnabled) {
      if (prev.cdpPort !== next.cdpPort) {
        this.closeAllCdp();
      }
      this.ensureCdpScanner();
      this.refreshCdpTargets().catch(() => {});
    } else {
      this.stopCdpScanner();
      this.closeAllCdp();
    }

    return this.getStatus();
  }

  public pushLocation(loc: LocationState, nmeaSentences: string[]): BackendStatus {
    this.lastLocation = loc;
    this.lastNmea = nmeaSentences;
    const payload = `${nmeaSentences.join('\r\n')}\r\n`;

    // 1. NMEA TCP
    if (this.settings.nmeaTcpEnabled && this.tcpServer?.listening) {
      for (const client of this.tcpClients) {
        if (!client.destroyed) {
          client.write(payload);
        }
      }
    }

    // 2. NMEA UDP
    if (this.settings.nmeaUdpEnabled && this.udpSocket) {
      try {
        this.udpSocket.send(payload, this.settings.nmeaUdpPort, this.settings.nmeaUdpHost);
      } catch {
        // ignore transient send errors
      }
    }

    // 3. Multi-tab CDP
    if (this.settings.cdpEnabled) {
      for (const [id, entry] of this.cdpSockets.entries()) {
        if (entry.ws.readyState === WebSocket.OPEN) {
          entry.ws.send(
            JSON.stringify({
              id: this.cdpMsgId++,
              method: 'Emulation.setGeolocationOverride',
              params: {
                latitude: loc.lat,
                longitude: loc.lng,
                accuracy: loc.accuracy,
              },
            })
          );
        } else if (
          entry.ws.readyState === WebSocket.CLOSED ||
          entry.ws.readyState === WebSocket.CLOSING
        ) {
          this.cdpSockets.delete(id);
        }
      }
    }

    // 4. Local WebSocket API broadcast
    if (this.settings.localApiEnabled && this.apiWsClients.size > 0) {
      const frame = JSON.stringify(this.buildApiPayload(loc, nmeaSentences));
      for (const ws of this.apiWsClients) {
        if (ws.readyState === WebSocket.OPEN) {
          ws.send(frame);
        }
      }
    }

    // 5. ADB Emulator geo fix (throttled to avoid spawning overlapping processes)
    if (this.settings.adbEnabled && this.settings.adbTargetSerial) {
      const now = Date.now();
      if (!this.adbBusy && now - this.adbLastPushMs >= 350) {
        this.adbLastPushMs = now;
        this.pushAdbGeoFix(this.settings.adbTargetSerial, loc);
      }
    }

    return this.getStatus();
  }

  public getStatus(): BackendStatus {
    const titles: string[] = [];
    for (const entry of this.cdpSockets.values()) {
      if (entry.ws.readyState === WebSocket.OPEN) {
        titles.push(entry.title || '浏览器标签页');
      }
    }
    return {
      nmeaTcpRunning: Boolean(this.tcpServer?.listening),
      nmeaTcpClients: this.tcpClients.size,
      nmeaUdpActive: Boolean(this.udpSocket && this.settings.nmeaUdpEnabled),
      cdpConnected: titles.length > 0,
      cdpAttachedCount: titles.length,
      cdpTargetTitles: titles,
      localApiRunning: Boolean(this.apiServer?.listening),
      localApiWsClients: this.apiWsClients.size,
      adbEnabled: this.settings.adbEnabled,
      adbActiveSerial: this.settings.adbTargetSerial,
      adbLastSyncOk: this.adbLastSyncOk,
      lastError: this.lastError,
    };
  }

  public async reconnectCdp(): Promise<BackendStatus> {
    this.closeAllCdp();
    await this.refreshCdpTargets(true);
    return this.getStatus();
  }

  public disconnectCdp(): void {
    this.closeAllCdp();
  }

  public launchCdpBrowser(userDataDir: string, targetUrl?: string): { ok: boolean; error?: string } {
    const exe = this.findWindowsBrowser();
    if (!exe) {
      return { ok: false, error: '未在本机找到 Chrome 或 Edge 浏览器' };
    }
    const profileDir = path.join(userDataDir, 'cdp-browser-profile');
    fs.mkdirSync(profileDir, { recursive: true });
    const url = targetUrl || 'https://www.amap.com';
    const child = spawn(
      exe,
      [
        `--remote-debugging-port=${this.settings.cdpPort}`,
        `--user-data-dir=${profileDir}`,
        '--disk-cache-size=33554432',
        '--media-cache-size=16777216',
        '--no-first-run',
        url,
      ],
      { detached: true, stdio: 'ignore' }
    );
    child.unref();
    setTimeout(() => {
      this.refreshCdpTargets().catch(() => {});
    }, 1800);
    return { ok: true };
  }

  public async listAdbDevices(): Promise<{ devices: AdbDevice[]; adbFound: boolean; error?: string }> {
    const adbExe = this.resolveAdbExecutable();
    if (!adbExe) {
      return {
        devices: [],
        adbFound: false,
        error: '未找到 adb，可在设置中手动指定 adb.exe 路径',
      };
    }

    return new Promise((resolve) => {
      execFile(adbExe, ['devices', '-l'], { timeout: 5000 }, (err, stdout) => {
        if (err) {
          resolve({
            devices: [],
            adbFound: true,
            error: `ADB 执行失败: ${err.message}`,
          });
          return;
        }
        const devices: AdbDevice[] = [];
        for (const rawLine of stdout.split(/\r?\n/)) {
          const line = rawLine.trim();
          if (!line || line.startsWith('List of devices') || line.startsWith('*')) continue;
          const parts = line.split(/\s+/);
          if (parts.length < 2) continue;
          const serial = parts[0];
          const state = parts[1];
          const modelMatch = /model:([^\s]+)/.exec(line);
          const model = modelMatch ? modelMatch[1] : serial;
          const isEmulator = serial.startsWith('emulator-');
          devices.push({ serial, state, model, isEmulator });
        }
        resolve({ devices, adbFound: true });
      });
    });
  }

  public destroy(): void {
    this.stopTcpServer();
    if (this.udpSocket) {
      try {
        this.udpSocket.close();
      } catch {
        // ignore
      }
      this.udpSocket = null;
    }
    this.stopCdpScanner();
    this.closeAllCdp();
    this.stopApiServer();
  }

  private buildApiPayload(loc: LocationState, nmea: string[]) {
    const gcj = convertCoord(loc.lng, loc.lat, 'WGS84', 'GCJ02');
    const bd = convertCoord(loc.lng, loc.lat, 'WGS84', 'BD09');
    return {
      wgs84: { lat: loc.lat, lng: loc.lng },
      gcj02: { lat: gcj.lat, lng: gcj.lng },
      bd09: { lat: bd.lat, lng: bd.lng },
      altitude: loc.alt,
      bearing: loc.bearing,
      speed: loc.speed,
      accuracy: loc.accuracy,
      satellites: loc.satellites,
      timestamp: loc.timestamp,
      nmea,
    };
  }

  private startTcpServer(port: number): void {
    this.stopTcpServer();
    this.tcpServer = net.createServer((socket) => {
      this.tcpClients.add(socket);
      socket.on('close', () => this.tcpClients.delete(socket));
      socket.on('error', () => this.tcpClients.delete(socket));
    });
    this.tcpServer.on('error', (err) => {
      this.lastError = `NMEA TCP 错误: ${err.message}`;
    });
    this.tcpServer.listen(port, '127.0.0.1');
  }

  private stopTcpServer(): void {
    for (const c of this.tcpClients) c.destroy();
    this.tcpClients.clear();
    if (this.tcpServer) {
      this.tcpServer.close();
      this.tcpServer = null;
    }
  }

  private startApiServer(port: number): void {
    this.stopApiServer();
    this.apiServer = http.createServer((req, res) => {
      res.setHeader('Access-Control-Allow-Origin', '*');
      res.setHeader('Content-Type', 'application/json; charset=utf-8');
      if (req.url === '/api/health') {
        res.end(JSON.stringify({ ok: true, status: this.getStatus() }));
        return;
      }
      if (req.url === '/api/location' || req.url === '/') {
        if (!this.lastLocation) {
          res.statusCode = 503;
          res.end(JSON.stringify({ ok: false, error: '尚无定位数据' }));
          return;
        }
        res.end(JSON.stringify(this.buildApiPayload(this.lastLocation, this.lastNmea)));
        return;
      }
      res.statusCode = 404;
      res.end(JSON.stringify({ ok: false, error: 'Not Found' }));
    });

    this.apiWss = new WebSocketServer({ server: this.apiServer });
    this.apiWss.on('connection', (ws) => {
      this.apiWsClients.add(ws);
      if (this.lastLocation) {
        ws.send(JSON.stringify(this.buildApiPayload(this.lastLocation, this.lastNmea)));
      }
      ws.on('close', () => this.apiWsClients.delete(ws));
      ws.on('error', () => this.apiWsClients.delete(ws));
    });

    this.apiServer.on('error', (err) => {
      this.lastError = `本地 API 端口错误: ${err.message}`;
    });
    this.apiServer.listen(port, '127.0.0.1');
  }

  private stopApiServer(): void {
    for (const ws of this.apiWsClients) {
      try {
        ws.close();
      } catch {
        // ignore
      }
    }
    this.apiWsClients.clear();
    if (this.apiWss) {
      this.apiWss.close();
      this.apiWss = null;
    }
    if (this.apiServer) {
      this.apiServer.close();
      this.apiServer = null;
    }
  }

  private ensureCdpScanner(): void {
    if (this.cdpScanTimer) return;
    this.cdpScanTimer = setInterval(() => {
      if (this.settings.cdpEnabled) {
        this.refreshCdpTargets().catch(() => {});
      }
    }, 4000);
  }

  private stopCdpScanner(): void {
    if (this.cdpScanTimer) {
      clearInterval(this.cdpScanTimer);
      this.cdpScanTimer = null;
    }
  }

  private closeAllCdp(): void {
    for (const entry of this.cdpSockets.values()) {
      try {
        entry.ws.close();
      } catch {
        // ignore
      }
    }
    this.cdpSockets.clear();
  }

  private fetchLocalJson<T>(url: string): Promise<T> {
    return new Promise((resolve, reject) => {
      const req = http.get(url, { timeout: 1800 }, (res) => {
        let data = '';
        res.on('data', (chunk) => (data += chunk));
        res.on('end', () => {
          try {
            resolve(JSON.parse(data) as T);
          } catch (err) {
            reject(err);
          }
        });
      });
      req.on('error', reject);
      req.on('timeout', () => {
        req.destroy();
        reject(new Error('CDP 请求超时'));
      });
    });
  }

  private async refreshCdpTargets(reportError = false): Promise<void> {
    try {
      const targets = await this.fetchLocalJson<CdpTargetInfo[]>(
        `http://127.0.0.1:${this.settings.cdpPort}/json`
      );
      const activeIds = new Set<string>();
      for (const t of targets) {
        if (t.type !== 'page' || !t.webSocketDebuggerUrl) continue;
        activeIds.add(t.id);
        const existing = this.cdpSockets.get(t.id);
        if (existing) {
          existing.title = t.title || existing.title;
          if (
            existing.ws.readyState === WebSocket.OPEN ||
            existing.ws.readyState === WebSocket.CONNECTING
          ) {
            continue;
          }
        }
        const ws = new WebSocket(t.webSocketDebuggerUrl);
        this.cdpSockets.set(t.id, { ws, title: t.title || '浏览器标签页' });
        ws.on('open', () => {
          this.lastError = undefined;
          if (this.lastLocation) {
            ws.send(
              JSON.stringify({
                id: this.cdpMsgId++,
                method: 'Emulation.setGeolocationOverride',
                params: {
                  latitude: this.lastLocation.lat,
                  longitude: this.lastLocation.lng,
                  accuracy: this.lastLocation.accuracy,
                },
              })
            );
          }
        });
        ws.on('close', () => this.cdpSockets.delete(t.id));
        ws.on('error', () => this.cdpSockets.delete(t.id));
      }

      // Clean up tabs that closed
      for (const [id, entry] of this.cdpSockets.entries()) {
        if (!activeIds.has(id)) {
          try {
            entry.ws.close();
          } catch {
            // ignore
          }
          this.cdpSockets.delete(id);
        }
      }
    } catch (err) {
      if (reportError) {
        this.lastError = `CDP 未连接 (${err instanceof Error ? err.message : String(err)})`;
      }
    }
  }

  private resolveAdbExecutable(): string | null {
    const candidates: string[] = [];
    if (this.settings.adbPath.trim()) candidates.push(this.settings.adbPath.trim());
    if (process.env.ANDROID_HOME) {
      candidates.push(path.join(process.env.ANDROID_HOME, 'platform-tools', 'adb.exe'));
    }
    if (process.env.ANDROID_SDK_ROOT) {
      candidates.push(path.join(process.env.ANDROID_SDK_ROOT, 'platform-tools', 'adb.exe'));
    }
    candidates.push('C:\\Android\\platform-tools\\adb.exe');
    if (process.env.LOCALAPPDATA) {
      candidates.push(
        path.join(process.env.LOCALAPPDATA, 'Android', 'Sdk', 'platform-tools', 'adb.exe')
      );
    }
    for (const exe of candidates) {
      if (exe && fs.existsSync(exe)) return exe;
    }
    return 'adb';
  }

  private pushAdbGeoFix(serial: string, loc: LocationState): void {
    if (!serial.startsWith('emulator-')) {
      this.adbLastSyncOk = false;
      return;
    }
    const adbExe = this.resolveAdbExecutable();
    if (!adbExe) return;
    this.adbBusy = true;
    execFile(
      adbExe,
      [
        '-s',
        serial,
        'emu',
        'geo',
        'fix',
        loc.lng.toFixed(6),
        loc.lat.toFixed(6),
        loc.alt.toFixed(1),
      ],
      { timeout: 2500 },
      (err) => {
        this.adbBusy = false;
        this.adbLastSyncOk = !err;
        if (err) {
          this.lastError = `ADB 模拟器同步失败: ${err.message}`;
        }
      }
    );
  }

  private findWindowsBrowser(): string | null {
    const candidates = [
      path.join(
        process.env['ProgramFiles'] || 'C:\\Program Files',
        'Google\\Chrome\\Application\\chrome.exe'
      ),
      path.join(
        process.env['ProgramFiles(x86)'] || 'C:\\Program Files (x86)',
        'Google\\Chrome\\Application\\chrome.exe'
      ),
      path.join(process.env['LocalAppData'] || '', 'Google\\Chrome\\Application\\chrome.exe'),
      path.join(
        process.env['ProgramFiles(x86)'] || 'C:\\Program Files (x86)',
        'Microsoft\\Edge\\Application\\msedge.exe'
      ),
      path.join(
        process.env['ProgramFiles'] || 'C:\\Program Files',
        'Microsoft\\Edge\\Application\\msedge.exe'
      ),
    ];
    for (const exe of candidates) {
      if (exe && fs.existsSync(exe)) return exe;
    }
    return null;
  }
}
