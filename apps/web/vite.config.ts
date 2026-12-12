import { defineConfig } from 'vite';
import { fileURLToPath } from 'node:url';

import { precacheAppShell } from './pwa-build.ts';

export default defineConfig({
  plugins: [precacheAppShell()],
  resolve: {
    alias: process.env.VITE_BLOCKCOLC_PERFORMANCE_DIAGNOSTICS === 'true' ? [] : [{
      find: /^\.\/performance-probe$/,
      replacement: fileURLToPath(new URL('./src/performance-probe-disabled.ts', import.meta.url)),
    }],
  },
  build: {
    sourcemap: process.env.VITE_BLOCKCOLC_PERFORMANCE_DIAGNOSTICS === 'true' ? 'hidden' : false,
    rollupOptions: {
      output: {
        manualChunks(id) {
          const normalized = id.replaceAll('\\', '/');
          if (normalized.includes('/node_modules/three/')) return 'three';
          return undefined;
        },
      },
    },
  },
});
