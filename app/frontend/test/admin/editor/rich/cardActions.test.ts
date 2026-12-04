import { markdown } from '@codemirror/lang-markdown';
import { EditorState } from '@codemirror/state';
import {
  blockInsertion, deleteCard, duplicateCard, moveCard, newParagraphAfter, newParagraphBefore, type CardEdit
} from '../../../../src/admin/editor/rich/cardActions';
import { scanCards, flattenCards, type CardSpec } from '../../../../src/admin/editor/rich/cardScan';
import { unitTree } from '../../../../src/admin/editor/rich/units';

const A = '[cta label="A"]';
const B = '[cta label="B"]';

function setup(doc: string) {
  const state = EditorState.create({ doc, extensions: [markdown()] });
  return { state, scan: scanCards(doc), tree: unitTree(state, doc.length), doc };
}
const nth = (doc: string, i: number): CardSpec => {
  const c = flattenCards(scanCards(doc))[i];
  if (c === undefined) throw new Error('no card');
  return c;
};

/** Applies the edit and checks it touched only its range. */
function apply(doc: string, edit: CardEdit): string {
  const out = [...edit.changes].sort((a, b) => b.from - a.from)
    .reduce((t, c) => t.slice(0, c.from) + c.insert + t.slice(c.to), doc);
  const tail = doc.length - edit.range.to;
  expect(out.slice(0, edit.range.from)).toBe(doc.slice(0, edit.range.from));
  expect(out.slice(out.length - tail)).toBe(doc.slice(edit.range.to));
  for (const c of edit.changes) {
    expect(c.from).toBeGreaterThanOrEqual(edit.range.from);
    expect(c.to).toBeLessThanOrEqual(edit.range.to);
  }
  return out;
}
const move = (doc: string, i: number, dir: -1 | 1): { text: string; edit: CardEdit } | null => {
  const { state, scan, tree } = setup(doc);
  const edit = moveCard(state, scan, nth(doc, i), dir, tree);
  return edit === null ? null : { text: apply(doc, edit), edit };
};

describe('moveCard', () => {
  it('move past a paragraph', () => {
    const doc = `Intro\n\n${A}\n\nPara\n\nEnd`;
    const r = move(doc, 0, 1);
    expect(r?.text).toBe(`Intro\n\nPara\n\n${A}\n\nEnd`);
    expect(r?.edit.focusAt).toBe(r?.text.indexOf(A));
    const up = move(`Intro\n\nPara\n\n${A}\n\nEnd`, 0, -1);
    expect(up?.text).toBe(`Intro\n\n${A}\n\nPara\n\nEnd`);
    expect(up?.edit.focusAt).toBe(up?.text.indexOf(A));
  });

  it('move past another card', () => {
    const doc = `${A}\n\n${B}\n\nEnd`;
    const r = move(doc, 0, 1);
    expect(r?.text).toBe(`${B}\n\n${A}\n\nEnd`);
    expect(r?.edit.focusAt).toBe(r?.text.indexOf(A));
  });

  it('two cards with a single newline between them swap and get one blank line', () => {
    const r = move(`${A}\n${B}`, 1, -1);
    expect(r?.text).toBe(`${B}\n\n${A}`);
    expect(r?.edit.focusAt).toBe(0); // B, the card that moved up, now starts the document
  });

  it('move normalises the gaps it touches to one blank line', () => {
    const r = move(`Before\n\n\n${A}\nPara\n\n\n\nEnd`, 0, 1);
    expect(r?.text).toBe(`Before\n\nPara\n\n${A}\n\nEnd`);
    expect(r?.edit.range.from).toBe('Before'.length);
  });

  it('a card at the very start and at the very end, with no trailing newline', () => {
    expect(move(`${A}\n\nPara`, 0, 1)?.text).toBe(`Para\n\n${A}`);
    expect(move(`Para\n\n${A}`, 0, -1)?.text).toBe(`${A}\n\nPara`);
  });

  it('keeps leading and trailing text beyond the units it touches', () => {
    expect(move(`\n\n${A}\n\nPara\n\n`, 0, 1)?.text).toBe(`\n\nPara\n\n${A}\n\n`);
  });

  it('no move at the first or last place', () => {
    expect(move(`${A}\n\nPara`, 0, -1)).toBeNull();
    expect(move(`Para\n\n${A}`, 0, 1)).toBeNull();
    expect(move(A, 0, 1)).toBeNull();
  });

  it('moves past a multi-line list and a fenced code block as whole units', () => {
    expect(move(`${A}\n\n- one\n- two\n\n  more\n\nEnd`, 0, 1)?.text).toBe(`- one\n- two\n\n  more\n\n${A}\n\nEnd`);
    const fenced = '```\ncode\n\nstill\n```';
    expect(move(`Top\n\n${fenced}\n\n${A}`, 0, -1)?.text).toBe(`Top\n\n${A}\n\n${fenced}`);
  });

  it('a card in a section moves within it and not past its bars', () => {
    const doc = `[section]\n${A}\n\nInside\n[/section]\nOutside`;
    const down = move(doc, 1, 1);
    expect(down?.text).toBe(`[section]\nInside\n\n${A}\n[/section]\nOutside`);
    expect(move(doc, 1, -1)).toBeNull();
    const at = `[section]\nInside\n\n${A}\n[/section]`;
    expect(move(at, 1, 1)).toBeNull();
    expect(move(at, 1, -1)?.text).toBe(`[section]\n${A}\n\nInside\n[/section]`);
  });

  it('a whole section moves past a paragraph', () => {
    const doc = `[section]\n${A}\n[/section]\n\nPara`;
    expect(move(doc, 0, 1)?.text).toBe(`Para\n\n[section]\n${A}\n[/section]`);
  });
});

describe('duplicateCard', () => {
  it('duplicate puts a copy below', () => {
    const doc = `P\n\n${A}\n\nQ`;
    const { state } = setup(doc);
    const edit = duplicateCard(state, nth(doc, 0));
    const out = apply(doc, edit);
    expect(out).toBe(`P\n\n${A}\n\n${A}\n\nQ`);
    expect(edit.focusAt).toBe(out.lastIndexOf(A));
  });

  it('duplicates a card at the end with no trailing newline', () => {
    const { state } = setup(A);
    expect(apply(A, duplicateCard(state, nth(A, 0)))).toBe(`${A}\n\n${A}`);
  });
});

describe('deleteCard', () => {
  const del = (doc: string, i = 0) => {
    const { state, scan, tree } = setup(doc);
    const edit = deleteCard(state, scan, nth(doc, i), tree);
    return { text: apply(doc, edit), edit };
  };

  it('delete in the middle, at the start and at the end leaves no stray blank line', () => {
    const mid = del(`P1\n\n${A}\n\nP2`);
    expect(mid.text).toBe('P1\n\nP2');
    expect(mid.edit.focusAt).toBe(4);
    const start = del(`${A}\n\nP2`);
    expect(start.text).toBe('P2');
    expect(start.edit.focusAt).toBe(0);
    const end = del(`P1\n\n${A}`);
    expect(end.text).toBe('P1');
    expect(end.edit.focusAt).toBe(0);
    const adjacent = del(`${A}\n${B}`);
    expect(adjacent.text).toBe(B);
    expect(adjacent.edit.focusAt).toBe(0);
    expect(del(`${A}\n${B}`, 1).text).toBe(A);
  });

  it('deleting the only card empties a card-only document, with or without a trailing newline', () => {
    expect(del(A).text).toBe('');
    expect(del(`${A}\n`).text).toBe('');
  });

  it('the inverse change restores the text exactly', () => {
    for (const doc of [`P1\n\n${A}\n\nP2`, `${A}\n\nP2`, `P1\n\n${A}`, `${A}\n${B}`, A]) {
      const { state, scan, tree } = setup(doc);
      const edit = deleteCard(state, scan, nth(doc, 0), tree);
      expect(edit.changes).toHaveLength(1);
      const c = edit.changes[0] as { from: number; to: number; insert: string };
      const out = apply(doc, edit);
      const restored = out.slice(0, c.from) + doc.slice(c.from, c.to) + out.slice(c.from + c.insert.length);
      expect(restored).toBe(doc);
    }
  });

  it('deleting a card inside a section keeps the bars', () => {
    expect(del(`[section]\n${A}\n[/section]`, 1).text).toBe('[section]\n[/section]');
  });
});

describe('deleteCard keeps untouched paragraphs apart and focuses where the card was', () => {
  const del = (doc: string, i = 0) => {
    const { state, scan, tree } = setup(doc);
    const edit = deleteCard(state, scan, nth(doc, i), tree);
    return { text: apply(doc, edit), edit, state };
  };

  it('a card tight against its paragraph before leaves one blank line between its neighbours', () => {
    const r = del(`P1\n${A}\n\nP2`);
    expect(r.text).toBe('P1\n\nP2');
    expect(r.edit.focusAt).toBe(4);
    const tight = del(`P1\n${A}\nP2`);
    expect(tight.text).toBe('P1\n\nP2');
  });

  it('the mirror case, a card tight against the paragraph after it', () => {
    const r = del(`P1\n\n${A}\nP2`);
    expect(r.text).toBe('P1\n\nP2');
    expect(r.edit.focusAt).toBe(4);
  });

  it('blank lines on both sides are removed as before', () => {
    expect(del(`P1\n\n\n${A}\n\n\nP2`).text).toBe('P1\n\n\nP2');
  });

  it('the inverse restores the text exactly', () => {
    for (const doc of [`P1\n${A}\n\nP2`, `P1\n\n${A}\nP2`, `P1\n${A}\nP2`]) {
      const { state, scan, tree } = setup(doc);
      const edit = deleteCard(state, scan, nth(doc, 0), tree);
      const c = edit.changes[0] as { from: number; to: number; insert: string };
      const out = apply(doc, edit);
      expect(out.slice(0, c.from) + doc.slice(c.from, c.to) + out.slice(c.from + c.insert.length)).toBe(doc);
    }
  });

  it('focusAt is where the card was: sole, sole in a section, first, middle, last', () => {
    expect(del(A).edit.focusAt).toBe(0);
    expect(del(`[section]\n${A}\n[/section]`, 1).edit.focusAt).toBe('[section]\n'.length);
    expect(del(`${A}\n\n${B}\n\nP`, 0).edit.focusAt).toBe(0);
    expect(del(`P\n\n${A}\n\nQ`, 0).edit.focusAt).toBe(3);
    expect(del(`P\n\n${A}`, 0).edit.focusAt).toBe(0);
    expect(del(`${B}\n\n${A}`, 1).edit.focusAt).toBe(0);
  });
});

describe('moveCard, more neighbours', () => {
  it('moves past a heading', () => {
    expect(move(`${A}\n\n# Head\n\nEnd`, 0, 1)?.text).toBe(`# Head\n\n${A}\n\nEnd`);
  });

  it('moves past a section as one unit', () => {
    const sec = `[section]\nIn\n\n${B}\n[/section]`;
    expect(move(`${A}\n\n${sec}`, 0, 1)?.text).toBe(`${sec}\n\n${A}`);
    expect(move(`${sec}\n\n${A}`, 2, -1)?.text).toBe(`${A}\n\n${sec}`);
  });

  it('three or more blank lines on both sides collapse to one', () => {
    expect(move(`P\n\n\n\n${A}\n\n\n\nQ\n\n\n\nR`, 0, 1)?.text).toBe(`P\n\nQ\n\n${A}\n\n\n\nR`.replace('\n\n\n\nR', '\n\nR'));
  });

  it('a card in a nested section moves within the inner one only', () => {
    const doc = `[section]\nOuter\n[section]\n${A}\nIn\n[/section]\n[/section]`;
    expect(move(doc, 2, 1)?.text).toBe(`[section]\nOuter\n[section]\nIn\n\n${A}\n[/section]\n[/section]`);
    expect(move(doc, 2, -1)).toBeNull();
  });
});

describe('blockInsertion', () => {
  const ins = (doc: string, pos: number, block = '[hr]\n') => {
    const { state, scan, tree } = setup(doc);
    const edit = blockInsertion(state, scan, pos, block, tree);
    return { text: apply(doc, edit), edit };
  };

  it('on a blank line between paragraphs', () => {
    const r = ins('P\n\n\nQ', 3, '[hr]\n');
    expect(r.text).toBe('P\n\n[hr]\n\nQ');
    expect(r.edit.focusAt).toBe(3);
  });

  it('on a blank line directly under and above text', () => {
    // "P\n" then a blank line then "Q": both neighbours non-blank
    const r = ins('P\n\nQ', 2);
    expect(r.text).toBe('P\n\n[hr]\n\nQ');
    expect(ins('\nQ', 0).text).toBe('[hr]\n\nQ');
  });

  it('inside a paragraph goes after the whole block', () => {
    const r = ins('Para one\nPara two\n\nQ', 3);
    expect(r.text).toBe('Para one\nPara two\n\n[hr]\n\nQ');
    expect(r.edit.focusAt).toBe('Para one\nPara two'.length + 2);
  });

  it('inside a paragraph running into a card leaves one blank line before it', () => {
    const r = ins(`Para\n${A}`, 2);
    expect(r.text).toBe(`Para\n\n[hr]\n\n${A}`);
  });

  it('on a blank line inside a fenced code block goes after the fence', () => {
    const r = ins('```\na\n\nb\n```\n\nEnd', 7);
    expect(r.text).toBe('```\na\n\nb\n```\n\n[hr]\n\nEnd');
  });

  it('on a focused card (the caret at its from)', () => {
    const doc = `${A}\n\nEnd`;
    const r = ins(doc, 0);
    expect(r.text).toBe(`${A}\n\n[hr]\n\nEnd`);
    expect(r.edit.focusAt).toBe(A.length + 2);
  });

  it('after the last card in a section the closer line stays below a blank line', () => {
    const r = ins(`[section]\n${A}\n[/section]`, '[section]\n'.length + 2);
    expect(r.text).toBe(`[section]\n${A}\n\n[hr]\n\n[/section]`);
  });

  it('on a blank line directly under a section opener it goes inside the section', () => {
    expect(ins('[section]\n\nIn\n[/section]', 10).text).toBe('[section]\n\n[hr]\n\nIn\n[/section]');
    expect(ins('[section]\n\n[/section]', 10).text).toBe('[section]\n\n[hr]\n\n[/section]');
  });

  it('in an empty document', () => {
    const r = ins('', 0, '[hr]\n');
    expect(r.text).toBe('[hr]');
    expect(r.edit.focusAt).toBe(0);
  });

  it('at the document end', () => {
    expect(ins('P\n', 2).text).toBe('P\n\n[hr]');
    expect(ins('P', 1).text).toBe('P\n\n[hr]');
  });
});

describe('newParagraphAfter', () => {
  it('after a card followed directly by another card', () => {
    const doc = `${A}\n${B}`;
    const { state } = setup(doc);
    const edit = newParagraphAfter(state, nth(doc, 0), 'x');
    const out = apply(doc, edit);
    expect(out).toBe(`${A}\n\nx\n\n${B}`);
    expect(edit.focusAt).toBe(out.indexOf('x') + 1);
    expect(flattenCards(scanCards(out)).map((c) => out.slice(c.from, c.to))).toEqual([A, B]);
  });

  it('after the last card with nothing after it', () => {
    const { state } = setup(A);
    const edit = newParagraphAfter(state, nth(A, 0), 'hi');
    expect(apply(A, edit)).toBe(`${A}\n\nhi`);
    expect(edit.focusAt).toBe(A.length + 4);
  });
});

describe('newParagraphBefore', () => {
  const before = (doc: string, i = 0) => {
    const edit = newParagraphBefore(setup(doc).state, nth(doc, i));
    expect(edit.changes).toHaveLength(1);
    return { edit, text: apply(doc, edit) };
  };

  it('a card at offset 0 gets an empty line above it and one blank line between', () => {
    const { edit, text } = before(`${A}\n\nEnd`);
    expect(text).toBe(`\n\n${A}\n\nEnd`);
    expect(edit.focusAt).toBe(0);
  });

  it('a card after a paragraph, with or without a blank line between', () => {
    const spaced = before(`Intro\n\n${A}`);
    expect(spaced.text).toBe(`Intro\n\n\n\n${A}`);
    expect(spaced.text.slice(spaced.edit.focusAt - 1, spaced.edit.focusAt + 1)).toBe('\n\n');
    expect(spaced.text.split('\n')[2]).toBe('');
    expect(spaced.edit.focusAt).toBe('Intro\n\n'.length);
    // No blank line between: the new line is still apart from the paragraph, so typing there starts a paragraph.
    const tight = before(`Intro\n${A}`);
    expect(tight.text).toBe(`Intro\n\n\n\n${A}`);
    expect(tight.text.slice(0, tight.edit.focusAt)).toBe('Intro\n\n');
  });

  it('the first card inside a section stays inside it', () => {
    const doc = `[section tone="soft"]\n${A}\n[/section]`;
    const { edit, text } = before(doc, 1);
    expect(text).toBe(`[section tone="soft"]\n\n\n\n${A}\n[/section]`);
    expect(edit.focusAt).toBe('[section tone="soft"]\n\n'.length);
    expect(text.indexOf('[/section]')).toBeGreaterThan(edit.focusAt);
  });

  it('typing on the new line leaves exactly one blank line before the card', () => {
    const { edit, text } = before(`Intro\n\n${A}`);
    const typed = text.slice(0, edit.focusAt) + 'Word' + text.slice(edit.focusAt);
    expect(typed).toBe(`Intro\n\nWord\n\n${A}`);
  });
});
