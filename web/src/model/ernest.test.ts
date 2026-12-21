import { afterEach, describe, expect, it, vi } from 'vitest';
import { experiment, results } from '../test/fixtures';
import { askErnest, blockStatus, buyBlock, ErnestError, readErnest } from './ernest';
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
    const orphan = ernestSummary(
      { ...experiment(), samples: [] },
      {
        ...results(),
        samples: [{ ...results().samples[0], id: 'missing', cellCycle: null }],
        doseResponse: null,
      },
    );
    expect(orphan.tubes).toEqual([
      expect.objectContaining({ tube: 'missing', role: 'SAMPLE', group: '', dose: null }),
    ]);
    expect(orphan.doseResponse).toBeNull();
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

  it('reads the remaining trial, empty notices and refusals', () => {
    expect(
      readErnest('application/json', '{"answer":"Ok.","trial_remaining":2}').trialRemaining,
    ).toBe(2);
    expect(() => readErnest('application/json', '{"message":"Later."}')).toThrow('Later.');
    expect(() => readErnest('application/json', '{}')).toThrow('Ernest could not answer.');
    expect(() => readErnest('application/json', '{"error":"closed"}')).toThrow(ErnestError);
    expect(() => readErnest('application/x-ndjson', '{"error":"closed"}')).toThrow('closed');
    const ndjson = ['', '{"status":"busy","message":"Wait."}', '{"answer":"Done."}'].join('\n');
    expect(readErnest('application/x-ndjson', ndjson).text).toBe('Wait.\n\nDone.');
    expect(() =>
      readErnest('application/x-ndjson', '{"error":"closed","message":"Monday."}'),
    ).toThrow('Monday.');
    expect(() => readErnest('application/x-ndjson', '\n')).toThrow('Ernest could not answer.');
    expect(readErnest('application/x-ndjson', '{"status":"busy","message":"Wait."}').delayed).toBe(
      true,
    );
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

  it('reuses the account and reports a failed answer', async () => {
    localStorage.setItem('ernest-account', 'kept');
    const fetchStub = vi.fn().mockResolvedValue(
      new Response('{"error":"closed","message":"Monday."}', {
        status: 403,
        headers: { 'Content-Type': 'application/json' },
      }),
    );
    vi.stubGlobal('fetch', fetchStub);
    await expect(askErnest(experiment(), results())).rejects.toThrow('Monday.');
    const body = JSON.parse(
      (fetchStub.mock.calls[0] as [string, RequestInit])[1].body as string,
    ) as {
      account: string;
    };
    expect(body.account).toBe('kept');
  });

  it('reads the block and buys extra time', async () => {
    sessionStorage.setItem('ernest-account', 'session');
    const fetchStub = vi.fn((url: string) => {
      if (String(url).includes('/blocks/current')) {
        return Promise.resolve(
          new Response(JSON.stringify({ active: false, accepting: true, blocks: [] })),
        );
      }
      return Promise.resolve(
        new Response(
          JSON.stringify({ start: '2026-12-20T12:00:00Z', end: '2026-12-20T12:15:00Z' }),
        ),
      );
    });
    vi.stubGlobal('fetch', fetchStub);
    await expect(blockStatus()).resolves.toEqual({ active: false, accepting: true, blocks: [] });
    await expect(buyBlock(15)).resolves.toEqual({
      start: '2026-12-20T12:00:00Z',
      end: '2026-12-20T12:15:00Z',
    });
    expect(localStorage.getItem('ernest-account')).toBe('session');

    vi.stubGlobal(
      'fetch',
      vi.fn(() =>
        Promise.resolve(new Response('{"error":"closed","message":"Monday."}', { status: 403 })),
      ),
    );
    await expect(buyBlock(15)).rejects.toThrow('Monday.');

    vi.stubGlobal(
      'fetch',
      vi.fn(() => Promise.resolve(new Response('{"error":"closed"}', { status: 403 }))),
    );
    await expect(buyBlock(15)).rejects.toThrow('closed');
  });

  it('keeps a parse error when the answer succeeded, and a generic error otherwise', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(() =>
        Promise.resolve(
          new Response('not-json', {
            status: 200,
            headers: { 'Content-Type': 'application/json' },
          }),
        ),
      ),
    );
    await expect(askErnest(experiment(), results())).rejects.toThrow();

    vi.stubGlobal(
      'fetch',
      vi.fn(() => Promise.resolve(new Response('not-json', { status: 500 }))),
    );
    await expect(askErnest(experiment(), results())).rejects.toThrow();

    const parse = vi.spyOn(JSON, 'parse').mockImplementation(() => {
      throw 'bad';
    });
    vi.stubGlobal(
      'fetch',
      vi.fn(() => Promise.resolve(new Response('{}', { status: 200 }))),
    );
    await expect(askErnest(experiment(), results())).rejects.toBe('bad');
    vi.stubGlobal(
      'fetch',
      vi.fn(() => Promise.resolve(new Response('{}', { status: 503 }))),
    );
    await expect(askErnest(experiment(), results())).rejects.toThrow('Ernest could not answer.');
    parse.mockRestore();
  });
});
