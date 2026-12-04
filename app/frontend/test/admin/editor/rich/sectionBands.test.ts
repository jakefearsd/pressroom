import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { undo } from '@codemirror/commands';
import { findNext, openSearchPanel, SearchQuery, setSearchQuery } from '@codemirror/search';
import { EditorSelection } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import { deleteCard, duplicateCard, moveCard } from '../../../../src/admin/editor/rich/cardActions';
import { flattenCards, scanCards, type CardSpec } from '../../../../src/admin/editor/rich/cardScan';
import { unitTree } from '../../../../src/admin/editor/rich/units';
import { WRITE_MODE_KEY_PREFIX } from '../../../../src/admin/editor/rich/writeModeSetting';
import { field, save, setField } from '../blockFormFixtures';
import { cm, offerRich, open, resetState, restoreWindow, server, state } from '../harness';

beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); restoreWindow(); vi.restoreAllMocks(); });
afterAll(() => { server.close(); });
beforeEach(() => { resetState(); window.localStorage.clear(); });

const KEY = `${WRITE_MODE_KEY_PREFIX}http://pressroom.test/pressroom`;
const SECTION = '[section tone="soft"]\nInside text.\n\n[cta label="Go"]\n[/section]\n';
const doc = () => cm().state.doc.toString();
const head = () => cm().state.selection.main.head;

async function openRich(text: string) {
  window.localStorage.setItem(KEY, 'rich');
  offerRich();
  state.entry['text'] = text;
  open('/weblogs/alpha/entries/e1');
  await screen.findByDisplayValue('Rome trip');
  expect(doc()).toBe(text);
}

const bands = () => [...document.querySelectorAll<HTMLElement>('.rich-band')];
const ends = () => [...document.querySelectorAll<HTMLElement>('.rich-band-end')];
const band = (i = 0) => {
  const el = bands()[i];
  if (el === undefined) throw new Error(`no band ${String(i)}`);
  return el;
};
const end = (i = 0) => {
  const el = ends()[i];
  if (el === undefined) throw new Error(`no closing bar ${String(i)}`);
  return el;
};
const card = (name: string) => {
  const el = document.querySelector<HTMLElement>(`.rich-card[data-block="${name}"]`);
  if (el === null) throw new Error(`no ${name} card`);
  return el;
};
const button = (root: HTMLElement, action: string) => {
  const el = root.querySelector<HTMLButtonElement>(`button[data-action="${action}"]`);
  if (el === null) throw new Error(`no ${action} button`);
  return el;
};
const ruled = () => [...document.querySelectorAll<HTMLElement>('.cm-line.rich-section-line')].map((l) => l.textContent);
const region = () => document.getElementById('editorUndoNotice');
const sectionAt = (text: string, i = 0): CardSpec => {
  const spec = flattenCards(scanCards(text)).filter((c) => c.kind === 'section')[i];
  if (spec === undefined) throw new Error(`no section ${String(i)}`);
  return spec;
};
function caretAt(pos: number) {
  act(() => { cm().focus(); cm().dispatch({ selection: { anchor: pos } }); });
}
/** jsdom has no layout: vertical moves go one document line at the same column (the browser test holds the real movement). */
function verticalByLine() {
  vi.spyOn(cm(), 'moveVertically').mockImplementation((range, forward) => {
    const { doc: d } = cm().state;
    const line = d.lineAt(range.head);
    const next = d.line(Math.min(d.lines, Math.max(1, line.number + (forward ? 1 : -1))));
    return EditorSelection.cursor(Math.min(next.to, next.from + (range.head - line.from)));
  });
}
/** The ranges the editor treats as one position. */
function atomic(): [number, number][] {
  const out: [number, number][] = [];
  for (const source of cm().state.facet(EditorView.atomicRanges)) {
    source(cm()).between(0, cm().state.doc.length, (from, to) => { out.push([from, to]); });
  }
  return out;
}
/** What the pure action writes for the section in the current document. */
function expectedDoc(action: 'up' | 'down' | 'duplicate' | 'delete', spec: CardSpec): string {
  const s = cm().state;
  const text = s.doc.toString();
  const scan = scanCards(text);
  const tree = unitTree(s, text.length);
  const edit = action === 'duplicate' ? duplicateCard(s, spec) : action === 'delete' ? deleteCard(s, scan, spec, tree)
    : moveCard(s, scan, spec, action === 'up' ? -1 : 1, tree);
  if (edit === null) throw new Error('not possible');
  return [...edit.changes].sort((a, b) => b.from - a.from).reduce((t, c) => t.slice(0, c.from) + c.insert + t.slice(c.to), text);
}

describe('a section is a band', () => {
  it("a section's inner lines are editable and its inner blocks are cards", async () => {
    await openRich(SECTION);
    expect(bands()).toHaveLength(1);
    expect(ends()).toHaveLength(1);
    expect(band().getAttribute('data-block')).toBe('section');
    expect(ruled()).toEqual(['Inside text.', '']);
    const cta = card('cta');
    // The card stands between the two bars.
    expect(band().compareDocumentPosition(cta) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(cta.compareDocumentPosition(end()) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    // Both bars are one position each; the body line is not.
    const s = sectionAt(SECTION);
    const closer = SECTION.indexOf('[/section]');
    expect(atomic()).toEqual(expect.arrayContaining([[s.from, SECTION.indexOf('\n')], [closer, closer + 10]]));
    expect(atomic().some(([from, to]) => from <= SECTION.indexOf('Inside') + 3 && SECTION.indexOf('Inside') + 3 <= to)).toBe(false);

    // Typing at the end of the body line changes that line and nothing else; the band stays drawn around it.
    const at = SECTION.indexOf('Inside text.') + 'Inside text.'.length;
    caretAt(at);
    act(() => { cm().dispatch({ changes: { from: at, insert: 'x' }, selection: { anchor: at + 1 }, userEvent: 'input.type' }); });
    expect(doc()).toBe(SECTION.replace('Inside text.', 'Inside text.x'));
    expect(ruled()).toEqual(['Inside text.x', '']);
    expect(bands()).toHaveLength(1);
    expect(ends()).toHaveLength(1);
  });

  it("ArrowDown from the line above lands on the top bar's focus, not inside its text", async () => {
    const text = `Above.\n${SECTION}`;
    await openRich(text);
    verticalByLine();
    caretAt(3);
    await userEvent.keyboard('{ArrowDown}');
    expect(document.activeElement).toBe(band());
    expect(head()).toBe(sectionAt(text).from);
    expect(doc()).toBe(text);
  });

  it('the bar says Section and the tone, as text', async () => {
    await openRich('[section tone="soft"]\nA.\n[/section]\n\n[section tone="<b>dusk</b>"]\nB.\n[/section]\n\n[section]\nC.\n[/section]');
    expect(band(0).getAttribute('role')).toBe('group');
    expect(band(0).getAttribute('aria-label')).toBe('Section');
    expect(band(0).querySelector('.rich-card-label')?.textContent).toBe('Section');
    expect(band(0).querySelector('.rich-band-tone')?.textContent).toBe(' · Soft');
    // A tone with no word of its own is shown as written, and markup in it stays text.
    expect(band(1).querySelector('.rich-band-tone')?.textContent).toBe(' · <b>dusk</b>');
    expect(band(1).querySelector('b')).toBeNull();
    expect(band(2).querySelector('.rich-band-tone')).toBeNull();
    expect(end(0).textContent).toBe('End of section');
    expect(end(0).querySelector('button')).toBeNull();
    const bar = within(band(0));
    for (const name of ['Edit Section', 'Move Section up', 'Move Section down', 'Duplicate Section', 'Delete Section', 'More actions for Section']) {
      expect(bar.getByRole('button', { name })).toBeInTheDocument();
    }
    await userEvent.click(button(band(0), 'more'));
    expect(bar.getByRole('menuitem', { name: 'Edit as text: Section' })).toHaveAttribute('data-action', 'text');
  });

  it('move, duplicate and delete act on the whole section, one undo step each', async () => {
    const text = `Intro.\n\n${SECTION}\nOutro.`;
    await openRich(text);
    for (const action of ['up', 'down', 'duplicate'] as const) {
      const expected = expectedDoc(action, sectionAt(doc()));
      await userEvent.click(button(band(), action));
      expect(doc()).toBe(expected);
      await waitFor(() => { expect(document.activeElement?.classList.contains('rich-band')).toBe(true); });
      act(() => { undo(cm()); });
      expect(doc()).toBe(text);
    }
    const expected = expectedDoc('delete', sectionAt(doc()));
    await userEvent.click(button(band(), 'delete'));
    expect(doc()).toBe(expected);
    expect(doc()).toBe('Intro.\n\nOutro.');
    expect(region()).toHaveTextContent('Deleted');
    expect(bands()).toHaveLength(0);
    await userEvent.click(within(region() as HTMLElement).getByRole('button', { name: 'Undo' }));
    expect(doc()).toBe(text);
    await waitFor(() => { expect(document.activeElement).toBe(band()); });
  });

  it('a card inside moves within the section and not past its bars', async () => {
    const text = 'Intro.\n\n[section]\n[cta label="Go"]\n\nBody.\n[/section]\n\nOutro.';
    await openRich(text);
    await waitFor(() => { expect(button(card('cta'), 'up').disabled).toBe(true); });
    expect(button(card('cta'), 'down').disabled).toBe(false);
    await userEvent.click(button(card('cta'), 'down'));
    expect(doc()).toBe('Intro.\n\n[section]\nBody.\n\n[cta label="Go"]\n[/section]\n\nOutro.');
    await waitFor(() => { expect(button(card('cta'), 'down').disabled).toBe(true); });
    expect(button(card('cta'), 'up').disabled).toBe(false);
  });

  it('Edit changes the tone and keeps the body byte for byte', async () => {
    const body = 'Inside  text, *as written*.\n\n[cta label="Go"]\n\n<div>raw</div>\n';
    const text = `Intro.\n\n[section tone="soft"]\n${body}[/section]\n\nOutro.`;
    await openRich(text);
    await userEvent.click(button(band(), 'edit'));
    const form = await screen.findByRole('dialog', { name: 'Edit Section' });
    expect(field(form, 'section.tone').value).toBe('soft');
    setField(form, 'section.tone', 'strong');
    await save(form);
    expect(doc()).toBe(text.replace('tone="soft"', 'tone="strong"'));
    expect(doc()).toContain(`]\n${body}[/section]`);
    await waitFor(() => { expect(document.activeElement).toBe(band()); });
    expect(band().querySelector('.rich-band-tone')?.textContent).toBe(' · Strong');
  });

  it("find inside a bar's attributes shows the section as text", async () => {
    await openRich(`Intro soft.\n\n${SECTION}`);
    openSearchPanel(cm());
    act(() => { cm().dispatch({ effects: setSearchQuery.of(new SearchQuery({ search: 'soft' })) }); });
    act(() => { findNext(cm()); });
    expect(bands()).toHaveLength(1);
    act(() => { findNext(cm()); });
    expect(cm().state.selection.main.from).toBe(doc().indexOf('soft"'));
    expect(bands()).toHaveLength(0);
    expect(ends()).toHaveLength(0);
    expect([...document.querySelectorAll('.cm-line')].map((l) => l.textContent)).toContain('[section tone="soft"]');
    // The card inside keeps its own rule: it is still a card.
    expect(card('cta')).toBeInTheDocument();
    act(() => { cm().dispatch({ selection: { anchor: doc().indexOf('Inside') }, userEvent: 'select' }); });
    expect(bands()).toHaveLength(1);
    expect(doc()).toBe(`Intro soft.\n\n${SECTION}`);
  });
});

describe('the bars and the keyboard', () => {
  const text = `Intro.\n\n${SECTION}\nOutro.`;
  const s = sectionAt(text);
  const bodyStart = text.indexOf('Inside');
  const closer = text.indexOf('[/section]');

  it('from the top bar the arrows go into the body or above; the closing bar is a stop on the way down and up', async () => {
    await openRich(text);
    verticalByLine();
    fireEvent.mouseDown(band().querySelector('.rich-card-label') as Element, { button: 0 });
    expect(document.activeElement).toBe(band());
    expect(head()).toBe(s.from);
    await userEvent.keyboard('{ArrowDown}');
    expect(document.activeElement).toBe(cm().contentDOM);
    expect(head()).toBe(bodyStart);
    // Down through the body: the blank line, the card, the closing bar, then past it.
    await userEvent.keyboard('{ArrowDown}{ArrowDown}');
    expect(document.activeElement).toBe(card('cta'));
    await userEvent.keyboard('{ArrowDown}');
    expect(document.activeElement).toBe(end());
    expect(head()).toBe(closer);
    await userEvent.keyboard('{ArrowDown}');
    expect(document.activeElement).toBe(cm().contentDOM);
    expect(head()).toBe(s.to + 1);
    // And back up.
    await userEvent.keyboard('{ArrowUp}');
    expect(document.activeElement).toBe(end());
    await userEvent.keyboard('{ArrowUp}');
    expect(document.activeElement).toBe(card('cta'));
    act(() => { band().focus(); });
    caretAt(s.from);
    act(() => { band().focus(); });
    await userEvent.keyboard('{ArrowUp}');
    expect(document.activeElement).toBe(cm().contentDOM);
    expect(head()).toBe(s.from - 1);
    expect(doc()).toBe(text);
  });

  it('the last body line steps onto the closing bar; Delete at its end and Backspace below the section only focus a bar', async () => {
    const plain = 'Intro.\n\n[section]\nBody.\n[/section]\nAfter.';
    const p = sectionAt(plain);
    const pClose = plain.indexOf('[/section]');
    await openRich(plain);
    verticalByLine();
    caretAt(plain.indexOf('Body.') + 2);
    await userEvent.keyboard('{ArrowDown}');
    expect(document.activeElement).toBe(end());
    caretAt(plain.indexOf('Body.') + 5);
    await userEvent.keyboard('{ArrowRight}');
    expect(document.activeElement).toBe(end());
    caretAt(plain.indexOf('Body.') + 5);
    await userEvent.keyboard('{Delete}');
    expect(document.activeElement).toBe(end());
    expect(head()).toBe(pClose);
    caretAt(p.to + 1);
    await userEvent.keyboard('{Backspace}');
    expect(document.activeElement).toBe(end());
    caretAt(plain.indexOf('Body.'));
    await userEvent.keyboard('{Backspace}');
    expect(document.activeElement).toBe(band());
    expect(doc()).toBe(plain);
  });

  it('on the closing bar Enter, Backspace, Delete and Alt+arrows do nothing; typing starts a paragraph after the section', async () => {
    await openRich(text);
    act(() => { end().focus(); });
    caretAt(closer);
    act(() => { end().focus(); });
    await userEvent.keyboard('{Enter}{Backspace}{Delete}{Alt>}{ArrowUp}{ArrowDown}{/Alt}');
    expect(doc()).toBe(text);
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(document.activeElement).toBe(end());
    await userEvent.keyboard('Z');
    expect(doc()).toBe(text.replace('[/section]\n', '[/section]\n\nZ\n'));
  });

  it('on the top bar Enter edits, Alt+Down moves the section, a character starts the body, Delete removes it all', async () => {
    await openRich(text);
    const focusTop = () => { caretAt(sectionAt(doc()).from); act(() => { band().focus(); }); };
    focusTop();
    await userEvent.keyboard('{Enter}');
    expect(await screen.findByRole('dialog', { name: 'Edit Section' })).toBeInTheDocument();
    await userEvent.keyboard('{Escape}');
    await waitFor(() => { expect(document.activeElement).toBe(band()); });

    const moved = expectedDoc('down', sectionAt(doc()));
    await userEvent.keyboard('{Alt>}{ArrowDown}{/Alt}');
    expect(doc()).toBe(moved);
    await waitFor(() => { expect(document.activeElement).toBe(band()); });
    act(() => { undo(cm()); });
    expect(doc()).toBe(text);

    focusTop();
    await userEvent.keyboard('Q');
    expect(doc()).toBe(text.replace('[section tone="soft"]\n', '[section tone="soft"]\n\nQ\n\n'));
    act(() => { undo(cm()); });

    focusTop();
    await userEvent.keyboard('{Delete}');
    expect(doc()).toBe('Intro.\n\nOutro.');
    expect(region()).toHaveTextContent('Deleted');
  });

  it('copy on the top bar takes the whole section; on the closing bar it takes nothing', async () => {
    await openRich(text);
    caretAt(s.from);
    act(() => { band().focus(); });
    const data = new Map<string, string>();
    const clipboardData = { setData: (k: string, v: string) => { data.set(k, v); }, getData: (k: string) => data.get(k) ?? '' };
    fireEvent.copy(band(), { clipboardData });
    expect(data.get('text/plain')).toBe(text.slice(s.from, s.to));
    data.clear();
    fireEvent.copy(end(), { clipboardData });
    expect(data.size).toBe(0);
  });
});

describe('the shapes a section comes in', () => {
  it('nested sections nest bands, and a card two sections deep is a card drawn inside both', async () => {
    const text = '[section tone="soft"]\nOuter.\n\n[section tone="strong"]\nInner.\n\n[cta label="Deep"]\n[/section]\n\nAfter inner.\n[/section]';
    await openRich(text);
    expect(bands()).toHaveLength(2);
    expect(ends()).toHaveLength(2);
    expect(band(1).classList.contains('rich-nested')).toBe(true);
    expect(band(1).style.getPropertyValue('--rich-depth')).toBe('1');
    expect(band(0).classList.contains('rich-nested')).toBe(false);
    expect(card('cta').style.getPropertyValue('--rich-depth')).toBe('2');
    const depthOf = (t: string) => [...document.querySelectorAll<HTMLElement>('.cm-line.rich-section-line')]
      .find((l) => l.textContent === t)?.style.getPropertyValue('--rich-depth');
    expect(depthOf('Outer.')).toBe('1');
    expect(depthOf('Inner.')).toBe('2');
    expect(depthOf('After inner.')).toBe('1');
    // The deep card moves within the inner section only.
    await waitFor(() => { expect(button(card('cta'), 'down').disabled).toBe(true); });
    expect(button(card('cta'), 'up').disabled).toBe(false);
  });

  it('an inner section shown as text leaves the outer band drawn, its rule on the inner lines, and the card inside a card', async () => {
    const text = '[section tone="soft"]\nOuter.\n\n[section tone="strong"]\nInner.\n\n[cta label="Deep"]\n[/section]\n\nAfter inner.\n[/section]';
    await openRich(text);
    const inner = sectionAt(text, 1);
    act(() => { cm().dispatch({ selection: { anchor: inner.from + 3 } }); });
    expect(bands()).toHaveLength(1);
    expect(ends()).toHaveLength(1);
    expect(band(0).getAttribute('data-block')).toBe('section');
    // The inner frame is text: its lines are the outer band's body, ruled at depth 1, and the card is drawn one deep.
    const depthOf = (t: string) => [...document.querySelectorAll<HTMLElement>('.cm-line.rich-section-line')]
      .find((l) => l.textContent === t)?.style.getPropertyValue('--rich-depth');
    expect(depthOf('Inner.')).toBe('1');
    expect(ruled()).toContain('[section tone="strong"]');
    expect(card('cta').style.getPropertyValue('--rich-depth')).toBe('1');
    expect(doc()).toBe(text);
  });

  it('an empty body, a section at the very start and end of the text: the bars are stops the arrows pass between', async () => {
    const text = '[section]\n[/section]';
    await openRich(text);
    verticalByLine();
    expect(ruled()).toEqual([]);
    caretAt(0);
    act(() => { band().focus(); });
    await userEvent.keyboard('{ArrowUp}');
    expect(document.activeElement).toBe(band());
    await userEvent.keyboard('{ArrowDown}');
    expect(document.activeElement).toBe(end());
    await userEvent.keyboard('{ArrowDown}');
    expect(document.activeElement).toBe(end());
    await userEvent.keyboard('{ArrowUp}');
    expect(document.activeElement).toBe(band());
    expect(doc()).toBe(text);
  });

  it('an unclosed section stays text with the unparsed marker; one whose opener shares its line stays text, its card a card', async () => {
    await openRich('Intro.\n\n[section tone="soft"]\nNo closer.\n');
    expect(bands()).toHaveLength(0);
    expect(document.querySelectorAll('.rich-unparsed')).toHaveLength(1);
    act(() => { cm().dispatch({ changes: { from: 0, to: doc().length, insert: '[section] Lead.\n\n[cta label="Go"]\n[/section]\n' } }); });
    expect(bands()).toHaveLength(0);
    expect(ends()).toHaveLength(0);
    expect(ruled()).toEqual([]);
    expect(card('cta')).toBeInTheDocument();
    act(() => { cm().dispatch({ changes: { from: 0, to: doc().length, insert: '[section]\n\n[cta label="Go"]\nTail.[/section]\n' } }); });
    expect(bands()).toHaveLength(0);
  });

  it('a caret strictly inside a bar shows the frame as text until it leaves; Edit as text does the same', async () => {
    await openRich(`Intro.\n\n${SECTION}`);
    const s = sectionAt(doc());
    act(() => { cm().dispatch({ selection: { anchor: s.from + 3 } }); });
    expect(bands()).toHaveLength(0);
    expect(ends()).toHaveLength(0);
    expect(card('cta')).toBeInTheDocument();
    act(() => { cm().dispatch({ selection: { anchor: doc().indexOf('Inside') } }); });
    expect(bands()).toHaveLength(1);
    act(() => { cm().dispatch({ selection: { anchor: doc().indexOf('[/section]') + 4 } }); });
    expect(bands()).toHaveLength(0);
    act(() => { cm().dispatch({ selection: { anchor: 0 } }); });
    expect(bands()).toHaveLength(1);

    await userEvent.click(button(band(), 'more'));
    await userEvent.click(within(band()).getByRole('menuitem', { name: 'Edit as text: Section' }));
    expect(bands()).toHaveLength(0);
    expect(head()).toBe(s.from);
    expect(card('cta')).toBeInTheDocument();
    expect(doc()).toBe(`Intro.\n\n${SECTION}`);
  });
});
