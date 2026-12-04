import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { undo } from '@codemirror/commands';
import { BLOCK_SCHEMAS } from '../../../../src/admin/editor/blockSchemas';
import { scanCards } from '../../../../src/admin/editor/rich/cardScan';
import { WRITE_MODE_KEY_PREFIX } from '../../../../src/admin/editor/rich/writeModeSetting';
import {
  CARD_LABELS, FILE_NAMES, LABELS, field, fixtureMedia, fixtures, hiddenCaption, mediaGroup, rows, save, setField, type Fixture
} from '../blockFormFixtures';
import { cm, offerRich, open, resetState, restoreWindow, server, state } from '../harness';

beforeAll(() => { server.listen({ onUnhandledFrame: 'error' }); });
afterEach(() => { server.resetHandlers(); restoreWindow(); });
afterAll(() => { server.close(); });
beforeEach(() => { resetState(); window.localStorage.clear(); });

const KEY = `${WRITE_MODE_KEY_PREFIX}http://pressroom.test/pressroom`;
const doc = () => cm().state.doc.toString();

async function openRich(text: string) {
  window.localStorage.setItem(KEY, 'rich');
  offerRich();
  state.entry['text'] = text;
  open('/weblogs/alpha/entries/e1');
  await screen.findByDisplayValue('Rome trip');
  expect(doc()).toBe(text);
}

/** The card drawn for the block, or a section's top bar (its actions are a card's). */
const card = (name: string) => document.querySelector(`.rich-card[data-block="${name}"], .rich-band[data-block="${name}"]`) as HTMLElement;
const editButton = (name: string) => card(name).querySelector('button[data-action="edit"]') as HTMLButtonElement;

/** The fixtures whose block is drawn: as a card, or as a section's band (the Edit on its top bar). */
const drawn = fixtures.filter((f) => scanCards(f.text).cards[0] !== undefined);

describe('a form save from a card', () => {
  it('covers every block, the section through its band', () => {
    const drawnBlocks = new Set(drawn.map((f) => f.block));
    expect([...new Set(fixtures.map((f) => f.block))].filter((b) => !drawnBlocks.has(b))).toEqual([]);
    expect(drawn.filter((f) => f.block === 'section').length).toBeGreaterThan(0);
  });

  it.each(drawn.map((f) => [f.block, f.note, f] as const))(
    'writes what Edit block writes: the %s card (%s)', async (_block, _note, f: Fixture) => {
      fixtureMedia();
      const before = 'Intro paragraph.\n\n';
      const text = `${before}${f.text}\n\nClosing words.`;
      await openRich(text);
      await userEvent.click(editButton(f.block));
      const form = await screen.findByRole('dialog', { name: `Edit ${CARD_LABELS[f.block] ?? ''}` });
      for (const fs of BLOCK_SCHEMAS[f.block]?.fields ?? []) {
        const value = f.values[fs.name] ?? '';
        if (fs.kind === 'opaque') continue;
        if (fs.kind === 'media') {
          const group = mediaGroup(form, `${f.block}.${fs.name}`);
          if (value === '') expect(within(group).getByRole('button', { name: 'Choose…' })).toBeInTheDocument();
          else expect(await within(group).findByText(FILE_NAMES[value] ?? value)).toBeInTheDocument();
        } else if (hiddenCaption(f, fs.name)) {
          expect(within(form).queryByLabelText(LABELS[`${f.block}.${fs.name}`] ?? fs.name)).toBeNull();
        } else {
          expect(field(form, `${f.block}.${fs.name}`).value).toBe(value);
        }
      }
      if (f.items !== undefined) expect(rows(form)).toEqual(f.items.map((i) => i.values['title']));
      await save(form);
      expect(doc()).toBe(text);
      await waitFor(() => { expect(document.activeElement).toBe(card(f.block)); });
    });

  const hero = fixtures.find((f) => f.block === 'hero') as Fixture;
  const original = `Intro paragraph.\n\n${hero.text}\n\nClosing words.`;

  it('a changed save is one undo step and focus returns to the card', async () => {
    fixtureMedia();
    await openRich(original);
    await userEvent.click(editButton('hero'));
    const form = await screen.findByRole('dialog', { name: 'Edit Hero banner' });
    setField(form, 'hero.action', 'Changed button');
    await save(form);
    expect(doc()).toContain('Changed button');
    await waitFor(() => { expect(document.activeElement).toBe(card('hero')); });
    act(() => { undo(cm()); });
    expect(doc()).toBe(original);
  });

  it('Cancel changes nothing and focus returns to the card', async () => {
    fixtureMedia();
    await openRich(original);
    await userEvent.click(editButton('hero'));
    const form = await screen.findByRole('dialog', { name: 'Edit Hero banner' });
    await userEvent.click(within(form).getByRole('button', { name: 'Cancel' }));
    expect(doc()).toBe(original);
    await waitFor(() => { expect(document.activeElement).toBe(card('hero')); });
  });

  it('a save refused while an IME is composing keeps the form open and says so, and the next save writes', async () => {
    fixtureMedia();
    await openRich(original);
    await userEvent.click(editButton('hero'));
    const form = await screen.findByRole('dialog', { name: 'Edit Hero banner' });
    setField(form, 'hero.action', 'Kept button');
    Object.defineProperty(cm(), 'composing', { configurable: true, get: () => true });
    await save(form);
    expect(doc()).toBe(original);
    expect(screen.getByRole('dialog', { name: 'Edit Hero banner' })).toBeInTheDocument();
    expect(within(form).getByRole('alert')).toHaveTextContent('could not be saved');
    expect(field(form, 'hero.action').value).toBe('Kept button');
    Reflect.deleteProperty(cm(), 'composing');
    await save(form);
    expect(doc()).toContain('Kept button');
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('a new block\'s save refused while an IME is composing keeps the form open and says so (review minor 1)', async () => {
    fixtureMedia();
    await openRich('Intro paragraph.');
    act(() => { cm().focus(); cm().dispatch({ selection: { anchor: 3 } }); });
    await userEvent.click(screen.getByRole('button', { name: 'Insert' }));
    await userEvent.click(within(document.querySelector('#shortcodeInsertMenu .dropdown-menu') as HTMLElement).getByRole('menuitem', { name: 'Hero banner' }));
    const form = await screen.findByRole('dialog', { name: /Hero banner/ });
    setField(form, 'hero.action', 'Kept button');
    setField(form, 'hero.body', 'Welcome.');
    Object.defineProperty(cm(), 'composing', { configurable: true, get: () => true });
    await save(form);
    expect(doc()).toBe('Intro paragraph.');
    expect(screen.getByRole('dialog', { name: /Hero banner/ })).toBeInTheDocument();
    expect(within(form).getByRole('alert')).toHaveTextContent('could not be saved');
    Reflect.deleteProperty(cm(), 'composing');
    await save(form);
    expect(doc()).toContain('Kept button');
    expect(screen.queryByRole('dialog')).toBeNull();
  });

  it('a save while the text changed under the form writes nothing and says so', async () => {
    fixtureMedia();
    await openRich(original);
    await userEvent.click(editButton('hero'));
    const form = await screen.findByRole('dialog', { name: 'Edit Hero banner' });
    // Inside the block's own text, so the card stays where it was and a stale return would still find it.
    const inside = original.indexOf('\n', original.indexOf('[hero')) + 1;
    act(() => { cm().dispatch({ changes: { from: inside, insert: ' ' } }); });
    fireEvent.change(field(form, 'hero.action'), { target: { value: 'Late' } });
    await save(form);
    expect(doc()).toBe(`${original.slice(0, inside)} ${original.slice(inside)}`);
    expect(document.getElementById('editorStatusAlerts')).toHaveTextContent('The text changed while the form was open');
    // The refused save forgets the card it came from: focus goes to the editor, not to a card that has moved.
    await waitFor(() => { expect(cm().hasFocus).toBe(true); });
    expect(document.activeElement?.classList.contains('rich-card')).toBe(false);
  });
});
