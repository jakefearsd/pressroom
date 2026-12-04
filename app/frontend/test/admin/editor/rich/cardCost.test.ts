import { EditorState } from '@codemirror/state';
import { buildCardState, cardField } from '../../../../src/admin/editor/rich/cardField';
import { CardWidget } from '../../../../src/admin/editor/rich/cardWidget';
import { scanCards } from '../../../../src/admin/editor/rich/cardScan';
import { parserWork } from '../../../../src/admin/editor/shortcodeParser';
import { authoredEdit } from '../../../../src/admin/editor/rich/edgeGuard';
import { SectionBarWidget } from '../../../../src/admin/editor/rich/sectionBands';
import { richExtensions } from '../../../../src/admin/editor/rich/richExtensions';
import { createTranslate } from '../../../../src/admin/i18n/messages';
import { realMessages } from '../../support';
import { loadCorpus } from './corpusLoader';

const host = { t: createTranslate(realMessages), media: { peek: () => undefined, load: () => Promise.resolve(null) }, editCard: () => undefined, deleted: () => undefined, upload: () => undefined };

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

/**
 * Work, not time (wall-clock ratios between a 25 KB and a 200 KB document failed about three runs in seven under a
 * parallel build): the characters the document hands out as strings (every `sliceString` of its text tree, which `toString` calls) while `run` does, the
 * opening tags the shortcode parser tries to read (its scan runs on every keystroke in Rich), and the card and bar widgets it builds. A linear field reads each character a bounded number of
 * times; one that rescans or re-slices per card grows with cards x text, which these counts show exactly, whatever
 * else the machine is doing.
 */
function work(state: EditorState, run: () => void): Work {
  const leaf = Object.getPrototypeOf(state.doc) as { sliceString: (...a: unknown[]) => string };
  const big = Object.getPrototypeOf(EditorState.create({ doc: Array.from({ length: 600 }, () => 'x').join('\n') }).doc) as typeof leaf;
  let chars = 0;
  let depth = 0;
  // toString is a sliceString of the whole text in both, so counting sliceString counts every string handed out once.
  const spies = [...new Set([leaf, big])].map((proto) => {
    const original = proto.sliceString as (...a: unknown[]) => string;
    return vi.spyOn(proto, 'sliceString').mockImplementation(function (this: unknown, ...a: unknown[]) {
      // A node slices through its children: only the outermost call is a string handed out.
      depth += 1;
      try {
        const out = original.apply(this, a);
        if (depth === 1) chars += out.length;
        return out;
      } finally {
        depth -= 1;
      }
    });
  });
  const before = CardWidget.constructed + SectionBarWidget.constructed;
  const parsedBefore = parserWork.matchOpen;
  try {
    run();
  } finally {
    spies.forEach((spy) => { spy.mockRestore(); });
  }
  return { chars, parse: parserWork.matchOpen - parsedBefore, widgets: CardWidget.constructed + SectionBarWidget.constructed - before };
}

/** The work of a full build, and of the field's update for one keystroke in the middle of the text. */
interface Work { chars: number; parse: number; widgets: number; }

function costs(text: string): { build: Work; keystroke: Work } {
  const middle = Math.floor(text.length / 2);
  const state = EditorState.create({ doc: text, extensions: richExtensions(host) });
  // For the keystroke, the caret where the author types (a caret inside a card shows it as text, as typing there needs).
  const typing = EditorState.create({ doc: text, selection: { anchor: middle }, extensions: richExtensions(host) });
  return {
    build: work(state, () => { buildCardState(state); }),
    // Typed, so the edge guard (a transaction filter, run by state.update) checks it as author input (re-review N-7).
    keystroke: work(typing, () => {
      const tr = typing.update({ changes: { from: middle, insert: 'x' }, selection: { anchor: middle + 1 }, userEvent: 'input.type' });
      expect(authoredEdit(tr)).toBe(true); // the guard let it through: it is the author's, and it ran
      tr.state.field(cardField);
    })
  };
}

describe('the cost of the card field', () => {
  it('decoration cost grows no worse than linearly up to 200 KB', () => {
    const corpus = loadCorpus().map((d) => d.text);
    const shapes: Record<string, (size: number) => string> = {
      corpus: (size) => repeatTo(size, (i) => corpus[i % corpus.length] ?? '', '\n\n'),
      'one timeline': timeline,
      // Cards in proportion to the text: the shape in which work per card that reads the whole text is quadratic.
      'many cards': (size) => repeatTo(size, (i) => `A paragraph of prose, number ${String(i)}.\n\n[contact]`, '\n\n'),
      // Bands in proportion to the text, each with prose, a card and a band inside it holding another card.
      sections: (size) => repeatTo(size, (i) => `[section tone="soft"]\nA paragraph of prose, number ${String(i)}.\n\n[contact]\n\n`
        + `[section]\nInner prose.\n\n[cta label="Go"]\n[/section]\n[/section]`, '\n\n')
    };
    const report: string[] = [];
    for (const [shape, make] of Object.entries(shapes)) {
      const small = make(25_000);
      const large = make(200_000);
      expect(large.length / small.length).toBeGreaterThan(7);
      if (shape === 'one timeline') {
        expect(scanCards(large).cards.map((c) => c.name)).toEqual(['timeline']);
      }
      if (shape === 'sections') {
        expect(scanCards(small).cards.every((c) => c.name === 'section' && c.children.length === 2)).toBe(true);
      }
      const s = costs(small);
      const l = costs(large);
      const ratio = (a: number, b: number) => b / Math.max(1, a);
      const ratios = {
        build: ratio(s.build.chars, l.build.chars), keystroke: ratio(s.keystroke.chars, l.keystroke.chars),
        parse: ratio(s.keystroke.parse, l.keystroke.parse), widgets: ratio(s.build.widgets, l.build.widgets)
      };
      report.push(`${shape}: build ${String(s.build.chars)} -> ${String(l.build.chars)} chars (x${ratios.build.toFixed(2)}), `
        + `keystroke ${String(s.keystroke.chars)} -> ${String(l.keystroke.chars)} chars (x${ratios.keystroke.toFixed(2)}), `
        + `parse ${String(s.keystroke.parse)} -> ${String(l.keystroke.parse)} tags tried (x${ratios.parse.toFixed(2)}), `
        + `widgets ${String(s.build.widgets)} -> ${String(l.build.widgets)}`);
      // Per unit of text growth: linear is about 1 (up to 1.4 with a card's own text), quadratic about 8.
      const growth = large.length / small.length;
      // The parser's work and the widgets built grow with the text too (one timeline: one widget at both sizes). Not for
      // the repeated corpus: its texts' heroes do not balance once repeated, and the parser (as the Java one does) pairs
      // the first with the last closer of the whole text, so at 200 KB one hero holds 189 KB: its structure, and the
      // parse of it, is not in proportion to the text.
      const proportional = shape !== 'corpus';
      expect(l.keystroke.parse).toBeGreaterThan(0);
      expect({
        shape, build: ratios.build / growth <= 1.75, keystroke: ratios.keystroke / growth <= 1.75,
        parse: !proportional || ratios.parse / growth <= 1.75, widgets: ratios.widgets / growth <= 1.75, report
      }).toEqual({ shape, build: true, keystroke: true, parse: true, widgets: true, report });
    }
    console.info(report.join('\n'));
  }, 60_000);
});
