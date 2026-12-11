// The build replaces this marker with the exact production shell.
const BUILD = /*__BLOCKCOLC_MANIFEST__*/null;
const CACHE_NAME = 'blockcolc-app-v3-' + BUILD.revision;
const priorCache = /^(?:blockcolc-app-v[12]|blockcolc-app-v3-[0-9a-f]{24})$/;
const shellPaths = new Set(BUILD.urls);

self.addEventListener('install', event => {
  // addAll commits atomically. Do not evict the previous working shell on a
  // failed install, or take over old tabs before they have finished using it.
  event.waitUntil(caches.open(CACHE_NAME).then(cache => cache.addAll(
    BUILD.urls.map(path => new Request(new URL(path, self.location.origin), {
      mode: 'same-origin', redirect: 'error', cache: 'reload',
    })),
  )));
});

self.addEventListener('activate', event => {
  event.waitUntil((async () => {
    const keys = await caches.keys();
    await Promise.all(keys.filter(key => key !== CACHE_NAME && priorCache.test(key)).map(key => caches.delete(key)));
    await self.clients.claim();
  })());
});

self.addEventListener('fetch', event => {
  const request = event.request;
  const url = new URL(request.url);
  if (request.method !== 'GET' || url.origin !== self.location.origin) return;
  if (shellPaths.has(url.pathname + url.search)) {
    // These exact public files are invariant. Vite sets Vary: Origin; a preload
    // may send an Origin header even though the same-origin install did not.
    event.respondWith(caches.match(request, { cacheName: CACHE_NAME, ignoreVary: true }).then(hit => hit ?? fetch(request)));
  } else if (request.mode === 'navigate') {
    event.respondWith(fetch(request).catch(async () =>
      (await caches.match('/', { cacheName: CACHE_NAME })) ?? Response.error()));
  }
});
