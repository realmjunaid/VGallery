import { listen, type UnlistenFn } from "@tauri-apps/api/event";
import { open as openDialog } from "@tauri-apps/plugin-dialog";
import {
  browserBack,
  browserCapture,
  browserCurrentUrl,
  socialInspect,
  type SocialOption,
  type SocialVideo,
  browserClearData,
  browserClose,
  browserEval,
  browserCdp,
  browserSetZoom,
  browserForward,
  browserNavigate,
  browserOpen,
  browserReload,
  browserSetBounds,
  browserSetVisible,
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
  type PopupBounds,
} from "../lib/api";
import { formatBytes } from "../lib/format";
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
  removeShortcut,
  resolveOmnibox,
  saveSession,
  searchLinks,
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

export interface BrowserTab {
  id: string;
  url: string;
  title: string;
  /** Asks sites for their phone layout (mobile user agent). */
  mobile?: boolean;
}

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

/** The page of one video, worth reading before the user asks for it. */
const VIDEO_PAGE =
  /^https?:\/\/([\w-]+\.)*(youtube\.com\/(watch|shorts\/)|youtu\.be\/.|fb\.watch\/.|facebook\.com\/(watch|reel\/|.*\/videos\/)|tiktok\.com\/.*\/video\/|instagram\.com\/(reel|p\/|tv\/)|(twitter|x)\.com\/.*\/status\/)/i;

/** Video details read in the last few minutes, or being read now, by page address. */
const readings = new Map<string, { at: number; video: Promise<SocialVideo> }>();
let readTimer = 0;

/** Shown while the video is read. A size the video lacks falls to the next lower one. */
const QUICK_OPTIONS: SocialOption[] = [
  ...["best", "1080", "720", "480", "360"].map((size) => ({
    label: size === "best" ? "Best quality" : `${size}p`,
    format: `v:${size}`,
    isAudio: false,
    sizeBytes: 0,
  })),
  { label: "M4A", format: "a:m4a", isAudio: true, sizeBytes: 0 },
  { label: "MP3", format: "a:mp3", isAudio: true, sizeBytes: 0 },
];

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
  const shell = h("div", { class: "browser-view" });
  root.append(shell);
  const owner = ++embedOwner;

  let omniboxLive: HTMLInputElement | null = null;
  let paintToken = 0;
  /** Last frame of the page, shown while an HTML overlay covers the webview. */
  let freezeFrame: string | null = null;
  let capturing = false;
  /** Find-in-page bar state; lives for as long as this browser view is mounted. */
  let findOpen = false;
  let findQuery = "";
  let findStatus = "";
  let findInput: HTMLInputElement | null = null;
  /** True while the omnibox suggestion list is showing (the native page is hidden). */
  let suggestOpen = false;

  // --- embedded page synchronization -------------------------------------

  function updateChipTitle(tab: BrowserTab): void {
    const title = shell.querySelector(`.browser-tab[data-tab-id="${tab.id}"] .tab-title`);
    if (title) title.textContent = tab.title || "New tab";
  }

  /**
   * Grabs the visible page as a still frame. Overlays (menu, sheets, dialogs)
   * are plain HTML and cannot paint above the native child webview, so the
   * webview is hidden while they are open — this keeps the page looking alive
   * underneath, exactly like Chrome's in-page menus.
   */
  async function freezePage(): Promise<void> {
    if (!inTauri() || capturing || freezeFrame) return;
    const tab = ensureSeedTab();
    if (isNtp(tab.url) || visibleTabId !== tab.id) return;
    capturing = true;
    try {
      const png = await browserCapture(webviewLabel(tab.id));
      if (png && owner === embedOwner && !isNtp(tab.url)) {
        freezeFrame = `data:image/png;base64,${png}`;
      }
    } catch {
      // Some pages refuse to be captured; the overlay still works without it.
    } finally {
      capturing = false;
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
    await browserSetVisible(webviewLabel(id), false).catch(() => undefined);
  }

  async function runEnsureEmbed(): Promise<void> {
    if (!inTauri()) return;
    if (owner !== embedOwner || !shell.isConnected) return;
    const tab = ensureSeedTab();
    const shouldShow = !showSwitcher && !menuOpen && !suggestOpen && !hasOverlay() && !isNtp(tab.url);
    if (!shouldShow) {
      await hideVisibleTab();
      return;
    }
    const host = shell.querySelector<HTMLElement>(".browser-embed-host");
    if (!host) {
      await hideVisibleTab();
      return;
    }
    const rect = host.getBoundingClientRect();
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
    const key = `${bounds.x},${bounds.y},${bounds.width},${bounds.height}`;
    const label = webviewLabel(tab.id);
    try {
      if (!liveTabs.has(tab.id)) {
        // First visit to this tab: create its webview.
        liveTabs.add(tab.id);
        tabBounds.set(tab.id, key);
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
        if (previous) await browserSetVisible(webviewLabel(previous), false).catch(() => undefined);
        await browserSetVisible(label, true);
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
      toast(error instanceof Error ? error.message : String(error), "error");
    }
  }

  let embedChain: Promise<void> = Promise.resolve();
  function ensureEmbed(): Promise<void> {
    embedChain = embedChain.then(runEnsureEmbed).catch(() => undefined);
    return embedChain;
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
      const hostChanged = hostOf(tab.url) !== hostOf(url);
      tab.url = url;
      if (!tab.title || tab.title === "New tab") tab.title = hostOf(url);
      updateChipTitle(tab);
      syncPopup(tab);
      if (hostChanged) void applyZoom(tab);
      persistSession();
      readAhead(id);
      if (id === visibleTabId) updateSecurityChip(tab);
      if (id === visibleTabId && omniboxLive && document.activeElement !== omniboxLive) {
        omniboxLive.value = url;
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
      tab.title = title;
      updateChipTitle(tab);
      persistSession();
      readAhead(id);
    }),
  );
  track(
    listen<string>("vgallery:browser-social", (event) => {
      void openSocialDownload(String(event.payload || ""));
    }),
  );
  track(
    listen<string>("vgallery:browser-popup", (event) => {
      const url = String(event.payload || "").trim();
      if (!url) return;
      const active = visibleTabId ? tabs.get(visibleTabId) : undefined;
      const cfg = popupConfigFor(active?.url ?? "");
      if (cfg.enabled) {
        void popupOpen(url).catch((error) => toast(String(error), "error"));
        return;
      }
      const id = uid();
      tabs.set(id, { id, url, title: hostOf(url) });
      activeId = id;
      showSwitcher = false;
      paint();
    }),
  );

  // Keep the native page out of the way of overlays and keep its bounds fresh.
  const overlayTimer = window.setInterval(() => {
    if (!shell.isConnected || owner !== embedOwner) {
      // The view was replaced; stop instead of fighting the new one.
      window.clearInterval(overlayTimer);
      return;
    }
    void ensureEmbed();
  }, 250);

  // Close the ⋮ menu like Chrome: outside click, Escape, or a click into the
  // embedded page (which is a separate native webview and blurs this window).
  const onDocPointer = (event: PointerEvent) => {
    if (!menuOpen && !extensionMenuId) return;
    const target = event.target as HTMLElement | null;
    if (
      target?.closest(".browser-menu") ||
      target?.closest(".browser-menu-btn") ||
      target?.closest(".ext-icon-btn") ||
      target?.closest(".extension-menu")
    ) {
      return;
    }
    menuOpen = false;
    extensionMenuId = null;
    paint();
  };
  document.addEventListener("pointerdown", onDocPointer);

  const onKeyDown = (event: KeyboardEvent) => {
    if (!shell.isConnected || owner !== embedOwner || hasOverlay()) return;
    if (event.key === "Escape" && (menuOpen || extensionMenuId)) {
      event.preventDefault();
      menuOpen = false;
      extensionMenuId = null;
      paint();
      return;
    }
    const mod = event.ctrlKey || event.metaKey;
    const key = event.key.toLowerCase();
    const typing = (event.target as HTMLElement | null)?.closest("input, textarea");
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
    if (!mod) return;
    const run = (action: () => void) => {
      event.preventDefault();
      action();
    };
    if (key === "l") run(() => { omniboxLive?.focus(); omniboxLive?.select(); });
    else if (key === "t" && event.shiftKey) run(reopenClosed);
    else if (key === "t") run(newTab);
    else if (key === "w") run(() => void closeTab(ensureSeedTab().id));
    else if (key === "f") run(openFind);
    else if (key === "d") run(() => {
      const tab = ensureSeedTab();
      if (isNtp(tab.url)) return;
      const existing = loadBookmarks().find((entry) => entry.url === tab.url);
      if (existing) removeBookmark(existing.id);
      else addBookmark(tab.title || hostOf(tab.url), tab.url);
      toast(existing ? "Bookmark removed" : "Bookmarked");
      paint();
    });
    else if (key === "=" || key === "+") run(() => changeZoom(1));
    else if (key === "-") run(() => changeZoom(-1));
    else if (key === "0") run(() => changeZoom(0));
    else if (key === "tab" || key === "pageup" || key === "pagedown") {
      const ids = [...tabs.keys()];
      if (ids.length < 2) return;
      const forward = key === "pagedown" || (key === "tab" && !event.shiftKey);
      const at = ids.indexOf(activeId ?? "");
      run(() => {
        activeId = ids[(at + (forward ? 1 : -1) + ids.length) % ids.length];
        showSwitcher = false;
        paint();
      });
    }
  };
  document.addEventListener("keydown", onKeyDown);

  const onWindowBlur = () => {
    if (!menuOpen && !extensionMenuId) return;
    menuOpen = false;
    extensionMenuId = null;
    paint();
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
    if (showSwitcher || isNtp(ensureSeedTab().url)) return;
    menuOpen = false;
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
      chip.hidden = Math.abs(factor - 1) < 0.001;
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
    const secure = tab.url.startsWith("https://");
    const plain = tab.url.startsWith("http://");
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
    activeId = id;
    showSwitcher = false;
    menuOpen = false;
    paint();
  }

  function readVideo(url: string, prefetch: boolean): Promise<SocialVideo> {
    const known = readings.get(url);
    if (known && Date.now() - known.at < 10 * 60_000) {
      // A read-ahead that failed gets a real attempt once the user asks.
      return prefetch ? known.video : known.video.catch(() => (readings.delete(url), readVideo(url, false)));
    }
    const video = socialInspect(url, prefetch);
    readings.set(url, { at: Date.now(), video });
    video.catch(() => {
      if (readings.get(url)?.video === video) readings.delete(url);
    });
    return video;
  }

  /** Reads a video page while it plays. YouTube changes videos without a load, so ask the page. */
  function readAhead(id: string): void {
    window.clearTimeout(readTimer);
    readTimer = window.setTimeout(() => {
      if (id !== visibleTabId) return;
      void browserCurrentUrl(webviewLabel(id))
        .then((url) => {
          if (VIDEO_PAGE.test(url)) return readVideo(url, true);
          return undefined;
        })
        .catch(() => {});
    }, 800);
  }

  /** The Download button under a social video: pick a resolution or audio only. */
  async function openSocialDownload(label: string): Promise<void> {
    const id = tabIdFromLabel(label);
    if (!id || id !== visibleTabId || hasOverlay()) return;
    // YouTube and Facebook change videos without a page load, so ask the page.
    const url = await browserCurrentUrl(label).catch(() => tabs.get(id)?.url ?? "");
    if (!url) return;
    await freezePage();
    let note: HTMLElement | null = null;
    // First use only: show how far the tool download has got.
    const off = await listen<string>("vgallery:social-tools", (event) => {
      if (note) note.textContent = `Getting the video tools (first time only). ${event.payload}`;
    });
    openSheet("Download video", (close) => {
      const body = h(
        "div",
        { class: "sheet-body social-list" },
      );
      const show = (video: SocialVideo, loading: boolean) => {
          const choose = (option: SocialOption) => {
            close();
            void downloadsAdd({
              url,
              referer: url,
              format: option.format,
              fileName: `${video.title}.${option.isAudio ? option.format.slice(2) : "mp4"}`,
              allowDuplicate: true,
            })
              .then(() => {
                toast("Queued in Downloads");
                ctx.onOpenDownloads?.();
              })
              .catch((error) => toast(String(error), "error"));
          };
          const row = (option: SocialOption) => {
            const height = parseInt(option.label, 10);
            const badge = option.isAudio ? "\u266a" : height >= 2160 ? "4K" : height >= 720 ? "HD" : "SD";
            return h(
              "button",
              { class: `social-option ${option.isAudio ? "audio" : ""}`.trim(), type: "button", onclick: () => choose(option) },
              h("span", { class: "social-badge" }, option.format === "v:best" ? "HD" : badge),
              h(
                "span",
                { class: "social-label" },
                option.isAudio ? option.format.slice(2).toUpperCase() : option.label,
                h("small", {}, option.isAudio ? "Audio only" : "MP4 video"),
              ),
              h("span", { class: "social-size" }, option.sizeBytes ? formatBytes(option.sizeBytes) : ""),
              h("span", { class: "social-go" }, icon("download", 16)),
            );
          };
          const group = (name: string, options: SocialOption[]) => [
            h("h3", { class: "social-group" }, name),
            h("div", { class: "social-grid" }, ...options.map(row)),
          ];
          const clock = (seconds: number) =>
            `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, "0")}`;
          const thumb = video.thumbnail
            ? h("img", { class: "social-thumb", src: video.thumbnail, alt: "", referrerPolicy: "no-referrer" })
            : null;
          thumb?.addEventListener("error", () => thumb.remove());
          note = loading ? h("p", { class: "social-note" }, "Getting sizes\u2026 you can pick now.") : null;
          body.replaceChildren(
            ...(note ? [note] : []),
            h(
              "div",
              { class: "social-head" },
              thumb,
              h(
                "div",
                { class: "social-meta" },
                h("p", { class: "social-title" }, video.title),
                h("p", { class: "social-note" }, [video.uploader, video.duration ? clock(video.duration) : ""].filter(Boolean).join(" \u00b7 ")),
              ),
            ),
            ...group("Video", video.options.filter((o) => !o.isAudio)),
            ...group("Audio", video.options.filter((o) => o.isAudio)),
          );
      };
      // Nothing to wait for: these work before the video has been read.
      show({ title: tabs.get(id)?.title || "video", thumbnail: "", uploader: "", duration: 0, options: QUICK_OPTIONS }, true);
      readVideo(url, false)
        .then((video) => show(video, false))
        .catch((error) => body.replaceChildren(h("p", { class: "social-note" }, String(error))))
        .finally(off);
      return body;
    });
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

  // --- painting ------------------------------------------------------------

  function paint(): void {
    paintToken += 1;
    const token = paintToken;
    while (shell.firstChild) shell.removeChild(shell.firstChild);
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

    const go = () => {
      const url = resolveOmnibox(omnibox.value);
      const wasNtp = isNtp(tab.url);
      tab.url = url;
      tab.title = isNtp(url) ? "New tab" : hostOf(url);
      showSwitcher = false;
      if (isNtp(url)) {
        if (liveTabs.has(tab.id)) {
          void browserNavigate(webviewLabel(tab.id), "about:blank").catch(() => undefined);
        }
      } else {
        pushHistory(tab.title, url);
        if (liveTabs.has(tab.id)) {
          void browserNavigate(webviewLabel(tab.id), url).catch((error) => toast(String(error), "error"));
        }
      }
      if (isNtp(url) || wasNtp) paint();
      else void ensureEmbed();
    };

    // --- suggestions (bookmarks, history, search) ---------------------------
    type Row = Omit<Suggestion, "source"> & { source: Suggestion["source"] | "search" };
    const dropdown = h("div", { class: "omnibox-suggest", role: "listbox" });
    dropdown.hidden = true;
    let rows: Row[] = [];
    let highlighted = -1;
    const setSuggestOpen = (open: boolean) => {
      dropdown.hidden = !open;
      if (suggestOpen !== open) {
        suggestOpen = open;
        void ensureEmbed();
      }
    };
    const choose = (row: Row) => {
      omnibox.value = row.url;
      setSuggestOpen(false);
      go();
      omnibox.blur();
    };
    const paintRows = () => {
      while (dropdown.firstChild) dropdown.removeChild(dropdown.firstChild);
      rows.forEach((row, index) => {
        const item = h(
          "div",
          {
            class: `suggest-row ${index === highlighted ? "active" : ""}`.trim(),
            role: "option",
            // mousedown, not click: the input must not blur (and close the list) first.
            onmousedown: (event: MouseEvent) => {
              event.preventDefault();
              choose(row);
            },
          },
          icon(row.source === "bookmark" ? "star" : row.source === "history" ? "clock" : "search", 14),
          h("strong", {}, row.title),
          row.source === "search" ? null : h("span", {}, hostOf(row.url)),
        );
        dropdown.append(item);
      });
    };
    const refreshSuggest = () => {
      const query = omnibox.value.trim();
      rows = [];
      if (query && query !== tab.url) {
        const looksLikeUrl = !/\s/.test(query) && (query.includes(".") || /^https?:/i.test(query));
        if (!looksLikeUrl) {
          rows.push({ title: `Search ${currentEngine().name} for \u201c${query}\u201d`, url: resolveOmnibox(query), source: "search" });
        }
        rows.push(...suggest(query));
      }
      highlighted = -1;
      paintRows();
      setSuggestOpen(rows.length > 0 && document.activeElement === omnibox);
    };
    omnibox.addEventListener("input", refreshSuggest);
    omnibox.addEventListener("blur", () => setSuggestOpen(false));
    omnibox.addEventListener("keydown", (event) => {
      if (event.key === "ArrowDown" || event.key === "ArrowUp") {
        if (rows.length === 0) return;
        event.preventDefault();
        highlighted = (highlighted + (event.key === "ArrowDown" ? 1 : -1) + rows.length + 1) % (rows.length + 1);
        if (highlighted === rows.length) highlighted = -1;
        paintRows();
      } else if (event.key === "Enter") {
        event.preventDefault();
        if (highlighted >= 0 && rows[highlighted]) choose(rows[highlighted]);
        else {
          setSuggestOpen(false);
          go();
        }
      } else if (event.key === "Escape") {
        if (!dropdown.hidden) {
          setSuggestOpen(false);
          return;
        }
        omnibox.value = isNtp(tab.url) ? "" : tab.url;
        omnibox.blur();
      }
    });
    omnibox.addEventListener("focus", () => omnibox.select());

    // --- vertical tab rail ----------------------------------------------
    const strip = h("div", { class: "browser-tabs" });
    strip.style.width = `${loadTabRailWidth()}px`;
    for (const entry of tabs.values()) strip.append(tabChip(entry));
    strip.append(
      h(
        "button",
        { class: "browser-new-tab", type: "button", title: "New tab", "aria-label": "New tab", onclick: () => newTab() },
        icon("plus", 15),
      ),
    );
    strip.addEventListener("dblclick", (event) => {
      if (event.target === strip) newTab();
    });

    const resizer = h("div", {
      class: "browser-tabs-resizer",
      role: "separator",
      "aria-orientation": "vertical",
      title: "Drag to resize tabs",
    });
    resizer.addEventListener("pointerdown", (event: PointerEvent) => {
      event.preventDefault();
      const startX = event.clientX;
      const startWidth = strip.getBoundingClientRect().width;
      resizer.setPointerCapture(event.pointerId);
      resizer.classList.add("dragging");
      const onMove = (move: PointerEvent) => {
        const width = Math.min(TAB_RAIL_MAX, Math.max(TAB_RAIL_MIN, startWidth + move.clientX - startX));
        tabRailWidth = Math.round(width);
        strip.style.width = `${tabRailWidth}px`;
        void ensureEmbed();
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
    strip.append(resizer);

    // --- toolbar --------------------------------------------------------
    const navBtn = (name: Parameters<typeof icon>[0], title: string, action: () => void) =>
      h("button", { class: "browser-nav-btn", type: "button", title, "aria-label": title, onclick: action }, icon(name, 18));

    const secure = securityChip(tab);

    const bookmarkMatch = !isNtp(tab.url) ? loadBookmarks().find((entry) => entry.url === tab.url) : undefined;
    const star = h(
      "button",
      {
        class: `omnibox-star ${bookmarkMatch ? "active" : ""}`.trim(),
        type: "button",
        title: bookmarkMatch ? "Remove bookmark" : "Bookmark this page",
        "aria-label": bookmarkMatch ? "Remove bookmark" : "Bookmark this page",
        onclick: () => {
          if (isNtp(tab.url)) return;
          if (bookmarkMatch) removeBookmark(bookmarkMatch.id);
          else addBookmark(tab.title || hostOf(tab.url), tab.url);
          paint();
        },
      },
      icon("star", 16),
    );

    const zoomNow = zoomFor(tab.url);
    const zoomChip = h(
      "button",
      {
        class: "omnibox-zoom",
        type: "button",
        title: "Reset zoom",
        onclick: () => changeZoom(0),
      },
      `${Math.round(zoomNow * 100)}%`,
    );
    zoomChip.hidden = Math.abs(zoomNow - 1) < 0.001 || isNtp(tab.url);
    const omniboxWrap = h("div", { class: "browser-omnibox-wrap" }, secure, omnibox, zoomChip, star, dropdown);

    const toolbar = h(
      "div",
      { class: "browser-toolbar" },
      navBtn("back", "Back", () => void goBack()),
      navBtn("forward", "Forward", () => void goForward()),
      navBtn("refresh", "Reload", () => void reload()),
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
              menuOpen = true;
              paint();
            })();
          },
        },
        icon("more", 18),
      ),
    );

    const page = h("div", { class: "browser-page" });
    if (showSwitcher) {
      page.append(renderSwitcher());
    } else if (isNtp(tab.url)) {
      page.append(renderNtp(omnibox, go));
    } else if (inTauri()) {
      const host = h("div", { class: "browser-embed-host", "aria-label": "Browser page" });
      if (freezeFrame) {
        host.append(
          h("img", { class: "browser-freeze", src: freezeFrame, alt: "", draggable: "false" }),
        );
      }
      if (findOpen) page.append(renderFindBar());
      page.append(host);
    } else {
      page.append(renderPreviewHint(tab));
    }

    shell.append(toolbar, h("div", { class: "browser-body" }, strip, page));
    persistSession();

    if (menuOpen) shell.append(renderMenu(tab));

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
    await browserReload(label).catch(() => undefined);
  }

  function newTab(): void {
    const id = uid();
    tabs.set(id, { id, url: "about:blank", title: "New tab" });
    activeId = id;
    showSwitcher = false;
    menuOpen = false;
    paint();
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
    const active = tab.id === activeId;
    const chip = h(
      "div",
      {
        class: `browser-tab ${active ? "active" : ""}`.trim(),
        role: "tab",
        "aria-selected": active ? "true" : "false",
        "data-tab-id": tab.id,
        title: isNtp(tab.url) ? "New tab" : tab.url,
        onclick: () => {
          activeId = tab.id;
          showSwitcher = false;
          menuOpen = false;
          paint();
        },
        onauxclick: (event: MouseEvent) => {
          if (event.button === 1) {
            event.preventDefault();
            void closeTab(tab.id);
          }
        },
      },
      tabFavicon(tab.url),
      h("span", { class: "tab-title" }, tab.title || "New tab"),
      h(
        "button",
        {
          class: "browser-tab-close",
          type: "button",
          title: "Close tab",
          "aria-label": "Close tab",
          onclick: (event: Event) => {
            event.stopPropagation();
            void closeTab(tab.id);
          },
        },
        icon("close", 12),
      ),
    );
    return enterOnce(chip, `browser-tab:${tab.id}`);
  }

  async function closeTab(id: string): Promise<void> {
    const chip = shell.querySelector<HTMLElement>(`.browser-tab[data-tab-id="${CSS.escape(id)}"]`);
    if (chip) await animateOut(chip);
    if (liveTabs.delete(id)) {
      tabBounds.delete(id);
      if (visibleTabId === id) visibleTabId = null;
      await browserClose(webviewLabel(id)).catch(() => undefined);
    }
    const closing = tabs.get(id);
    if (closing && !isNtp(closing.url)) {
      closedTabs.push({ ...closing });
      if (closedTabs.length > 20) closedTabs.shift();
    }
    tabs.delete(id);
    if (tabs.size === 0) ensureSeedTab();
    if (activeId === id) activeId = [...tabs.keys()][0];
    paint();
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

  function renderNtp(omnibox: HTMLInputElement, go: () => void): HTMLElement {
    const search = h("input", {
      class: "ntp-search",
      type: "search",
      placeholder: `Search ${currentEngine().name} or type a URL`,
      value: omnibox.value,
      "aria-label": "Search or type URL",
    }) as HTMLInputElement;
    search.addEventListener("keydown", (event) => {
      if (event.key === "Enter") {
        omnibox.value = search.value;
        go();
      }
    });
    const searchWrap = h("div", { class: "ntp-search-wrap" }, icon("search", 18), search);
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
    const tab = ensureSeedTab();
    const url = resolveOmnibox(raw);
    tab.url = url;
    tab.title = title || (isNtp(url) ? "New tab" : hostOf(url));
    showSwitcher = false;
    if (!isNtp(url)) {
      pushHistory(tab.title, url);
      if (liveTabs.has(tab.id)) {
        void browserNavigate(webviewLabel(tab.id), url).catch((error) => toast(String(error), "error"));
      }
    }
    paint();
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
              void closeTab(tab.id);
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
              void (async () => {
                for (const id of [...liveTabs]) {
                  await browserClose(webviewLabel(id)).catch(() => undefined);
                }
                liveTabs.clear();
                tabBounds.clear();
                visibleTabId = null;
                for (const tab of [...tabs.values()]) {
                  tabs.delete(tab.id);
                }
                ensureSeedTab();
                showSwitcher = false;
                paint();
              })();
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
    showLinkSheet("History", loadHistory, "No history yet.", { onClear: () => clearHistory() });
  }

  // --- extension toolbar icons --------------------------------------------

  function refreshExtensions(): void {
    extensionsList()
      .then((items) => {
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
              extensionMenuId = extensionMenuId === item.id ? null : item.id;
              menuOpen = false;
              paint();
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
  return () => {
    window.clearInterval(overlayTimer);
    document.removeEventListener("pointerdown", onDocPointer);
    document.removeEventListener("keydown", onKeyDown);
    window.removeEventListener("blur", onWindowBlur);
    for (const off of unlisteners) off();
    unlisteners.length = 0;
    disposed = true;
    if (owner === embedOwner) {
      paintHook = null;
      showSwitcher = false;
      menuOpen = false;
      extensionMenuId = null;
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
  tabs.set(id, tab);
  activeId = id;
  paintHook?.();
}
