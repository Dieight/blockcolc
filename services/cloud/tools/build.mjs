import { readFileSync } from 'node:fs';
import { build } from '../../../node_modules/esbuild/lib/main.js';
import { fileURLToPath } from 'node:url';
const root = new URL('../', import.meta.url);
const catalog = JSON.parse(readFileSync(new URL('../../../docs/assets/local-blueprints-manifest.json', import.meta.url), 'utf8'));
const publicBlueprints = ['builtin-small-workshop', 'builtin-timber-house', 'builtin-village-chapel',
  ...catalog.assets.filter(item => item.category === 'building').map(item => item.id)];
await build({footer:{js:'export const publicBlueprints = ' + JSON.stringify(publicBlueprints) + ';'},entryPoints:[fileURLToPath(new URL('../../../packages/domain/src/index.ts',import.meta.url))],
  bundle:true,format:'esm',platform:'node',target:'node24',outfile:fileURLToPath(new URL('build/domain.mjs',root)),
  logLevel:'warning',sourcemap:false});
