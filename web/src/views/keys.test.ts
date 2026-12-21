import { afterEach, describe, expect, it, vi } from 'vitest';

afterEach(() => {
  vi.unstubAllGlobals();
  vi.resetModules();
});

describe('keys', () => {
  it('writes Windows shortcuts on this platform', async () => {
    const { altShortcut, isShortcut, shortcut } = await import('./keys');
    expect(shortcut('O')).toMatch(/O$/);
    expect(altShortcut('1')).toMatch(/1$/);
    expect(isShortcut(new KeyboardEvent('keydown', { ctrlKey: true }))).toBe(true);
    expect(isShortcut(new KeyboardEvent('keydown', { ctrlKey: true, altKey: true }))).toBe(false);
  });

  it('writes Mac shortcuts when the platform is a Mac', async () => {
    vi.stubGlobal('navigator', { platform: 'MacIntel' });
    const { altShortcut, isShortcut, shortcut } = await import('./keys');
    expect(shortcut('O')).toBe('⌘O');
    expect(altShortcut('1')).toBe('⌥1');
    expect(isShortcut(new KeyboardEvent('keydown', { metaKey: true }))).toBe(true);
    expect(isShortcut(new KeyboardEvent('keydown', { ctrlKey: true }))).toBe(false);
  });
});
