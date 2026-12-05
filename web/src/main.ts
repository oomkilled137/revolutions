import { mount } from 'svelte';
import App from './App.svelte';
import './theme.css';

mount(App, { target: document.getElementById('app')! });

// The app shell works offline once the service worker has cached it (src/sw.ts). A new deploy
// is picked up on the next load. Not in development, where Vite serves the files.
if ('serviceWorker' in navigator && import.meta.env.PROD) {
  addEventListener('load', () => navigator.serviceWorker.register('/sw.js').catch((e) => console.warn('No service worker', e)));
}
