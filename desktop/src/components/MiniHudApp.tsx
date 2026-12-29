import React, { useEffect, useState } from 'react';
import { ExternalLink, GripHorizontal, X } from 'lucide-react';
import type { MiniHudState } from '../core/types';
import { JoystickPad } from './JoystickPad';

const INITIAL_HUD: MiniHudState = {
  isRunning: true,
  speedMode: 'walk',
  speedMps: 1.2,
  walkSpeed: 1.2,
  runSpeed: 3.6,
  bikeSpeed: 10.0,
  routeActive: false,
  routePlaying: false,
  routePaused: false,
  routeProgress: 0,
  lat: 39.908722,
  lng: 116.397499,
  bearing: 0,
  theme: 'light',
};

export const MiniHudApp: React.FC = () => {
  const [state, setState] = useState<MiniHudState>(INITIAL_HUD);

  useEffect(() => {
    const off = window.electronAPI?.onMiniHudState((next) => {
      setState(next);
    });
    return () => {
      off?.();
    };
  }, []);

  useEffect(() => {
    document.documentElement.classList.toggle('dark', state.theme === 'dark');
  }, [state.theme]);

  return (
    <div className="w-screen h-screen flex flex-col items-center justify-start p-2 bg-transparent">
      <div className="w-full rounded-2xl bg-white/95 dark:bg-slate-900/95 border border-slate-200 dark:border-slate-700 shadow-2xl overflow-hidden">
        {/* Draggable Top Strip */}
        <div className="drag-region flex items-center justify-between px-3 py-2 bg-gradient-to-r from-teal-800 to-teal-700 text-white">
          <div className="flex items-center gap-1.5 text-xs font-bold">
            <GripHorizontal className="w-3.5 h-3.5 opacity-80" />
            <span>LumiLoc</span>
            <span
              className={`w-2 h-2 rounded-full ${
                state.isRunning ? 'bg-emerald-300 animate-pulse' : 'bg-slate-400'
              }`}
            />
          </div>
          <div className="no-drag flex items-center gap-1">
            <button
              type="button"
              title="回到主窗口"
              onClick={() => window.electronAPI?.sendHudAction({ type: 'focusMain' })}
              className="p-1 rounded hover:bg-white/15"
            >
              <ExternalLink className="w-3.5 h-3.5" />
            </button>
            <button
              type="button"
              title="关闭悬浮窗"
              onClick={() => window.electronAPI?.sendHudAction({ type: 'closeHud' })}
              className="p-1 rounded hover:bg-white/15"
            >
              <X className="w-3.5 h-3.5" />
            </button>
          </div>
        </div>

        {/* Telemetry */}
        <div className="px-3 pt-2 pb-1 flex items-center justify-between text-[10px] font-mono text-slate-500 dark:text-slate-400">
          <span>
            {state.lat.toFixed(4)}, {state.lng.toFixed(4)}
          </span>
          <span className="text-teal-700 dark:text-teal-300 font-bold">
            {state.speedMps.toFixed(1)} m/s
          </span>
        </div>

        {/* Joystick & Controls */}
        <div className="p-2 pt-0 flex justify-center">
          <JoystickPad
            compact
            enabled={state.isRunning}
            speedMode={state.speedMode}
            walkSpeed={state.walkSpeed}
            runSpeed={state.runSpeed}
            bikeSpeed={state.bikeSpeed}
            routeActive={state.routeActive}
            routePlaying={state.routePlaying}
            onSpeedModeChange={(mode) =>
              window.electronAPI?.sendHudAction({ type: 'setSpeedMode', mode })
            }
            onToggleRoutePause={() =>
              window.electronAPI?.sendHudAction({ type: 'toggleRoutePause' })
            }
            onVectorChange={(bearing, factor) =>
              window.electronAPI?.sendHudAction({ type: 'joystickVector', bearing, factor })
            }
          />
        </div>
      </div>
    </div>
  );
};
