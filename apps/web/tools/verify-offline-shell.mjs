// Exercise the production PWA, not a development server or a mocked worker.
import assert from 'node:assert/strict';
import { chromium } from '@playwright/test';
import { preview } from 'vite';

const server = await preview({ preview: { host: '127.0.0.1', port: 0, open: false } });
let browser;
try {
  const origin = server.resolvedUrls.local[0];
  browser = await chromium.launch();
  const context = await browser.newContext({ locale: 'zh-CN' });
  const install = await context.newPage();
  await install.goto(origin);
  await install.waitForFunction(() => document.documentElement.dataset.bootstrapState === 'ready');
  await install.waitForFunction(() => !!navigator.serviceWorker.controller, undefined, { timeout: 60_000 });
  const cached = await install.evaluate(async () => {
    const names = await caches.keys();
    const app = names.find(name => /^blockcolc-app-v3-[a-f0-9]{24}$/.test(name));
    return app ? (await (await caches.open(app)).keys()).map(request => new URL(request.url).pathname) : [];
  });
  assert(cached.includes('/') && cached.some(path => path.endsWith('.css')) && cached.some(path => path.endsWith('.js')));
  // No prior controlled page load, browser HTTP cache, or origin server can
  // supply the next document, JS, or lazy chunks.
  const cdp = await context.newCDPSession(install);
  await cdp.send('Network.clearBrowserCache');
  await install.close();
  await context.setOffline(true);
  const offline = await context.newPage();
  const served = [];
  offline.on('pageerror', err => console.error('Offline page error:', err.message));
  offline.on('requestfailed', req => console.error('Offline request failure:', req.url(), req.failure()));
  offline.on('response', response => { if (response.fromServiceWorker()) served.push(response.url()); });
  await offline.goto(origin, { waitUntil: 'domcontentloaded' });
  await offline.waitForFunction(() => document.documentElement.dataset.bootstrapState === 'ready');
  await offline.getByRole('button', { name: '关闭新手教程' }).click();
  await offline.getByRole('button', { name: '开始建造' }).click({ timeout: 15_000 });
  await offline.getByRole('button', { name: '设置', exact: true }).click();
  await offline.getByRole('heading', { name: '设置', exact: true }).waitFor();
  assert(await offline.evaluate(async () => (await fetch('/audio/rain-light.ogg')).ok));
  assert(served.includes(origin) && served.some(url => url.endsWith('.js')) && served.some(url => url.endsWith('.css')));
  console.log('PASS: first online install → closed tab + cleared HTTP cache → offline cold launch and Settings (' + cached.length + ' shell URLs).');
} finally {
  await browser?.close();
  await server.close();
}
