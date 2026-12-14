import { useRef, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { useT } from '../../i18n/messages';
import { useModal } from '../useModal';

/** The compare modal of a revision (`#revision-diff-modal`): Escape and Tab handling from `useModal`, the body is the caller's. */
export function RevisionDiffModal({ onClose, children }: { onClose: () => void; children: ReactNode }) {
  const t = useT();
  const root = useRef<HTMLDivElement>(null);
  useModal(root, onClose, () => root.current?.querySelector<HTMLElement>('.btn-close'));
  return createPortal(
    <>
      <div id="revision-diff-modal" ref={root} className="modal fade show" style={{ display: 'block' }} tabIndex={-1}
           role="dialog" aria-modal="true" aria-labelledby="revision-diff-modal-title">
        <div className="modal-dialog modal-lg">
          <div className="modal-content">
            <div className="modal-header">
              <p id="revision-diff-modal-title" className="modal-title">{t('weblogEdit.revisionCompare')}</p>
              <button type="button" className="btn-close" aria-label={t('generic.close')} onClick={onClose} />
            </div>
            <div className="modal-body" id="revisionDiffBody">{children}</div>
          </div>
        </div>
      </div>
      <div className="modal-backdrop fade show" />
    </>,
    document.body
  );
}
