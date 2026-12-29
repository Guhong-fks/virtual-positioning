import { bearingBetween, haversineDistance, movePoint } from './coords';
import type { AppSettings, LocationState, RoutePoint, SpeedMode } from './types';

function clamp(v: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, v));
}

export interface SimulationSnapshot {
  location: LocationState;
  routePlaying: boolean;
  routePaused: boolean;
  routeProgress: number;
  routeFinished: boolean;
}

/**
 * 高保真桌面定位仿真引擎（与 Android ServiceGo 保持同源物理特性）：
 * - 真实 dt 推进
 * - 均值回归阻尼随机游走漂移（damping = 0.72）
 * - 路线沿程海拔线性插值 & 速度/精度微动
 * - 断点暂停/继续、循环回放、摇杆半推精确速度同步
 */
export class SimulationEngine {
  private baseLat: number;
  private baseLng: number;
  private baseAlt: number;
  private bearing = 0;
  private speed = 0;

  // Smooth mean-reverting random walk drift state (meters)
  private driftLatM = 0;
  private driftLngM = 0;
  private driftAltM = 0;

  // Route state
  private routePoints: RoutePoint[] = [];
  private routePlaying = false;
  private routePaused = false;
  private routeSegIndex = 0;
  private routeSegDist = 0;
  private routeProgress = 0;

  constructor(initialLat = 39.908722, initialLng = 116.397499, initialAlt = 55) {
    this.baseLat = initialLat;
    this.baseLng = initialLng;
    this.baseAlt = initialAlt;
  }

  public setPosition(lat: number, lng: number, alt: number, stopRoute = true): void {
    this.baseLat = lat;
    this.baseLng = lng;
    this.baseAlt = alt;
    if (stopRoute) {
      this.routePlaying = false;
      this.routePaused = false;
      this.routeSegIndex = 0;
      this.routeSegDist = 0;
      this.routeProgress = 0;
      this.speed = 0;
    }
  }

  public startRoute(points: RoutePoint[]): void {
    if (points.length < 2) return;
    this.routePoints = points.map((p) => ({ ...p }));
    this.routeSegIndex = 0;
    this.routeSegDist = 0;
    this.routeProgress = 0;
    this.routePlaying = true;
    this.routePaused = false;
    this.baseLat = points[0].lat;
    this.baseLng = points[0].lng;
    this.baseAlt = points[0].alt;
    this.bearing = bearingBetween(points[0], points[1]);
  }

  public pauseRoute(): void {
    if (this.routePlaying) {
      this.routePlaying = false;
      this.routePaused = true;
      this.speed = 0;
    }
  }

  public resumeRoute(): void {
    if (
      this.routePaused &&
      this.routePoints.length >= 2 &&
      this.routeSegIndex < this.routePoints.length - 1
    ) {
      this.routePlaying = true;
      this.routePaused = false;
    }
  }

  public stopRoute(): void {
    this.routePlaying = false;
    this.routePaused = false;
    this.routeSegIndex = 0;
    this.routeSegDist = 0;
    this.routeProgress = 0;
    this.speed = 0;
  }

  public isRouteActive(): boolean {
    return this.routePoints.length >= 2 && (this.routePlaying || this.routePaused);
  }

  public isRoutePlaying(): boolean {
    return this.routePlaying;
  }

  public isRoutePaused(): boolean {
    return this.routePaused;
  }

  public getBaseCoords(): { lat: number; lng: number; alt: number; bearing: number } {
    return {
      lat: this.baseLat,
      lng: this.baseLng,
      alt: this.baseAlt,
      bearing: this.bearing,
    };
  }

  public static speedForMode(settings: AppSettings, mode: SpeedMode): number {
    if (mode === 'run') return Math.max(0.2, settings.runSpeed);
    if (mode === 'bike') return Math.max(0.2, settings.bikeSpeed);
    return Math.max(0.2, settings.walkSpeed);
  }

  public step(
    dtSecRaw: number,
    settings: AppSettings,
    speedMode: SpeedMode,
    joystick: { bearing: number | null; factor: number },
    nowMs = Date.now(),
    randomFn: () => number = Math.random
  ): SimulationSnapshot {
    const dtSec = clamp(dtSecRaw, 0.05, 2.0);
    const targetSpeed = SimulationEngine.speedForMode(settings, speedMode);
    let routeFinished = false;

    if (joystick.bearing !== null && joystick.factor > 0) {
      const effectiveSpeed = targetSpeed * clamp(joystick.factor, 0, 1);
      const moved = movePoint(
        { lat: this.baseLat, lng: this.baseLng },
        effectiveSpeed * dtSec,
        joystick.bearing
      );
      this.baseLat = moved.lat;
      this.baseLng = moved.lng;
      this.bearing = ((joystick.bearing % 360) + 360) % 360;
      this.speed = effectiveSpeed;
    } else if (this.routePlaying && this.routePoints.length >= 2) {
      let jitterFactor = 1.0;
      if (settings.speedJitterPercent > 0) {
        const ratio = clamp(settings.speedJitterPercent, 0, 50) / 100;
        jitterFactor = 1.0 + (randomFn() * 2 - 1) * ratio;
      }
      const effectiveSpeed = Math.max(0.2, targetSpeed * jitterFactor);
      let remain = effectiveSpeed * dtSec;
      let segIdx = this.routeSegIndex;
      let segDist = this.routeSegDist;

      while (remain > 0 && segIdx < this.routePoints.length - 1) {
        const a = this.routePoints[segIdx];
        const b = this.routePoints[segIdx + 1];
        const segLen = haversineDistance(a, b);
        if (segLen < 0.01) {
          segIdx++;
          segDist = 0;
          continue;
        }
        const left = segLen - segDist;
        if (remain < left) {
          segDist += remain;
          remain = 0;
        } else {
          remain -= left;
          segIdx++;
          segDist = 0;
        }
      }

      if (segIdx >= this.routePoints.length - 1) {
        if (settings.routeLoop) {
          segIdx = 0;
          segDist = 0;
        } else {
          const last = this.routePoints[this.routePoints.length - 1];
          this.baseLat = last.lat;
          this.baseLng = last.lng;
          this.baseAlt = last.alt;
          this.speed = 0;
          this.routePlaying = false;
          this.routePaused = false;
          this.routeSegIndex = segIdx;
          this.routeSegDist = 0;
          this.routeProgress = 1;
          routeFinished = true;
        }
      }

      if (!routeFinished && segIdx < this.routePoints.length - 1) {
        const a = this.routePoints[segIdx];
        const b = this.routePoints[segIdx + 1];
        const segLen = Math.max(0.01, haversineDistance(a, b));
        const segRatio = clamp(segDist / segLen, 0, 1);
        const brg = bearingBetween(a, b);
        const pos = movePoint(a, segDist, brg);
        this.baseLat = pos.lat;
        this.baseLng = pos.lng;
        this.baseAlt = a.alt + (b.alt - a.alt) * segRatio;
        this.bearing = brg;
        this.speed = effectiveSpeed;
        this.routeSegIndex = segIdx;
        this.routeSegDist = segDist;

        let total = 0;
        let covered = 0;
        for (let i = 0; i < this.routePoints.length - 1; i++) {
          const d = haversineDistance(this.routePoints[i], this.routePoints[i + 1]);
          total += d;
          if (i < segIdx) covered += d;
          else if (i === segIdx) covered += segDist;
        }
        this.routeProgress = total > 0 ? clamp(covered / total, 0, 1) : 0;
      }
    } else {
      this.speed = 0;
    }

    // Apply smooth mean-reverting random walk drift
    let effLat = this.baseLat;
    let effLng = this.baseLng;
    let effAlt = this.baseAlt;
    if (settings.randomOffsetEnabled) {
      const damping = 0.72;
      const stepLat = (randomFn() * 2 - 1) * settings.latMaxOffsetMeters * 0.35;
      const stepLng = (randomFn() * 2 - 1) * settings.lonMaxOffsetMeters * 0.35;
      const stepAlt = (randomFn() * 2 - 1) * settings.altRandomOffsetMeters * 0.35;

      this.driftLatM = clamp(
        this.driftLatM * damping + stepLat,
        -settings.latMaxOffsetMeters,
        settings.latMaxOffsetMeters
      );
      this.driftLngM = clamp(
        this.driftLngM * damping + stepLng,
        -settings.lonMaxOffsetMeters,
        settings.lonMaxOffsetMeters
      );
      this.driftAltM = clamp(
        this.driftAltM * damping + stepAlt,
        -settings.altRandomOffsetMeters,
        settings.altRandomOffsetMeters
      );

      effLat += this.driftLatM / 110574;
      effLng +=
        this.driftLngM / (111320 * Math.max(0.01, Math.cos((Math.abs(effLat) * Math.PI) / 180)));
      effAlt += this.driftAltM;
    } else {
      this.driftLatM = 0;
      this.driftLngM = 0;
      this.driftAltM = 0;
    }

    let effAccuracy = Math.max(1, settings.accuracy);
    if (settings.accuracyJitterEnabled) {
      effAccuracy = Math.max(1, effAccuracy * (1 + (randomFn() * 0.4 - 0.2)));
    }

    return {
      location: {
        lat: effLat,
        lng: effLng,
        alt: effAlt,
        bearing: this.bearing,
        speed: this.speed,
        accuracy: effAccuracy,
        satellites: Math.max(1, Math.min(24, Math.round(settings.satellites))),
        timestamp: nowMs,
      },
      routePlaying: this.routePlaying,
      routePaused: this.routePaused,
      routeProgress: this.routeProgress,
      routeFinished,
    };
  }
}
