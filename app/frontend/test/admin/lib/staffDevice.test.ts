import { browserStorage, countsMyVisits, markStaffDevice, setCountMyVisits, UMAMI_DISABLED } from '../../../src/admin/lib/staffDevice';

/* A signed-in browser stops counting itself (SA-42): Umami's tracker sends
   nothing while localStorage['umami.disabled'] is set on the blog's origin,
   which is the admin's origin too. */

/** A storage whose every call throws, as a browser with storage blocked has. */
const blocked = {
  getItem() { throw new Error('denied'); },
  setItem() { throw new Error('denied'); },
  removeItem() { throw new Error('denied'); }
} as unknown as Storage;

beforeEach(() => { window.localStorage.clear(); });

describe('staffDevice', () => {
  it('uses the key the Umami tracker honours', () => {
    expect(UMAMI_DISABLED).toBe('umami.disabled');
  });

  it('marks a signed-in browser as staff, so the tracker sends nothing', () => {
    markStaffDevice(window.localStorage);
    expect(window.localStorage.getItem('umami.disabled')).toBe('1');
    expect(countsMyVisits(window.localStorage)).toBe(false);
  });

  it('leaves alone a browser whose user chose to count their visits', () => {
    setCountMyVisits(window.localStorage, true);
    markStaffDevice(window.localStorage);
    expect(window.localStorage.getItem('umami.disabled')).toBeNull();
    expect(countsMyVisits(window.localStorage)).toBe(true);
  });

  it('switches counting on and back off', () => {
    markStaffDevice(window.localStorage);
    setCountMyVisits(window.localStorage, true);
    expect(window.localStorage.getItem('umami.disabled')).toBeNull();
    setCountMyVisits(window.localStorage, false);
    expect(window.localStorage.getItem('umami.disabled')).toBe('1');
    expect(countsMyVisits(window.localStorage)).toBe(false);
  });

  it('says whether the choice was stored (spec 2.6)', () => {
    expect(setCountMyVisits(window.localStorage, true)).toBe(true);
    expect(setCountMyVisits(blocked, true)).toBe(false);
    expect(setCountMyVisits(null, false)).toBe(false);
  });

  it('never breaks the app when storage is blocked or absent', () => {
    expect(() => { markStaffDevice(blocked); }).not.toThrow();
    expect(() => { setCountMyVisits(blocked, true); }).not.toThrow();
    expect(countsMyVisits(blocked)).toBe(false);
    expect(() => { markStaffDevice(null); }).not.toThrow();
    expect(countsMyVisits(null)).toBe(false);
  });

  it('finds the window\'s storage, or none where reading it throws', () => {
    expect(browserStorage(window)).toBe(window.localStorage);
    expect(browserStorage(null)).toBeNull();
    const locked = Object.defineProperty({}, 'localStorage', { get() { throw new Error('SecurityError'); } }) as Window;
    expect(browserStorage(locked)).toBeNull();
  });
});
