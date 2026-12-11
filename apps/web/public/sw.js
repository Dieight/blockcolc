const CACHE_VERSION = 2;
const CACHE_NAME = `blockcolc-app-v${CACHE_VERSION}`;
const OWN_CACHE = /^blockcolc-app-v([1-9]\d*)$/;
const APP_SHELL = ['/', '/manifest.webmanifest', '/icons/blockcolc-192.png', '/icons/blockcolc-512.png'];

self.addEventListener('install', event => {
  event.waitUntil(caches.open(CACHE_NAME).then(cache => cache.addAll(APP_SHELL)));
  self.skipWaiting();
});

self.addEventListener('activate', event => {
  event.waitUntil((async () => {
    const keys = await caches.keys();
    const old = keys.filter(key => {
      const version = OWN_CACHE.exec(key);
      return version !== null && Number(version[1]) < CACHE_VERSION;
    });
    await Promise.all(old.map(key => caches.delete(key)));
    await self.clients.claim();
  })());
});

self.addEventListener('fetch', event => {
  const request = event.request;
  if (request.method !== 'GET' || new URL(request.url).origin !== self.location.origin) return;
  event.respondWith(fetch(request).then(response => {
    if (response.ok) {
      const copy = response.clone();
      void caches.open(CACHE_NAME).then(cache => cache.put(request, copy));
    }
    return response;
  }).catch(async () => {
    const cached = await caches.match(request, { cacheName: CACHE_NAME });
    if (cached) return cached;
    if (request.mode === 'navigate') return (await caches.match('/', { cacheName: CACHE_NAME })) ?? Response.error();
    return Response.error();
  }));
});
