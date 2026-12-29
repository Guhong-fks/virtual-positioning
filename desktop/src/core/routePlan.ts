import {
  calculateTotalDistance,
  gcj02ToWgs84,
  haversineDistance,
  outOfChina,
} from './coords';
import type { RoutePoint } from './types';

export const MAX_ROUTING_WAYPOINTS = 25;
export const MIN_SEGMENT_SNAP_METERS = 6.0;

export function allPointsInChina(pts: RoutePoint[]): boolean {
  return pts.every((p) => !outOfChina(p.lng, p.lat));
}

export function formatOsrmCoords(waypoints: RoutePoint[]): string {
  return waypoints.map((p) => `${p.lng.toFixed(6)},${p.lat.toFixed(6)}`).join(';');
}

export function buildOsmModeUrl(waypoints: RoutePoint[], isBike: boolean): string {
  const service = isBike ? 'routed-bike' : 'routed-foot';
  const profile = isBike ? 'bike' : 'foot';
  return `https://routing.openstreetmap.de/${service}/route/v1/${profile}/${formatOsrmCoords(
    waypoints
  )}?overview=full&geometries=geojson&continue_straight=false&steps=false`;
}

export function buildOsrmFallbackUrl(waypoints: RoutePoint[]): string {
  return `https://router.project-osrm.org/route/v1/driving/${formatOsrmCoords(
    waypoints
  )}?overview=full&geometries=geojson&continue_straight=false&steps=false`;
}

export function appendIfDistinct(list: RoutePoint[], pt: RoutePoint): void {
  if (list.length > 0) {
    const last = list[list.length - 1];
    if (Math.abs(last.lat - pt.lat) < 1e-6 && Math.abs(last.lng - pt.lng) < 1e-6) {
      return;
    }
  }
  list.push(pt);
}

export function interpolateAltitudes(pts: RoutePoint[], startAlt: number, endAlt: number): void {
  if (pts.length === 0) return;
  if (pts.length === 1 || Math.abs(endAlt - startAlt) < 1e-6) {
    for (const p of pts) p.alt = startAlt;
    return;
  }
  const total = calculateTotalDistance(pts);
  if (total < 1e-3) {
    for (const p of pts) p.alt = startAlt;
    return;
  }
  let acc = 0;
  pts[0].alt = startAlt;
  for (let i = 1; i < pts.length; i++) {
    acc += haversineDistance(pts[i - 1], pts[i]);
    const ratio = Math.min(1, Math.max(0, acc / total));
    pts[i].alt = startAlt + (endAlt - startAlt) * ratio;
  }
}

export function parseAmapSegmentResponse(
  jsonText: string,
  isBike: boolean,
  startAlt: number,
  endAlt: number
): RoutePoint[] | null {
  try {
    const root = JSON.parse(jsonText);
    let steps: Array<{ polyline?: string }> | undefined;
    if (isBike) {
      if (root.errcode !== 0) return null;
      steps = root.data?.paths?.[0]?.steps;
    } else {
      if (String(root.status) !== '1') return null;
      steps = root.route?.paths?.[0]?.steps;
    }
    if (!Array.isArray(steps) || steps.length === 0) return null;

    const rawSeg: RoutePoint[] = [];
    let idx = 0;
    for (const step of steps) {
      const poly = step.polyline;
      if (!poly) continue;
      for (const pair of poly.split(';')) {
        const xy = pair.split(',');
        if (xy.length === 2) {
          const gcjLng = Number.parseFloat(xy[0].trim());
          const gcjLat = Number.parseFloat(xy[1].trim());
          if (!Number.isFinite(gcjLng) || !Number.isFinite(gcjLat)) continue;
          const wgs = gcj02ToWgs84(gcjLng, gcjLat);
          appendIfDistinct(rawSeg, {
            id: `snap-amap-${idx++}`,
            lat: wgs.lat,
            lng: wgs.lng,
            alt: startAlt,
          });
        }
      }
    }
    if (rawSeg.length < 2) return null;
    interpolateAltitudes(rawSeg, startAlt, endAlt);
    return rawSeg;
  } catch {
    return null;
  }
}

export function parseOsrmResponse(jsonText: string, waypoints: RoutePoint[]): RoutePoint[] | null {
  try {
    const root = JSON.parse(jsonText);
    if (String(root.code).toLowerCase() !== 'ok') return null;
    const coords = root.routes?.[0]?.geometry?.coordinates;
    if (!Array.isArray(coords) || coords.length < 2) return null;

    const startAlt = waypoints[0]?.alt ?? 55;
    const endAlt = waypoints[waypoints.length - 1]?.alt ?? startAlt;
    const out: RoutePoint[] = [];
    for (let i = 0; i < coords.length; i++) {
      const pt = coords[i];
      if (!Array.isArray(pt) || pt.length < 2) continue;
      appendIfDistinct(out, {
        id: `snap-osm-${i}`,
        lat: Number(pt[1]),
        lng: Number(pt[0]),
        alt: startAlt,
      });
    }
    if (out.length < 2) return null;
    interpolateAltitudes(out, startAlt, endAlt);
    if (waypoints.length > 0) {
      out[0].name = waypoints[0].name;
      out[out.length - 1].name = waypoints[waypoints.length - 1].name;
    }
    return out;
  } catch {
    return null;
  }
}

function pointToSegmentDistanceMeters(p: RoutePoint, a: RoutePoint, b: RoutePoint): number {
  const cosLat = Math.cos(((a.lat + b.lat) * 0.5 * Math.PI) / 180);
  const ax = a.lng * 111320 * cosLat;
  const ay = a.lat * 110574;
  const bx = b.lng * 111320 * cosLat;
  const by = b.lat * 110574;
  const px = p.lng * 111320 * cosLat;
  const py = p.lat * 110574;

  const dx = bx - ax;
  const dy = by - ay;
  const lenSq = dx * dx + dy * dy;
  if (lenSq < 1e-6) return Math.hypot(px - ax, py - ay);
  const t = Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / lenSq));
  return Math.hypot(px - (ax + t * dx), py - (ay + t * dy));
}

function douglasPeucker(pts: RoutePoint[], toleranceMeters: number): RoutePoint[] {
  const n = pts.length;
  if (n <= 2) return [...pts];
  const keep = new Array<boolean>(n).fill(false);
  keep[0] = true;
  keep[n - 1] = true;

  const recurse = (start: number, end: number) => {
    if (end <= start + 1) return;
    let maxDist = -1;
    let maxIdx = -1;
    for (let i = start + 1; i < end; i++) {
      const d = pointToSegmentDistanceMeters(pts[i], pts[start], pts[end]);
      if (d > maxDist) {
        maxDist = d;
        maxIdx = i;
      }
    }
    if (maxDist > toleranceMeters && maxIdx > start && maxIdx < end) {
      keep[maxIdx] = true;
      recurse(start, maxIdx);
      recurse(maxIdx, end);
    }
  };

  recurse(0, n - 1);
  return pts.filter((_, i) => keep[i]);
}

/**
 * Douglas-Peucker 轨迹抽稀：确保导入的密集 GPX 也能安全进行道路吸附
 */
export function simplifyWaypoints(
  points: RoutePoint[],
  maxPoints = MAX_ROUTING_WAYPOINTS
): RoutePoint[] {
  if (!points || points.length <= maxPoints || maxPoints < 2) {
    return points ? [...points] : [];
  }
  const totalDist = calculateTotalDistance(points);
  let tolerance = Math.max(5.0, totalDist / 200.0);
  let simplified = points;
  for (let iter = 0; iter < 12; iter++) {
    simplified = douglasPeucker(points, tolerance);
    if (simplified.length <= maxPoints) {
      return simplified;
    }
    tolerance *= 1.65;
  }
  const sampled: RoutePoint[] = [];
  const n = simplified.length;
  for (let i = 0; i < maxPoints - 1; i++) {
    const idx = Math.round((i * (n - 1)) / (maxPoints - 1));
    sampled.push(simplified[idx]);
  }
  sampled.push(simplified[n - 1]);
  return sampled;
}
