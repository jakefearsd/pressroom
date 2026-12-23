import { EditorState, Transaction, type Extension } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import {
  cursorCharRight, deleteCharBackward, deleteCharForward, deleteGroupBackward, deleteGroupForward, deleteLineBoundaryBackward,
  deleteLineBoundaryForward, history, redo, undo
} from '@codemirror/commands';
import { markdown, markdownLanguage } from '@codemirror/lang-markdown';
import { syntaxTree } from '@codemirror/language';
import { buildCardState, cardField, type CardState } from '../../../../src/admin/editor/rich/cardField';
import { flattenCards, scanCards } from '../../../../src/admin/editor/rich/cardScan';
import { CardWidget } from '../../../../src/admin/editor/rich/cardWidget';
import { drawnParts } from '../../../../src/admin/editor/rich/drawn';
import { SectionBarWidget } from '../../../../src/admin/editor/rich/sectionBands';
import { richExtensions } from '../../../../src/admin/editor/rich/richExtensions';
import { showAsText, shownAsTextField } from '../../../../src/admin/editor/rich/shownAsText';
import { createTranslate } from '../../../../src/admin/i18n/messages';
import { realMessages } from '../../support';
import { loadCorpus } from './corpusLoader';

const host = { t: createTranslate(realMessages), media: { peek: () => undefined, load: () => Promise.resolve(null) }, editCard: () => undefined, deleted: () => undefined, upload: () => undefined };
const extensions: Extension = [markdown({ base: markdownLanguage }), richExtensions(host)];

/** A small seeded generator (mulberry32), so a failing run reproduces from its printed seed. */
function mulberry32(seed: number): () => number {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6D2B79F5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

type Drawn = [number, number, string, string, boolean, number];

/**
 * What a card state draws: each replaced range with its widget's name (a bar: `bar:top` or `bar:end`), source (a bar:
 * its tone), selected flag and depth; each ruled body line as `line` with its attributes.
 */
function drawn(cards: CardState): Drawn[] {
  const out: Drawn[] = [];
  cards.decorations.between(0, Number.MAX_SAFE_INTEGER, (from, to, deco) => {
    const w: unknown = deco.spec.widget;
    if (w instanceof CardWidget) out.push([from, to, w.name, w.source, w.selected, w.depth]);
    else if (w instanceof SectionBarWidget) out.push([from, to, `bar:${w.bar}`, w.tone ?? '', w.selected, w.depth]);
    else out.push([from, to, 'line', JSON.stringify(deco.spec.attributes), false, 0]);
  });
  return out;
}

function ranges(cards: CardState['atomic']): [number, number][] {
  const out: [number, number][] = [];
  cards.between(0, Number.MAX_SAFE_INTEGER, (from, to) => { out.push([from, to]); });
  return out;
}

const INSERTS = ['[', ']', '\n', '[/hero]', '[hero]\n', 'x', '[section tone="soft"]\n', '\n[/section]'];

/** One random step: mostly the brief's edits, sometimes a selection or a shown-as-text card or section bar (any such set must hold). */
function randomStep(state: EditorState, rnd: () => number): EditorState {
  const len = state.doc.length;
  const at = Math.floor(rnd() * (len + 1));
  const roll = rnd();
  if (roll < 0.6) {
    const insert = INSERTS[Math.floor(rnd() * INSERTS.length)] ?? 'x';
    return state.update({ changes: { from: at, insert } }).state;
  }
  if (roll < 0.85) {
    const to = Math.min(len, at + Math.floor(rnd() * 40));
    return state.update({ changes: { from: at, to } }).state;
  }
  if (roll < 0.93) {
    return state.update({ selection: { anchor: at, head: Math.floor(rnd() * (len + 1)) } }).state;
  }
  const cards = flattenCards(state.field(cardField).scan);
  const card = cards[Math.floor(rnd() * cards.length)];
  if (card === undefined) return state;
  // A section is shown as text by its opener line (Edit as text), a card whole.
  const to = card.kind === 'section' ? state.doc.lineAt(card.from).to : card.to;
  return state.update({ selection: { anchor: card.from }, effects: showAsText.of({ from: card.from, to }) }).state;
}

function repeatTo(size: number, texts: readonly string[]): string {
  const parts: string[] = [];
  let total = 0;
  for (let i = 0; total < size; i++) {
    const text = texts[i % texts.length] ?? '';
    parts.push(text);
    total += text.length + 2;
  }
  return parts.join('\n\n');
}

/** Whether the edit takes every character of the range, whatever it puts there (typing over a selected block does). */
function deletesAll(tr: Transaction, from: number, to: number): boolean {
  let all = false;
  tr.changes.iterChangedRanges((fromA, toA) => { all ||= fromA <= from && to <= toA; });
  return all;
}

describe('the card field', () => {
  it('typing over a selected block replaces it', () => {
    const start = EditorState.create({ doc: 'before\n\n[posts]\n\nafter', extensions, selection: { anchor: 8, head: 15 } });
    const tr = start.update({ changes: { from: 8, to: 15, insert: 'x' }, userEvent: 'input.type' });
    expect(tr.newDoc.toString()).toBe('before\n\nx\n\nafter');
    expect(drawn(tr.state.field(cardField))).toEqual([]);
  });

  it('after random edits the card field equals a rebuild, under a partial parse', () => {
    const corpus = loadCorpus();
    const big = { name: '400 KB', text: repeatTo(400_000, corpus.map((d) => d.text)) };
    const seed = Number(process.env['CARD_SEED'] ?? Date.now() % 1_000_000);
    const docs = [...corpus, big];
    console.info(`card field property test: CARD_SEED=${String(seed)}`);
    for (const [index, doc] of docs.entries()) {
      const rnd = mulberry32(seed + index);
      let state = EditorState.create({ doc: doc.text, extensions });
      if (doc === big) {
        expect(syntaxTree(state).length).toBeLessThan(state.doc.length);
      }
      for (let step = 0; step < 300; step++) {
        const where = `seed ${String(seed)} (CARD_SEED=${String(seed)}), ${doc.name}, step ${String(step)}`;
        try {
          state = randomStep(state, rnd);
          const text = state.doc.toString();
          const field = state.field(cardField);
          expect(field.scan, where).toEqual(scanCards(text));
          const fresh = buildCardState(state);
          expect(drawn(field), where).toEqual(drawn(fresh));
          expect(ranges(field.atomic), where).toEqual(ranges(fresh.atomic));
          // The caret rule: neither end of the main selection is ever hidden strictly inside a drawn card.
          const { head, anchor } = state.selection.main;
          expect(drawn(field).filter(([from, to]) => (from < head && head < to) || (from < anchor && anchor < to)), where).toEqual([]);
        } catch (e) {
          // An exception (not only a failed expect) still names the seed that reproduces it.
          if (e instanceof Error && !e.message.includes(where)) {
            e.message = `${where}: ${e.message}`;
          }
          throw e;
        }
      }
    }
  }, 120_000);

  it('random author input in a mounted editor never changes a drawn block\'s text, and the field still equals a rebuild (review I-1)', async () => {
    const seed = Number(process.env['CARD_SEED'] ?? Date.now() % 1_000_000);
    console.info(`edge property test: CARD_SEED=${String(seed)}`);
    const transactions: Transaction[] = [];
    const recorder = EditorView.updateListener.of((u) => { transactions.push(...u.transactions); });
    const deletes = [deleteCharBackward, deleteCharForward, deleteGroupBackward, deleteGroupForward, deleteLineBoundaryBackward, deleteLineBoundaryForward];
    let edgeSteps = 0;
    let focusChecks = 0;
    for (const [index, doc] of loadCorpus().entries()) {
      const rnd = mulberry32(seed + 7919 * (index + 1));
      const view = new EditorView({ parent: document.body, state: EditorState.create({ doc: doc.text, extensions: [history(), extensions, recorder] }) });
      const pick = <T,>(list: readonly T[]): T => list[Math.floor(rnd() * list.length)] as T;
      for (let step = 0; step < 120; step++) {
        const where = `CARD_SEED=${String(seed)}, ${doc.name}, step ${String(step)}`;
        const parts = drawnParts(view.state);
        // Mostly on a drawn block's edge, where the hazard is; sometimes anywhere, or a range.
        const roll = rnd();
        if (roll < 0.45 && parts.length > 0) {
          const part = pick(parts);
          const target = rnd() < 0.5 ? part.from : part.to;
          // Already there, the text focused (the author's own typing left it there): neither a move nor a focus arrival, so the rule does not act.
          const { main } = view.state.selection;
          const stays = main.empty && main.head === target && document.activeElement === view.contentDOM;
          view.focus();
          view.dispatch({ selection: { anchor: target } });
          edgeSteps += 1;
          // The caret come to rest on a drawn block's edge with the text focused: the block takes focus (when it is drawn in the DOM).
          await Promise.resolve();
          const shown = [...view.contentDOM.querySelectorAll('.rich-card, .rich-band, .rich-band-end')].find((el) => view.posAtDOM(el) === part.from);
          if (shown !== undefined && !stays) {
            expect(document.activeElement, `${where}: focus on the block`).toBe(shown);
            focusChecks += 1;
          }
        } else if (roll < 0.6) {
          view.focus();
          view.dispatch({ selection: { anchor: Math.floor(rnd() * (view.state.doc.length + 1)) } });
        } else if (roll < 0.65) {
          const a = Math.floor(rnd() * (view.state.doc.length + 1));
          view.dispatch({ selection: { anchor: a, head: Math.floor(rnd() * (view.state.doc.length + 1)) } });
        }
        transactions.length = 0;
        const action = rnd();
        const { from, to } = view.state.selection.main;
        if (action < 0.35) {
          const kind = pick(['input.type', 'input.type', 'input.paste', 'input.drop', 'input.complete', 'input.type.compose']);
          const insert = pick(['x', '[', ' ', '\n', 'é', 'word', '[contact]', 'two\nlines', '\n[/section]']);
          view.dispatch({ changes: { from, to, insert }, selection: { anchor: from + insert.length }, userEvent: kind });
        } else if (action < 0.8) {
          pick(deletes)(view);
        } else if (action < 0.88) {
          view.dispatch({ changes: { from, to }, userEvent: 'delete.cut' });
        } else if (action < 0.94) {
          undo(view);
        } else {
          redo(view);
        }
        await Promise.resolve();
        try {
          for (const tr of transactions) {
            if (!tr.docChanged || tr.annotation(Transaction.userEvent) === undefined || tr.isUserEvent('undo') || tr.isUserEvent('redo')) continue;
            for (const part of drawnParts(tr.startState)) {
              const text = tr.startState.doc.sliceString(part.from, part.to);
              const a = tr.changes.mapPos(part.from, 1);
              const b = tr.changes.mapPos(part.to, -1);
              const whole = tr.newDoc.sliceString(a, b) === text && tr.newDoc.lineAt(a).from === a && tr.newDoc.lineAt(b).to === b;
              const block = part.bar === null ? part : part.card;
              const goneWithSelection = deletesAll(tr, block.from, block.to)
                && tr.startState.selection.ranges.some((r) => !r.empty && r.from <= block.from && block.to <= r.to);
              expect({ where, part: text, ok: whole || goneWithSelection }).toEqual({ where, part: text, ok: true });
            }
          }
          const field = view.state.field(cardField);
          expect(field.scan, where).toEqual(scanCards(view.state.doc.toString()));
          expect(drawn(field), where).toEqual(drawn(buildCardState(view.state)));
          const { head, anchor } = view.state.selection.main;
          expect(drawn(field).filter(([f, t]) => (f < head && head < t) || (f < anchor && anchor < t)), where).toEqual([]);
        } catch (e) {
          if (e instanceof Error && !e.message.includes(where)) e.message = `${where}: ${e.message}`;
          throw e;
        }
      }
      view.destroy();
    }
    expect(edgeSteps).toBeGreaterThan(100);
    expect(focusChecks).toBeGreaterThan(50);
  }, 120_000);

  it('a pasted block on its own lines becomes a card; mid-paragraph it stays text', () => {
    const cases: { doc: string; at: number; paste: string; cards: number }[] = [
      { doc: 'One.\n\n\nTwo.', at: 5, paste: '[cta label="Go" href="/go"]', cards: 1 },
      { doc: 'One.\n\n\nTwo.', at: 5, paste: '[hero]\nWelcome\n[/hero]', cards: 1 },
      { doc: 'One.\n\nTwo.', at: 4, paste: '\n\n[file id="m1"]\n\n[posts]', cards: 2 },
      { doc: 'Hello world.', at: 6, paste: '[cta label="Go"] ', cards: 0 },
      { doc: 'Hello world.', at: 6, paste: '[hero]\nWelcome\n[/hero]', cards: 0 }
    ];
    for (const c of cases) {
      const view = new EditorView({ parent: document.body, state: EditorState.create({ doc: c.doc, extensions }) });
      view.dispatch({ changes: { from: c.at, insert: c.paste }, userEvent: 'input.paste' });
      const expected = c.doc.slice(0, c.at) + c.paste + c.doc.slice(c.at);
      expect(view.state.doc.toString()).toBe(expected);
      expect({ paste: c.paste, cards: drawn(view.state.field(cardField)).length }).toEqual({ paste: c.paste, cards: c.cards });
      expect(view.dom.querySelectorAll('.rich-card')).toHaveLength(c.cards);
      view.destroy();
    }
  });

  it('a shown-as-text card stays text, a section is a band; a selection over a card or a whole section marks it selected', () => {
    const doc = '[section tone="soft"]\nText\n[/section]\n\n[cta label="a"]\n\n[cta label="b"]\n';
    let state = EditorState.create({ doc, extensions });
    expect(drawn(state.field(cardField)).map((d) => d[2])).toEqual(['bar:top', 'line', 'bar:end', 'cta', 'cta']);
    expect(drawn(state.field(cardField))[1]).toEqual([22, 22, 'line', JSON.stringify({ style: '--rich-depth:1' }), false, 0]);
    // Only the bars are atomic: the body line is text.
    expect(ranges(state.field(cardField).atomic).slice(0, 2)).toEqual([[0, 21], [27, 37]]);
    const second = doc.indexOf('[cta label="b"]');
    state = state.update({ selection: { anchor: second }, effects: showAsText.of({ from: second, to: second + 15 }) }).state;
    expect(state.field(shownAsTextField)).toEqual([{ from: second, to: second + 15 }]);
    expect(drawn(state.field(cardField)).filter((d) => d[2] === 'cta').map((d) => d[0])).toEqual([doc.indexOf('[cta label="a"]')]);
    state = state.update({ selection: { anchor: 0, head: doc.length } }).state;
    expect(drawn(state.field(cardField)).filter((d) => d[2] !== 'line').map((d) => d[4])).toEqual([true, true, true, true]);
    state = state.update({ selection: { anchor: 0, head: 37 } }).state;
    expect(drawn(state.field(cardField)).filter((d) => d[2] !== 'line').map((d) => d[4])).toEqual([true, true, false, false]);
    // A selection inside the opener's text shows the section's frame as text (the caret rule, per bar).
    state = state.update({ selection: { anchor: 1, head: 2 } }).state;
    expect(drawn(state.field(cardField)).map((d) => [d[2], d[4]])).toEqual([['cta', false], ['cta', false]]);
  });

  it('the caret steps over a card, never into it', () => {
    const doc = 'A\n[cta label="a"]\nB';
    const view = new EditorView({ parent: document.body, state: EditorState.create({ doc, selection: { anchor: 1 }, extensions }) });
    const card = { from: 2, to: 2 + '[cta label="a"]'.length };
    for (let i = 0; i < 4; i++) {
      cursorCharRight(view);
      const head = view.state.selection.main.head;
      expect(head <= card.from || head >= card.to).toBe(true);
    }
    expect(view.state.selection.main.head).toBeGreaterThan(card.to);
    view.destroy();
  });

  it('lends unchanged widgets back and keeps the state when nothing it reads changed', () => {
    const doc = '[cta label="a"]\n\nText\n';
    const state = EditorState.create({ doc, extensions });
    const before = state.field(cardField);
    const rebuilt = buildCardState(state, before);
    expect(drawnWidgets(rebuilt)[0]).toBe(drawnWidgets(before)[0]);
    const typed = state.update({ changes: { from: doc.length, insert: 'more' } }).state;
    expect(drawnWidgets(typed.field(cardField))[0]).toBe(drawnWidgets(before)[0]);
    const unrelated = typed.update({ effects: [] }).state;
    expect(unrelated.field(cardField)).toBe(typed.field(cardField));
    expect(buildCardState(EditorState.create({ doc: '' })).scan).toEqual({ cards: [], unparsed: [] });
    const twins = EditorState.create({ doc: '[cta label="a"]\n\n[cta label="a"]\n', extensions });
    const pair = drawnWidgets(twins.field(cardField));
    const again = drawnWidgets(buildCardState(twins, twins.field(cardField)));
    expect(pair[0]).not.toBe(pair[1]);
    expect(new Set(again)).toEqual(new Set(pair));
  });

  it('the stray carriage return, nested same-name tags and an unparsed opener in a section do not throw', () => {
    const texts = [
      '[cta label="a"]\r\n\r[hero]\rx\r\n[/hero]\n',
      '[hero]\n[hero]\ninner\n[/hero]\n[/hero]\n',
      '[section tone="soft"]\n[timeline]\n[event title="a"]x[/event]\n[/section]\n'
    ];
    for (const text of texts) {
      const state = EditorState.create({ doc: text, extensions });
      // The editor's document is always LF: a stray \r is a line break by the time the field reads it.
      expect(state.doc.toString()).not.toContain('\r');
      expect(state.field(cardField).scan).toEqual(scanCards(state.doc.toString()));
      expect(() => scanCards(text)).not.toThrow();
    }
    const inSection = EditorState.create({ doc: texts[2] ?? '', extensions }).field(cardField).scan;
    expect(inSection.unparsed.map((u) => u.name)).toEqual(['timeline']);
  });
});

function drawnWidgets(cards: CardState): CardWidget[] {
  const out: CardWidget[] = [];
  cards.decorations.between(0, Number.MAX_SAFE_INTEGER, (_f, _t, deco) => { out.push(deco.spec.widget as CardWidget); });
  return out;
}
