import type { ReactNode } from 'react';
import { useT } from '../i18n/messages';
import { ConfirmDialog } from './ConfirmDialog';
import { EmptyState } from './EmptyState';

export interface TrashColumn<T> {
  header: string;
  /** A CSS width such as '15%'. */
  width?: string;
  /** The td's class (`data` for the monospace date cells). */
  className?: string;
  cell: (row: T) => ReactNode;
}

/** The retention sentence under a trash title: a negative setting keeps items until deleted by hand, 0 means the next sweep. */
export function RetentionTip({ days, forever, nextSweep, inDays }: {
  days: number | undefined; forever: string; nextSweep: string; inDays: (days: number) => string;
}) {
  return days === undefined ? null : <p className="pagetip">{days < 0 ? forever : days === 0 ? nextSweep : inDays(days)}</p>;
}

/**
 * The table the entry trash and the page trash share: the given columns, then a restore button and a
 * delete-forever button per row, the delete-forever confirmation, and the empty state once loaded.
 * Each screen keeps its own ids and classes through `rowProps` and the two button class names.
 */
export function TrashTable<T>({
  rows, loaded, rowKey, columns, rowProps, restoreLabel, restoreClass, foreverLabel, foreverClass, disabled,
  onRestore, onDeleteForever, emptyTitle, emptyBody, confirming, confirmTitle, confirmChildren, pending, onConfirm, onCancel, children
}: {
  rows: readonly T[];
  /** The list has been read: an empty one is shown as such. */
  loaded: boolean;
  rowKey: (row: T) => string | undefined;
  columns: readonly TrashColumn<T>[];
  rowProps?: (row: T) => Record<string, string | undefined>;
  restoreLabel: string;
  restoreClass?: string | undefined;
  foreverLabel: string;
  foreverClass?: string | undefined;
  /** Every row button is disabled while a call runs. */
  disabled: boolean;
  onRestore: (row: T) => void;
  /** Opens the confirmation: the caller keeps the row it is asked about in `confirming`. */
  onDeleteForever: (row: T) => void;
  emptyTitle: string;
  emptyBody: string;
  confirming: T | null;
  confirmTitle: (row: T) => string;
  confirmChildren?: (row: T) => ReactNode;
  pending: boolean;
  onConfirm: (row: T) => void;
  onCancel: () => void;
  /** Shown under the table (the entry trash's Empty button). */
  children?: ReactNode;
}) {
  const t = useT();
  const actions = <span className="visually-hidden">{t('mainPage.actions')}</span>;
  return (
    <>
      {rows.length > 0 ? (
        <>
          <div className="table-responsive">
            <table className="pressroomtable table table-striped" width="100%">
              <thead>
                <tr>
                  {columns.map((c) => (
                    <th key={c.header} scope="col" className="pressroomtable" {...(c.width === undefined ? {} : { style: { width: c.width } })}>{c.header}</th>
                  ))}
                  <th scope="col" className="pressroomtable" style={{ width: '10%' }}>{actions}</th>
                  <th scope="col" className="pressroomtable" style={{ width: '10%' }}>{actions}</th>
                </tr>
              </thead>
              <tbody>
                {rows.map((row) => (
                  <tr key={rowKey(row)} {...(rowProps?.(row) ?? {})}>
                    {columns.map((c) => <td key={c.header} {...(c.className === undefined ? {} : { className: c.className })}>{c.cell(row)}</td>)}
                    <td>
                      <button type="button" className={['btn btn-outline-secondary btn-sm', restoreClass].join(' ').trim()} disabled={disabled}
                              onClick={() => { onRestore(row); }}>
                        {restoreLabel}
                      </button>
                    </td>
                    <td>
                      <button type="button" className={['btn btn-link p-0 align-baseline border-0 text-danger', foreverClass].join(' ').trim()} disabled={disabled}
                              onClick={() => { onDeleteForever(row); }}>
                        {foreverLabel}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {children}
        </>
      ) : loaded ? <EmptyState title={emptyTitle} body={emptyBody} /> : null}
      {confirming === null ? null : (
        <ConfirmDialog title={confirmTitle(confirming)} confirmLabel={foreverLabel} pending={pending}
                       onConfirm={() => { onConfirm(confirming); }} onCancel={onCancel}>
          {confirmChildren?.(confirming)}
        </ConfirmDialog>
      )}
    </>
  );
}
