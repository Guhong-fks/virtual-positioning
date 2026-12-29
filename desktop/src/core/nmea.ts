import type { LocationState } from './types';

function pad2(n: number): string {
  return String(Math.floor(n)).padStart(2, '0');
}

export function computeNmeaChecksum(body: string): string {
  let xor = 0;
  for (let i = 0; i < body.length; i++) {
    xor ^= body.charCodeAt(i);
  }
  return xor.toString(16).toUpperCase().padStart(2, '0');
}

function wrapSentence(body: string): string {
  return `$${body}*${computeNmeaChecksum(body)}`;
}

function formatLat(lat: number): { value: string; hemi: 'N' | 'S' } {
  const hemi = lat >= 0 ? 'N' : 'S';
  const abs = Math.abs(lat);
  const deg = Math.floor(abs);
  const min = (abs - deg) * 60;
  return {
    value: `${String(deg).padStart(2, '0')}${min.toFixed(4).padStart(7, '0')}`,
    hemi,
  };
}

function formatLng(lng: number): { value: string; hemi: 'E' | 'W' } {
  const hemi = lng >= 0 ? 'E' : 'W';
  const abs = Math.abs(lng);
  const deg = Math.floor(abs);
  const min = (abs - deg) * 60;
  return {
    value: `${String(deg).padStart(3, '0')}${min.toFixed(4).padStart(7, '0')}`,
    hemi,
  };
}

function formatUtcTime(ts: number): string {
  const d = new Date(ts);
  return `${pad2(d.getUTCHours())}${pad2(d.getUTCMinutes())}${pad2(d.getUTCSeconds())}.00`;
}

function formatUtcDate(ts: number): string {
  const d = new Date(ts);
  return `${pad2(d.getUTCDate())}${pad2(d.getUTCMonth() + 1)}${String(d.getUTCFullYear()).slice(-2)}`;
}

/**
 * Generates standard NMEA-0183 sentences ($GPGGA, $GPRMC, $GPGSV) for a WGS84 LocationState.
 */
export function generateNmeaSentences(loc: LocationState): string[] {
  const utcTime = formatUtcTime(loc.timestamp);
  const utcDate = formatUtcDate(loc.timestamp);
  const lat = formatLat(loc.lat);
  const lng = formatLng(loc.lng);
  const sats = Math.max(1, Math.min(24, Math.round(loc.satellites)));
  const hdop = Math.max(0.5, loc.accuracy / 5).toFixed(1);
  const speedKnots = (loc.speed * 1.943844).toFixed(2);
  const bearing = (((loc.bearing % 360) + 360) % 360).toFixed(1);
  const alt = loc.alt.toFixed(1);

  const gga = wrapSentence(
    `GPGGA,${utcTime},${lat.value},${lat.hemi},${lng.value},${lng.hemi},1,${pad2(sats)},${hdop},${alt},M,0.0,M,,`
  );

  const rmc = wrapSentence(
    `GPRMC,${utcTime},A,${lat.value},${lat.hemi},${lng.value},${lng.hemi},${speedKnots},${bearing},${utcDate},,,A`
  );

  const gsvTotalMsgs = Math.ceil(sats / 4);
  const gsvSentences: string[] = [];
  for (let msgIdx = 0; msgIdx < gsvTotalMsgs; msgIdx++) {
    const fields = [`GPGSV,${gsvTotalMsgs},${msgIdx + 1},${pad2(sats)}`];
    for (let slot = 0; slot < 4; slot++) {
      const satNum = msgIdx * 4 + slot + 1;
      if (satNum <= sats) {
        const prn = pad2(satNum);
        const elev = pad2(20 + ((satNum * 13) % 60));
        const azim = String((satNum * 37) % 360).padStart(3, '0');
        const snr = pad2(32 + ((satNum * 7) % 18));
        fields.push(`${prn},${elev},${azim},${snr}`);
      }
    }
    gsvSentences.push(wrapSentence(fields.join(',')));
  }

  return [gga, rmc, ...gsvSentences];
}
