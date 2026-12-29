// Historical Web rendering/reference contracts only. No native runtime, plugin
// discovery, device APIs, or third-party bridge are present in this workspace.
export interface ReferenceListenerHandle { remove(): Promise<void> }
export type ReferencePlugin = object;
interface FixtureHost {
  platform: 'android';
  plugins: readonly string[];
  call(plugin: string, method: string, options?: unknown): Promise<unknown>;
}
function fixtureHost(): FixtureHost | undefined {
  // Vite replaces MODE in builds. Ordinary Web bundles cannot activate the
  // historical UI fixture even if a page injects a similarly named global.
  if ((import.meta as ImportMeta & { env?: { MODE?: string } }).env?.MODE !== 'test') return;
  const fixture = (globalThis as { __blockcolcReferenceHost?: FixtureHost }).__blockcolcReferenceHost;
  if (fixture?.platform === 'android' && Array.isArray(fixture.plugins) && typeof fixture.call === 'function') return fixture;
}
export const ReferenceHost = {
  isNativePlatform: () => fixtureHost() !== undefined,
  getPlatform: () => fixtureHost()?.platform ?? 'web',
};
export function referencePlugin<T extends object>(name: string): T {
  return new Proxy({} as T, {
    get(_target, property) {
      if (typeof property !== 'string' || property === 'then') return undefined;
      return async (options?: unknown) => {
        const fixture = fixtureHost();
        if (!fixture?.plugins.includes(name)) throw Object.assign(new Error(`Reference fixture unavailable: ${name}.${property}`), { code: 'UNIMPLEMENTED' });
        return fixture.call(name, property, options);
      };
    },
  });
}
