import { useEffect, useState } from 'react';
import { useMessages } from '../i18n';
import { askErnest, blockStatus } from '../model/ernest';
import type { Experiment, Results } from '../model/types';

interface Props {
  experiment: Experiment;
  results: Results;
}

/** Asks Ernest to explain the results already computed on this tab. */
export function ErnestPanel({ experiment, results }: Props) {
  const m = useMessages();
  const [busy, setBusy] = useState(false);
  const [text, setText] = useState('');
  const [failed, setFailed] = useState(false);
  const [trialLeft, setTrialLeft] = useState<number | null>(null);
  const [startAt, setStartAt] = useState<number | null>(null);
  const [endAt, setEndAt] = useState<number | null>(null);
  const [now, setNow] = useState(() => Date.now());

  useEffect(() => {
    let ignore = false;
    void blockStatus()
      .then((status) => {
        if (ignore) {
          return;
        }
        const free = status.trial_remaining ?? 0;
        setTrialLeft(typeof status.trial_remaining === 'number' ? status.trial_remaining : null);
        if (free <= 0) {
          setStartAt(status.start ? Date.parse(status.start) : null);
          setEndAt(status.end ? Date.parse(status.end) : null);
        }
      })
      .catch(() => undefined);
    return () => {
      ignore = true;
    };
  }, []);

  useEffect(() => {
    if (endAt === null) {
      return undefined;
    }
    const timer = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(timer);
  }, [endAt]);

  const reserved = startAt !== null && endAt !== null && now < endAt;
  const remaining =
    reserved && startAt !== null && endAt !== null
      ? Math.ceil((endAt - Math.max(now, startAt)) / 1000)
      : 0;

  const ask = () => {
    setBusy(true);
    setFailed(false);
    void askErnest(experiment, results)
      .then((reply) => {
        setText(reply.text);
        setFailed(false);
        if (typeof reply.trialRemaining === 'number') {
          setTrialLeft(reply.trialRemaining);
        }
      })
      .catch((error: unknown) => {
        setText(error instanceof Error ? error.message : m.results.ernest.unavailable);
        setFailed(true);
      })
      .finally(() => setBusy(false));
  };

  return (
    <section className="ernest">
      <div className="row">
        <p className="grow">{m.results.ernest.intro}</p>
        {trialLeft !== null && trialLeft > 0 && (
          <p className="ernest-remaining">{m.results.ernest.free(trialLeft)}</p>
        )}
        {reserved && <p className="ernest-remaining">{m.results.ernest.left(remaining)}</p>}
        <button type="button" disabled={busy} onClick={ask}>
          {busy ? m.results.ernest.asking : m.results.ernest.ask}
        </button>
      </div>
      {text !== '' && (
        <p className={failed ? 'status-text error ernest-answer' : 'ernest-answer'}>{text}</p>
      )}
    </section>
  );
}
