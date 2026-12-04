/* eslint-disable react-hooks/refs --
   The editor handle and the latest-commands ref are read only inside event handlers and effects (a
   toolbar click, a key, a scroll); the lint cannot see that through the closures built each render. */
import type { ChangeDesc } from '@codemirror/state';
import { Fragment, useEffect, useRef, useState, type ReactNode, type RefObject } from 'react';
import { useApi } from '../context';
import { useT, type Translate } from '../i18n/messages';
import { BlockFormDialog, blockLabel, insertModel } from './BlockFormDialog';
import { locateBlock } from './blockLocate';
import { BlockParseError, modelFromTag, type BlockModel } from './blockModel';
import { CodeMirrorField, type EditorHandle } from './CodeMirrorField';
import { InsertMenu } from './InsertMenu';
import { commandsIn, editorCommands, type EditorCommand } from './rich/commandRegistry';
import type { CardSpec } from './rich/cardScan';
import { richExtensions } from './rich/richExtensions';
import { undo } from '@codemirror/commands';
import type { EditorView } from '@codemirror/view';
import { focusAfter } from './rich/cardFocus';
import { useMediaLookup } from './rich/mediaLookup';
import { readWriteMode, richAvailable, writeWriteMode } from './rich/writeModeSetting';
import type { WriteMode } from './rich/writeModeField';
import { PreviewPane } from './PreviewPane';
import {
  readPreviewSettings, writePreviewSettings, type PreviewPlace, type PreviewSettings, type PreviewWidth
} from './previewSettings';
import { SHORTCODE_CARDS } from './shortcodeCards';
import { ToolbarMenu } from './ToolbarMenu';
import { uploadImage } from './upload';
import { useLatest } from './useLatest';
import { usePreviewWiring } from './usePreviewWiring';
import { useSurfaceTop } from './useSurfaceTop';

export type SaveState = 'notSaved' | 'unsaved' | 'savedLocally' | 'saved';
export const ERROR_MS = 8000;
/** How long "Deleted · Undo" stays (it also goes with the next document change). */
export const UNDO_NOTICE_MS = 5000;

/** The open block form: a new block goes in at the caret, an edited one replaces exactly the text it was read from. */
type BlockFormState =
  | { mode: 'insert'; model: BlockModel }
  | { mode: 'edit'; model: BlockModel; from: number; to: number; original: string };

/**
 * The toolbar draws the registry's format commands in its option-C layout: these three before the divider, these two
 * after it, and the rest (the registry's order) under More.
 */
const BEFORE_MORE: readonly string[] = ['bold', 'italic', 'heading'];
const AFTER_SEP: readonly string[] = ['link', 'image'];
const FORMAT = commandsIn('format');
const inRow = (ids: readonly string[]) => FORMAT.filter((c) => ids.includes(c.id));
const UNDER_MORE = FORMAT.filter((c) => !BEFORE_MORE.includes(c.id) && !AFTER_SEP.includes(c.id));

/**
 * The preview controls' labels are composed (`editor.preview.${p}`, `editor.preview.width.${w}`), which
 * MessageKeyTest cannot see; the keys are listed here: editor.preview.off editor.preview.side
 * editor.preview.full editor.preview.width.fit editor.preview.width.phone editor.preview.width.desktop
 * The write-mode labels are composed too (`editor.writeMode.${mode}`): editor.writeMode.rich editor.writeMode.source
 */
const MODES: readonly WriteMode[] = ['rich', 'source'];
const PLACES: readonly PreviewPlace[] = ['off', 'side', 'full'];
const WIDTHS: readonly PreviewWidth[] = ['fit', 'phone', 'desktop'];
const isMac = () => /Mac|iP(hone|[oa]d)/.test(navigator.platform);
const modifier = () => (isMac() ? '⌘' : 'Ctrl');

interface Props {
  handle: string;
  entryId: string | undefined;
  /** A static page is written on the same surface; only its preview routes and shell differ. */
  kind?: 'entry' | 'page';
  /** A page's title, which its preview shows above the text; entries leave it out. */
  title?: string;
  contextPath: string;
  text: string;
  onTextChange: (text: string) => void;
  saveState: SaveState;
  /** Message key of the guide's Ctrl+Enter row (weblogEdit.post here). */
  primaryActionKey: string;
  /** Message key of the guide's Ctrl+S row: weblogEdit.save, or weblogEdit.update on a live entry. */
  saveActionKey: string;
  onSave: () => void;
  onPublish: () => void;
  /** Opens the media chooser to insert at the cursor. */
  onChooseMedia: () => void;
  /** The editor, for the screen's own inserts (a media pick) and focus moves. */
  editorRef: RefObject<EditorHandle | null>;
}

/**
 * The writing surface of EditorSurface.jsp + EditorScript.jsp: toolbar, the preview setting, the CodeMirror editor, the preview, status line (words, save state, upload refusals)
 * and the writing guide. Ctrl+S and Ctrl+Enter are bound inside the editor (CodeMirror's own
 * keymap claims both) and on the document for focus anywhere else.
 */
export function EditorSurface(props: Props) {
  const t = useT();
  const api = useApi();
  const [settings, setSettings] = useState<PreviewSettings>(() => readPreviewSettings(window.localStorage, props.contextPath));
  const { place, width } = settings;
  // Rich is offered (or not) once, at mount: a resize or a rotated tablet never flips the mode under the author's hands.
  const [richOffered] = useState(() => richAvailable(window));
  const [stored, setStored] = useState<WriteMode>(() => readWriteMode(window.localStorage, props.contextPath));
  const writeMode: WriteMode = richOffered ? stored : 'source';
  const [guideOpen, setGuideOpen] = useState(false);
  const [stats, setStats] = useState({ words: 0, minutes: 0 });
  const [refusals, setRefusals] = useState<Array<{ id: number; message: string }>>([]);
  const [blockForm, setBlockForm] = useState<BlockFormState | null>(null);
  const editor = props.editorRef;
  const surface = useRef<HTMLDivElement>(null);
  useSurfaceTop(surface);
  const nextRefusal = useRef(0);
  const { onSave, onPublish, onChooseMedia, onTextChange, handle } = props;

  const choose = (next: PreviewSettings) => {
    setSettings(next);
    writePreviewSettings(window.localStorage, props.contextPath, next);
  };
  // Only a click or Mod-E writes the setting. While an IME is composing the editor refuses a switch, so the choice is
  // refused with it: the control must never show Rich while the editor is still Source.
  const chooseMode = (next: WriteMode) => {
    if (!richOffered || next === writeMode || editor.current?.view?.composing === true) {
      return;
    }
    setStored(next);
    writeWriteMode(window.localStorage, props.contextPath, next);
  };
  const toggleMode = () => { chooseMode(writeMode === 'rich' ? 'source' : 'rich'); };
  const toggleModeRef = useLatest(toggleMode);
  // What Rich asks of this screen, built once and read through a ref so the editor never holds a stale translator.
  const media = useMediaLookup(props.handle);
  const [deletedNote, setDeletedNote] = useState<{ id: number; restoredAt: number } | null>(null);
  const nextNote = useRef(0);
  const noticeRegion = useRef<HTMLDivElement>(null);
  const noticeExpired = useRef(false);
  // Where focus goes when the block form closes: the card it was opened from (null for a form opened from the toolbar).
  const returnTo = useRef<number | null>(null);
  const openCardForm = (view: EditorView, card: CardSpec) => {
    const text = view.state.doc.toString();
    try {
      const model = modelFromTag(text, card.tag, card.name);
      returnTo.current = card.from;
      setBlockForm({ mode: 'edit', model, from: card.tag.from, to: card.tag.to, original: text.slice(card.tag.from, card.tag.to) });
    } catch (e) {
      if (!(e instanceof BlockParseError)) {
        throw e;
      }
      refuse(t('blockForm.unparsable', blockLabel(t, card.name)));
    }
  };
  // "Deleted · Undo" goes after UNDO_NOTICE_MS.
  const noteId = deletedNote?.id;
  useEffect(() => {
    if (noteId === undefined) {
      return undefined;
    }
    // Not while keyboard focus is inside it (Undo is about to be pressed): it goes when focus leaves.
    const timer = setTimeout(() => {
      if (noticeRegion.current?.contains(document.activeElement) === true) {
        noticeExpired.current = true;
      } else {
        setDeletedNote(null);
      }
    }, UNDO_NOTICE_MS);
    noticeExpired.current = false;
    return () => { clearTimeout(timer); };
  }, [noteId]);

  const wiring = usePreviewWiring({ editor, settings, choose });
  const { preview, editorTop, findSource } = wiring;
  // The notice also goes with the next change to the text (its own Undo included).
  const onDocChange = (change: ChangeDesc) => {
    setDeletedNote(null);
    wiring.onDocChange(change);
  };
  const undoDelete = () => {
    const view = editor.current?.view;
    const at = deletedNote?.restoredAt ?? 0;
    if (view === undefined || view.composing) {
      return;
    }
    undo(view);
    focusAfter(view, at);
  };
  useEffect(() => {
    if (editor.current !== null) {
      setStats(editor.current.stats());
    }
  }, [props.text, editor]);

  const refuse = (message: string) => {
    const id = nextRefusal.current++;
    setRefusals((all) => [...all, { id, message }]);
    setTimeout(() => { setRefusals((all) => all.filter((r) => r.id !== id)); }, ERROR_MS);
  };

  // Every command (a toolbar tool, an Insert item, a slash-menu choice) runs through the registry with this screen's context.
  const run = (command: EditorCommand) => {
    const handle = editor.current;
    if (handle === null) {
      return;
    }
    command.run({
      editor: handle, t,
      openForm: (name) => { setBlockForm({ mode: 'insert', model: insertModel(name) }); },
      chooseMedia: onChooseMedia,
      openGuide: () => { setGuideOpen(true); }
    });
  };
  const runRef = useLatest(run);
  const runFormat = (id: string) => {
    const command = FORMAT.find((c) => c.id === id);
    if (command !== undefined) {
      runRef.current(command);
    }
  };
  const openGuide = () => { setGuideOpen(true); };

  // Edit block: the innermost block (or container child) around the caret. Text that is no block, or a
  // block that does not read (no closer), is left exactly as it is, with a notice saying why.
  const editBlock = () => {
    const view = editor.current?.view;
    if (view === undefined) {
      return;
    }
    const text = view.state.doc.toString();
    const hit = locateBlock(text, view.state.selection.main.head);
    if (hit === null) {
      refuse(t('blockForm.notBlock'));
      return;
    }
    try {
      const model = modelFromTag(text, hit.tag, hit.schemaName);
      setBlockForm({ mode: 'edit', model, from: hit.tag.from, to: hit.tag.to, original: text.slice(hit.tag.from, hit.tag.to) });
    } catch (e) {
      if (!(e instanceof BlockParseError)) {
        throw e;
      }
      refuse(t('blockForm.unparsable', blockLabel(t, hit.schemaName)));
    }
  };

  // A string is a refusal: the form stays open with the author's values, and says why (a save during IME composition,
  // or in a read-only editor, writes nothing and must never be lost).
  const submitBlock = (form: BlockFormState, text: string): string | undefined => {
    if (form.mode === 'insert') {
      // Rich refuses a write while read-only or composing: the form stays open with the author's values (review minor 1).
      if (editor.current?.insert(text) === false) {
        return t('editor.card.saveRefused');
      }
      setBlockForm(null);
      // Rich leaves the new block's card focused (the caret at its start); the form's close puts focus back there.
      const view = editor.current?.view;
      returnTo.current = view === undefined ? null : view.state.selection.main.head;
      return undefined;
    }
    const view = editor.current?.view;
    if (view?.state.sliceDoc(form.from, form.to) !== form.original) {
      setBlockForm(null);
      returnTo.current = null;
      refuse(t('blockForm.textChanged'));
      return undefined;
    }
    if (editor.current?.applyChanges([{ from: form.from, to: form.to, insert: text }]) !== true) {
      return t('editor.card.saveRefused');
    }
    setBlockForm(null);
    return undefined;
  };

  // Back to the editor when the form closes (the dialog hands focus back to the button that opened it first).
  const formOpen = blockForm !== null;
  const formWasOpen = useRef(false);
  useEffect(() => {
    if (formWasOpen.current && !formOpen) {
      const card = returnTo.current;
      returnTo.current = null;
      if (card === null || editor.current?.focusCardAt(card) !== true) {
        editor.current?.focus();
      }
    }
    formWasOpen.current = formOpen;
  }, [formOpen, editor]);

  // Ctrl+S / Ctrl+Enter / Ctrl+/ (and Ctrl+E where Rich is offered) with focus outside the editor (the title, the rail).
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.defaultPrevented || !(event.ctrlKey || event.metaKey)) {
        return;
      }
      if (event.key === 's' || event.key === 'S') {
        event.preventDefault();
        onSave();
      } else if (event.key === 'Enter') {
        event.preventDefault();
        onPublish();
      } else if (event.key === '/') {
        event.preventDefault();
        setGuideOpen(true);
      } else if ((event.key === 'e' || event.key === 'E') && richOffered && (isMac() ? event.metaKey : true)
        && !(event.target instanceof Element && event.target.closest('[role="dialog"]') !== null)) {
        // Not under an open dialog (a block form), and on a Mac only Cmd+E: Ctrl+E is line end in a text field there (review minor 9).
        event.preventDefault();
        toggleModeRef.current();
      }
    };
    document.addEventListener('keydown', onKey);
    return () => { document.removeEventListener('keydown', onKey); };
  }, [onSave, onPublish, richOffered, toggleModeRef]);

  useEffect(() => {
    if (!guideOpen) {
      return undefined;
    }
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setGuideOpen(false);
      }
    };
    document.addEventListener('keydown', onKey);
    return () => { document.removeEventListener('keydown', onKey); };
  }, [guideOpen]);

  const upload = (files: File[]) => {
    const queue = [...files];
    const next = async (): Promise<void> => {
      const file = queue.shift();
      if (file === undefined) {
        return;
      }
      const placeholder = `[${t('editor.uploadingPlaceholder')} ${file.name.replace(/[[\]]/g, '')}…]`;
      const before = editor.current?.getValue() ?? '';
      editor.current?.insert(`${placeholder}\n`);
      const inserted = insertedAround(before, editor.current?.getValue() ?? '', placeholder);
      const result = await uploadImage(api, handle, file);
      if (result.id !== undefined) {
        editor.current?.replaceInEditor(placeholder, `[image id="${result.id}"]`);
      } else {
        // Take out what the insert added; when its neighbours were edited meanwhile, as much of it as is still there.
        withdraw(inserted, placeholder);
        refuse(result.detail ?? t('editor.uploadFailed'));
      }
      await next();
    };
    void next();
  };

  // Removes `inserted` (the placeholder and the line breaks the insert put around it); if the author edited next to it, the longest
  // tail of its leading part that is still there, then the placeholder alone.
  const withdraw = (inserted: string, placeholder: string) => {
    const at = inserted.indexOf(placeholder);
    for (let start = 0; start <= at; start += 1) {
      if (editor.current?.replaceInEditor(inserted.slice(start), '') === true) return;
    }
    editor.current?.replaceInEditor(placeholder, '');
  };

  // Read by the browser suite's seam and by cards (a file dropped or pasted on one).
  const uploadRef = useLatest(upload);
  const hostRef = useLatest({ t, media, openCardForm });
  const [richHost] = useState(() => ({
    t: ((key, ...args) => hostRef.current.t(key, ...args)) as Translate,
    media: { peek: (id: string) => hostRef.current.media.peek(id), load: (id: string) => hostRef.current.media.load(id) },
    editCard: (view: EditorView, card: CardSpec) => { hostRef.current.openCardForm(view, card); },
    deleted: (_view: EditorView, restoredAt = 0) => { setDeletedNote({ id: nextNote.current++, restoredAt }); },
    upload: (files: File[]) => { uploadRef.current(files); }
  }));
  // The browser suite's seam (it/support, EditorUploadIT): the name the JSP editors' page script gave it.
  useEffect(() => {
    const seam = window as unknown as Record<string, unknown>;
    seam['pressroomUploadImages'] = (files: File[]) => { uploadRef.current(files); };
    return () => { delete seam['pressroomUploadImages']; };
  }, [uploadRef]);

  const shortcodes = SHORTCODE_CARDS.map((c) => ({ name: c.name, snippet: c.snippet, label: t(c.labelKey) }));
  const saveLabel = {
    notSaved: t('weblogEdit.unsaved'), unsaved: t('editor.status.unsaved'),
    savedLocally: t('editor.status.savedLocally'), saved: t('editor.status.saved')
  }[props.saveState];
  const mod = modifier();
  const tip = (label: string, shortcut?: string) => (shortcut === undefined ? label : `${label} (${shortcut.replace('Ctrl+', mod === 'Ctrl' ? 'Ctrl+' : mod)})`);

  const toolButton = (tool: EditorCommand) => (
    <button key={tool.id} type="button" className="editor-tool" data-cmd={tool.id}
            title={tip(t(tool.titleKey), tool.shortcut)} disabled={place === 'full'} {...(tool.shortcut ? { 'data-shortcut': true } : {})}
            onClick={() => { run(tool); }}>
      <span className={`bi ${tool.icon ?? ''}`} aria-hidden="true" />
      <span className="visually-hidden">{t(tool.titleKey)}</span>
    </button>
  );

  return (
    <>
      <div className="editor-surface" id="editorSurface" ref={surface} data-preview={place} data-write-mode={writeMode}>
        <div className="editor-toolbar" id="editorToolbar" role="toolbar" aria-label={t('editor.toolbar')}>
          {inRow(BEFORE_MORE).map(toolButton)}
          <span className="editor-tool-sep" aria-hidden="true" />
          {inRow(AFTER_SEP).map(toolButton)}
          <ToolbarMenu id="editorMoreButton" label={t('editor.toolbar.more')} buttonClassName="editor-tool" role="menu" disabled={place === 'full'}>
            {UNDER_MORE.map((tool) => (
              <button key={tool.id} type="button" role="menuitem" className="dropdown-item" data-cmd={tool.id}
                      disabled={place === 'full'} onClick={() => { run(tool); }}>
                <span className={`bi ${tool.icon ?? ''}`} aria-hidden="true" />{t(tool.titleKey)}
              </button>
            ))}
          </ToolbarMenu>
          <span className="editor-tool-sep" aria-hidden="true" />
          <InsertMenu commands={editorCommands()} disabled={place === 'full'} onPick={run} />
          <button type="button" className="editor-tool" data-cmd="editBlock" title={t('editor.editBlock')} disabled={place === 'full'} onClick={editBlock}>
            <span className="bi bi-pencil-square" aria-hidden="true" />
            <span className="visually-hidden">{t('editor.editBlock')}</span>
          </button>
          <div className="editor-toolctl">
            {richOffered ? (
              <div className="editor-seg" id="editorWriteMode" role="radiogroup" aria-label={t('editor.writeMode')}
                   title={`${t('editor.writeMode')} (${mod}+E)`}>
                {MODES.map((m) => (
                  <button key={m} type="button" role="radio" aria-checked={writeMode === m} data-value={m}
                          onClick={() => { chooseMode(m); }}>
                    {t(`editor.writeMode.${m}`)}
                  </button>
                ))}
              </div>
            ) : null}
            <div className="editor-ctl">
              <span className="editor-ctllabel" id="editorPreviewLabel">{t('editor.preview')}</span>
              <ToolbarMenu id="editorPreviewButton" labelledBy="editorPreviewLabel editorPreviewButton" buttonClassName="editor-segbtn" alignEnd
                           label={place === 'off' ? t('editor.preview.off') : `${t(`editor.preview.${place}`)} · ${t(`editor.preview.width.${width}`)}`}>
                <p className="menu-group" id="editorPreviewPlaceLabel">{t('editor.preview')}</p>
                <div id="editorPreviewPlace" role="radiogroup" aria-labelledby="editorPreviewPlaceLabel">
                  {PLACES.map((p) => (
                    <button key={p} type="button" role="radio" aria-checked={place === p} data-value={p} className="dropdown-item"
                            onClick={() => { choose({ place: p, width }); }}>
                      {t(`editor.preview.${p}`)}
                    </button>
                  ))}
                </div>
                {place === 'off' ? null : (
                  <>
                    <hr className="menu-rule" />
                    <p className="menu-group" id="editorPreviewWidthLabel">{t('editor.preview.width')}</p>
                    <div id="editorPreviewWidth" role="radiogroup" aria-labelledby="editorPreviewWidthLabel">
                      {WIDTHS.map((w) => (
                        <button key={w} type="button" role="radio" aria-checked={width === w} data-value={w} className="dropdown-item"
                                onClick={() => { choose({ place, width: w }); }}>
                          {t(`editor.preview.width.${w}`)}
                        </button>
                      ))}
                    </div>
                  </>
                )}
              </ToolbarMenu>
            </div>
          </div>
          <button type="button" className="editor-tool editor-help" data-cmd="help" data-shortcut
                  title={tip(t('editor.guide'), 'Ctrl+/')} onClick={openGuide}>
            <span className="bi bi-question-circle" aria-hidden="true" />
            <span className="visually-hidden">{t('editor.guide')}</span>
          </button>
        </div>
        <div className="editor-panes">
          <CodeMirrorField ref={editor} value={props.text} onChange={onTextChange} label={t('editor.textLabel')}
                           placeholder={t('editor.placeholder')} shortcodes={shortcodes}
                           onSave={onSave} onPublish={onPublish} onHelp={openGuide}
                           onBold={() => { runFormat('bold'); }}
                           onItalic={() => { runFormat('italic'); }}
                           onLink={() => { runFormat('link'); }}
                           onUpload={upload} onDocChange={onDocChange}
                           writeMode={writeMode} rich={() => richExtensions(richHost, (command, range) => {
                             // The command's own write replaces the "/query"; a form or chooser keeps it in the text until then.
                             editor.current?.replaceOnInsert(range);
                             runRef.current(command);
                           })}
                           {...(richOffered ? { onToggleMode: () => { toggleModeRef.current(); } } : {})} />
          <PreviewPane ref={preview} handle={props.handle} entryId={props.entryId} kind={props.kind ?? 'entry'} title={props.title} text={props.text}
                       visible={place !== 'off'} width={width} scrollFraction={() => editor.current?.scrollFraction() ?? 0}
                       currentText={() => editor.current?.view === undefined ? props.text : editor.current.getValue()}
                       editorTop={editorTop} onSourceClick={findSource} />
        </div>
        {/* Always in the page: a live region inserted together with its text is announced unreliably. */}
        <div className="editor-undo-notice" id="editorUndoNotice" role="status" ref={noticeRegion}
             onBlur={(event) => {
               if (noticeExpired.current && !event.currentTarget.contains(event.relatedTarget as Node | null)) setDeletedNote(null);
             }}>
          {deletedNote === null ? null : (
            <>
              {t('editor.card.deleted')}<span className="editor-undo-dot"> · </span>
              <button type="button" className="editor-undo-button" onClick={undoDelete}>{t('editor.card.undo')}</button>
            </>
          )}
        </div>
        <div className="editor-status" id="editorStatus">
          <span id="editorStatusWords">{t('editor.status.words', stats.words, stats.minutes)}</span>
          <span id="editorStatusSave">{saveLabel}</span>
          <span className="editor-status-alerts" id="editorStatusAlerts" role="status">
            {refusals.map((r) => <span key={r.id} className="is-error">{r.message}</span>)}
          </span>
        </div>
      </div>
      {blockForm === null ? null : (
        <BlockFormDialog handle={handle} model={blockForm.model} mode={blockForm.mode}
                         onSubmit={(text) => submitBlock(blockForm, text)}
                         onCancel={() => { setBlockForm(null); editor.current?.replaceOnInsert(null); }} />
      )}
      {guideOpen ? <Guide modifier={mod} richOffered={richOffered} saveActionKey={props.saveActionKey} primaryActionKey={props.primaryActionKey}
                          onClose={() => { setGuideOpen(false); }} /> : null}
    </>
  );
}

/**
 * What an insert added to the text: the span of `after` holding `marker` whose removal gives `before` back. The insert
 * may have put line breaks around it (Rich gives a block its own lines), and equal characters can slide the span, so the
 * windows that hold the marker are tried; the marker alone when none restores `before`.
 */
function insertedAround(before: string, after: string, marker: string): string {
  const length = after.length - before.length;
  const at = after.indexOf(marker);
  for (let from = Math.max(0, at + marker.length - length); at >= 0 && from <= at; from += 1) {
    if (after.slice(0, from) + after.slice(from + length) === before) return after.slice(from, from + length);
  }
  return marker;
}

/** The writing guide: an offcanvas beside the editor rather than a modal over it. */
function Guide({ modifier: mod, richOffered, saveActionKey, primaryActionKey, onClose }: {
  modifier: string; richOffered: boolean; saveActionKey: string; primaryActionKey: string; onClose: () => void;
}) {
  const t = useT();
  const key = (rest: ReactNode) => <><kbd className="editor-mod">{mod}</kbd>+{rest}</>;
  return (
    <div className="offcanvas offcanvas-end editor-guide show" style={{ visibility: 'visible' }} tabIndex={-1}
         id="editorGuide" aria-labelledby="editorGuideTitle">
      <div className="offcanvas-header">
        <p className="rail-group-label mb-0" id="editorGuideTitle">{t('editor.guide')}</p>
        <button type="button" className="btn-close" aria-label={t('generic.close')} onClick={onClose} />
      </div>
      <div className="offcanvas-body">
        <p className="rail-group-label">{t('editor.guide.markdown')}</p>
        <table className="editor-guide-table">
          <tbody>
            <tr><td><code>## {t('editor.heading')}</code></td><td>{t('editor.guide.h1')}</td></tr>
            <tr><td><code>**{t('editor.boldPlaceholder')}**</code></td><td>{t('editor.bold')}</td></tr>
            <tr><td><code>*{t('editor.italicPlaceholder')}*</code></td><td>{t('editor.italic')}</td></tr>
            <tr><td><code>[{t('editor.linkPlaceholder')}](https://…)</code></td><td>{t('editor.link')}</td></tr>
            <tr><td><code>- {t('editor.guide.item')}</code></td><td>{t('editor.bulletList')}</td></tr>
            <tr><td><code>1. {t('editor.guide.item')}</code></td><td>{t('editor.numberedList')}</td></tr>
            <tr><td><code>&gt; {t('editor.guide.quote')}</code></td><td>{t('editor.quote')}</td></tr>
            <tr><td><code>`{t('editor.codePlaceholder')}`</code></td><td>{t('editor.code')}</td></tr>
            <tr><td><code>| a | b |</code></td><td>{t('editor.table')}</td></tr>
          </tbody>
        </table>
        <p className="rail-group-label">{t('editor.guide.shortcodes')}</p>
        <table className="editor-guide-table">
          <tbody>
            {SHORTCODE_CARDS.map((card) => (
              <tr key={card.name} data-shortcode={card.name}>
                <td>
                  <code>{card.snippet}</code>
                  {card.guideExamples?.map((example) => (<Fragment key={example}><br /><code>{example}</code></Fragment>))}
                </td>
                <td>{t(card.labelKey)}</td>
              </tr>
            ))}
          </tbody>
        </table>
        <p className="rail-group-label">{t('editor.guide.shortcuts')}</p>
        <table className="editor-guide-table">
          <tbody>
            <tr><td>{key(<kbd>S</kbd>)}</td><td>{t(saveActionKey)}</td></tr>
            <tr><td>{key(<kbd>Enter</kbd>)}</td><td>{t(primaryActionKey)}</td></tr>
            <tr><td>{key(<><kbd>B</kbd> / <kbd>I</kbd></>)}</td><td>{t('editor.bold')} / {t('editor.italic')}</td></tr>
            <tr><td>{key(<kbd>K</kbd>)}</td><td>{t('editor.link')}</td></tr>
            <tr><td>{key(<kbd>F</kbd>)}</td><td>{t('editor.find')}</td></tr>
            {richOffered ? <tr><td>{key(<kbd>E</kbd>)}</td><td>{t('editor.writeMode')}</td></tr> : null}
            <tr><td>{key(<kbd>/</kbd>)}</td><td>{t('editor.guide')}</td></tr>
            <tr><td><kbd>Esc</kbd> <kbd>Tab</kbd></td><td>{t('editor.guide.leaveEditor')}</td></tr>
          </tbody>
        </table>
      </div>
    </div>
  );
}
