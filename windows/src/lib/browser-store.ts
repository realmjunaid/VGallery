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

export function pushHistory(title: string, url: string): BrowserLink[] {
  if (!url || isNtp(url)) return loadHistory();
  const list = loadHistory().filter((h) => h.url !== url);
  list.unshift({ id: uid("hi"), title: title || hostOf(url), url, visitedAt: Date.now() });
  writeList(HISTORY_KEY, list.slice(0, 200));
  return list.slice(0, 200);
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

export function resolveOmnibox(input: string): string {
  const raw = input.trim();
  if (!raw) return "about:blank";
  if (isNtp(raw)) return "about:blank";
  if (/^https?:\/\//i.test(raw)) return raw;
  if (/\s/.test(raw) || !raw.includes(".")) {
    return `https://www.google.com/search?q=${encodeURIComponent(raw)}`;
  }
  return `https://${raw}`;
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
