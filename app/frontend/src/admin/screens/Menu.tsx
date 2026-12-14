import { useQueryClient } from '@tanstack/react-query';
import { useId, useMemo, useState } from 'react';
import { useParams } from 'react-router';
import { call } from '../api/client';
import { useMenu, type MenuItem } from '../api/menu';
import { usePages } from '../api/pages';
import { useCategories } from '../api/listQueries';
import { ApiError } from '../api/problem';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { ConflictPanel, conflictVersion } from '../components/ConflictPanel';
import { EmptyState } from '../components/EmptyState';
import { Markup, markupArg } from '../components/Markup';
import { ProblemBanner } from '../components/ProblemBanner';
import { useApi } from '../context';
import { PageTitle } from '../frame/PageTitle';
import { useT, type Translate } from '../i18n/messages';
import { moveItem } from '../lib/reorder';
import { useLeavePrompt } from '../lib/useLeavePrompt';
import { childCount, MENU_CHILDREN_HINT_ABOVE } from './pages/pageTree';
import { PendingLine, retryOf } from '../components/QueryBoundary';

/*
 * Message keys built at run time, listed whole for MessageKeyTest:
 * weblogMenu.kind.PAGE, weblogMenu.kind.POSTS, weblogMenu.kind.CATEGORY,
 * weblogMenu.kind.URL
 */

/** The limits the API enforces (MenuRules); checking them here only saves a round trip. */
export const MAX_ITEMS = 50;
export const MAX_LABEL = 80;
const MAX_URL = 2048;

const KINDS: readonly MenuItem['kind'][] = ['PAGE', 'POSTS', 'CATEGORY', 'URL'];

/** One row as the controls hold it (text), with a local key that survives a reorder. */
interface Row {
  key: number;
  kind: MenuItem['kind'];
  label: string;
  page: string;
  category: string;
  url: string;
  /** A PAGE row: show the page's subpages as a dropdown (omitted by the API means off). */
  children: boolean;
}

type Field = 'kind' | 'label' | 'page' | 'category' | 'url' | 'children';
type RowErrors = Partial<Record<Field, string>>;

let nextKey = 0;
const blank = (): Row => ({ key: nextKey++, kind: 'PAGE', label: '', page: '', category: '', url: '', children: true });

const toRow = (item: MenuItem): Row => ({
  key: nextKey++, kind: item.kind, label: item.label ?? '', page: item.page ?? '', category: item.category ?? '',
  url: item.url ?? '', children: item.children === true
});

/**
 * The API's item for a row: only the field its kind uses, and no empty label. `parents`, once the
 * pages are known, holds the pages that have subpages: the flag is meaningless on any other.
 */
export function toItem(row: Row, parents?: ReadonlySet<string>): MenuItem {
  const label = row.label.trim();
  return {
    kind: row.kind,
    ...(label === '' ? {} : { label }),
    ...(row.kind === 'PAGE' ? { page: row.page, ...(row.children && (parents === undefined || parents.has(row.page)) ? { children: true } : {}) } : {}),
    ...(row.kind === 'CATEGORY' ? { category: row.category } : {}),
    ...(row.kind === 'URL' ? { url: row.url.trim() } : {})
  };
}

/** Absolute http, https or mailto, as the API insists; anything else is refused before it is sent. */
function allowedAddress(value: string): boolean {
  try {
    const url = new URL(value);
    return url.protocol === 'http:' || url.protocol === 'https:' || url.protocol === 'mailto:';
  } catch {
    return false;
  }
}

/** The per-row refusals the API would give, found without asking it. */
export function checkRow(t: Translate, row: Row): RowErrors {
  const errors: RowErrors = {};
  if (row.label.trim().length > MAX_LABEL) {
    errors.label = t('weblogMenu.error.labelTooLong', MAX_LABEL);
  } else if (row.kind === 'URL' && row.label.trim() === '') {
    errors.label = t('weblogMenu.error.labelRequired');
  }
  if (row.kind === 'PAGE' && row.page === '') {
    errors.page = t('weblogMenu.error.targetRequired');
  }
  if (row.kind === 'CATEGORY' && row.category === '') {
    errors.category = t('weblogMenu.error.targetRequired');
  }
  if (row.kind === 'URL') {
    const url = row.url.trim();
    if (url === '') {
      errors.url = t('weblogMenu.error.urlRequired');
    } else if (url.length > MAX_URL || !allowedAddress(url)) {
      errors.url = t('weblogMenu.error.urlScheme');
    }
  }
  return errors;
}

const FIELD_OF = /^items\[(\d+)]\.(label|kind|page|category|url|children)$/;

/** Splits a refused PUT into the messages that belong to a row and those that do not. */
function sortProblem(error: ApiError, count: number): { byRow: Map<number, RowErrors>; rest: string[] } {
  const byRow = new Map<number, RowErrors>();
  const rest: string[] = [];
  for (const e of error.fieldErrors) {
    const match = FIELD_OF.exec(e.field ?? '');
    const index = match === null ? -1 : Number(match[1]);
    if (match !== null && index < count) {
      const errors = byRow.get(index) ?? {};
      errors[match[2] as Field] ??= e.message;
      byRow.set(index, errors);
    } else if (e.message !== '') {
      rest.push(e.message);
    }
  }
  // The problem's own detail ("Some fields are invalid") adds nothing once the rows say what is wrong.
  return { byRow, rest: byRow.size > 0 || error.detail === '' ? rest : [error.detail, ...rest] };
}

/** The blog's menu: add, edit, reorder and remove its items, then save the whole list. */
export function Menu() {
  const t = useT();
  const api = useApi();
  const queries = useQueryClient();
  const handle = useParams()['handle'] ?? '';
  const menu = useMenu(handle);
  const pagesQuery = usePages(handle);
  const categoriesQuery = useCategories(handle);

  const saved = useMemo(() => (menu.data?.items ?? []).map(toRow), [menu.data]);
  const [draft, setDraft] = useState<Row[] | null>(null);
  const [dragging, setDragging] = useState<number | null>(null);
  const [removing, setRemoving] = useState<number | null>(null);
  const [rowErrors, setRowErrors] = useState<Map<number, RowErrors>>(new Map());
  const [errors, setErrors] = useState<string[]>([]);
  const [messages, setMessages] = useState<string[]>([]);
  const [saving, setSaving] = useState(false);
  // The version the draft was started from, kept while the draft lives: a background refresh of the menu must not
  // move it, or the save would overwrite the change it was meant to catch.
  const [base, setBase] = useState<string | undefined>(undefined);
  // The version now stored, after a save the server refused because the menu changed elsewhere.
  const [stale, setStale] = useState<string | null>(null);

  const current = draft ?? saved;
  const parents = useMemo(
    () => (pagesQuery.isSuccess ? new Set(pagesQuery.data.flatMap((p) => (p.parent === undefined ? [] : [p.parent]))) : undefined),
    [pagesQuery.isSuccess, pagesQuery.data]);
  const itemOf = (row: Row) => toItem(row, parents);
  const sig = (rows: readonly Row[]) => JSON.stringify(rows.map(itemOf));
  const dirty = draft !== null && sig(draft) !== sig(saved);

  const leave = useLeavePrompt(dirty);

  const edit = (rows: Row[]) => {
    if (draft === null) {
      setBase(menu.data?.version);
    }
    setDraft(rows);
    setMessages([]);
    setErrors([]);
    setRowErrors(new Map());
  };
  const change = (index: number, patch: Partial<Row>) => {
    edit(current.map((r, i) => (i === index ? { ...r, ...patch } : r)));
  };

  // `overwrite` is the stored version from a conflict: sending it makes this write the one that wins.
  const save = async (overwrite?: string) => {
    const found = new Map<number, RowErrors>();
    current.forEach((row, index) => {
      const refused = checkRow(t, row);
      if (Object.keys(refused).length > 0) {
        found.set(index, refused);
      }
    });
    setMessages([]);
    if (found.size > 0) {
      setRowErrors(found);
      setErrors([t('weblogMenu.problems')]);
      return;
    }
    setSaving(true);
    setStale(null);
    try {
      const expectedVersion = overwrite ?? base ?? menu.data?.version;
      const stored = await call(api.PUT('/v1/weblogs/{handle}/menu', {
        params: { path: { handle } },
        body: { items: current.map(itemOf), ...(expectedVersion === undefined ? {} : { expectedVersion }) }
      }));
      queries.setQueryData(['menu', handle], stored);
      setDraft(null);
      setBase(undefined);
      setRowErrors(new Map());
      setErrors([]);
      setMessages([t('weblogMenu.saved')]);
    } catch (error) {
      const newer = conflictVersion(error, 'menu.changed');
      if (newer !== undefined) {
        setRowErrors(new Map());
        setErrors([]);
        setStale(newer);
      } else if (error instanceof ApiError) {
        const sorted = sortProblem(error, current.length);
        setRowErrors(sorted.byRow);
        setErrors(sorted.byRow.size > 0 ? [t('weblogMenu.problems'), ...sorted.rest] : sorted.rest);
      } else {
        setErrors([error instanceof Error ? error.message : String(error)]);
      }
    } finally {
      setSaving(false);
    }
  };

  // Discards the draft and shows the menu as it is stored now.
  const loadTheirs = async () => {
    setSaving(true);
    try {
      const theirs = await call(api.GET('/v1/weblogs/{handle}/menu', { params: { path: { handle } } }));
      queries.setQueryData(['menu', handle], theirs);
      setDraft(null);
      setBase(undefined);
      setStale(null);
      setRowErrors(new Map());
      setErrors([]);
      setMessages([t('conflict.loaded')]);
    } catch (error) {
      setErrors([error instanceof Error ? error.message : String(error)]);
    } finally {
      setSaving(false);
    }
  };

  const pages = pagesQuery.data ?? [];
  const categories = categoriesQuery.data ?? [];
  const removingRow = removing === null ? undefined : current[removing];
  const ready = menu.isSuccess;

  return (
    <>
      <PageTitle>{t('weblogMenu.title')}</PageTitle>
      <p className="subtitle"><Markup text={t('weblogMenu.subtitle', markupArg(handle))} /></p>
      <ProblemBanner messages={messages} errors={errors} error={menu.error} onRetry={retryOf(menu)} />
      {stale === null ? null : (
        <ConflictPanel message={t('conflict.menu')} busy={saving}
                       onLoadTheirs={() => { void loadTheirs(); }}
                       onOverwrite={() => { void save(stale); }} />
      )}
      <div id="menu-screen">
        <PendingLine query={menu} />
        {ready ? (
          <div className="list-actions">
            <button type="button" className="btn btn-outline-secondary btn-sm" disabled={current.length >= MAX_ITEMS}
                    onClick={() => { edit([...current, blank()]); }}>
              {t('weblogMenu.add')}
            </button>
            <button type="button" id="menuSave" className="btn btn-primary btn-sm" hidden={!dirty || saving}
                    onClick={() => { void save(); }}>
              {t('weblogMenu.save')}
            </button>
          </div>
        ) : null}
        {ready && current.length === 0 ? (
          <EmptyState title={t('weblogMenu.empty.title')} body={t('weblogMenu.empty.body')} />
        ) : null}
        {current.length > 0 ? (
          <>
            <div className="menu-head" aria-hidden="true">
              <span>{t('weblogMenu.kind')}</span>
              <span>{t('weblogMenu.target')}</span>
              <span>{t('weblogMenu.label')}</span>
            </div>
            <ul className="menu-list">
              {current.map((row, index) => (
                <MenuRow key={row.key} row={row} index={index} last={index === current.length - 1}
                         dragging={dragging === index} pagesLoaded={pagesQuery.isSuccess}
                         errors={rowErrors.get(index) ?? {}}
                         pages={pages.map((p) => ({ id: p.id ?? '', title: p.title ?? '', published: p.status === 'PUBLISHED' }))}
                         subpages={childCount(pages, row.page)}
                         categories={categories.map((c) => ({ id: c.id ?? '', name: c.name ?? '' }))}
                         onChange={(patch) => { change(index, patch); }}
                         onMove={(to) => { edit(moveItem(current, index, to)); }}
                         onRemove={() => { setRemoving(index); }}
                         onDragStart={() => { setDragging(index); }}
                         onDragEnd={() => { setDragging(null); }}
                         onDrop={() => {
                           if (dragging !== null) {
                             edit(moveItem(current, dragging, index));
                           }
                           setDragging(null);
                         }} />
              ))}
            </ul>
          </>
        ) : null}
      </div>
      {leave.dialog}
      {removingRow === undefined ? null : (
        <ConfirmDialog
          title={t('weblogMenu.removeConfirm', itemName(t, removingRow))}
          confirmLabel={t('weblogMenu.remove')}
          onConfirm={() => {
            edit(current.filter((_, i) => i !== removing));
            setRemoving(null);
          }}
          onCancel={() => { setRemoving(null); }} />
      )}
    </>
  );
}

/** What a row is called in a question or a button: its label, else its kind. */
function itemName(t: Translate, row: Row): string {
  return row.label.trim() === '' ? t(`weblogMenu.kind.${row.kind}`) : row.label.trim();
}

interface RowProps {
  row: Row;
  index: number;
  last: boolean;
  /** This row is the one being dragged (styled `is-dragging`). */
  dragging: boolean;
  /** The page list has loaded, so a stored page missing from it is known to be in the trash. */
  pagesLoaded: boolean;
  errors: RowErrors;
  pages: { id: string; title: string; published: boolean }[];
  /** How many pages sit under the row's page. */
  subpages: number;
  categories: { id: string; name: string }[];
  onChange: (patch: Partial<Row>) => void;
  onMove: (to: number) => void;
  onRemove: () => void;
  onDragStart: () => void;
  onDragEnd: () => void;
  onDrop: () => void;
}

function MenuRow({
  row, index, last, dragging, pagesLoaded, errors, pages, subpages, categories, onChange, onMove, onRemove, onDragStart, onDragEnd,
  onDrop
}: RowProps) {
  const t = useT();
  const id = useId();
  const name = itemName(t, row);
  const control = (field: Field) => ({
    id: `${id}-${field}`,
    ...(errors[field] === undefined ? {} : { 'aria-invalid': true as const, 'aria-describedby': `${id}-error` })
  });
  const invalid = (field: Field, base: string) => (errors[field] === undefined ? base : `${base} is-invalid`);
  const messages = Object.values(errors);
  // A page in the trash is not in the live page list; the row still names it (it is skipped at render).
  const trashedPage = pagesLoaded && row.page !== '' && !pages.some((p) => p.id === row.page);
  // Only the grip is draggable: a draggable row would turn a press in its text fields into a drag,
  // losing the caret and text selection. The row is still where a drag lands.
  return (
    <li className={dragging ? 'menu-row is-dragging' : 'menu-row'} data-menu-index={index} role="group"
        aria-label={t('weblogMenu.item', index + 1)}
        onDragOver={(event) => { event.preventDefault(); }}
        onDrop={(event) => { event.preventDefault(); onDrop(); }}>
      <span className="bi bi-grip-vertical menu-handle" aria-hidden="true" draggable
            onDragStart={(event) => {
              const item = event.currentTarget.closest('li');
              if (item !== null) {
                event.dataTransfer?.setDragImage(item, 0, 0);
              }
              onDragStart();
            }}
            onDragEnd={onDragEnd} />
      <div className="menu-cell">
        <label htmlFor={`${id}-kind`} className="visually-hidden">{t('weblogMenu.kind')}</label>
        <select {...control('kind')} className="form-select form-select-sm menu-kind" value={row.kind}
                onChange={(event) => { onChange({ kind: event.target.value as Row['kind'] }); }}>
          {KINDS.map((kind) => <option key={kind} value={kind}>{t(`weblogMenu.kind.${kind}`)}</option>)}
        </select>
      </div>
      <div className="menu-cell">
        {row.kind === 'PAGE' ? (
          <>
            <label htmlFor={`${id}-page`} className="visually-hidden">{t('weblogMenu.page')}</label>
            <select {...control('page')} className={invalid('page', 'form-select form-select-sm menu-page')} value={row.page}
                    onChange={(event) => { onChange({ page: event.target.value }); }}>
              <option value="">{t('weblogMenu.choose')}</option>
              {trashedPage ? <option value={row.page}>{t('weblogMenu.pageTrashed')}</option> : null}
              {pages.filter((p) => p.published || p.id === row.page).map((p) => (
                <option key={p.id} value={p.id}>{p.published ? p.title : t('weblogMenu.unpublished', p.title)}</option>
              ))}
            </select>
          </>
        ) : null}
        {row.kind === 'PAGE' && subpages > 0 ? (
          <div className="form-check editor-quiet-check menu-children">
            <label className="form-check-label">
              <input type="checkbox" className="form-check-input menu-children-box" checked={row.children}
                     onChange={(event) => { onChange({ children: event.target.checked }); }} />
              {' '}{t('weblogMenu.children')}
            </label>
            {row.children && subpages > MENU_CHILDREN_HINT_ABOVE ? (
              <div className="form-text menu-children-hint">{t('pages.subpages.many', subpages)}</div>
            ) : null}
          </div>
        ) : null}
        {row.kind === 'CATEGORY' ? (
          <>
            <label htmlFor={`${id}-category`} className="visually-hidden">{t('weblogMenu.category')}</label>
            <select {...control('category')} className={invalid('category', 'form-select form-select-sm menu-category')}
                    value={row.category} onChange={(event) => { onChange({ category: event.target.value }); }}>
              <option value="">{t('weblogMenu.choose')}</option>
              {categories.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
            </select>
          </>
        ) : null}
        {row.kind === 'URL' ? (
          <>
            <label htmlFor={`${id}-url`} className="visually-hidden">{t('weblogMenu.url')}</label>
            <input {...control('url')} type="text" inputMode="url" autoComplete="off" spellCheck={false}
                   className={invalid('url', 'form-control form-control-sm menu-url')} value={row.url}
                   placeholder="https://" onChange={(event) => { onChange({ url: event.target.value }); }} />
          </>
        ) : null}
        {row.kind === 'POSTS' ? <span className="menu-target-note">{t('weblogMenu.postsNote')}</span> : null}
      </div>
      <div className="menu-cell">
        <label htmlFor={`${id}-label`} className="visually-hidden">{t('weblogMenu.label')}</label>
        <input {...control('label')} type="text" autoComplete="off"
               className={invalid('label', 'form-control form-control-sm menu-label')} value={row.label}
               placeholder={row.kind === 'URL' ? t('weblogMenu.label.required') : t('weblogMenu.label.optional')}
               onChange={(event) => { onChange({ label: event.target.value }); }} />
      </div>
      <div className="menu-actions">
        <button type="button" className="row-action menu-up" disabled={index === 0}
                aria-label={`${t('weblogMenu.moveUp')}: ${name}`} onClick={() => { onMove(index - 1); }}>
          <span className="bi bi-arrow-up" aria-hidden="true" title={t('weblogMenu.moveUp')} />
        </button>
        <button type="button" className="row-action menu-down" disabled={last}
                aria-label={`${t('weblogMenu.moveDown')}: ${name}`} onClick={() => { onMove(index + 1); }}>
          <span className="bi bi-arrow-down" aria-hidden="true" title={t('weblogMenu.moveDown')} />
        </button>
        <button type="button" className="row-action row-action-danger menu-remove"
                aria-label={`${t('weblogMenu.remove')}: ${name}`} onClick={onRemove}>
          <span className="bi bi-trash" aria-hidden="true" title={t('weblogMenu.remove')} />
        </button>
      </div>
      {messages.length === 0 ? null : (
        <div id={`${id}-error`} className="menu-row-error" role="alert">
          {messages.map((m) => <p key={m}>{m}</p>)}
        </div>
      )}
    </li>
  );
}
