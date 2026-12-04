import { EditorView } from '@codemirror/view';

/**
 * Rich's look, from the approved mock (docs/design/editor/editor-rich-cards.html): a card on paper with a caps
 * label, one summary line and at most one thumbnail; the selected and focused states; the 16px gutter that holds
 * only the unparsable marker; a section's band (two bars and the rule down its body's side, item 4 of the mock).
 * Installed only in Rich, so the gutter editor.js's theme hides shows in Rich alone.
 * Every colour is a design token; emphasis is weight, never size.
 */
export const richTheme = EditorView.theme({
  // Above markdown-theme.js's `.cm-gutters { display: none }` and CodeMirror's light-theme gutter colours by specificity.
  '&.cm-editor .cm-scroller .cm-gutters': { display: 'flex', backgroundColor: 'var(--surface)', border: 'none' },
  '.rich-gutter': { width: '16px' },
  '.rich-gutter .cm-gutterElement': { display: 'flex', justifyContent: 'flex-end', paddingTop: '4px' },
  '.rich-unparsed': { display: 'inline-flex', color: 'var(--bad)' },
  '.rich-unparsed svg': { width: '13px', height: '13px' },
  // No vertical margin on a block widget: CodeMirror's height map does not see one, and clicks and scroll estimates
  // drift by it per card (review minor 11). The 1px gap between stacked cards is a transparent border inside the
  // measured box instead, the visible line an inset shadow, and the padding one more to keep the content where it was.
  '.rich-card': {
    position: 'relative', borderStyle: 'solid', borderColor: 'transparent', borderWidth: '1px 0', backgroundClip: 'padding-box',
    boxShadow: 'inset 0 0 0 1px var(--line)', borderRadius: '6px', backgroundColor: 'var(--paper)',
    padding: '6px 7px 9px 11px', color: 'var(--ink)', fontFamily: 'var(--font-ui)', cursor: 'default'
  },
  '.rich-card:focus': { outline: '2px solid var(--focus)', outlineOffset: '1px' },
  '.rich-card.is-selected': { backgroundColor: 'var(--accent-quiet)', boxShadow: 'inset 0 0 0 1px var(--accent)' },
  '.rich-card-head': { display: 'flex', alignItems: 'center', gap: '8px', minHeight: '24px' },
  '.rich-card-label': {
    fontSize: '12px', letterSpacing: '.08em', textTransform: 'uppercase', fontWeight: '600', color: 'var(--ink-soft)',
    whiteSpace: 'nowrap', minWidth: '0', overflow: 'hidden', textOverflow: 'ellipsis'
  },
  '.rich-card-actions': { marginLeft: 'auto', display: 'flex', alignItems: 'center', gap: '2px', flex: 'none' },
  '.rich-card-actions button': {
    border: 'none', background: 'transparent', color: 'var(--ink-soft)', font: 'inherit', cursor: 'pointer', borderRadius: '4px', padding: '0'
  },
  '.rich-card-actions button:hover:not(:disabled), .rich-card-actions button[aria-expanded="true"]': {
    backgroundColor: 'var(--accent-quiet)', color: 'var(--accent)'
  },
  '.rich-card-actions button:focus-visible': { outline: '2px solid var(--focus)', outlineOffset: '1px' },
  '.rich-card-actions button:disabled': { opacity: '.4', cursor: 'default' },
  '.rich-card-actions .rich-card-edit': { fontSize: '12px', fontWeight: '600', color: 'var(--accent)', padding: '3px 8px', whiteSpace: 'nowrap' },
  '.rich-card-actions .rich-card-icon': { width: '24px', height: '22px', display: 'inline-grid', placeItems: 'center' },
  '.rich-card-actions .rich-card-icon svg': { width: '13px', height: '13px' },
  '.rich-card-more': { position: 'relative', display: 'inline-flex' },
  '.rich-card-menu': {
    position: 'absolute', right: '-6px', top: '26px', width: '190px', zIndex: '3', backgroundColor: 'var(--surface)',
    border: '1px solid var(--line)', borderRadius: '6px', padding: '6px 0', fontSize: '14.5px', lineHeight: '1.6', color: 'var(--ink)', textAlign: 'left'
  },
  '.rich-card-menu[hidden]': { display: 'none' },
  '.rich-card-actions .rich-card-menuitem': {
    display: 'block', width: '100%', textAlign: 'left', padding: '2px 14px', borderRadius: '0', whiteSpace: 'nowrap', color: 'var(--ink)'
  },
  '.rich-card-body': { display: 'flex', alignItems: 'center', gap: '10px', marginTop: '3px', minWidth: '0' },
  '.rich-card-summary': { minWidth: '0', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' },
  '.rich-card-dot': { color: 'var(--ink-soft)' },
  '.rich-card-thumb': { width: '44px', height: '32px', borderRadius: '4px', flex: 'none', objectFit: 'cover' },
  // A section's band: two slim bars, the body lines between ruled down the side. A rule every 16px, as many as the depth.
  // As a card: the gap outside a bar is a transparent border (above the top bar, below the closing one), the line an inset shadow.
  '.rich-band, .rich-band-end': {
    position: 'relative', display: 'flex', alignItems: 'center', gap: '2px', padding: '2px 7px 2px 11px', backgroundColor: 'var(--paper)',
    borderStyle: 'solid', borderColor: 'transparent', borderWidth: '0', backgroundClip: 'padding-box', boxShadow: 'inset 0 0 0 1px var(--line)',
    color: 'var(--ink)', fontFamily: 'var(--font-ui)', cursor: 'default'
  },
  '.rich-band': { minHeight: '29px', borderRadius: '6px 6px 0 0', borderTopWidth: '1px' },
  '.rich-band-end': { minHeight: '23px', borderRadius: '0 0 6px 6px', borderBottomWidth: '1px' },
  '.rich-band-end .rich-card-label': { fontWeight: '450' },
  '.rich-band-tone': { fontSize: '12px', fontWeight: '600', color: 'var(--ink-soft)', whiteSpace: 'pre' },
  '.rich-band:focus, .rich-band-end:focus': { outline: '2px solid var(--focus)', outlineOffset: '1px' },
  '.rich-band.is-selected, .rich-band-end.is-selected': { backgroundColor: 'var(--accent-quiet)', boxShadow: 'inset 0 0 0 1px var(--accent)' },
  // Padding and a background only: a ruled line is exactly as tall as any other, so wrapped lines move as anywhere else.
  '.cm-line.rich-section-line': {
    paddingLeft: 'calc(6px + var(--rich-depth, 1) * 16px)',
    backgroundImage: 'repeating-linear-gradient(to right, var(--line) 0 2px, transparent 2px 16px)',
    backgroundSize: 'calc(var(--rich-depth, 1) * 16px) 100%', backgroundRepeat: 'no-repeat'
  },
  // A card or bar inside a band stands in from the side, the bands' rules drawn in the space it leaves.
  '.rich-nested': { marginLeft: 'calc(var(--rich-depth) * 16px)' },
  '.rich-nested::before': {
    content: '""', position: 'absolute', top: '-2px', bottom: '-2px', left: 'calc(-1px - var(--rich-depth) * 16px)',
    width: 'calc(var(--rich-depth) * 16px)', pointerEvents: 'none',
    backgroundImage: 'repeating-linear-gradient(to right, var(--line) 0 2px, transparent 2px 16px)', backgroundRepeat: 'no-repeat'
  }
});
