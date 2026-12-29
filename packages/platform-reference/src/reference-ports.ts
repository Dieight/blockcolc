import type { ReferenceListenerHandle } from './reference-host';

// These ports are inert defaults for historical UI/contract fixtures. Actual
// browser lifecycle, notifications and downloads live in apps/web/browser-adapters.
const noop = async () => undefined;
const listen = async (_event: string, _listener: (...args: never[]) => unknown): Promise<ReferenceListenerHandle> => ({remove: noop});
export const App = {
  addListener: async (_event: string, _listener: (state: {isActive: boolean}) => unknown) => ({remove: noop}),
  exitApp: noop,
};
export interface PermissionStatus { display: 'prompt' | 'prompt-with-rationale' | 'granted' | 'denied' }
export const LocalNotifications = {
  addListener: listen,
  checkPermissions: async (): Promise<PermissionStatus> => ({display: 'denied'}),
  requestPermissions: async (): Promise<PermissionStatus> => ({display: 'denied'}),
  checkExactNotificationSetting: async (): Promise<{exact_alarm: string}> => ({exact_alarm: 'denied'}),
  changeExactNotificationSetting: noop,
  schedule: async (_request: {notifications: object[]}) => undefined,
  cancel: async (_request: {notifications: {id: number}[]}) => undefined,
};
export const Style = {Light: 'LIGHT'} as const;
export const StatusBar = {
  getInfo: async (): Promise<{visible: boolean}> => ({visible: true}),
  setOverlaysWebView: async (_options: {overlay: boolean}) => undefined,
  setStyle: async (_options: {style: string}) => undefined,
  setBackgroundColor: async (_options: {color: string}) => undefined,
  hide: noop, show: noop,
};
export const Directory = {Cache: 'CACHE'} as const;
export const Encoding = {UTF8: 'utf8'} as const;
export const Filesystem = {
  writeFile: async (_options: {path: string; data: string; directory: string; encoding: string; recursive: boolean}): Promise<{uri: string}> => {
    throw new Error('Legacy host file writing is not supported by the Web reference.');
  },
};
export const Share = {
  canShare: async () => ({value: false}),
  share: async (_options: {title: string; files: string[]}): Promise<void> => {
    throw new Error('Legacy host sharing is not supported by the Web reference.');
  },
};
