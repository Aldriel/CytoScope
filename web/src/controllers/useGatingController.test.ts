import { renderHook, waitFor } from '@testing-library/react';
import { createElement, type ReactNode } from 'react';
import { describe, expect, it } from 'vitest';
import { MessagesContext, messagesOf } from '../i18n';
import { AppModel } from '../model/AppModel';
import { fakeApi, workspace } from '../test/fixtures';
import type { ChannelView } from '../model/types';
import { axesFor, useGatingController } from './useGatingController';

const en = messagesOf('en');
const wrapper = ({ children }: { children: ReactNode }) =>
  createElement(MessagesContext.Provider, { value: en }, children);

const channel = (name: string): ChannelView => ({
  name,
  label: '',
  displayName: name,
  range: 1000,
  kind: 'fluorescence',
  defaultScale: 'LINEAR',
});

describe('axesFor', () => {
  const leaf = {
    id: 'p1',
    name: 'Cells',
    gate: {
      type: 'rectangle' as const,
      xChannel: 'FSC-A',
      yChannel: 'SSC-A',
      xMin: 0,
      xMax: 1,
      yMin: 0,
      yMax: 1,
    },
    children: [],
  };

  it('uses the gates of the children, otherwise the scatter channels', () => {
    expect(
      axesFor(
        {
          id: 'all',
          name: 'All',
          gate: null,
          children: [leaf],
        },
        [channel('FSC-A'), channel('SSC-A')],
      ),
    ).toEqual({ x: 'FSC-A', y: 'SSC-A' });
    expect(axesFor(leaf, [channel('FSC-A'), channel('SSC-A')])).toEqual({
      x: 'FSC-A',
      y: 'SSC-A',
    });
    expect(axesFor(leaf, [channel('FL1-A'), channel('FL2-A')])).toEqual({
      x: 'FL1-A',
      y: 'FL2-A',
    });
    expect(axesFor(leaf, [channel('FL1-A')])).toEqual({ x: 'FL1-A', y: null });
    expect(axesFor(leaf, [])).toEqual({ x: '', y: null });
  });
});

describe('useGatingController', () => {
  it('opens a population and falls back when the shown one disappears', async () => {
    const api = fakeApi();
    const model = new AppModel(api);
    await model.openExample('cadmium', 'Cadmium', 'en');
    const { result, rerender } = renderHook(({ active }) => useGatingController(model, active), {
      wrapper,
      initialProps: { active: true },
    });
    await waitFor(() => expect(result.current.population?.id).toBe('all'));
    const roles = model.workspace.get()!;
    model.workspace.set({
      ...roles,
      experiment: {
        ...roles.experiment,
        samples: roles.experiment.samples.map((sample) => ({ ...sample, role: 'UNSTAINED' })),
      },
    });
    await waitFor(() => expect(result.current.sampleId).toBe(roles.samples[0].id));
    result.current.open('p1');
    await waitFor(() => expect(result.current.population?.id).toBe('p1'));
    expect(result.current.axes.x).toBe('FSC-A');

    const nested = model.workspace.get()!;
    model.workspace.set({
      ...nested,
      experiment: {
        ...nested.experiment,
        gating: {
          ...nested.experiment.gating,
          children: nested.experiment.gating.children.map((child) =>
            child.id === 'p1'
              ? {
                  ...child,
                  children: [
                    {
                      id: 'p2',
                      name: 'Live',
                      gate: {
                        type: 'interval',
                        xChannel: 'FITC-A',
                        min: 1,
                        max: 2,
                      },
                      children: [],
                    },
                  ],
                }
              : child,
          ),
        },
      },
    });
    await waitFor(() =>
      expect(result.current.population?.children.some((child) => child.id === 'p2')).toBe(true),
    );
    result.current.open('p1');
    await waitFor(() => expect(result.current.axes).toEqual({ x: 'FITC-A', y: null }));

    const current = model.workspace.get()!;
    model.workspace.set({
      ...current,
      experiment: {
        ...current.experiment,
        gating: { ...current.experiment.gating, children: [] },
      },
      samples: current.samples.map((s) => ({
        ...s,
        channels: s.channels.filter((c) => c.name !== 'FSC-A' && c.name !== 'SSC-A'),
      })),
    });
    rerender({ active: true });
    await waitFor(() => expect(result.current.population?.id).toBe('all'));
  });

  it('starts empty without a workspace', () => {
    const model = new AppModel(fakeApi());
    const { result } = renderHook(() => useGatingController(model, false), { wrapper });
    expect(result.current.workspace).toBeNull();
    expect(result.current.exportUrl('all')).toBeNull();
    expect(workspace().id).toBe('w1');
  });
});
