import { ReferenceHost, referencePlugin } from './reference-host';
import type { ReferencePlugin } from './reference-host';

interface FocusExportPlugin extends ReferencePlugin {
  availability(): Promise<{ available: boolean; enrolledDate?: string }>;
  publish(options: { snapshot: unknown; days: unknown; replacement: boolean }): Promise<void>;
}
const plugin = referencePlugin<FocusExportPlugin>('FocusExport');

/** Optional same-app bridge; standard builds return unavailable before projection. */
export const nativeFocusExport = {
  availability: () => ReferenceHost.isNativePlatform() ? plugin.availability() : Promise.resolve({ available: false } as { available: boolean; enrolledDate?: string }),
  publish: (options: { snapshot: unknown; days: unknown; replacement: boolean }) => plugin.publish(options),
};
