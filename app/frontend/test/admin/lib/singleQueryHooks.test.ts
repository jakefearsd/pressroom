import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

const SRC = join(__dirname, '../../../src/admin');
const SHARED = ['useWeblogOptions', 'useAllWeblogs', 'useCategories'];

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    return statSync(path).isDirectory() ? sources(path) : /\.tsx?$/.test(name) ? [path] : [];
  });
}

describe('shared query hooks', () => {
  it.each(SHARED)('%s is exported from exactly one module', (name) => {
    const pattern = new RegExp(`export\\s+(?:async\\s+)?function\\s+${name}\\b|export\\s+const\\s+${name}\\b`);
    const owners = sources(SRC).filter((file) => pattern.test(readFileSync(file, 'utf8')));
    expect(owners).toHaveLength(1);
  });
});
