import { useRef, useState, type DragEvent, type FormEvent, type ReactNode } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';
import { useDirectories, useMediaActions, type MediaView } from '../../api/media';
import { ApiError } from '../../api/problem';
import { useUploader } from '../../api/upload';
import { runBulk } from '../../lib/bulk';
import { ProblemBanner } from '../../components/ProblemBanner';
import { FieldFeedback, FormProblem } from '../../forms/FormProblem';
import { useFieldErrors } from '../../forms/useFieldErrors';
import { useAction } from '../../lib/useAction';
import { useBusy } from '../../lib/useBusy';
import { PageTitle } from '../../frame/PageTitle';
import { useMeta } from '../../api/queries';
import { useBoot } from '../../context';
import { plainText, useT, type Translate } from '../../i18n/messages';
import { formatSize, isImage, libraryPath, mediaEditPath, mediaKindOf, newEntryPath, splitTags, thumbnailUrl } from './shared';
import { useCopy } from '../../lib/useCopy';

interface Row {
  file: File;
  state: 'waiting' | 'uploading' | 'done' | 'failed';
  loaded: number;
}

const MEGABYTE = 1024 * 1024;

/** What /v1/meta says an upload may weigh: documents and images, and video and audio (absent when the server names none). */
interface UploadLimits { file: number; av: number; }

/** Video and audio have their own limit; anything else (captions included) takes the file limit. */
function isAv(file: File): boolean {
  const kind = mediaKindOf(file.type, file.name);
  return kind === 'video' || kind === 'audio';
}

/** The limit that applies to a file. */
const limitFor = (limits: UploadLimits, file: File): number => (isAv(file) ? limits.av : limits.file);

/** The refusal for a file over its limit: the server's wording, plain text, and the way round it. */
function refusal(t: Translate, name: string, bytes: number): string {
  const megabytes = String(Number((bytes / MEGABYTE).toFixed(2)));
  return `${plainText(t('mediaFileAdd.limit.refused', name, megabytes))} ${t('mediaFileAdd.limit.lan')}`;
}

/** A readonly URL with a Copy button, the MediaFileAddSuccess idiom. */
function LinkField({ id, value }: { id: string; value: string }) {
  const t = useT();
  const { copy, copied, note } = useCopy();
  return (
    <p>
      <input type="text" className="form-control-plaintext d-inline-block w-auto" id={id} size={57} value={value} readOnly
             aria-label={t('mediaFileSuccess.link')} />
      <button className={`btn btn-secondary btn-sm clipbutton${copied() ? ' copied' : ''}`} type="button"
              aria-label={t('generic.copyToClipboard')}
              onClick={() => { copy(value); }}>
        {t('generic.copy')}
      </button>
      {note}
    </p>
  );
}

/**
 * The success half: MediaFileAddSuccess.jsp. Images can start an entry (the entry editor opens
 * with them, `?mediaId=`); the site space has no posts, so it shows the files and a way back only.
 * The JSP's "file enclosure" choice is gone: the server never read it.
 */
function Uploaded({ handle, dir, created, onMore }: { handle: string; dir: string; created: MediaView[]; onMore: () => void }) {
  const t = useT();
  const boot = useBoot();
  const navigate = useNavigate();
  const siteSpace = handle === boot.site.siteSpaceHandle;
  const images = created.filter(isImage);
  const others = created.filter((f) => !isImage(f));
  const [picked, setPicked] = useState<ReadonlySet<string>>(new Set());
  const ready = picked.size > 0;
  const startEntry = () => {
    void navigate(newEntryPath(handle, picked));
  };
  const card = (children: ReactNode, key?: string) => (
    <div className="card" key={key}><div className="card-body"><div className="row">{children}</div></div></div>
  );
  const facts = (f: MediaView, withPixels: boolean) => (
    <>
      <p><b>{t('mediaFileSuccess.name')}</b> {f.name}</p>
      <p>
        <b>{t('mediaFileSuccess.type')}</b> {f.contentType},{' '}
        <b>{t('mediaFileSuccess.size')}</b> {f.length} {t('mediaFileSuccess.bytes')}
        {withPixels ? <>, {f.width} x {f.height} {t('mediaFileSuccess.pixels')}</> : null}
      </p>
      <p><Link to={mediaEditPath(handle, f.id ?? '')}>{t('mediaFileSuccess.edit')}</Link></p>
      <p><b>{t('mediaFileSuccess.link')}</b></p>
    </>
  );

  return (
    <>
      <p className="subtitle">{t('mediaFileSuccess.subtitle')}</p>
      {siteSpace ? null : <p className="pagetip">{t('mediaFileSuccess.pageTip')}</p>}
      <div id="entry">
        {images.length > 0 ? (
          <>
            {siteSpace ? null : (
              <>
                <h2 className="section-head">{t('mediaFileSuccess.selectImagesTitle')}</h2>
                <p>{t('mediaFileSuccess.selectImages')}</p>
              </>
            )}
            {images.map((f) => card(
              <>
                {siteSpace ? null : (
                  <div className="col-md-1">
                    <input type="checkbox" value={f.id} aria-label={f.name} checked={picked.has(f.id ?? '')}
                           onChange={() => {
                             const next = new Set(picked);
                             if (!next.delete(f.id ?? '')) {
                               next.add(f.id ?? '');
                             }
                             setPicked(next);
                           }} />
                  </div>
                )}
                <div className="col-md-2"><img className="mediaFileImage" src={thumbnailUrl(f)} alt="" /></div>
                <div className="col-md-9">{facts(f, true)}<LinkField id={`clip_image_${f.id ?? ''}`} value={f.url ?? ''} /></div>
              </>, f.id))}
          </>
        ) : null}

        {others.length > 0 ? (
          <>
            <h2 className="section-head">{t('mediaFileSuccess.otherFilesTitle')}</h2>
            {others.map((f) => card(
              <div className="col-md-12">{facts(f, false)}<LinkField id={`clip_file_${f.id ?? ''}`} value={f.url ?? ''} /></div>,
              f.id))}
          </>
        ) : null}

        <div>
          {siteSpace ? null : (
            <>
              <button type="button" id="createPostButton" className="btn btn-primary" disabled={!ready} onClick={startEntry}>
                {t('mediaFileSuccess.createPost')}
              </button>
              {' '}
            </>
          )}
          <button type="button" className="btn btn-secondary" onClick={onMore}>{t('mediaFileSuccess.uploadMore')}</button>
          {' '}
          <Link to={libraryPath(handle, dir)} className="btn btn-secondary">{t('generic.done')}</Link>
        </div>
      </div>
    </>
  );
}

const IMPORT_IDS: Readonly<Record<string, string>> = { url: 'mediaImportUrl', name: 'mediaImportName', directoryId: 'mediaImportDirectory' };

/**
 * "Import from a URL": the server fetches one public file and stores it as an upload would. The folder is the
 * upload form's own choice (one state, two selects), the server's refusals show on the field they name, and the
 * imported file lands in the same results list an upload does.
 */
function ImportForm({ handle, dir, directories, onFolder, onImported, blocked }: {
  handle: string; dir: string; directories: readonly { id?: string | undefined; name?: string | undefined }[];
  onFolder: (id: string) => void; onImported: (file: MediaView) => void;
  /** An upload is running: its results land in the same list, so the two take turns. */
  blocked: boolean;
}) {
  const t = useT();
  const actions = useMediaActions(handle);
  const [url, setUrl] = useState('');
  const [name, setName] = useState('');
  const importing = useAction(actions.importUrl);
  const guard = useBusy();
  const fields = useFieldErrors(importing.error, (field) => IMPORT_IDS[field] ?? field);

  const submit = (event: FormEvent) => {
    event.preventDefault();
    void guard.once(async () => {
      const body = { url: url.trim(), ...(name.trim() === '' ? {} : { name: name.trim() }), ...(dir === '' ? {} : { directoryId: dir }) };
      const outcome = await importing.run(body);
      if (outcome.ok) {
        await actions.refresh();
        setUrl('');
        setName('');
        onImported(outcome.value);
      }
    });
  };

  return (
    <form id="mediaImportForm" className="form-stacked media-import" aria-labelledby="mediaImportTitle" onSubmit={submit}>
      <h2 className="section-head" id="mediaImportTitle">{t('mediaFileAdd.import.title')}</h2>
      <p className="pagetip">{t('mediaFileAdd.import.tip')}</p>
      <FormProblem error={importing.error} controls={(field) => field in IMPORT_IDS} />
      <div className="row mb-3">
        <label className="col-sm-3 col-form-label" htmlFor="mediaImportUrl">{t('mediaFileAdd.import.url')}</label>
        <div className="col-sm-9">
          <input type="text" inputMode="url" autoComplete="off" name="url" {...fields.props('url', 'form-control')} required value={url}
                 onChange={(e) => { setUrl(e.target.value); }} />
          <FieldFeedback id={IMPORT_IDS['url'] ?? 'url'} message={fields.message('url')} />
        </div>
      </div>
      <div className="row mb-3">
        <label className="col-sm-3 col-form-label" htmlFor="mediaImportName">{t('mediaFileAdd.import.name')}</label>
        <div className="col-sm-9">
          <input type="text" name="name" {...fields.props('name', 'form-control')} maxLength={255} value={name}
                 onChange={(e) => { setName(e.target.value); }} />
          <FieldFeedback id={IMPORT_IDS['name'] ?? 'name'} message={fields.message('name')} />
        </div>
      </div>
      <div className="row mb-3">
        <label className="col-sm-3 col-form-label" htmlFor="mediaImportDirectory">{t('mediaFileAdd.import.directory')}</label>
        <div className="col-sm-9">
          <select name="directoryId" {...fields.props('directoryId', 'form-select')} value={dir}
                  onChange={(e) => { onFolder(e.target.value); }}>
            {directories.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}
          </select>
          <FieldFeedback id={IMPORT_IDS['directoryId'] ?? 'directoryId'} message={fields.message('directoryId')} />
        </div>
      </div>
      <button type="submit" className="btn btn-secondary" disabled={url.trim() === '' || importing.pending || guard.busy || blocked}>
        {importing.pending ? t('mediaFileAdd.import.importing') : t('mediaFileAdd.import.button')}
      </button>
    </form>
  );
}

/**
 * MediaFileAdd.jsp and its success page: choose or drop files, optional shared details, upload
 * each file in its own request (so each has its own progress and its own refusal), then offer
 * the entry-from-these step. Description, copyright and tags apply to every file, as before.
 */
export function MediaUpload() {
  const t = useT();
  const handle = useParams()['handle'] ?? '';
  const [params] = useSearchParams();
  const dirs = useDirectories(handle);
  const upload = useUploader();
  const meta = useMeta().data?.limits;
  const limits: UploadLimits | null = meta?.uploadFileBytes === undefined || meta.uploadAvBytes === undefined
    ? null : { file: meta.uploadFileBytes, av: meta.uploadAvBytes };
  const actions = useMediaActions(handle);
  const input = useRef<HTMLInputElement>(null);

  const directories = dirs.data ?? [];
  const [chosenDir, setChosenDir] = useState<string | null>(null);
  const dir = chosenDir ?? params.get('dir') ?? directories.find((d) => d.name === 'default')?.id ?? '';
  const [files, setFiles] = useState<File[]>([]);
  const [rows, setRows] = useState<Row[]>([]);
  const [dragging, setDragging] = useState(false);
  const depth = useRef(0);
  const [description, setDescription] = useState('');
  const [copyright, setCopyright] = useState('');
  const [tags, setTags] = useState('');
  const [open, setOpen] = useState(false);
  const [busy, setBusy] = useState(false);
  const [errors, setErrors] = useState<string[]>([]);
  const [problem, setProblem] = useState<unknown>(null);
  const [created, setCreated] = useState<MediaView[] | null>(null);

  const choose = (list: FileList | null) => {
    setFiles(list === null ? [] : [...list]);
    setRows([]);
  };
  // Which limits to name: both before anything is chosen, then only those of the kinds chosen.
  const showFileLimit = files.length === 0 || files.some((f) => !isAv(f));
  const showAvLimit = files.length === 0 || files.some(isAv);
  const total = files.reduce((sum, f) => sum + f.size, 0);
  const summary = (files.length === 1 ? t('mediaFileAdd.chosenSummary.one') : t('mediaFileAdd.chosenSummary.many'))
    .replace('#COUNT#', String(files.length)).replace('#SIZE#', formatSize(total));

  const onDrop = (event: DragEvent) => {
    event.preventDefault();
    depth.current = 0;
    setDragging(false);
    choose(event.dataTransfer.files);
  };

  const send = async () => {
    const state: Row[] = files.map((file) => ({ file, state: 'waiting', loaded: 0 }));
    const update = (index: number, change: Partial<Row>) => {
      state[index] = { ...(state[index] as Row), ...change };
      setRows([...state]);
    };
    setBusy(true);
    setErrors([]);
    setProblem(null);
    setRows(state);
    const landed: MediaView[] = [];
    const failed: string[] = [];
    let refused: unknown = null;
    await runBulk(files.map((file, index) => ({ file, index })), async ({ file, index }) => {
      if (limits !== null && file.size > limitFor(limits, file)) {
        // Refused here, as the server would: one dropped connection at the tunnel's cap is a worse answer.
        failed.push(refusal(t, file.name, limitFor(limits, file)));
        update(index, { state: 'failed' });
        return;
      }
      update(index, { state: 'uploading' });
      try {
        const answer = await upload(handle, dir, file, (loaded) => { update(index, { loaded }); });
        const result = answer.results?.[0];
        if (result?.status === 'created' && result.file !== undefined) {
          landed.push(result.file);
          update(index, { state: 'done' });
        } else {
          failed.push(`${t('mediaFileAdd.errorUploading', file.name)}${result?.detail === undefined ? '' : `: ${result.detail}`}`);
          update(index, { state: 'failed' });
        }
      } catch (error) {
        refused = error instanceof ApiError ? error : null;
        failed.push(t('mediaFileAdd.errorUploading', file.name));
        update(index, { state: 'failed' });
      }
    }, undefined, 2);

    const shared = { description: description.trim(), copyrightText: copyright.trim(), tags: splitTags(tags) };
    if (shared.description !== '' || shared.copyrightText !== '' || shared.tags.length > 0) {
      const body = {
        ...(shared.description === '' ? {} : { description: shared.description }),
        ...(shared.copyrightText === '' ? {} : { copyrightText: shared.copyrightText }),
        ...(shared.tags.length === 0 ? {} : { tags: shared.tags })
      };
      const patched = await runBulk(landed, (file) => actions.update(file.id ?? '', body));
      for (const miss of patched) {
        failed.push(`${miss.item.name ?? ''}${miss.error instanceof ApiError ? `: ${miss.error.detail}` : ''}`);
      }
    }
    await actions.refresh();
    setBusy(false);
    setErrors(failed);
    setProblem(refused);
    if (landed.length > 0) {
      // What an earlier import put in the list stays beside the upload's files; the picks are spent.
      setCreated((now) => [...(now ?? []), ...landed]);
      setFiles([]);
      setRows([]);
    }
  };

  if (created !== null) {
    return (
      <>
        <PageTitle>{t('mediaFileAdd.title')}</PageTitle>
        <ProblemBanner errors={errors} />
        <Uploaded handle={handle} dir={dir} created={created}
                  onMore={() => { setCreated(null); setErrors([]); }} />
      </>
    );
  }

  return (
    <>
      <PageTitle>{t('mediaFileAdd.title')}</PageTitle>
      <ProblemBanner errors={errors} error={problem ?? dirs.error} />
      <p className="subtitle">{t('mediaFileAdd.title')}</p>
      <p className="pagetip">{t('mediaFileAdd.pageTip')}</p>

      <form id="entry" className="form-stacked" onSubmit={(e) => { e.preventDefault(); void send(); }}>
        <div className="row mb-3">
          <label className="col-sm-3 col-form-label" htmlFor="mfadd_bean_directoryId">{t('mediaFileAdd.directory')}</label>
          <div className="col-sm-9">
            <select id="mfadd_bean_directoryId" name="bean.directoryId" className="form-select" value={dir}
                    onChange={(e) => { setChosenDir(e.target.value); }}>
              {directories.map((d) => <option key={d.id} value={d.id}>{d.name}</option>)}
            </select>
          </div>
        </div>

        <div className="card">
          <div className="card-header"><h2 className="section-head">{t('mediaFileAdd.fileLocation')}</h2></div>
          <div className="card-body">
            <div id="mediaDropZone" className={`media-dropzone${dragging ? ' media-dropzone-active' : ''}`}
                 onDragOver={(e) => { e.preventDefault(); setDragging(true); }}
                 onDragEnter={() => { depth.current++; setDragging(true); }}
                 onDragLeave={() => { depth.current = Math.max(0, depth.current - 1); if (depth.current === 0) { setDragging(false); } }}
                 onDrop={onDrop}
                 onClick={(e) => { if (e.target !== input.current) { input.current?.click(); } }}>
              <label htmlFor="uploadedFiles" className="visually-hidden">{t('mediaFileAdd.fileLocation')}</label>
              <input type="file" name="uploadedFiles" id="uploadedFiles" className="form-control" multiple ref={input}
                     onChange={(e) => { choose(e.target.files); }} />
              <p className="media-dropzone-hint">{t('mediaFileAdd.dropHint')}</p>
              {limits === null ? null : (
                <p id="mediaUploadLimit" className="media-upload-limit form-text">
                  {showFileLimit ? t('mediaFileAdd.limit.file', formatSize(limits.file)) : null}
                  {showFileLimit && showAvLimit ? ' ' : null}
                  {showAvLimit ? t('mediaFileAdd.limit.av', formatSize(limits.av)) : null}
                </p>
              )}
              <ul id="mediaChosenFiles" className="media-chosen">
                {files.map((file, index) => {
                  const row = rows[index];
                  return (
                    <li key={`${file.name}:${String(index)}`}>
                      {file.name} ({formatSize(file.size)})
                      {row === undefined || row.state === 'waiting' ? null : row.state === 'failed' ? null : (
                        <progress value={row.state === 'done' ? file.size : row.loaded} max={file.size}
                                  aria-label={file.name} />
                      )}
                    </li>
                  );
                })}
                {files.length > 0 ? <li className="media-chosen-total">{summary}</li> : null}
              </ul>
            </div>
          </div>
        </div>

        <details className="editor-details" open={open} onToggle={(e) => { setOpen(e.currentTarget.open); }}>
          <summary className="rail-group-label">{t('generic.details')}</summary>
          <div className="row mb-3">
            <label className="col-sm-3 col-form-label" htmlFor="mfadd_bean_description">{t('generic.description')}</label>
            <div className="col-sm-9">
              <textarea id="mfadd_bean_description" rows={3} maxLength={255} className="form-control" value={description}
                        onChange={(e) => { setDescription(e.target.value); }} />
            </div>
          </div>
          <div className="row mb-3">
            <label className="col-sm-3 col-form-label" htmlFor="mfadd_bean_copyrightText">{t('mediaFileAdd.copyright')}</label>
            <div className="col-sm-9">
              <textarea id="mfadd_bean_copyrightText" rows={3} maxLength={1023} className="form-control" value={copyright}
                        onChange={(e) => { setCopyright(e.target.value); }} />
            </div>
          </div>
          <div className="row mb-3">
            <label className="col-sm-3 col-form-label" htmlFor="mfadd_bean_tagsAsString">{t('mediaFileAdd.tags')}</label>
            <div className="col-sm-9">
              <input id="mfadd_bean_tagsAsString" type="text" maxLength={255} className="form-control" value={tags}
                     onChange={(e) => { setTags(e.target.value); }} />
            </div>
          </div>
        </details>

        <button type="submit" id="uploadButton" className="btn btn-primary" disabled={files.length === 0 || busy}>
          {busy ? t('mediaFileAdd.uploading') : t('mediaFileAdd.upload')}
        </button>
        {' '}
        <Link className="btn btn-secondary" to={libraryPath(handle, dir)}>{t('generic.cancel')}</Link>
      </form>

      <ImportForm handle={handle} dir={dir} directories={directories} onFolder={setChosenDir} blocked={busy}
                  onImported={(file) => { setCreated((now) => [...(now ?? []), file]); }} />
    </>
  );
}
