import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter, RouterProvider } from 'react-router';
import type { ReactElement } from 'react';
import { ApiError } from '../../../src/admin/api/problem';
import { EditorConflict } from '../../../src/admin/editor/EditorConflict';
import { EditorShell } from '../../../src/admin/editor/EditorShell';
import { insertChosenMedia } from '../../../src/admin/editor/mediaInsert';
import { useEditorSession } from '../../../src/admin/editor/useEditorSession';
import { renderInApp } from '../support';

const stale = new ApiError(409, 'entry.changed', 'changed', [], 'h9');

function inRouter(ui: ReactElement) {
  const router = createMemoryRouter([{ path: '/', element: ui }], { initialEntries: ['/'] });
  return renderInApp(<RouterProvider router={router} />);
}

describe('EditorConflict', () => {
  const props = { code: 'entry.changed' as const, busy: false, onLoadTheirs: vi.fn(), compare: vi.fn(), onOverwrite: vi.fn() };

  it('offers Save mine anyway with the stored hash when a save was refused as stale', async () => {
    const onOverwrite = vi.fn();
    renderInApp(<EditorConflict {...props} error={stale} onOverwrite={onOverwrite} />);
    await userEvent.setup().click(screen.getByRole('button', { name: 'Save mine anyway' }));
    expect(onOverwrite).toHaveBeenCalledWith('h9');
  });

  it('keeps the plain banner when the refusal was not a save', () => {
    renderInApp(<EditorConflict {...props} error={stale} saveRefused={false} />);
    expect(screen.queryByRole('button', { name: 'Save mine anyway' })).toBeNull();
    expect(screen.getByRole('alert')).toBeInTheDocument();
  });

  it('shows the banner error, not the conflict error, when there is no conflict', () => {
    renderInApp(<EditorConflict {...props} error={null} bannerError={new ApiError(500, 'x', 'Trash failed', [])} />);
    expect(screen.getByText('Trash failed')).toBeInTheDocument();
  });
});

describe('EditorShell', () => {
  function Host({ dirty = false, tick = 0 }: { dirty?: boolean; tick?: number }) {
    const session = useEditorSession('shell-test', 'snap', dirty, tick);
    return (
      <EditorShell formId="demo" formProps={{ noValidate: true }} session={session} onRestoreDraft={() => undefined}
                   onSubmit={(e) => { e.preventDefault(); }}
                   main={<p>main</p>} rail={<p>rail</p>} below={<p>below</p>} dialogs={<p>dialogs</p>} />
    );
  }

  it('lays the form out with the writing column, the rail, what hangs under it and the dialogs', () => {
    inRouter(<Host />);
    const form = document.getElementById('demo');
    expect(form?.tagName).toBe('FORM');
    expect(form?.querySelector('.editor-main')).toHaveTextContent('main');
    expect(form?.querySelector('.editor-rail')).toHaveTextContent('rail');
    expect(form?.nextElementSibling).toHaveTextContent('below');
    expect(screen.getByText('dialogs')).toBeInTheDocument();
  });

  it('holds a navigation behind the leave prompt only while dirty', async () => {
    const router = createMemoryRouter([{ path: '/', element: <Host dirty /> }, { path: '/away', element: <p>away</p> }], { initialEntries: ['/'] });
    renderInApp(<RouterProvider router={router} />);
    await router.navigate('/away');
    expect(await screen.findByRole('dialog')).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/');
  });
});

describe('insertChosenMedia', () => {
  it('inserts the shortcode, and disarms the slash menu when there is nothing to insert', () => {
    const editor = { insert: vi.fn(), replaceOnInsert: vi.fn() };
    insertChosenMedia(editor, { id: 'm1', isImage: true, contentType: 'image/png', name: 'a.png', url: '' } as never);
    expect(editor.insert).toHaveBeenCalledWith('[image id="m1"]');
    insertChosenMedia(editor, { id: 'm2', isImage: false, contentType: 'text/vtt', name: 'a.vtt', url: '' } as never);
    expect(editor.replaceOnInsert).toHaveBeenCalledWith(null);
    expect(() => { insertChosenMedia(null, { id: 'm3', isImage: false, contentType: 'text/vtt', name: 'a.vtt', url: '' } as never); }).not.toThrow();
  });
});

