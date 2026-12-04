import { EditorState } from '@codemirror/state';
import { buildCardState, cardField } from '../../../../src/admin/editor/rich/cardField';
import { scanCards } from '../../../../src/admin/editor/rich/cardScan';
import { richExtensions } from '../../../../src/admin/editor/rich/richExtensions';
import { createTranslate } from '../../../../src/admin/i18n/messages';
import { realMessages } from '../../support';
import { loadCorpus } from './corpusLoader';

const host = { t: createTranslate(realMessages), media: { peek: () => undefined, load: () => Promise.resolve(null) }, editCard: () => undefined, deleted: () => undefined };

function repeatTo(size: number, unit: (i: number) => string, separator: string): string {
  const parts: string[] = [];
  let total = 0;
  for (let i = 0; total < size; i++) {
    const text = unit(i);
    parts.push(text);
    total += text.length + separator.length;
  }
  return parts.join(separator);
}

const EVENT = (i: number) => `[event when="${String(2000 + (i % 25))}" title="Role ${String(i)}" place="Company"]\nWhat was done that year.\n[/event]`;
const timeline = (size: number) => `[timeline]\n${repeatTo(size - 24, EVENT, '\n')}\n[/timeline]\n`;

function median(samples: number[]): number {
  const sorted = [...samples].sort((a, b) => a - b);
  return sorted[Math.floor(sorted.length / 2)] ?? 0;
}

/** The median of seven timings after two warm-up runs. */
function time(run: () => void): number {
  run();
  run();
  const samples: number[] = [];
  for (let i = 0; i < 7; i++) {
    const start = performance.now();
    run();
    samples.push(performance.now() - start);
  }
  return median(samples);
}

/** The cost of a full build, and of the field's update for one keystroke in the middle of the text. */
function costs(text: string): { build: number; keystroke: number } {
  const state = EditorState.create({ doc: text, extensions: richExtensions(host) });
  const middle = Math.floor(text.length / 2);
  return {
    build: time(() => { buildCardState(state); }),
    keystroke: time(() => { state.update({ changes: { from: middle, insert: 'x' } }).state.field(cardField); })
  };
}

describe('the cost of the card field', () => {
  it('decoration cost grows no worse than linearly up to 200 KB', () => {
    const corpus = loadCorpus().map((d) => d.text);
    const shapes: Record<string, (size: number) => string> = {
      corpus: (size) => repeatTo(size, (i) => corpus[i % corpus.length] ?? '', '\n\n'),
      'one timeline': timeline
    };
    const report: string[] = [];
    for (const [shape, make] of Object.entries(shapes)) {
      const small = make(25_000);
      const large = make(200_000);
      // Eight times the text: linear work costs about 8x, quadratic about 64x; 16 sits between with room for noise.
      expect(large.length / small.length).toBeGreaterThan(7);
      if (shape === 'one timeline') {
        expect(scanCards(large).cards.map((c) => c.name)).toEqual(['timeline']);
      }
      const s = costs(small);
      const l = costs(large);
      const ratios = { build: l.build / s.build, keystroke: l.keystroke / s.keystroke };
      report.push(`${shape}: build ${s.build.toFixed(2)} -> ${l.build.toFixed(2)} ms (x${ratios.build.toFixed(2)}), `
        + `keystroke ${s.keystroke.toFixed(2)} -> ${l.keystroke.toFixed(2)} ms (x${ratios.keystroke.toFixed(2)})`);
      expect({ shape, build: ratios.build <= 16, keystroke: ratios.keystroke <= 16, report })
        .toEqual({ shape, build: true, keystroke: true, report });
    }
    console.info(report.join('\n'));
  }, 60_000);
});
