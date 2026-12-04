import { EditorView } from '@codemirror/view';

/**
 * Rich's look, from the approved mock (docs/design/editor/editor-rich-cards.html): a card on paper with a caps
 * label, one summary line and at most one thumbnail; the selected and focused states; the 16px gutter that holds
 * only the unparsable marker. Installed only in Rich, so the gutter editor.js's theme hides shows in Rich alone.
 * Every colour is a design token; emphasis is weight, never size.
 */
export const richTheme = EditorView.theme({
  // Above markdown-theme.js's `.cm-gutters { display: none }` and CodeMirror's light-theme gutter colours by specificity.
  '&.cm-editor .cm-scroller .cm-gutters': { display: 'flex', backgroundColor: 'var(--surface)', border: 'none' },
  '.rich-gutter': { width: '16px' },
  '.rich-gutter .cm-gutterElement': { display: 'flex', justifyContent: 'flex-end', paddingTop: '4px' },
  '.rich-unparsed': { display: 'inline-flex', color: 'var(--bad)' },
  '.rich-unparsed svg': { width: '13px', height: '13px' },
  '.rich-card': {
    position: 'relative', border: '1px solid var(--line)', borderRadius: '6px', backgroundColor: 'var(--paper)',
    padding: '5px 6px 8px 10px', margin: '1px 0', color: 'var(--ink)', fontFamily: 'var(--font-ui)', cursor: 'default'
  },
  '.rich-card:focus-visible': { outline: '2px solid var(--focus)', outlineOffset: '1px' },
  '.rich-card.is-selected': { backgroundColor: 'var(--accent-quiet)', borderColor: 'var(--accent)' },
  '.rich-card-head': { display: 'flex', alignItems: 'center', gap: '8px', minHeight: '24px' },
  '.rich-card-label': {
    fontSize: '12px', letterSpacing: '.08em', textTransform: 'uppercase', fontWeight: '600', color: 'var(--ink-soft)',
    whiteSpace: 'nowrap', minWidth: '0', overflow: 'hidden', textOverflow: 'ellipsis'
  },
  '.rich-card-actions': { marginLeft: 'auto', display: 'flex', alignItems: 'center', gap: '2px', flex: 'none' },
  '.rich-card-body': { display: 'flex', alignItems: 'center', gap: '10px', marginTop: '3px', minWidth: '0' },
  '.rich-card-summary': { minWidth: '0', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' },
  '.rich-card-dot': { color: 'var(--ink-soft)' },
  '.rich-card-thumb': { width: '44px', height: '32px', borderRadius: '4px', flex: 'none', objectFit: 'cover' }
});
