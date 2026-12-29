import type { RoutePoint } from './types';

function escapeXml(value: string): string {
  return value
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&apos;');
}

function unescapeXml(value: string): string {
  return value
    .replace(/&quot;/g, '"')
    .replace(/&apos;/g, "'")
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&amp;/g, '&');
}

/**
 * 解析 GPX 1.0/1.1（兼容带命名空间前缀如 gpx:trkpt / gpx:rtept / gpx:wpt，并与 Android 端完全互通）
 */
export function parseGpx(xmlText: string, defaultAlt = 55): RoutePoint[] {
  if (!xmlText || !xmlText.trim()) return [];
  const points: RoutePoint[] = [];
  const tagRegex =
    /<(?:[a-zA-Z0-9_-]+:)?(trkpt|rtept|wpt)\b([^>]*)>([\s\S]*?)<\/(?:[a-zA-Z0-9_-]+:)?\1>|<(?:[a-zA-Z0-9_-]+:)?(trkpt|rtept|wpt)\b([^>]*)\/>/gi;
  let match: RegExpExecArray | null;
  let idx = 0;

  while ((match = tagRegex.exec(xmlText)) !== null) {
    const attrs = match[2] ?? match[5] ?? '';
    const inner = match[3] ?? '';
    const latMatch = /\blat=["']([^"']+)["']/i.exec(attrs);
    const lngMatch = /\blon=["']([^"']+)["']/i.exec(attrs);
    if (!latMatch || !lngMatch) continue;

    const lat = Number.parseFloat(latMatch[1]);
    const lng = Number.parseFloat(lngMatch[1]);
    if (!Number.isFinite(lat) || !Number.isFinite(lng)) continue;
    if (lat < -90 || lat > 90 || lng < -180 || lng > 180) continue;

    const eleMatch = /<(?:[a-zA-Z0-9_-]+:)?ele>([^<]+)<\/(?:[a-zA-Z0-9_-]+:)?ele>/i.exec(inner);
    const nameMatch = /<(?:[a-zA-Z0-9_-]+:)?name>([^<]+)<\/(?:[a-zA-Z0-9_-]+:)?name>/i.exec(inner);
    const parsedAlt = eleMatch ? Number.parseFloat(eleMatch[1]) : NaN;

    points.push({
      id: `gpx-${Date.now()}-${idx++}`,
      lat,
      lng,
      alt: Number.isFinite(parsedAlt) ? parsedAlt : defaultAlt,
      name: nameMatch ? unescapeXml(nameMatch[1].trim()) : undefined,
    });
  }

  return points;
}

export function generateGpx(points: RoutePoint[], routeName = 'LumiLoc Route'): string {
  const now = new Date().toISOString();
  const trkpts = points
    .map((p) => {
      const ele = Number.isFinite(p.alt) ? `\n        <ele>${p.alt.toFixed(1)}</ele>` : '';
      const name = p.name ? `\n        <name>${escapeXml(p.name)}</name>` : '';
      return `      <trkpt lat="${p.lat.toFixed(6)}" lon="${p.lng.toFixed(6)}">${ele}${name}\n      </trkpt>`;
    })
    .join('\n');

  return `<?xml version="1.0" encoding="UTF-8"?>
<gpx version="1.1" creator="LumiLoc Desktop" xmlns="http://www.topografix.com/GPX/1/1">
  <metadata>
    <name>${escapeXml(routeName)}</name>
    <time>${now}</time>
  </metadata>
  <trk>
    <name>${escapeXml(routeName)}</name>
    <trkseg>
${trkpts}
    </trkseg>
  </trk>
</gpx>
`;
}
