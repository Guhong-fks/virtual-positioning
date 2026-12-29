import React from 'react';
import ReactDOM from 'react-dom/client';
import { App } from './App';
import { MiniHudApp } from './components/MiniHudApp';
import './index.css';

const params = new URLSearchParams(window.location.search);
const isHud = params.get('mode') === 'hud';

if (isHud) {
  document.documentElement.style.background = 'transparent';
  document.body.style.background = 'transparent';
}

ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>{isHud ? <MiniHudApp /> : <App />}</React.StrictMode>
);
