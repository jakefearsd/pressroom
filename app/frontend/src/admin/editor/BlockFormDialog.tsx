import { useEffect, useId, useRef, useState } from 'react';
import { useMediaFile } from '../api/media';
import { FormDialog } from '../components/FormDialog';
import { useT, type Translate } from '../i18n/messages';
import { MediaChooser } from '../screens/media/MediaChooser';
import { BLOCK_ICON_NAMES } from './blockIcons';
import { UnserializableValueError, emptyChild, emptyModel, serializeBlock, validateBlock, type BlockModel } from './blockModel';
import { chooserKindOf, parentBlockOf, schemaOf, type FieldSchema } from './blockSchemas';
import { useLatest } from './useLatest';

/*
 * Message keys composed at run time, listed whole for MessageKeyTest:
 * block.error.required block.error.choice block.error.range block.error.href block.error.icon
 * block.hero.image block.hero.side block.hero.action block.hero.href block.hero.file block.hero.body
 * block.features.columns block.features.feature.label block.features.feature.icon block.features.feature.image
 * block.features.feature.title block.features.feature.body
 * block.cards.style block.cards.card.label block.cards.card.image block.cards.card.title block.cards.card.href
 * block.cards.card.body
 * block.timeline.event.label block.timeline.event.when block.timeline.event.title block.timeline.event.place
 * block.timeline.event.body
 * block.posts.count block.posts.category block.posts.title
 * block.section.tone
 * block.file.id block.file.title
 * block.video.id block.video.poster block.video.captions block.video.lang block.video.label block.video.url
 * block.video.caption block.video.body block.audio.id block.audio.body
 * Choice values in words (block.<block>.<field>.<value>):
 * block.hero.side.right block.hero.side.left block.hero.side.behind
 * block.features.columns.2 block.features.columns.3 block.features.columns.4
 * block.cards.style.list block.cards.style.grid block.cards.style.large
 * block.section.tone.soft block.section.tone.strong block.section.tone.accent
 */

const isBody = (f: FieldSchema) => f.kind === 'markdown' || f.kind === 'opaque';
const hasBothQuotes = (value: string) => value.includes('"') && value.includes("'");
const fieldsOf = (name: string): FieldSchema[] => schemaOf(name)?.fields ?? [];
/** A model read by modelFromTag or made by emptyModel holds every field; '' is absent. */
const valueOf = (m: BlockModel, name: string): string => m.values[name] ?? '';

/**
 * Whether a video form field is the caption that does not apply, so is not shown: once a file is chosen the
 * address's caption (`caption`), once an address is given the file's (the body). One already written stays in
 * sight, so it is never dropped unseen.
 */
function irrelevantCaption(model: BlockModel, name: string): boolean {
  if (model.name !== 'video' || valueOf(model, name) !== '') return false;
  if (name === 'caption') return valueOf(model, 'id') !== '';
  return name === 'body' && valueOf(model, 'url') !== '';
}

/** The help under a field, or null: the link shapes of an href, and how a video takes an address and captions. */
function fieldHint(t: Translate, block: string, name: string): string | null {
  if (name === 'href') return t('blockForm.hint.href');
  if (block === 'video' && name === 'url') return t('blockForm.hint.videoUrl');
  if (block === 'video' && name === 'captions') return t('blockForm.hint.videoCaptions');
  return null;
}

/** The message key prefix of a block's or a child's field labels: `block.hero.`, `block.cards.card.`. */
function labelPrefix(schemaName: string): string {
  const parent = parentBlockOf(schemaName);
  return parent === null ? `block.${schemaName}.` : `block.${parent}.${schemaName}.`;
}

/** A listed choice value in words; a value outside the list (hand-written) is shown as written. */
function choiceLabel(t: Translate, prefix: string, field: FieldSchema, value: string): string {
  return (field.choices ?? []).includes(value) ? t(`${prefix}${field.name}.${value}`) : value;
}

/** Whether a container has text (not just line breaks) between, before or after its items. */
function hasTextBetween(model: BlockModel): boolean {
  return model.items.some((item) => item.lead.trim() !== '') || (model.items.length > 0 && model.tail.trim() !== '');
}

/** What a block or child is called: its Insert card's label, or the child's own. */
export function blockLabel(t: Translate, schemaName: string): string {
  return parentBlockOf(schemaName) === null ? t(`shortcode.${schemaName}.label`) : t(`${labelPrefix(schemaName)}label`);
}

/** What a new section holds, the Insert card snippet's line: a blank section body would render as its tag text. */
export const SECTION_PLACEHOLDER = '\nBlocks and text go here.\n';

/** The model Insert starts from: the defaults, and a section gets the placeholder line to write over. */
export function insertModel(name: string): BlockModel {
  const model = emptyModel(name);
  if (fieldsOf(name).some((f) => f.kind === 'opaque')) model.values['body'] = SECTION_PLACEHOLDER;
  return model;
}

/** Field path to message, from validateBlock plus the attribute values the grammar cannot carry. */
function problems(t: Translate, model: BlockModel): Record<string, string> {
  const keys = validateBlock(model);
  const errors: Record<string, string> = {};
  const fieldAt: Record<string, FieldSchema> = {};
  const scan = (prefix: string, m: BlockModel) => {
    for (const f of fieldsOf(m.name)) {
      fieldAt[prefix + f.name] = f;
      if (!isBody(f) && hasBothQuotes(valueOf(m, f.name))) keys[prefix + f.name] = 'blockForm.error.bothQuotes';
    }
  };
  scan('', model);
  model.items.forEach((item, i) => { scan(`items.${String(i)}.`, item.model); });
  for (const [path, key] of Object.entries(keys)) {
    const f = fieldAt[path];
    errors[path] = key === 'block.error.range' ? t(key, String(f?.min), String(f?.max)) : t(key);
  }
  if (schemaOf(model.name)?.child && model.items.length === 0) errors['items'] = t('blockForm.error.noItems');
  return errors;
}

interface Props {
  handle: string;
  model: BlockModel;
  /** Insert names a new block in the title, edit an existing one. */
  mode?: 'insert' | 'edit';
  /** Overrides the title (a container's new child: "Add Card"). */
  title?: string;
  /** Returns a refusal (shown on the form, which stays open and keeps its values) or undefined when the text was written. */
  onSubmit: (text: string) => string | undefined;
  onCancel: () => void;
}

/**
 * The form for one page block or one container child: a field per schema field (a section's
 * opaque body is not shown), the children of a container as a list, and Save, which writes the
 * block's shortcode text through serializeBlock. Validation shows beside the fields once Save has
 * been tried, and blocks it. A value the shortcode grammar cannot carry (both quote kinds) is
 * refused here, never written.
 */
export function BlockFormDialog(props: Props) {
  return <BlockForm {...props} onSave={(model) => props.onSubmit(serializeBlock(model))} />;
}

function BlockForm({ handle, model: initial, mode = 'edit', title, onSave, onCancel }: Omit<Props, 'onSubmit'> & {
  /** A string refuses the save: it is shown on the form, which stays open. */
  onSave: (model: BlockModel) => string | undefined;
}) {
  const t = useT();
  const id = useId();
  const [model, setModel] = useState(initial);
  const [tried, setTried] = useState(false);
  const [unwritable, setUnwritable] = useState<string | null>(null);
  const [chooser, setChooser] = useState<{ field: FieldSchema; block: string } | null>(null);
  const [child, setChild] = useState<{ index: number; model: BlockModel } | null>(null);
  const [names, setNames] = useState<Record<string, string>>({});
  // Bumped by each failed Save: the effect below then moves the focus to the first marked field.
  const [failedSaves, setFailedSaves] = useState(0);
  const formRef = useRef<HTMLFormElement>(null);
  useEffect(() => {
    if (failedSaves > 0) formRef.current?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus();
  }, [failedSaves]);
  const schema = schemaOf(model.name);
  const fields = fieldsOf(model.name).filter((f) => f.kind !== 'opaque' && !irrelevantCaption(model, f.name));
  const childName = schema?.child?.name;
  const errors = tried ? problems(t, model) : {};

  // Escape belongs to the dialog on top: while a chooser or a child form is open, this one ignores it.
  const nested = useLatest(chooser !== null || child !== null);
  const cancel = useLatest(onCancel);
  // One function for the dialog's life: FormDialog re-arms its focus and Escape handling whenever onCancel changes.
  const [guardedCancel] = useState(() => () => { if (!nested.current) cancel.current(); });

  const setValue = (name: string, value: string) => {
    setModel((m) => ({ ...m, values: { ...m.values, [name]: value } }));
    setUnwritable(null);
  };
  const setItems = (items: BlockModel['items'], tail = model.tail) => { setModel((m) => ({ ...m, items, tail })); };
  // The text between the items keeps the page from showing the block: one click takes it out, line breaks kept.
  const removeTextBetween = () => {
    const bare = (text: string) => (text.trim() === '' ? text : '\n');
    setItems(model.items.map((item) => ({ ...item, lead: bare(item.lead) })), bare(model.tail));
  };

  const save = () => {
    setTried(true);
    if (Object.keys(problems(t, model)).length > 0) {
      setFailedSaves((n) => n + 1);
      return;
    }
    try {
      serializeBlock(model);
    } catch (e) {
      if (!(e instanceof UnserializableValueError)) throw e;
      setUnwritable(`${e.field}: ${t('blockForm.error.bothQuotes')}`);
      return;
    }
    const refused = onSave(model);
    if (refused !== undefined) setUnwritable(refused);
  };

  const move = (from: number, to: number) => {
    const items = [...model.items];
    items.splice(to, 0, ...items.splice(from, 1));
    setItems(items);
  };
  // The text that stood before a removed child (prose, an unknown tag) stays, ahead of what followed it.
  const remove = (index: number) => {
    const items = [...model.items];
    const [gone] = items.splice(index, 1);
    const kept = gone === undefined || gone.lead.trim() === '' ? '' : gone.lead;
    const next = items[index];
    const join = (after: string) => (kept === '' ? after : kept + after.replace(/^\r?\n/, ''));
    if (next === undefined) setItems(items, join(model.tail));
    else setItems(items.map((item, i) => (i === index ? { ...next, lead: join(next.lead) } : item)));
  };
  const saveChild = (index: number, saved: BlockModel) => {
    setItems(index < model.items.length
      ? model.items.map((item, i) => (i === index ? { ...item, model: saved } : item))
      : [...model.items, { ...emptyChild(model.name), model: saved }]);
    setChild(null);
  };

  const prefix = labelPrefix(model.name);
  const childLabel = childName === undefined ? '' : blockLabel(t, childName);
  const heading = title ?? t(mode === 'insert' ? 'blockForm.title.insert' : 'blockForm.title.edit', blockLabel(t, model.name));

  return (
    <>
      <FormDialog title={heading} saveLabel={t('blockForm.save')} onSave={save} onCancel={guardedCancel}
                  note={unwritable === null ? null : <p className="block-form-note" role="alert" style={{ color: 'var(--bad)' }}>{unwritable}</p>}>
        <form ref={formRef} className="form-stacked block-form" onSubmit={(e) => { e.preventDefault(); }}>
          <div role="status" className="visually-hidden">{Object.keys(errors).length > 0 ? t('blockForm.error.summary') : ''}</div>
          {model.name === 'video' ? <p className="form-text block-form-intro">{t('blockForm.hint.videoSource')}</p> : null}
          {fields.map((f) => {
            const fieldId = `${id}-${f.name}`;
            const label = t(`${prefix}${f.name}`);
            const error = errors[f.name];
            const value = valueOf(model, f.name);
            const choices = f.choices ?? [];
            const hint = fieldHint(t, model.name, f.name);
            const hintId = hint === null ? undefined : `${fieldId}-hint`;
            const describedBy = [hintId, error === undefined ? undefined : `${fieldId}-error`].filter((x) => x !== undefined).join(' ');
            const invalid = {
              ...(error === undefined ? {} : { 'aria-invalid': true }),
              ...(describedBy === '' ? {} : { 'aria-describedby': describedBy })
            };
            const cls = (base: string) => (error === undefined ? base : `${base} is-invalid`);
            return (
              <div key={f.name} className="mb-3">
                {f.kind === 'media' ? (
                  <MediaField handle={handle} id={fieldId} label={label} value={value} knownName={names[value]}
                              invalid={error !== undefined} hint={hint}
                              onChoose={() => { setChooser({ field: f, block: model.name }); }} onRemove={() => { setValue(f.name, ''); }} />
                ) : (
                  <>
                    <label htmlFor={fieldId} className="form-label">{label}</label>
                    {f.kind === 'choice' ? (
                      <select id={fieldId} className={cls('form-select')} value={value} {...invalid}
                              onChange={(e) => { setValue(f.name, e.target.value); }}>
                        {f.defaultValue === undefined || value === '' ? (
                          <option value="">{f.defaultValue === undefined ? '' : `(${choiceLabel(t, prefix, f, f.defaultValue)})`}</option>
                        ) : null}
                        {value !== '' && !choices.includes(value) ? <option value={value}>{value}</option> : null}
                        {choices.map((c) => <option key={c} value={c}>{choiceLabel(t, prefix, f, c)}</option>)}
                      </select>
                    ) : f.kind === 'markdown' ? (
                      <textarea id={fieldId} className={cls('form-control')} rows={6} value={value} {...invalid}
                                onChange={(e) => { setValue(f.name, e.target.value); }} />
                    ) : (
                      <input id={fieldId} className={cls('form-control')} value={value} {...invalid}
                             type={f.kind === 'number' ? 'number' : 'text'}
                             {...(f.kind === 'number' ? { min: f.min, max: f.max } : {})}
                             {...(f.kind === 'icon' ? { list: `${fieldId}-icons` } : {})}
                             onChange={(e) => { setValue(f.name, e.target.value); }} />
                    )}
                    {hintId === undefined ? null : <div id={hintId} className="form-text">{hint}</div>}
                    {f.kind === 'icon' ? (
                      <datalist id={`${fieldId}-icons`}>{BLOCK_ICON_NAMES.map((n) => <option key={n} value={n} />)}</datalist>
                    ) : null}
                  </>
                )}
                {error === undefined ? null : <div id={`${fieldId}-error`} className="invalid-feedback d-block">{error}</div>}
              </div>
            );
          })}
          {childName === undefined ? null : (
            <div className="block-form-items">
              <p className="rail-group-label mb-1" id={`${id}-items`}>{t('blockForm.items')}</p>
              <ol className="list-unstyled block-items" aria-labelledby={`${id}-items`}>
                {model.items.map((item, i) => {
                  const itemTitle = valueOf(item.model, 'title');
                  const itemErrors = Object.entries(errors).filter(([path]) => path.startsWith(`items.${String(i)}.`));
                  return (
                    <li key={i} className="block-item d-flex flex-wrap align-items-center gap-2 py-1">
                      <span className="block-item-title flex-grow-1">{itemTitle === '' ? t('blockForm.untitled') : itemTitle}</span>
                      <button type="button" className="btn btn-sm btn-outline-secondary"
                              {...(itemErrors.length === 0 ? {} : { 'aria-invalid': true, 'aria-describedby': itemErrors.map(([path]) => `${id}-${path}`).join(' ') })}
                              onClick={() => { setChild({ index: i, model: item.model }); }}>{t('blockForm.edit')}</button>
                      <button type="button" className="btn btn-sm btn-link" disabled={i === 0}
                              onClick={() => { move(i, i - 1); }}>{t('blockForm.up')}</button>
                      <button type="button" className="btn btn-sm btn-link" disabled={i === model.items.length - 1}
                              onClick={() => { move(i, i + 1); }}>{t('blockForm.down')}</button>
                      <button type="button" className="btn btn-sm btn-link"
                              onClick={() => { remove(i); }}>{t('blockForm.remove')}</button>
                      {itemErrors.map(([path, message]) => (
                        <span key={path} id={`${id}-${path}`} className="invalid-feedback d-block w-100">
                          {`${t(`${labelPrefix(item.model.name)}${path.slice(path.lastIndexOf('.') + 1)}`)}: ${message}`}
                        </span>
                      ))}
                    </li>
                  );
                })}
              </ol>
              {errors['items'] === undefined ? null : <div id={`${id}-items-error`} className="invalid-feedback d-block">{errors['items']}</div>}
              {hasTextBetween(model) ? (
                <div className="block-form-between alert alert-warning py-2 d-flex flex-wrap align-items-center gap-2">
                  <span className="flex-grow-1">{t('blockForm.between.notice')}</span>
                  <button type="button" className="btn btn-sm btn-outline-secondary" onClick={removeTextBetween}>
                    {t('blockForm.between.remove')}
                  </button>
                </div>
              ) : null}
              <button type="button" className="btn btn-sm btn-outline-secondary"
                      {...(errors['items'] === undefined ? {} : { 'aria-invalid': true, 'aria-describedby': `${id}-items-error` })}
                      onClick={() => { setChild({ index: model.items.length, model: emptyModel(childName) }); }}>
                {t('blockForm.addChild', childLabel)}
              </button>
            </div>
          )}
        </form>
      </FormDialog>
      {chooser === null ? null : (
        <MediaChooser handle={handle} kinds={chooserKindOf(chooser.block, chooser.field)} onCancel={() => { setChooser(null); }}
                      onSelect={(choice) => {
                        setNames((n) => ({ ...n, [choice.id]: choice.name }));
                        setValue(chooser.field.name, choice.id);
                        setChooser(null);
                      }} />
      )}
      {child === null ? null : (
        <BlockForm handle={handle} model={child.model}
                   title={child.index < model.items.length ? undefined : t('blockForm.addChild', childLabel)}
                   onSave={(saved) => { saveChild(child.index, saved); return undefined; }} onCancel={() => { setChild(null); }} />
      )}
    </>
  );
}

/** A media field: the chosen file's name (or its id, when the library cannot name it), Choose or Change, and Remove. */
function MediaField({ handle, id, label, value, knownName, invalid, hint, onChoose, onRemove }: {
  handle: string; id: string; label: string; value: string; knownName: string | undefined; invalid: boolean; hint: string | null;
  onChoose: () => void; onRemove: () => void;
}) {
  const t = useT();
  return (
    <div role="group" aria-labelledby={`${id}-label`} className="block-media"
         {...(hint === null ? {} : { 'aria-describedby': `${id}-hint` })}>
      <p className="form-label mb-1" id={`${id}-label`}>{label}</p>
      <div className="d-flex flex-wrap align-items-center gap-2">
        {value === '' ? null : (
          <span className="block-media-name">{knownName ?? <FileName handle={handle} id={value} />}</span>
        )}
        <button type="button" className="btn btn-sm btn-outline-secondary" onClick={onChoose}
                {...(invalid ? { 'aria-invalid': true, 'aria-describedby': `${id}-error` } : {})}>
          {t(value === '' ? 'blockForm.media.choose' : 'blockForm.media.change')}
        </button>
        {value === '' ? null : (
          <button type="button" className="btn btn-sm btn-link" onClick={onRemove}>{t('blockForm.media.remove')}</button>
        )}
      </div>
      {hint === null ? null : <div id={`${id}-hint`} className="form-text">{hint}</div>}
    </div>
  );
}

/** A file named by id in the text: its library name once read, the id until then or when it is gone. */
function FileName({ handle, id }: { handle: string; id: string }) {
  const file = useMediaFile(handle, id);
  return <>{file.data?.name ?? id}</>;
}
