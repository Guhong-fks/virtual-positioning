import {
  gcj02ToWgs84,
  haversineDistance,
  outOfChina,
  wgs84ToGcj02,
} from '../../src/core/coords';
import {
  MAX_ROUTING_WAYPOINTS,
  MIN_SEGMENT_SNAP_METERS,
  allPointsInChina,
  appendIfDistinct,
  buildOsmModeUrl,
  buildOsrmFallbackUrl,
  parseAmapSegmentResponse,
  parseOsrmResponse,
  simplifyWaypoints,
} from '../../src/core/routePlan';
import type {
  PoiItem,
  RoutePoint,
  RouteSnapResult,
  SpeedMode,
  UpdateCheckResult,
} from '../../src/core/types';

const USER_AGENT = 'LumiLocDesktop/2.3.0 (https://github.com/Guhong-fks/virtual-positioning)';
const GITHUB_REPO = 'Guhong-fks/virtual-positioning';
const RELEASES_PAGE_URL = `https://github.com/${GITHUB_REPO}/releases`;
const LATEST_RELEASE_API = `https://api.github.com/repos/${GITHUB_REPO}/releases/latest`;

async function fetchWithTimeout(
  url: string,
  timeoutMs = 10000,
  extraHeaders: Record<string, string> = {}
): Promise<{ status: number; ok: boolean; text: string }> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const res = await fetch(url, {
      headers: {
        'User-Agent': USER_AGENT,
        ...extraHeaders,
      },
      signal: controller.signal,
    });
    const text = await res.text();
    return { status: res.status, ok: res.ok, text };
  } finally {
    clearTimeout(timer);
  }
}

export async function searchPoi(query: string, amapKeyRaw = ''): Promise<PoiItem[]> {
  const q = query.trim();
  if (!q) return [];
  const key = amapKeyRaw.trim();

  if (key) {
    try {
      const url = `https://restapi.amap.com/v3/place/text?keywords=${encodeURIComponent(
        q
      )}&offset=10&page=1&extensions=base&key=${encodeURIComponent(key)}`;
      const res = await fetchWithTimeout(url, 8000);
      if (res.ok) {
        const root = JSON.parse(res.text);
        if (String(root.status) === '1' && Array.isArray(root.pois)) {
          const out: PoiItem[] = [];
          for (const p of root.pois) {
            const loc = String(p.location || '').split(',');
            if (loc.length !== 2) continue;
            const gcjLng = Number.parseFloat(loc[0]);
            const gcjLat = Number.parseFloat(loc[1]);
            if (!Number.isFinite(gcjLng) || !Number.isFinite(gcjLat)) continue;
            const wgs = gcj02ToWgs84(gcjLng, gcjLat);
            const addr = [p.pname, p.cityname, p.adname, p.address]
              .filter((x) => typeof x === 'string' && x.length > 0 && x !== '[]')
              .join(' ');
            out.push({
              name: p.name || q,
              address: addr || `${wgs.lat.toFixed(5)}, ${wgs.lng.toFixed(5)}`,
              wgsLat: wgs.lat,
              wgsLng: wgs.lng,
              source: '高德 POI',
            });
          }
          if (out.length > 0) return out;
        }
      }
    } catch {
      // Fall through to Nominatim
    }
  }

  try {
    const url = `https://nominatim.openstreetmap.org/search?format=jsonv2&limit=8&accept-language=zh-CN&q=${encodeURIComponent(
      q
    )}`;
    const res = await fetchWithTimeout(url, 9000);
    if (!res.ok) return [];
    const arr = JSON.parse(res.text);
    if (!Array.isArray(arr)) return [];
    return arr
      .map((item: { name?: string; display_name?: string; lat?: string; lon?: string }) => {
        const lat = Number.parseFloat(String(item.lat));
        const lng = Number.parseFloat(String(item.lon));
        if (!Number.isFinite(lat) || !Number.isFinite(lng)) return null;
        const display = String(item.display_name || '');
        const title = item.name || display.split(',')[0] || q;
        return {
          name: title,
          address: display,
          wgsLat: lat,
          wgsLng: lng,
          source: 'OSM',
        };
      })
      .filter((x): x is PoiItem => x !== null);
  } catch {
    return [];
  }
}

export async function reverseGeocode(
  wgsLat: number,
  wgsLng: number,
  amapKeyRaw = ''
): Promise<string | null> {
  const key = amapKeyRaw.trim();
  if (key && !outOfChina(wgsLng, wgsLat)) {
    try {
      const gcj = wgs84ToGcj02(wgsLng, wgsLat);
      const url = `https://restapi.amap.com/v3/geocode/regeo?location=${gcj.lng.toFixed(
        6
      )},${gcj.lat.toFixed(6)}&extensions=base&key=${encodeURIComponent(key)}`;
      const res = await fetchWithTimeout(url, 7000);
      if (res.ok) {
        const root = JSON.parse(res.text);
        const formatted = root?.regeocode?.formatted_address;
        if (String(root.status) === '1' && typeof formatted === 'string' && formatted.length > 0) {
          return formatted;
        }
      }
    } catch {
      // Fallback
    }
  }

  try {
    const url = `https://nominatim.openstreetmap.org/reverse?format=jsonv2&accept-language=zh-CN&lat=${wgsLat.toFixed(
      6
    )}&lon=${wgsLng.toFixed(6)}`;
    const res = await fetchWithTimeout(url, 8000);
    if (!res.ok) return null;
    const root = JSON.parse(res.text);
    if (typeof root.display_name === 'string' && root.display_name.trim()) {
      return root.display_name.trim();
    }
    return null;
  } catch {
    return null;
  }
}

export async function snapRouteToRoad(
  rawPoints: RoutePoint[],
  speedMode: SpeedMode,
  amapKeyRaw = ''
): Promise<RouteSnapResult> {
  if (!rawPoints || rawPoints.length < 2) {
    return {
      ok: false,
      points: [],
      providerLabel: '',
      error: '请至少添加 2 个路线节点',
    };
  }

  const waypoints = simplifyWaypoints(
    rawPoints.map((p) => ({ ...p })),
    MAX_ROUTING_WAYPOINTS
  );
  const key = amapKeyRaw.trim();
  const isBike = speedMode === 'bike';
  const modeLabel = isBike ? '骑行' : '步行';

  // 1. 国内且配置高德 Web Key -> 优先高德真实路网
  if (key && allPointsInChina(waypoints)) {
    const amapPts: RoutePoint[] = [];
    let snappedSegments = 0;
    try {
      for (let i = 0; i < waypoints.length - 1; i++) {
        const a = waypoints[i];
        const b = waypoints[i + 1];
        if (haversineDistance(a, b) < MIN_SEGMENT_SNAP_METERS) {
          appendIfDistinct(amapPts, { ...a });
          appendIfDistinct(amapPts, { ...b });
          continue;
        }
        const gcjA = wgs84ToGcj02(a.lng, a.lat);
        const gcjB = wgs84ToGcj02(b.lng, b.lat);
        const origin = `${gcjA.lng.toFixed(6)},${gcjA.lat.toFixed(6)}`;
        const dest = `${gcjB.lng.toFixed(6)},${gcjB.lat.toFixed(6)}`;
        const url = isBike
          ? `https://restapi.amap.com/v4/direction/bicycling?origin=${origin}&destination=${dest}&key=${encodeURIComponent(
              key
            )}`
          : `https://restapi.amap.com/v3/direction/walking?origin=${origin}&destination=${dest}&key=${encodeURIComponent(
              key
            )}`;
        const res = await fetchWithTimeout(url, 10000);
        const seg = res.ok ? parseAmapSegmentResponse(res.text, isBike, a.alt, b.alt) : null;
        if (seg && seg.length >= 2) {
          snappedSegments++;
          for (const pt of seg) appendIfDistinct(amapPts, pt);
        } else {
          appendIfDistinct(amapPts, { ...a });
          appendIfDistinct(amapPts, { ...b });
        }
      }
      if (snappedSegments > 0 && amapPts.length >= 2) {
        amapPts[0].name = waypoints[0].name;
        amapPts[amapPts.length - 1].name = waypoints[waypoints.length - 1].name;
        return {
          ok: true,
          points: amapPts,
          providerLabel: `高德${modeLabel}路网`,
        };
      }
    } catch {
      // Fallback to OSM
    }
  }

  // 2. 优先按模式区分的 OSM 路网（routed-foot / routed-bike）
  try {
    const primaryUrl = buildOsmModeUrl(waypoints, isBike);
    const res = await fetchWithTimeout(primaryUrl, 12000);
    if (res.ok) {
      const osmPts = parseOsrmResponse(res.text, waypoints);
      if (osmPts && osmPts.length >= 2) {
        return {
          ok: true,
          points: osmPts,
          providerLabel: `OSM ${modeLabel}路网`,
        };
      }
    }
  } catch {
    // Fallback
  }

  // 3. 降级到 OSRM 公共备用节点
  try {
    const fallbackUrl = buildOsrmFallbackUrl(waypoints);
    const res = await fetchWithTimeout(fallbackUrl, 12000);
    if (res.ok) {
      const fallbackPts = parseOsrmResponse(res.text, waypoints);
      if (fallbackPts && fallbackPts.length >= 2) {
        return {
          ok: true,
          points: fallbackPts,
          providerLabel: 'OSRM 备用路网',
        };
      }
    }
  } catch {
    // All failed
  }

  return {
    ok: false,
    points: [],
    providerLabel: '',
    error: '道路规划失败，保留手动直线路径（可在设置中填入高德 Web Key 获得更佳国内路网）',
  };
}

export function compareVersions(a: string, b: string): number {
  const clean = (v: string) =>
    v
      .trim()
      .replace(/^v/i, '')
      .split('-')[0]
      .split('.')
      .map((x) => Number.parseInt(x, 10) || 0);
  const pa = clean(a);
  const pb = clean(b);
  const len = Math.max(pa.length, pb.length);
  for (let i = 0; i < len; i++) {
    const va = pa[i] ?? 0;
    const vb = pb[i] ?? 0;
    if (va !== vb) return va > vb ? 1 : -1;
  }
  return 0;
}

export async function checkGithubUpdate(currentVersion: string): Promise<UpdateCheckResult> {
  try {
    const res = await fetchWithTimeout(LATEST_RELEASE_API, 8000, {
      Accept: 'application/vnd.github+json',
    });
    if (res.status === 404 || res.status === 401 || res.status === 403) {
      return {
        status: 'private_repo',
        currentVersion,
        releaseUrl: RELEASES_PAGE_URL,
        message: '当前仓库为私有或受访问限制，请直接前往 GitHub Releases 页面查看并下载最新版本。',
      };
    }
    if (!res.ok) {
      return {
        status: 'error',
        currentVersion,
        releaseUrl: RELEASES_PAGE_URL,
        message: `检查更新失败 (HTTP ${res.status})`,
      };
    }

    const root = JSON.parse(res.text);
    const tag = String(root.tag_name || '').trim();
    const htmlUrl = String(root.html_url || RELEASES_PAGE_URL);
    const notes = String(root.body || '').trim();
    const assets: Array<{ name?: string; browser_download_url?: string }> = Array.isArray(
      root.assets
    )
      ? root.assets
      : [];
    const winAsset =
      assets.find((a) => /setup\.exe$/i.test(a.name || '')) ||
      assets.find((a) => /portable\.exe$/i.test(a.name || '')) ||
      assets.find((a) => /\.exe$/i.test(a.name || ''));

    if (tag && compareVersions(tag, currentVersion) > 0) {
      return {
        status: 'update_available',
        currentVersion,
        latestVersion: tag,
        releaseUrl: htmlUrl,
        downloadUrl: winAsset?.browser_download_url || htmlUrl,
        releaseNotes: notes,
        message: `发现新版本 ${tag}（当前 v${currentVersion}）`,
      };
    }

    return {
      status: 'up_to_date',
      currentVersion,
      latestVersion: tag || `v${currentVersion}`,
      releaseUrl: htmlUrl,
      message: `已是最新版本 (v${currentVersion})`,
    };
  } catch (err) {
    return {
      status: 'error',
      currentVersion,
      releaseUrl: RELEASES_PAGE_URL,
      message: `检查更新失败：${err instanceof Error ? err.message : String(err)}`,
    };
  }
}
