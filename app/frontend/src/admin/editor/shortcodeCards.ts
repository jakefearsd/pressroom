import { BLOCK_SCHEMAS, type BlockSchema } from './blockSchemas';

/** The Insert menu's two groups: the page blocks first, then the content a post or page is made of. */
export type ShortcodeGroup = 'blocks' | 'content';

/** The order the Insert menu lists each group in (the cards below keep the registry's order, which the guide follows). */
export const INSERT_ORDER: Readonly<Record<ShortcodeGroup, readonly string[]>> = {
  blocks: ['hero', 'features', 'cards', 'timeline', 'posts', 'subpages', 'section'],
  content: ['image', 'gallery', 'video', 'audio', 'file', 'map', 'cta', 'faq', 'contact', 'subscribe']
};

export interface ShortcodeCard {
  name: string;
  /** Which Insert menu group lists it. */
  group: ShortcodeGroup;
  /** Message key of the menu label. */
  labelKey: string;
  snippet: string;
  /** Opens the media chooser, which inserts the shortcode itself. */
  usesMediaChooser: boolean;
  /** A page block: its fields, which the block form edits. */
  schema?: BlockSchema;
  /** True when Insert opens the block form instead of inserting `snippet`. */
  hasForm?: boolean;
  /** More forms of the shortcode the writing guide shows under `snippet` (never inserted). */
  guideExamples?: readonly string[];
}

const groupOf = (name: string): ShortcodeGroup => INSERT_ORDER.blocks.includes(name) ? 'blocks' : 'content';

function block(name: string, snippet: string): ShortcodeCard {
  const schema = BLOCK_SCHEMAS[name];
  if (schema === undefined) throw new Error(`No block schema named ${name}`);
  return { name, group: groupOf(name), labelKey: `shortcode.${name}.label`, snippet, usesMediaChooser: false, schema, hasForm: true };
}

/**
 * The Insert menu and the guide's shortcode table: the registry's cards (each handler's
 * getCard()), which no API route exposes yet, so they are listed here. A test reads the Java
 * handlers' card names and fails when this list drifts from the registry.
 * Labels: shortcode.image.label shortcode.gallery.label shortcode.map.label shortcode.cta.label
 * shortcode.faq.label shortcode.video.label shortcode.contact.label shortcode.subscribe.label
 * shortcode.hero.label shortcode.features.label shortcode.cards.label shortcode.timeline.label
 * shortcode.posts.label shortcode.subpages.label shortcode.section.label shortcode.file.label shortcode.audio.label
 */
export const SHORTCODE_CARDS: readonly ShortcodeCard[] = [
  { name: 'image', group: groupOf('image'), labelKey: 'shortcode.image.label', snippet: '', usesMediaChooser: true },
  { name: 'gallery', group: groupOf('gallery'), labelKey: 'shortcode.gallery.label', snippet: '[gallery dir="default" row="320"]', usesMediaChooser: false },
  { name: 'map', group: groupOf('map'), labelKey: 'shortcode.map.label',
    snippet: '[map zoom="12"]\n[pin lat="48.8584" lng="2.2945" label="Eiffel Tower"]\n[pin lat="48.8606" lng="2.3376" label="Louvre"]\n[/map]',
    usesMediaChooser: false },
  { name: 'cta', group: groupOf('cta'), labelKey: 'shortcode.cta.label',
    snippet: '[cta href="https://example.com/book" label="Book this stay" note="Free cancellation for 48 hours"]',
    usesMediaChooser: false },
  { name: 'faq', group: groupOf('faq'), labelKey: 'shortcode.faq.label',
    snippet: '[faq]\n[q]How do I get there?[/q]\n[a]Answer.[/a]\n[q]When should I visit?[/q]\n[a]Answer.[/a]\n[/faq]',
    usesMediaChooser: false },
  { ...block('video', '[video id="media-id"]'),
    guideExamples: ['[video url="https://youtu.be/dQw4w9WgXcQ" caption="What this shows"]'] },
  block('audio', '[audio id="media-id"]'),
  { name: 'contact', group: groupOf('contact'), labelKey: 'shortcode.contact.label', snippet: '[contact]', usesMediaChooser: false },
  { name: 'subscribe', group: groupOf('subscribe'), labelKey: 'shortcode.subscribe.label', snippet: '[subscribe]', usesMediaChooser: false },
  // The page blocks: snippets identical to the Java handlers' cards (the block form edits them after insertion).
  block('hero', '[hero side="right"]\nA short, friendly introduction.\n[/hero]'),
  block('features',
    '[features columns="3"]\n[feature icon="star" title="First"]Describe it.[/feature]\n[feature icon="heart" title="Second"]Describe it.[/feature]\n[/features]'),
  block('cards',
    '[cards style="list"]\n[card title="First" href="/about"]Describe it.[/card]\n[card title="Second"]Describe it.[/card]\n[/cards]'),
  block('timeline',
    '[timeline]\n[event when="2020 to 2024" title="Role" place="Company"]What you did.[/event]\n[/timeline]'),
  block('posts', '[posts count="3" title="Latest articles"]'),
  // A page's published children as a list: bare tag, no fields, so a plain snippet card with no form.
  { name: 'subpages', group: groupOf('subpages'), labelKey: 'shortcode.subpages.label', snippet: '[subpages]', usesMediaChooser: false },
  block('section', '[section tone="soft"]\nBlocks and text go here.\n[/section]'),
  block('file', '[file id="media-id" title="Document title"]')
];
