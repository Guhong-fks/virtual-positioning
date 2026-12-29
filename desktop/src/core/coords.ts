import type { CoordSystem, LatLngPoint } from './types';

const PI = Math.PI;
const A = 6378245.0;
const EE = 0.00669342162296594323;
const X_PI = (PI * 3000.0) / 180.0;
const EARTH_RADIUS_M = 6371000;

/**
 * 判断坐标是否在中国大陆范围外（境外坐标不做 GCJ-02/BD-09 偏移）
 */
export function outOfChina(lng: number, lat: number): boolean {
  return lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271;
}

function transformLat(x: number, y: number): number {
  let ret =
    -100.0 +
    2.0 * x +
    3.0 * y +
    0.2 * y * y +
    0.1 * x * y +
    0.2 * Math.sqrt(Math.abs(x));
  ret += ((20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0) / 3.0;
  ret += ((20.0 * Math.sin(y * PI) + 40.0 * Math.sin((y / 3.0) * PI)) * 2.0) / 3.0;
  ret += ((160.0 * Math.sin((y / 12.0) * PI) + 320 * Math.sin((y * PI) / 30.0)) * 2.0) / 3.0;
  return ret;
}

function transformLng(x: number, y: number): number {
  let ret =
    300.0 +
    x +
    2.0 * y +
    0.1 * x * x +
    0.1 * x * y +
    0.1 * Math.sqrt(Math.abs(x));
  ret += ((20.0 * Math.sin(6.0 * x * PI) + 20.0 * Math.sin(2.0 * x * PI)) * 2.0) / 3.0;
  ret += ((20.0 * Math.sin(x * PI) + 40.0 * Math.sin((x / 3.0) * PI)) * 2.0) / 3.0;
  ret += ((150.0 * Math.sin((x / 12.0) * PI) + 300.0 * Math.sin((x / 30.0) * PI)) * 2.0) / 3.0;
  return ret;
}

export function wgs84ToGcj02(lng: number, lat: number): LatLngPoint {
  if (outOfChina(lng, lat)) return { lng, lat };
  let dlat = transformLat(lng - 105.0, lat - 35.0);
  let dlng = transformLng(lng - 105.0, lat - 35.0);
  const radlat = (lat / 180.0) * PI;
  let magic = Math.sin(radlat);
  magic = 1 - EE * magic * magic;
  const sqrtmagic = Math.sqrt(magic);
  dlat = (dlat * 180.0) / (((A * (1 - EE)) / (magic * sqrtmagic)) * PI);
  dlng = (dlng * 180.0) / ((A / sqrtmagic) * Math.cos(radlat) * PI);
  return { lng: lng + dlng, lat: lat + dlat };
}

/**
 * GCJ-02 -> WGS84 迭代精确反解（4 次迭代可达亚厘米级精度，与 Android 端 MapUtils 完全一致）
 */
export function gcj02ToWgs84(lng: number, lat: number): LatLngPoint {
  if (outOfChina(lng, lat)) return { lng, lat };
  let wgsLng = lng;
  let wgsLat = lat;
  for (let i = 0; i < 4; i++) {
    const gcj = wgs84ToGcj02(wgsLng, wgsLat);
    const dLng = gcj.lng - lng;
    const dLat = gcj.lat - lat;
    wgsLng -= dLng;
    wgsLat -= dLat;
    if (Math.abs(dLng) < 1e-9 && Math.abs(dLat) < 1e-9) {
      break;
    }
  }
  return { lng: wgsLng, lat: wgsLat };
}

export function gcj02ToBd09(lng: number, lat: number): LatLngPoint {
  if (outOfChina(lng, lat)) return { lng, lat };
  const z = Math.sqrt(lng * lng + lat * lat) + 0.00002 * Math.sin(lat * X_PI);
  const theta = Math.atan2(lat, lng) + 0.000003 * Math.cos(lng * X_PI);
  return {
    lng: z * Math.cos(theta) + 0.0065,
    lat: z * Math.sin(theta) + 0.006,
  };
}

export function bd09ToGcj02(lng: number, lat: number): LatLngPoint {
  if (outOfChina(lng, lat)) return { lng, lat };
  const x = lng - 0.0065;
  const y = lat - 0.006;
  const z = Math.sqrt(x * x + y * y) - 0.00002 * Math.sin(y * X_PI);
  const theta = Math.atan2(y, x) - 0.000003 * Math.cos(x * X_PI);
  return {
    lng: z * Math.cos(theta),
    lat: z * Math.sin(theta),
  };
}

export function wgs84ToBd09(lng: number, lat: number): LatLngPoint {
  if (outOfChina(lng, lat)) return { lng, lat };
  const gcj = wgs84ToGcj02(lng, lat);
  return gcj02ToBd09(gcj.lng, gcj.lat);
}

export function bd09ToWgs84(lng: number, lat: number): LatLngPoint {
  if (outOfChina(lng, lat)) return { lng, lat };
  const gcj = bd09ToGcj02(lng, lat);
  return gcj02ToWgs84(gcj.lng, gcj.lat);
}

export function convertCoord(
  lng: number,
  lat: number,
  from: CoordSystem,
  to: CoordSystem
): LatLngPoint {
  if (from === to) return { lng, lat };
  let wgs: LatLngPoint;
  if (from === 'WGS84') wgs = { lng, lat };
  else if (from === 'GCJ02') wgs = gcj02ToWgs84(lng, lat);
  else wgs = bd09ToWgs84(lng, lat);

  if (to === 'WGS84') return wgs;
  if (to === 'GCJ02') return wgs84ToGcj02(wgs.lng, wgs.lat);
  return wgs84ToBd09(wgs.lng, wgs.lat);
}

export function haversineDistance(a: LatLngPoint, b: LatLngPoint): number {
  const toRad = (deg: number) => (deg * PI) / 180;
  const dLat = toRad(b.lat - a.lat);
  const dLng = toRad(b.lng - a.lng);
  const sinLat = Math.sin(dLat / 2);
  const sinLng = Math.sin(dLng / 2);
  const h =
    sinLat * sinLat +
    Math.cos(toRad(a.lat)) * Math.cos(toRad(b.lat)) * sinLng * sinLng;
  return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1, Math.sqrt(h)));
}

export function calculateTotalDistance(points: LatLngPoint[]): number {
  if (!points || points.length < 2) return 0;
  let sum = 0;
  for (let i = 1; i < points.length; i++) {
    sum += haversineDistance(points[i - 1], points[i]);
  }
  return sum;
}

export function bearingBetween(a: LatLngPoint, b: LatLngPoint): number {
  const toRad = (deg: number) => (deg * PI) / 180;
  const toDeg = (rad: number) => (rad * 180) / PI;
  const lat1 = toRad(a.lat);
  const lat2 = toRad(b.lat);
  const dLng = toRad(b.lng - a.lng);
  const y = Math.sin(dLng) * Math.cos(lat2);
  const x =
    Math.cos(lat1) * Math.sin(lat2) -
    Math.sin(lat1) * Math.cos(lat2) * Math.cos(dLng);
  return (toDeg(Math.atan2(y, x)) + 360) % 360;
}

export function movePoint(
  origin: LatLngPoint,
  distanceMeters: number,
  bearingDeg: number
): LatLngPoint {
  if (distanceMeters <= 0) return { lat: origin.lat, lng: origin.lng };
  const toRad = (deg: number) => (deg * PI) / 180;
  const toDeg = (rad: number) => (rad * 180) / PI;

  const angularDist = distanceMeters / EARTH_RADIUS_M;
  const bearing = toRad(bearingDeg);
  const lat1 = toRad(origin.lat);
  const lng1 = toRad(origin.lng);

  const sinLat1 = Math.sin(lat1);
  const cosLat1 = Math.cos(lat1);
  const sinAd = Math.sin(angularDist);
  const cosAd = Math.cos(angularDist);

  const lat2 = Math.asin(sinLat1 * cosAd + cosLat1 * sinAd * Math.cos(bearing));
  const lng2 =
    lng1 +
    Math.atan2(
      Math.sin(bearing) * sinAd * cosLat1,
      cosAd - sinLat1 * Math.sin(lat2)
    );

  return {
    lat: toDeg(lat2),
    lng: ((toDeg(lng2) + 540) % 360) - 180,
  };
}
