import { afterEach, describe, expect, it, vi } from 'vitest';
import { isReferenceHost } from '../src';
import { referencePlugin } from '../src/reference-host';

describe('synthetic-only Web reference host', () => {
  afterEach(() => vi.unstubAllGlobals());
  it('does not discover a retired installed/native Capacitor environment', async () => {
    vi.stubGlobal('Capacitor', { isNativePlatform: () => true, getPlatform: () => 'android' });
    expect(isReferenceHost()).toBe(false);
    await expect(referencePlugin<{ status(): Promise<unknown> }>('AppUpdate').status()).rejects.toMatchObject({code: 'UNIMPLEMENTED'});
  });
  it('accepts only named synthetic fixtures in test mode', async () => {
    const call = vi.fn().mockResolvedValue({status: 'ok'});
    vi.stubGlobal('__blockcolcReferenceHost', { platform: 'android', plugins: ['QWeatherNative'], call });
    expect(isReferenceHost()).toBe(true);
    const fixture = referencePlugin<{ getCurrentWeather(): Promise<unknown> }>('QWeatherNative');
    await expect(fixture.getCurrentWeather()).resolves.toEqual({status: 'ok'});
    expect(call).toHaveBeenCalledWith('QWeatherNative','getCurrentWeather',undefined);
    await expect(referencePlugin<{ status(): Promise<unknown> }>('AppUpdate').status()).rejects.toMatchObject({code:'UNIMPLEMENTED'});
    expect(call).toHaveBeenCalledTimes(1);
  });
});
