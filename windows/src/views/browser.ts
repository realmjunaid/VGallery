import { listen, type UnlistenFn } from "@tauri-apps/api/event";
import { open as openDialog } from "@tauri-apps/plugin-dialog";
import {
  browserBack,
  browserCapture,
  browserClearData,
  browserClose,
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
import {
  addBookmark,
  addShortcut,
  clearHistory,
  faviconUrl,
  hostOf,
  isNtp,
  loadBookmarks,
  loadHistory,
  loadShortcuts,
  pushHistory,
  removeBookmark,
  removeShortcut,
  resolveOmnibox,
  type BrowserLink,
} from "../lib/browser-store";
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
    const shouldShow = !showSwitcher && !menuOpen && !hasOverlay() && !isNtp(tab.url);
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
      tab.url = url;
      if (!tab.title || tab.title === "New tab") tab.title = hostOf(url);
      updateChipTitle(tab);
      syncPopup(tab);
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
    if (event.key !== "Escape" || (!menuOpen && !extensionMenuId)) return;
    event.preventDefault();
    menuOpen = false;
    extensionMenuId = null;
    paint();
  };
  document.addEventListener("keydown", onKeyDown);

  const onWindowBlur = () => {
    if (!menuOpen && !extensionMenuId) return;
    menuOpen = false;
    extensionMenuId = null;
    paint();
  };
  window.addEventListener("blur", onWindowBlur);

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
      placeholder: "Search Google or type URL",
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

    omnibox.addEventListener("keydown", (event) => {
      if (event.key === "Enter") {
        event.preventDefault();
        go();
      } else if (event.key === "Escape") {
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

    const secure = h(
      "span",
      {
        class: "omnibox-security",
        title: tab.url.startsWith("https://")
          ? "Connection is secure"
          : isNtp(tab.url)
            ? "Search or type a URL"
            : "Connection is not secure",
      },
      icon(tab.url.startsWith("https://") ? "lock" : isNtp(tab.url) ? "search" : "info", 14),
    );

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

    const omniboxWrap = h("div", { class: "browser-omnibox-wrap" }, secure, omnibox, star);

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
      page.append(host);
    } else {
      page.append(renderPreviewHint(tab));
    }

    shell.append(toolbar, h("div", { class: "browser-body" }, strip, page));

    if (menuOpen) shell.append(renderMenu(tab));

    // The DOM above may have replaced the host rectangle; place the native
    // page over it once layout settles.
    requestAnimationFrame(() => {
      if (token === paintToken && owner === embedOwner) void ensureEmbed();
    });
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
      placeholder: "Search Google or type URL",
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
      h("div", { class: "ntp-logo" }, "Google"),
      searchWrap,
      grid,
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
      label,
    );
  }

  function renderMenu(tab: BrowserTab): HTMLElement {
    const sep = () => h("div", { class: "browser-menu-sep", role: "separator" });
    return h(
      "div",
      { class: "browser-menu", role: "menu" },
      menuItem("plus", "New tab", newTab),
      menuItem("tabs", "Tab switcher", () => {
        showSwitcher = true;
        switcherFresh = true;
        paint();
      }),
      sep(),
      !isNtp(tab.url)
        ? menuItem("bookmark", "Bookmark this page", () => {
            addBookmark(tab.title || hostOf(tab.url), tab.url);
            toast("Bookmarked");
            paint();
          })
        : null,
      !isNtp(tab.url)
        ? menuItem("download", "Download page", () => {
            void downloadsAdd({ url: tab.url, referer: tab.url })
              .then(() => {
                toast("Queued in Downloads");
                ctx.onOpenDownloads?.();
              })
              .catch((error) => toast(String(error), "error"));
          })
        : null,
      !isNtp(tab.url)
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

  function showBookmarks(): void {
    const list = loadBookmarks();
    let close = () => {};
    close = openSheet("Bookmarks", () =>
      h(
        "div",
        { class: "sheet-body" },
        list.length === 0
          ? h("p", { class: "sheet-note" }, "No bookmarks yet.")
          : h(
              "div",
              { class: "link-list" },
              ...list.map((b, index) => {
                let row: HTMLElement;
                row = enterNow(
                  linkRow(b, () => {
                    void animateOut(row).then(() => {
                      removeBookmark(b.id);
                      close();
                      showBookmarks();
                    });
                  }),
                  index,
                );
                return row;
              }),
            ),
      ),
    );
  }

  function showHistory(): void {
    const list = loadHistory();
    openSheet("History", () =>
      h(
        "div",
        { class: "sheet-body" },
        list.length === 0
          ? h("p", { class: "sheet-note" }, "No history yet.")
          : h(
              "div",
              { class: "link-list" },
              ...list.map((b, index) =>
                enterNow(
                  linkRow(b, undefined, () => {
                    openUrlInTab(b.url, b.title);
                  }),
                  index,
                ),
              ),
            ),
      ),
    );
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
