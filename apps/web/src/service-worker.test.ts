import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { expect, it, vi } from 'vitest';
import { isBuildAsset } from '../pwa-build';

const urls = ['/', '/manifest.webmanifest', '/assets/index-abc.js', '/assets/index-def.css'];
const revision = 'a'.repeat(24);
const name = 'blockcolc-app-v3-' + revision;
const oldBuild = 'blockcolc-app-v3-' + 'b'.repeat(24);
const worker = readFileSync(new URL('../pwa-worker.js', import.meta.url), 'utf8')
  .replace('/*__BLOCKCOLC_MANIFEST__*/null', JSON.stringify({ revision, urls }));

type RequestLike = { url: string; method: string; mode: string };
type WorkerEvent = {
  request?: RequestLike;
  waitUntil?: (result: Promise<void>) => void;
  respondWith?: (result: Promise<Response>) => void;
};

function setup() {
  const handlers = new Map<string, (event: WorkerEvent) => void>();
  const addAll = vi.fn(async (_entries: Request[]) => {});
  const claim = vi.fn(async () => {});
  const entries = new Map<string, Response>();
  const appCache = {
    addAll,
    put: async (key: string, response: Response) => { entries.set(key, response); },
    match: async (key: string) => entries.get(key),
    delete: async (key: string) => entries.delete(key),
  };
  const shell = new Response('Blockcolc shell');
  const caches = {
    keys: vi.fn(async () => ['blockcolc-app-v1', 'blockcolc-app-v2', oldBuild, name, 'another-app', 'blockcolc-app-v4', 'blockcolc-app-v1-extra']),
    open: vi.fn(async (_name: string) => appCache),
    delete: vi.fn(async (_name: string) => true),
    match: vi.fn(async (request: RequestLike | string, options?: { cacheName: string }) => {
      if (!options) return new Response('another app');
      return request === '/' && options.cacheName === name ? shell : undefined;
    }),
  };
  const fetch = vi.fn(async () => { throw new Error('offline'); });
  runInNewContext(worker, {
    self: { addEventListener: (name: string, handler: (event: WorkerEvent) => void) => handlers.set(name, handler),
      location: { origin: 'https://example.test' }, clients: { claim } },
    caches, URL, Request, Response, fetch,
  });
  return { handlers, caches, addAll, claim, shell, fetch };
}

it('installs one complete same-origin build, then retires only recognized older Blockcolc caches', async () => {
  const { handlers, caches, addAll, claim } = setup();
  let completion: Promise<void> | undefined;
  const event = { waitUntil: (promise: Promise<void>) => { completion = promise; } };
  handlers.get('install')!(event);
  await completion;
  expect(caches.open).toHaveBeenCalledWith(name);
  expect(addAll.mock.calls[0]![0].map(req => [req.url, req.cache, req.mode, req.redirect]))
    .toEqual(urls.map(url => ['https://example.test' + url, 'reload', 'same-origin', 'error']));
  // A future worker in the same cache namespace has begun installing.
  const future = 'blockcolc-app-v3-' + 'c'.repeat(24);
  caches.keys.mockResolvedValue([...await caches.keys(), future]);
  handlers.get('activate')!(event);
  await completion;
  expect(caches.delete.mock.calls).toEqual([['blockcolc-app-v1'], ['blockcolc-app-v2'], [oldBuild]]);
  expect(caches.delete).not.toHaveBeenCalledWith(future);
  expect(claim).toHaveBeenCalledOnce();
});

it('does not activate or retire the previous shell when a required asset is unavailable', async () => {
  const { handlers, addAll, caches, claim } = setup();
  addAll.mockRejectedValueOnce(new Error('asset unavailable'));
  let install: Promise<void> | undefined;
  handlers.get('install')!({ waitUntil: value => { install = value; } });
  await expect(install).rejects.toThrow('asset unavailable');
  expect(caches.delete).not.toHaveBeenCalled();
  expect(claim).not.toHaveBeenCalled();
});

it('uses only the current shell for offline navigation and leaves unlisted resources alone', async () => {
  const { handlers, caches, shell } = setup();
  let response: Promise<Response> | undefined;
  handlers.get('fetch')!({ request: { url: 'https://example.test/scene', method: 'GET', mode: 'navigate' },
    respondWith: value => { response = value; } });
  await expect(response).resolves.toBe(shell);
  expect(caches.match.mock.calls).toEqual([['/', { cacheName: name }]]);
  for (const url of ['https://other.example/assets/index-abc.js', 'https://example.test/private']) {
    const respondWith = vi.fn();
    handlers.get('fetch')!({ request: { url, method: 'GET', mode: 'cors' }, respondWith });
    expect(respondWith).not.toHaveBeenCalled();
  }
});

it('only accepts safe output filenames from Vite', () => {
  expect(isBuildAsset('assets/index-a_b9.js')).toBe(true);
  for (const path of ['index.html', 'assets/../api', '//outside/a.js', 'assets//outside.js', 'https://outside/a.js', 'assets/foo.js.map', 'assets/a%2fb.js', 'assets/path?a.js']) {
    expect(isBuildAsset(path)).toBe(false);
  }
});
