import { describe, expect, it } from 'vitest';
import { messagesOf } from '../i18n';
import { ApiError } from './api';
import { failure, fromError, info, READY } from './status';

const en = messagesOf('en');
const fr = messagesOf('fr');

describe('status', () => {
  it('writes informative and failure messages in the current language', () => {
    expect(READY.error).toBe(false);
    expect(info((m) => m.status.analyzing).render(fr)).toBe(fr.status.analyzing);
    const noTubes = failure((m) => m.error.noTubes);
    expect(noTubes.error).toBe(true);
    expect(noTubes.render(en)).toBe('Error: load tubes first.');
  });

  it('explains API errors by their kind, with the detail', () => {
    expect(fromError(new ApiError('No $TEXT segment', 400, 'PARSING')).render(en)).toBe(
      'Error: invalid FCS file (No $TEXT segment)',
    );
    expect(
      [
        'INVALID_INPUT',
        'NOT_FOUND',
        'EXPIRED',
        'TOO_LARGE',
        'BUSY',
        'PAYMENT_REQUIRED',
        'UNEXPECTED',
      ].map((kind) => fromError(new ApiError('detail', 400, kind as never)).render(en)),
    ).toEqual([
      'Error: invalid input (detail)',
      'Error: item not found (detail)',
      'Error: session expired (detail)',
      'Error: file too large (50 MB at most) (detail)',
      'Error: the server is very busy; try again in a few minutes (detail)',
      'Error: file limit reached (detail)',
      'Error: unexpected error (detail)',
    ]);
    expect(fromError(new ApiError('detail', 402, 'PAYMENT_REQUIRED')).render(fr)).toBe(
      'Erreur : limite de fichiers atteinte (detail)',
    );
  });

  it('marks a refusal that a subscription lifts, whoever answered it', () => {
    const fromServer = fromError(new ApiError('Free trial is five files', 402, 'PAYMENT_REQUIRED'));
    expect(fromServer.subscribe).toBe(true);
    // The gate in front of the application answers 402 without a kind.
    const fromGate = fromError(new ApiError('Your free trial covered 5 files.', 402, null));
    expect(fromGate.subscribe).toBe(true);
    expect(fromGate.render(en)).toBe(
      'Error: file limit reached (Your free trial covered 5 files.)',
    );
    expect(fromError(new ApiError('detail', 400, 'PARSING')).subscribe).toBeUndefined();
    expect(fromError(new ApiError('Server unreachable', 0, null)).subscribe).toBeUndefined();
    expect(fromError(new Error('boom')).subscribe).toBeUndefined();
  });

  it('treats a kind added by a newer server as unexpected', () => {
    expect(fromError(new ApiError('detail', 418, 'NOT_INVENTED_YET' as never)).render(en)).toBe(
      'Error: unexpected error (detail)',
    );
  });

  it('tells that the server does not answer', () => {
    expect(fromError(new ApiError('Server unreachable', 0, null)).render(en)).toBe(
      'Error: the server does not answer; try again in a moment',
    );
  });

  it('treats other failures as unexpected', () => {
    expect(fromError(new ApiError('HTTP 502', 502, null)).render(en)).toBe(
      'Error: unexpected error (HTTP 502)',
    );
    expect(fromError(new Error('boom')).render(en)).toBe('Error: unexpected error (boom)');
    expect(fromError('odd').render(en)).toBe('Error: unexpected error (odd)');
    expect(fromError(new Error('')).render(en)).toBe('Error: unexpected error');
  });
});
