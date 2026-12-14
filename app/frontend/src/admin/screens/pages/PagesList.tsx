import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useMemo, useState } from 'react';
import { Link, useParams } from 'react-router';
import { usePages, type PageView } from '../../api/pages';
import { call } from '../../api/client';
import { useWeblog } from '../../api/queries';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { EmptyState } from '../../components/EmptyState';
import { ProblemBanner } from '../../components/ProblemBanner';
import { StatusPill } from '../../components/StatusPill';
import { useApi } from '../../context';
import { PageTitle } from '../../frame/PageTitle';
import { useT } from '../../i18n/messages';
import { Markup, markupArg } from '../../components/Markup';
import { runBulk } from '../../lib/bulk';
import { isSiteSpace } from './urls';
import { useHasMenu } from './useHasMenu';
import {
  buildTree, childCount, MENU_CHILDREN_HINT_ABOVE, moveSibling, preorderRenumber, type TreeRow
} from './pageTree';
import { invalidatePages } from '../../api/invalidate';
import { PendingLine, retryOf } from '../../components/QueryBoundary';


interface Progress {
  done: number;
  total: number;
}

/** The pages list (Pages.jsp): reorder, move to the trash, and the way into the editor and the trash. */
export function PagesList() {
  const t = useT();
  const api = useApi();
  const queries = useQueryClient();
  const handle = useParams()['handle'] ?? '';
  const pagesQuery = usePages(handle);
  const trashQuery = usePages(handle, 'TRASHED');
  const hasMenu = useHasMenu(handle);
  const weblog = useWeblog(isSiteSpace(handle) ? undefined : handle).data;

  const pages = useMemo(() => pagesQuery.data ?? [], [pagesQuery.data]);
  // The tree as the author has rearranged it, until it is saved; null means the stored order.
  const [moved, setMoved] = useState<TreeRow[] | null>(null);
  const [dragging, setDragging] = useState<string | null>(null);
  const [over, setOver] = useState<string | null>(null);
  const [confirming, setConfirming] = useState<PageView | null>(null);
  const [messages, setMessages] = useState<string[]>([]);
  const [errors, setErrors] = useState<string[]>([]);
  const [progress, setProgress] = useState<Progress | null>(null);

  const stored = useMemo(() => buildTree(pages), [pages]);
  const rows = moved ?? stored;
  const dirty = moved !== null && moved.some((r, i) => r.page.id !== stored[i]?.page.id);
  const byId = new Map(pages.map((p) => [p.id ?? '', p]));
  const trashed = trashQuery.data?.length ?? 0;

  /** Move `from` to where `to` is, among siblings only; a drop onto another group changes nothing. */
  const move = (from: string, to: string) => {
    const next = moveSibling(rows, from, to);
    if (next !== null) {
      setMoved(next);
    }
  };
  /** The sibling a row steps over when it moves one place up or down; none at the ends of its group. */
  const sibling = (index: number, step: -1 | 1): string | undefined => {
    const row = rows[index];
    if (row === undefined) {
      return undefined;
    }
    if (row.depth === 1) {
      const next = rows[index + step];
      return next?.depth === 1 && next.page.parent === row.page.parent ? next.page.id : undefined;
    }
    // A top-level page steps over a whole block: its neighbour is the previous or next top-level row.
    const tops = rows.filter((r) => r.depth === 0);
    return tops[tops.indexOf(row) + step]?.page.id;
  };

  const saveOrder = async () => {
    setMessages([]);
    setErrors([]);
    // Only pages whose position changed need a call: the order is the pages' own navOrder, 0..n-1.
    const changed = preorderRenumber(rows);
    setProgress({ done: 0, total: changed.length });
    const failed = await runBulk(changed, async ({ id, navOrder }) => {
      await call(api.PATCH('/v1/weblogs/{handle}/pages/{id}', {
        params: { path: { handle, id } }, body: { navOrder }
      }));
    }, (done) => { setProgress({ done, total: changed.length }); });
    setProgress(null);
    await invalidatePages(queries, handle);
    if (failed.length === 0) {
      setMoved(null);
      setMessages([t('weblogPagesForm.orderSaved')]);
    } else {
      setErrors([
        t('weblogPagesForm.orderFailed', failed.length),
        ...failed.map(({ item, error }) => `/${byId.get(item.id)?.slug ?? ''}: ${error instanceof Error ? error.message : String(error)}`)
      ]);
    }
  };

  const trash = useMutation({
    mutationFn: async (page: PageView) => {
      await call(api.DELETE('/v1/weblogs/{handle}/pages/{id}', { params: { path: { handle, id: page.id ?? '' } } }));
      return page;
    },
    onSuccess: async (page) => {
      setConfirming(null);
      setMoved(null);
      setMessages([t('pages.trash.moved', page.slug ?? '')]);
      setErrors([]);
      await invalidatePages(queries, handle);
    },
    onError: () => { setConfirming(null); }
  });

  const addTo = 'new';
  const subtitle = isSiteSpace(handle) ? t('weblogPagesForm.subtitle.site') : t('weblogPagesForm.subtitle', markupArg(handle));
  const frontPage = weblog?.frontPage;

  return (
    <>
      <PageTitle>{t('weblogPagesForm.title')}</PageTitle>
      <p className="subtitle"><Markup text={subtitle} /></p>
      <ProblemBanner messages={messages} errors={errors}
                     error={pagesQuery.error ?? trash.error} onRetry={retryOf(pagesQuery)} />
      <div className="list-actions">
        {pages.length > 0 ? (
          <>
            <Link to={addTo} className="btn btn-primary btn-sm">{t('weblogPagesForm.add')}</Link>
            <button type="button" id="pagesOrderSave" className="btn btn-primary btn-sm" hidden={!dirty || progress !== null}
                    onClick={() => { void saveOrder(); }}>
              {t('weblogPagesForm.saveOrder')}
            </button>
          </>
        ) : null}
        {trashed > 0 ? (
          <Link to="trash" className="btn btn-outline-secondary btn-sm pages-trash-link">
            {t('pages.trash.link', trashed)}
          </Link>
        ) : null}
      </div>
      {progress === null ? null : (
        <p className="pagetip" role="status" aria-live="polite">
          {t('weblogPagesForm.orderSaving', progress.done, progress.total)}
        </p>
      )}

      <div id="pages-list-marker">
      <PendingLine query={pagesQuery} />
      {pages.length === 0 ? (
        pagesQuery.isSuccess ? (
          <EmptyState title={t('empty.pages.title')} body={t('empty.pages.body')}>
            <Link to={addTo} className="btn btn-primary">{t('weblogPagesForm.add')}</Link>
          </EmptyState>
        ) : null
      ) : (
        <div className="table-responsive">
          <table className="pressroomtable table table-striped" width="100%">
            <thead>
              <tr>
                <th scope="col" className="pressroomtable">{t('weblogPagesForm.slug')}</th>
                <th scope="col" className="pressroomtable">{t('weblogEdit.title')}</th>
                <th scope="col" className="pressroomtable" style={{ width: '10%' }}>{t('weblogEdit.status')}</th>
                {hasMenu ? null : (
                  <th scope="col" className="pressroomtable" style={{ width: '10%' }}>{t('weblogPagesForm.showInNav')}</th>
                )}
                <th scope="col" className="pressroomtable row-actions">
                  <span className="visually-hidden">{t('mainPage.actions')}</span>
                </th>
              </tr>
            </thead>
            <tbody id="pagesList">
              {rows.map(({ page: p, depth, mark }, index) => {
                const title = p.title ?? '';
                const id = p.id ?? '';
                const home = frontPage !== undefined && frontPage === p.id;
                const href = p.status === 'PUBLISHED' ? p.absoluteUrl : undefined;
                const edit = id;
                const up = sibling(index, -1);
                const down = sibling(index, 1);
                const kids = childCount(pages, id);
                const refused = over === id && dragging !== null && moveSibling(rows, dragging, id) === null;
                const className = ['page-row', depth === 1 ? 'page-child' : '', refused ? 'page-drop-refused' : '']
                  .filter((c) => c !== '').join(' ');
                return (
                  <tr key={p.id} className={className} draggable data-page-id={p.id} data-page-slug={p.slug}
                      data-page-depth={depth}
                      onDragStart={() => { setDragging(id); }}
                      onDragEnd={() => { setDragging(null); setOver(null); }}
                      onDragOver={(event) => {
                        setOver(id);
                        // Only a sibling is a place to drop: no preventDefault elsewhere, so the browser refuses it too.
                        if (dragging === null || moveSibling(rows, dragging, id) !== null) {
                          event.preventDefault();
                        }
                      }}
                      onDrop={(event) => {
                        event.preventDefault();
                        if (dragging !== null) {
                          move(dragging, id);
                        }
                        setDragging(null);
                        setOver(null);
                      }}>
                    <td className="data">
                      {href === undefined ? `/${p.path ?? p.slug ?? ''}` : (
                        <a href={href} target="_blank" rel="noopener">{`/${p.path ?? p.slug ?? ''}`}</a>
                      )}
                    </td>
                    <td>
                      <span className="page-title-cell">
                        <Link to={edit}>{title}</Link>
                        {home ? <> <span className="status-pill page-home-marker">{t('weblogPagesForm.homePage')}</span></> : null}
                        {mark === undefined ? null : (
                          <> <span className="page-tree-mark">
                            {t(mark === 'parentTrashed' ? 'pages.tree.parentTrashed' : 'pages.tree.parentDraft')}
                          </span></>
                        )}
                        {kids > MENU_CHILDREN_HINT_ABOVE ? (
                          <span className="form-text page-tree-hint">{t('pages.subpages.many', kids)}</span>
                        ) : null}
                      </span>
                    </td>
                    <td><StatusPill status={p.status ?? 'DRAFT'} /></td>
                    {hasMenu ? null : <td>{p.showInNav === true ? '✓' : ''}</td>}
                    <td className="row-actions">
                      <span className="bi bi-grip-vertical page-order-handle" aria-hidden="true" />
                      <button type="button" className="row-action page-order-up" disabled={up === undefined}
                              aria-label={`${t('weblogPagesForm.moveUp')}: ${title}`}
                              onClick={() => { if (up !== undefined) { move(id, up); } }}>
                        <span className="bi bi-arrow-up" aria-hidden="true" title={t('weblogPagesForm.moveUp')} />
                      </button>
                      <button type="button" className="row-action page-order-down" disabled={down === undefined}
                              aria-label={`${t('weblogPagesForm.moveDown')}: ${title}`}
                              onClick={() => { if (down !== undefined) { move(id, down); } }}>
                        <span className="bi bi-arrow-down" aria-hidden="true" title={t('weblogPagesForm.moveDown')} />
                      </button>
                      <Link to={edit} className="row-action" aria-label={`${t('generic.edit')}: ${title}`}>
                        <span className="bi bi-pencil-square" aria-hidden="true" title={t('generic.edit')} />
                      </Link>
                      <button type="button" className="row-action row-action-danger page-delete-btn" disabled={trash.isPending}
                              aria-label={`${t('pages.trash.move')}: ${title}`}
                              onClick={() => { setConfirming(p); }}>
                        <span className="bi bi-trash" aria-hidden="true" title={t('pages.trash.move')} />
                      </button>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
      </div>

      {confirming === null ? null : (
        <ConfirmDialog
          title={trashQuestion(t, confirming, frontPage === confirming.id, childCount(pages, confirming.id ?? ''))}
          confirmLabel={t('pages.trash.move')}
          pending={trash.isPending}
          onConfirm={() => { trash.mutate(confirming); }}
          onCancel={() => { setConfirming(null); }} />
      )}
    </>
  );
}

/** "Move this page to the trash: 'X'?" plus what it does to a strand's posts, the blog's root and its subpages. */
export function trashQuestion(t: ReturnType<typeof useT>, page: PageView, home: boolean, children = 0): string {
  const parts = page.parts?.length ?? 0;
  return [
    `${t('weblogPagesForm.removeConfirm')}: '${page.title ?? ''}'?`,
    parts > 0 ? t('pages.deleteStrandConfirm', parts) : '',
    home ? t('pages.deleteHomeConfirm') : '',
    children > 0 ? t('pages.deleteChildrenConfirm', children) : ''
  ].filter((s) => s !== '').join(' ');
}
