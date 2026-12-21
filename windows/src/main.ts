import { open as openFolderDialog } from "@tauri-apps/plugin-dialog";
import { getCurrentWindow } from "@tauri-apps/api/window";
import { listen } from "@tauri-apps/api/event";
import {
  addRoot,
  appInfo,
  emptyTrash,
  listTrash,
  openExternal,
  removeRoot,
  revealInExplorer,
  scanFolder,
  scanLibrary,
  takeLaunchFile,
  trashItems,
  type AppInfo,
  type FolderEntry,
  type Library,
  type MediaItem,
} from "./lib/api";
import { folderStats, groupFolders, sortGroups, sortItems, type FolderGroup } from "./lib/albums";
import { askDialog, animateOut, clear, enterOnce, h, hasOverlay, iconButton, openSheet, toast } from "./lib/dom";
import { formatBytes, formatDate, kindLabel, plural } from "./lib/format";
import { icon, type IconName } from "./lib/icons";
import { applySettings, loadSettings, resolveTheme, saveSettings, watchSystemTheme, type Settings } from "./lib/settings";
import { thumbFor } from "./lib/thumbnails";
import {
  addPathsToTag,
  createTag,
  loadTags,
  parseTagKey,
  removeFolderFromTag,
  setFolderTag,
  tagKey,
  tagOfFolder,
  type TagFolder,
} from "./lib/tags";
import { openBrowserUrl, renderBrowser } from "./views/browser";
import { renderDownloads } from "./views/downloads";
import { openFeed, type FeedHandle } from "./views/feed";
import { renderSettings } from "./views/settings";
import { renderTeleDrive, syncPathsToTeleDrive } from "./views/teldrive";
import { renderTrash } from "./views/trash";
import { initSyncOverlay } from "./lib/sync-overlay";

type Tab = "photos" | "videos" | "teldrive" | "browser" | "downloads";
type LibraryTab = "photos" | "videos";

type View =
  | { name: "home" }
  | { name: "folder"; folder: FolderEntry }
  | { name: "settings" }
  | { name: "trash" };

const app = document.getElementById("app") as HTMLElement;

let settings: Settings = loadSettings();
let library: Library | null = null;
let info: AppInfo | null = null;
let state: View = { name: "home" };
let homeTab: Tab = "browser";
let homeQuery = "";
let selected = new Set<string>();
let currentItems: MediaItem[] = [];
let currentFolderName = "Gallery";
let loading = true;
let loadError: string | null = null;
let trashCount = 0;
let feedHandle: FeedHandle | null = null;
let seenFolders = loadSeen();
let downloadsCleanup: (() => void) | null = null;
let browserCleanup: (() => void) | null = null;
let teldriveCleanup: (() => void) | null = null;
let viewToken = 0;
/** Last rendered place, so a data refresh does not replay the view entrance. */
let lastViewKey: string | null = null;
/** Last dock tab, so only a real tab change pops the active item. */
let lastDockTab: Tab | null = null;
/** Scroll offsets of every scroll container, per view, kept while the app runs. */
const scrollMemory = new Map<string, number[]>();

type NavPlace =
  | { name: "home"; tab: Tab }
  | { name: "folder"; path: string; tab: Tab }
  | { name: "settings" }
  | { name: "trash" }
  | { name: "feed" };

let navIndex = 0;
let navSilent = false;
let suppressFeedHistory = false;
const navStack: NavPlace[] = [{ name: "home", tab: "photos" }];
let feedSession: {
  items: MediaItem[];
  index: number;
  title: string;
  /** Stream items replace the feed's external open; kept across restores. */
  onOpen?: (item: MediaItem) => void;
} | null = null;

const SEEN_KEY = "vgallery.seen.v1";

// ---------------------------------------------------------------------------
// Small helpers
// ---------------------------------------------------------------------------

function loadSeen(): Set<string> {
  try {
    const raw = localStorage.getItem(SEEN_KEY);
    if (raw) return new Set(JSON.parse(raw) as string[]);
  } catch {
    /* ignore a broken value */
  }
  return new Set();
}

function samePlace(left: NavPlace | undefined, right: NavPlace): boolean {
  if (!left || left.name !== right.name) return false;
  if (left.name === "home" && right.name === "home") return left.tab === right.tab;
  if (left.name === "folder" && right.name === "folder") return left.path === right.path && left.tab === right.tab;
  return true;
}

function currentPlace(): NavPlace {
  if (feedHandle) return { name: "feed" };
  if (state.name === "folder") return { name: "folder", path: state.folder.path, tab: homeTab };
  if (state.name === "settings") return { name: "settings" };
  if (state.name === "trash") return { name: "trash" };
  return { name: "home", tab: homeTab };
}

function pushNav(place: NavPlace): void {
  if (navSilent) return;
  if (samePlace(navStack[navIndex], place)) {
    navStack[navIndex] = place;
    history.replaceState({ i: navIndex }, "");
    return;
  }
  navStack.splice(navIndex + 1);
  navStack.push(place);
  navIndex += 1;
  history.pushState({ i: navIndex }, "");
}

function replaceNav(place: NavPlace): void {
  navStack.splice(0, navStack.length, place);
  navIndex = 0;
  history.replaceState({ i: 0 }, "");
}

/** Close a sheet or confirm dialog. Mouse back should dismiss that before leaving the page. */
function closeTopOverlay(): boolean {
  const layers = document.querySelectorAll(".modal-backdrop");
  const top = layers[layers.length - 1];
  if (!top) return false;
  const sheetClose = top.querySelector<HTMLButtonElement>(".sheet-head .icon-btn");
  if (sheetClose) {
    sheetClose.click();
    return true;
  }
  const cancel = top.querySelector<HTMLButtonElement>(".dialog-actions .btn-ghost");
  if (cancel) {
    cancel.click();
    return true;
  }
  return false;
}

function applyPlace(place: NavPlace | undefined): void {
  const target = place ?? { name: "home" as const, tab: homeTab };
  navSilent = true;
  try {
    if (feedHandle && target.name !== "feed") {
      suppressFeedHistory = true;
      feedHandle.destroy();
      suppressFeedHistory = false;
      feedHandle = null;
    }
    if (target.name === "feed") {
      if (!feedHandle && feedSession)
        openViewer(feedSession.items, feedSession.index, feedSession.title, feedSession.onOpen);
      return;
    }
    selected = new Set();
    if (target.name === "folder") {
      homeTab = isLibraryTab(target.tab) ? target.tab : "photos";
      const folder = folderByPath(target.path);
      if (!folder) {
        state = { name: "home" };
      } else {
        state = { name: "folder", folder: { ...folder, items: itemsForTab(folder, homeTab) } };
      }
    } else if (target.name === "settings") {
      state = { name: "settings" };
    } else if (target.name === "trash") {
      state = { name: "trash" };
    } else {
      homeTab = target.tab;
      state = { name: "home" };
    }
    render();
  } finally {
    navSilent = false;
  }
}

function goBack(): void {
  if (closeTopOverlay()) return;
  if (feedHandle) {
    feedHandle.destroy();
    return;
  }
  if (navIndex > 0) history.back();
  else goHome();
}

function goForward(): void {
  if (navIndex < navStack.length - 1) history.forward();
}

function saveSeen(): void {
  try {
    localStorage.setItem(SEEN_KEY, JSON.stringify([...seenFolders]));
  } catch {
    /* storage full: not important */
  }
}

function markSeen(path: string): void {
  if (seenFolders.has(path)) return;
  seenFolders.add(path);
  saveSeen();
}

function isLibraryTab(tab: Tab): tab is LibraryTab {
  return tab === "photos" || tab === "videos";
}

function itemsForTab(folder: FolderEntry, tab: Tab): MediaItem[] {
  if (tab === "photos") return folder.items.filter((item) => item.kind === "image");
  if (tab === "videos") return folder.items.filter((item) => item.kind === "video" || item.kind === "motion");
  return [];
}

function tabFolders(tab: Tab): FolderEntry[] {
  if (!library || !isLibraryTab(tab)) return [];
  return library.folders
    .map((folder) => ({ ...folder, items: itemsForTab(folder, tab) }))
    .filter((folder) => folder.items.length > 0);
}

function itemsForTag(tag: TagFolder, tab: LibraryTab): MediaItem[] {
  if (!library) return [];
  const paths = new Set(tag.mediaPaths);
  const names = new Set(tag.folderNames);
  const seen = new Set<string>();
  const items: MediaItem[] = [];
  for (const folder of library.folders) {
    const named = names.has(folder.name);
    for (const item of itemsForTab(folder, tab)) {
      if (!named && !paths.has(item.path) && !names.has(item.folder)) continue;
      if (seen.has(item.path)) continue;
      seen.add(item.path);
      items.push(item);
    }
  }
  return items;
}

/** A tag shown as a folder card on the library home. */
interface TagCard {
  tag: TagFolder;
  folder: FolderEntry;
  folderCount: number;
}

/** Tags as folder-style cards, scoped to the current library tab. */
function tagCardsForTab(tab: LibraryTab): TagCard[] {
  const all = tabFolders(tab);
  return loadTags().map((tag) => {
    const items = itemsForTag(tag, tab);
    const folderCount = all.filter((folder) => tag.folderNames.includes(folder.name)).length;
    return { tag, folder: { name: tag.name, path: tagKey(tag.id), items }, folderCount };
  });
}

/** Folders that already live inside a tag, so they are not repeated outside. */
function taggedFolderNames(): Set<string> {
  const names = new Set<string>();
  for (const tag of loadTags()) for (const name of tag.folderNames) names.add(name);
  return names;
}

function folderCover(folder: FolderEntry): MediaItem | null {
  if (folder.items.length === 0) return null;
  return sortItems(folder.items, "newest")[0];
}

function viewKey(): string {
  if (state.name === "home") return `home:${homeTab}`;
  if (state.name === "folder") return `folder:${state.folder.path}:${homeTab}`;
  return state.name;
}

function currentContent(): HTMLElement | null {
  return document.getElementById("main-content");
}

/** #main-content plus any nested element that scrolls on its own (lists, panes). */
function scrollers(content: HTMLElement): HTMLElement[] {
  const out: HTMLElement[] = [content];
  for (const el of content.querySelectorAll<HTMLElement>("*")) {
    if (el.scrollHeight <= el.clientHeight && el.scrollTop === 0) continue;
    const oy = getComputedStyle(el).overflowY;
    if (oy === "auto" || oy === "scroll") out.push(el);
  }
  return out;
}

/** Remember where the outgoing view was scrolled to. Call before it is torn down. */
function saveScroll(key: string | null): void {
  if (!key) return;
  const content = currentContent();
  if (!content) return;
  const list = scrollers(content);
  // Only the main scroller is stable across renders; nested ones are matched by order.
  scrollMemory.set(key, list.map((el) => el.scrollTop));
}

/**
 * Put the saved offsets back. Views fill in asynchronously, so keep retrying
 * (clamped by the browser) until the content is tall enough or the user scrolls.
 */
function restoreScroll(): void {
  const content = currentContent();
  if (!content) return;
  const saved = scrollMemory.get(viewKey());
  if (!saved || saved.every((v) => v <= 0)) return;
  const token = viewToken;
  let cancelled = false;
  const stop = (): void => {
    cancelled = true;
    observer.disconnect();
    content.removeEventListener("wheel", stop);
    content.removeEventListener("pointerdown", stop);
    content.removeEventListener("keydown", stop);
  };
  const apply = (): boolean => {
    if (cancelled || token !== viewToken) return true;
    const list = scrollers(content);
    let done = true;
    saved.forEach((top, i) => {
      const el = list[i];
      if (!el || top <= 0) return;
      const max = Math.max(0, el.scrollHeight - el.clientHeight);
      el.scrollTo({ top: Math.min(top, max), behavior: "instant" });
      if (max < top) done = false;
    });
    return done;
  };
  const observer = new MutationObserver(() => {
    if (apply()) stop();
  });
  observer.observe(content, { childList: true, subtree: true });
  content.addEventListener("wheel", stop, { passive: true });
  content.addEventListener("pointerdown", stop, { passive: true });
  content.addEventListener("keydown", stop);
  if (apply()) {
    stop();
    return;
  }
  window.setTimeout(stop, 4000);
}

async function copyText(text: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(text);
    toast("Copied");
  } catch {
    const area = h("textarea", { style: { position: "fixed", opacity: "0" } });
    area.value = text;
    document.body.append(area);
    area.select();
    document.execCommand("copy");
    area.remove();
    toast("Copied");
  }
}

function openFile(path: string): void {
  void openExternal(path).catch((error) => toast(String(error), "error"));
}

/** Upload a copy of these paths to TeleDrive. Local files are left alone. */
async function syncPaths(paths: string[], folder = "/"): Promise<void> {
  if (paths.length === 0) return;
  toast("Syncing to TeleDrive…");
  try {
    await syncPathsToTeleDrive(paths, folder);
    toast(`${paths.length} item(s) synced`);
  } catch (error) {
    toast(String(error), "error");
  }
}

interface ContextMenuEntry {
  label: string;
  icon: IconName;
  action: () => void;
  danger?: boolean;
}

/** Small right-click menu shared by folder cards, grid tiles and list rows. */
let closeContextMenu: (() => void) | null = null;

function showContextMenu(event: MouseEvent, entries: ContextMenuEntry[], info?: string): void {
  closeContextMenu?.();

  const menu = h(
    "div",
    { class: "context-menu", role: "menu" },
    info ? h("div", { class: "context-menu-info" }, info) : null,
    ...entries.map((entry) =>
      h(
        "button",
        {
          class: `context-menu-item ${entry.danger ? "danger-text" : ""}`.trim(),
          type: "button",
          role: "menuitem",
          onclick: () => {
            close();
            entry.action();
          },
        },
        icon(entry.icon, 15),
        entry.label,
      ),
    ),
  );

  const onOutside = (e: Event) => {
    if (!menu.contains(e.target as Node)) close();
  };
  const onKey = (e: KeyboardEvent) => {
    if (e.key === "Escape") {
      e.preventDefault();
      close();
    }
  };
  const close = () => {
    menu.remove();
    document.removeEventListener("pointerdown", onOutside, true);
    document.removeEventListener("keydown", onKey, true);
    if (closeContextMenu === close) closeContextMenu = null;
  };
  closeContextMenu = close;

  // Keep the menu on screen near the pointer.
  menu.style.left = `${Math.min(event.clientX, window.innerWidth - 220)}px`;
  menu.style.top = `${Math.min(event.clientY, window.innerHeight - (entries.length * 34 + 50))}px`;

  document.body.append(menu);
  menu.querySelector<HTMLButtonElement>(".context-menu-item")?.focus({ preventScroll: true });
  document.addEventListener("pointerdown", onOutside, true);
  document.addEventListener("keydown", onKey, true);
}

/** Right-click menu for one photo/video (selection follows it). */
function showItemMenu(event: MouseEvent, item: MediaItem): void {
  selected = new Set([item.id]);
  updateSelection();
  const size = formatBytes(item.size);
  const resolution = item.width > 0 && item.height > 0 ? `${item.width} × ${item.height}` : "";
  showContextMenu(
    event,
    [
      { label: "Sync to TeleDrive", icon: "telegram", action: () => void syncPaths([item.path], `/${item.folder}`) },
      { label: "Add to tag", icon: "bookmark", action: () => addSelectionToTag() },
      { label: "Share", icon: "share", action: () => void shareSelected() },
      { label: "Properties", icon: "info", action: () => showDetails([item]) },
      { label: "Delete", icon: "trash", danger: true, action: () => void deleteSelected() },
    ],
    [kindLabel(item.kind), size, resolution].filter(Boolean).join(" · "),
  );
}

/** Right-click menu for a folder card. */
function showFolderMenu(event: MouseEvent, folder: FolderEntry): void {
  const isTag = parseTagKey(folder.path) !== null;
  const stats = folderStats(folder);
  const isRoot =
    !isTag &&
    (library?.roots.some((root) => root.toLowerCase() === folder.path.toLowerCase()) ?? false);
  const entries: ContextMenuEntry[] = [];
  if (!isTag) {
    entries.push({
      label: "Sync to TeleDrive",
      icon: "telegram",
      action: () => void syncPaths([folder.path], "/"),
    });
  }
  entries.push(
    { label: "Add to tag", icon: "bookmark", action: () => showFolderTagSheet(folder) },
    {
      label: "Share",
      icon: "share",
      action: () => {
        void copyText(folder.path);
        toast("Folder path copied");
      },
    },
    { label: "Properties", icon: "info", action: () => showFolderDetails(folder) },
  );
  if (isRoot) {
    entries.push({
      label: "Remove from library",
      icon: "trash",
      danger: true,
      action: () => {
        void askDialog({
          title: `Remove ${folder.name} from VGallery?`,
          body: h("p", {}, "The folder and its files stay on disk; VGallery just stops scanning it."),
          actions: [
            { label: "Cancel", value: false },
            { label: "Remove", value: true, danger: true, primary: true },
          ],
        }).then((ok) => {
          if (!ok) return;
          void removeRoot(folder.path)
            .then(() => refreshLibrary().then(render))
            .catch((error) => toast(String(error), "error"));
        });
      },
    });
  } else if (!isTag) {
    entries.push({
      label: "Move contents to Trash",
      icon: "trash",
      danger: true,
      action: () => {
        const real = folderByPath(folder.path);
        if (real) void trashMediaItems(real.items);
      },
    });
  }
  showContextMenu(
    event,
    entries,
    `${stats.count} ${plural(stats.count, "item")} · ${formatBytes(stats.size)}`,
  );
}

/** Keep the Windows title bar in step with the in-app palette. */
function syncWindowTheme(): void {
  const theme = resolveTheme(settings.theme);
  void getCurrentWindow().setTheme(theme).catch(() => {
    /* older WebView2 builds may not support theming */
  });
}

// ---------------------------------------------------------------------------
// Library
// ---------------------------------------------------------------------------

async function refreshLibrary(options: { silent?: boolean } = {}): Promise<void> {
  if (!options.silent) {
    loading = true;
    loadError = null;
  }
  try {
    const next = await scanLibrary();
    library = next;
    loading = false;
    loadError = null;
    if (localStorage.getItem(SEEN_KEY) === null) {
      seenFolders = new Set(next.folders.map((folder) => folder.path));
      saveSeen();
    }
    trashCount = (await listTrash().catch(() => [])).length;
  } catch (error) {
    loading = false;
    loadError = String(error);
  }
}

function folderByPath(path: string): FolderEntry | null {
  const tagId = parseTagKey(path);
  if (tagId) {
    const tag = loadTags().find((entry) => entry.id === tagId);
    if (!tag) return null;
    const tab: LibraryTab = isLibraryTab(homeTab) ? homeTab : "photos";
    return { name: tag.name, path: tagKey(tag.id), items: itemsForTag(tag, tab) };
  }
  return library?.folders.find((folder) => folder.path === path) ?? null;
}

function disposeDownloads(): void {
  if (!downloadsCleanup) return;
  const cleanup = downloadsCleanup;
  downloadsCleanup = null;
  cleanup();
}

function disposeBrowser(): void {
  if (!browserCleanup) return;
  const cleanup = browserCleanup;
  browserCleanup = null;
  cleanup();
}

function disposeTeleDrive(): void {
  if (!teldriveCleanup) return;
  const cleanup = teldriveCleanup;
  teldriveCleanup = null;
  cleanup();
}

/** Photos, Videos, Browser, and Downloads share one home place in the history stack. */
function switchHomeTab(tab: Tab): void {
  if (state.name === "home" && homeTab === tab) return;
  homeTab = tab;
  homeQuery = "";
  selected = new Set();
  state = { name: "home" };
  if (!navSilent) {
    navStack[navIndex] = { name: "home", tab: homeTab };
    history.replaceState({ i: navIndex }, "");
  }
  render();
}

async function pickFolder(): Promise<void> {
  try {
    const picked = await openFolderDialog({
      directory: true,
      multiple: false,
      title: "Add a folder to VGallery",
    });
    if (typeof picked !== "string") return;
    const roots = await addRoot(picked);
    if (library) library.roots = roots;
    toast("Folder added");
    await refreshLibrary({ silent: true });
    render();
  } catch (error) {
    toast(String(error), "error");
  }
}

// ---------------------------------------------------------------------------
// Render dispatcher
// ---------------------------------------------------------------------------

function render(): void {
  saveScroll(lastViewKey);
  viewToken += 1;
  const key = viewKey();
  const viewChanged = key !== lastViewKey;
  lastViewKey = key;
  disposeDownloads();
  disposeBrowser();
  disposeTeleDrive();
  clear(app);
  switch (state.name) {
    case "home":
      renderHome();
      break;
    case "folder":
      renderFolder();
      break;
    case "settings":
      void renderSettingsPage();
      break;
    case "trash":
      void renderTrashPage();
      break;
  }
  if (viewChanged) {
    const content = currentContent();
    if (content) {
      // The downloads view hosts a position:fixed FAB, which a transformed
      // ancestor would re-anchor for the length of the animation.
      const fadeOnly = state.name === "home" && !isLibraryTab(homeTab) && homeTab === "downloads";
      content.classList.add(fadeOnly ? "view-enter-fade" : "view-enter");
    }
  }
  restoreScroll();
}

// ---------------------------------------------------------------------------
// Home
// ---------------------------------------------------------------------------

function settingsButton(): HTMLButtonElement {
  return iconButton("settings", "Settings", () => {
    state = { name: "settings" };
    pushNav({ name: "settings" });
    render();
  });
}

function rescanButton(): HTMLButtonElement {
  return iconButton("refresh", "Rescan library", () => {
    void (async () => {
      toast("Scanning your folders…");
      await refreshLibrary();
      render();
    })();
  });
}

function bottomDock(): HTMLElement {
  const changed = lastDockTab !== homeTab;
  lastDockTab = homeTab;
  const item = (name: Tab, label: string, iconName: IconName, active = homeTab === name): HTMLElement =>
    h(
      "button",
      {
        class: `dock-item ${active ? "active" : ""} ${active && changed ? "just-active" : ""}`.trim(),
        type: "button",
        "aria-current": active ? "page" : "false",
        onclick: () => switchHomeTab(name),
      },
      icon(iconName, 22),
      h("span", { class: "dock-label" }, label),
    );

  return h(
    "nav",
    { class: "bottom-dock", "aria-label": "Primary" },
    item("photos", "Local", "photos", isLibraryTab(homeTab)),
    item("teldrive", "TeleDrive", "telegram"),
    item("browser", "Browser", "globe"),
    item("downloads", "Downloads", "download"),
  );
}

function mountBrowser(content: HTMLElement): void {
  const token = viewToken;
  void renderBrowser(content, {
    onOpenDownloads: () => switchHomeTab("downloads"),
  }).then((cleanup) => {
    if (token !== viewToken) {
      cleanup();
      return;
    }
    browserCleanup = cleanup;
  }).catch((error) => {
    toast(String(error), "error");
  });
}

function mountDownloads(content: HTMLElement): void {
  const token = viewToken;
  void renderDownloads(content, {
    onOpenBrowser: (url) => {
      openBrowserUrl(url);
      switchHomeTab("browser");
    },
  }).then((cleanup) => {
    if (token !== viewToken) {
      cleanup();
      return;
    }
    downloadsCleanup = cleanup;
  }).catch((error) => {
    toast(String(error), "error");
  });
}

function mountTeleDrive(content: HTMLElement): void {
  const token = viewToken;
  void renderTeleDrive(content, {
    onOpenMedia: (items, startIndex, title, onOpen) =>
      openViewer(items, startIndex, title, onOpen),
  }).then((cleanup) => {
    if (token !== viewToken) {
      cleanup();
      return;
    }
    teldriveCleanup = cleanup;
  }).catch((error) => {
    toast(String(error), "error");
  });
}

function renderHome(): void {
  const libraryHome = isLibraryTab(homeTab);
  const shell = h("div", { class: "app-shell has-dock" });
  const content = h("main", {
    class: `content home-content${libraryHome ? "" : " utility-content"}`.trim(),
    id: "main-content",
  });

  shell.append(content, bottomDock());
  app.append(shell);

  if (!isLibraryTab(homeTab)) {
    if (homeTab === "browser") mountBrowser(content);
    else if (homeTab === "teldrive") mountTeleDrive(content);
    else mountDownloads(content);
    return;
  }

  if (loading) {
    content.append(loadingState());
    return;
  }
  if (loadError) {
    content.append(
      errorState(loadError, () => {
        void refreshLibrary().then(render);
      }),
    );
    return;
  }

  renderLibraryHome(content, homeTab);
}

function renderLibraryHome(content: HTMLElement, tab: LibraryTab): void {
  const allFolders = tabFolders(tab);
  const tagCards = tagCardsForTab(tab);
  const owned = taggedFolderNames();
  const folders = allFolders.filter((folder) => !owned.has(folder.name));
  const totalSize = folders.reduce((sum, folder) => sum + folderStats(folder).size, 0);
  const totalItems = folders.reduce((sum, folder) => sum + folder.items.length, 0);
  // Stagger only the first screenful; the helper caps the delay at 8 slots.
  let cardSlot = 0;

  const search = h("input", {
    class: "search-input",
    type: "search",
    placeholder: "Search folders",
    value: homeQuery,
    "aria-label": "Search folders",
  }) as HTMLInputElement;
  search.addEventListener("input", () => {
    homeQuery = search.value;
    filterHome();
  });

  const subTabs = h(
    "div",
    { class: "segmented", role: "tablist", "aria-label": "Local media" },
    ...(
      [
        ["photos", "Photos"],
        ["videos", "Videos"],
      ] as const
    ).map(([value, label]) =>
      h(
        "button",
        {
          class: `segment ${tab === value ? "active" : ""}`.trim(),
          type: "button",
          role: "tab",
          "aria-selected": tab === value ? "true" : "false",
          onclick: () => switchHomeTab(value),
        },
        label,
      ),
    ),
  );

  const head = h(
    "div",
    { class: "home-head" },
    h(
      "div",
      { class: "home-title" },
      h("h2", {}, "Local"),
      subTabs,
      h(
        "p",
        {},
        library && library.folders.length > 0
          ? `${totalItems} ${plural(totalItems, "item")} · ${formatBytes(totalSize)} · ${folders.length} ${plural(folders.length, "folder")}`
          : "Your library, folder by folder.",
      ),
    ),
    h(
      "div",
      { class: "home-actions" },
      h(
        "button",
        { class: "btn btn-ghost", type: "button", onclick: () => void pickFolder() },
        icon("plus", 17),
        "Add folder",
      ),
      h("div", { class: "search" }, icon("search", 17), search),
      rescanButton(),
      settingsButton(),
    ),
  );

  const groupsRoot = h("div", { class: "home-groups", id: "home-groups" });
  content.append(head, groupsRoot);

  if (tagCards.length === 0 && folders.length === 0) {
    content.append(emptyLibrary(tab));
    return;
  }

  // Tags sit in the folder grid like any other folder.
  const tagGrid = h("div", { class: "folder-grid" });
  for (const card of tagCards) {
    tagGrid.append(
      folderCard(card.folder, tab, { tagFolderCount: card.folderCount, slot: cardSlot++ }),
    );
  }

  if (folders.length > 0) {
    const allGroups = sortGroups(groupFolders(folders, settings.groupSimilar), "newest");
    if (settings.groupSimilar) {
      if (tagCards.length > 0) groupsRoot.append(tagGrid);
      for (const group of allGroups) {
        const wrapper = h("section", { class: "group-block", dataset: { search: groupSearchText(group) } });
        if (group.folders.length > 1) {
          wrapper.append(
            h(
              "div",
              { class: "group-head" },
              h("h3", { class: "group-title" }, group.title),
              h("span", { class: "group-sub" }, `${group.folders.length} folders`),
            ),
          );
        }
        const grid = h("div", { class: "folder-grid" });
        for (const folder of group.folders) grid.append(folderCard(folder, tab, { slot: cardSlot++ }));
        wrapper.append(grid);
        groupsRoot.append(wrapper);
      }
    } else {
      for (const folder of allGroups.flatMap((group) => group.folders)) {
        tagGrid.append(folderCard(folder, tab, { slot: cardSlot++ }));
      }
      groupsRoot.append(tagGrid);
    }
  } else {
    groupsRoot.append(tagGrid);
  }

  const noMatch = h("div", { class: "empty-state compact hidden", id: "no-match" }, icon("search", 34), h("h2", {}, "No folders match"), h("p", {}, "Try another name."));
  content.append(noMatch);

  filterHome();
}

function groupSearchText(group: FolderGroup): string {
  return `${group.title} ${group.folders.map((folder) => folder.name).join(" ")}`.toLowerCase();
}

function filterHome(): void {
  const query = homeQuery.trim().toLowerCase();
  const cards = document.querySelectorAll<HTMLElement>(".folder-card");
  let visible = 0;
  for (const card of cards) {
    const match = query === "" || (card.dataset.search ?? "").includes(query);
    card.classList.toggle("hidden", !match);
    if (match) visible += 1;
  }
  // A grouped block disappears with its last matching card, but groups that
  // only hold a tag shortcut stay put unless the search is active.
  for (const group of document.querySelectorAll<HTMLElement>(".group-block")) {
    const any = group.querySelector(".folder-card:not(.hidden)") !== null;
    group.classList.toggle("hidden", query !== "" && !any);
  }
  document.getElementById("no-match")?.classList.toggle("hidden", visible !== 0 || query === "");
}

function folderCard(
  folder: FolderEntry,
  tab: LibraryTab,
  options: { tagFolderCount?: number; slot?: number } = {},
): HTMLElement {
  const stats = folderStats(folder);
  const cover = folderCover(folder);
  const isTag = parseTagKey(folder.path) !== null;
  const isNew = !isTag && !seenFolders.has(folder.path);
  const owner = isTag ? null : tagOfFolder(folder.name);

  const coverWrap = h("div", { class: "folder-cover" });
  if (cover) {
    const thumb = thumbFor(cover, 640);
    // The cover keeps the photo's own colours; a soft gradient sits behind it.
    if (cover.kind !== "image") coverWrap.classList.add("has-motion");
    coverWrap.append(thumb);
  } else {
    coverWrap.classList.add("is-fallback");
  }

  if (isNew) coverWrap.append(h("span", { class: "new-dot", title: "New folder" }));

  if (cover?.kind === "video") {
    coverWrap.append(h("span", { class: "cover-play" }, icon("play", 18)));
  }

  // Top-right shortcut: file this folder inside a tag (Chrome-style quick action).
  if (isTag) {
    coverWrap.append(
      h("span", { class: "folder-tag-badge", title: "Tag folder" }, icon("bookmark", 13)),
    );
  } else {
    coverWrap.append(
      h(
        "button",
        {
          class: `folder-tag-btn${owner ? " active" : ""}`.trim(),
          type: "button",
          title: owner ? `In tag: ${owner.name} — change` : "Add folder to tag",
          "aria-label": owner ? `Folder in tag ${owner.name}` : `Add ${folder.name} to a tag`,
          onclick: (event: MouseEvent) => {
            event.stopPropagation();
            showFolderTagSheet(folder);
          },
        },
        icon("bookmark", 15),
      ),
    );
  }

  const folderCount = options.tagFolderCount ?? 0;
  const meta = isTag
    ? `${folderCount} ${plural(folderCount, "folder")} · ${stats.count} ${plural(stats.count, "item")}`
    : owner
      ? `${owner.name} · ${stats.count} ${plural(stats.count, "item")}`
      : `${stats.count} ${plural(stats.count, "item")} · ${formatBytes(stats.size)}`;

  const card = h(
    "article",
    {
      class: `folder-card${isTag ? " tag-card" : ""}`,
      tabindex: "0",
      role: "button",
      dataset: { search: folder.name.toLowerCase() },
      onclick: () => openFolder(folder, tab),
      oncontextmenu: isTag
        ? undefined
        : (event: MouseEvent) => {
            event.preventDefault();
            event.stopPropagation();
            showFolderMenu(event, folder);
          },
      onkeydown: (event: KeyboardEvent) => {
        if (event.key === "Enter" || event.key === " ") {
          event.preventDefault();
          openFolder(folder, tab);
        }
      },
    },
    coverWrap,
    h(
      "div",
      { class: "folder-meta" },
      h("h3", { title: folder.name }, folder.name),
      h("p", {}, meta),
    ),
  );
  return enterOnce(card, `folder:${folder.path}`, options.slot ?? 0);
}

/** Sheet that files one folder inside a tag (or takes it back out). */
function showFolderTagSheet(folder: FolderEntry): void {
  openSheet("Add folder to tag", (close) => {
    const tags = loadTags();
    const owner = tags.find((tag) => tag.folderNames.includes(folder.name));
    const list = h("div", { class: "sheet-actions" });

    if (tags.length === 0) {
      list.append(
        h("p", { class: "sheet-note" }, `No tags yet. Name one below and “${folder.name}” will live inside it.`),
      );
    }

    for (const tag of tags) {
      const on = tag.id === owner?.id;
      list.append(
        h(
          "button",
          {
            class: `btn btn-ghost tag-option${on ? " is-on" : ""}`.trim(),
            type: "button",
            onclick: () => {
              if (on) {
                removeFolderFromTag(tag.id, folder.name);
                toast(`Removed from ${tag.name}`);
              } else {
                setFolderTag(tag.id, folder.name);
                toast(`Moved into ${tag.name}`);
              }
              close();
              render();
            },
          },
          icon(on ? "check" : "bookmark", 17),
          h("span", { class: "tag-option-name" }, tag.name),
          on ? h("span", { class: "tag-option-note" }, "click to remove") : null,
        ),
      );
    }

    const input = h("input", {
      class: "search-input",
      type: "text",
      placeholder: "New tag name",
      "aria-label": "New tag name",
    }) as HTMLInputElement;

    const create = () => {
      const name = input.value.trim();
      if (!name) {
        toast("Name the tag first.");
        return;
      }
      const before = new Set(loadTags().map((tag) => tag.id));
      const created = createTag(name).find((tag) => !before.has(tag.id));
      if (!created) return;
      setFolderTag(created.id, folder.name);
      toast(`Moved into ${created.name}`);
      close();
      render();
    };
    input.addEventListener("keydown", (event) => {
      if (event.key === "Enter") {
        event.preventDefault();
        create();
      }
    });

    return h(
      "div",
      { class: "sheet-body" },
      h(
        "p",
        { class: "sheet-note" },
        `“${folder.name}” will live inside the tag instead of the folder list.`,
      ),
      list,
      h(
        "div",
        { class: "sheet-actions" },
        h("div", { class: "search", style: { flex: "1 1 180px", marginLeft: "0" } }, input),
        h("button", { class: "btn btn-primary", type: "button", onclick: create }, icon("plus", 16), "Create tag"),
      ),
    );
  });
}

function openFolder(folder: FolderEntry, tab: LibraryTab): void {
  if (!parseTagKey(folder.path)) markSeen(folder.path);
  const items = itemsForTab(folder, tab);
  if (items.length === 0) {
    toast("That folder has nothing to show yet.");
    return;
  }
  selected = new Set();
  state = { name: "folder", folder: { ...folder, items } };
  pushNav({ name: "folder", path: folder.path, tab });
  render();
}

function loadingState(): HTMLElement {
  const grid = h("div", { class: "folder-grid skeleton-grid" });
  for (let i = 0; i < 8; i += 1) grid.append(h("div", { class: "skeleton-card" }));
  return h(
    "div",
    { class: "home-loading" },
    h("div", { class: "loading-line" }, h("span", { class: "spinner" }), "Reading your library…"),
    grid,
  );
}

function errorState(message: string, retry: () => void): HTMLElement {
  return h(
    "div",
    { class: "empty-state" },
    icon("info", 40),
    h("h2", {}, "Could not read the library"),
    h("p", {}, message),
    h("button", { class: "btn btn-primary", type: "button", onclick: retry }, "Try again"),
  );
}

function emptyLibrary(tab: LibraryTab): HTMLElement {
  const otherTab: LibraryTab = tab === "photos" ? "videos" : "photos";
  const hasAnything = (library?.totalCount ?? 0) > 0;
  return h(
    "div",
    { class: "empty-state", id: "empty-library" },
    icon(tab === "photos" ? "photos" : "videos", 42),
    h("h2", {}, tab === "photos" ? "No photos yet" : "No videos yet"),
    h(
      "p",
      {},
      hasAnything
        ? `There are no ${tab} in your folders yet. Switch to ${otherTab === "photos" ? "Photos" : "Videos"}, or add another folder.`
        : "Add a folder and VGallery will lay it out like a reel.",
    ),
    h(
      "div",
      { class: "inline-actions" },
      hasAnything
        ? h(
            "button",
            {
              class: "btn btn-ghost",
              type: "button",
              onclick: () => switchHomeTab(otherTab),
            },
            icon(otherTab === "photos" ? "photos" : "videos", 17),
            otherTab === "photos" ? "Open Photos" : "Open Videos",
          )
        : h("button", { class: "btn btn-primary", type: "button", onclick: () => void pickFolder() }, icon("plus", 17), "Add folder"),
      h("button", { class: "btn btn-ghost", type: "button", onclick: () => { state = { name: "settings" }; pushNav({ name: "settings" }); render(); } }, icon("settings", 16), "Settings"),
    ),
  );
}

// ---------------------------------------------------------------------------
// Folder view
// ---------------------------------------------------------------------------

function renderFolder(): void {
  const active = state;
  if (active.name !== "folder") {
    state = { name: "home" };
    render();
    return;
  }
  const folder = folderByPath(active.folder.path);
  if (!folder) {
    state = { name: "home" };
    render();
    return;
  }
  const items = sortItems(itemsForTab(folder, homeTab), settings.sort);
  currentItems = items;
  currentFolderName = folder.name;

  // A tag opens like a folder, but shows the folders filed inside it.
  const tagId = parseTagKey(folder.path);
  if (tagId) {
    renderTagFolder(tagId, folder, items, isLibraryTab(homeTab) ? homeTab : "photos");
    return;
  }

  const stats = folderStats({ ...folder, items });

  const sortSelect = h(
    "select",
    {
      class: "select",
      "aria-label": "Sort items",
      onchange: (event: Event) => {
        settings.sort = (event.target as HTMLSelectElement).value as "newest" | "name";
        saveSettings(settings);
        render();
      },
    },
    h("option", { value: "name" }, "Name A–Z"),
    h("option", { value: "newest" }, "Newest first"),
  ) as HTMLSelectElement;
  sortSelect.value = settings.sort;

  const gridButton = h(
    "button",
    {
      class: `icon-btn ${settings.folderView === "grid" ? "is-active" : ""}`.trim(),
      type: "button",
      title: "Grid view",
      "aria-label": "Grid view",
      onclick: () => {
        settings.folderView = "grid";
        saveSettings(settings);
        render();
      },
    },
    icon("grid", 17),
  );
  const listButton = h(
    "button",
    {
      class: `icon-btn ${settings.folderView === "list" ? "is-active" : ""}`.trim(),
      type: "button",
      title: "List view",
      "aria-label": "List view",
      onclick: () => {
        settings.folderView = "list";
        saveSettings(settings);
        render();
      },
    },
    icon("list", 17),
  );

  const head = h(
    "header",
    { class: "folder-head" },
    iconButton("back", "Back to library", () => goBack()),
    h(
      "div",
      { class: "folder-heading" },
      h("h1", { title: folder.name }, folder.name),
      h(
        "p",
        {},
        `${stats.count} ${plural(stats.count, "item")} · ${formatBytes(stats.size)}`,
      ),
    ),
    h("div", { class: "head-spacer" }),
    h("div", { class: "view-switch" }, gridButton, listButton),
    sortSelect,
  );

  const content = h("main", { class: "content folder-content", id: "main-content" });
  const shell = h("div", { class: "app-shell" }, head, content);

  const itemsWrap = h("div", { class: settings.folderView === "grid" ? "media-grid" : "media-list" });
  if (items.length === 0) {
    content.append(
      h(
        "div",
        { class: "empty-state compact" },
        icon(homeTab === "photos" ? "photos" : "videos", 38),
        h("h2", {}, homeTab === "photos" ? "No photos in this folder" : "No videos in this folder"),
        h("p", {}, "Switch tabs, or go back to the library and pick another folder."),
        h(
          "div",
          { class: "inline-actions" },
          h("button", { class: "btn btn-ghost", type: "button", onclick: () => goBack() }, icon("back", 16), "Back to library"),
        ),
      ),
    );
  } else {
    content.append(itemsWrap);
    items.forEach((item, index) => {
      itemsWrap.append(settings.folderView === "grid" ? gridTile(item, index, items) : listRow(item, index, items));
    });
  }

  const bar = buildSelectionBar();
  shell.append(bar);
  app.append(shell);

  requestAnimationFrame(() => updateSelection());
}

/**
 * Tag folder view: the folders inside a tag stay folders (never flattened into
 * files). Individually tagged files, if any, are listed beneath them.
 */
function renderTagFolder(tagId: string, folder: FolderEntry, items: MediaItem[], tab: LibraryTab): void {
  const tag = loadTags().find((entry) => entry.id === tagId);
  if (!tag) {
    state = { name: "home" };
    render();
    return;
  }

  const ownedNames = new Set(tag.folderNames);
  const ownedFolders = tabFolders(tab).filter((entry) => ownedNames.has(entry.name));
  const looseItems = sortItems(items.filter((item) => !ownedNames.has(item.folder)), settings.sort);
  currentItems = looseItems;
  currentFolderName = tag.name;

  const head = h(
    "header",
    { class: "folder-head" },
    iconButton("back", "Back to library", () => goBack()),
    h(
      "div",
      { class: "folder-heading" },
      h("h1", { title: tag.name }, tag.name),
      h(
        "p",
        {},
        `${ownedFolders.length} ${plural(ownedFolders.length, "folder")} · ${items.length} ${plural(items.length, "item")}`,
      ),
    ),
    h("div", { class: "head-spacer" }),
  );

  const content = h("main", { class: "content folder-content", id: "main-content" });
  const shell = h("div", { class: "app-shell" }, head, content);

  if (ownedFolders.length > 0) {
    const grid = h("div", { class: "folder-grid" });
    let slot = 0;
    for (const entry of ownedFolders) grid.append(folderCard(entry, tab, { slot: slot++ }));
    content.append(grid);
  }

  if (looseItems.length > 0) {
    content.append(
      h(
        "div",
        { class: "group-head tag-files-head" },
        h("h3", { class: "group-title" }, "Tagged files"),
        h("span", { class: "group-sub" }, `${looseItems.length} ${plural(looseItems.length, "item")}`),
      ),
    );
    const wrap = h("div", { class: settings.folderView === "grid" ? "media-grid" : "media-list" });
    looseItems.forEach((item, index) => {
      wrap.append(settings.folderView === "grid" ? gridTile(item, index, looseItems) : listRow(item, index, looseItems));
    });
    content.append(wrap);
  }

  if (ownedFolders.length === 0 && looseItems.length === 0) {
    content.append(
      h(
        "div",
        { class: "empty-state compact" },
        icon("bookmark", 38),
        h("h2", {}, "This tag is empty"),
        h("p", {}, "On the library page, use the bookmark button on a folder's cover to file it in here."),
        h(
          "div",
          { class: "inline-actions" },
          h("button", { class: "btn btn-ghost", type: "button", onclick: () => goBack() }, icon("back", 16), "Back to library"),
        ),
      ),
    );
  }

  const bar = buildSelectionBar();
  shell.append(bar);
  app.append(shell);

  requestAnimationFrame(() => updateSelection());
}

function goHome(): void {
  selected = new Set();
  state = { name: "home" };
  render();
}

function gridTile(item: MediaItem, index: number, items: MediaItem[]): HTMLElement {
  const tile = h("figure", {
    class: "tile",
    tabindex: "0",
    role: "button",
    "aria-label": `${item.name}, ${kindLabel(item.kind)}, ${formatBytes(item.size)}`,
    dataset: { id: item.id },
    onclick: () => activateItem(item, index, items),
    oncontextmenu: (event: MouseEvent) => {
      event.preventDefault();
      event.stopPropagation();
      showItemMenu(event, item);
    },
    onkeydown: (event: KeyboardEvent) => {
      if (event.key === "Enter" || event.key === " ") {
        event.preventDefault();
        activateItem(item, index, items);
      }
    },
  });

  const media = h("div", { class: "tile-media" });
  media.append(thumbFor(item, 520));

  const check = h(
    "button",
    { class: "tile-check", type: "button", title: "Select", "aria-label": `Select ${item.name}` },
    icon("check", 14),
  );
  check.addEventListener("click", (event) => {
    event.stopPropagation();
    toggleSelect(item.id);
  });

  const tileBits: (Node | string)[] = [media, check];
  if (item.kind === "video") tileBits.push(h("span", { class: "tile-badge" }, icon("play", 11), "Video"));
  else if (item.kind === "motion") tileBits.push(h("span", { class: "tile-badge" }, "GIF"));
  tileBits.push(
    h(
      "figcaption",
      { class: "tile-caption" },
      h("span", { class: "tile-name", title: item.name }, item.name),
      h("span", { class: "tile-size" }, formatBytes(item.size)),
    ),
  );
  tile.append(...tileBits);
  return enterOnce(tile, `tile:${item.path}`, index);
}

function listRow(item: MediaItem, index: number, items: MediaItem[]): HTMLElement {
  const row = h("div", {
    class: "list-row",
    tabindex: "0",
    role: "button",
    "aria-label": `${item.name}, ${kindLabel(item.kind)}, ${formatBytes(item.size)}`,
    dataset: { id: item.id },
    onclick: () => activateItem(item, index, items),
    oncontextmenu: (event: MouseEvent) => {
      event.preventDefault();
      event.stopPropagation();
      showItemMenu(event, item);
    },
    onkeydown: (event: KeyboardEvent) => {
      if (event.key === "Enter" || event.key === " ") {
        event.preventDefault();
        activateItem(item, index, items);
      }
    },
  });

  const thumb = h("div", { class: "list-thumb" });
  thumb.append(thumbFor(item, 160));

  const check = h(
    "button",
    { class: "tile-check always", type: "button", title: "Select", "aria-label": `Select ${item.name}` },
    icon("check", 14),
  );
  check.addEventListener("click", (event) => {
    event.stopPropagation();
    toggleSelect(item.id);
  });

  row.append(
    check,
    thumb,
    h(
      "div",
      { class: "list-copy" },
      h("strong", { title: item.name }, item.name),
      h("span", {}, `${kindLabel(item.kind)} · ${item.ext.toUpperCase()} · ${formatDate(item.modified)}`),
    ),
    h("span", { class: "list-size" }, formatBytes(item.size)),
    h("span", { class: "list-open" }, icon(item.kind === "video" ? "play" : "expand", 16)),
  );
  return enterOnce(row, `row:${item.path}`, index);
}

function activateItem(item: MediaItem, index: number, items: MediaItem[]): void {
  if (selected.size > 0) {
    toggleSelect(item.id);
    return;
  }
  openViewer(items, index, currentFolderName);
}

function buildSelectionBar(): HTMLElement {
  const countLabel = h("span", { class: "selection-count" });
  const bar = h(
    "div",
    { class: "selection-bar", id: "selection-bar" },
    countLabel,
    h(
      "div",
      { class: "selection-actions" },
      h("button", { class: "btn btn-ghost", type: "button", onclick: () => selectAll() }, icon("check", 16), "All"),
      h("button", { class: "btn btn-ghost", type: "button", onclick: () => void shareSelected() }, icon("share", 16), "Share"),
      h("button", { class: "btn btn-ghost", type: "button", onclick: () => addSelectionToTag() }, icon("bookmark", 16), "Add to tag"),
      h("button", { class: "btn btn-ghost", type: "button", onclick: () => {
        const items = selectedItems();
        const folders = new Set(items.map((item) => item.folder));
        const folder = folders.size === 1 ? `/${[...folders][0]}` : "/";
        void syncPaths(items.map((item) => item.path), folder);
      } }, icon("telegram", 16), "Sync to TeleDrive"),
      h("button", { class: "btn btn-ghost", type: "button", onclick: () => showDetails(selectedItems()) }, icon("info", 16), "Details"),
      h("button", { class: "btn btn-ghost danger-text", type: "button", onclick: () => void deleteSelected() }, icon("trash", 16), "Delete"),
      iconButton("close", "Clear selection", () => {
        selected = new Set();
        updateSelection();
      }),
    ),
  );
  return bar;
}

function selectedItems(): MediaItem[] {
  return currentItems.filter((item) => selected.has(item.id));
}

function addSelectionToTag(): void {
  const items = selectedItems();
  if (items.length === 0) return;
  const tags = loadTags();

  const commit = (id: string, name: string, close: () => void) => {
    const paths = items.map((item) => item.path);
    const folderNames: string[] = [];
    if (
      state.name === "folder" &&
      !parseTagKey(state.folder.path) &&
      currentItems.length > 0 &&
      selected.size === currentItems.length
    ) {
      folderNames.push(state.folder.name);
    }
    addPathsToTag(id, paths, folderNames);
    selected = new Set();
    updateSelection();
    toast(`Added to ${name}`);
    close();
  };

  openSheet("Add to tag", (close) => {
    const list = h("div", { class: "sheet-actions" });
    if (tags.length === 0) {
      list.append(h("p", { class: "sheet-note" }, "No tags yet. Name one below and it will keep this selection."));
    }
    for (const tag of tags) {
      list.append(
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: () => commit(tag.id, tag.name, close),
          },
          icon("bookmark", 17),
          tag.name,
        ),
      );
    }

    const input = h("input", {
      class: "search-input",
      type: "text",
      placeholder: "New tag name",
      "aria-label": "New tag name",
    }) as HTMLInputElement;
    const create = () => {
      const name = input.value.trim();
      if (!name) {
        toast("Name the tag first.");
        return;
      }
      const before = new Set(loadTags().map((tag) => tag.id));
      const created = createTag(name).find((tag) => !before.has(tag.id));
      if (!created) return;
      commit(created.id, created.name, close);
    };
    input.addEventListener("keydown", (event) => {
      if (event.key === "Enter") {
        event.preventDefault();
        create();
      }
    });

    return h(
      "div",
      { class: "sheet-body" },
      h("p", { class: "sheet-note" }, `${items.length} ${plural(items.length, "item")} will be added to the tag you pick.`),
      list,
      h(
        "div",
        { class: "sheet-actions" },
        h("div", { class: "search", style: { flex: "1 1 180px", marginLeft: "0" } }, input),
        h("button", { class: "btn btn-primary", type: "button", onclick: create }, icon("plus", 16), "Create tag"),
      ),
    );
  });
}

function toggleSelect(id: string): void {
  if (selected.has(id)) selected.delete(id);
  else selected.add(id);
  updateSelection();
}

function selectAll(): void {
  if (currentItems.length > 0 && selected.size === currentItems.length) {
    clearSelection();
    return;
  }
  selected = new Set(currentItems.map((item) => item.id));
  updateSelection();
}

function clearSelection(): void {
  selected = new Set();
  updateSelection();
}

function updateSelection(): void {
  const bar = document.getElementById("selection-bar");
  if (bar) bar.classList.toggle("show", selected.size > 0);
  const count = bar?.querySelector(".selection-count");
  if (count) count.textContent = `${selected.size} selected`;
  document.querySelectorAll<HTMLElement>("[data-id]").forEach((node) => {
    const isSelected = selected.has(node.dataset.id ?? "");
    node.classList.toggle("selected", isSelected);
    const check = node.querySelector<HTMLButtonElement>(".tile-check");
    check?.setAttribute("aria-pressed", String(isSelected));
  });
}

async function deleteSelected(): Promise<void> {
  await trashMediaItems(selectedItems());
}

/** Confirms, then moves media files to the VGallery Trash. */
async function trashMediaItems(items: MediaItem[]): Promise<void> {
  if (items.length === 0) return;
  const ok = await askDialog({
    title: `Move ${items.length} ${plural(items.length, "item")} to Trash?`,
    body: h(
      "p",
      {},
      "They stay restorable for 30 days from Settings › Trash. Nothing is deleted for good right now.",
    ),
    actions: [
      { label: "Cancel", value: false },
      { label: "Move to Trash", value: true, danger: true, primary: true },
    ],
  });
  if (!ok) return;

  try {
    releaseVideoThumbs();
    const moved = await trashItems(items.map((item) => item.path));
    if (moved === 0) {
      toast("Nothing could be moved — the file may be open in another app.", "error");
      return;
    }
    if (moved < items.length) {
      toast(
        `${moved} of ${items.length} moved to Trash. The rest are open in another app.`,
        "error",
      );
    } else {
      toast(`${moved} ${plural(moved, "item")} moved to Trash`);
    }
    // Let the removed tiles play their exit before the list is rebuilt.
    const goneIds = new Set(items.map((item) => item.id));
    const goneNodes = [...document.querySelectorAll<HTMLElement>("#main-content [data-id]")].filter(
      (node) => goneIds.has(node.dataset.id ?? ""),
    );
    if (goneNodes.length > 0) await Promise.all(goneNodes.map((node) => animateOut(node)));
    selected = new Set();
    await refreshLibrary({ silent: true });
    if (state.name === "folder" && !folderByPath(state.folder.path)) {
      state = { name: "home" };
    }
    render();
  } catch (error) {
    toast(String(error), "error");
  }
}

/**
 * Windows keeps a file locked while a <video> is still pointing at it. Clear
 * the poster frames before moving files so the move cannot fail on a lock.
 */
function releaseVideoThumbs(): void {
  for (const video of document.querySelectorAll<HTMLVideoElement>("video.thumb-media")) {
    video.pause();
    video.removeAttribute("src");
    video.load();
  }
}

async function shareSelected(): Promise<void> {
  const items = selectedItems();
  if (items.length === 0) return;
  const close = openSheet(
    `Share ${items.length} ${plural(items.length, "item")}`,
    () => {
      return h(
        "div",
        { class: "sheet-body" },
        h(
          "p",
          { class: "sheet-note" },
          "Windows has no system share sheet for files, so these copy the selection instead.",
        ),
        h(
          "div",
          { class: "sheet-actions" },
          h(
            "button",
            {
              class: "btn btn-ghost",
              type: "button",
              onclick: () => {
                void copyText(items.map((item) => item.path).join("\r\n"));
                close();
              },
            },
            icon("share", 17),
            "Copy full paths",
          ),
          h(
            "button",
            {
              class: "btn btn-ghost",
              type: "button",
              onclick: () => {
                void copyText(items.map((item) => item.name).join("\r\n"));
                close();
              },
            },
            icon("list", 17),
            "Copy file names",
          ),
          h(
            "button",
            {
              class: "btn btn-ghost",
              type: "button",
              onclick: () => {
                void revealInExplorer(items[0].path).catch((error) => toast(String(error), "error"));
                close();
              },
            },
            icon("folder", 17),
            "Reveal in Explorer",
          ),
        ),
      );
    },
    { wide: false },
  );
}

/** Properties of a folder card: counts, size and where it lives. */
function showFolderDetails(folder: FolderEntry): void {
  const stats = folderStats(folder);
  const isTag = parseTagKey(folder.path) !== null;
  openSheet("Folder details", () =>
    h(
      "div",
      { class: "sheet-body details" },
      h(
        "div",
        { class: "detail-list" },
        detailRow("Name", folder.name),
        detailRow("Type", isTag ? "Tag folder" : "Folder"),
        detailRow("Items", String(stats.count)),
        detailRow("Size", formatBytes(stats.size)),
        isTag
          ? null
          : h(
              "div",
              { class: "detail-row path-row" },
              h("span", { class: "detail-label" }, "Path"),
              h("code", { class: "detail-value path" }, folder.path),
            ),
      ),
    ),
  );
}

function showDetails(items: MediaItem[], onOpen?: (item: MediaItem) => void): void {
  if (items.length === 0) return;
  const single = items.length === 1 ? items[0] : null;
  const totalSize = items.reduce((sum, item) => sum + item.size, 0);
  const openItem = onOpen ?? ((item: MediaItem) => openFile(item.path));
  // A streamed item has a URL where a local file would have a path: there is
  // nothing to reveal in Explorer, and Open must go through the stream's own
  // handler (cache, then shell-open), not open the URL.
  const streamOnly = /^(https?|data|blob):/i.test((single ?? items[0]).path);

  openSheet(
    single ? "Details" : `${items.length} items`,
    () =>
      h(
        "div",
        { class: "sheet-body details" },
        single
          ? h(
              "div",
              { class: "detail-list" },
              detailRow("Name", single.name),
              detailRow("Type", `${kindLabel(single.kind)} · ${single.ext.toUpperCase()}`),
              detailRow("Size", formatBytes(single.size)),
              single.kind === "image" || single.kind === "video"
                ? detailRow(
                    "Resolution",
                    single.width > 0 && single.height > 0
                      ? `${single.width} × ${single.height}`
                      : "Unknown",
                  )
                : null,
              detailRow("Modified", formatDate(single.modified)),
              detailRow("Folder", single.folder),
              h(
                "div",
                { class: "detail-row path-row" },
                h("span", { class: "detail-label" }, "Path"),
                h("code", { class: "detail-value path" }, single.path),
                h("button", { class: "icon-btn subtle", type: "button", title: "Copy path", "aria-label": "Copy path", onclick: () => void copyText(single.path) }, icon("share", 15)),
              ),
            )
          : h(
              "div",
              { class: "detail-list" },
              detailRow("Items", String(items.length)),
              detailRow("Total size", formatBytes(totalSize)),
              h(
                "ul",
                { class: "detail-names" },
                ...items.slice(0, 40).map((item) => h("li", {}, item.name)),
                items.length > 40 ? h("li", { class: "muted" }, `and ${items.length - 40} more…`) : null,
              ),
            ),
        h(
          "div",
          { class: "sheet-actions spread" },
          single
            ? h("button", { class: "btn btn-ghost", type: "button", onclick: () => { openItem(single); } }, icon("external", 17), "Open")
            : null,
          streamOnly
            ? null
            : h(
                "button",
                {
                  class: "btn btn-ghost",
                  type: "button",
                  onclick: () => void revealInExplorer((single ?? items[0]).path).catch((error) => toast(String(error), "error")),
                },
                icon("folder", 17),
                "Reveal",
              ),
          h(
            "button",
            {
              class: "btn btn-ghost",
              type: "button",
              onclick: () => void copyText(items.map((item) => item.path).join("\r\n")),
            },
            icon("share", 17),
            "Copy paths",
          ),
        ),
      ),
    { wide: !single },
  );
}

function detailRow(label: string, value: string): HTMLElement {
  return h(
    "div",
    { class: "detail-row" },
    h("span", { class: "detail-label" }, label),
    h("span", { class: "detail-value" }, value),
  );
}

// ---------------------------------------------------------------------------
// Feed
// ---------------------------------------------------------------------------

function openViewer(
  items: MediaItem[],
  startIndex: number,
  title: string,
  externalOpen?: (item: MediaItem) => void,
): void {
  if (feedHandle) return;
  const openItem = externalOpen ?? ((item: MediaItem) => openFile(item.path));
  feedHandle = openFeed({
    items,
    startIndex,
    title,
    autoplaySeconds: settings.autoplaySeconds,
    onClose: () => {
      if (feedHandle && feedSession) feedSession = { ...feedSession, index: feedHandle.index() };
      feedHandle = null;
      if (suppressFeedHistory || navSilent) return;
      if ((history.state as { i?: number } | null)?.i === navIndex && navStack[navIndex]?.name === "feed") {
        history.back();
      }
    },
    onInfo: (item) => showDetails([item], externalOpen),
    onOpen: openItem,
  });
  feedSession = { items, index: startIndex, title, onOpen: externalOpen };
  pushNav({ name: "feed" });
}

/**
 * Open a file handed to us by Explorer. We read its folder on demand, so the
 * file does not have to be inside one of the library roots.
 */
async function openFromOs(path: string): Promise<void> {
  try {
    const scan = await scanFolder(path);
    if (scan.items.length === 0) {
      toast("That file is not a photo or video VGallery can show.", "error");
      return;
    }
    const items = sortItems(scan.items, "name");
    const wanted = path.toLowerCase();
    const index = Math.max(
      0,
      items.findIndex((item) => item.path.toLowerCase() === wanted),
    );
    if (feedHandle) {
      suppressFeedHistory = true;
      feedHandle.destroy();
      suppressFeedHistory = false;
      feedHandle = null;
      await new Promise((resolve) => setTimeout(resolve, 180));
    }
    openViewer(items, index, scan.name);
  } catch (error) {
    toast(String(error), "error");
  }
}

// ---------------------------------------------------------------------------
// Settings & Trash
// ---------------------------------------------------------------------------

async function renderSettingsPage(): Promise<void> {
  const content = h("main", { class: "content", id: "main-content" });
  app.append(h("div", { class: "app-shell" }, content));

  renderSettings(content, {
    settings,
    library,
    info,
    trashCount,
    onChange: (next) => {
      settings = next;
      saveSettings(settings);
      applySettings(settings);
      syncWindowTheme();
    },
    onBack: () => goBack(),
    onRefresh: async () => {
      toast("Scanning your folders…");
      await refreshLibrary();
      render();
    },
    onOpenTrash: () => {
      state = { name: "trash" };
      pushNav({ name: "trash" });
      render();
    },
    onAddFolder: async () => {
      await pickFolder();
    },
    onRemoveFolder: async (path) => {
      try {
        const roots = await removeRoot(path);
        if (library) library.roots = roots;
        await refreshLibrary({ silent: true });
        render();
        toast("Folder removed from the library");
      } catch (error) {
        toast(String(error), "error");
      }
    },
    onEmptyTrash: async () => {
      try {
        const removed = await emptyTrash();
        toast(`${removed} ${plural(removed, "item")} deleted forever`);
        trashCount = 0;
        await refreshLibrary({ silent: true });
        render();
      } catch (error) {
        toast(String(error), "error");
      }
    },
  });
}

async function renderTrashPage(): Promise<void> {
  const content = h("main", { class: "content", id: "main-content" });
  app.append(h("div", { class: "app-shell" }, content));
  await renderTrash(content, {
    onBack: () => goBack(),
    onChanged: async () => {
      await refreshLibrary({ silent: true });
    },
  });
}

// ---------------------------------------------------------------------------
// Keyboard
// ---------------------------------------------------------------------------

document.addEventListener("keydown", (event) => {
  if (feedHandle) return;
  // A dialog or sheet owns the keys while it is open.
  if (hasOverlay()) return;
  const target = event.target as HTMLElement | null;
  const typing = target?.tagName?.match(/INPUT|TEXTAREA|SELECT/);
  if (typing) {
    // Escape leaves a search box without losing the library.
    if (event.key === "Escape" && state.name === "home") {
      (target as HTMLInputElement).blur();
    }
    return;
  }

  if (state.name === "settings" || state.name === "trash") {
    if (event.key === "Escape") {
      event.preventDefault();
      goBack();
    }
    return;
  }

  if (state.name === "home") {
    if (isLibraryTab(homeTab) && event.key === "/" && !event.ctrlKey && !event.metaKey && !event.altKey) {
      event.preventDefault();
      document.querySelector<HTMLInputElement>(".search-input")?.focus();
    }
    return;
  }

  if (state.name !== "folder") return;
  if (event.key === "Escape") {
    if (selected.size > 0) clearSelection();
    else goBack();
  } else if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "a") {
    event.preventDefault();
    selectAll();
  } else if (event.key === "Delete" && selected.size > 0) {
    event.preventDefault();
    void deleteSelected();
  }
});

// ---------------------------------------------------------------------------
// Boot
// ---------------------------------------------------------------------------

async function boot(): Promise<void> {
  initSyncOverlay();
  history.scrollRestoration = "manual";
  history.replaceState({ i: 0 }, "");
  let lastPop = 0;
  window.addEventListener("popstate", (event) => {
    lastPop = performance.now();
    const marker = event.state as { i?: number } | null;
    const next = typeof marker?.i === "number" ? marker.i : 0;
    navIndex = Math.min(navStack.length - 1, Math.max(0, next));
    applyPlace(navStack[navIndex]);
  });
  // Hardware back/forward. WebView2 uses page history when there is one, and
  // otherwise the button never reaches the page — so we do both, but only once.
  const onMouseNav = (event: MouseEvent) => {
    if (event.button !== 3 && event.button !== 4) return;
    event.preventDefault();
    event.stopPropagation();
    const button = event.button;
    if (button === 3 && closeTopOverlay()) return;
    window.setTimeout(() => {
      if (performance.now() - lastPop < 80) return;
      if (button === 3) {
        if (navIndex > 0) history.back();
      } else if (navIndex < navStack.length - 1) {
        history.forward();
      }
    }, 40);
  };
  window.addEventListener("pointerdown", (event) => {
    if (event.button === 3 || event.button === 4) event.preventDefault();
  }, true);
  // The app chrome is not a web page: suppress WebView2's default context menu.
  // The embedded browser webview is a separate webview and keeps its own menu.
  window.addEventListener("contextmenu", (event) => event.preventDefault());
  window.addEventListener("mouseup", onMouseNav, true);
  window.addEventListener("auxclick", onMouseNav, true);
  window.addEventListener("pointerup", onMouseNav, true);

  applySettings(settings);
  watchSystemTheme(() => {
    if (settings.theme === "system") applySettings(settings);
  });

  // A second launch ("Open with" while we are running) forwards its file here.
  await listen<string>("vgallery:open-file", (event) => {
    void openFromOs(event.payload);
  }).catch(() => {
    /* not running under Tauri: nothing to listen to */
  });

  render();
  info = await appInfo().catch(() => null);
  await refreshLibrary();
  render();

  const launchFile = await takeLaunchFile().catch(() => null);
  if (launchFile) await openFromOs(launchFile);
}

void boot();
