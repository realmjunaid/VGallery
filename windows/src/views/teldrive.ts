/**
 * TeleDrive: the Telegram-backed photo/video library.
 *
 * The same Telegram account on Windows and Android shows the same files,
 * folders and tags because the index lives in the storage channel and is
 * merged by revision. Media streams straight from Telegram through the
 * `tgstream` URI scheme; photos and thumbnails are cached locally.
 */

import { hideSyncProgress, showSyncProgress } from "../lib/sync-overlay";
import { listen, type UnlistenFn } from "@tauri-apps/api/event";
import { open as openDialog } from "@tauri-apps/plugin-dialog";
import qrcode from "qrcode-generator";
import {
  assetUrl,
  inTauri,
  openExternal,
  telegramCacheClear,
  telegramCacheSize,
  telegramChannelEnsure,
  telegramChannelReset,
  telegramChannelSet,
  telegramChannelsList,
  telegramConfigSave,
  telegramDelete,
  telegramDownload,
  telegramIndexGet,
  telegramIndexSave,
  telegramLoginCode,
  telegramLoginPassword,
  telegramLoginStart,
  telegramLogout,
  telegramQrPoll,
  telegramQrStart,
  telegramIndexLocal,
  telegramStatus,
  telegramStatusLocal,
  telegramStreamUrl,
  telegramThumb,
  telegramUpload,
  type DriveEntry,
  type DriveIndex,
  type MediaItem,
  type TgProgress,
  type TgQrStep,
  type TgStatus,
} from "../lib/api";
import { askDialog, animateOut, enterOnce, h, openSheet, toast } from "../lib/dom";
import { icon } from "../lib/icons";
import { driveFileDate, sortDriveEntries } from "../lib/albums";
import { naturalCompare } from "../lib/format";
import { loadSettings } from "../lib/settings";
import { openFeed } from "./feed";
import { telegramGuide } from "./telegramGuide";

type SubTab = "photos" | "videos";
type LoginStage = "key" | "qr" | "phone" | "code" | "password";

let subTab: SubTab = "photos";
let currentFolder = "/";
let tagFilter: string | null = null;
let cachedStatus: TgStatus | null = null;
let cachedIndex: DriveIndex | null = null;
let cachedCacheBytes: number | null = null;

/** How often the QR login is polled while the code is on screen. */
const QR_POLL_MS = 2500;

/** The Telegram login QR as a data-URL image (small cells, quiet margin). */
function qrDataUrl(url: string): string {
  const qr = qrcode(0, "M");
  qr.addData(url);
  qr.make();
  return qr.createDataURL(6, 2);
}

function hostFolder(path: string): string {
  return path.trim().replace(/\/+$/, "") || "/";
}

function parentFolder(path: string): string {
  const trimmed = hostFolder(path);
  if (trimmed === "/") return "/";
  const cut = trimmed.lastIndexOf("/");
  return cut <= 0 ? "/" : trimmed.slice(0, cut);
}

function joinFolder(base: string, name: string): string {
  const root = hostFolder(base);
  return root === "/" ? `/${name}` : `${root}/${name}`;
}

function folderParts(path: string): string[] {
  return hostFolder(path)
    .split("/")
    .filter(Boolean);
}

function formatSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return "";
  const units = ["B", "KB", "MB", "GB"];
  let value = bytes;
  let unit = 0;
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024;
    unit += 1;
  }
  return `${value >= 10 || unit === 0 ? Math.round(value) : value.toFixed(1)} ${units[unit]}`;
}

function liveEntries(index: DriveIndex): DriveEntry[] {
  return index.entries.filter((entry) => !entry.deleted);
}

/**
 * Cheap fingerprint of an index's contents. Two merged copies can share a
 * `rev` yet differ (the merge keeps the max rev), so change detection cannot
 * rely on `rev` alone.
 */
function indexSignature(index: DriveIndex): string {
  const entryStamp = index.entries.reduce((sum, entry) => sum + entry.modifiedAt, 0);
  return [
    index.rev,
    index.updatedAt,
    index.entries.length,
    index.tags.length,
    index.folders.length,
    entryStamp,
  ].join(":");
}

/** True when `next` may replace `current`: different contents and not an older rev. */
function indexIsNewer(next: DriveIndex, current: DriveIndex | null): boolean {
  if (!current) return true;
  if (next.rev < current.rev) return false;
  return indexSignature(next) !== indexSignature(current);
}

function taggedIds(
  index: DriveIndex,
  tagId: string | null,
): { ids: Set<string>; folders: string[] } | null {
  if (!tagId) return null;
  const tag = index.tags.find((item) => item.id === tagId && !item.deleted);
  return { ids: new Set(tag?.mediaIds ?? []), folders: tag?.folderPaths ?? [] };
}

export interface TeleDriveContext {
  /**
   * Opens media through the app's feed so back/history keep working.
   * `onOpen` replaces the feed's "open externally" action (stream items must
   * be cached and shell-opened, never opened as an http URL).
   */
  onOpenMedia?: (
    items: MediaItem[],
    startIndex: number,
    title: string,
    onOpen?: (item: MediaItem) => void,
  ) => void;
}

export async function renderTeleDrive(
  root: HTMLElement,
  ctx: TeleDriveContext = {},
): Promise<() => void> {
  const shell = h("div", { class: "teldrive-view" });
  root.append(shell);

  let disposed = false;
  let pollTimer = 0;
  let qrTimer = 0;
  let bootSeq = 0;
  // Guards against an older poll response landing after a newer one.
  let pollSeq = 0;
  let pollInFlight = false;
  let stage: LoginStage = "key";
  let keyCardRequested = false;
  let passwordHint: string | null = null;
  let qrStep: TgQrStep | null = null;
  let progress: TgProgress | null = null;
  const unlisteners: UnlistenFn[] = [];
  const observers: IntersectionObserver[] = [];

  // --- motion --------------------------------------------------------------
  //
  // render() rebuilds the view, so naive CSS animations would replay on every
  // index poll. Remember what was already on screen and animate only new
  // tiles; re-animate the chrome only when what it shows actually changed.
  const seenTiles = new Set<string>();
  const lastChrome = new Map<string, string>();
  let tileSlot = 0;

  // --- multi-select --------------------------------------------------------
  let selectMode = false;
  const selectedIds = new Set<string>();
  const selectedFolders = new Set<string>();
  /** The folder/tab/tag the selection was made in; leaving it drops the selection. */
  let selectionView = "";
  let holdTimer = 0;
  /** Set by a long press, so the click that follows it does not toggle back. */
  let holdFired = false;

  function clearSelection(): void {
    selectMode = false;
    selectedIds.clear();
    selectedFolders.clear();
  }

  function toggleSelected(set: Set<string>, key: string): void {
    selectMode = true;
    if (!set.delete(key)) set.add(key);
    render();
  }

  /** Press-and-hold handlers that start a selection with the pressed tile. */
  function holdProps(set: Set<string>, key: string): Record<string, unknown> {
    let x = 0;
    let y = 0;
    const cancel = (): void => window.clearTimeout(holdTimer);
    return {
      onpointerdown: (event: PointerEvent) => {
        cancel();
        holdFired = false;
        if (event.button !== 0 || selectMode) return;
        x = event.clientX;
        y = event.clientY;
        holdTimer = window.setTimeout(() => {
          holdFired = true;
          if (!set.has(key)) toggleSelected(set, key);
        }, 500);
      },
      onpointermove: (event: PointerEvent) => {
        if (Math.hypot(event.clientX - x, event.clientY - y) > 8) cancel();
      },
      onpointerup: cancel,
      onpointerleave: cancel,
      onpointercancel: cancel,
    };
  }

  /** Handles a tile click for selection; true when the click is used up. */
  function selectionClick(event: MouseEvent, set: Set<string>, key: string): boolean {
    if (holdFired) {
      holdFired = false;
      return true;
    }
    if (!selectMode && !event.ctrlKey && !event.metaKey) return false;
    toggleSelected(set, key);
    return true;
  }

  function renderSelectionBar(ids: string[], folders: string[]): HTMLElement {
    const count = selectedIds.size + selectedFolders.size;
    const button = (label: string, cls: string, onclick: () => void, disabled = false): HTMLElement =>
      h("button", { class: `btn ${cls}`, type: "button", disabled, onclick }, label);
    return h(
      "div",
      { class: "td-selection" },
      h("strong", {}, `${count} selected`),
      button("Select all", "btn-ghost", () => {
        for (const id of ids) selectedIds.add(id);
        for (const folder of folders) selectedFolders.add(folder);
        render();
      }),
      button("Delete", "btn-danger", () => void deleteSelected(), count === 0),
      button("Cancel", "btn-ghost", () => {
        clearSelection();
        render();
      }),
    );
  }

  async function deleteSelected(): Promise<void> {
    const ids = [...selectedIds];
    const folders = [...selectedFolders];
    const count = ids.length + folders.length;
    if (count === 0) return;
    const ok = await askDialog({
      title: `Delete ${count} item${count === 1 ? "" : "s"}?`,
      body: h(
        "p",
        {},
        "This permanently deletes them from TeleDrive and from the Telegram channel." +
          (folders.length
            ? " Selected folders are deleted with everything inside: all photos, videos and subfolders."
            : ""),
      ),
      actions: [
        { label: "Cancel", value: false },
        { label: "Delete", value: true, danger: true, primary: true },
      ],
    });
    if (!ok || !alive()) return;
    clearSelection();
    render();
    // A poll must not overwrite the tombstoned index this returns.
    pendingSaves += 1;
    try {
      cachedIndex = await telegramDelete(ids, folders);
      toast("Deleted");
    } catch (error) {
      toast(String(error), "error");
      // The tombstones may already be saved even though the call failed.
      await refreshIndex().catch(() => undefined);
    } finally {
      pendingSaves = Math.max(0, pendingSaves - 1);
    }
    render();
  }

  const onSelectionKey = (event: KeyboardEvent): void => {
    if (event.key !== "Escape" || !selectMode || !alive()) return;
    // Escape belongs to an open dialog or viewer first.
    if (document.querySelector('.modal-backdrop, .feed-overlay, [role="dialog"]')) return;
    clearSelection();
    render();
  };
  window.addEventListener("keydown", onSelectionKey);

  /** True when `value` differs from the last one seen for `key`. */
  function chromeChanged(key: string, value: string): boolean {
    const changed = lastChrome.get(key) !== value;
    lastChrome.set(key, value);
    return changed;
  }

  /** Stagger delay for a tile that was not on screen before, else null. */
  function tileDelay(key: string): string | null {
    if (seenTiles.has(key)) return null;
    seenTiles.add(key);
    const delay = Math.min(tileSlot, 12) * 18;
    tileSlot += 1;
    return `${delay}ms`;
  }

  /** Class/style props for a tile entering (or already on) screen. */
  function tileMotion(key: string): { class: string; style?: { animationDelay: string } } {
    const delay = tileDelay(key);
    return delay === null
      ? { class: "td-instant" }
      : { class: "td-entering", style: { animationDelay: delay } };
  }

  const alive = () => !disposed && shell.isConnected;

  function setStatus(status: TgStatus): void {
    cachedStatus = status;
  }

  async function refreshStatus(): Promise<TgStatus> {
    const status = await telegramStatus();
    setStatus(status);
    return status;
  }

  async function refreshIndex(): Promise<void> {
    const index = await telegramIndexGet();
    if (indexIsNewer(index, cachedIndex)) cachedIndex = index;
  }

  // --- rendering -----------------------------------------------------------

  function render(): void {
    if (!alive()) return;
    // Tiles are rebuilt wholesale, so drop the observers watching the old ones.
    for (const observer of observers.splice(0)) observer.disconnect();
    const status = cachedStatus;
    shell.replaceChildren(renderHeader());
    if (!status || !status.apiId || keyCardRequested) {
      shell.append(renderKeyCard());
      return;
    }
    if (!status.authorized) {
      shell.append(renderLoginCard());
      return;
    }
    shell.append(renderLibrary());
  }

  function renderHeader(): HTMLElement {
    return h(
      "div",
      { class: "td-head" },
      h("h1", {}, "TeleDrive"),
      h(
        "div",
        { class: "td-head-actions" },
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            title: "Sync a local folder to Telegram",
            onclick: () => void syncFolder(),
          },
          icon("download", 16),
          "Sync folder",
        ),
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            title: "Choose the Telegram channel that stores TeleDrive",
            onclick: () => showChannelSheet(),
          },
          "Channel",
        ),
        h(
          "button",
          {
            class: "browser-nav-btn",
            type: "button",
            title: "Refresh",
            "aria-label": "Refresh",
            onclick: () => void boot(true),
          },
          icon("refresh", 16),
        ),
      ),
    );
  }

  function renderKeyCard(): HTMLElement {
    const apiId = h("input", {
      class: "search-input",
      type: "text",
      placeholder: "api_id (number)",
      value: cachedStatus?.apiId ?? "",
      spellcheck: "false",
    }) as HTMLInputElement;
    const apiHash = h("input", {
      class: "search-input",
      type: "password",
      placeholder: "api_hash (32 characters)",
      spellcheck: "false",
    }) as HTMLInputElement;
    const save = () => {
      telegramConfigSave(apiId.value, apiHash.value)
        .then((status) => {
          setStatus(status);
          keyCardRequested = false;
          stage = "phone";
          render();
        })
        .catch((error) => toast(String(error), "error"));
    };
    return h(
      "div",
      { class: "card td-card" },
      h("h2", {}, "Connect Telegram"),
      h(
        "p",
        { class: "td-note" },
        "Paste your own api_id and api_hash. They stay on this device, the hash encrypted by Windows.",
      ),
      h("label", { class: "field-label" }, "api_id"),
      apiId,
      h("label", { class: "field-label" }, "api_hash"),
      apiHash,
      h(
        "div",
        { class: "td-row" },
        h("button", { class: "btn btn-primary", type: "button", onclick: save }, "Save"),
      ),
      telegramGuide(cachedStatus?.apiHashSet !== true),
    );
  }

  // --- QR login ------------------------------------------------------------

  function stopQr(): void {
    window.clearTimeout(qrTimer);
    qrTimer = 0;
  }

  function applyQrStep(step: TgQrStep): void {
    if (step.state === "done") {
      stopQr();
      qrStep = null;
      stage = "phone";
      passwordHint = null;
      void boot(true);
      return;
    }
    if (step.state === "password") {
      stopQr();
      qrStep = null;
      stage = "password";
      render();
      return;
    }
    // The user switched to the phone form while this poll was in flight.
    if (stage !== "qr") return;
    qrStep = step;
    render();
    scheduleQrPoll();
  }

  function scheduleQrPoll(): void {
    stopQr();
    qrTimer = window.setTimeout(() => {
      if (!alive() || stage !== "qr") return;
      telegramQrPoll()
        .then(applyQrStep)
        .catch((error) => {
          stopQr();
          toast(String(error), "error");
        });
    }, QR_POLL_MS);
  }

  function startQr(): void {
    stopQr();
    qrStep = null;
    stage = "qr";
    render();
    telegramQrStart()
      .then(applyQrStep)
      .catch((error) => {
        stopQr();
        toast(String(error), "error");
      });
  }

  function renderQrPanel(): HTMLElement {
    const url = qrStep?.url ?? "";
    return h(
      "div",
      { class: "td-qr" },
      url
        ? h("img", {
            class: "td-qr-img",
            src: qrDataUrl(url),
            alt: "Telegram login QR code",
            width: 220,
            height: 220,
          })
        : h("div", { class: "td-qr-wait" }, "Waiting for Telegram…"),
      h(
        "p",
        { class: "td-note" },
        "Scan with your phone (Telegram > Settings > Devices > Link Desktop Device).",
      ),
      qrStep?.state === "scanned"
        ? h("p", { class: "td-note td-qr-ok" }, "Scanned. Confirm the login on your phone.")
        : null,
    );
  }

  function renderLoginCard(): HTMLElement {
    const card = h("div", { class: "card td-card" });
    if (stage === "key") stage = "qr";
    // A saved key shows nothing about itself: offer to replace it.
    const hashSaved = cachedStatus?.apiHashSet === true;
    const changeKey = hashSaved
      ? h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            title: "Replace the saved api_id and api_hash",
            onclick: () => {
              keyCardRequested = true;
              stopQr();
              render();
            },
          },
          "Change API key",
        )
      : null;
    const modeToggle =
      stage === "qr" || stage === "phone"
        ? h(
            "div",
            { class: "td-subtabs" },
            h(
              "button",
              {
                class: `td-subtab ${stage === "qr" ? "active" : ""}`.trim(),
                type: "button",
                onclick: () => {
                  if (stage !== "qr") startQr();
                },
              },
              "QR",
            ),
            h(
              "button",
              {
                class: `td-subtab ${stage === "phone" ? "active" : ""}`.trim(),
                type: "button",
                onclick: () => {
                  stopQr();
                  stage = "phone";
                  render();
                },
              },
              "Phone",
            ),
          )
        : null;

    if (stage === "qr") {
      card.append(
        h("h2", {}, "Sign in"),
        ...(modeToggle ? [modeToggle] : []),
        renderQrPanel(),
        h("div", { class: "td-row" }, changeKey),
      );
    } else if (stage === "phone") {
      const phone = h("input", {
        class: "search-input",
        type: "tel",
        placeholder: "+1234567890",
        spellcheck: "false",
      }) as HTMLInputElement;
      card.append(
        h("h2", {}, "Sign in"),
        ...(modeToggle ? [modeToggle] : []),
        h("p", { class: "td-note" }, "The code arrives in your Telegram app."),
        h("label", { class: "field-label" }, "Phone number"),
        phone,
        h(
          "div",
          { class: "td-row" },
          h(
            "button",
            {
              class: "btn btn-primary",
              type: "button",
              onclick: () => {
                telegramLoginStart(phone.value)
                  .then((step) => {
                    // "done" means the saved session is already signed in.
                    stage = step.step === "done" ? "phone" : "code";
                    if (step.step === "done") void boot(true);
                    else render();
                  })
                  .catch((error) => toast(String(error), "error"));
              },
            },
            "Send code",
          ),
          changeKey,
        ),
      );
    } else if (stage === "code") {
      const code = h("input", {
        class: "search-input",
        type: "text",
        placeholder: "Login code",
        inputmode: "numeric",
        spellcheck: "false",
      }) as HTMLInputElement;
      card.append(
        h("h2", {}, "Enter the code"),
        code,
        h(
          "div",
          { class: "td-row" },
          h(
            "button",
            {
              class: "btn btn-primary",
              type: "button",
              onclick: () => {
                telegramLoginCode(code.value)
                  .then((step) => {
                    if (step.step === "password") {
                      passwordHint = step.hint;
                      stage = "password";
                    } else {
                      // Signed in: boot() sees an authorized status and shows
                      // the library. Keeping "code" here would re-show it.
                      stage = "phone";
                      passwordHint = null;
                    }
                    void boot(true);
                  })
                  .catch((error) => toast(String(error), "error"));
              },
            },
            "Sign in",
          ),
        ),
      );
    } else {
      const password = h("input", {
        class: "search-input",
        type: "password",
        placeholder: "Two-step password",
      }) as HTMLInputElement;
      card.append(
        h("h2", {}, "Two-step verification"),
        ...(passwordHint ? [h("p", { class: "td-note" }, `Hint: ${passwordHint}`)] : []),
        password,
        h(
          "div",
          { class: "td-row" },
          h(
            "button",
            {
              class: "btn btn-primary",
              type: "button",
              onclick: () => {
                telegramLoginPassword(password.value)
                  .then(() => {
                    stage = "phone";
                    passwordHint = null;
                    void boot(true);
                  })
                  .catch((error) => toast(String(error), "error"));
              },
            },
            "Confirm",
          ),
        ),
      );
    }
    return card;
  }

  /** Pick which Telegram channel stores the TeleDrive index and files. */
  function showChannelSheet(): void {
    let close = () => {};
    const list = h("div", { class: "link-list" });
    // Rows arrive after the fetch: expand the list instead of snapping it in.
    const disclosure = h("div", { class: "disclosure" }, list);
    const loading = h("p", { class: "sheet-note" }, "Loading channels…");
    const reveal = () => requestAnimationFrame(() => disclosure.classList.add("open"));
    const body = h(
      "div",
      { class: "sheet-body" },
      h(
        "p",
        { class: "sheet-note" },
        "TeleDrive keeps its files and index in this channel. Pick one of your channels, or keep the automatic VGallery Drive (created for you).",
      ),
      h(
        "button",
        {
          class: "btn btn-ghost",
          type: "button",
          onclick: () => {
            telegramChannelReset()
              .then((title) => {
                toast(`Using ${title}`);
                close();
                // Another channel's index may have a lower rev: start clean.
                cachedIndex = null;
                void boot(true);
              })
              .catch((error) => toast(String(error), "error"));
          },
        },
        icon("refresh", 16),
        "Use automatic VGallery Drive",
      ),
      loading,
      disclosure,
    );
    close = openSheet("Storage channel", () => body, { wide: true });
    telegramChannelsList()
      .then((channels) => {
        loading.remove();
        if (channels.length === 0) {
          list.append(h("p", { class: "sheet-note" }, "No channels found in this account."));
        } else {
          list.append(
            ...channels.map((channel, index) =>
              enterOnce(
                h(
                  "div",
                  { class: "link-row" },
                  h(
                    "div",
                    { class: "link-row-main" },
                    h("strong", {}, channel.title),
                    h("span", {}, `Channel ${channel.id}`),
                  ),
                  h(
                    "button",
                    {
                      class: "btn btn-ghost",
                      type: "button",
                      onclick: () => {
                        telegramChannelSet(channel.id, channel.accessHash, channel.title)
                          .then(() => {
                            toast(`Using ${channel.title}`);
                            close();
                            // Another channel's index may have a lower rev: start clean.
                            cachedIndex = null;
                            void boot(true);
                          })
                          .catch((error) => toast(String(error), "error"));
                      },
                    },
                    "Use",
                  ),
                ),
                `channel:${channel.id}`,
                index,
              ),
            ),
          );
        }
        reveal();
      })
      .catch((error) => {
        loading.remove();
        list.append(h("p", { class: "sheet-note" }, String(error)));
        reveal();
      });
  }

  /** The entries the grid shows: current folder, Photos/Videos subtab, tag filter. */
  function folderEntries(index: DriveIndex): DriveEntry[] {
    const tagIds = taggedIds(index, tagFilter);
    const inTag = (entry: DriveEntry): boolean =>
      !tagIds ||
      tagIds.ids.has(entry.id) ||
      tagIds.folders.some(
        (folder) =>
          hostFolder(entry.folder) === hostFolder(folder) ||
          hostFolder(entry.folder).startsWith(`${hostFolder(folder)}/`),
      );
    const shown = liveEntries(index)
      .filter((entry) => (subTab === "photos" ? entry.kind === "image" : entry.kind === "video"))
      .filter(inTag)
      .filter((entry) => hostFolder(entry.folder) === hostFolder(currentFolder));
    // The same order the Local tab is set to.
    return sortDriveEntries(shown, loadSettings().sort);
  }

  function renderLibrary(): HTMLElement {
    const index = cachedIndex;
    if (!index) {
      const skeletons = h("div", { class: "td-grid td-skeleton-grid" });
      for (let i = 0; i < 6; i += 1) skeletons.append(h("div", { class: "td-skeleton" }));
      return h(
        "div",
        { class: "td-library" },
        h("div", { class: "td-empty" }, h("p", {}, "Loading TeleDrive…")),
        skeletons,
      );
    }
    const inFolder = folderEntries(index);
    const subfolders = folderChildren(index, currentFolder);
    tileSlot = 0;
    const chromeMotion = chromeChanged(
      "chrome",
      [currentFolder, subTab, tagFilter ?? ""].join("|"),
    );

    const wrap = h("div", { class: "td-library" });
    const tagChips = renderTagChips(index, chromeMotion);
    // Photos / Videos sit on the header line, next to the title.
    shell.querySelector(".td-head h1")?.after(
      h(
        "div",
        { class: `td-subtabs${chromeMotion ? " td-animate" : ""}` },
        ...(
          [
            ["photos", "Photos"],
            ["videos", "Videos"],
          ] as const
        ).map(([value, label]) =>
          h(
            "button",
            {
              class: `td-subtab ${subTab === value ? "active" : ""}`.trim(),
              type: "button",
              onclick: () => {
                subTab = value;
                render();
              },
            },
            label,
          ),
        ),
      ),
    );
    wrap.append(
      ...(currentFolder === "/" ? [] : [renderBreadcrumb(chromeMotion)]),
      ...(tagChips ? [tagChips] : []),
    );

    const view = [currentFolder, subTab, tagFilter ?? ""].join("|");
    if (view !== selectionView) {
      selectionView = view;
      clearSelection();
    }
    if (selectMode) {
      const visibleIds = inFolder.map((entry) => entry.id);
      // Drop what another device removed meanwhile.
      for (const id of selectedIds) if (!visibleIds.includes(id)) selectedIds.delete(id);
      for (const folder of selectedFolders) {
        if (!subfolders.includes(folder)) selectedFolders.delete(folder);
      }
      wrap.append(renderSelectionBar(visibleIds, subfolders));
    }

    const grid = h("div", { class: `td-grid${selectMode ? " td-selecting" : ""}` });
    if (currentFolder !== "/") {
      const motion = tileMotion(`folder-up:${currentFolder}`);
      grid.append(
        h(
          "button",
          {
            class: `td-folder up ${motion.class}`.trim(),
            style: motion.style,
            type: "button",
            onclick: () => {
              currentFolder = parentFolder(currentFolder);
              render();
            },
          },
          icon("back", 22),
          h("span", {}, "Up"),
        ),
      );
    }
    for (const folder of subfolders) {
      grid.append(renderFolder(folder));
    }
    for (const entry of inFolder) grid.append(renderEntry(entry));
    if (subfolders.length === 0 && inFolder.length === 0) {
      grid.append(
        h(
          "div",
          { class: "td-empty" },
          h("p", {}, "Nothing here yet."),
          h("p", { class: "td-muted" }, "Use “Sync folder” to send a local folder to Telegram."),
        ),
      );
    }
    wrap.append(grid);
    return wrap;
  }

  function renderBreadcrumb(animate: boolean): HTMLElement {
    const parts = folderParts(currentFolder);
    const crumbs: HTMLElement[] = [
      h(
        "button",
        {
          class: "td-crumb",
          type: "button",
          onclick: () => {
            currentFolder = "/";
            render();
          },
        },
        "TeleDrive",
      ),
    ];
    let path = "";
    parts.forEach((part) => {
      path += `/${part}`;
      const target = path;
      crumbs.push(
        h("span", { class: "td-crumb-sep" }, "/"),
        h(
          "button",
          {
            class: "td-crumb",
            type: "button",
            onclick: () => {
              currentFolder = target;
              render();
            },
          },
          part,
        ),
      );
    });
    return h(
      "div",
      { class: `td-breadcrumb${animate ? " td-animate" : ""}` },
      ...crumbs,
    );
  }

  function renderTagChips(index: DriveIndex, animate: boolean): HTMLElement | null {
    const tags = index.tags.filter((tag) => !tag.deleted);
    if (tags.length === 0) return null;
    return h(
      "div",
      { class: `td-tag-chips${animate ? " td-animate" : ""}` },
      h(
        "button",
        {
          class: `td-chip ${tagFilter === null ? "active" : ""}`.trim(),
          type: "button",
          onclick: () => {
            tagFilter = null;
            render();
          },
        },
        "All",
      ),
      ...tags.map((tag) =>
        h(
          "button",
          {
            class: `td-chip ${tagFilter === tag.id ? "active" : ""}`.trim(),
            type: "button",
            onclick: () => {
              tagFilter = tagFilter === tag.id ? null : tag.id;
              render();
            },
          },
          tag.name,
        ),
      ),
    );
  }

  /** Folder tile with a cover taken from the first media inside it. */
  function renderFolder(folder: string): HTMLElement {
    const index = cachedIndex;
    const entries = index ? liveEntries(index) : [];
    const inSubtree = entries.filter(
      (entry) => hostFolder(entry.folder) === folder || hostFolder(entry.folder).startsWith(`${folder}/`),
    );
    const motion = tileMotion(`folder:${folder}`);
    const cover = h("span", { class: "td-folder-cover" }, icon("folder", 20));
    const first = sortDriveEntries(inSubtree.filter((entry) => entry.thumbMsgId), "name")[0];
    if (first) {
      void telegramThumb(first.id)
        .then((path) => {
          if (!alive()) return;
          cover.replaceChildren(
            h("img", { src: assetUrl(path), alt: "", loading: "lazy", draggable: "false" }),
          );
        })
        .catch(() => undefined);
    }
    return h(
      "button",
      {
        class: `td-folder ${motion.class}${selectedFolders.has(folder) ? " td-selected" : ""}`.trim(),
        style: motion.style,
        type: "button",
        "aria-pressed": selectMode ? String(selectedFolders.has(folder)) : undefined,
        ...holdProps(selectedFolders, folder),
        onclick: (event: MouseEvent) => {
          if (selectionClick(event, selectedFolders, folder)) return;
          currentFolder = folder;
          render();
        },
        oncontextmenu: (event: MouseEvent) => {
          event.preventDefault();
          if (selectMode) {
            // A long press on touch also raises the context menu: don't undo it.
            if (!holdFired) toggleSelected(selectedFolders, folder);
            return;
          }
          showFolderActions(folder, inSubtree.length, inSubtree.reduce((sum, entry) => sum + entry.size, 0));
        },
      },
      cover,
      h("span", {}, folderParts(folder).pop() ?? folder),
      h("small", {}, `${inSubtree.length} file${inSubtree.length === 1 ? "" : "s"}`),
    );
  }

  function renderEntry(entry: DriveEntry): HTMLElement {
    const thumb = h("div", { class: "td-thumb" });
    if (entry.thumbMsgId) {
      thumb.append(h("span", { class: "td-thumb-placeholder" }, icon("photos", 20)));
      void telegramThumb(entry.id)
        .then((path) => {
          if (!alive()) return;
          thumb.replaceChildren(
            h("img", { src: assetUrl(path), alt: "", loading: "lazy", draggable: "false" }),
          );
        })
        .catch(() => undefined);
    } else if (entry.kind === "video") {
      // No ffmpeg here: the first frame comes from the stream itself. The URL
      // is only assigned once the tile scrolls into view, so a folder of
      // videos does not fire dozens of Telegram requests at once.
      const video = h("video", {
        class: "td-thumb-video",
        muted: true,
        playsinline: true,
        preload: "metadata",
        dataset: { src: telegramStreamUrl(entry.msgId, entry.name) },
      }) as HTMLVideoElement;
      video.muted = true;
      thumb.append(video);
      const observer = new IntersectionObserver((items) => {
        if (items.some((item) => item.isIntersecting)) {
          observer.disconnect();
          const src = video.dataset.src;
          if (!src) return;
          video.src = src;
          video.load();
        }
      });
      observer.observe(thumb);
      observers.push(observer);
    } else {
      thumb.append(
        h("span", { class: "td-thumb-placeholder" }, icon(entry.kind === "video" ? "videos" : "photos", 22)),
      );
    }
    if (entry.kind === "video") thumb.append(h("span", { class: "td-video-badge" }, icon("play", 12)));

    const motion = tileMotion(`entry:${entry.id}:${entry.modifiedAt}`);
    const card = h(
      "article",
      {
        class: `td-item ${motion.class}${selectedIds.has(entry.id) ? " td-selected" : ""}`.trim(),
        style: motion.style,
        dataset: { tdId: entry.id },
        oncontextmenu: (event: MouseEvent) => {
          event.preventDefault();
          if (selectMode) {
            if (!holdFired) toggleSelected(selectedIds, entry.id);
            return;
          }
          showEntryActions(entry);
        },
      },
      h(
        "button",
        {
          class: "td-item-body",
          type: "button",
          title: entry.name,
          "aria-pressed": selectMode ? String(selectedIds.has(entry.id)) : undefined,
          ...holdProps(selectedIds, entry.id),
          onclick: (event: MouseEvent) => {
            if (selectionClick(event, selectedIds, entry.id)) return;
            openEntry(entry);
          },
        },
        thumb,
        h("strong", {}, entry.name),
        h("span", {}, formatSize(entry.size)),
      ),
      h(
        "button",
        {
          class: "td-item-more",
          type: "button",
          title: "More",
          "aria-label": "More",
          onclick: () => showEntryActions(entry),
        },
        icon("more", 14),
      ),
    );
    return card;
  }

  // --- actions -------------------------------------------------------------

  /** Open a TeleDrive file outside the app: cache it, then shell-open the file. */
  function openCachedExternally(id: string): void {
    void telegramDownload(id)
      .then((path) => openExternal(path))
      .catch((error) => toast(String(error), "error"));
  }

  function openEntry(entry: DriveEntry): void {
    // Audio, PDFs and other documents have no in-app viewer.
    if (entry.kind !== "image" && entry.kind !== "video") {
      openCachedExternally(entry.id);
      return;
    }
    // Open the same list the grid shows, at the clicked item, so the feed
    // scrolls through the whole folder and back/history restore it like local.
    const index = cachedIndex;
    const list = index ? folderEntries(index) : [entry];
    const entries = list.length > 0 ? list : [entry];
    const startIndex = Math.max(0, entries.findIndex((item) => item.id === entry.id));
    const items = entries.map(mediaItemFrom);
    const title = folderParts(currentFolder).pop() ?? "TeleDrive";
    const onOpen = (item: MediaItem) => openCachedExternally(item.id);
    if (ctx.onOpenMedia) {
      ctx.onOpenMedia(items, startIndex, title, onOpen);
      return;
    }
    openFeed({
      items,
      startIndex,
      title,
      autoplaySeconds: 5,
      onClose: () => undefined,
      onInfo: () => undefined,
      onOpen,
    });
  }

  function mediaItemFrom(entry: DriveEntry): MediaItem {
    const isVideo = entry.kind === "video";
    return {
      id: entry.id,
      // tgstream is MIME-agnostic: it streams any indexed document by message
      // id, so images and videos share one URL form.
      path: telegramStreamUrl(entry.msgId, entry.name),
      name: entry.name,
      folder: folderParts(entry.folder).pop() ?? "TeleDrive",
      folderPath: entry.folder,
      ext: entry.name.includes(".") ? entry.name.split(".").pop()!.toLowerCase() : "",
      kind: isVideo ? "video" : "image",
      size: entry.size,
      modified: Math.floor(driveFileDate(entry) / 1000),
      width: entry.width,
      height: entry.height,
    };
  }

  // --- index writes are serialized so two saves cannot resolve out of order
  let saveChain: Promise<void> = Promise.resolve();
  let pendingSaves = 0;
  let saveSeq = 0;

  function saveDriveIndex(next: DriveIndex): void {
    cachedIndex = next;
    render();
    pendingSaves += 1;
    const seq = ++saveSeq;
    saveChain = saveChain
      .then(() => telegramIndexSave(next))
      .then((saved) => {
        // Never let a stale response replace newer state: only the last save
        // applies, and only when it actually changed something.
        if (seq !== saveSeq) return;
        if (!indexIsNewer(saved, cachedIndex)) return;
        cachedIndex = saved;
        render();
      })
      .catch((error) => toast(String(error), "error"))
      .finally(() => {
        pendingSaves = Math.max(0, pendingSaves - 1);
      }) as Promise<void>;
  }

  function createTag(index: DriveIndex, name: string, mediaId?: string, folderPath?: string): DriveIndex {
    const clean = name.trim();
    if (!clean) return index;
    const existing = index.tags.find((tag) => !tag.deleted && tag.name.toLowerCase() === clean.toLowerCase());
    if (existing) {
      return mediaId
        ? applyTag(index, existing.id, mediaId)
        : folderPath
          ? applyFolderTag(index, existing.id, folderPath)
          : index;
    }
    const tag = {
      id: `t${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 6)}`,
      name: clean,
      mediaIds: mediaId ? [mediaId] : [],
      folderPaths: folderPath ? [folderPath] : [],
      createdAt: Date.now(),
      modifiedAt: Date.now(),
      deleted: false,
    };
    return { ...index, tags: [...index.tags, tag] };
  }

  function applyTag(index: DriveIndex, tagId: string, mediaId: string): DriveIndex {
    const tags = index.tags.map((tag) => {
      if (tag.id !== tagId) return tag;
      const has = tag.mediaIds.includes(mediaId);
      return {
        ...tag,
        mediaIds: has ? tag.mediaIds.filter((id) => id !== mediaId) : [...tag.mediaIds, mediaId],
        modifiedAt: Date.now(),
      };
    });
    return { ...index, tags };
  }

  function applyFolderTag(index: DriveIndex, tagId: string, folderPath: string): DriveIndex {
    const tags = index.tags.map((tag) => {
      if (tag.id !== tagId) return tag;
      const has = tag.folderPaths.includes(folderPath);
      return {
        ...tag,
        folderPaths: has
          ? tag.folderPaths.filter((path) => path !== folderPath)
          : [...tag.folderPaths, folderPath],
        modifiedAt: Date.now(),
      };
    });
    return { ...index, tags };
  }

  /** Tag editor for one file or folder, with an inline "new tag" field. */
  function showTagSheet(target: { entry?: DriveEntry; folder?: string }): void {
    const index = cachedIndex;
    if (!index) return;
    const title = target.entry ? target.entry.name : (folderParts(target.folder ?? "/").pop() ?? "Folder");
    openSheet(`Tags · ${title}`, () => {
      const chips = h("div", { class: "td-tag-chips" });
      const nameInput = h("input", {
        class: "search-input",
        type: "text",
        placeholder: "New tag name",
        "aria-label": "New tag name",
      }) as HTMLInputElement;
      const paintChips = () => {
        const current = cachedIndex ?? index;
        const tags = current.tags.filter((tag) => !tag.deleted);
        chips.replaceChildren(
          ...(tags.length === 0
            ? [h("p", { class: "sheet-note" }, "No TeleDrive tags yet.")]
            : tags.map((tag) =>
                h(
                  "button",
                  {
                    class: `td-chip ${
                      target.entry
                        ? tag.mediaIds.includes(target.entry.id)
                          ? "active"
                          : ""
                        : tag.folderPaths.includes(target.folder ?? "")
                          ? "active"
                          : ""
                    }`.trim(),
                    type: "button",
                    onclick: () => {
                      const base = cachedIndex ?? index;
                      const next = target.entry
                        ? applyTag(base, tag.id, target.entry.id)
                        : applyFolderTag(base, tag.id, target.folder ?? "");
                      saveDriveIndex(next);
                      paintChips();
                    },
                  },
                  tag.name,
                ),
              )),
        );
      };
      paintChips();
      return h(
        "div",
        { class: "sheet-body" },
        h(
          "p",
          { class: "sheet-note" },
          "TeleDrive tags live in the shared index, so they sync to Telegram and to your other devices. Local tags are separate.",
        ),
        chips,
        h("div", { class: "popup-add" }, nameInput, h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: () => {
              const base = cachedIndex ?? index;
              const next = createTag(base, nameInput.value, target.entry?.id, target.folder);
              if (next === base) {
                toast("Type a tag name");
                return;
              }
              nameInput.value = "";
              saveDriveIndex(next);
              paintChips();
            },
          },
          icon("plus", 16),
          "Create",
        )),
      );
    });
  }

  function showEntryActions(entry: DriveEntry): void {
    openSheet(entry.name, (closeSheet) =>
      h(
        "div",
        { class: "sheet-body" },
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: () => {
              void openEntry(entry);
            },
          },
          icon("expand", 16),
          "Open",
        ),
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: () => {
              void telegramDownload(entry.id)
                .then((path) => toast(`Saved to cache: ${path}`))
                .catch((error) => toast(String(error), "error"));
            },
          },
          icon("download", 16),
          "Download to cache",
        ),
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: () => showTagSheet({ entry }),
          },
          icon("bookmark", 16),
          "Add to tag",
        ),
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: () => {
              openSheet("Properties", () =>
                h(
                  "div",
                  { class: "sheet-body details" },
                  h(
                    "div",
                    { class: "detail-list" },
                    detailLine("Name", entry.name),
                    detailLine("Type", `${entry.kind} · ${entry.mime}`),
                    detailLine("Size", formatSize(entry.size)),
                    detailLine(
                      "Resolution",
                      entry.width > 0 && entry.height > 0 ? `${entry.width} · ${entry.height}` : "Unknown",
                    ),
                    detailLine("Folder", entry.folder),
                    detailLine("Parts", String(entry.parts.length || 1)),
                    detailLine("Modified", new Date(driveFileDate(entry)).toLocaleString()),
                  ),
                ),
              );
            },
          },
          icon("info", 16),
          "Properties",
        ),
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: () => {
              closeSheet();
              toggleSelected(selectedIds, entry.id);
            },
          },
          icon("check", 16),
          "Select",
        ),
        h(
          "button",
          {
            class: "btn btn-danger",
            type: "button",
            onclick: () => {
              void askDialog({
                title: "Delete from TeleDrive?",
                body: h("p", {}, `${entry.name} will be removed from Telegram too.`),
                actions: [
                  { label: "Cancel", value: false },
                  { label: "Delete", value: true, danger: true, primary: true },
                ],
              }).then((ok) => {
                if (!ok) return;
                // A poll must not overwrite the tombstoned index this returns.
                pendingSaves += 1;
                void telegramDelete([entry.id])
                  .then(async (saved) => {
                    const tile = shell.querySelector<HTMLElement>(
                      `[data-td-id="${CSS.escape(entry.id)}"]`,
                    );
                    if (tile) await animateOut(tile);
                    cachedIndex = saved;
                    render();
                  })
                  .catch((error) => toast(String(error), "error"))
                  .finally(() => {
                    pendingSaves = Math.max(0, pendingSaves - 1);
                  });
              });
            },
          },
          icon("trash", 16),
          "Delete",
        ),
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: () => {
              void telegramCacheClear()
                .then(() => {
                  cachedCacheBytes = 0;
                  toast("Cache cleared");
                  render();
                })
                .catch((error) => toast(String(error), "error"));
            },
          },
          "Clear cache",
        ),
      ),
    );
  }

  /** Right-click menu for a TeleDrive folder tile. */
  function showFolderActions(folder: string, count: number, size: number): void {
    openSheet(folderParts(folder).pop() ?? folder, (closeSheet) =>
      h(
        "div",
        { class: "sheet-body" },
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: () => {
              currentFolder = folder;
              render();
            },
          },
          icon("folder", 16),
          "Open folder",
        ),
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: () => {
              closeSheet();
              toggleSelected(selectedFolders, folder);
            },
          },
          icon("check", 16),
          "Select",
        ),
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: () => showTagSheet({ folder }),
          },
          icon("bookmark", 16),
          "Add to tag",
        ),
        h(
          "div",
          { class: "detail-list" },
          detailLine("Path", folder),
          detailLine("Files", String(count)),
          detailLine("Size", formatSize(size)),
        ),
      ),
    );
  }

  function detailLine(label: string, value: string): HTMLElement {
    return h(
      "div",
      { class: "detail-row" },
      h("span", { class: "detail-label" }, label),
      h("span", { class: "detail-value" }, value),
    );
  }

  async function syncFolder(): Promise<void> {
    try {
      const picked = await openDialog({
        directory: true,
        multiple: false,
        title: "Pick a folder to sync to TeleDrive",
      });
      if (typeof picked !== "string") return;
      showSyncProgress({ phase: "upload", name: picked, done: 0, total: 0 });
      // The upload returns the merged index; keep polls away until it lands.
      pendingSaves += 1;
      try {
        const saved = await telegramUpload([picked], currentFolder);
        cachedIndex = saved;
        render();
        toast("Folder synced to TeleDrive");
      } finally {
        pendingSaves = Math.max(0, pendingSaves - 1);
      }
    } catch (error) {
      toast(String(error), "error");
    } finally {
      hideSyncProgress();
      render();
    }
  }

  // --- boot ----------------------------------------------------------------

  async function boot(force = false): Promise<void> {
    // A slow earlier boot must not overwrite a newer render with old data.
    const token = ++bootSeq;
    if (!inTauri()) {
      shell.replaceChildren(
        h("div", { class: "td-empty" }, h("p", {}, "TeleDrive runs inside the VGallery app.")),
      );
      return;
    }
    try {
      // Paint at once from what is already known (memory, else the offline config and index):
      // while a long upload keeps the Telegram connection busy, the network calls below can
      // take minutes, and the tab must not stay blank until they answer.
      if (!cachedStatus) {
        const hint = await telegramStatusLocal().catch(() => null);
        if (hint?.authorized && token === bootSeq && alive()) {
          setStatus(hint);
          if (!cachedIndex) cachedIndex = await telegramIndexLocal().catch(() => null);
          render();
        }
      } else if (alive()) {
        render();
      }
      const status = force || !cachedStatus || !cachedStatus.userName ? await refreshStatus() : cachedStatus;
      if (status.authorized) {
        if (!status.channelTitle) {
          await telegramChannelEnsure().catch(() => undefined);
          await refreshStatus();
        }
        await refreshIndex().catch((error) => toast(String(error), "error"));
      }
      if (token !== bootSeq) return;
      if (!alive()) return;
      render();
      // The QR code has nothing to click: start it as soon as the card shows.
      if (!status.authorized && stage === "qr" && !qrStep && !qrTimer) startQr();
    } catch (error) {
      if (token !== bootSeq) return;
      if (!alive()) return;
      shell.replaceChildren(
        h(
          "div",
          { class: "td-empty" },
          h("p", {}, String(error)),
          h(
            "button",
            { class: "btn btn-ghost", type: "button", onclick: () => void boot(true) },
            "Retry",
          ),
        ),
      );
    }
  }

  const track = (pending: Promise<UnlistenFn>) => {
    // The listener may resolve after dispose; then unlisteners is already
    // emptied and pushing would leak it forever, so unlisten on the spot.
    void pending.then((off) => (disposed ? off() : unlisteners.push(off))).catch(() => undefined);
  };
  // Real-time: other devices change the index; merge it every few seconds.
  function pollIndex(force = false): void {
    if (!alive() || !cachedStatus?.authorized) return;
    // A save in flight owns cachedIndex; a poll would race it.
    if (pendingSaves > 0) return;
    if (!force && (document.hidden || pollInFlight)) return;
    pollInFlight = true;
    const seq = ++pollSeq;
    telegramIndexGet()
      .then((index) => {
        // A newer poll started meanwhile: this answer is stale.
        if (!alive() || seq !== pollSeq || pendingSaves > 0) return;
        if (!indexIsNewer(index, cachedIndex)) return;
        cachedIndex = index;
        render();
      })
      .catch(() => undefined)
      .finally(() => {
        if (seq === pollSeq) pollInFlight = false;
      });
  }
  // Backend probes the channel with two tiny requests when nothing changed, so
  // a 3 s poll is cheap; Telegram's own push (below) makes it near-instant.
  pollTimer = window.setInterval(() => pollIndex(), 3000);
  let pushTimer = 0;
  track(
    listen("vgallery:tg-changed", () => {
      // A burst of pushes (a whole folder uploading) syncs once.
      window.clearTimeout(pushTimer);
      pushTimer = window.setTimeout(() => pollIndex(true), 700);
    }),
  );
  track(
    listen<string>("vgallery:tg-channel-changed", (event) => {
      toast(`TeleDrive now syncs with "${event.payload}"`, "info");
      cachedIndex = null;
      pollIndex(true);
    }),
  );
  // A library that cannot be read used to look exactly like "the other
  // device's files never arrive": say it, once per distinct problem.
  let lastSyncError = "";
  track(
    listen<string>("vgallery:tg-sync-error", (event) => {
      const message = event.payload ?? "";
      if (message && message !== lastSyncError) toast(message, "error");
      lastSyncError = message;
    }),
  );
  // Coming back to the window is the moment the user expects fresh data.
  const refreshWhenVisible = () => {
    if (document.visibilityState === "visible") pollIndex(true);
  };
  document.addEventListener("visibilitychange", refreshWhenVisible);
  window.addEventListener("focus", refreshWhenVisible);

  void boot(true);

  return () => {
    disposed = true;
    bootSeq += 1;
    window.clearInterval(pollTimer);
    window.clearTimeout(pushTimer);
    document.removeEventListener("visibilitychange", refreshWhenVisible);
    window.removeEventListener("focus", refreshWhenVisible);
    window.removeEventListener("keydown", onSelectionKey);
    window.clearTimeout(holdTimer);
    stopQr();
    for (const off of unlisteners) off();
    unlisteners.length = 0;
    for (const observer of observers.splice(0)) observer.disconnect();
  };
}

/** All folders directly under `path`, from folder records and file locations. */
function folderChildren(index: DriveIndex, path: string): string[] {
  const base = hostFolder(path);
  const found = new Set<string>();
  const all = [
    ...index.folders.filter((folder) => !folder.deleted).map((folder) => folder.path),
    ...index.entries.filter((entry) => !entry.deleted).map((entry) => entry.folder),
  ];
  for (const raw of all) {
    const folder = hostFolder(raw);
    if (folder === base || !folder.startsWith(base === "/" ? "/" : `${base}/`)) continue;
    const rest = folder.slice(base === "/" ? 1 : base.length + 1);
    const child = rest.split("/")[0];
    if (child) found.add(joinFolder(base, child));
  }
  return [...found].sort(naturalCompare);
}

/** Used by the main shell when a Local item is synced to TeleDrive. */
export async function syncPathsToTeleDrive(paths: string[], folder = "/"): Promise<DriveIndex> {
  const saved = await telegramUpload(paths, folder);
  // Keep the mounted view's cache fresh; it re-renders on its next paint.
  if (indexIsNewer(saved, cachedIndex)) cachedIndex = saved;
  return saved;
}
