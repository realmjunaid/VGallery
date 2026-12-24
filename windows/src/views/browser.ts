import { listen, type UnlistenFn } from "@tauri-apps/api/event";
import { open as openDialog } from "@tauri-apps/plugin-dialog";
import {
  browserBack,
  browserCapture,
  browserClearData,
  browserClose,
  browserCurrentUrl,
  browserEval,
  browserCdp,
  browserSetZoom,
  browserFocus,
  browserForward,
  browserFullscreen,
  browserNavigate,
  browserOpen,
  browserReload,
  browserSetBounds,
  browserSetVisible,
  browserSleep,
  browserStop,
  downloadsAdd,
  extensionsAdd,
  extensionsList,
  extensionsRemove,
  extensionsSetEnabled,
  inTauri,
  openUrl,
  popupBoundsGet,
  popupBoundsReset,
  popupOpen,
  browserPopupConfig,
  type BrowserExtensionInfo,
  type BrowserPageState,
  type PopupBounds,
} from "../lib/api";
import {
  addBookmark,
  addShortcut,
  SEARCH_ENGINES,
  clearHistory,
  currentEngine,
  faviconUrl,
  hostOf,
  isNtp,
  loadBookmarks,
  loadHistory,
  loadSession,
  loadShortcuts,
  pushHistory,
  removeBookmark,
  removeHistory,
  removeShortcut,
  resolveOmnibox,
  saveSession,
  searchLinks,
  searchUrl,
  setEngine,
  setZoomFor,
  stepZoom,
  suggest,
  zoomFor,
  type BrowserLink,
  type Suggestion,
} from "../lib/browser-store";
import {
  MOBILE_UA,
  clearFindScript,
  findScript,
  mediaScanScript,
  readerScript,
  type FindResult,
  type PageMedia,
} from "../lib/browser-scripts";
import {
  findPopupRule,
  loadPopupSites,
  loadPopupSettings,
  parseSiteInput,
  popupConfigFor,
  popupHostOf,
  savePopupSettings,
  savePopupSites,
  stripWww,
} from "../lib/popup-store";
import { askDialog, animateOut, enterNow, enterOnce, h, hasOverlay, openSheet, promptDialog, toast } from "../lib/dom";
import { icon } from "../lib/icons";
import { openSocialDownload, readAhead } from "./social-download";

export interface BrowserTab {
  id: string;
  url: string;
  title: string;
  /** Asks sites for their phone layout (mobile user agent). */
  mobile?: boolean;
  // Below: what the page is doing now. Never saved with the session.
  loading?: boolean;
  canBack?: boolean;
  canForward?: boolean;
  /** Set while the address could not be reached; the app shows its own page. */
  error?: { kind: string; url: string };
}

/** What to tell the user, by the reason the backend reports. */
const ERROR_TEXT: Record<string, [title: string, detail: string]> = {
  offline: ["You\u2019re offline", "Check the internet connection, then try again."],
  "not-found": ["This site can\u2019t be found", "Check the address for typing mistakes, or search for it instead."],
  timeout: ["This site took too long to respond", "It may be busy or down. Try again in a moment."],
  unreachable: ["This site can\u2019t be reached", "It refused to connect or is not running."],
  reset: ["The connection was interrupted", "The site closed the connection before the page loaded."],
  "bad-response": ["This page isn\u2019t working", "The site sent an answer that could not be read."],
  redirect: ["This page isn\u2019t working", "The site redirected too many times. Clearing its cookies may help."],
};

export interface BrowserContext {
  onOpenDownloads?: () => void;
}

const tabs = new Map<string, BrowserTab>();
let activeId: string | null = null;
let showSwitcher = false;
/** True for the first paint after the switcher opens, so its cards animate once. */
let switcherFresh = false;
let menuOpen = false;
/** Installed extensions shown as toolbar icons; shared across browser mounts. */
let extensionItems: BrowserExtensionInfo[] = [];
/** Extension id whose Chrome-style menu is open, if any. */
let extensionMenuId: string | null = null;
/** Right-click menu of a tab, and where it opened. */
let tabMenu: { id: string; x: number; y: number } | null = null;
let paintHook: (() => void) | null = null;
/** Recently closed tabs, newest last, for Ctrl+Shift+T. */
const closedTabs: BrowserTab[] = [];
let sessionRestored = false;

function persistSession(): void {
  saveSession(
    [...tabs.values()].map((tab) => ({ id: tab.id, url: tab.url, title: tab.title, mobile: tab.mobile })),
    activeId,
  );
}

let persistTimer = 0;
/** For page events: a chat tab can change its title many times a second. */
function persistSoon(): void {
  window.clearTimeout(persistTimer);
  persistTimer = window.setTimeout(persistSession, 500);
}

/** Adds a tab right after `after` (Chrome opens links next to their page), or last. */
function insertTab(tab: BrowserTab, after?: string): void {
  const entries = [...tabs.entries()];
  const at = entries.findIndex(([id]) => id === after);
  tabs.set(tab.id, tab);
  if (at < 0) return;
  // A Map keeps insertion order, so re-adding the later tabs moves them behind.
  for (const [id, later] of entries.slice(at + 1)) {
    tabs.delete(id);
    tabs.set(id, later);
  }
}

// Embedded webview state: one native WebView2 per tab, so switching tabs
// keeps every page alive. Only the active tab's webview is visible.
const liveTabs = new Set<string>();
const tabBounds = new Map<string, string>();
let visibleTabId: string | null = null;
/** Bumped per mounted browser view; older views must not drive the webviews. */
let embedOwner = 0;

function webviewLabel(id: string): string {
  return `vg-tab-${id.replace(/[^a-zA-Z0-9_-]/g, "")}`;
}

function tabIdFromLabel(label: string): string | null {
  for (const id of tabs.keys()) if (webviewLabel(id) === label) return id;
  return null;
}

/** A tab left in the background this long is suspended until it is shown again. */
const SLEEP_AFTER_MS = 10 * 60_000;
const sleepTimers = new Map<string, number>();

function cancelSleep(id: string): void {
  window.clearTimeout(sleepTimers.get(id));
  sleepTimers.delete(id);
}

function scheduleSleep(id: string): void {
  cancelSleep(id);
  if (!liveTabs.has(id)) return;
  sleepTimers.set(
    id,
    window.setTimeout(() => {
      sleepTimers.delete(id);
      if (!liveTabs.has(id) || id === visibleTabId) return;
      // Still playing sound: look again later.
      void browserSleep(webviewLabel(id))
        .then((asleep) => {
          if (!asleep && id !== visibleTabId) scheduleSleep(id);
        })
        .catch(() => undefined);
    }, SLEEP_AFTER_MS),
  );
}

const TAB_RAIL_KEY = "vgallery.browser.tabRailWidth";
const TAB_RAIL_MIN = 96;
const TAB_RAIL_MAX = 360;
let tabRailWidth = 0;

function loadTabRailWidth(): number {
  if (tabRailWidth > 0) return tabRailWidth;
  const saved = Number(localStorage.getItem(TAB_RAIL_KEY));
  tabRailWidth = Number.isFinite(saved) && saved >= TAB_RAIL_MIN && saved <= TAB_RAIL_MAX ? saved : 168;
  return tabRailWidth;
}

function uid(): string {
  return `tab-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 6)}`;
}

function ensureSeedTab(): BrowserTab {
  if (tabs.size === 0 && !sessionRestored) {
    // First time the browser opens in this run: bring back last session's tabs.
    sessionRestored = true;
    const saved = loadSession();
    if (saved) {
      for (const entry of saved.tabs) {
        tabs.set(entry.id, { id: entry.id, url: entry.url, title: entry.title, mobile: entry.mobile });
      }
      activeId = saved.activeId && tabs.has(saved.activeId) ? saved.activeId : saved.tabs[0].id;
    }
  }
  if (tabs.size === 0) {
    const id = uid();
    tabs.set(id, { id, url: "about:blank", title: "New tab" });
    activeId = id;
  }
  if (activeId && tabs.has(activeId)) return tabs.get(activeId)!;
  const first = [...tabs.values()][0];
  activeId = first.id;
  return first;
}

export async function renderBrowser(root: HTMLElement, ctx: BrowserContext = {}): Promise<() => void> {
  ensureSeedTab();
  // The frame is built once; paint() only fills the toolbar and the page area.
  const toolbarBox = h("div", { class: "browser-toolbar-box" });
  const strip = h("div", { class: "browser-tabs", role: "tablist", "aria-orientation": "vertical", "aria-label": "Tabs" });
  /** The strip's tab elements by tab id. */
  const chips = new Map<string, HTMLElement>();
  const pageBox = h("div", { class: "browser-page" });
  const rail = h(
    "div",
    { class: "browser-rail" },
    strip,
    h(
      "button",
      { class: "browser-new-tab", type: "button", title: "New tab (Ctrl+T)", "aria-label": "New tab", onclick: () => newTab() },
      icon("plus", 15),
    ),
    railResizer(),
  );
  rail.style.width = `${loadTabRailWidth()}px`;
  rail.addEventListener("dblclick", (event) => {
    if (event.target === rail || event.target === strip) newTab();
  });
  const shell = h("div", { class: "browser-view" }, toolbarBox, h("div", { class: "browser-body" }, rail, pageBox));
  root.append(shell);
  const owner = ++embedOwner;

  function railResizer(): HTMLElement {
    const resizer = h("div", {
      class: "browser-tabs-resizer",
      role: "separator",
      "aria-orientation": "vertical",
      title: "Drag to resize tabs",
    });
    resizer.addEventListener("pointerdown", (event: PointerEvent) => {
      event.preventDefault();
      const startX = event.clientX;
      const startWidth = rail.getBoundingClientRect().width;
      resizer.setPointerCapture(event.pointerId);
      resizer.classList.add("dragging");
      const onMove = (move: PointerEvent) => {
        const width = Math.min(TAB_RAIL_MAX, Math.max(TAB_RAIL_MIN, startWidth + move.clientX - startX));
        tabRailWidth = Math.round(width);
        // The page follows through its size observer.
        rail.style.width = `${tabRailWidth}px`;
      };
      const onUp = () => {
        resizer.classList.remove("dragging");
        resizer.removeEventListener("pointermove", onMove);
        resizer.removeEventListener("pointerup", onUp);
        resizer.removeEventListener("pointercancel", onUp);
        localStorage.setItem(TAB_RAIL_KEY, String(tabRailWidth));
      };
      resizer.addEventListener("pointermove", onMove);
      resizer.addEventListener("pointerup", onUp);
      resizer.addEventListener("pointercancel", onUp);
    });
    return resizer;
  }

  let omniboxLive: HTMLInputElement | null = null;
  let paintToken = 0;
  /** Last frame of the page, shown while an HTML overlay covers the webview. */
  let freezeFrame: { tabId: string; src: string } | null = null;
  let freezing: Promise<void> | null = null;
  /** True while the page shows a full-screen video over the whole window. */
  let pageFullscreen = false;
  /** Find-in-page bar state; lives for as long as this browser view is mounted. */
  let findOpen = false;
  let findQuery = "";
  let findStatus = "";
  let findInput: HTMLInputElement | null = null;
  /** True while the omnibox suggestion list is showing (the native page is hidden). */
  let suggestOpen = false;

  // --- embedded page synchronization -------------------------------------

  function freezeImage(src: string): HTMLElement {
    return h("img", { class: "browser-freeze", src, alt: "", draggable: "false" });
  }

  /**
   * Grabs the visible page as a still frame. Overlays (menu, sheets, dialogs)
   * are plain HTML and cannot paint above the native child webview, so the
   * webview is hidden while they are open — this keeps the page looking alive
   * underneath, exactly like Chrome's in-page menus.
   */
  function freezePage(): Promise<void> {
    freezing ??= captureFrame().finally(() => {
      freezing = null;
    });
    return freezing;
  }

  async function captureFrame(): Promise<void> {
    const tab = ensureSeedTab();
    if (!inTauri() || freezeFrame?.tabId === tab.id) return;
    if (isNtp(tab.url) || visibleTabId !== tab.id) return;
    try {
      const data = await browserCapture(webviewLabel(tab.id));
      if (!data || owner !== embedOwner || activeId !== tab.id || isNtp(tab.url)) return;
      releaseFreeze();
      freezeFrame = { tabId: tab.id, src: `data:image/jpeg;base64,${data}` };
      pageBox.querySelector(".browser-embed-host")?.append(freezeImage(freezeFrame.src));
    } catch {
      // Some pages refuse to be captured; the overlay still works without it.
    }
  }

  /** Drops the still frame once the real page is visible again. */
  function releaseFreeze(): void {
    if (!freezeFrame) return;
    freezeFrame = null;
    shell.querySelector(".browser-freeze")?.remove();
  }

  async function hideVisibleTab(): Promise<void> {
    const id = visibleTabId;
    if (!id) return;
    visibleTabId = null;
    leaveFullscreen();
    scheduleSleep(id);
    await browserSetVisible(webviewLabel(id), false).catch(() => undefined);
  }

  function leaveFullscreen(): void {
    if (!pageFullscreen) return;
    pageFullscreen = false;
    void browserFullscreen(false).catch(() => undefined);
  }

  async function runEnsureEmbed(): Promise<void> {
    if (!inTauri()) return;
    if (owner !== embedOwner || !shell.isConnected) return;
    const tab = ensureSeedTab();
    const shouldShow =
      !showSwitcher && !anyMenuOpen() && !suggestOpen && !tab.error && !hasOverlay() && !isNtp(tab.url);
    if (!shouldShow) {
      await hideVisibleTab();
      return;
    }
    const host = shell.querySelector<HTMLElement>(".browser-embed-host");
    if (!host) {
      await hideVisibleTab();
      return;
    }
    const rect =
      pageFullscreen && visibleTabId === tab.id
        ? new DOMRect(0, 0, window.innerWidth, window.innerHeight)
        : host.getBoundingClientRect();
    if (rect.width < 4 || rect.height < 4) {
      await hideVisibleTab();
      return;
    }
    const bounds = {
      x: Math.round(rect.left),
      y: Math.round(rect.top),
      width: Math.round(rect.width),
      height: Math.round(rect.height),
    };
    // The scale is part of the key: a move to another monitor keeps the CSS size.
    const key = `${bounds.x},${bounds.y},${bounds.width},${bounds.height}@${window.devicePixelRatio}`;
    const label = webviewLabel(tab.id);
    try {
      if (!liveTabs.has(tab.id)) {
        // First visit to this tab: create its webview.
        liveTabs.add(tab.id);
        tabBounds.set(tab.id, key);
        tab.loading = true;
        syncTab(tab);
        await browserOpen(label, tab.url, bounds);
        void applyZoom(tab);
        if (tab.mobile) void applyUserAgent(tab, false);
      } else if (tabBounds.get(tab.id) !== key) {
        tabBounds.set(tab.id, key);
        await browserSetBounds(label, bounds);
      }
      if (visibleTabId !== tab.id) {
        const previous = visibleTabId;
        visibleTabId = tab.id;
        cancelSleep(tab.id);
        await browserSetVisible(label, true);
        // The new page is on top already, so the switch shows no empty frame.
        if (previous) {
          leaveFullscreen();
          scheduleSleep(previous);
          await browserSetVisible(webviewLabel(previous), false).catch(() => undefined);
        }
      }
      // The native page covers the still frame again; drop it once it repaints.
      if (freezeFrame) {
        window.setTimeout(() => {
          if (visibleTabId === tab.id) releaseFreeze();
        }, 150);
      }
    } catch (error) {
      liveTabs.delete(tab.id);
      tabBounds.delete(tab.id);
      if (visibleTabId === tab.id) visibleTabId = null;
      else await hideVisibleTab();
      tab.loading = false;
      syncTab(tab);
      toast(error instanceof Error ? error.message : String(error), "error");
    }
  }

  let embedChain: Promise<void> = Promise.resolve();
  function ensureEmbed(): Promise<void> {
    embedChain = embedChain.then(runEnsureEmbed).catch(() => undefined);
    return embedChain;
  }

  // --- page state in the toolbar and the tab strip -------------------------

  /** Shows what one tab is doing without rebuilding the view. */
  function syncTab(tab: BrowserTab): void {
    const chip = chips.get(tab.id);
    if (chip) syncChip(chip, tab);
    if (tab.id !== activeId || showSwitcher) return;
    const button = (name: string) => shell.querySelector<HTMLButtonElement>(`.nav-${name}`);
    const back = button("back");
    const forward = button("forward");
    if (back) back.disabled = !tab.canBack;
    if (forward) forward.disabled = !tab.canForward;
    const reloadBtn = button("reload");
    const wanted = tab.loading ? "Stop" : "Reload";
    if (reloadBtn && reloadBtn.title !== wanted) {
      reloadBtn.title = wanted;
      reloadBtn.setAttribute("aria-label", wanted);
      reloadBtn.replaceChildren(icon(tab.loading ? "close" : "refresh", 18));
    }
    shell.querySelector<HTMLElement>(".browser-loading")?.toggleAttribute("hidden", !tab.loading);
    syncStar(tab);
    updateSecurityChip(tab);
    updateZoomChip(tab);
    if (omniboxLive && document.activeElement !== omniboxLive) {
      omniboxLive.value = isNtp(tab.url) ? "" : tab.url;
    }
  }

  function syncStar(tab: BrowserTab): void {
    const star = shell.querySelector<HTMLElement>(".omnibox-star");
    if (!star) return;
    const saved = !isNtp(tab.url) && loadBookmarks().some((entry) => entry.url === tab.url);
    star.hidden = isNtp(tab.url);
    star.classList.toggle("active", saved);
    star.title = saved ? "Remove bookmark" : "Bookmark this page";
    star.setAttribute("aria-label", star.title);
  }

  function toggleBookmark(): void {
    const tab = ensureSeedTab();
    if (isNtp(tab.url)) return;
    const existing = loadBookmarks().find((entry) => entry.url === tab.url);
    if (existing) removeBookmark(existing.id);
    else addBookmark(tab.title || hostOf(tab.url), tab.url);
    toast(existing ? "Bookmark removed" : "Bookmarked");
    syncStar(tab);
  }

  /** Puts the app's own error page in the (hidden) page's place, or removes it. */
  function syncError(tab: BrowserTab): void {
    if (tab.id !== activeId) return;
    pageBox.querySelector(".browser-error")?.remove();
    if (tab.error) {
      releaseFreeze();
      pageBox.querySelector(".browser-embed-host")?.append(renderError(tab, tab.error));
    }
    void ensureEmbed();
  }

  function renderError(tab: BrowserTab, error: { kind: string; url: string }): HTMLElement {
    const [title, detail] = ERROR_TEXT[error.kind] ?? ERROR_TEXT.unreachable;
    const host = hostOf(error.url);
    return h(
      "div",
      { class: "browser-error", role: "alert" },
      icon("globe", 28),
      h("h2", {}, title),
      h("p", { class: "browser-error-host" }, host),
      h("p", {}, detail),
      h(
        "div",
        { class: "inline-actions" },
        h("button", { class: "btn btn-primary", type: "button", onclick: () => void reload() }, icon("refresh", 16), "Try again"),
        error.kind === "not-found"
          ? h(
              "button",
              { class: "btn btn-ghost", type: "button", onclick: () => openUrlInTab(searchUrl(host.replace(/^www\./, ""))) },
              icon("search", 16),
              `Search ${currentEngine().name}`,
            )
          : null,
        tab.canBack ? h("button", { class: "btn btn-ghost", type: "button", onclick: () => void goBack() }, "Go back") : null,
      ),
    );
  }

  /** The page's address changed, by a load or by the site itself. */
  function tabMoved(tab: BrowserTab, url: string): void {
    if (!url || tab.url === url) return;
    const hostChanged = hostOf(tab.url) !== hostOf(url);
    const kindChanged = isNtp(tab.url) !== isNtp(url);
    tab.url = url;
    // The old site's title must not label the new one until its own arrives.
    if (hostChanged || !tab.title || tab.title === "New tab") tab.title = isNtp(url) ? "New tab" : hostOf(url);
    if (hostChanged) void applyZoom(tab);
    // Back and Forward can cross between the new-tab page and a site.
    if (kindChanged && tab.id === activeId) return paint();
    syncTab(tab);
    persistSoon();
  }

  const visitTimers = new Map<string, number>();
  /** Adds the page to History once its address has settled and its title is known. */
  function recordVisit(tab: BrowserTab): void {
    window.clearTimeout(visitTimers.get(tab.id));
    visitTimers.set(
      tab.id,
      window.setTimeout(() => {
        visitTimers.delete(tab.id);
        if (tabs.get(tab.id) === tab && !tab.error) pushHistory(tab.title, tab.url);
      }, 1200),
    );
  }

  // --- backend events ------------------------------------------------------

  const unlisteners: UnlistenFn[] = [];
  let disposed = false;
  const track = (pending: Promise<UnlistenFn>) => {
    void pending
      .then((off) => {
        // A resolve after dispose must still unsubscribe.
        if (disposed) off();
        else unlisteners.push(off);
      })
      .catch(() => undefined);
  };
  track(
    listen<string>("vgallery:browser-download", (event) => {
      const url = String(event.payload || "").trim();
      if (!url) return;
      const referer =
        (visibleTabId ? tabs.get(visibleTabId)?.url : "") || ensureSeedTab().url;
      void downloadsAdd({ url, referer })
        .then(() => {
          toast("Queued in Downloads");
          ctx.onOpenDownloads?.();
        })
        .catch((error) => toast(String(error), "error"));
    }),
  );
  track(
    listen<{ label: string; url: string }>("vgallery:browser-nav", (event) => {
      const id = tabIdFromLabel(String(event.payload?.label ?? ""));
      const url = String(event.payload?.url ?? "");
      if (!id || !url) return;
      const tab = tabs.get(id);
      if (!tab) return;
      tabMoved(tab, url);
      syncPopup(tab);
      readAhead(webviewLabel(id), () => id === visibleTabId);
    }),
  );
  track(
    listen<BrowserPageState>("vgallery:browser-state", ({ payload }) => {
      const tab = tabs.get(tabIdFromLabel(payload.label) ?? "");
      if (!tab) return;
      tab.canBack = payload.canBack;
      tab.canForward = payload.canForward;
      const hadError = tab.error;
      if (payload.kind === "start") {
        tab.loading = true;
      } else {
        if (payload.kind === "commit") tab.error = undefined;
        if (payload.kind === "done") {
          tab.loading = false;
          tab.error = payload.error ? { kind: payload.error, url: payload.url } : undefined;
        }
        const moved = payload.url !== tab.url;
        tabMoved(tab, payload.url);
        if (payload.kind === "done" ? payload.ok : moved && !tab.loading) recordVisit(tab);
      }
      syncTab(tab);
      if (hadError || tab.error) syncError(tab);
    }),
  );
  track(
    listen<{ label: string; on: boolean }>("vgallery:browser-fullscreen", ({ payload }) => {
      const id = tabIdFromLabel(payload.label);
      if (!id || id !== visibleTabId || payload.on === pageFullscreen) return;
      pageFullscreen = payload.on;
      void browserFullscreen(payload.on).catch(() => undefined);
      void ensureEmbed();
    }),
  );
  track(
    listen<{ key: string; ctrl: boolean; shift: boolean; alt: boolean }>("vgallery:browser-key", ({ payload }) => {
      if (owner !== embedOwner || hasOverlay()) return;
      const { key, ctrl, shift, alt } = payload;
      if (!runShortcut(key, ctrl, shift, alt)) return;
      if (key === "l" || alt) {
        // The page had the keyboard; the address bar needs the app to have it.
        void browserFocus("main").then(focusOmnibox).catch(() => undefined);
      } else {
        followFocus();
      }
    }),
  );
  track(
    listen<{ label: string; title: string }>("vgallery:browser-title", (event) => {
      const id = tabIdFromLabel(String(event.payload?.label ?? ""));
      const title = String(event.payload?.title ?? "").trim();
      if (!id || !title) return;
      const tab = tabs.get(id);
      if (!tab) return;
      if (title === tab.title) return;
      tab.title = title;
      const chip = chips.get(id);
      if (chip) syncChip(chip, tab);
      persistSoon();
      readAhead(webviewLabel(id), () => id === visibleTabId);
    }),
  );
  track(
    listen<string>("vgallery:browser-social", (event) => {
      const label = String(event.payload || "");
      const tab = tabs.get(tabIdFromLabel(label) ?? "");
      if (!tab || tab.id !== visibleTabId) return;
      void openSocialDownload(label, {
        url: tab.url,
        title: tab.title,
        freeze: freezePage,
        onQueued: () => ctx.onOpenDownloads?.(),
      });
    }),
  );
  track(
    listen<{ label: string; url: string; background: boolean }>("vgallery:browser-popup", ({ payload }) => {
      const url = String(payload?.url || "").trim();
      if (!url) return;
      const opener = tabs.get(tabIdFromLabel(payload.label) ?? "");
      const cfg = popupConfigFor(opener?.url ?? "");
      if (cfg.enabled) {
        void popupOpen(url).catch((error) => toast(String(error), "error"));
        return;
      }
      const id = uid();
      insertTab({ id, url, title: hostOf(url) }, opener?.id);
      if (payload.background) {
        // Ctrl+click: the page loads when its tab is first shown.
        paintStrip();
        persistSoon();
        return;
      }
      activeId = id;
      showSwitcher = false;
      paint();
    }),
  );

  // Keep the native page out of the way of overlays and keep its bounds fresh.
  // Both are driven by changes, so an idle browser does no work.
  const overlayWatch = new MutationObserver(() => {
    if (owner !== embedOwner) return;
    void (hasOverlay() ? freezePage() : Promise.resolve()).then(ensureEmbed);
  });
  overlayWatch.observe(document.getElementById("overlay-root") ?? document.body, { childList: true });
  const sizeWatch = new ResizeObserver(() => void ensureEmbed());
  sizeWatch.observe(pageBox);
  const onWindowResize = () => void ensureEmbed();
  window.addEventListener("resize", onWindowResize);

  function anyMenuOpen(): boolean {
    return menuOpen || extensionMenuId !== null || tabMenu !== null;
  }

  /** Closes the browser, extension and tab menus; true when one was open. */
  function closeMenus(): boolean {
    const open = anyMenuOpen();
    menuOpen = false;
    extensionMenuId = null;
    tabMenu = null;
    return open;
  }

  // Close the ⋮ menu like Chrome: outside click, Escape, or a click into the
  // embedded page (which is a separate native webview and blurs this window).
  const onDocPointer = (event: PointerEvent) => {
    if (!anyMenuOpen()) return;
    const target = event.target as HTMLElement | null;
    if (
      target?.closest(".browser-menu") ||
      target?.closest(".browser-menu-btn") ||
      target?.closest(".ext-icon-btn") ||
      target?.closest(".extension-menu")
    ) {
      return;
    }
    closeMenus();
    paint();
  };
  document.addEventListener("pointerdown", onDocPointer);

  function focusOmnibox(): void {
    omniboxLive?.focus();
    omniboxLive?.select();
  }

  /** After a shortcut pressed in a page: the keyboard goes to the tab now shown. */
  function followFocus(): void {
    // One frame later than paint(), which places the page in its own frame.
    window.requestAnimationFrame(() => {
      void ensureEmbed()
        .then(() => browserFocus(visibleTabId ? webviewLabel(visibleTabId) : "main"))
        .catch(() => undefined);
    });
  }

  /** Runs a browser shortcut, pressed in the app or in a page; false when it is none. */
  function runShortcut(key: string, mod: boolean, shift: boolean, alt: boolean): boolean {
    if (alt && !mod && key === "d") focusOmnibox();
    else if (!mod || alt) return false;
    else if (key === "l") focusOmnibox();
    else if (key === "t") shift ? reopenClosed() : newTab();
    else if (key === "w") closeTab(ensureSeedTab().id);
    else if (key === "d") toggleBookmark();
    else if (key === "=" || key === "+") changeZoom(1);
    else if (key === "-") changeZoom(-1);
    else if (key === "0") changeZoom(0);
    else if (/^[1-9]$/.test(key)) {
      // As in Chrome, 9 is always the last tab.
      const ids = [...tabs.keys()];
      const id = key === "9" ? ids[ids.length - 1] : ids[Number(key) - 1];
      if (id) activateTab(id);
    } else if (key === "tab" || key === "pageup" || key === "pagedown") {
      const ids = [...tabs.keys()];
      const step = key === "pageup" || (key === "tab" && shift) ? -1 : 1;
      activateTab(ids[(ids.indexOf(activeId ?? "") + step + ids.length) % ids.length]);
    } else return false;
    return true;
  }

  const onKeyDown = (event: KeyboardEvent) => {
    if (!shell.isConnected || owner !== embedOwner || hasOverlay()) return;
    if (event.key === "Escape" && closeMenus()) {
      event.preventDefault();
      paint();
      return;
    }
    const mod = event.ctrlKey || event.metaKey;
    const key = event.key.toLowerCase();
    const typing = (event.target as HTMLElement | null)?.closest("input, textarea");
    if (event.key === "Escape" && !typing && ensureSeedTab().loading) {
      event.preventDefault();
      void stop();
      return;
    }
    if (event.altKey && !mod && (key === "arrowleft" || key === "arrowright") && !typing) {
      event.preventDefault();
      void (key === "arrowleft" ? goBack() : goForward());
      return;
    }
    if (key === "f5" || (mod && key === "r" && !event.shiftKey)) {
      event.preventDefault();
      void reload();
      return;
    }
    if (mod && key === "f") {
      event.preventDefault();
      openFind();
      return;
    }
    if (runShortcut(key, mod, event.shiftKey, event.altKey)) event.preventDefault();
  };
  document.addEventListener("keydown", onKeyDown);

  const onWindowBlur = () => {
    if (closeMenus()) paint();
  };
  window.addEventListener("blur", onWindowBlur);

  // --- find in page, zoom, reader, media, user agent ------------------------

  /** Label of the visible tab's webview, when there is a real page to script. */
  function pageLabel(): string | null {
    const tab = ensureSeedTab();
    return inTauri() && liveTabs.has(tab.id) && !isNtp(tab.url) ? webviewLabel(tab.id) : null;
  }

  function updateFindStatus(): void {
    const el = shell.querySelector(".find-status");
    if (!el) return;
    el.textContent = findStatus;
    el.classList.toggle("none", findStatus === "No matches");
  }

  async function runFind(backwards: boolean, fresh = false): Promise<void> {
    const label = pageLabel();
    if (!label) return;
    try {
      if (!findQuery) {
        findStatus = "";
        updateFindStatus();
        await browserEval(label, clearFindScript);
        return;
      }
      // A changed query starts again from the top instead of from the old match.
      if (fresh) await browserEval(label, clearFindScript);
      const result = await browserEval<FindResult>(label, findScript(findQuery, backwards, true));
      findStatus = !result || !result.found ? "No matches" : `${result.index} of ${result.total}`;
    } catch {
      findStatus = "Can\u2019t search this page";
    }
    updateFindStatus();
  }

  function openFind(): void {
    const tab = ensureSeedTab();
    if (showSwitcher || tab.error || isNtp(tab.url)) return;
    closeMenus();
    findOpen = true;
    paint();
    window.requestAnimationFrame(() => {
      findInput?.focus();
      findInput?.select();
    });
  }

  function closeFind(): void {
    if (!findOpen) return;
    findOpen = false;
    findStatus = "";
    const label = pageLabel();
    if (label) void browserEval(label, clearFindScript).catch(() => undefined);
    paint();
  }

  async function applyZoom(tab: BrowserTab): Promise<void> {
    if (!inTauri() || !liveTabs.has(tab.id) || isNtp(tab.url)) return;
    await browserSetZoom(webviewLabel(tab.id), zoomFor(tab.url)).catch(() => undefined);
  }

  function changeZoom(direction: 1 | -1 | 0): void {
    const tab = ensureSeedTab();
    if (isNtp(tab.url)) return;
    const next = direction === 0 ? 1 : stepZoom(zoomFor(tab.url), direction);
    setZoomFor(tab.url, next);
    void applyZoom(tab);
    updateZoomChip(tab);
    if (!menuOpen) toast(`Zoom ${Math.round(next * 100)}%`);
  }

  function updateZoomChip(tab: BrowserTab): void {
    const chip = shell.querySelector<HTMLElement>(".omnibox-zoom");
    const factor = zoomFor(tab.url);
    if (chip) {
      chip.hidden = Math.abs(factor - 1) < 0.001 || isNtp(tab.url);
      chip.textContent = `${Math.round(factor * 100)}%`;
    }
    const readout = shell.querySelector(".menu-zoom-value");
    if (readout) readout.textContent = `${Math.round(factor * 100)}%`;
  }

  function updateSecurityChip(tab: BrowserTab): void {
    const chip = shell.querySelector<HTMLElement>(".omnibox-security");
    if (!chip) return;
    const next = securityChip(tab);
    chip.replaceWith(next);
  }

  function securityChip(tab: BrowserTab): HTMLElement {
    // A page that never loaded has no connection to vouch for.
    const secure = !tab.error && tab.url.startsWith("https://");
    const plain = !tab.error && tab.url.startsWith("http://");
    const ntp = isNtp(tab.url);
    return h(
      "span",
      {
        class: `omnibox-security ${plain ? "insecure" : secure ? "secure" : ""}`.trim(),
        title: secure ? `Connection to ${hostOf(tab.url)} is encrypted` : plain ? "This page is not encrypted" : "Search or type a URL",
      },
      icon(secure ? "lock" : ntp ? "search" : "info", 14),
      plain ? h("span", { class: "omnibox-security-label" }, "Not secure") : null,
    );
  }

  async function readerMode(): Promise<void> {
    const label = pageLabel();
    if (!label) return toast("Open a page first");
    try {
      const result = await browserEval<{ ok: boolean }>(label, readerScript);
      toast(result?.ok ? "Reader view \u2014 reload to go back" : "No article found on this page");
    } catch (error) {
      toast(error instanceof Error ? error.message : String(error), "error");
    }
  }

  async function applyUserAgent(tab: BrowserTab, reloadAfter: boolean): Promise<void> {
    if (!inTauri() || !liveTabs.has(tab.id)) return;
    const label = webviewLabel(tab.id);
    await browserCdp(
      label,
      "Emulation.setUserAgentOverride",
      tab.mobile ? { userAgent: MOBILE_UA, platform: "Android" } : { userAgent: "" },
    ).catch(() => undefined);
    if (reloadAfter) await browserReload(label).catch(() => undefined);
  }

  function toggleMobile(): void {
    const tab = ensureSeedTab();
    tab.mobile = !tab.mobile;
    persistSession();
    void applyUserAgent(tab, true);
    toast(tab.mobile ? "Mobile site" : "Desktop site");
  }

  function printPage(): void {
    const label = pageLabel();
    if (!label) return;
    void browserEval(label, "window.print(); true").catch(() => undefined);
  }

  function reopenClosed(): void {
    const closed = closedTabs.pop();
    if (!closed) return void toast("No recently closed tabs");
    const id = uid();
    tabs.set(id, { ...closed, id });
    activateTab(id);
  }

  /** Lists every image and video in the page and queues the picked ones in Downloads. */
  async function saveMedia(): Promise<void> {
    const label = pageLabel();
    const tab = ensureSeedTab();
    if (!label) return void toast("Open a page first");
    let found: PageMedia[] = [];
    try {
      found = (await browserEval<PageMedia[]>(label, mediaScanScript)) ?? [];
    } catch (error) {
      return void toast(error instanceof Error ? error.message : String(error), "error");
    }
    if (found.length === 0) return void toast("No images or videos found on this page");
    const picked = new Set(found.map((item) => item.url));
    openSheet(
      `Page media`,
      (close) => {
        const count = h("span", { class: "media-count" });
        const go = h("button", { class: "btn btn-primary", type: "button" }) as HTMLButtonElement;
        const sync = () => {
          count.textContent = `${picked.size} of ${found.length} selected`;
          go.textContent = picked.size ? `Download ${picked.size}` : "Download";
          go.disabled = picked.size === 0;
        };
        const grid = h("div", { class: "media-grid" });
        found.forEach((item, index) => {
          const cell = h(
            "button",
            { class: "media-cell selected", type: "button", title: item.url },
            item.kind === "image"
              ? h("img", { src: item.url, alt: "", loading: "lazy", referrerPolicy: "no-referrer" })
              : h("span", { class: "media-video" }, icon("videos", 22)),
            item.width && item.height ? h("small", {}, `${item.width}\u00d7${item.height}`) : null,
            h("span", { class: "media-tick" }, icon("check", 12)),
          );
          const img = cell.querySelector("img");
          img?.addEventListener("error", () => img.replaceWith(h("span", { class: "media-video" }, icon("photos", 22))));
          cell.addEventListener("click", () => {
            if (picked.has(item.url)) picked.delete(item.url);
            else picked.add(item.url);
            cell.classList.toggle("selected", picked.has(item.url));
            sync();
          });
          grid.append(enterNow(cell, index));
        });
        go.addEventListener("click", () => {
          const urls = found.filter((item) => picked.has(item.url));
          close();
          void (async () => {
            const results = await Promise.allSettled(
              urls.map((item) => downloadsAdd({ url: item.url, referer: tab.url })),
            );
            const ok = results.filter((r) => r.status === "fulfilled").length;
            toast(ok === urls.length ? `Queued ${ok} in Downloads` : `Queued ${ok} of ${urls.length}`);
            if (ok) ctx.onOpenDownloads?.();
          })();
        });
        sync();
        return h(
          "div",
          { class: "sheet-body" },
          h(
            "div",
            { class: "media-bar" },
            count,
            h(
              "button",
              {
                class: "btn btn-ghost",
                type: "button",
                onclick: () => {
                  const all = picked.size === found.length;
                  picked.clear();
                  if (!all) found.forEach((item) => picked.add(item.url));
                  grid.querySelectorAll(".media-cell").forEach((cell, i) =>
                    cell.classList.toggle("selected", picked.has(found[i].url)),
                  );
                  sync();
                },
              },
              "Select all / none",
            ),
          ),
          grid,
          h("div", { class: "dialog-actions" }, go),
        );
      },
      { wide: true },
    );
  }

  function showEngines(): void {
    openSheet("Search engine", (close) =>
      h(
        "div",
        { class: "sheet-body" },
        h(
          "div",
          { class: "engine-list" },
          ...SEARCH_ENGINES.map((engine) =>
            h(
              "button",
              {
                class: `engine-row ${currentEngine().id === engine.id ? "active" : ""}`.trim(),
                type: "button",
                onclick: () => {
                  setEngine(engine.id);
                  close();
                  toast(`Searching with ${engine.name}`);
                  paint();
                },
              },
              h("strong", {}, engine.name),
              h("span", {}, hostOf(engine.url)),
              currentEngine().id === engine.id ? icon("check", 16) : null,
            ),
          ),
        ),
      ),
    );
  }

  // --- address suggestions (bookmarks, history, search) ----------------------

  type Row = Omit<Suggestion, "source"> & { source: Suggestion["source"] | "search" };

  /** Gives an address field its suggestion list. `submit` opens what the field holds. */
  function wireSuggest(input: HTMLInputElement, submit: () => void): HTMLElement {
    const dropdown = h("div", { class: "omnibox-suggest", role: "listbox" });
    dropdown.hidden = true;
    let rows: Row[] = [];
    let highlighted = -1;
    /** What the user typed, while the field previews a highlighted address. */
    let typed = "";
    const setOpen = (open: boolean) => {
      dropdown.hidden = !open;
      if (!open) {
        if (suggestOpen) {
          suggestOpen = false;
          void ensureEmbed();
        }
        return;
      }
      if (suggestOpen) return;
      // Snapshot first so the page stays on screen behind the list.
      void freezePage().then(() => {
        suggestOpen = !dropdown.hidden && dropdown.isConnected;
        void ensureEmbed();
      });
    };
    const open = (address?: string) => {
      if (address) input.value = address;
      setOpen(false);
      submit();
      // Leave the field, or the address of the page that loads would not show in it.
      input.blur();
      followFocus();
    };
    const paintRows = () => {
      dropdown.replaceChildren(
        ...rows.map((row, index) =>
          h(
            "div",
            {
              class: `suggest-row ${index === highlighted ? "active" : ""}`.trim(),
              role: "option",
              "aria-selected": index === highlighted ? "true" : "false",
              // mousedown, not click: the input must not blur (and close the list) first.
              onmousedown: (event: MouseEvent) => {
                event.preventDefault();
                if (event.button === 0) open(row.url);
              },
            },
            icon(row.source === "bookmark" ? "star" : row.source === "history" ? "clock" : "search", 14),
            h("strong", {}, row.title),
            row.source === "search" ? null : h("span", {}, row.url.replace(/^https?:\/\/(www\.)?/, "").replace(/\/$/, "")),
          ),
        ),
      );
    };
    input.addEventListener("input", () => {
      typed = input.value;
      const query = typed.trim();
      rows = [];
      if (query && query !== ensureSeedTab().url) {
        const looksLikeUrl = !/\s/.test(query) && (query.includes(".") || /^https?:/i.test(query));
        if (!looksLikeUrl) {
          rows.push({ title: `Search ${currentEngine().name} for \u201c${query}\u201d`, url: resolveOmnibox(query), source: "search" });
        }
        rows.push(...suggest(query));
      }
      highlighted = -1;
      paintRows();
      setOpen(rows.length > 0 && document.activeElement === input);
    });
    input.addEventListener("blur", () => setOpen(false));
    input.addEventListener("keydown", (event) => {
      if (event.key === "ArrowDown" || event.key === "ArrowUp") {
        if (rows.length === 0 || dropdown.hidden) return;
        event.preventDefault();
        // -1 is the typed text itself, one step above the first row.
        const count = rows.length + 1;
        highlighted = ((highlighted + 1 + (event.key === "ArrowDown" ? 1 : -1) + count) % count) - 1;
        const row = rows[highlighted];
        input.value = row && row.source !== "search" ? row.url : typed;
        paintRows();
      } else if (event.key === "Enter") {
        event.preventDefault();
        open(dropdown.hidden ? undefined : rows[highlighted]?.url);
      } else if (event.key === "Escape" && !dropdown.hidden) {
        input.value = typed;
        setOpen(false);
      } else if (event.key === "Escape" && input === omniboxLive) {
        const tab = ensureSeedTab();
        input.value = isNtp(tab.url) ? "" : tab.url;
        input.blur();
      }
    });
    return dropdown;
  }

  // --- vertical tab rail -----------------------------------------------------

  /** True until the click that ends a tab drag has passed; it must not switch tabs. */
  let tabDragged = false;

  /** Reorders tabs by dragging. HTML drag and drop is taken by Tauri's file drop. */
  function startTabDrag(chip: HTMLElement, event: PointerEvent): void {
    if (event.button !== 0 || (event.target as HTMLElement).closest(".browser-tab-close")) return;
    const startY = event.clientY;
    let dragging = false;
    chip.setPointerCapture(event.pointerId);
    const onMove = (move: PointerEvent) => {
      if (!dragging) {
        if (Math.abs(move.clientY - startY) < 6) return;
        dragging = true;
        tabDragged = true;
        chip.classList.add("dragging");
      }
      const middle = (el: Element) => {
        const rect = el.getBoundingClientRect();
        return rect.top + rect.height / 2;
      };
      // The neighbour moves, never this chip: re-inserting it would end the capture.
      const previous = chip.previousElementSibling;
      const next = chip.nextElementSibling;
      if (previous && move.clientY < middle(previous)) chip.after(previous);
      else if (next && move.clientY > middle(next)) strip.insertBefore(next, chip);
    };
    const onUp = () => {
      chip.removeEventListener("pointermove", onMove);
      chip.removeEventListener("pointerup", onUp);
      chip.removeEventListener("pointercancel", onUp);
      if (!dragging) return;
      chip.classList.remove("dragging");
      window.setTimeout(() => (tabDragged = false), 0);
      for (const node of strip.children) {
        const moved = (node as HTMLElement).dataset.tabId ?? "";
        const tab = tabs.get(moved);
        if (!tab) continue;
        tabs.delete(moved);
        tabs.set(moved, tab);
      }
      persistSoon();
    };
    chip.addEventListener("pointermove", onMove);
    chip.addEventListener("pointerup", onUp);
    chip.addEventListener("pointercancel", onUp);
  }

  /** Brings the strip in line with the tabs, reusing chips so icons do not reload. */
  function paintStrip(): void {
    for (const [id, chip] of chips) {
      if (tabs.has(id)) continue;
      chip.remove();
      chips.delete(id);
    }
    let cursor = strip.firstElementChild;
    for (const tab of tabs.values()) {
      let chip = chips.get(tab.id);
      if (!chip) {
        chip = tabChip(tab);
        chips.set(tab.id, chip);
      }
      syncChip(chip, tab);
      if (chip === cursor) cursor = cursor.nextElementSibling;
      else strip.insertBefore(chip, cursor);
    }
  }

  function syncChip(chip: HTMLElement, tab: BrowserTab): void {
    const active = tab.id === activeId;
    if (active && !chip.classList.contains("active")) {
      window.requestAnimationFrame(() => chip.scrollIntoView({ block: "nearest" }));
    }
    chip.classList.toggle("active", active);
    chip.classList.toggle("loading", Boolean(tab.loading));
    chip.setAttribute("aria-selected", active ? "true" : "false");
    const name = tab.title || "New tab";
    chip.title = isNtp(tab.url) ? "New tab" : `${name}\n${tab.url}`;
    const title = chip.querySelector(".tab-title");
    if (title && title.textContent !== name) title.textContent = name;
    const host = isNtp(tab.url) ? "" : hostOf(tab.url);
    if (chip.dataset.host !== host) {
      chip.dataset.host = host;
      chip.querySelector(".tab-favicon")?.replaceWith(tabFavicon(tab.url));
    }
  }

  // --- painting ------------------------------------------------------------

  function paint(): void {
    paintToken += 1;
    const token = paintToken;
    // The field that owned the list is replaced below and may not report a blur.
    suggestOpen = false;
    const tab = ensureSeedTab();

    const omnibox = h("input", {
      class: "browser-omnibox",
      type: "text",
      value: isNtp(tab.url) ? "" : tab.url,
      placeholder: `Search ${currentEngine().name} or type URL`,
      "aria-label": "Address bar",
      spellcheck: "false",
    }) as HTMLInputElement;
    omniboxLive = omnibox;

    const dropdown = wireSuggest(omnibox, () => navigateTo(omnibox.value));
    omnibox.addEventListener("focus", () => omnibox.select());

    // syncTab() below fills in the state of these.
    const navBtn = (name: string, glyph: Parameters<typeof icon>[0], title: string, action: () => void) =>
      h(
        "button",
        { class: `browser-nav-btn nav-${name}`, type: "button", title, "aria-label": title, onclick: action },
        icon(glyph, 18),
      );
    const star = h("button", { class: "omnibox-star", type: "button", onclick: toggleBookmark }, icon("star", 16));
    const zoomChip = h("button", { class: "omnibox-zoom", type: "button", title: "Reset zoom", onclick: () => changeZoom(0) });
    const omniboxWrap = h("div", { class: "browser-omnibox-wrap" }, securityChip(tab), omnibox, zoomChip, star, dropdown);

    const toolbar = h(
      "div",
      { class: "browser-toolbar" },
      navBtn("back", "back", "Back (Alt+Left)", () => void goBack()),
      navBtn("forward", "forward", "Forward (Alt+Right)", () => void goForward()),
      navBtn("reload", "refresh", "Reload", () => void (ensureSeedTab().loading ? stop() : reload())),
      omniboxWrap,
      renderExtensionIcons(),
      popupButton(),
      h(
        "button",
        {
          class: `browser-nav-btn browser-menu-btn ${menuOpen ? "active" : ""}`.trim(),
          type: "button",
          title: "Browser menu",
          "aria-label": "Browser menu",
          onclick: () => {
            if (menuOpen) {
              menuOpen = false;
              paint();
              return;
            }
            void (async () => {
              // Snapshot first so the page stays on screen behind the menu.
              await freezePage();
              closeMenus();
              menuOpen = true;
              paint();
            })();
          },
        },
        icon("more", 18),
      ),
      h("div", { class: "browser-loading", role: "progressbar", "aria-label": "Loading page", hidden: true }),
    );

    if (showSwitcher) {
      pageBox.replaceChildren(renderSwitcher());
    } else if (isNtp(tab.url)) {
      pageBox.replaceChildren(renderNtp());
    } else if (inTauri()) {
      const host = h("div", { class: "browser-embed-host", "aria-label": "Browser page" });
      if (tab.error) host.append(renderError(tab, tab.error));
      else if (freezeFrame?.tabId === tab.id) host.append(freezeImage(freezeFrame.src));
      pageBox.replaceChildren(...(findOpen && !tab.error ? [renderFindBar(), host] : [host]));
    } else {
      pageBox.replaceChildren(renderPreviewHint(tab));
    }

    // The rail stays in place, so its scroll position and icons survive a repaint.
    toolbarBox.replaceChildren(toolbar);
    paintStrip();
    syncTab(tab);
    persistSession();

    shell.querySelectorAll(":scope > .browser-menu").forEach((menu) => menu.remove());
    if (menuOpen) shell.append(renderMenu(tab));
    if (tabMenu) shell.append(renderTabMenu(tabMenu));

    // The DOM above may have replaced the host rectangle; place the native
    // page over it once layout settles.
    requestAnimationFrame(() => {
      if (token === paintToken && owner === embedOwner) void ensureEmbed();
    });
  }

  function renderFindBar(): HTMLElement {
    const input = h("input", {
      class: "find-input",
      type: "text",
      value: findQuery,
      placeholder: "Find in page",
      "aria-label": "Find in page",
      spellcheck: "false",
    }) as HTMLInputElement;
    findInput = input;
    input.addEventListener("input", () => {
      findQuery = input.value;
      void runFind(false, true);
    });
    input.addEventListener("keydown", (event) => {
      if (event.key === "Enter") {
        event.preventDefault();
        void runFind(event.shiftKey);
      } else if (event.key === "Escape") {
        event.preventDefault();
        closeFind();
      }
    });
    const step = (name: string, rotate: string, backwards: boolean) =>
      h(
        "button",
        {
          class: `find-btn ${rotate}`,
          type: "button",
          title: name,
          "aria-label": name,
          onclick: () => void runFind(backwards),
        },
        icon("chevron", 16),
      );
    return h(
      "div",
      { class: "find-bar", role: "search" },
      icon("search", 15),
      input,
      h("span", { class: `find-status ${findStatus === "No matches" ? "none" : ""}`.trim() }, findStatus),
      step("Previous match", "up", true),
      step("Next match", "down", false),
      h("button", { class: "find-btn", type: "button", title: "Close", "aria-label": "Close find", onclick: closeFind }, icon("close", 14)),
    );
  }

  paintHook = paint;

  // --- navigation helpers ---------------------------------------------------

  function activeLabel(): string | null {
    const tab = tabs.size > 0 ? ensureSeedTab() : null;
    return tab && liveTabs.has(tab.id) ? webviewLabel(tab.id) : null;
  }

  async function goBack(): Promise<void> {
    const label = activeLabel();
    if (!inTauri() || !label) return;
    await browserBack(label).catch(() => toast("Open a page first"));
  }

  async function goForward(): Promise<void> {
    const label = activeLabel();
    if (!inTauri() || !label) return;
    await browserForward(label).catch(() => toast("Open a page first"));
  }

  async function reload(): Promise<void> {
    const label = activeLabel();
    if (!inTauri() || !label) return;
    // After a failure the page behind is an error page; open the wanted address.
    const failed = ensureSeedTab().error?.url;
    await (failed ? browserNavigate(label, failed) : browserReload(label)).catch(() => undefined);
  }

  async function stop(): Promise<void> {
    const label = activeLabel();
    if (!inTauri() || !label) return;
    await browserStop(label).catch(() => undefined);
  }

  /** Opens an address (or search) in the current tab. */
  function navigateTo(raw: string, title?: string): void {
    const tab = ensureSeedTab();
    const url = resolveOmnibox(raw);
    const inPlace = !isNtp(url) && !isNtp(tab.url) && !showSwitcher && !tab.error;
    tab.url = url;
    tab.title = title || (isNtp(url) ? "New tab" : hostOf(url));
    tab.error = undefined;
    showSwitcher = false;
    if (liveTabs.has(tab.id)) {
      void browserNavigate(webviewLabel(tab.id), isNtp(url) ? "about:blank" : url).catch((error) =>
        toast(String(error), "error"),
      );
    }
    if (inPlace) {
      syncTab(tab);
      persistSoon();
      void ensureEmbed();
    } else paint();
  }

  function activateTab(id: string): void {
    if (id === activeId && !showSwitcher && !anyMenuOpen()) {
      // Already shown; only a newly inserted tab still needs its first paint.
      if (chips.get(id)?.classList.contains("active")) return;
    }
    activeId = id;
    showSwitcher = false;
    closeMenus();
    paint();
  }

  function newTab(after?: string): void {
    const id = uid();
    insertTab({ id, url: "about:blank", title: "New tab" }, after);
    activateTab(id);
  }

  function duplicateTab(tab: BrowserTab): void {
    const id = uid();
    insertTab({ id, url: tab.url, title: tab.title, mobile: tab.mobile }, tab.id);
    activateTab(id);
  }

  /** Right-click menu of a tab. */
  function renderTabMenu(at: { id: string; x: number; y: number }): HTMLElement | "" {
    const tab = tabs.get(at.id);
    if (!tab) return "";
    const ids = [...tabs.keys()];
    const below = ids.slice(ids.indexOf(tab.id) + 1);
    const sep = () => h("div", { class: "browser-menu-sep", role: "separator" });
    const row = (label: string, action: () => void, shortcut = "", disabled = false) =>
      h(
        "button",
        {
          class: "browser-menu-item",
          type: "button",
          role: "menuitem",
          disabled,
          onclick: () => {
            closeMenus();
            paint();
            action();
          },
        },
        h("span", { class: "browser-menu-label" }, label),
        shortcut ? h("kbd", { class: "browser-menu-kbd" }, shortcut) : null,
      );
    const menu = h(
      "div",
      { class: "browser-menu tab-menu", role: "menu" },
      row("New tab below", () => newTab(tab.id)),
      row("Reload", () => {
        activateTab(tab.id);
        void reload();
      }, "", isNtp(tab.url)),
      row("Duplicate", () => duplicateTab(tab)),
      sep(),
      row("Close", () => closeTab(tab.id), "Ctrl+W"),
      row("Close other tabs", () => ids.forEach((id) => id !== tab.id && closeTab(id)), "", ids.length < 2),
      row("Close tabs below", () => below.forEach(closeTab), "", below.length === 0),
      sep(),
      row("Reopen closed tab", reopenClosed, "Ctrl+Shift+T", closedTabs.length === 0),
    );
    // Keep the whole menu inside the view near its bottom edge.
    const box = shell.getBoundingClientRect();
    menu.style.left = `${at.x - box.left}px`;
    menu.style.top = `${Math.max(4, Math.min(at.y - box.top, box.height - 290))}px`;
    return menu;
  }

  function tabFavicon(url: string): HTMLElement {
    const src = isNtp(url) ? "" : faviconUrl(url);
    if (!src) return h("span", { class: "tab-favicon fallback" }, icon("globe", 12));
    const img = h("img", { class: "tab-favicon", src, alt: "", loading: "lazy" }) as HTMLImageElement;
    img.addEventListener("error", () => {
      img.replaceWith(h("span", { class: "tab-favicon fallback" }, icon("globe", 12)));
    });
    return img;
  }

  function tabChip(tab: BrowserTab): HTMLElement {
    // syncChip() fills in the title, icon and state.
    const chip = h(
      "div",
      {
        class: "browser-tab",
        role: "tab",
        dataset: { tabId: tab.id },
        onclick: () => {
          if (!tabDragged) activateTab(tab.id);
        },
        onpointerdown: (event: PointerEvent) => startTabDrag(chip, event),
        // Middle press would start auto-scroll in a long strip instead of closing.
        onmousedown: (event: MouseEvent) => {
          if (event.button === 1) event.preventDefault();
        },
        onauxclick: (event: MouseEvent) => {
          if (event.button === 1) {
            event.preventDefault();
            closeTab(tab.id);
          }
        },
        oncontextmenu: (event: MouseEvent) => {
          event.preventDefault();
          const at = { id: tab.id, x: event.clientX, y: event.clientY };
          // Snapshot first so the page stays on screen behind the menu.
          void freezePage().then(() => {
            closeMenus();
            tabMenu = at;
            paint();
          });
        },
      },
      h("span", { class: "tab-favicon fallback" }, icon("globe", 12)),
      h("span", { class: "tab-title" }),
      h(
        "button",
        {
          class: "browser-tab-close",
          type: "button",
          title: "Close tab",
          "aria-label": "Close tab",
          onclick: (event: Event) => {
            event.stopPropagation();
            closeTab(tab.id);
          },
        },
        icon("close", 12),
      ),
    );
    return enterOnce(chip, `browser-tab:${tab.id}`);
  }

  function closeTab(id: string): void {
    const closing = tabs.get(id);
    if (!closing) return;
    if (!isNtp(closing.url)) {
      closedTabs.push({ id, url: closing.url, title: closing.title, mobile: closing.mobile });
      if (closedTabs.length > 20) closedTabs.shift();
    }
    const ids = [...tabs.keys()];
    const at = ids.indexOf(id);
    tabs.delete(id);
    // The next tab takes its place, or the one before when it was the last.
    if (activeId === id) activeId = ids[at + 1] ?? ids[at - 1] ?? null;
    ensureSeedTab();
    paint();
    closePage(id);
  }

  /** Destroys a tab's page, after any opening of it that is still under way. */
  function closePage(id: string): void {
    cancelSleep(id);
    embedChain = embedChain.then(async () => {
      if (!liveTabs.delete(id)) return;
      tabBounds.delete(id);
      if (visibleTabId === id) {
        visibleTabId = null;
        leaveFullscreen();
      }
      await browserClose(webviewLabel(id)).catch(() => undefined);
    });
  }

  function renderPreviewHint(tab: BrowserTab): HTMLElement {
    return h(
      "div",
      { class: "browser-open-hint" },
      h("div", { class: "browser-page-favicon" }, tabFavicon(tab.url)),
      h("h2", {}, tab.title || hostOf(tab.url)),
      h("p", {}, tab.url),
      h(
        "div",
        { class: "inline-actions" },
        h(
          "button",
          { class: "btn btn-primary", type: "button", onclick: () => window.open(tab.url, "_blank") },
          icon("external", 16),
          "Open in a browser",
        ),
      ),
    );
  }

  function renderNtp(): HTMLElement {
    const search = h("input", {
      class: "ntp-search",
      type: "search",
      placeholder: `Search ${currentEngine().name} or type a URL`,
      "aria-label": "Search or type URL",
      autocomplete: "off",
    }) as HTMLInputElement;
    const list = wireSuggest(search, () => {
      if (search.value.trim()) navigateTo(search.value);
    });
    const searchWrap = h("div", { class: "ntp-search-wrap" }, icon("search", 18), search, list);
    window.requestAnimationFrame(() => search.focus({ preventScroll: true }));

    const engines = h(
      "div",
      { class: "ntp-engines", role: "radiogroup", "aria-label": "Search engine" },
      ...SEARCH_ENGINES.map((engine) =>
        h(
          "button",
          {
            class: `ntp-engine ${currentEngine().id === engine.id ? "active" : ""}`.trim(),
            type: "button",
            role: "radio",
            "aria-checked": currentEngine().id === engine.id ? "true" : "false",
            onclick: () => {
              setEngine(engine.id);
              paint();
            },
          },
          engine.name,
        ),
      ),
    );

    const recent = loadHistory().slice(0, 5);
    const recentList = recent.length
      ? h(
          "section",
          { class: "ntp-recent" },
          h("h3", {}, "Pick up where you left off"),
          ...recent.map((entry, index) =>
            enterNow(
              h(
                "button",
                { class: "ntp-recent-row", type: "button", onclick: () => openUrlInTab(entry.url, entry.title) },
                favicon(entry.url),
                h("strong", {}, entry.title || hostOf(entry.url)),
                h("span", {}, hostOf(entry.url)),
              ),
              index,
            ),
          ),
        )
      : null;

    const shortcuts = loadShortcuts();
    const grid = h("div", { class: "ntp-grid" });
    shortcuts.forEach((sc, index) => {
      grid.append(
        enterOnce(
          h(
            "button",
            {
              class: "ntp-tile",
              type: "button",
              title: sc.url,
              onclick: () => openUrlInTab(sc.url, sc.title),
              oncontextmenu: (event: MouseEvent) => {
                event.preventDefault();
                removeShortcut(sc.id);
                paint();
              },
            },
            favicon(sc.url),
            h("span", {}, sc.title),
          ),
          `ntp:${sc.id}`,
          index,
        ),
      );
    });
    if (shortcuts.length < 7) {
      grid.append(
        h(
          "button",
          {
            class: "ntp-tile add",
            type: "button",
            onclick: () => {
              void (async () => {
                const url = await promptDialog({
                  title: "Add shortcut",
                  label: "URL",
                  placeholder: "example.com",
                  confirmLabel: "Next",
                });
                if (url === null) return;
                const resolved = resolveOmnibox(url);
                const title = await promptDialog({
                  title: "Shortcut name",
                  label: "Name",
                  value: hostOf(resolved),
                  confirmLabel: "Add",
                });
                if (title === null) return;
                addShortcut(title, resolved);
                paint();
              })();
            },
          },
          icon("plus", 22),
          h("span", {}, "Add"),
        ),
      );
    }

    return h(
      "div",
      { class: "ntp" },
      h("div", { class: "ntp-logo" }, "Browse"),
      searchWrap,
      engines,
      grid,
      recentList,
      h(
        "div",
        { class: "ntp-links" },
        h("button", { class: "btn btn-ghost", type: "button", onclick: () => showHistory() }, icon("clock", 16), "History"),
        h("button", { class: "btn btn-ghost", type: "button", onclick: () => showBookmarks() }, icon("bookmark", 16), "Bookmarks"),
        h(
          "button",
          { class: "btn btn-ghost", type: "button", onclick: () => ctx.onOpenDownloads?.() },
          icon("download", 16),
          "Downloads",
        ),
      ),
    );
  }

  function favicon(url: string): HTMLElement {
    const src = faviconUrl(url);
    if (!src) return h("div", { class: "ntp-favicon fallback" }, icon("globe", 18));
    const img = h("img", { class: "ntp-favicon", src, alt: "", loading: "lazy" }) as HTMLImageElement;
    img.addEventListener("error", () => {
      img.replaceWith(h("div", { class: "ntp-favicon fallback" }, icon("globe", 18)));
    });
    return img;
  }

  function openUrlInTab(raw: string, title?: string): void {
    navigateTo(raw, title);
  }

  // --- tab switcher --------------------------------------------------------

  function renderSwitcher(): HTMLElement {
    const fresh = switcherFresh;
    switcherFresh = false;
    const grid = h("div", { class: "tab-switcher-grid" });
    let slot = 0;
    for (const tab of tabs.values()) {
      const card = h(
        "article",
        {
          class: `tab-card ${tab.id === activeId ? "active" : ""}`.trim(),
          dataset: { tabId: tab.id },
        },
        h(
          "button",
          {
            class: "tab-card-body",
            type: "button",
            onclick: () => {
              activeId = tab.id;
              showSwitcher = false;
              paint();
            },
          },
          h("strong", {}, tab.title || "New tab"),
          h("span", {}, isNtp(tab.url) ? "New tab page" : hostOf(tab.url)),
        ),
        h(
          "button",
          {
            class: "icon-btn",
            type: "button",
            title: "Close tab",
            onclick: (event: Event) => {
              event.stopPropagation();
              closeTab(tab.id);
            },
          },
          icon("close", 14),
        ),
      );
      grid.append(fresh ? enterNow(card, slot++) : card);
    }
    return h(
      "div",
      { class: "tab-switcher" },
      h(
        "div",
        { class: "tab-switcher-bar" },
        h("h2", {}, "Tabs"),
        h(
          "button",
          { class: "btn btn-primary", type: "button", onclick: () => newTab() },
          icon("plus", 16),
          "New tab",
        ),
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: () => {
              const ids = [...tabs.keys()];
              tabs.clear();
              ensureSeedTab();
              showSwitcher = false;
              paint();
              ids.forEach(closePage);
            },
          },
          "Close all",
        ),
      ),
      grid,
    );
  }

  // --- menu & sheets --------------------------------------------------------

  function menuItem(
    iconName: Parameters<typeof icon>[0],
    label: string,
    action: () => void,
    danger = false,
    shortcut?: string,
  ): HTMLElement {
    return h(
      "button",
      {
        class: `browser-menu-item ${danger ? "danger-text" : ""}`.trim(),
        type: "button",
        role: "menuitem",
        onclick: () => {
          menuOpen = false;
          paint();
          action();
        },
      },
      icon(iconName, 16),
      h("span", { class: "browser-menu-label" }, label),
      shortcut ? h("kbd", { class: "browser-menu-kbd" }, shortcut) : null,
    );
  }

  function renderMenu(tab: BrowserTab): HTMLElement {
    const sep = () => h("div", { class: "browser-menu-sep", role: "separator" });
    const live = !isNtp(tab.url);
    const zoom = Math.round(zoomFor(tab.url) * 100);
    const zoomBtn = (label: string, title: string, action: () => void) =>
      h(
        "button",
        { class: "menu-zoom-btn", type: "button", title, "aria-label": title, onclick: action },
        label,
      );
    return h(
      "div",
      { class: "browser-menu", role: "menu" },
      menuItem("plus", "New tab", newTab, false, "Ctrl+T"),
      menuItem("restore", "Reopen closed tab", reopenClosed, false, "Ctrl+Shift+T"),
      menuItem("tabs", "Tab switcher", () => {
        showSwitcher = true;
        switcherFresh = true;
        paint();
      }),
      sep(),
      live ? menuItem("search", "Find in page", openFind, false, "Ctrl+F") : null,
      live
        ? h(
            "div",
            { class: "menu-zoom", role: "group", "aria-label": "Zoom" },
            h("span", {}, "Zoom"),
            zoomBtn("\u2212", "Zoom out", () => {
              changeZoom(-1);
              updateZoomChip(tab);
            }),
            h("span", { class: "menu-zoom-value" }, `${zoom}%`),
            zoomBtn("+", "Zoom in", () => {
              changeZoom(1);
              updateZoomChip(tab);
            }),
            zoomBtn("Reset", "Reset zoom", () => {
              changeZoom(0);
              updateZoomChip(tab);
            }),
          )
        : null,
      live ? menuItem("captions", "Reader view", () => void readerMode()) : null,
      live
        ? menuItem("globe", tab.mobile ? "Request desktop site" : "Request mobile site", toggleMobile)
        : null,
      live ? menuItem("photos", "Save images & videos\u2026", () => void saveMedia()) : null,
      live ? menuItem("share", "Print\u2026", printPage) : null,
      sep(),
      live
        ? menuItem("bookmark", "Bookmark this page", () => {
            addBookmark(tab.title || hostOf(tab.url), tab.url);
            toast("Bookmarked");
            paint();
          }, false, "Ctrl+D")
        : null,
      live
        ? menuItem("download", "Download page", () => {
            void downloadsAdd({ url: tab.url, referer: tab.url })
              .then(() => {
                toast("Queued in Downloads");
                ctx.onOpenDownloads?.();
              })
              .catch((error) => toast(String(error), "error"));
          })
        : null,
      live
        ? menuItem("external", "Open in system browser", () => {
            void openUrl(tab.url).catch((error) => toast(String(error), "error"));
          })
        : null,
      sep(),
      menuItem("bookmark", "Bookmarks", () => showBookmarks()),
      menuItem("clock", "History", () => showHistory()),
      menuItem("download", "Downloads", () => ctx.onOpenDownloads?.()),
      menuItem("puzzle", "Extensions", () => showExtensions()),
      menuItem("expand", "Popup windows", () => showPopupSheet()),
      menuItem("search", `Search engine \u00b7 ${currentEngine().name}`, showEngines),
      sep(),
      menuItem(
        "trash",
        "Clear browsing data",
        () => {
          void clearBrowsingData();
        },
        true,
      ),
    );
  }

  async function clearBrowsingData(): Promise<void> {
    const ok = await askDialog({
      title: "Clear browsing data?",
      body: h("p", {}, "Clears VGallery history plus the browser cache and cookies for open pages."),
      actions: [
        { label: "Cancel", value: false },
        { label: "Clear data", value: true, danger: true, primary: true },
      ],
    });
    if (!ok) return;
    clearHistory();
    for (const id of liveTabs) {
      await browserClearData(webviewLabel(id)).catch(() => undefined);
    }
    toast("History and cache cleared");
  }

  /** A searchable list sheet shared by Bookmarks and History. */
  function showLinkSheet(
    title: string,
    load: () => BrowserLink[],
    empty: string,
    options: { onRemove?: (link: BrowserLink) => void; onClear?: () => void } = {},
  ): void {
    openSheet(title, (close) => {
      const list = h("div", { class: "link-list" });
      const search = h("input", {
        class: "dialog-input sheet-search",
        type: "search",
        placeholder: `Search ${title.toLowerCase()}`,
        "aria-label": `Search ${title.toLowerCase()}`,
      }) as HTMLInputElement;
      const render = () => {
        while (list.firstChild) list.removeChild(list.firstChild);
        const all = load();
        const items = searchLinks(all, search.value);
        if (items.length === 0) {
          list.append(h("p", { class: "sheet-note" }, all.length === 0 ? empty : "Nothing matches."));
          return;
        }
        items.slice(0, 200).forEach((entry, index) => {
          const row: HTMLElement = enterNow(
            linkRow(
              entry,
              options.onRemove
                ? () => {
                    void animateOut(row).then(() => {
                      options.onRemove?.(entry);
                      render();
                    });
                  }
                : undefined,
              () => {
                close();
                openUrlInTab(entry.url, entry.title);
              },
            ),
            index,
          );
          list.append(row);
        });
      };
      search.addEventListener("input", render);
      render();
      window.requestAnimationFrame(() => search.focus({ preventScroll: true }));
      return h(
        "div",
        { class: "sheet-body" },
        search,
        list,
        options.onClear
          ? h(
              "div",
              { class: "dialog-actions" },
              h(
                "button",
                {
                  class: "btn btn-ghost",
                  type: "button",
                  onclick: () => {
                    options.onClear?.();
                    render();
                  },
                },
                "Clear all",
              ),
            )
          : null,
      );
    });
  }

  function showBookmarks(): void {
    showLinkSheet("Bookmarks", loadBookmarks, "No bookmarks yet.", {
      onRemove: (entry) => removeBookmark(entry.id),
    });
  }

  function showHistory(): void {
    showLinkSheet("History", loadHistory, "No history yet.", {
      onRemove: (entry) => removeHistory(entry.id),
      onClear: () => clearHistory(),
    });
  }

  // --- extension toolbar icons --------------------------------------------

  function refreshExtensions(): void {
    extensionsList()
      .then((items) => {
        // Usually nothing changed; a repaint would drop what is being typed.
        if (JSON.stringify(items) === JSON.stringify(extensionItems)) return;
        extensionItems = items;
        if (extensionMenuId && !items.some((item) => item.id === extensionMenuId)) {
          extensionMenuId = null;
        }
        paintHook?.();
      })
      .catch(() => undefined);
  }

  /** Chrome-style row of puzzle icons between the omnibox and the ⋮ button. */
  function renderExtensionIcons(): HTMLElement | null {
    if (extensionItems.length === 0) return null;
    return h(
      "div",
      { class: "ext-icons", role: "toolbar", "aria-label": "Extensions" },
      ...extensionItems.map((item) => {
        const button = h(
          "button",
          {
            class: `ext-icon-btn ${extensionMenuId === item.id ? "active" : ""} ${
              item.enabled ? "" : "disabled-ext"
            }`.trim(),
            type: "button",
            title: item.name,
            "aria-label": item.name,
            onclick: (event: Event) => {
              event.stopPropagation();
              const opening = extensionMenuId !== item.id;
              // Snapshot first: the menu hangs over the page, which hides while it is open.
              void (opening ? freezePage() : Promise.resolve()).then(() => {
                closeMenus();
                if (opening) extensionMenuId = item.id;
                paint();
              });
            },
          },
          item.icon
            ? h("img", { class: "ext-icon", src: item.icon, alt: "" })
            : icon("puzzle", 18),
        );
        const menu = extensionMenuId === item.id ? renderExtensionMenu(item) : null;
        return h("div", { class: "ext-icon-wrap" }, button, menu);
      }),
    );
  }

  function extMenuRow(label: string, action: () => void, disabled = false): HTMLElement {
    return h(
      "button",
      {
        class: "browser-menu-item",
        type: "button",
        role: "menuitem",
        disabled,
        onclick: () => {
          extensionMenuId = null;
          paint();
          action();
        },
      },
      label,
    );
  }

  /** Per-extension dropdown, like Chrome's right-click menu on a toolbar icon. */
  function renderExtensionMenu(item: BrowserExtensionInfo): HTMLElement {
    const sep = () => h("div", { class: "browser-menu-sep", role: "separator" });
    return h(
      "div",
      { class: "browser-menu extension-menu", role: "menu" },
      h(
        "div",
        { class: "extension-menu-head" },
        h("strong", {}, item.name),
        h("span", {}, item.enabled ? "Enabled" : "Disabled"),
      ),
      sep(),
      extMenuRow("Options", () => showExtensionDetails(item), !item.enabled),
      extMenuRow(item.enabled ? "Disable" : "Enable", () => {
        extensionsSetEnabled(item.id, !item.enabled)
          .then(refreshExtensions)
          .catch((error) => toast(String(error), "error"));
      }),
      sep(),
      extMenuRow("Remove from VGallery", () => {
        void askDialog({
          title: "Remove extension?",
          body: h("p", {}, `${item.name} will be removed from the browser.`),
          actions: [
            { label: "Cancel", value: false },
            { label: "Remove", value: true, danger: true, primary: true },
          ],
        }).then((ok) => {
          if (!ok) return;
          extensionsRemove(item.id)
            .then(refreshExtensions)
            .catch((error) => toast(String(error), "error"));
        });
      }),
    );
  }

  /** Extension info (and its real options page, when the manifest has one). */
  function showExtensionDetails(item: BrowserExtensionInfo): void {
    openSheet(item.name, () =>
      h(
        "div",
        { class: "sheet-body extension-details" },
        h("p", { class: "sheet-note" }, `ID: ${item.id}`),
        item.options
          ? h(
              "button",
              {
                class: "btn btn-primary",
                type: "button",
                onclick: () => openUrlInTab(item.options!),
              },
              icon("settings", 16),
              "Open options page",
            )
          : h(
              "p",
              { class: "sheet-note" },
              "This extension has no options page in its manifest.",
            ),
      ),
    );
  }

  // --- popup windows -------------------------------------------------------

  /** Pushes the popup rules for a tab's current URL into its webview. */
  function syncPopup(tab?: BrowserTab): void {
    if (!inTauri()) return;
    const target = tab ?? ensureSeedTab();
    if (!liveTabs.has(target.id)) return;
    const cfg = popupConfigFor(target.url);
    void browserPopupConfig(webviewLabel(target.id), cfg.enabled, cfg.mode).catch(() => undefined);
  }

  /** Toolbar button with the extension-style ON badge for the current site. */
  function popupButton(): HTMLElement {
    const tab = ensureSeedTab();
    const cfg = popupConfigFor(tab.url);
    return h(
      "button",
      {
        class: `browser-nav-btn popup-btn ${cfg.enabled ? "active" : ""}`.trim(),
        type: "button",
        title: cfg.enabled ? `Popup windows on for ${cfg.host}` : "Popup windows",
        "aria-label": "Popup windows",
        onclick: () => {
          void (async () => {
            // Snapshot first so the page stays on screen behind the sheet.
            await freezePage();
            showPopupSheet();
          })();
        },
      },
      icon("expand", 18),
      cfg.enabled ? h("span", { class: "popup-badge" }, "ON") : null,
    );
  }

  /** Settings sheet: current site, mode, size and every saved site. */
  function showPopupSheet(): void {
    const body = h("div", { class: "sheet-body popup-sheet" });

    const refresh = () => {
      const tab = ensureSeedTab();
      const hostname = popupHostOf(tab.url);
      const sites = loadPopupSites();
      const settings = loadPopupSettings();
      const rule = hostname ? findPopupRule(sites, hostname) : null;

      const sizeFigures = h("span", { class: "popup-size-figures" });
      popupBoundsGet()
        .then((bounds: PopupBounds) => {
          sizeFigures.textContent = `${Math.round(bounds.width)} × ${Math.round(bounds.height)}`;
        })
        .catch(() => {
          sizeFigures.textContent = `${settings.width} × ${settings.height}`;
        });

      const siteRows: HTMLElement[] =
        sites.length > 0
          ? sites.map((item, index) =>
              enterOnce(
                h(
                  "div",
                  { class: "link-row popup-site-row" },
                h(
                  "div",
                  { class: "link-row-main" },
                  h("strong", {}, item.host),
                  h(
                    "label",
                    { class: "popup-subdomains" },
                    h("input", {
                      type: "checkbox",
                      checked: item.includeSubdomains,
                      onchange: (event: Event) => {
                        const checked = (event.target as HTMLInputElement).checked;
                        savePopupSites(
                          loadPopupSites().map((entry) =>
                            entry.host === item.host
                              ? { ...entry, includeSubdomains: checked }
                              : entry,
                          ),
                        );
                        syncPopup();
                      },
                    }),
                    "Subdomains",
                  ),
                ),
                h(
                  "button",
                  {
                    class: "icon-btn",
                    type: "button",
                    title: "Remove",
                    onclick: () => {
                      savePopupSites(loadPopupSites().filter((entry) => entry.host !== item.host));
                      syncPopup();
                      refresh();
                      paintHook?.();
                    },
                  },
                  icon("close", 14),
                ),
              ),
              `popup-site:${item.host}`,
              index,
            ),
          )
          : [h("p", { class: "sheet-note" }, "No sites yet. Turn on the site you are on, or add a domain below.")];

      const addInput = h("input", {
        class: "search-input",
        type: "text",
        placeholder: "example.com",
        spellcheck: "false",
        "aria-label": "Domain",
      }) as HTMLInputElement;
      const addError = h("p", { class: "sheet-note" });
      const addSite = () => {
        const parsed = parseSiteInput(addInput.value);
        if ("error" in parsed) {
          addError.textContent = parsed.error;
          return;
        }
        if (loadPopupSites().some((entry) => entry.host === parsed.host)) {
          addError.textContent = `${parsed.host} is already saved.`;
          return;
        }
        const next = loadPopupSites();
        next.push({ host: parsed.host, includeSubdomains: true, createdAt: Date.now() });
        next.sort((a, b) => a.host.localeCompare(b.host));
        savePopupSites(next);
        addInput.value = "";
        addError.textContent = "";
        syncPopup();
        refresh();
        paintHook?.();
      };

      body.replaceChildren(
        h(
          "div",
          { class: "popup-current" },
          h(
            "div",
            { class: "link-row-main" },
            h("strong", {}, hostname || "No page open"),
            h("span", {}, rule ? "Links open in a popup window" : "Popup windows off on this site"),
          ),
          h(
            "button",
            {
              class: `switch ${rule ? "on" : ""}`.trim(),
              type: "button",
              role: "switch",
              "aria-checked": String(Boolean(rule)),
              disabled: !hostname,
              title: rule ? "Turn off for this site" : "Turn on for this site",
              onclick: () => {
                if (rule) {
                  savePopupSites(loadPopupSites().filter((entry) => entry.host !== rule.host));
                } else {
                  const next = loadPopupSites();
                  next.push({ host: stripWww(hostname), includeSubdomains: true, createdAt: Date.now() });
                  next.sort((a, b) => a.host.localeCompare(b.host));
                  savePopupSites(next);
                }
                syncPopup();
                refresh();
                paintHook?.();
              },
            },
            "",
          ),
        ),
        h("div", { class: "field-label" }, "Which clicks open a popup"),
        h(
          "div",
          { class: "popup-mode" },
          ...(
            [
              ["newtab", "New-tab links only"],
              ["all", "Every link"],
            ] as const
          ).map(([value, label]) =>
            h(
              "button",
              {
                class: `popup-mode-btn ${settings.mode === value ? "active" : ""}`.trim(),
                type: "button",
                onclick: () => {
                  savePopupSettings({ mode: value });
                  syncPopup();
                  refresh();
                },
              },
              label,
            ),
          ),
        ),
        h(
          "p",
          { class: "sheet-note" },
          "Hold Alt while clicking to let the page handle a link normally.",
        ),
        h(
          "div",
          { class: "popup-size" },
          h("span", {}, "Popup size"),
          sizeFigures,
          h(
            "button",
            {
              class: "text-btn",
              type: "button",
              onclick: () => {
                void popupBoundsReset()
                  .then((bounds: PopupBounds) => {
                    sizeFigures.textContent = `${Math.round(bounds.width)} × ${Math.round(bounds.height)}`;
                  })
                  .catch((error) => toast(String(error), "error"));
              },
            },
            "Reset",
          ),
          h(
            "button",
            {
              class: "text-btn",
              type: "button",
              onclick: () => {
                const url = ensureSeedTab().url;
                if (!/^https?:/i.test(url)) {
                  toast("Open a web page first");
                  return;
                }
                void popupOpen(url).catch((error) => toast(String(error), "error"));
              },
            },
            "Test popup",
          ),
        ),
        h(
          "p",
          { class: "sheet-note" },
          "Drag any edge or corner of the popup to resize. The next one opens at the size and place you left it.",
        ),
        h("div", { class: "field-label" }, "Saved sites"),
        h("div", { class: "link-list" }, ...siteRows),
        h(
          "div",
          { class: "popup-add" },
          addInput,
          h("button", { class: "btn btn-ghost", type: "button", onclick: addSite }, icon("plus", 16), "Add site"),
        ),
        addError,
      );
    };

    refresh();
    openSheet("Popup windows", () => body, { wide: true });
  }

  // --- extensions ----------------------------------------------------------

  function showExtensions(): void {
    openSheet(
      "Extensions",
      () => {
        const body = h("div", { class: "sheet-body extensions-body" });
        const list = h("div", { class: "link-list" });

        const refresh = () => {
          list.replaceChildren(h("p", { class: "sheet-note" }, "Loading extensions…"));
          extensionsList()
            .then((items) => {
              extensionItems = items;
              paintHook?.();
              if (items.length === 0) {
                list.replaceChildren(
                  h(
                    "p",
                    { class: "sheet-note" },
                    "No extensions installed. Add an unpacked extension folder or a .zip / .crx file.",
                  ),
                );
                return;
              }
              list.replaceChildren(
                ...items.map((item, index) =>
                  enterOnce(extensionRow(item, refresh), `extension:${item.id}`, index),
                ),
              );
            })
            .catch((error) =>
              list.replaceChildren(
                h("p", { class: "sheet-note" }, error instanceof Error ? error.message : String(error)),
              ),
            );
        };

        const add = (path?: string) => {
          if (!path) return;
          extensionsAdd(path)
            .then(() => {
              toast("Extension added");
              refresh();
            })
            .catch((error) => toast(String(error), "error"));
        };

        const pickFolder = () => {
          void openDialog({ directory: true, multiple: false, title: "Pick an unpacked extension folder" })
            .then((picked) => add(typeof picked === "string" ? picked : undefined))
            .catch((error) => toast(String(error), "error"));
        };

        const pickArchive = () => {
          void openDialog({
            multiple: false,
            title: "Pick a .zip or .crx extension",
            filters: [{ name: "Chrome extension", extensions: ["zip", "crx"] }],
          })
            .then((picked) => add(typeof picked === "string" ? picked : undefined))
            .catch((error) => toast(String(error), "error"));
        };

        body.append(
          h(
            "p",
            { class: "sheet-note" },
            "Runs unpacked Chrome extensions (Manifest V3) inside the VGallery browser. Icons appear in the toolbar; click one for Options, Enable/Disable or Remove. Action popups are not supported by WebView2, but options pages open as tabs.",
          ),
          h(
            "div",
            { class: "extensions-actions" },
            h(
              "button",
              { class: "btn btn-primary", type: "button", onclick: pickFolder },
              icon("folder", 16),
              "Load unpacked",
            ),
            h(
              "button",
              { class: "btn btn-ghost", type: "button", onclick: pickArchive },
              icon("download", 16),
              "Install .zip / .crx",
            ),
          ),
          list,
        );
        refresh();
        return body;
      },
      { wide: true },
    );
  }

  function extensionRow(item: BrowserExtensionInfo, onChange: () => void): HTMLElement {
    const toggle = h(
      "button",
      {
        class: `switch ${item.enabled ? "on" : ""}`.trim(),
        type: "button",
        role: "switch",
        "aria-checked": String(item.enabled),
        title: item.enabled ? "Disable" : "Enable",
        onclick: () => {
          extensionsSetEnabled(item.id, !item.enabled)
            .then(onChange)
            .catch((error) => toast(String(error), "error"));
        },
      },
      "",
    );
    const remove = h(
      "button",
      {
        class: "icon-btn",
        type: "button",
        title: "Remove",
        onclick: () => {
          void askDialog({
            title: "Remove extension?",
            body: h("p", {}, `${item.name} will be removed from the browser.`),
            actions: [
              { label: "Cancel", value: false },
              { label: "Remove", value: true, danger: true, primary: true },
            ],
          }).then((ok) => {
            if (!ok) return;
            extensionsRemove(item.id)
              .then(onChange)
              .catch((error) => toast(String(error), "error"));
          });
        },
      },
      icon("close", 14),
    );
    return h(
      "div",
      { class: "link-row extension-row" },
      h(
        "span",
        { class: "extension-icon" },
        icon("puzzle", 18),
      ),
      h(
        "div",
        { class: "link-row-main" },
        h("strong", {}, item.name || "Extension"),
        h("span", {}, item.id),
      ),
      toggle,
      remove,
    );
  }

  function linkRow(link: BrowserLink, onRemove?: () => void, onOpen?: () => void): HTMLElement {    return h(
      "div",
      { class: "link-row" },
      favicon(link.url),
      h(
        "button",
        {
          class: "link-row-main",
          type: "button",
          onclick: () => {
            if (onOpen) onOpen();
            else openUrlInTab(link.url, link.title);
          },
        },
        h("strong", {}, link.title),
        h("span", {}, hostOf(link.url)),
      ),
      onRemove
        ? h("button", { class: "icon-btn", type: "button", title: "Remove", onclick: onRemove }, icon("close", 14))
        : null,
    );
  }

  paint();
  refreshExtensions();
  // The page may have moved on while another screen was open and nobody listened.
  const shown = ensureSeedTab();
  if (inTauri() && liveTabs.has(shown.id) && !isNtp(shown.url)) {
    void browserCurrentUrl(webviewLabel(shown.id))
      .then((url) => tabMoved(shown, url))
      .catch(() => undefined);
  }
  return () => {
    overlayWatch.disconnect();
    sizeWatch.disconnect();
    window.removeEventListener("resize", onWindowResize);
    // Page events are not heard while another screen is open.
    for (const tab of tabs.values()) tab.loading = false;
    window.clearTimeout(persistTimer);
    persistSession();
    document.removeEventListener("pointerdown", onDocPointer);
    document.removeEventListener("keydown", onKeyDown);
    window.removeEventListener("blur", onWindowBlur);
    for (const off of unlisteners) off();
    unlisteners.length = 0;
    disposed = true;
    if (owner === embedOwner) {
      paintHook = null;
      showSwitcher = false;
      closeMenus();
      void hideVisibleTab();
    }
  };
}

/** Used by main shell when another feature wants to open a URL in the browser hub. */
export function openBrowserUrl(url: string, title?: string): void {
  const id = uid();
  const tab: BrowserTab = {
    id,
    url: resolveOmnibox(url),
    title: title || hostOf(resolveOmnibox(url)),
  };
  // Bring last session's tabs back first, or saving this one would replace them.
  if (!sessionRestored && loadSession()) ensureSeedTab();
  tabs.set(id, tab);
  activeId = id;
  paintHook?.();
}
