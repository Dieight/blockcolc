import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import type { Plugin } from 'vite';

const publicRoot = new URL('./public/', import.meta.url);
const template = readFileSync(new URL('./pwa-worker.js', import.meta.url), 'utf8');
const fixedFiles = [
  'manifest.webmanifest', 'icons/blockcolc-192.png', 'icons/blockcolc-512.png', 'fonts/fusion-pixel-12px-zh-hans.woff2',
  // These non-hashed bundled sounds used to be runtime-cached. Keep them
  // available offline without caching arbitrary same-origin requests.
  'audio/forest-birds.ogg', 'audio/rain-heavy.ogg', 'audio/rain-light.ogg', 'audio/shore-waves.ogg',
];

// Only local Vite assets can enter the generated manifest; never precache URLs
// from HTML, user data, source maps or a remote server.
export function isBuildAsset(name: string): boolean {
  return name.startsWith('assets/') && !name.endsWith('.map') &&
    name.split('/').every(part => /^[a-zA-Z0-9_-][a-zA-Z0-9._-]*$/.test(part));
}

export function precacheAppShell(): Plugin {
  return {
    name: 'blockcolc-offline-shell', apply: 'build', enforce: 'post',
    generateBundle: {
      order: 'post',
      handler(_options, bundle) {
        const index = bundle['index.html'];
        if (index?.type !== 'asset') this.error('Missing built index.html in the PWA shell.');
        const files = Object.keys(bundle).filter(isBuildAsset).sort();
        const urls = ['/', ...fixedFiles.map(name => '/' + name), ...files.map(name => '/' + name)];
        const hash = createHash('sha256').update(JSON.stringify(urls)).update(index.source);
        for (const name of fixedFiles) hash.update(readFileSync(new URL(name, publicRoot)));
        for (const name of files) {
          const part = bundle[name]!;
          hash.update(part.type === 'chunk' ? part.code : part.source);
        }
        const manifest = { revision: hash.digest('hex').slice(0, 24), urls };
        this.emitFile({ type: 'asset', fileName: 'sw.js',
          source: template.replace('/*__BLOCKCOLC_MANIFEST__*/null', () => JSON.stringify(manifest)) });
      },
    },
  };
}
