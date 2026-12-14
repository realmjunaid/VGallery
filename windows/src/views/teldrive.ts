/**
 * TeleDrive: the Telegram-backed photo/video library.
 *
 * The same Telegram account on Windows and Android shows the same files,
 * folders and tags because the index lives in the storage channel and is
 * merged by revision. Media streams straight from Telegram through the
 * `tgstream` URI scheme; photos and thumbnails are cached locally.
 */

import { listen, type UnlistenFn } from "@tauri-apps/api/event";
import { open as openDialog } from "@tauri-apps/plugin-dialog";
import qrcode from "qrcode-generator";
import {
  assetUrl,
  inTauri,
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
  telegramStatus,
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
import { askDialog, h, openSheet, toast } from "../lib/dom";
import { icon } from "../lib/icons";
import { openFeed } from "./feed";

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

function taggedIds(
  index: DriveIndex,
  tagId: string | null,
): { ids: Set<string>; folders: string[] } | null {
  if (!tagId) return null;
  const tag = index.tags.find((item) => item.id === tagId && !item.deleted);
  return { ids: new Set(tag?.mediaIds ?? []), folders: tag?.folderPaths ?? [] };
}

export interface TeleDriveContext {
  /** Opens media through the app's feed so back/history keep working. */
  onOpenMedia?: (item: MediaItem) => void;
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
  let stage: LoginStage = "key";
  let keyCardRequested = false;
  let passwordHint: string | null = null;
  let qrStep: TgQrStep | null = null;
  let progress: TgProgress | null = null;
  const unlisteners: UnlistenFn[] = [];
  const observers: IntersectionObserver[] = [];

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
    cachedIndex = index;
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
    shell.append(renderAccountBar(status));
    shell.append(renderLibrary());
    const progressBar = renderProgress();
    if (progressBar) shell.append(progressBar);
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
        cacheButton(),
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

  /** "Cache 12 MB" button: shows the size and clears it after a confirm. */
  function cacheButton(): HTMLElement {
    const label = h("span", {}, "Cache");
    // Every render builds a new button: reuse the last size instead of
    // asking the backend again (and again) for it.
    if (cachedCacheBytes !== null) {
      label.textContent = `Cache ${formatSize(cachedCacheBytes)}`;
    } else {
      void telegramCacheSize()
        .then((bytes) => {
          cachedCacheBytes = bytes;
          label.textContent = `Cache ${formatSize(bytes)}`;
        })
        .catch(() => undefined);
    }
    return h(
      "button",
      {
        class: "btn btn-ghost",
        type: "button",
        title: "Clear cached TeleDrive files and thumbnails",
        onclick: () => {
          void askDialog({
            title: "Clear TeleDrive cache?",
            body: h(
              "p",
              {},
              "Cached files and thumbnails are deleted. They download again from Telegram when opened.",
            ),
            actions: [
              { label: "Cancel", value: false },
              { label: "Clear cache", value: true, danger: true, primary: true },
            ],
          }).then((ok) => {
            if (!ok) return;
            void telegramCacheClear()
              .then(() => {
                cachedCacheBytes = 0;
                toast("Cache cleared");
                render();
              })
              .catch((error) => toast(String(error), "error"));
          });
        },
      },
      icon("trash", 16),
      label,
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
        "Create an app at my.telegram.org (API development tools) and paste its api_id and api_hash. They stay on this device, the hash encrypted by Windows.",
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

  function renderAccountBar(status: TgStatus): HTMLElement {
    return h(
      "div",
      { class: "td-account" },
      h("span", { class: "td-dot" }),
      h("strong", {}, status.userName ?? "Telegram"),
      h("span", { class: "td-muted" }, status.channelTitle ? `· ${status.channelTitle}` : ""),
      h(
        "button",
        {
          class: "text-btn",
          type: "button",
          title: "Choose the Telegram channel that stores TeleDrive",
          onclick: () => showChannelSheet(),
        },
        "Channel",
      ),
      h(
        "button",
        {
          class: "text-btn",
          type: "button",
          onclick: () => {
            void askDialog({
              title: "Sign out of Telegram?",
              body: h("p", {}, "TeleDrive files stay in Telegram; this device just forgets the login."),
              actions: [
                { label: "Cancel", value: false },
                { label: "Sign out", value: true, danger: true, primary: true },
              ],
            }).then((ok) => {
              if (!ok) return;
              void telegramLogout()
                .then(() => boot(true))
                .catch((error) => toast(String(error), "error"));
            });
          },
        },
        "Sign out",
      ),
    );
  }

  /** Pick which Telegram channel stores the TeleDrive index and files. */
  function showChannelSheet(): void {
    let close = () => {};
    const list = h(
      "div",
      { class: "link-list" },
      h("p", { class: "sheet-note" }, "Loading channels…"),
    );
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
                void boot(true);
              })
              .catch((error) => toast(String(error), "error"));
          },
        },
        icon("refresh", 16),
        "Use automatic VGallery Drive",
      ),
      list,
    );
    close = openSheet("Storage channel", () => body, { wide: true });
    telegramChannelsList()      .then((channels) => {
        if (channels.length === 0) {
          list.replaceChildren(h("p", { class: "sheet-note" }, "No channels found in this account."));
          return;
        }
        list.replaceChildren(
          ...channels.map((channel) =>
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
                        void boot(true);
                      })
                      .catch((error) => toast(String(error), "error"));
                  },
                },
                "Use",
              ),
            ),
          ),
        );
      })
      .catch((error) =>
        list.replaceChildren(h("p", { class: "sheet-note" }, String(error))),
      );
  }

  function renderLibrary(): HTMLElement {    const index = cachedIndex;
    if (!index) {
      return h("div", { class: "td-empty" }, h("p", {}, "Loading TeleDrive…"));
    }
    const tagIds = taggedIds(index, tagFilter);
    const inTag = (entry: DriveEntry): boolean =>
      !tagIds ||
      tagIds.ids.has(entry.id) ||
      tagIds.folders.some(
        (folder) =>
          hostFolder(entry.folder) === hostFolder(folder) ||
          hostFolder(entry.folder).startsWith(`${hostFolder(folder)}/`),
      );
    const entries = liveEntries(index)
      .filter((entry) => (subTab === "photos" ? entry.kind === "image" : entry.kind === "video"))
      .filter(inTag);
    const inFolder = entries.filter((entry) => hostFolder(entry.folder) === hostFolder(currentFolder));
    const subfolders = folderChildren(index, currentFolder);

    const wrap = h("div", { class: "td-library" });
    const tagChips = renderTagChips(index);
    wrap.append(
      h(
        "div",
        { class: "td-subtabs" },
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
      renderBreadcrumb(),
      ...(tagChips ? [tagChips] : []),
    );

    const grid = h("div", { class: "td-grid" });
    if (currentFolder !== "/") {
      grid.append(
        h(
          "button",
          {
            class: "td-folder up",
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

  function renderBreadcrumb(): HTMLElement {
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
    return h("div", { class: "td-breadcrumb" }, ...crumbs);
  }

  function renderTagChips(index: DriveIndex): HTMLElement | null {
    const tags = index.tags.filter((tag) => !tag.deleted);
    if (tags.length === 0) return null;
    return h(
      "div",
      { class: "td-tag-chips" },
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
    const cover = h("span", { class: "td-folder-cover" }, icon("folder", 20));
    const first = inSubtree.find((entry) => entry.thumbMsgId);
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
        class: "td-folder",
        type: "button",
        onclick: () => {
          currentFolder = folder;
          render();
        },
        oncontextmenu: (event: MouseEvent) => {
          event.preventDefault();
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

    const card = h(
      "article",
      {
        class: "td-item",
        oncontextmenu: (event: MouseEvent) => {
          event.preventDefault();
          showEntryActions(entry);
        },
      },
      h(
        "button",
        {
          class: "td-item-body",
          type: "button",
          title: entry.name,
          onclick: () => void openEntry(entry),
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

  function renderProgress(): HTMLElement | null {
    if (!progress) return null;
    const percent =
      progress.total > 0 ? Math.min(100, Math.round((progress.done / progress.total) * 100)) : 0;
    return h(
      "div",
      { class: "td-progress" },
      h("span", {}, `${progress.phase === "upload" ? "Uploading" : "Downloading"} ${progress.name} · ${percent}%`),
      h("div", { class: "td-progress-bar" }, h("div", { style: { width: `${percent}%` } })),
    );
  }

  // --- actions -------------------------------------------------------------

  async function openEntry(entry: DriveEntry): Promise<void> {
    try {
      const item = await mediaItemFor(entry);
      if (ctx.onOpenMedia) {
        ctx.onOpenMedia(item);
        return;
      }
      openFeed({
        items: [item],
        startIndex: 0,
        title: entry.name,
        autoplaySeconds: 5,
        onClose: () => undefined,
        onInfo: () => undefined,
        onOpen: () => undefined,
      });
    } catch (error) {
      toast(String(error), "error");
    }
  }

  async function mediaItemFor(entry: DriveEntry): Promise<MediaItem> {
    const isVideo = entry.kind === "video";
    const path = isVideo
      ? telegramStreamUrl(entry.msgId, entry.name)
      : await telegramDownload(entry.id);
    return {
      id: entry.id,
      path,
      name: entry.name,
      folder: folderParts(entry.folder).pop() ?? "TeleDrive",
      folderPath: entry.folder,
      ext: entry.name.includes(".") ? entry.name.split(".").pop()!.toLowerCase() : "",
      kind: isVideo ? "video" : "image",
      size: entry.size,
      modified: entry.modifiedAt,
      width: 0,
      height: 0,
    };
  }

  // --- index writes are serialized so two saves cannot resolve out of order
  let saveChain: Promise<void> = Promise.resolve();
  let pendingSaves = 0;

  function saveDriveIndex(next: DriveIndex): void {
    cachedIndex = next;
    render();
    pendingSaves += 1;
    saveChain = saveChain
      .then(() => telegramIndexSave(next))
      .then((saved) => {
        // Never let a stale response replace newer state.
        if (!cachedIndex || saved.rev >= cachedIndex.rev) {
          cachedIndex = saved;
          render();
        }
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
    openSheet(entry.name, () =>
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
                    detailLine("Modified", new Date(entry.modifiedAt).toLocaleString()),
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
                void telegramDelete([entry.id])
                  .then((saved) => {
                    cachedIndex = saved;
                    render();
                  })
                  .catch((error) => toast(String(error), "error"));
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
    openSheet(folderParts(folder).pop() ?? folder, () =>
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
      progress = { phase: "upload", name: picked, done: 0, total: 0 };
      render();
      const saved = await telegramUpload([picked], currentFolder);
      cachedIndex = saved;
      toast("Folder synced to TeleDrive");
    } catch (error) {
      toast(String(error), "error");
    } finally {
      progress = null;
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
      const status = force || !cachedStatus ? await refreshStatus() : cachedStatus;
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
  track(
    listen<TgProgress>("vgallery:tg-progress", (event) => {
      progress = event.payload;
      if (!alive()) return;
      const bar = shell.querySelector(".td-progress");
      if (bar) bar.replaceWith(renderProgress() ?? h("span"));
      else if (progress.phase === "upload") shell.append(renderProgress() ?? h("span"));
    }),
  );

  // Real-time: other devices change the index; merge it every few seconds.
  pollTimer = window.setInterval(() => {
    if (!alive() || !cachedStatus?.authorized || document.hidden) return;
    // A save in flight owns cachedIndex; a poll would race it.
    if (pendingSaves > 0) return;
    telegramIndexGet()
      .then((index) => {
        if (!alive() || pendingSaves > 0) return;
        if (!cachedIndex || index.rev !== cachedIndex.rev) {
          cachedIndex = index;
          render();
        }
      })
      .catch(() => undefined);
  }, 12000);

  void boot(true);

  return () => {
    disposed = true;
    bootSeq += 1;
    window.clearInterval(pollTimer);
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
  return [...found].sort((a, b) => a.localeCompare(b));
}

/** Used by the main shell when a Local item is synced to TeleDrive. */
export async function syncPathsToTeleDrive(paths: string[], folder = "/"): Promise<DriveIndex> {
  return telegramUpload(paths, folder);
}
