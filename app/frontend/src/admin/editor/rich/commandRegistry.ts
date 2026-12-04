/**
 * The one list of editor commands (spec 2.8) the toolbar, the Insert menu and the slash menu all draw from: the format tools
 * (today's toolbar tools, their icons and shortcuts), then one command per shortcode card (the page blocks, then the content).
 * A command only knows what it does; each surface decides how to show it.
 */
import type { EditorView } from '@codemirror/view';
import type { Translate } from '../../i18n/messages';
import type { EditorHandle } from '../CodeMirrorField';
import { INSERT_ORDER, SHORTCODE_CARDS, type ShortcodeCard, type ShortcodeGroup } from '../shortcodeCards';
import { flattenCards, sectionBars } from './cardScan';
import { cardScanField } from './cardScanField';

export type CommandGroup = 'format' | 'blocks' | 'content';

export interface CommandContext {
  editor: EditorHandle;
  t: Translate;
  /** Opens the block form to insert `name`. */
  openForm(name: string): void;
  chooseMedia(): void;
  openGuide(): void;
}

export interface EditorCommand {
  /** Toolbar: the data-cmd value; blocks and content: the shortcode name. */
  id: string;
  /** The spec's "title", as a message key. */
  titleKey: string;
  group: CommandGroup;
  /** Extra words the slash menu matches besides the title (the title is translated, so it is matched at the time of use). */
  keywords: readonly string[];
  icon?: string;
  shortcut?: string;
  run(ctx: CommandContext): void;
}

/**
 * True in Rich while the selection touches a card: a caret within a card's `from..to`, or a range overlapping one. A
 * section is its two bars (its body lines are text the format tools may change). Always false in Source (no scan).
 */
function touchesCard(view: EditorView): boolean {
  const scan = view.state.field(cardScanField, false);
  if (scan === undefined) return false;
  const { from, to } = view.state.selection.main;
  const meets = (a: number, b: number): boolean => from <= b && to >= a;
  return flattenCards(scan).some((card) => {
    if (card.kind === 'card') return meets(card.from, card.to);
    const bars = sectionBars(view.state.doc, card);
    return bars !== null && (meets(bars.top.from, bars.top.to) || meets(bars.end.from, bars.end.to));
  });
}

/**
 * A toolbar tool. One that formats the selection does nothing while the selection touches a card (formatting a card's
 * own lines would break the block); one that inserts (Image, Table) always runs, since Rich puts what it inserts on its
 * own lines after the card, as Insert does (review I-3).
 */
function format(id: string, titleKey: string, icon: string, act: (ctx: CommandContext) => void, shortcut?: string, inserts = false): EditorCommand {
  return {
    id, titleKey, group: 'format', keywords: [id], icon, ...(shortcut === undefined ? {} : { shortcut }),
    run: (ctx) => { if (inserts || !touchesCard(ctx.editor.view)) act(ctx); }
  };
}

/**
 * The format tools, in the toolbar's order: the three before More, the two after the divider, then those under More.
 * Titles: editor.bold editor.italic editor.heading editor.link weblogEdit.insertMediaFile editor.quote editor.bulletList
 * editor.numberedList editor.code editor.table
 */
const FORMAT: readonly EditorCommand[] = [
  format('bold', 'editor.bold', 'bi-type-bold', ({ editor, t }) => { editor.wrapSelection('**', '**', t('editor.boldPlaceholder')); }, 'Ctrl+B'),
  format('italic', 'editor.italic', 'bi-type-italic', ({ editor, t }) => { editor.wrapSelection('*', '*', t('editor.italicPlaceholder')); }, 'Ctrl+I'),
  format('heading', 'editor.heading', 'bi-type-h2', ({ editor }) => { editor.toggleLinePrefix('## '); }),
  format('link', 'editor.link', 'bi-link-45deg', ({ editor, t }) => { editor.wrapSelection('[', '](https://)', t('editor.linkPlaceholder')); }, 'Ctrl+K'),
  format('image', 'weblogEdit.insertMediaFile', 'bi-image', ({ chooseMedia }) => { chooseMedia(); }, undefined, true),
  format('quote', 'editor.quote', 'bi-blockquote-left', ({ editor }) => { editor.toggleLinePrefix('> '); }),
  format('ul', 'editor.bulletList', 'bi-list-ul', ({ editor }) => { editor.toggleLinePrefix('- '); }),
  format('ol', 'editor.numberedList', 'bi-list-ol', ({ editor }) => { editor.toggleLinePrefix('1. '); }),
  format('code', 'editor.code', 'bi-code', ({ editor, t }) => { editor.wrapSelection('`', '`', t('editor.codePlaceholder')); }),
  format('table', 'editor.table', 'bi-table', ({ editor, t }) => {
    const header = t('editor.tableHeader');
    editor.insert(`\n| ${header} | ${header} |\n| --- | --- |\n|  |  |\n`);
  }, undefined, true)
];

function ofCard(card: ShortcodeCard): EditorCommand {
  return {
    id: card.name, titleKey: card.labelKey, group: card.group, keywords: [card.name],
    run: ({ editor, openForm, chooseMedia }) => {
      if (card.usesMediaChooser) {
        chooseMedia();
      } else if (card.hasForm === true) {
        openForm(card.name);
      } else {
        // Insert leaves focus where the block went (Rich: on its card), so nothing here takes it back.
        editor.insert(card.snippet);
      }
    }
  };
}

const ALL: readonly EditorCommand[] = [...FORMAT, ...SHORTCODE_CARDS.map(ofCard)];

/**
 * The items of one Insert group (each item's own `group`), in INSERT_ORDER's order; one the order does not name goes at
 * the group's end, in the order the items came, so a new one shows up rather than vanishing.
 */
export function inInsertOrder<T extends { id: string; group: CommandGroup }>(items: readonly T[], group: ShortcodeGroup): T[] {
  const order = INSERT_ORDER[group];
  const rank = (item: T) => {
    const at = order.indexOf(item.id);
    return at < 0 ? order.length : at;
  };
  return items.filter((item) => item.group === group).sort((a, b) => rank(a) - rank(b));
}

export function editorCommands(): readonly EditorCommand[] {
  return ALL;
}

/** The commands of one group; blocks and content in INSERT_ORDER. */
export function commandsIn(group: CommandGroup): readonly EditorCommand[] {
  return group === 'format' ? FORMAT : inInsertOrder(ALL, group);
}
