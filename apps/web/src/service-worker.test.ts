import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { expect, it, vi } from 'vitest';

const worker = readFileSync(new URL('../public/sw.js', import.meta.url), 'utf8');

type WorkerEvent = {
  request?: { url: string; method: string; mode: string };
  waitUntil?: (result: Promise<void>) => void;
  respondWith?: (result: Promise<Response>) => void;
};

function setup() {
  const handlers = new Map<string, (event: WorkerEvent) => void>();
  const addAll = vi.fn(async (_entries: string[]) => {});
  const claim = vi.fn(async () => {});
  const shell = new Response('Blockcolc shell');
  const caches = {
    keys: vi.fn(async () => ['blockcolc-app-v1', 'blockcolc-app-v2', 'blockcolc-app-v3', 'another-app', 'blockcolc-app-v1-extra']),
    open: vi.fn(async (_name: string) => ({ addAll })),
    delete: vi.fn(async (_name: string) => true),
    match: vi.fn(async (request: WorkerEvent['request'] | string, options?: { cacheName: string }) => {
      if (!options) return new Response('another app');
      return request === '/' && options.cacheName === 'blockcolc-app-v2' ? shell : undefined;
    }),
  };
  runInNewContext(worker, {
    self: { addEventListener: (name: string, handler: (event: WorkerEvent) => void) => handlers.set(name, handler),
      skipWaiting: vi.fn(), location: { origin: 'https://example.test' }, clients: { claim } },
    caches, URL, Response, fetch: async () => { throw new Error('offline'); },
  });
  return { handlers, caches, addAll, claim, shell };
}

it('precaches the app shell and retires only the older Blockcolc cache', async () => {
  const { handlers, caches, addAll, claim } = setup();
  const promises: Promise<void>[] = [];
  const event = { waitUntil: (promise: Promise<void>) => promises.push(promise) };
  handlers.get('install')!(event);
  handlers.get('activate')!(event);
  await Promise.all(promises);
  expect(promises).toHaveLength(2);
  expect(caches.open).toHaveBeenCalledWith('blockcolc-app-v2');
  expect(addAll).toHaveBeenCalledWith(expect.arrayContaining(['/', '/manifest.webmanifest']));
  expect(caches.delete.mock.calls).toEqual([['blockcolc-app-v1']]);
  expect(claim).toHaveBeenCalledOnce();
});

it('looks only in the current app cache for an offline request and navigation fallback', async () => {
  const { handlers, caches, shell } = setup();
  const request = { url: 'https://example.test/scene', method: 'GET', mode: 'navigate' };
  let response: Promise<Response> | undefined;
  handlers.get('fetch')!({ request, respondWith: value => { response = value; } });
  await expect(response).resolves.toBe(shell);
  expect(caches.match.mock.calls).toEqual([
    [request, { cacheName: 'blockcolc-app-v2' }],
    ['/', { cacheName: 'blockcolc-app-v2' }],
  ]);
});
