/**
 * The numbers already on the Results tab. Raw events and plot arrays stay out.
 */
import type { Experiment, Results } from './types';

/** Plain summary Ernest is allowed to read. */
export function ernestSummary(experiment: Experiment, results: Results): Record<string, unknown> {
  const tubes = new Map(experiment.samples.map((sample) => [sample.id, sample]));
  return {
    metric: experiment.metric,
    tubes: results.samples.map((sample) => {
      const info = tubes.get(sample.id);
      return {
        tube: info?.name ?? sample.id,
        role: info?.role ?? 'SAMPLE',
        group: info?.group ?? '',
        dose: info?.dose ?? null,
        events: sample.eventCount,
        apoptosis: sample.apoptosis,
        cellCycle: sample.cellCycle
          ? { g1Cv: sample.cellCycle.g1Cv, percents: sample.cellCycle.percents }
          : null,
      };
    }),
    comparison: results.comparison,
    doseResponse: results.doseResponse === null ? null : { fit: results.doseResponse.fit },
  };
}
