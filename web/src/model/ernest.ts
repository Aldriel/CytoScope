/**
 * Asks Ernest about a summary that is already on screen. The token stays on the server.
 */
import { ernestSummary } from './ernestSummary';
import type { Experiment, Results } from './types';

const ACCOUNT_KEY = 'ernest-account';

export interface ErnestReply {
  text: string;
  delayed: boolean;
  trialRemaining?: number;
}

export interface ErnestBlock {
  minutes: number;
  price_cents: number;
}

export interface ActiveBlock {
  active: boolean;
  accepting: boolean;
  blocks: ErnestBlock[];
  start?: string;
  end?: string;
  trial_remaining?: number;
}

/** A refusal from Ernest, with the extra-time prices when the window is closed. */
export class ErnestError extends Error {
  readonly blocks: ErnestBlock[];

  constructor(message: string, blocks: ErnestBlock[] = []) {
    super(message);
    this.name = 'ErnestError';
    this.blocks = blocks;
  }
}

interface ErnestBody {
  answer?: string;
  message?: string;
  error?: string;
  status?: string;
  blocks?: ErnestBlock[];
  trial_remaining?: number;
}

function reply(text: string, delayed: boolean, row: ErnestBody): ErnestReply {
  const result: ErnestReply = { text, delayed };
  if (typeof row.trial_remaining === 'number') {
    result.trialRemaining = row.trial_remaining;
  }
  return result;
}

/** One browser keeps one allowance. The id is not an email address. */
function account(): string {
  const existing = localStorage.getItem(ACCOUNT_KEY) || sessionStorage.getItem(ACCOUNT_KEY);
  if (existing) {
    localStorage.setItem(ACCOUNT_KEY, existing);
    return existing;
  }
  const created = crypto.randomUUID();
  localStorage.setItem(ACCOUNT_KEY, created);
  return created;
}

/** Reads one JSON answer, or the busy notice followed by the answer. */
export function readErnest(contentType: string, body: string): ErnestReply {
  if (contentType.includes('ndjson')) {
    let notice = '';
    let answer = '';
    let last: ErnestBody = {};
    for (const line of body.split('\n')) {
      const trimmed = line.trim();
      if (trimmed === '') {
        continue;
      }
      const row = JSON.parse(trimmed) as ErnestBody;
      last = row;
      if (row.error) {
        throw new ErnestError(row.message ?? row.error, row.blocks ?? []);
      }
      if (row.status === 'busy' && row.message) {
        notice = row.message;
      }
      if (row.answer) {
        answer = row.answer;
      }
    }
    const text = notice && answer ? `${notice}\n\n${answer}` : answer || notice;
    if (text === '') {
      throw new Error('Ernest could not answer.');
    }
    return reply(text, notice !== '', last);
  }
  const row = JSON.parse(body) as ErnestBody;
  if (row.error) {
    throw new ErnestError(row.message ?? row.error, row.blocks ?? []);
  }
  if (!row.answer) {
    throw new Error(row.message ?? 'Ernest could not answer.');
  }
  return reply(row.answer, false, row);
}

function post(path: string, body: object): Promise<Response> {
  return fetch(path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ region: 'ca', account: account(), ...body }),
  });
}

/** The paid block covering this browser, and the prices when the regular hours are closed. */
export async function blockStatus(): Promise<ActiveBlock> {
  const response = await post('/api/ernest/blocks/current', {});
  return (await response.json()) as ActiveBlock;
}

/** Reserves extra time. The card is not charged here. */
export async function buyBlock(minutes: number): Promise<{ start: string; end: string }> {
  const response = await post('/api/ernest/blocks', { minutes });
  const body = (await response.json()) as {
    start?: string;
    end?: string;
    message?: string;
    error?: string;
  };
  if (!response.ok || !body.end || !body.start) {
    throw new ErnestError(body.message ?? body.error ?? 'Ernest could not answer.');
  }
  return { start: body.start, end: body.end };
}

/** Sends the on-screen results. This machine is in Canada, so the question stays in Canada. */
export async function askErnest(experiment: Experiment, results: Results): Promise<ErnestReply> {
  const response = await post('/api/ernest/explain', {
    app: 'cytoscope',
    summary: ernestSummary(experiment, results),
  });
  const type = response.headers.get('Content-Type') ?? '';
  const payload = await response.text();
  try {
    return readErnest(type, payload);
  } catch (error) {
    if (!response.ok && error instanceof Error) {
      throw error;
    }
    if (!response.ok) {
      throw new Error('Ernest could not answer.');
    }
    throw error;
  }
}
