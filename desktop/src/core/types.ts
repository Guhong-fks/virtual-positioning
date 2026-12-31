export type CoordSystem = 'WGS84' | 'GCJ02' | 'BD09';

export type SpeedMode = 'walk' | 'run' | 'bike';

export type MapLayer = 'gaode' | 'gaode_sat' | 'osm' | 'dark';

export type ThemeMode = 'light' | 'dark';

export interface LatLngPoint {
  lat: number;
  lng: number;
  alt?: number;
}

export interface LocationState extends LatLngPoint {
  alt: number;
  bearing: number; // degrees, 0 = North, 90 = East
  speed: number; // m/s
  accuracy: number; // meters
  satellites: number;
  timestamp: number;
}

export interface SavedLocation {
  id: string;
  name: string;
  lat: number; // always stored in WGS84
  lng: number; // always stored in WGS84
  alt: number;
  favorite: boolean;
  pinned: boolean;
  groupName: string;
  createdAt: number;
}

export interface RoutePoint extends LatLngPoint {
  id: string;
  alt: number;
  name?: string;
}

export interface SavedRoute {
  id: string;
  name: string;
  points: RoutePoint[];
  totalDistance: number;
  favorite: boolean;
  pinned: boolean;
  groupName: string;
  createdAt: number;
}

export interface PoiItem {
  name: string;
  address: string;
  wgsLat: number;
  wgsLng: number;
  source: string;
}

export interface RouteSnapResult {
  ok: boolean;
  points: RoutePoint[];
  providerLabel: string;
  error?: string;
}

export interface AdbDevice {
  serial: string;
  state: string;
  model: string;
  isEmulator: boolean;
}

export interface UpdateCheckResult {
  status: 'update_available' | 'up_to_date' | 'private_repo' | 'error';
  currentVersion: string;
  latestVersion?: string;
  releaseUrl: string;
  downloadUrl?: string;
  releaseNotes?: string;
  message: string;
}

export interface StorageUsageInfo {
  appCacheBytes: number;
  cdpProfileBytes: number;
  userDataBytes: number;
}

export interface AppSettings {
  theme: ThemeMode;
  mapLayer: MapLayer;
  displayCoordSystem: CoordSystem;
  amapWebKey: string;

  // Core location & GNSS
  updateIntervalMs: number;
  defaultAlt: number;
  defaultBearing: number;
  accuracy: number;
  satellites: number;
  accuracyJitterEnabled: boolean;

  // Movement & drift
  walkSpeed: number;
  runSpeed: number;
  bikeSpeed: number;
  routeLoop: boolean;
  randomOffsetEnabled: boolean;
  latMaxOffsetMeters: number;
  lonMaxOffsetMeters: number;
  altRandomOffsetMeters: number;
  speedJitterPercent: number;

  // PC Output Backends
  nmeaTcpEnabled: boolean;
  nmeaTcpPort: number;
  nmeaUdpEnabled: boolean;
  nmeaUdpHost: string;
  nmeaUdpPort: number;
  cdpEnabled: boolean;
  cdpPort: number;
  localApiEnabled: boolean;
  localApiPort: number;
  adbEnabled: boolean;
  adbPath: string;
  adbTargetSerial: string;
}

export interface BackendStatus {
  nmeaTcpRunning: boolean;
  nmeaTcpClients: number;
  nmeaUdpActive: boolean;
  cdpConnected: boolean;
  cdpAttachedCount: number;
  cdpTargetTitles: string[];
  localApiRunning: boolean;
  localApiWsClients: number;
  adbEnabled: boolean;
  adbActiveSerial: string;
  adbLastSyncOk: boolean;
  lastError?: string;
}

export interface MiniHudState {
  isRunning: boolean;
  speedMode: SpeedMode;
  speedMps: number;
  walkSpeed: number;
  runSpeed: number;
  bikeSpeed: number;
  routeActive: boolean;
  routePlaying: boolean;
  routePaused: boolean;
  routeProgress: number;
  lat: number;
  lng: number;
  bearing: number;
  theme: ThemeMode;
}

export const DEFAULT_SETTINGS: AppSettings = {
  theme: 'light',
  mapLayer: 'gaode',
  displayCoordSystem: 'WGS84',
  amapWebKey: '',

  updateIntervalMs: 500,
  defaultAlt: 55,
  defaultBearing: 0,
  accuracy: 5,
  satellites: 12,
  accuracyJitterEnabled: true,

  walkSpeed: 1.2,
  runSpeed: 3.6,
  bikeSpeed: 10.0,
  routeLoop: false,
  randomOffsetEnabled: false,
  latMaxOffsetMeters: 3.0,
  lonMaxOffsetMeters: 3.0,
  altRandomOffsetMeters: 1.5,
  speedJitterPercent: 10,

  nmeaTcpEnabled: true,
  nmeaTcpPort: 10110,
  nmeaUdpEnabled: false,
  nmeaUdpHost: '127.0.0.1',
  nmeaUdpPort: 10111,
  cdpEnabled: true,
  cdpPort: 9222,
  localApiEnabled: true,
  localApiPort: 10112,
  adbEnabled: false,
  adbPath: '',
  adbTargetSerial: '',
};
