/**
 * Which block the cursor is in, for "Edit block". Reads the same tags the page renders, and only
 * the six blocks and their children: any other shortcode ([image], [gallery]) is not a block.
 */
import { BLOCK_NAMES, schemaOf } from './blockSchemas';
import { parseShortcodesIn, parseShortcodes, tagsAt, type Tag } from './shortcodeParser';

export interface LocatedBlock {
  tag: Tag;
  /** The block name, or the child name (`card`) for a container's child. */
  schemaName: string;
  /** The container of a child; null for a block (a block nested in a section has none either). */
  parent: Tag | null;
}

/**
 * The innermost block or child with a schema around `offset`, or null (prose, a lone child, another
 * shortcode). As the expander reads them: the six block names wherever blocks are (the top level, a
 * section's body), and a child name only inside its own container's body.
 */
export function locateBlock(text: string, offset: number): LocatedBlock | null {
  const chain = tagsAt(parseShortcodes(text, BLOCK_NAMES), offset);
  const block = chain[chain.length - 1];
  if (block === undefined) return null;
  const child = schemaOf(block.name)?.child;
  if (child !== undefined && child !== null && block.bodyFrom >= 0) {
    const [hit] = tagsAt(parseShortcodesIn(text, block.bodyFrom, block.bodyTo, [child.name]), offset);
    if (hit !== undefined) return { tag: hit, schemaName: hit.name, parent: block };
  }
  return { tag: block, schemaName: block.name, parent: null };
}
