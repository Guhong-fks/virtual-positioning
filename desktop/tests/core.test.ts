import test from 'node:test';
import assert from 'node:assert/strict';
import {
  bearingBetween,
  convertCoord,
  gcj02ToWgs84,
  haversineDistance,
  movePoint,
  outOfChina,
  wgs84ToGcj02,
} from '../src/core/coords';
import { generateGpx, parseGpx } from '../src/core/gpx';
import { computeNmeaChecksum, generateNmeaSentences } from '../src/core/nmea';
import {
  MAX_ROUTING_WAYPOINTS,
  buildOsmModeUrl,
  buildOsrmFallbackUrl,
  parseAmapSegmentResponse,
  parseOsrmResponse,
  simplifyWaypoints,
} from '../src/core/routePlan';
import { SimulationEngine } from '../src/core/simulation';
import { compareVersions, selectLatestDesktopRelease } from '../src/core/update';
import { DEFAULT_SETTINGS, type RoutePoint } from '../src/core/types';

test('WGS84 <-> GCJ02 iterative round-trip error < 0.05m and overseas zero-offset', () => {
  const bj = { lng: 116.397499, lat: 39.908722 };
  assert.equal(outOfChina(bj.lng, bj.lat), false);
  const gcj = wgs84ToGcj02(bj.lng, bj.lat);
  const back = gcj02ToWgs84(gcj.lng, gcj.lat);
  const errM = haversineDistance(bj, back);
  assert.ok(errM < 0.05, `Expected < 0.05m error, got ${errM}`);

  const bd = convertCoord(bj.lng, bj.lat, 'WGS84', 'BD09');
  const fromBd = convertCoord(bd.lng, bd.lat, 'BD09', 'WGS84');
  assert.ok(haversineDistance(bj, fromBd) < 5, 'BD09 round-trip should be < 5m');

  // Overseas coordinates must not be shifted
  for (const city of [
    { lng: 139.6917, lat: 35.6895 },
    { lng: -74.006, lat: 40.7128 },
    { lng: -0.1276, lat: 51.5072 },
  ]) {
    assert.equal(outOfChina(city.lng, city.lat), true);
    const g = wgs84ToGcj02(city.lng, city.lat);
    assert.equal(g.lng, city.lng);
    assert.equal(g.lat, city.lat);
  }
});

test('movePoint & bearingBetween spherical math', () => {
  const origin = { lat: 39.9, lng: 116.4 };
  const moved = movePoint(origin, 1000, 90);
  const dist = haversineDistance(origin, moved);
  const brg = bearingBetween(origin, moved);
  assert.ok(Math.abs(dist - 1000) < 2, `Expected ~1000m, got ${dist}`);
  assert.ok(Math.abs(brg - 90) < 0.5, `Expected ~90deg, got ${brg}`);
});

test('RoutePlan URLs, OSRM/AMap parsing, altitude interpolation & Douglas-Peucker', () => {
  const pts: RoutePoint[] = [
    { id: '1', lat: 39.908722, lng: 116.397499, alt: 40, name: '起' },
    { id: '2', lat: 39.912, lng: 116.4025, alt: 80, name: '终' },
  ];
  assert.ok(buildOsmModeUrl(pts, false).startsWith('https://routing.openstreetmap.de/routed-foot/route/v1/foot/'));
  assert.ok(buildOsmModeUrl(pts, false).includes('continue_straight=false'));
  assert.ok(buildOsmModeUrl(pts, true).startsWith('https://routing.openstreetmap.de/routed-bike/route/v1/bike/'));
  assert.ok(buildOsrmFallbackUrl(pts).startsWith('https://router.project-osrm.org/route/v1/driving/'));

  const osrmJson = JSON.stringify({
    code: 'Ok',
    routes: [
      {
        geometry: {
          type: 'LineString',
          coordinates: [
            [116.4, 39.9],
            [116.4, 39.9],
            [116.405, 39.9],
            [116.41, 39.9],
          ],
        },
      },
    ],
  });
  const parsedOsrm = parseOsrmResponse(osrmJson, pts);
  assert.ok(parsedOsrm && parsedOsrm.length === 3);
  assert.ok(Math.abs(parsedOsrm[0].alt - 40) < 0.1);
  assert.ok(Math.abs(parsedOsrm[1].alt - 60) < 0.5);
  assert.ok(Math.abs(parsedOsrm[2].alt - 80) < 0.1);

  const g1 = wgs84ToGcj02(116.4, 39.9);
  const g2 = wgs84ToGcj02(116.405, 39.9);
  const g3 = wgs84ToGcj02(116.41, 39.9);
  const poly = `${g1.lng.toFixed(6)},${g1.lat.toFixed(6)};${g2.lng.toFixed(6)},${g2.lat.toFixed(6)};${g3.lng.toFixed(6)},${g3.lat.toFixed(6)}`;
  const amapWalk = parseAmapSegmentResponse(
    JSON.stringify({ status: '1', route: { paths: [{ steps: [{ polyline: poly }] }] } }),
    false,
    10,
    30
  );
  assert.ok(amapWalk && amapWalk.length === 3);
  assert.ok(Math.abs(amapWalk[1].alt - 20) < 0.5);

  const dense: RoutePoint[] = [];
  for (let i = 0; i <= 120; i++) {
    dense.push({
      id: `d-${i}`,
      lat: 39.9 + Math.sin(i / 15) * 0.002,
      lng: 116.3 + i * 0.0005,
      alt: 50,
    });
  }
  const simplified = simplifyWaypoints(dense, MAX_ROUTING_WAYPOINTS);
  assert.ok(simplified.length <= MAX_ROUTING_WAYPOINTS && simplified.length >= 2);
  assert.equal(simplified[0].lat, dense[0].lat);
  assert.equal(simplified[simplified.length - 1].lat, dense[dense.length - 1].lat);
});

test('SimulationEngine route playback, pause/resume, altitude interp & bounded drift', () => {
  const engine = new SimulationEngine(39.9, 116.4, 50);
  const route: RoutePoint[] = [
    { id: 'a', lat: 39.9, lng: 116.4, alt: 50 },
    { id: 'b', lat: 39.9, lng: 116.402, alt: 90 },
  ];
  const cfg = {
    ...DEFAULT_SETTINGS,
    walkSpeed: 10,
    speedJitterPercent: 0,
    accuracyJitterEnabled: false,
    randomOffsetEnabled: true,
    latMaxOffsetMeters: 4,
    lonMaxOffsetMeters: 4,
    altRandomOffsetMeters: 2,
  };

  engine.startRoute(route);
  const s1 = engine.step(1.0, cfg, 'walk', { bearing: null, factor: 0 }, 1000, () => 0.5);
  assert.equal(s1.routePlaying, true);
  assert.ok(s1.routeProgress > 0 && s1.routeProgress < 1);
  assert.ok(s1.location.alt > 50 && s1.location.alt < 90);

  engine.pauseRoute();
  const pausedProgress = s1.routeProgress;
  const sPaused = engine.step(1.0, cfg, 'walk', { bearing: null, factor: 0 }, 2000, () => 0.5);
  assert.equal(sPaused.routePlaying, false);
  assert.equal(sPaused.routePaused, true);
  assert.equal(sPaused.location.speed, 0);

  engine.resumeRoute();
  const sResumed = engine.step(1.0, cfg, 'walk', { bearing: null, factor: 0 }, 3000, () => 0.5);
  assert.equal(sResumed.routePlaying, true);
  assert.ok(sResumed.routeProgress > pausedProgress);

  // Half-stick joystick reports exact half speed
  const sJoy = engine.step(1.0, cfg, 'walk', { bearing: 90, factor: 0.5 }, 4000, () => 0.5);
  assert.ok(Math.abs(sJoy.location.speed - 5.0) < 1e-6);
});

test('GPX round-trip with special characters and namespace prefixes', () => {
  const pts: RoutePoint[] = [
    { id: '1', lat: 39.9042, lng: 116.4074, alt: 50, name: '起点 & <A>' },
    { id: '2', lat: 39.9142, lng: 116.4174, alt: 62.5, name: '终点 "B"' },
  ];
  const xml = generateGpx(pts, '测试 <路线> & 1');
  const parsed = parseGpx(xml);
  assert.equal(parsed.length, 2);
  assert.equal(parsed[0].name, '起点 & <A>');
  assert.equal(parsed[1].name, '终点 "B"');
  assert.ok(Math.abs(parsed[1].alt - 62.5) < 0.2);

  const nsXml = `<gpx:gpx><gpx:trkpt lat="31.23" lon="121.47"><gpx:ele>12</gpx:ele></gpx:trkpt><gpx:trkpt lat="999" lon="121" /></gpx:gpx>`;
  assert.equal(parseGpx(nsXml).length, 1);
});

test('NMEA-0183 checksum validation', () => {
  const sentences = generateNmeaSentences({
    lat: 39.908722,
    lng: 116.397499,
    alt: 55,
    bearing: 90,
    speed: 3.6,
    accuracy: 5,
    satellites: 12,
    timestamp: Date.UTC(2026, 0, 1, 12, 0, 0),
  });
  assert.ok(sentences.length >= 3);
  for (const s of sentences) {
    assert.ok(s.startsWith('$'));
    const star = s.indexOf('*');
    const body = s.slice(1, star);
    const cs = s.slice(star + 1);
    assert.equal(cs, computeNmeaChecksum(body));
  }
});

test('Desktop update filter handles pc-v* tags and ignores Android/prerelease releases', () => {
  assert.equal(compareVersions('pc-v2.3.1', '2.3.0'), 1);
  assert.equal(compareVersions('pc-v2.3.1', '2.3.1'), 0);
  assert.equal(compareVersions('pc-v2.3.0', '2.3.1'), -1);
  assert.equal(compareVersions('pc-v2.10.0-beta.1', '2.3.1'), 1);

  const selected = selectLatestDesktopRelease(
    [
      {
        tag_name: 'v2.9.0',
        draft: false,
        prerelease: false,
        html_url: 'https://example.com/v2.9.0',
        assets: [
          {
            name: 'LumiLoc_2.9.0_arm64-v8a_release.apk',
            browser_download_url: 'https://example.com/app.apk',
          },
        ],
      },
      {
        tag_name: 'pc-v2.5.0-beta1',
        draft: false,
        prerelease: true,
        html_url: 'https://example.com/pc-v2.5.0-beta1',
        assets: [],
      },
      {
        tag_name: 'pc-v2.3.2',
        draft: false,
        prerelease: false,
        html_url: 'https://example.com/pc-v2.3.2',
        body: 'Desktop changelog',
        assets: [
          {
            name: 'LumiLoc_Desktop_2.3.2_win_x64_portable.exe',
            browser_download_url: 'https://example.com/portable.exe',
          },
          {
            name: 'LumiLoc_Desktop_2.3.2_win_x64_setup.exe',
            browser_download_url: 'https://example.com/setup.exe',
          },
        ],
      },
      {
        tag_name: 'pc-v2.3.1',
        draft: false,
        prerelease: false,
        html_url: 'https://example.com/pc-v2.3.1',
        assets: [],
      },
    ],
    'https://example.com/releases'
  );

  assert.ok(selected);
  assert.equal(selected.tagName, 'pc-v2.3.2');
  assert.equal(selected.downloadUrl, 'https://example.com/setup.exe');
  assert.equal(selected.releaseNotes, 'Desktop changelog');

  const onlyAndroid = selectLatestDesktopRelease(
    [
      {
        tag_name: 'v2.2.4',
        draft: false,
        prerelease: false,
        assets: [
          {
            name: 'LumiLoc_2.2.4_arm64-v8a_release.apk',
            browser_download_url: 'https://example.com/app.apk',
          },
        ],
      },
    ],
    'https://example.com/releases'
  );
  assert.equal(onlyAndroid, null);
});
