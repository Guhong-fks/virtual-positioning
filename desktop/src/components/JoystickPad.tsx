import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Bike, Footprints, Pause, Play, Zap } from 'lucide-react';
import type { SpeedMode } from '../core/types';

interface JoystickPadProps {
  enabled: boolean;
  speedMode: SpeedMode;
  walkSpeed: number;
  runSpeed: number;
  bikeSpeed: number;
  routeActive: boolean;
  routePlaying: boolean;
  onSpeedModeChange: (mode: SpeedMode) => void;
  onToggleRoutePause: () => void;
  onVectorChange: (bearing: number | null, speedFactor: number) => void;
  compact?: boolean;
}

export const JoystickPad: React.FC<JoystickPadProps> = ({
  enabled,
  speedMode,
  walkSpeed,
  runSpeed,
  bikeSpeed,
  routeActive,
  routePlaying,
  onSpeedModeChange,
  onToggleRoutePause,
  onVectorChange,
  compact = false,
}) => {
  const padRef = useRef<HTMLDivElement | null>(null);
  const draggingRef = useRef(false);
  const [knob, setKnob] = useState({ x: 0, y: 0 });
  const keysRef = useRef<Set<string>>(new Set());

  const radius = compact ? 34 : 40;

  const emitFromOffset = useCallback(
    (dx: number, dy: number) => {
      const dist = Math.hypot(dx, dy);
      if (dist < 4) {
        setKnob({ x: 0, y: 0 });
        onVectorChange(null, 0);
        return;
      }
      const clamped = Math.min(dist, radius);
      const nx = (dx / dist) * clamped;
      const ny = (dy / dist) * clamped;
      setKnob({ x: nx, y: ny });
      const bearing = ((Math.atan2(dx, -dy) * 180) / Math.PI + 360) % 360;
      onVectorChange(bearing, clamped / radius);
    },
    [onVectorChange, radius]
  );

  const handlePointer = useCallback(
    (clientX: number, clientY: number) => {
      const el = padRef.current;
      if (!el) return;
      const rect = el.getBoundingClientRect();
      emitFromOffset(clientX - (rect.left + rect.width / 2), clientY - (rect.top + rect.height / 2));
    },
    [emitFromOffset]
  );

  useEffect(() => {
    const onMove = (e: PointerEvent) => {
      if (!draggingRef.current) return;
      handlePointer(e.clientX, e.clientY);
    };
    const onUp = () => {
      if (!draggingRef.current) return;
      draggingRef.current = false;
      setKnob({ x: 0, y: 0 });
      onVectorChange(null, 0);
    };
    window.addEventListener('pointermove', onMove);
    window.addEventListener('pointerup', onUp);
    return () => {
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', onUp);
    };
  }, [handlePointer, onVectorChange]);

  // WASD / Arrow keyboard roaming
  useEffect(() => {
    const updateKeys = () => {
      if (!enabled) return;
      let dx = 0;
      let dy = 0;
      const k = keysRef.current;
      if (k.has('w') || k.has('arrowup')) dy -= 1;
      if (k.has('s') || k.has('arrowdown')) dy += 1;
      if (k.has('a') || k.has('arrowleft')) dx -= 1;
      if (k.has('d') || k.has('arrowright')) dx += 1;

      if (dx === 0 && dy === 0) {
        if (!draggingRef.current) {
          setKnob({ x: 0, y: 0 });
          onVectorChange(null, 0);
        }
      } else {
        emitFromOffset(dx * radius, dy * radius);
      }
    };

    const onKeyDown = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement | null)?.tagName;
      if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return;
      const key = e.key.toLowerCase();
      if (['w', 'a', 's', 'd', 'arrowup', 'arrowdown', 'arrowleft', 'arrowright'].includes(key)) {
        e.preventDefault();
        keysRef.current.add(key);
        updateKeys();
      }
    };

    const onKeyUp = (e: KeyboardEvent) => {
      const key = e.key.toLowerCase();
      if (keysRef.current.delete(key)) {
        updateKeys();
      }
    };

    window.addEventListener('keydown', onKeyDown);
    window.addEventListener('keyup', onKeyUp);
    return () => {
      window.removeEventListener('keydown', onKeyDown);
      window.removeEventListener('keyup', onKeyUp);
    };
  }, [enabled, emitFromOffset, onVectorChange, radius]);

  const modes: Array<{ key: SpeedMode; label: string; spd: number; icon: React.ReactNode }> = [
    { key: 'walk', label: '步行', spd: walkSpeed, icon: <Footprints className="w-3.5 h-3.5" /> },
    { key: 'run', label: '跑步', spd: runSpeed, icon: <Zap className="w-3.5 h-3.5" /> },
    { key: 'bike', label: '骑行', spd: bikeSpeed, icon: <Bike className="w-3.5 h-3.5" /> },
  ];

  const padSize = compact ? 'w-24 h-24' : 'w-28 h-28';

  return (
    <div
      className={`bg-white/92 dark:bg-slate-900/92 backdrop-blur-md border border-slate-200 dark:border-slate-700/80 rounded-2xl shadow-xl select-none flex flex-col items-center gap-2.5 ${
        compact ? 'p-3 w-[220px]' : 'p-3.5 w-[216px]'
      }`}
    >
      {/* Interactive Rocker */}
      <div
        ref={padRef}
        onPointerDown={(e) => {
          if (!enabled) return;
          draggingRef.current = true;
          handlePointer(e.clientX, e.clientY);
        }}
        className={`relative ${padSize} rounded-full bg-slate-100 dark:bg-slate-800/90 border border-slate-200 dark:border-slate-700 flex items-center justify-center touch-none ${
          enabled ? 'cursor-pointer' : 'opacity-45 cursor-not-allowed'
        }`}
      >
        <span className="absolute top-1.5 text-[10px] font-bold text-slate-400">N</span>
        <span className="absolute bottom-1.5 text-[10px] font-bold text-slate-400">S</span>
        <span className="absolute left-2 text-[10px] font-bold text-slate-400">W</span>
        <span className="absolute right-2 text-[10px] font-bold text-slate-400">E</span>
        <div
          style={{ transform: `translate(${knob.x}px, ${knob.y}px)` }}
          className="w-9 h-9 rounded-full bg-gradient-to-br from-teal-500 to-emerald-600 shadow-lg shadow-teal-500/35 border-2 border-white transition-transform duration-75"
        />
      </div>

      {/* 3-Speed Mode Segmented Bar */}
      <div className="grid grid-cols-3 gap-1 w-full bg-slate-100 dark:bg-slate-800 p-1 rounded-xl">
        {modes.map((m) => {
          const active = speedMode === m.key;
          return (
            <button
              key={m.key}
              type="button"
              onClick={() => onSpeedModeChange(m.key)}
              title={`${m.label} ${m.spd.toFixed(1)} m/s`}
              className={`flex flex-col items-center justify-center py-1.5 rounded-lg text-[10px] font-semibold transition ${
                active
                  ? 'bg-teal-700 text-white shadow-sm'
                  : 'text-slate-500 dark:text-slate-400 hover:text-slate-800 dark:hover:text-slate-200'
              }`}
            >
              {m.icon}
              <span className="mt-0.5 leading-none">{m.label}</span>
              <span className="text-[9px] opacity-80 font-mono mt-0.5">{m.spd.toFixed(1)}</span>
            </button>
          );
        })}
      </div>

      {/* Route Pause / Resume Capsule (visible whenever route is active) */}
      {routeActive && (
        <button
          type="button"
          onClick={onToggleRoutePause}
          className={`w-full h-8 rounded-full flex items-center justify-center gap-1.5 text-xs font-bold transition ${
            routePlaying
              ? 'bg-white dark:bg-slate-800 text-teal-700 dark:text-teal-300 border border-teal-600 hover:bg-teal-50 dark:hover:bg-slate-700'
              : 'bg-teal-700 hover:bg-teal-600 text-white shadow-sm'
          }`}
        >
          {routePlaying ? <Pause className="w-3.5 h-3.5" /> : <Play className="w-3.5 h-3.5" />}
          {routePlaying ? '暂停路线' : '继续移动'}
        </button>
      )}
    </div>
  );
};
