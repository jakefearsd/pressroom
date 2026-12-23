import type { FormEventHandler, ReactNode } from 'react';
import { DraftBar } from '../session/DraftBar';
import type { EditorSession } from './useEditorSession';

/**
 * The frame both the entry and the page editor sit in: the grid with the form (the writing column, with the offer to
 * restore unsaved text at its head, and the rail), whatever hangs under the form (revisions, the newsletter card),
 * and the leave prompt. Each editor supplies its own fields, its form id and what a submit does, and puts its
 * dialogs (trash, media chooser) in `dialogs`.
 */
export function EditorShell({ formId, formProps, session, onRestoreDraft, onSubmit, main, rail, below, dialogs }: {
  formId: string;
  /** Extra attributes for the form element (`method`, `noValidate`). */
  formProps?: { method?: string; noValidate?: boolean };
  session: EditorSession;
  /** Takes the text of a stored draft back into the form. */
  onRestoreDraft: (text: string) => void;
  onSubmit: FormEventHandler<HTMLFormElement>;
  main: ReactNode;
  rail: ReactNode;
  below?: ReactNode;
  dialogs?: ReactNode;
}) {
  return (
    <>
      <div className="editor-grid">
        <form id={formId} className="form-stacked editor-form" onSubmit={onSubmit} {...formProps}>
          <div className="editor-main">
            <DraftBar keeper={session.keeper} onRestore={onRestoreDraft} />
            {main}
          </div>
          <div className="editor-rail-track"><div className="editor-rail">{rail}</div></div>
        </form>
        {below}
      </div>
      {session.leave.dialog}
      {dialogs}
    </>
  );
}
