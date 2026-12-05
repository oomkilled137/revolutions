import { svelte } from '@sveltejs/vite-plugin-svelte';
import { readdirSync, readFileSync } from 'node:fs';
import { createHash } from 'node:crypto';
import type { Plugin } from 'vite';
import { defineConfig } from 'vitest/config';

/**
 * Writes the service worker (src/sw.ts, bundled on its own) with the build's file list, so it
 * precaches exactly this deploy's app shell, and a new deploy is a new cache (see src/sw.ts).
 */
function serviceWorker(): Plugin {
  return {
    name: 'revolutions-sw',
    apply: 'build',
    async generateBundle(_, bundle) {
      const files = Object.keys(bundle).filter((f) => !f.endsWith('.map'));
      const shell = ['/', ...files.map((f) => '/' + f), ...readdirSync('public').map((f) => '/' + f)];
      const version = createHash('sha256').update(shell.join('\n')).digest('hex').slice(0, 12);
      const { build } = await import('vite');
      const out = await build({
        configFile: false,
        logLevel: 'warn',
        build: {
          write: false,
          lib: { entry: 'src/sw.ts', formats: ['es'], fileName: () => 'sw.js' },
          minify: true,
        },
        define: {
          __SHELL__: JSON.stringify(shell),
          __VERSION__: JSON.stringify(version),
        },
      });
      const result = Array.isArray(out) ? out[0] : out;
      if (!('output' in result)) throw new Error('service worker build gave no output');
      const chunk = result.output.find((o) => o.type === 'chunk');
      if (!chunk || chunk.type !== 'chunk') throw new Error('service worker build gave no chunk');
      this.emitFile({ type: 'asset', fileName: 'sw.js', source: chunk.code });
    },
  };
}

const pkg = JSON.parse(readFileSync(new URL('./package.json', import.meta.url), 'utf8'));

export default defineConfig({
  plugins: [svelte(), serviceWorker()],
  define: { __APP_VERSION__: JSON.stringify(process.env.REVOLUTIONS_VERSION ?? pkg.version) },
  server: {
    // `npm run dev` against a local server (docs/SERVER.md, Local development): /api/x -> :8080/x,
    // the same as the web container's Caddy does.
    proxy: {
      '/api': { target: 'http://localhost:8080', rewrite: (p) => p.replace(/^\/api/, '') },
    },
  },
  test: {
    environment: 'jsdom',
    include: ['src/**/*.test.ts', 'worker/**/*.test.ts'],
  },
});
