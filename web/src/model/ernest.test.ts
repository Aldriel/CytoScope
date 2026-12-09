import { afterEach, describe, expect, it, vi } from 'vitest';
import { experiment, results } from '../test/fixtures';
import { askErnest, readErnest } from './ernest';
import { ernestSummary } from './ernestSummary';

const FORBIDDEN = ['file', 'filename', 'bytes', 'raw', 'spectrum', 'spectra', 'payload'];

function keysOf(value: unknown, found: string[] = []): string[] {
  if (Array.isArray(value)) {
    value.forEach((item) => keysOf(item, found));
  } else if (value !== null && typeof value === 'object') {
    for (const [key, item] of Object.entries(value)) {
      found.push(key);
      keysOf(item, found);
    }
  }
  return found;
}

afterEach(() => {
  vi.unstubAllGlobals();
  sessionStorage.clear();
});

describe('ernestSummary', () => {
  it('keeps the numbers on the results tab and leaves the raw file out', () => {
    const summary = ernestSummary(experiment(), results());
    expect(keysOf(summary).some((key) => FORBIDDEN.includes(key))).toBe(false);
    expect(summary.tubes).toEqual(
      expect.arrayContaining([expect.objectContaining({ tube: 'NC 1', events: 10_000 })]),
    );
    expect(summary.doseResponse).toEqual(
      expect.objectContaining({ fit: expect.objectContaining({ ec50: 8 }) }),
    );
    expect(JSON.stringify(summary)).not.toContain('histogram');
  });
});

describe('readErnest', () => {
  it('reads a single answer', () => {
    expect(readErnest('application/json', '{"answer":"The control is lower."}')).toEqual({
      text: 'The control is lower.',
      delayed: false,
    });
  });

  it('shows the busy notice and then the answer', () => {
    const body = [
      '{"status":"busy","message":"Ernest is busy. This answer will take longer than usual."}',
      '{"answer":"Done."}',
    ].join('\n');
    expect(readErnest('application/x-ndjson', body)).toEqual({
      text: 'Ernest is busy. This answer will take longer than usual.\n\nDone.',
      delayed: true,
    });
  });

  it('shows the closed-window message', () => {
    expect(() =>
      readErnest('application/json', '{"error":"closed","message":"Ernest is available Monday."}'),
    ).toThrow('Ernest is available Monday.');
  });
});

describe('askErnest', () => {
  it('posts the summary to the same site', async () => {
    const fetchStub = vi.fn().mockResolvedValue(
      new Response('{"answer":"The treated group is higher."}', {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }),
    );
    vi.stubGlobal('fetch', fetchStub);
    await expect(askErnest(experiment(), results())).resolves.toEqual({
      text: 'The treated group is higher.',
      delayed: false,
    });
    const [url, init] = fetchStub.mock.calls[0] as [string, RequestInit];
    expect(url).toBe('/api/ernest/explain');
    const body = JSON.parse(init.body as string) as {
      app: string;
      region: string;
      summary: { tubes: unknown[] };
    };
    expect(body.app).toBe('cytoscope');
    expect(body.region).toBe('ca');
    expect(body.summary.tubes.length).toBeGreaterThan(0);
  });
});
