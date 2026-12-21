import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { MessagesContext, messagesOf } from '../i18n';
import { experiment, results } from '../test/fixtures';
import { ErnestPanel } from './ErnestPanel';

const en = messagesOf('en');

function renderPanel() {
  return render(
    <MessagesContext.Provider value={en}>
      <ErnestPanel experiment={experiment()} results={results()} />
    </MessagesContext.Provider>,
  );
}

afterEach(() => {
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

describe('ErnestPanel', () => {
  it('shows the free questions and the answer', async () => {
    const user = userEvent.setup();
    vi.stubGlobal(
      'fetch',
      vi.fn((url: string) => {
        if (String(url).includes('/blocks/current')) {
          return Promise.resolve(
            new Response(
              JSON.stringify({ active: false, accepting: true, blocks: [], trial_remaining: 2 }),
            ),
          );
        }
        return Promise.resolve(
          new Response('{"answer":"The treated group is higher.","trial_remaining":1}', {
            headers: { 'Content-Type': 'application/json' },
          }),
        );
      }),
    );
    renderPanel();
    expect(await screen.findByText('2 free questions')).toBeTruthy();
    await user.click(screen.getByRole('button', { name: 'Ask Ernest' }));
    expect(await screen.findByText('The treated group is higher.')).toBeTruthy();
    expect(screen.getByText('1 free question')).toBeTruthy();
  });

  it('shows the reserved time and an error that is not an Error', async () => {
    const user = userEvent.setup();
    const start = new Date(Date.now() - 1_000).toISOString();
    const end = new Date(Date.now() + 90_000).toISOString();
    vi.stubGlobal(
      'fetch',
      vi.fn((url: string) => {
        if (String(url).includes('/blocks/current')) {
          return Promise.resolve(
            new Response(
              JSON.stringify({
                active: true,
                accepting: true,
                blocks: [],
                trial_remaining: 0,
                start,
                end,
              }),
            ),
          );
        }
        return Promise.reject('offline');
      }),
    );
    renderPanel();
    expect(await screen.findByText(/min|0:/)).toBeTruthy();
    await user.click(screen.getByRole('button', { name: 'Ask Ernest' }));
    expect(await screen.findByText('Ernest could not answer.')).toBeTruthy();
  });

  it('shows the message of a failed question', async () => {
    const user = userEvent.setup();
    vi.stubGlobal(
      'fetch',
      vi.fn((url: string) => {
        if (String(url).includes('/blocks/current')) {
          return Promise.reject(new Error('offline'));
        }
        return Promise.resolve(
          new Response('{"error":"closed","message":"Ernest is available Monday."}', {
            status: 403,
            headers: { 'Content-Type': 'application/json' },
          }),
        );
      }),
    );
    renderPanel();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Ask Ernest' })).toBeTruthy());
    await user.click(screen.getByRole('button', { name: 'Ask Ernest' }));
    expect(await screen.findByText('Ernest is available Monday.')).toBeTruthy();
  });

  it('hides the trial count when the window has no reservation', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(() =>
        Promise.resolve(
          new Response(JSON.stringify({ active: false, accepting: true, blocks: [] })),
        ),
      ),
    );
    renderPanel();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Ask Ernest' })).toBeTruthy());
    expect(screen.queryByText(/free question/)).toBeNull();
  });

  it('ignores a block answer that arrives after the panel is gone', async () => {
    let resolveStatus: (value: Response) => void = () => undefined;
    vi.stubGlobal(
      'fetch',
      vi.fn(
        () =>
          new Promise<Response>((resolve) => {
            resolveStatus = resolve;
          }),
      ),
    );
    const view = renderPanel();
    view.unmount();
    resolveStatus(
      new Response(
        JSON.stringify({ active: false, accepting: true, blocks: [], trial_remaining: 3 }),
      ),
    );
    await Promise.resolve();
  });
});
