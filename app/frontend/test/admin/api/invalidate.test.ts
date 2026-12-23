import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { QueryClient } from '@tanstack/react-query';
import {
  invalidateAgent, invalidateComments, invalidateCounts, invalidateEntries, invalidateMedia, invalidateMemberships, invalidatePages, invalidateRedirects, invalidateSiteTokens, invalidateWeblogList, invalidateCategories, invalidateBusinesses, invalidateUsers
} from '../../../src/admin/api/invalidate';

function spied() {
  const qc = new QueryClient();
  const keys: unknown[][] = [];
  qc.invalidateQueries = ((filters: { queryKey: unknown[] }) => { keys.push(filters.queryKey); return Promise.resolve(); }) as never;
  return { qc, keys };
}

describe('cache invalidation helpers (spec 2.3)', () => {
  it('an entry write drops the entries lists, the trash, the tag suggestions and the counts', async () => {
    const { qc, keys } = spied();
    await invalidateEntries(qc, 'alpha');
    expect(keys).toEqual([['entries', 'alpha'], ['tags', 'alpha'], ['me', 'weblogs']]);
  });

  it('a page write drops the page list, the page pickers and the weblog record (the server clears a front or privacy page it unpublishes)', async () => {
    const { qc, keys } = spied();
    await invalidatePages(qc, 'alpha');
    expect(keys).toEqual([['pages', 'alpha'], ['weblogPages', 'alpha'], ['weblog', 'alpha'], ['menu', 'alpha']]);
  });

  it('a category delete drops the categories and the menu rows the database cascades away', async () => {
    const { qc, keys } = spied();
    await invalidateCategories(qc, 'alpha');
    expect(keys).toEqual([['categories', 'alpha'], ['menu', 'alpha']]);
  });

  it('businesses and users also drop the pickers and counts that read them', async () => {
    const { qc, keys } = spied();
    await invalidateBusinesses(qc);
    await invalidateUsers(qc);
    expect(keys).toEqual([['admin', 'businesses'], ['weblogBusinesses'], ['accounts'], ['admin', 'accountCount']]);
  });

  it('memberships, agents and tokens also drop the accounts overview; memberships the caller\'s own weblogs too', async () => {
    const { qc, keys } = spied();
    await invalidateMemberships(qc);
    await invalidateAgent(qc, 'bot');
    await invalidateSiteTokens(qc);
    expect(keys).toEqual([['userWeblogs'], ['accounts'], ['me'], ['agent', 'bot'], ['accounts'], ['siteTokens'], ['accounts']]);
  });

  it('the list of all weblogs is the one the site pickers read, and every blog\'s list of related-blog choices', async () => {
    const { qc, keys } = spied();
    await invalidateWeblogList(qc);
    expect(keys).toEqual([['admin', 'weblogs'], ['relatedBlogCandidates']]);
  });

  it('media, comments and counts have their own helper', async () => {
    const { qc, keys } = spied();
    await invalidateMedia(qc, 'alpha');
    await invalidateComments(qc, 'alpha');
    await invalidateCounts(qc);
    expect(keys).toEqual([['media', 'alpha'], ['weblog', 'alpha'], ['commentQueue'], ['comments', 'alpha'], ['me', 'weblogs'], ['me', 'weblogs']]);
  });
});

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    return statSync(path).isDirectory() ? sources(path) : /\.tsx?$/.test(name) ? [path] : [];
  });
}

describe('inline invalidation', () => {
  it('no screen or hook writes a query key to invalidateQueries itself: api/invalidate.ts owns the keys', () => {
    const offenders = sources('src/admin')
      .filter((path) => !path.endsWith('api/invalidate.ts') && readFileSync(path, 'utf8').includes('invalidateQueries'));
    expect(offenders).toEqual([]);
  });
});

describe('redirects', () => {
  it('a redirect write drops the weblog\'s redirect list', async () => {
    const { qc, keys } = spied();
    await invalidateRedirects(qc, 'alpha');
    expect(keys).toEqual([['redirects', 'alpha']]);
  });
});
