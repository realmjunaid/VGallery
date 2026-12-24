/** Bookmarks, history, and NTP shortcuts — localStorage, Android-shaped. */

export interface BrowserLink {
  id: string;
  title: string;
  url: string;
  createdAt?: number;
  visitedAt?: number;
}

const BOOKMARKS_KEY = "vgallery.browser.bookmarks.v1";
const HISTORY_KEY = "vgallery.browser.history.v1";
const SHORTCUTS_KEY = "vgallery.browser.shortcuts.v1";

const DEFAULT_SHORTCUTS: BrowserLink[] = [
  { id: "sc-yt", title: "YouTube", url: "https://www.youtube.com" },
  { id: "sc-google", title: "Google", url: "https://www.google.com" },
  { id: "sc-wiki", title: "Wikipedia", url: "https://www.wikipedia.org" },
  { id: "sc-reddit", title: "Reddit", url: "https://www.reddit.com" },
];

function readList(key: string): BrowserLink[] {
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return [];
    const parsed = JSON.parse(raw) as BrowserLink[];
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

function writeList(key: string, list: BrowserLink[]): void {
  localStorage.setItem(key, JSON.stringify(list));
}

function uid(prefix: string): string {
  return `${prefix}-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 7)}`;
}

export function loadBookmarks(): BrowserLink[] {
  return readList(BOOKMARKS_KEY);
}

export function saveBookmarks(list: BrowserLink[]): void {
  writeList(BOOKMARKS_KEY, list.slice(0, 100));
}

export function addBookmark(title: string, url: string): BrowserLink[] {
  const list = loadBookmarks().filter((b) => b.url !== url);
  list.unshift({ id: uid("bm"), title: title || hostOf(url), url, createdAt: Date.now() });
  saveBookmarks(list);
  return list;
}

export function removeBookmark(id: string): BrowserLink[] {
  const list = loadBookmarks().filter((b) => b.id !== id);
  saveBookmarks(list);
  return list;
}

export function loadHistory(): BrowserLink[] {
  return readList(HISTORY_KEY);
}

/** Followed links are recorded too, so this holds more than the typed addresses it once did. */
const HISTORY_LIMIT = 500;

export function pushHistory(title: string, url: string): BrowserLink[] {
  if (!/^https?:/i.test(url)) return loadHistory();
  const list = loadHistory().filter((h) => h.url !== url);
  list.unshift({ id: uid("hi"), title: title || hostOf(url), url, visitedAt: Date.now() });
  const kept = list.slice(0, HISTORY_LIMIT);
  try {
    writeList(HISTORY_KEY, kept);
  } catch {
    // Storage full: browsing must go on without this entry.
  }
  return kept;
}

export function removeHistory(id: string): void {
  writeList(HISTORY_KEY, loadHistory().filter((h) => h.id !== id));
}

export function clearHistory(): void {
  writeList(HISTORY_KEY, []);
}

export function loadShortcuts(): BrowserLink[] {
  const raw = localStorage.getItem(SHORTCUTS_KEY);
  if (raw === null) {
    writeList(SHORTCUTS_KEY, DEFAULT_SHORTCUTS);
    return [...DEFAULT_SHORTCUTS];
  }
  try {
    const parsed = JSON.parse(raw) as BrowserLink[];
    return Array.isArray(parsed) ? parsed.slice(0, 7) : [...DEFAULT_SHORTCUTS];
  } catch {
    return [...DEFAULT_SHORTCUTS];
  }
}

export function saveShortcuts(list: BrowserLink[]): void {
  writeList(SHORTCUTS_KEY, list.slice(0, 7));
}

export function addShortcut(title: string, url: string): BrowserLink[] {
  const list = loadShortcuts();
  if (list.length >= 7) return list;
  list.push({ id: uid("sc"), title: title || hostOf(url), url });
  saveShortcuts(list);
  return list;
}

export function removeShortcut(id: string): BrowserLink[] {
  const list = loadShortcuts().filter((s) => s.id !== id);
  saveShortcuts(list);
  return list;
}

export function isNtp(url: string): boolean {
  const u = url.trim().toLowerCase();
  return (
    u === "" ||
    u === "about:blank" ||
    u.startsWith("about:blank#") ||
    u === "chrome://newtab" ||
    u === "chrome://new-tab-page"
  );
}

// --- search engines --------------------------------------------------------

export interface SearchEngine {
  id: string;
  name: string;
  /** `%s` is replaced by the encoded query. */
  url: string;
}

export const SEARCH_ENGINES: SearchEngine[] = [
  { id: "google", name: "Google", url: "https://www.google.com/search?q=%s" },
  { id: "duckduckgo", name: "DuckDuckGo", url: "https://duckduckgo.com/?q=%s" },
  { id: "bing", name: "Bing", url: "https://www.bing.com/search?q=%s" },
  { id: "brave", name: "Brave", url: "https://search.brave.com/search?q=%s" },
  { id: "startpage", name: "Startpage", url: "https://www.startpage.com/do/search?q=%s" },
];

const ENGINE_KEY = "vgallery.browser.engine.v1";

export function currentEngine(): SearchEngine {
  const id = localStorage.getItem(ENGINE_KEY);
  return SEARCH_ENGINES.find((engine) => engine.id === id) ?? SEARCH_ENGINES[0];
}

export function setEngine(id: string): SearchEngine {
  const engine = SEARCH_ENGINES.find((entry) => entry.id === id) ?? SEARCH_ENGINES[0];
  localStorage.setItem(ENGINE_KEY, engine.id);
  return engine;
}

export function searchUrl(query: string): string {
  return currentEngine().url.replace("%s", encodeURIComponent(query));
}

export function resolveOmnibox(input: string): string {
  const raw = input.trim();
  if (!raw) return "about:blank";
  if (isNtp(raw)) return "about:blank";
  if (/^https?:\/\//i.test(raw)) return raw;
  if (/^(localhost|\d{1,3}(\.\d{1,3}){3})(:\d+)?(\/|$)/i.test(raw)) return `http://${raw}`;
  if (/\s/.test(raw) || !raw.includes(".")) return searchUrl(raw);
  return `https://${raw}`;
}

// --- omnibox suggestions ---------------------------------------------------

export interface Suggestion {
  title: string;
  url: string;
  source: "bookmark" | "history";
}

/**
 * Bookmarks and history matched on title or address. Addresses that start with
 * the typed text come first ("you" finds youtube.com before a page about you).
 */
export function suggest(query: string, limit = 6): Suggestion[] {
  const q = query.trim().toLowerCase();
  if (q.length < 1) return [];
  const bare = (url: string) => url.toLowerCase().replace(/^https?:\/\/(www\.)?/, "");
  const typed = bare(q);
  const seen = new Set<string>();
  const starts: Suggestion[] = [];
  const others: Suggestion[] = [];
  const take = (list: BrowserLink[], source: Suggestion["source"]) => {
    for (const entry of list) {
      const address = bare(entry.url).replace(/\/$/, "");
      if (seen.has(address)) continue;
      const first = typed !== "" && address.startsWith(typed);
      if (!first && !entry.url.toLowerCase().includes(q) && !entry.title.toLowerCase().includes(q)) continue;
      seen.add(address);
      (first ? starts : others).push({ title: entry.title || hostOf(entry.url), url: entry.url, source });
    }
  };
  take(loadBookmarks(), "bookmark");
  take(loadHistory(), "history");
  return [...starts, ...others].slice(0, limit);
}

export function searchLinks(list: BrowserLink[], query: string): BrowserLink[] {
  const q = query.trim().toLowerCase();
  if (!q) return list;
  return list.filter((entry) => entry.title.toLowerCase().includes(q) || entry.url.toLowerCase().includes(q));
}

// --- session restore and per-site zoom -------------------------------------

export interface SavedTab {
  id: string;
  url: string;
  title: string;
  mobile?: boolean;
}

const SESSION_KEY = "vgallery.browser.session.v1";
const ZOOM_KEY = "vgallery.browser.zoom.v1";

export function saveSession(tabs: SavedTab[], activeId: string | null): void {
  try {
    localStorage.setItem(SESSION_KEY, JSON.stringify({ tabs: tabs.slice(0, 40), activeId }));
  } catch {
    // Storage full or unavailable: restoring is a convenience, never a requirement.
  }
}

export function loadSession(): { tabs: SavedTab[]; activeId: string | null } | null {
  try {
    const raw = localStorage.getItem(SESSION_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as { tabs?: SavedTab[]; activeId?: string | null };
    const tabs = Array.isArray(parsed.tabs)
      ? parsed.tabs.filter((tab) => tab && typeof tab.id === "string" && typeof tab.url === "string")
      : [];
    return tabs.length ? { tabs, activeId: parsed.activeId ?? null } : null;
  } catch {
    return null;
  }
}

function readZoom(): Record<string, number> {
  try {
    const parsed = JSON.parse(localStorage.getItem(ZOOM_KEY) || "{}") as Record<string, number>;
    return parsed && typeof parsed === "object" ? parsed : {};
  } catch {
    return {};
  }
}

export const ZOOM_STEPS = [0.5, 0.67, 0.75, 0.8, 0.9, 1, 1.1, 1.25, 1.5, 1.75, 2, 2.5, 3];

export function zoomFor(url: string): number {
  return readZoom()[hostOf(url)] ?? 1;
}

export function setZoomFor(url: string, factor: number): void {
  const map = readZoom();
  if (Math.abs(factor - 1) < 0.001) delete map[hostOf(url)];
  else map[hostOf(url)] = factor;
  localStorage.setItem(ZOOM_KEY, JSON.stringify(map));
}

export function stepZoom(current: number, direction: 1 | -1): number {
  const index = ZOOM_STEPS.findIndex((step) => step >= current - 0.001);
  const base = index === -1 ? ZOOM_STEPS.length - 1 : index;
  const next = Math.min(ZOOM_STEPS.length - 1, Math.max(0, base + direction));
  return ZOOM_STEPS[next];
}

export function hostOf(url: string): string {
  try {
    return new URL(url).host || url;
  } catch {
    return url;
  }
}

export function faviconUrl(url: string): string {
  try {
    const host = new URL(url).hostname;
    return `https://www.google.com/s2/favicons?domain=${encodeURIComponent(host)}&sz=64`;
  } catch {
    return "";
  }
}

export function exportBrowserData(): {
  browserBookmarksJson: string;
  browserHistoryJson: string;
  browserHomeShortcutsJson: string;
} {
  return {
    browserBookmarksJson: JSON.stringify(loadBookmarks()),
    browserHistoryJson: JSON.stringify(loadHistory()),
    browserHomeShortcutsJson: JSON.stringify(loadShortcuts()),
  };
}

export function importBrowserData(data: {
  browserBookmarksJson?: string;
  browserHistoryJson?: string;
  browserHomeShortcutsJson?: string;
}): void {
  if (typeof data.browserBookmarksJson === "string") {
    localStorage.setItem(BOOKMARKS_KEY, data.browserBookmarksJson);
  }
  if (typeof data.browserHistoryJson === "string") {
    localStorage.setItem(HISTORY_KEY, data.browserHistoryJson);
  }
  if (typeof data.browserHomeShortcutsJson === "string") {
    localStorage.setItem(SHORTCUTS_KEY, data.browserHomeShortcutsJson);
  }
}
