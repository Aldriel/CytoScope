import type { Messages } from '../i18n';
import { ApiError } from './api';
import type { ErrorKind } from './types';

/**
 * Message of the status bar. It keeps how to write itself rather than a text, so that it is
 * translated again when the language changes.
 */
export interface StatusMessage {
  /** Whether the message reports a failure (shown in red). */
  readonly error: boolean;
  /** Whether a subscription lifts the failure: the status bar then adds {@link SUBSCRIBE_URL}. */
  readonly subscribe?: boolean;
  /** Writes the message in a language. */
  render(m: Messages): string;
}

/** Informative message. */
export const info = (text: (m: Messages) => string): StatusMessage => ({
  error: false,
  render: text,
});

/** Error message without technical detail, such as a validation error. */
export const failure = (text: (m: Messages) => string): StatusMessage => ({
  error: true,
  render: (m) => m.status.error(text(m)),
});

export const READY = info((m) => m.status.ready);

/** Order page of Metabolix with CytoScope already chosen. */
export const SUBSCRIBE_URL = 'https://metabolix.ca/billing/?apps=cytoscope';

/** Status of a refusal for lack of a subscription, from the server or from the gate before it. */
const PAYMENT_REQUIRED_STATUS = 402;

/** Translated explanation of each category of failure, as in the desktop application. */
const EXPLANATIONS: Record<ErrorKind, (m: Messages) => string> = {
  PARSING: (m) => m.error.parsing,
  INVALID_INPUT: (m) => m.error.invalidInput,
  NOT_FOUND: (m) => m.error.notFound,
  EXPIRED: (m) => m.error.expired,
  TOO_LARGE: (m) => m.error.tooLarge,
  BUSY: (m) => m.error.busy,
  PAYMENT_REQUIRED: (m) => m.error.paymentRequired,
  UNEXPECTED: (m) => m.error.unexpected,
};

/**
 * The explanation of a kind. The kind is read from the server's answer: one this client does not
 * know, sent by a newer server, is explained as unexpected instead of failing while the status
 * bar is drawn, which would empty the page.
 */
const explanationOf = (kind: string | null): ((m: Messages) => string) =>
  kind !== null && Object.hasOwn(EXPLANATIONS, kind)
    ? EXPLANATIONS[kind as ErrorKind]
    : EXPLANATIONS.UNEXPECTED;

/**
 * Describes a failure: a translated explanation followed by the technical detail given by the
 * server (in English), such as "Error: invalid FCS file (no $TEXT segment)".
 *
 * @param e error thrown by an operation, usually an {@link ApiError}
 */
export function fromError(e: unknown): StatusMessage {
  if (e instanceof ApiError && e.status === 0) {
    return failure((m) => m.error.server);
  }
  const unpaid = e instanceof ApiError && e.status === PAYMENT_REQUIRED_STATUS;
  // The gate answers without a kind.
  const kind = e instanceof ApiError ? (e.kind ?? (unpaid ? 'PAYMENT_REQUIRED' : null)) : null;
  const explain = explanationOf(kind);
  const detail = e instanceof Error ? e.message : String(e);
  const message = failure((m) => (detail ? m.status.errorDetail(explain(m), detail) : explain(m)));
  return unpaid ? { ...message, subscribe: true } : message;
}
