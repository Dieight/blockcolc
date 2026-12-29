import { ReferenceHost, referencePlugin } from './reference-host';
import type { ReferencePlugin } from './reference-host';

export interface BlockcolcSettingsPlugin extends ReferencePlugin {
  openNotificationSettings(): Promise<void>;
  getBackgroundHealth(): Promise<BackgroundHealth>;
  openBatterySettings(): Promise<void>;
}

export interface BackgroundHealth {
  batteryOptimizationsIgnored: boolean;
  powerSaveMode: boolean;
  manufacturer: string;
  apiLevel: number;
  exitHistory: Array<{ timestampMs: number; reason: number; importance: number; pssKb: number; rssKb: number; process: 'app' | 'other' }>;
  rendererExitAtMs: number;
  rendererCrashed: boolean;
}

const blockcolcSettings = referencePlugin<BlockcolcSettingsPlugin>('SettingsPlugin');

/** Opens the OS app-notification settings for this app. Returns false on non-native platforms. */
export async function openSystemNotificationSettings(): Promise<boolean> {
  if (!ReferenceHost.isNativePlatform()) return false;
  await blockcolcSettings.openNotificationSettings();
  return true;
}

export async function readBackgroundHealth(): Promise<BackgroundHealth | null> {
  if (!ReferenceHost.isNativePlatform()) return null;
  return blockcolcSettings.getBackgroundHealth();
}

/** Opens a user-controlled settings page; does not request a whitelist or change policy. */
export async function openSystemBatterySettings(): Promise<boolean> {
  if (!ReferenceHost.isNativePlatform()) return false;
  await blockcolcSettings.openBatterySettings();
  return true;
}
