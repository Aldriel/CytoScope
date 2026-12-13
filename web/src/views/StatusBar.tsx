import { useStore } from '../controllers/useStore';
import { useMessages } from '../i18n';
import type { AppModel } from '../model/AppModel';
import { SUBSCRIBE_URL } from '../model/status';

/**
 * Status bar at the bottom of the window: a spinner while a request runs, and the last message,
 * in red for an error. The message is translated again when the language changes. A refusal for
 * lack of a subscription is followed by the link to subscribe, opened beside the application so
 * that the experiment stays open.
 */
export function StatusBar({ model }: { model: AppModel }) {
  const m = useMessages();
  const status = useStore(model.status);
  const busy = useStore(model.busy);
  return (
    <div className="status-bar">
      <span className={busy ? 'spinner' : 'spinner idle'} aria-hidden="true" />
      <span className={status.error ? 'status-text error' : 'status-text'} role="status">
        {status.render(m)}
      </span>
      {status.subscribe && (
        <a href={SUBSCRIBE_URL} target="_blank" rel="noopener noreferrer">
          {m.status.subscribe}
        </a>
      )}
    </div>
  );
}
