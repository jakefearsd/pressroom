/**
 * Which block the cursor is in, for "Edit block". Reads the same tags the page renders, and only
 * the six blocks and their children: any other shortcode ([image], [gallery]) is not a block.
 */
import { BLOCK_TAG_NAMES, parentBlockOf } from './blockSchemas';
import { parseShortcodes, tagsAt, type Tag } from './shortcodeParser';

export interface LocatedBlock {
  tag: Tag;
  /** The block name, or the child name (`card`) for a container's child. */
  schemaName: string;
  /** The container of a child; null for a block (a block nested in a section has none either). */
  parent: Tag | null;
}

/** The innermost block or child with a schema around `offset`, or null (prose, a lone child, another shortcode). */
export function locateBlock(text: string, offset: number): LocatedBlock | null {
  const chain = tagsAt(parseShortcodes(text, BLOCK_TAG_NAMES), offset);
  const innermostFirst = chain.map((tag, i) => ({ tag, parent: chain[i - 1] })).reverse();
  for (const { tag, parent } of innermostFirst) {
    const container = parentBlockOf(tag.name);
    if (container === null) return { tag, schemaName: tag.name, parent: null };
    if (parent !== undefined && parent.name === container) return { tag, schemaName: tag.name, parent };
  }
  return null;
}
