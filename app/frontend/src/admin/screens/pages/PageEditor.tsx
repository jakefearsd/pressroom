import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { call } from '../../api/client';
import { useMeta, useWeblog } from '../../api/queries';
import { usePage, usePages, useStrandCandidates, type PageView, type PageWrite } from '../../api/pages';
import { ApiError } from '../../api/problem';
import { useBoot } from '../../context';
import type { SaveState } from '../../editor/EditorSurface';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { ProblemBanner } from '../../components/ProblemBanner';
import { useApi } from '../../context';
import { FieldFeedback } from '../../forms/FormProblem';
import { inFormWords, requiredProblem } from '../../forms/formWords';
import { useFieldErrors } from '../../forms/useFieldErrors';
import { PageTitle } from '../../frame/PageTitle';
import { useT } from '../../i18n/messages';
import { EditorShell } from '../../editor/EditorShell';
import { EditorConflict } from '../../editor/EditorConflict';
import { useEditorSession } from '../../editor/useEditorSession';
import { useLatest } from '../../editor/useLatest';
import { MediaChooser } from '../media/MediaChooser';
import { EditorSurface } from '../../editor/EditorSurface';
import { insertChosenMedia } from '../../editor/mediaInsert';
import type { EditorHandle } from '../../editor/CodeMirrorField';
import { RevisionsPanel } from './RevisionsPanel';
import { StrandParts, type PartInfo } from './StrandParts';
import { Markup, markupArg } from '../../components/Markup';
import { isSiteSpace } from './urls';
import { useHasMenu } from './useHasMenu';
import { childCount, validParents } from './pageTree';
import { invalidatePageRevisions, invalidatePages } from '../../api/invalidate';
import { PendingLine, retryOf } from '../../components/QueryBoundary';
import { useCopy } from '../../lib/useCopy';

/** Everything the form edits; its JSON is the unsaved-text snapshot and the dirty check. */
export interface FormState {
  title: string;
  slug: string;
  status: 'DRAFT' | 'PUBLISHED';
  text: string;
  showInNav: boolean;
  strand: boolean;
  parts: string[];
  metaTitle: string;
  searchDescription: string;
  canonicalUrl: string;
  noindex: boolean;
  ogImageId: string;
  /** The parent page's id; empty for a top-level page. */
  parent: string;
}

const EMPTY: FormState = {
  title: '', slug: '', status: 'DRAFT', text: '', showInNav: true, strand: false, parts: [],
  metaTitle: '', searchDescription: '', canonicalUrl: '', noindex: false, ogImageId: '', parent: ''
};

const dirty0 = (snapshot: string, page: PageView | undefined): boolean => snapshot !== JSON.stringify(formOf(page));

function formOf(page: PageView | undefined): FormState {
  return page === undefined ? EMPTY : {
    title: page.title ?? '', slug: page.slug ?? '', status: page.status === 'PUBLISHED' ? 'PUBLISHED' : 'DRAFT',
    text: page.text ?? '', showInNav: page.showInNav === true,
    strand: page.strand === true, parts: (page.parts ?? []).map((p) => p.id ?? ''),
    metaTitle: page.metaTitle ?? '', searchDescription: page.searchDescription ?? '',
    canonicalUrl: page.canonicalUrl ?? '', noindex: page.noindex === true, ogImageId: page.ogImageId ?? '',
    parent: page.parent ?? ''
  };
}

function parseSnapshot(text: string): FormState | null {
  try {
    const value: unknown = JSON.parse(text);
    if (typeof value !== 'object' || value === null) {
      return null;
    }
    // Only the form's own fields: an older snapshot may still hold keys the form no longer has (navOrder).
    const known = Object.fromEntries(Object.entries(value).filter(([key]) => key in EMPTY));
    return { ...EMPTY, ...(known as Partial<FormState>) };
  } catch {
    return null;
  }
}

/** The request field names the server reports, mapped to the control that carries each. */
const CONTROL_IDS: Record<string, string> = {
  title: 'page_bean_title', slug: 'page_bean_slug', status: 'page_bean_status',
  strand: 'page_bean_strand', entries: 'page_strand_parts', metaTitle: 'seo_metaTitle',
  searchDescription: 'seo_metaDescription', canonicalUrl: 'seo_canonicalUrl', noindex: 'seo_noindex',
  ogImageId: 'seo_ogImage_clear', text: 'edit_content', parent: 'page_bean_parent'
};

/** The fields whose refusal is said beside their control; the banner says the others. */
const EXPLAINED: ReadonlySet<string> = new Set(['title', 'slug', 'parent']);
const saysBeside = (field: string) => EXPLAINED.has(field);

const OPTIONAL = ['metaTitle', 'searchDescription', 'canonicalUrl', 'ogImageId'] as const;

/** What the page editor did, handed to the surrounding screen: the saved page and what to tell the author. */
interface Saved {
  page: PageView;
  messages: string[];
  errors: string[];
  /** The refused parts write (the page itself saved): marks the parts panel in the rebuilt form. */
  partsRefusal?: ApiError;
  /** False when the author typed after the save was sent: the form keeps their text instead of taking the server's copy. */
  reseed?: boolean;
}

/** `value`, but only once it has stopped changing for `ms`. */
function useDebounced<T>(value: T, ms: number): T {
  const [settled, setSettled] = useState(value);
  useEffect(() => {
    const timer = setTimeout(() => { setSettled(value); }, ms);
    return () => { clearTimeout(timer); };
  }, [value, ms]);
  return settled;
}

/** The page editor (PageEdit.jsp) for `pages/new` and `pages/:id`. */
export function PageEditor() {
  const t = useT();
  const handle = useParams()['handle'] ?? '';
  const id = useParams()['id'];
  const pageQuery = usePage(handle, id);
  const [messages, setMessages] = useState<string[]>([]);
  const [errors, setErrors] = useState<string[]>([]);
  // Once something was saved the form is rebuilt from the server's copy (the key below changes): the writer is still
  // typing, so the cursor goes back to the text, not to the title the form starts in.
  const [afterSave, setAfterSave] = useState(false);
  const [partsRefusal, setPartsRefusal] = useState<ApiError | undefined>(undefined);
  const queries = useQueryClient();
  const missing = pageQuery.error instanceof ApiError && pageQuery.error.status === 404;
  // The copy the form was seeded from: read once, then only a save, Load theirs or a restore replaces it. A later read
  // of the page (another tab's edit, a reconnect) must neither rebuild the form under the author nor move the
  // hash their save is guarded by; a stale hash is what the conflict panel is for.
  const pageKey = id ?? 'new';
  const [held, setHeld] = useState<{ key: string; page: PageView | undefined; generation: number } | null>(null);
  if (pageQuery.data !== undefined && held?.key !== pageKey) {
    setHeld({ key: pageKey, page: pageQuery.data, generation: 0 });
  }
  const page = held?.key === pageKey ? held.page : undefined;
  const subtitle = isSiteSpace(handle) ? t('weblogPagesForm.subtitle.site') : t('weblogPagesForm.subtitle', markupArg(handle));

  const onSaved = ({ page: saved, messages: said, errors: failed, partsRefusal: refused, reseed = true }: Saved) => {
    setPartsRefusal(refused);
    setHeld((was) => ({ key: pageKey, page: saved, generation: (was?.generation ?? 0) + (reseed ? 1 : 0) }));
    queries.setQueryData(['page', handle, saved.id], saved);
    void invalidatePages(queries, handle);
    // A save that changed the text left a revision: the panel lists it without a reload.
    void invalidatePageRevisions(queries, handle, saved.id ?? '');
    setMessages(said);
    setErrors(failed);
    setAfterSave(true);
  };

  return (
    <>
      <PageTitle>{id === undefined ? t('pageEdit.title.new') : t('pageEdit.title')}</PageTitle>
      <p className="subtitle"><Markup text={subtitle} /></p>
      <ProblemBanner messages={messages} errors={missing ? [t('pageEdit.notFound'), ...errors] : errors}
                     {...(missing ? {} : { error: pageQuery.error, onRetry: retryOf(pageQuery) })} />
      {id !== undefined && page === undefined ? <PendingLine query={pageQuery} /> : null}
      {id === undefined || page !== undefined ? (
        <PageForm key={`${pageKey}:${held?.generation ?? 0}`}
                  handle={handle} page={page} onSaved={onSaved} afterSave={afterSave} partsRefusal={partsRefusal} />
      ) : null}
    </>
  );
}

function PageForm({ handle, page, onSaved, afterSave, partsRefusal }: {
  handle: string; page: PageView | undefined; onSaved: (saved: Saved) => void; afterSave: boolean; partsRefusal: ApiError | undefined;
}) {
  const t = useT();
  const api = useApi();
  const navigate = useNavigate();
  const siteSpace = isSiteSpace(handle);
  const hasMenu = useHasMenu(handle);
  // The API never serves the site space as a weblog; its pages live at the site root.
  const weblog = useWeblog(siteSpace ? undefined : handle).data;
  const siteUrl = useMeta().data?.siteUrl;
  const livePages = usePages(handle).data ?? [];
  // A subpage in the trash comes back under this page when restored, so it counts against moving this page
  // under another (the server's parent.tooDeep stays the backstop), though it does not stay published.
  const trashedPages = usePages(handle, 'TRASHED').data ?? [];
  // Where readers reach the blog (its own domain when it has one): the slug's prefix.
  const base = siteSpace ? (siteUrl === undefined ? undefined : `${siteUrl}/`) : weblog?.absoluteUrl;

  const [form, setForm] = useState<FormState>(() => formOf(page));
  const [seoOpen, setSeoOpen] = useState(false);
  const [chooser, setChooser] = useState<null | 'insert' | 'ogImage'>(null);
  const editor = useRef<EditorHandle>(null);
  useEffect(() => {
    if (afterSave) {
      editor.current?.focus();
    }
  }, [afterSave]);
  const { contextPath } = useBoot();
  const [confirmingTrash, setConfirmingTrash] = useState(false);
  const { copy: copyUrl, copied, note: copyNote } = useCopy();
  const snapshot = JSON.stringify(form);
  const latestForm = useLatest(form);
  const sentForm = useRef(form);
  const saveState: SaveState = !dirty0(snapshot, page) ? (page === undefined ? 'notSaved' : 'saved') : 'unsaved';
  const dirty = snapshot !== JSON.stringify(formOf(page));
  const session = useEditorSession(`${handle}:pageEdit:${page?.id ?? 'new'}`, snapshot, dirty);
  const { keeper, leave } = session;
  const set = <K extends keyof FormState>(key: K, value: FormState[K]) => { setForm((f) => ({ ...f, [key]: value })); };

  const [strandSearch, setStrandSearch] = useState('');
  const searched = useDebounced(strandSearch, 250);
  const candidatesQuery = useStrandCandidates(handle, form.strand && !siteSpace, searched);
  // The posts chosen so far, kept by title: a later search replaces the choices on offer.
  const [chosen, setChosen] = useState<ReadonlyMap<string, PartInfo>>(new Map());
  const changeParts = (parts: string[]) => {
    const offered = new Map((candidatesQuery.data?.items ?? []).map((e): [string, PartInfo] =>
      [e.id ?? '', { id: e.id ?? '', title: e.title ?? '', status: e.status ?? 'DRAFT' }]));
    setChosen((previous) => new Map([...previous, ...parts.flatMap((id): [string, PartInfo][] => {
      const found = offered.get(id);
      return found === undefined ? [] : [[id, found]];
    })]));
    set('parts', parts);
  };
  const info = useMemo(() => {
    const map = new Map<string, PartInfo>(chosen);
    for (const p of page?.parts ?? []) {
      map.set(p.id ?? '', { id: p.id ?? '', title: p.title ?? '', status: p.status ?? 'DRAFT' });
    }
    for (const e of candidatesQuery.data?.items ?? []) {
      if (!map.has(e.id ?? '')) {
        map.set(e.id ?? '', { id: e.id ?? '', title: e.title ?? '', status: e.status ?? 'DRAFT' });
      }
    }
    return map;
  }, [page, chosen, candidatesQuery.data]);
  const candidates = (candidatesQuery.data?.items ?? [])
    .filter((e) => e.strand === undefined || e.strand === '')
    .map((e) => info.get(e.id ?? ''))
    .filter((c): c is PartInfo => c !== undefined && c.status !== 'TRASHED');

  const save = useMutation({
    mutationFn: async (overwriteHash?: string): Promise<Saved> => {
      const storedStrand = page?.strand === true;
      const storedParts = (page?.parts ?? []).map((p) => p.id ?? '');
      const partsChanged = storedParts.join(',') !== form.parts.join(',');
      const wantsStrand = form.strand && !siteSpace;
      // The one parts write that must come first: emptying a strand that is being unticked. The API refuses
      // `strand: false` while parts remain (strand.hasParts). Every other parts write follows the page save,
      // so a refused page save leaves the parts as they were.
      if (page?.id !== undefined && storedStrand && partsChanged && !wantsStrand && form.parts.length === 0) {
        await call(api.PUT('/v1/weblogs/{handle}/pages/{id}/parts', {
          params: { path: { handle, id: page.id } }, body: { entries: [] }
        }));
      }
      // An overwrite diffs against the stored page as it is now, so a field the author emptied is cleared even if it was gained elsewhere.
      const stored = overwriteHash !== undefined && page?.id !== undefined
        ? await call(api.GET('/v1/weblogs/{handle}/pages/{id}', { params: { path: { handle, id: page.id } } }))
        : page;
      const body = writeOf(form, stored, siteSpace);
      if (overwriteHash !== undefined) {
        body.expectedContentHash = overwriteHash;
      }
      const saved = page?.id === undefined
        ? await call(api.POST('/v1/weblogs/{handle}/pages', { params: { path: { handle } }, body }))
        : await call(api.PATCH('/v1/weblogs/{handle}/pages/{id}', { params: { path: { handle, id: page.id } }, body }));
      const newParts = wantsStrand && !storedStrand && form.parts.length > 0;
      const reordered = wantsStrand && storedStrand && partsChanged;
      if (newParts || reordered) {
        try {
          return { page: await call(api.PUT('/v1/weblogs/{handle}/pages/{id}/parts', {
            params: { path: { handle, id: saved.id ?? '' } }, body: { entries: form.parts }
          })), messages: [t('pageEdit.saved')], errors: [] };
        } catch (error) {
          return {
            page: saved, messages: [], errors: error instanceof ApiError ? error.messages : [String(error)],
            ...(error instanceof ApiError ? { partsRefusal: error } : {})
          };
        }
      }
      return { page: saved, messages: [t('pageEdit.saved')], errors: [] };
    },
    onSuccess: (result) => {
      // Every field takes the server's copy except those typed since the send: that text is unsaved, and stays with its local draft.
      const fresh = formOf(result.page);
      const live = latestForm.current;
      const sent = sentForm.current;
      const merged = Object.fromEntries(Object.keys(fresh).map((key) => {
        const k = key as keyof FormState;
        return [k, JSON.stringify(live[k]) === JSON.stringify(sent[k]) ? fresh[k] : live[k]];
      })) as unknown as FormState;
      const reseed = JSON.stringify(merged) === JSON.stringify(fresh);
      if (!reseed) {
        setForm(merged);
      } else {
        keeper.clear();
      }
      if (page?.id === undefined) {
        leave.allowNext();
        void navigate(`../${result.page.id ?? ''}`, { replace: true, relative: 'path' });
      }
      onSaved({ ...result, reseed });
    }
  });
  // A page without a title is refused here, before it is sent.
  const [unready, setUnready] = useState<ApiError | null>(null);
  const saveError = useMemo(() => unready ?? inFormWords(save.error, t,
    { title: t('weblogEdit.title'), slug: t('weblogPagesForm.slug') }, {
      'slug.reserved': t('pageEdit.error.slugReserved'), 'slug.hasSlash': t('pageEdit.error.slugInvalid'),
      'slug.invalidCharacter': t('pageEdit.error.slugCharacters'), 'slug.heldByTrashedPage': t('pageEdit.error.slugInTrash'),
      'slug.inUse': t('pageEdit.error.slugTaken')
    }), [unready, save.error, t]);
  const fields = useFieldErrors(saveError ?? partsRefusal, (field) => CONTROL_IDS[field] ?? field);
  const field = (name: string, baseClass = '') => fields.props(name, baseClass);
  const liveChildren = page?.id === undefined ? 0 : childCount(livePages, page.id);
  const hasChildren = page?.id !== undefined && liveChildren + childCount(trashedPages, page.id) > 0;
  const parents = validParents(livePages, page);
  // Where the page will be served: the blog's root, its parent's path, then the slug field.
  const parentPath = livePages.find((p) => p.id === form.parent)?.path;
  const address = form.slug.trim() === '' ? undefined
    : `${base ?? '/'}${parentPath === undefined || hasChildren ? '' : `${parentPath}/`}${form.slug.trim()}`;

  const trash = useMutation({
    mutationFn: () => call(api.DELETE('/v1/weblogs/{handle}/pages/{id}', { params: { path: { handle, id: page?.id ?? '' } } })),
    onSuccess: () => {
      keeper.clear();
      leave.allowNext();
      void navigate('..', { relative: 'path', state: { message: t('pages.trash.moved', page?.slug ?? '') } });
    },
    onSettled: () => { setConfirmingTrash(false); }
  });

  // One save at a time: Ctrl+S pressed again before the answer (a new page would be created twice) is ignored.
  const saving = useRef(false);
  const saveOnce = (overwriteHash?: string) => {
    if (!saving.current) {
      const missing = requiredProblem(t, [['title', t('weblogEdit.title'), form.title]]);
      setUnready(missing);
      if (missing !== null) {
        return;
      }
      saving.current = true;
      sentForm.current = form;
      save.mutate(overwriteHash, { onSettled: () => { saving.current = false; } });
    }
  };
  const submit = (event: FormEvent) => {
    event.preventDefault();
    saveOnce();
  };
  const [loadingTheirs, setLoadingTheirs] = useState(false);
  const [loadFailure, setLoadFailure] = useState<unknown>(null);
  const fetchTheirs = () => call(api.GET('/v1/weblogs/{handle}/pages/{id}', { params: { path: { handle, id: page?.id ?? '' } } }));
  const compareTheirs = async () => ({ theirs: (await fetchTheirs()).text ?? '', mine: form.text });
  const loadTheirs = async () => {
    setLoadingTheirs(true);
    try {
      const theirs = await fetchTheirs();
      keeper.clear();
      setLoadFailure(null);
      onSaved({ page: theirs, messages: [t('conflict.loaded')], errors: [] });
    } catch (failure) {
      setLoadFailure(failure);
    } finally {
      setLoadingTheirs(false);
    }
  };
  const published = page?.id !== undefined && page.status === 'PUBLISHED';
  // The server says where the page is served: a blog's front page is the blog root, the front door the site root.
  const publicUrl = published ? page.absoluteUrl : undefined;
  // Any saved page, draft or published, previews whole from its saved text (PreviewServlet ?previewPage).
  const fullPreviewUrl = page?.id === undefined ? undefined
    : `${contextPath}/pressroom-ui/authoring/preview/${encodeURIComponent(handle)}/?previewPage=${encodeURIComponent(page.id)}`;
  const copy = () => {
    if (publicUrl !== undefined) {
      copyUrl(publicUrl);
    }
  };

  return (
    <>
      <ProblemBanner error={loadFailure} />
      <EditorConflict error={save.error} bannerError={saveError ?? trash.error} saysBeside={saysBeside} code="page.changed"
                      busy={save.isPending || loadingTheirs} onLoadTheirs={() => { void loadTheirs(); }}
                      compare={compareTheirs} onOverwrite={(hash) => { saveOnce(hash); }} />
      <EditorShell formId="pageEditForm" formProps={{ noValidate: true }} session={session} onSubmit={submit}
        onRestoreDraft={(text) => {
          const restored = parseSnapshot(text);
          if (restored !== null) {
            setForm(restored);
          }
        }}
        main={<>
          <textarea {...field('title', 'editor-title')} {...fields.describedBy('title')} name="bean.title" rows={1} maxLength={255} autoFocus={!afterSave}
                    placeholder={t('weblogEdit.title')} aria-label={t('weblogEdit.title')} value={form.title}
                    onChange={(e) => { set('title', e.target.value); }} />
          <FieldFeedback id="page_bean_title" message={fields.message('title')} />
          <p className="editor-permalink" role="status" aria-live="polite">
            <span className="editor-slug-prefix">{base ?? ''}</span>
            <input type="text" {...field('slug', 'editor-slug')} {...fields.describedBy('slug')} name="bean.slug" value={form.slug} maxLength={255}
                   aria-label={t('weblogPagesForm.slug')} onChange={(e) => { set('slug', e.target.value); }} />
            {published && publicUrl !== undefined ? (
              <>
                {' · '}
                <button className={`clipbutton editor-permalink-copy${copied() ? ' copied' : ''}`} type="button"
                        aria-label={t('generic.copyToClipboard')} onClick={copy}>
                  {t('weblogEdit.copyPermalink')}
                </button>
                {copyNote}
              </>
            ) : null}
          </p>
          <FieldFeedback id="page_bean_slug" message={fields.message('slug')} />
          {page?.frontDoor === true && page.absoluteUrl !== undefined ? (
            <p className="form-text editor-permalink-note">{t('pageEdit.frontDoorNote', page.absoluteUrl)}</p>
          ) : null}
          <EditorSurface editorRef={editor} handle={handle} entryId={page?.id} kind="page" title={form.title} contextPath={contextPath}
                         text={form.text} onTextChange={(text) => { set('text', text); }} saveState={saveState}
                         primaryActionKey="generic.save" saveActionKey="generic.save"
                         onSave={() => { saveOnce(); }} onPublish={() => { saveOnce(); }}
                         onChooseMedia={() => { setChooser('insert'); }} />
        </>}
        rail={<>
          <div className="editor-box">
            <p className="rail-group-label">{t('weblogEdit.publishGroup')}</p>
            <label className="editor-field-label" htmlFor="page_bean_status">{t('weblogEdit.status')}</label>
            <select {...field('status', 'form-select')} name="bean.status" value={form.status}
                    onChange={(e) => { set('status', e.target.value === 'PUBLISHED' ? 'PUBLISHED' : 'DRAFT'); }}>
              <option value="DRAFT">{t('weblogEdit.draft')}</option>
              <option value="PUBLISHED">{t('weblogEdit.published')}</option>
            </select>
            <div className="editor-btnrow">
              <button type="submit" id="pageSaveButton" className="btn btn-primary" disabled={save.isPending}>
                {t('generic.save')}
              </button>
            </div>
            {fullPreviewUrl === undefined ? null : (
              <a id="pageFullPreview" className="editor-preview-link" target="pressroom-preview" href={fullPreviewUrl}>
                {t('weblogEdit.fullPreviewMode')}
              </a>
            )}
            {publicUrl === undefined ? null : (
              <a id="pageViewLink" className="editor-preview-link" target="_blank" rel="noopener" href={publicUrl}>{t('pageEdit.viewPage')}</a>
            )}
          </div>

          <div className="editor-box">
            <p className="rail-group-label">{t('pageEdit.navigationGroup')}</p>
            <label className="editor-field-label" htmlFor="page_bean_parent">{t('pageEdit.parent')}</label>
            <select {...field('parent', 'form-select')} name="bean.parent" value={form.parent}
                    disabled={hasChildren} {...fields.describedBy('parent')}
                    onChange={(e) => { set('parent', e.target.value); }}>
              <option value="">{t('pageEdit.parent.none')}</option>
              {form.parent === '' || parents.some((p) => p.id === form.parent) ? null : (
                <option value={form.parent}>{t('pageEdit.parent.trashed')}</option>
              )}
              {parents.map((p) => (
                <option key={p.id} value={p.id}>
                  {p.status === 'PUBLISHED' ? p.title : t('pageEdit.parent.draft', p.title ?? '')}
                </option>
              ))}
            </select>
            <FieldFeedback id="page_bean_parent" message={fields.message('parent')} />
            {hasChildren ? <div className="form-text">{t('pageEdit.parent.hasChildren')}</div> : null}
            {address === undefined ? null : (
              <div id="page_parent_address" className="form-text">{t('pageEdit.parent.address', address)}</div>
            )}
            {hasMenu ? (
              <p id="pageNavMenuLine" className="form-text">
                {t('pageEdit.nav.menuDecides')}{' '}
                <Link to={`/weblogs/${handle}/menu`}>{t('pageEdit.nav.menuLink')}</Link>
              </p>
            ) : (
              <div className="form-check editor-quiet-check">
                <label className="form-check-label">
                  <input type="checkbox" className="form-check-input" name="bean.showInNav" checked={form.showInNav}
                         onChange={(e) => { set('showInNav', e.target.checked); }} />
                  {' '}{t('weblogPagesForm.showInNav')}
                </label>
              </div>
            )}
          </div>

          {siteSpace ? null : (
            <div className="editor-box">
              <p className="rail-group-label">{t('pageEdit.parts')}</p>
              <div className="form-check editor-quiet-check">
                <label className="form-check-label">
                  <input type="checkbox" {...field('strand', 'form-check-input')} name="bean.strand" checked={form.strand}
                         onChange={(e) => { set('strand', e.target.checked); }} />
                  {' '}{t('pageEdit.strand')}
                </label>
              </div>
              <div className="form-text">{t('pageEdit.strand.help')}</div>
              {form.strand ? (
                <StrandParts parts={form.parts} info={info} candidates={candidates}
                             search={strandSearch} onSearch={setStrandSearch}
                             invalid={fields.invalid('entries')} onChange={changeParts} />
              ) : null}
            </div>
          )}

          <div className="editor-box">
            <button type="button" className={`editor-drawer${seoOpen ? '' : ' collapsed'}`} aria-expanded={seoOpen}
                    aria-controls="collapseSeo" onClick={() => { setSeoOpen((o) => !o); }}>
              {t('weblogEdit.seoSettings')}
            </button>
            <div id="collapseSeo" className={`collapse${seoOpen ? ' show' : ''}`}>
              <div className="editor-drawer-body">
                <div className="row mb-3">
                  <label className="col-sm-3 col-form-label" htmlFor="seo_metaTitle">{t('weblogEdit.metaTitle')}</label>
                  <div className="col-sm-9">
                    <input type="text" {...field('metaTitle', 'form-control')} name="bean.metaTitle" maxLength={255}
                           value={form.metaTitle} onChange={(e) => { set('metaTitle', e.target.value); }} />
                  </div>
                </div>
                <div className="row mb-3">
                  <label className="col-sm-3 col-form-label" htmlFor="seo_metaDescription">{t('weblogEdit.metaDescription')}</label>
                  <div className="col-sm-9">
                    <input type="text" {...field('searchDescription', 'form-control')} name="bean.searchDescription"
                           maxLength={255} value={form.searchDescription}
                           onChange={(e) => { set('searchDescription', e.target.value); }} />
                  </div>
                </div>
                <div className="row mb-3" role="group" aria-labelledby="seo_ogImage_label">
                  <span className="col-sm-3 col-form-label" id="seo_ogImage_label">{t('weblogEdit.ogImage')}</span>
                  <div className="col-sm-9">
                    {form.ogImageId === '' ? null : (
                      <div className="mb-2">
                        <OgImagePreview handle={handle} imageId={form.ogImageId} />
                      </div>
                    )}
                    <button type="button" className="btn btn-secondary btn-sm" id="seo_ogImage_choose"
                            onClick={() => { setChooser('ogImage'); }}>
                      {t('weblogEdit.chooseImage')}
                    </button>
                    {form.ogImageId === '' ? null : (
                      <button type="button" {...field('ogImageId', 'btn btn-outline-danger btn-sm')}
                              onClick={() => { set('ogImageId', ''); }}>
                        {t('weblogEdit.clearImage')}
                      </button>
                    )}
                  </div>
                </div>
                <div className="row mb-3">
                  <label className="col-sm-3 col-form-label" htmlFor="seo_canonicalUrl">{t('weblogEdit.canonicalUrl')}</label>
                  <div className="col-sm-9">
                    <input type="text" {...field('canonicalUrl', 'form-control')} name="bean.canonicalUrl" maxLength={255}
                           value={form.canonicalUrl} onChange={(e) => { set('canonicalUrl', e.target.value); }} />
                  </div>
                </div>
                <div className="row mb-3">
                  <div className="offset-sm-3 col-sm-9">
                    <div className="form-check">
                      <label className="form-check-label">
                        <input type="checkbox" {...field('noindex', 'form-check-input')} name="bean.noindex"
                               checked={form.noindex} onChange={(e) => { set('noindex', e.target.checked); }} />
                        {' '}{t('weblogEdit.noindex')}
                      </label>
                    </div>
                  </div>
                </div>
              </div>
            </div>
          </div>

          {page?.id === undefined ? null : (
            <button type="button" id="deletePageButton" className="delete-link"
                    aria-label={`${t('pages.trash.move')}: ${page.title ?? ''}`}
                    onClick={() => { setConfirmingTrash(true); }}>
              {t('pages.trash.move')}
            </button>
          )}
        </>}
        below={page?.id === undefined ? null : (
          <RevisionsPanel handle={handle} page={page} dirty={dirty}
                          onRestored={(restored) => { onSaved({ page: restored, messages: [t('pageEdit.revisionRestored')], errors: [] }); }} />
        )}
        dialogs={<>
          {confirmingTrash && page !== undefined ? (
            <ConfirmDialog title={`${t('pages.trash.move')}: ${page.title ?? ''}`} confirmLabel={t('pages.trash.move')}
                           pending={trash.isPending} onConfirm={() => { trash.mutate(); }} onCancel={() => { setConfirmingTrash(false); }}>
              {(page.parts?.length ?? 0) > 0 ? <p>{t('pages.deleteStrandConfirm', page.parts?.length ?? 0)}</p> : null}
              {liveChildren > 0 ? <p>{t('pages.deleteChildrenConfirm', liveChildren)}</p> : null}
            </ConfirmDialog>
          ) : null}
          {chooser === null ? null : (
            <MediaChooser handle={handle} imagesOnly={chooser === 'ogImage'} hideCaptions
                          onSelect={(media) => {
                            const target = chooser;
                            setChooser(null);
                            if (target === 'ogImage') {
                              set('ogImageId', media.id);
                            } else {
                              insertChosenMedia(editor.current, media);
                            }
                          }}
                          onCancel={() => { setChooser(null); editor.current?.replaceOnInsert(null); }} />
          )}
        </>} />
    </>
  );
}

/** The share image, from its media view's own address. */
function OgImagePreview({ handle, imageId }: { handle: string; imageId: string }) {
  const api = useApi();
  const media = useQuery({
    queryKey: ['media', handle, imageId],
    queryFn: () => call(api.GET('/v1/weblogs/{handle}/media/{id}', { params: { path: { handle, id: imageId } } }))
  });
  return media.data?.url === undefined ? null
    : <img id="seo_ogImage_preview" src={media.data.url} alt="" style={{ maxHeight: '120px' }} />;
}

/** The PageWrite for a save: emptied optional fields are cleared on an update, left out on a create. */
export function writeOf(form: FormState, page: PageView | undefined, siteSpace: boolean): PageWrite {
  const body: PageWrite = {
    title: form.title,
    text: form.text,
    status: form.status,
    showInNav: form.showInNav,
    noindex: form.noindex,
    ...(form.slug.trim() === '' ? {} : { slug: form.slug.trim() }),
    ...(siteSpace ? {} : { strand: form.strand }),
    ...(page?.contentHash === undefined ? {} : { expectedContentHash: page.contentHash })
  };
  // The parent travels only when it changed: an id to set it, clear to make the page top level.
  const clear: string[] = [];
  if (form.parent !== (page?.parent ?? '')) {
    if (form.parent === '') {
      clear.push('parent');
    } else {
      body.parent = form.parent;
    }
  }
  for (const name of OPTIONAL) {
    if (form[name].trim() !== '') {
      body[name] = form[name].trim();
    } else if (page?.id !== undefined && (page[name] ?? '') !== '') {
      clear.push(name);
    }
  }
  return clear.length === 0 ? body : { ...body, clear };
}
