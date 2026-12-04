import { readFileSync, readdirSync } from 'node:fs';

/** One document the Rich invariants run over. */
export interface CorpusDocument { name: string; text: string; }

const CORPUS_DIR = 'test/admin/editor/rich/corpus';
const BLOCK_FORMS = '../src/test/resources/shortcodes/block-forms.json';

/**
 * Every document the stage's invariants hold for: the post-shaped files under corpus/ (written for the
 * repo, not copied from a site) and each `block-forms.json` text. Later tasks add their fixtures here.
 */
export function loadCorpus(): CorpusDocument[] {
  const posts = readdirSync(CORPUS_DIR).filter((f) => f.endsWith('.md')).sort()
    .map((f) => ({ name: f, text: readFileSync(`${CORPUS_DIR}/${f}`, 'utf8') }));
  const forms = (JSON.parse(readFileSync(BLOCK_FORMS, 'utf8')) as { block: string; text: string }[])
    .map((c, i) => ({ name: `block-forms[${String(i)}] ${c.block}`, text: c.text }));
  return [...posts, ...forms];
}
