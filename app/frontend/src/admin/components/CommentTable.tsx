import type { ReactNode } from 'react';
import { Link } from 'react-router';
import type { CommentView } from '../api/listQueries';
import { useT } from '../i18n/messages';
import { DateTime } from './DateTime';

type Row = Pick<CommentView, 'id' | 'entryId' | 'entryTitle' | 'body' | 'created' | 'authorUserName' | 'authorDisplayName' | 'authorIsOwner'>;

export interface CommentSelection {
  selected: ReadonlySet<string>;
  /** Every row is selected (the header checkbox). */
  all: boolean;
  onToggle: (id: string, on: boolean) => void;
  onToggleAll: (on: boolean) => void;
}

/**
 * The table of the weblog's comment list and the moderation queue: writer, comment, entry, date and the
 * row's actions. A `selection` adds the checkbox column and `blog` a first column naming the blog; the
 * weblog's list also marks the owner's own comments and widens the entry column (`ownerMark`).
 */
export function CommentTable<T extends Row>({ comments, rowKey, entryHref, selection, blog, ownerMark = false, renderComment, renderActions }: {
  comments: readonly T[];
  rowKey: (c: T) => string;
  entryHref: (c: T) => string;
  selection?: CommentSelection;
  blog?: (c: T) => ReactNode;
  ownerMark?: boolean;
  /** The comment cell; the default is the body as written. */
  renderComment?: (c: T) => ReactNode;
  renderActions: (c: T) => ReactNode;
}) {
  const t = useT();
  return (
    <div className="table-responsive">
      <table className="pressroomtable table table-striped" width="100%">
        <thead>
          <tr>
            {selection === undefined ? null : (
              <th scope="col" className="pressroomtable" style={{ width: '3%' }}>
                <input type="checkbox" id="selectAllComments" className="form-check-input" title={t('weblogEntryQuery.selectAll')} aria-label={t('weblogEntryQuery.selectAll')}
                       checked={selection.all} onChange={(event) => { selection.onToggleAll(event.target.checked); }} />
              </th>
            )}
            {blog === undefined ? null : <th scope="col" className="pressroomtable">{t('commentQueue.column.blog')}</th>}
            <th scope="col" className="pressroomtable">{t('comments.column.writer')}</th>
            <th scope="col" className="pressroomtable">{t('comments.column.comment')}</th>
            <th scope="col" className="pressroomtable" {...(ownerMark ? { style: { width: '20%' } } : {})}>{t('comments.column.entry')}</th>
            <th scope="col" className="pressroomtable">{t('comments.column.date')}</th>
            <th scope="col" className="pressroomtable"><span className="visually-hidden">{t('mainPage.actions')}</span></th>
          </tr>
        </thead>
        <tbody>
          {comments.map((c) => (
            <tr key={rowKey(c)}>
              {selection === undefined ? null : (
                <td>
                  <input type="checkbox" className="form-check-input comment-select" aria-label={c.authorUserName}
                         checked={selection.selected.has(c.id ?? '')} onChange={(event) => { selection.onToggle(c.id ?? '', event.target.checked); }} />
                </td>
              )}
              {blog === undefined ? null : <td className="comment-queue-blog">{blog(c)}</td>}
              <td>
                <strong>{c.authorDisplayName}</strong>
                {ownerMark && c.authorIsOwner === true ? <> <span className="status-pill">{t('comments.author')}</span></> : null}
                <br />
                <span className="data">{c.authorUserName}</span>
              </td>
              <td>{renderComment === undefined ? <div style={{ whiteSpace: 'pre-wrap' }}>{c.body}</div> : renderComment(c)}</td>
              <td><Link to={entryHref(c)}>{c.entryTitle}</Link></td>
              <td className="data"><DateTime value={c.created} /></td>
              <td>{renderActions(c)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
