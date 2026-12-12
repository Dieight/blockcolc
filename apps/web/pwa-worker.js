// The build replaces this marker with the exact production shell.
const BUILD = /*__BLOCKCOLC_MANIFEST__*/null;
const CACHE_NAME = 'blockcolc-app-v3-' + BUILD.revision;
const priorCache = /^(?:blockcolc-app-v[12]|blockcolc-app-v3-[0-9a-f]{24})$/;
const shellPaths = new Set(BUILD.urls);
const retirementRecord = '/.blockcolc-pwa-predecessors';
const canRetire = key => typeof key === 'string' && key !== CACHE_NAME && priorCache.test(key);

self.addEventListener('install', event => {
  // addAll commits atomically. Do not evict the previous working shell on a
  // failed install, or take over old tabs before they have finished using it.
  event.waitUntil((async () => {
    // A later build may already be installing when this worker finally
    // activates. Retire only predecessors observed *before* creating our cache.
    const predecessors = (await caches.keys()).filter(canRetire);
    const cache = await caches.open(CACHE_NAME);
    await cache.addAll(BUILD.urls.map(path => new Request(new URL(path, self.location.origin), {
      mode: 'same-origin', redirect: 'error', cache: 'reload',
    })));
    // Install and activate may run in different worker processes.
    await cache.put(retirementRecord, new Response(JSON.stringify(predecessors)));
  })());
});

self.addEventListener('activate', event => {
  event.waitUntil((async () => {
    const cache = await caches.open(CACHE_NAME);
    const record = await cache.match(retirementRecord);
    const predecessors = record ? await record.json().catch(() => []) : [];
    if (Array.isArray(predecessors)) await Promise.all(predecessors.filter(canRetire).map(key => caches.delete(key)));
    await cache.delete(retirementRecord);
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
