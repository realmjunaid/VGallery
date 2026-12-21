import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { open } from "@tauri-apps/plugin-dialog";
import {
  downloadsFolder,
  downloadsList,
  downloadsSetFolder,
  downloadsSetSpeedLimit,
  inTauri,
  installWindowsUpdate,
  openUrl,
  revealInExplorer,
  telegramCacheClear,
  telegramCacheSize,
  telegramLogout,
  telegramConfigSave,
  telegramStatus,
  type AppInfo,
  type Library,
  type UpdateProgress,
} from "../lib/api";
import { applyBackup, buildBackup } from "../lib/backup";
import { askDialog, enterOnce, h, iconButton, openSheet, promptDialog, toast } from "../lib/dom";
import { formatBytes, plural } from "../lib/format";
import { icon, type IconName } from "../lib/icons";
import { ACCENTS, clampSeconds, type AccentName, type Settings, type ThemeMode } from "../lib/settings";
import { createTag, deleteTag, loadTags, renameTag } from "../lib/tags";
import { telegramGuide } from "./telegramGuide";

const UPDATE_REPO = "realmjunaid/vgallery";
const RELEASES_API = `https://api.github.com/repos/${UPDATE_REPO}/releases?per_page=100`;
const SOURCE_URL = `https://github.com/${UPDATE_REPO}`;
const ISSUES_URL = `${SOURCE_URL}/issues`;
const DEVELOPER_URL = "https://mjunaid.me";

interface ReleaseAsset {
  name: string;
  browser_download_url: string;
}

interface WindowsRelease {
  tag: string;
  url: string;
  asset: ReleaseAsset | null;
}

function versionParts(value: string): number[] {
  const parts = value
    .trim()
    .replace(/^v/i, "")
    .split(/[^0-9]+/)
    .filter(Boolean)
    .slice(0, 3)
    .map((part) => Number(part) || 0);
  while (parts.length < 3) parts.push(0);
  return parts;
}

function displayVersion(tag: string): string {
  return tag.trim().replace(/^v/i, "").replace(/-windows$/i, "");
}

function isNewerVersion(remote: string, local: string): boolean {
  const a = versionParts(remote);
  const b = versionParts(local);
  for (let i = 0; i < 3; i += 1) {
    if (a[i] !== b[i]) return a[i] > b[i];
  }
  return false;
}

function pickInstaller(assets: ReleaseAsset[]): ReleaseAsset | null {
  const exes = assets.filter((entry) => /\.exe$/i.test(entry.name));
  return (
    exes.find((entry) => /x64-setup\.exe$/i.test(entry.name)) ??
    exes.find((entry) => /setup\.exe$/i.test(entry.name)) ??
    exes.find((entry) => /vgallery/i.test(entry.name)) ??
    null
  );
}

/** Newest GitHub release that actually ships a Windows installer. Android APKs are ignored. */
async function fetchLatestWindowsRelease(signal?: AbortSignal): Promise<WindowsRelease | null> {
  const response = await fetch(RELEASES_API, {
    headers: { Accept: "application/vnd.github+json", "User-Agent": "VGallery" },
    signal,
  });
  if (response.status === 404) return null;
  // 403/429 is the anonymous API limit (60 an hour per address): use the release feed instead.
  if (!response.ok) return invoke<WindowsRelease | null>("latest_windows_release_from_feed");
  const data = (await response.json()) as Array<{
    tag_name?: string;
    html_url?: string;
    assets?: ReleaseAsset[];
  }>;
  if (!Array.isArray(data)) return null;
  let best: WindowsRelease | null = null;
  for (const entry of data) {
    const tag = String(entry.tag_name ?? "").trim();
    const asset = pickInstaller(Array.isArray(entry.assets) ? entry.assets : []);
    if (!tag || !asset) continue;
    if (!best || isNewerVersion(tag, best.tag)) {
      best = { tag, url: entry.html_url ?? `${SOURCE_URL}/releases`, asset };
    }
  }
  return best;
}

export interface SettingsContext {
  settings: Settings;
  library: Library | null;
  info: AppInfo | null;
  trashCount: number;
  onChange: (settings: Settings) => void;
  onBack: () => void;
  onRefresh: () => Promise<void>;
  onOpenTrash: () => void;
  onAddFolder: () => Promise<void>;
  onRemoveFolder: (path: string) => Promise<void>;
  onEmptyTrash: () => Promise<void>;
}

function section(title: string, ...children: (Node | null)[]): HTMLElement {
  return h(
    "section",
    { class: "settings-section" },
    h("h2", {}, title),
    h("div", { class: "card" }, ...children),
  );
}

function row(title: string, subtitle: string, control: Node): HTMLElement {
  return h(
    "div",
    { class: "setting-row" },
    h("div", { class: "setting-copy" }, h("h3", {}, title), h("p", {}, subtitle)),
    h("div", { class: "setting-control" }, control),
  );
}

function toggle(checked: boolean, onChange: (value: boolean) => void): HTMLElement {
  const button = h("button", {
    class: `switch ${checked ? "on" : ""}`.trim(),
    type: "button",
    role: "switch",
    "aria-checked": String(checked),
    onclick: () => {
      const next = !button.classList.contains("on");
      button.classList.toggle("on", next);
      button.setAttribute("aria-checked", String(next));
      onChange(next);
    },
  });
  return button;
}

function segmented<T extends string>(
  options: { value: T; label: string }[],
  value: T,
  onPick: (value: T) => void,
): HTMLElement {
  const wrap = h("div", { class: "segmented", role: "group" });
  for (const option of options) {
    const button = h(
      "button",
      {
        class: `segment ${option.value === value ? "active" : ""}`.trim(),
        type: "button",
        onclick: () => {
          for (const child of wrap.children) child.classList.remove("active");
          button.classList.add("active");
          onPick(option.value);
        },
      },
      option.label,
    );
    wrap.append(button);
  }
  return wrap;
}

export function renderSettings(container: HTMLElement, ctx: SettingsContext): void {
  const { settings } = ctx;
  const update = (patch: Partial<Settings>) => {
    Object.assign(settings, patch);
    ctx.onChange(settings);
  };

  const back = iconButton("back", "Back to library", () => ctx.onBack());

  const head = h(
    "header",
    { class: "subpage-head" },
    back,
    h("div", {}, h("h1", {}, "Settings"), h("p", {}, "Appearance, playback, library, tags and backup")),
    h("div", { class: "head-spacer" }),
    h(
      "button",
      { class: "btn btn-ghost", type: "button", onclick: () => void ctx.onRefresh() },
      icon("refresh", 18),
      "Rescan",
    ),
  );

  // --- appearance --------------------------------------------------------

  const accRow = h("div", { class: "accent-row" });
  for (const [name, accent] of Object.entries(ACCENTS) as [AccentName, (typeof ACCENTS)[AccentName]][]) {
    const dot = h("button", {
      class: `accent-dot ${settings.accent === name ? "active" : ""}`.trim(),
      type: "button",
      title: accent.label,
      "aria-label": accent.label,
      style: { background: accent.hex },
      onclick: () => {
        for (const child of accRow.children) child.classList.remove("active");
        dot.classList.add("active");
        update({ accent: name });
      },
    });
    accRow.append(dot);
  }

  const appearance = section(
    "Appearance",
    row(
      "Theme",
      "Follow Windows, or force dark or light.",
      segmented<ThemeMode>(
        [
          { value: "system", label: "System" },
          { value: "dark", label: "Dark" },
          { value: "light", label: "Light" },
        ],
        settings.theme,
        (value) => update({ theme: value }),
      ),
    ),
    row(
      "Pure black",
      "Use true AMOLED black instead of charcoal in the dark theme.",
      toggle(settings.amoled, (value) => update({ amoled: value })),
    ),
    row("Accent", "Used for selection, badges and the play state.", accRow),
  );

  // --- playback ----------------------------------------------------------

  const secondsValue = h("span", { class: "stepper-value" }, `${settings.autoplaySeconds}s`);
  const slider = h("input", {
    type: "range",
    min: "1",
    max: "15",
    step: "1",
    value: String(settings.autoplaySeconds),
    class: "slider",
  }) as HTMLInputElement;
  const setSeconds = (value: number) => {
    const next = clampSeconds(value);
    const changed = next !== settings.autoplaySeconds;
    secondsValue.textContent = `${next}s`;
    if (changed) {
      // Restart a tiny bump so the number visibly changes.
      secondsValue.classList.remove("step");
      void secondsValue.offsetWidth;
      secondsValue.classList.add("step");
    }
    slider.value = String(next);
    update({ autoplaySeconds: next });
  };
  const stepper = h(
    "div",
    { class: "stepper" },
    h("button", { class: "stepper-btn", type: "button", onclick: () => setSeconds(settings.autoplaySeconds - 1), "aria-label": "Slower" }, icon("minus", 16)),
    secondsValue,
    h("button", { class: "stepper-btn", type: "button", onclick: () => setSeconds(settings.autoplaySeconds + 1), "aria-label": "Faster" }, icon("plus", 16)),
  );
  slider.addEventListener("input", () => setSeconds(Number(slider.value)));

  const playback = section(
    "Playback",
    row(
      "Photo autoplay",
      "How long a still photo stays on screen in the full-screen feed.",
      h("div", { class: "stepper-stack" }, stepper, slider),
    ),
    h(
      "div",
      { class: "card-note" },
      icon("clock", 15),
      h("span", {}, "Videos, GIFs and animated images always play for their own length — this timer is for photos only."),
    ),
  );

  // --- library -----------------------------------------------------------

  const library = ctx.library;
  const groupToggle = toggle(settings.groupSimilar, (value) => update({ groupSimilar: value }));

  const rootRows = h("div", { class: "root-list" });
  const roots = library?.roots ?? ctx.info?.roots ?? [];
  if (roots.length === 0) {
    rootRows.append(h("p", { class: "empty-note" }, "No folders yet. Add one to start the gallery."));
  }
  roots.forEach((root, index) => {
    rootRows.append(
      enterOnce(
        h(
          "div",
          { class: "root-row" },
          icon("folder", 18),
          h("span", { class: "root-path", title: root }, root),
          h("button", {
            class: "icon-btn subtle",
            type: "button",
            title: "Remove folder",
            "aria-label": `Remove ${root}`,
            onclick: async () => {
              const ok = await askDialog({
                title: "Remove this folder?",
                body: h("p", {}, "VGallery will stop showing its photos. The files stay on disk."),
                actions: [
                  { label: "Keep", value: false },
                  { label: "Remove", value: true, danger: true, primary: true },
                ],
              });
              if (ok) await ctx.onRemoveFolder(root);
            },
          }, icon("close", 16)),
        ),
        `root:${root}`,
        index,
      ),
    );
  });

  const totalLine = library
    ? `${library.totalCount} ${plural(library.totalCount, "item")} · ${formatBytes(library.totalSize)} · ${library.folders.length} ${plural(library.folders.length, "folder")}`
    : "Scanning…";

  const librarySection = section(
    "Library",
    row(
      "Group similar folders",
      "Gathers Camera Roll with Camera, WhatsApp Images with WhatsApp Video, and so on.",
      groupToggle,
    ),
    h(
      "div",
      { class: "setting-block" },
      h("div", { class: "setting-copy" }, h("h3", {}, "Folders"), h("p", {}, totalLine)),
      rootRows,
      h(
        "div",
        { class: "inline-actions" },
        h(
          "button",
          { class: "btn btn-ghost", type: "button", onclick: () => void ctx.onAddFolder() },
          icon("plus", 17),
          "Add folder",
        ),
      ),
    ),
  );

  // --- tag folders -------------------------------------------------------

  const tagList = h("div");
  const paintTags = () => {
    const tags = loadTags();
    if (tags.length === 0) {
      tagList.replaceChildren(
        h("p", { class: "empty-note", style: { padding: "16px 18px" } }, "No tag folders yet. Create one to group folders and items."),
      );
      return;
    }
    tagList.replaceChildren(
      ...tags.map((tag, index) =>
        enterOnce(
          row(
            tag.name,
            `${tag.folderNames.length} folders · ${tag.mediaPaths.length} items`,
            h(
              "div",
              { class: "inline-actions" },
            h(
              "button",
              {
                class: "btn btn-ghost",
                type: "button",
                onclick: async () => {
                  const name = await promptDialog({
                    title: "Rename tag folder",
                    label: "Tag folder name",
                    value: tag.name,
                    confirmLabel: "Rename",
                  });
                  if (name === null) return;
                  renameTag(tag.id, name);
                  paintTags();
                  toast("Tag folder renamed");
                },
              },
              "Rename",
            ),
            h(
              "button",
              {
                class: "btn btn-ghost danger-text",
                type: "button",
                onclick: async () => {
                  const ok = await askDialog({
                    title: "Delete this tag folder?",
                    body: h(
                      "p",
                      {},
                      `"${tag.name}" will be removed. Photos and videos stay on disk.`,
                    ),
                    actions: [
                      { label: "Keep", value: false },
                      { label: "Delete", value: true, danger: true, primary: true },
                    ],
                  });
                  if (!ok) return;
                  deleteTag(tag.id);
                  paintTags();
                  toast("Tag folder deleted");
                },
              },
              "Delete",
            ),
          ),
        ),
        `tag-row:${tag.id}`,
        index,
        ),
      ),
    );
  };
  paintTags();

  const tagsSection = section(
    "Tag folders",
    tagList,
    h(
      "div",
      { class: "setting-block" },
      h(
        "div",
        { class: "setting-copy" },
        h("h3", {}, "Albums only in VGallery"),
        h("p", {}, "A tag folder groups folder names and individual items. It does not move files."),
      ),
      h(
        "div",
        { class: "inline-actions" },
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: async () => {
              const name = await promptDialog({
                title: "New tag folder",
                label: "Tag folder name",
                placeholder: "e.g. Wallpapers",
                confirmLabel: "Create",
              });
              if (name === null) return;
              createTag(name);
              paintTags();
              toast("Tag folder created");
            },
          },
          icon("plus", 17),
          "New tag folder",
        ),
      ),
    ),
  );

  // --- downloads ---------------------------------------------------------

  const downloadsDir = h("p", {}, "");
  const paintDownloadsDir = async () => {
    if (!inTauri()) {
      downloadsDir.textContent = "Downloads are handled by the desktop app.";
      return;
    }
    try {
      downloadsDir.textContent = await downloadsFolder();
    } catch {
      downloadsDir.textContent = "Could not read the download folder.";
    }
  };
  void paintDownloadsDir();

  const downloadsSection = section(
    "Downloads",
    h(
      "div",
      { class: "setting-block" },
      h(
        "div",
        { class: "setting-copy" },
        h("h3", {}, "Download folder"),
        downloadsDir,
        h("p", {}, "New downloads are saved here. Empty restores the default Downloads\\VGallery."),
      ),
      h(
        "div",
        { class: "inline-actions" },
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: async () => {
              if (!inTauri()) return;
              try {
                const picked = await open({ directory: true, title: "Choose the download folder" });
                if (!picked || Array.isArray(picked)) return;
                await downloadsSetFolder(picked);
                downloadsDir.textContent = picked;
                toast("Download folder updated");
              } catch (error) {
                toast(error instanceof Error ? error.message : "Could not change the download folder", "error");
              }
            },
          },
          icon("folder", 15),
          "Change folder",
        ),
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: async () => {
              if (!inTauri()) return;
              try {
                await downloadsSetFolder("");
                toast("Back to the default folder");
                await paintDownloadsDir();
              } catch (error) {
                toast(String(error), "error");
              }
            },
          },
          "Use default",
        ),
      ),
    ),
  );

  // --- backup ------------------------------------------------------------

  const backupFile = h("input", {
    type: "file",
    accept: ".json,application/json",
    hidden: true,
    "aria-hidden": "true",
  }) as HTMLInputElement;

  const downloadBackup = (json: string) => {
    const blob = new Blob([json], { type: "application/json" });
    const url = URL.createObjectURL(blob);
    const link = h("a", { href: url, download: "vgallery-backup.json" }) as HTMLAnchorElement;
    document.body.append(link);
    link.click();
    link.remove();
    window.setTimeout(() => URL.revokeObjectURL(url), 1500);
  };

  const exportBackup = async () => {
    try {
      let kbps = 0;
      if (inTauri()) {
        try {
          const snap = await downloadsList();
          kbps = snap.prefs?.speedLimitKbps ?? 0;
        } catch {
          kbps = 0;
        }
      }
      downloadBackup(JSON.stringify(buildBackup(kbps), null, 2));
      toast("Backup saved as vgallery-backup.json");
    } catch (error) {
      toast(error instanceof Error ? error.message : "Could not export the backup", "error");
    }
  };

  backupFile.addEventListener("change", async () => {
    const file = backupFile.files?.[0];
    backupFile.value = "";
    if (!file) return;
    try {
      const data = JSON.parse(await file.text()) as { downloadSpeedLimitKbps?: unknown };
      const next = applyBackup(data);
      Object.assign(settings, next);
      ctx.onChange(settings);
      if (typeof data.downloadSpeedLimitKbps === "number" && Number.isFinite(data.downloadSpeedLimitKbps) && inTauri()) {
        try {
          await downloadsSetSpeedLimit(data.downloadSpeedLimitKbps);
        } catch {
          /* speed limit is optional and only exists in the desktop app */
        }
      }
      toast("Backup restored");
      container.replaceChildren();
      renderSettings(container, ctx);
    } catch (error) {
      const message =
        error instanceof SyntaxError
          ? "That file is not valid JSON."
          : error instanceof Error
            ? error.message
            : "Could not restore that backup";
      toast(message, "error");
    }
  });

  const backupSection = section(
    "Backup",
    h(
      "div",
      { class: "setting-block" },
      h(
        "div",
        { class: "setting-copy" },
        h("h3", {}, "Export and import"),
        h(
          "p",
          {},
          "Saves theme, playback, tag folders, browser data and the download speed limit as JSON.",
        ),
      ),
      h(
        "div",
        { class: "inline-actions" },
        h(
          "button",
          { class: "btn btn-ghost", type: "button", onclick: () => void exportBackup() },
          icon("download", 17),
          "Export",
        ),
        h(
          "button",
          { class: "btn btn-ghost", type: "button", onclick: () => backupFile.click() },
          icon("folder", 17),
          "Import",
        ),
      ),
      backupFile,
    ),
  );

  // --- trash -------------------------------------------------------------

  const trashSection = section(
    "Trash",
    row(
      "Deleted items",
      "Restore anything within 30 days, or remove it for good.",
      h(
        "div",
        { class: "inline-actions" },
        h(
          "button",
          { class: "btn btn-ghost", type: "button", onclick: () => ctx.onOpenTrash() },
          icon("trash", 17),
          ctx.trashCount > 0 ? `Open Trash (${ctx.trashCount})` : "Open Trash",
        ),
        ctx.trashCount > 0
          ? h(
              "button",
              {
                class: "btn btn-ghost danger-text",
                type: "button",
                onclick: async () => {
                  const ok = await askDialog({
                    title: "Empty the Trash?",
                    body: h("p", {}, `${ctx.trashCount} ${plural(ctx.trashCount, "item")} will be deleted permanently. This cannot be undone.`),
                    actions: [
                      { label: "Cancel", value: false },
                      { label: "Delete forever", value: true, danger: true, primary: true },
                    ],
                  });
                  if (ok) await ctx.onEmptyTrash();
                },
              },
              "Empty",
            )
          : null,
      ),
    ),
  );

  // --- updates -----------------------------------------------------------

  const openLink = (url: string) => {
    void openUrl(url).catch((error) => toast(String(error), "error"));
  };

  const version = ctx.info?.version ?? "1.1.0";
  const updateActions = h("div", { class: "inline-actions" });
  const updateBar = h("div", { class: "update-progress-bar" });
  const updateProgressBar = h(
    "div",
    {
      class: "update-progress",
      role: "progressbar",
      "aria-valuemin": "0",
      "aria-valuemax": "100",
      "aria-valuenow": "0",
    },
    updateBar,
  );
  // Height-only disclosure: the progress area opens and closes smoothly.
  const updateProgress = h("div", { class: "disclosure" }, updateProgressBar);
  const updateNote = h(
    "p",
    { class: "update-state", role: "status", "aria-live": "polite" },
    `Version ${version} installed. GitHub is asked only when you check.`,
  );
  const checkButton = h(
    "button",
    { class: "btn btn-ghost", type: "button" },
    icon("refresh", 17),
    "Check for updates",
  );
  updateActions.append(checkButton);

  let updateBusy = false;
  const setUpdateNote = (text: string, kind: "" | "ok" | "warn" = "") => {
    updateNote.textContent = text;
    updateNote.className = `update-state ${kind}`.trim();
  };
  const setProgress = (pct: number) => {
    const next = Math.max(0, Math.min(100, pct));
    updateBar.style.width = `${next}%`;
    updateProgressBar.setAttribute("aria-valuenow", String(Math.round(next)));
  };
  const setActionsEnabled = (enabled: boolean) => {
    updateActions.querySelectorAll("button").forEach((button) => {
      button.disabled = !enabled;
    });
  };

  async function installInApp(asset: ReleaseAsset, tag: string): Promise<void> {
    if (updateBusy) return;
    if (!inTauri()) {
      toast("Updates install inside the Windows app.", "error");
      return;
    }
    updateBusy = true;
    setActionsEnabled(false);
    updateProgress.classList.add("open");
    updateProgressBar.classList.remove("indeterminate");
    setProgress(0);
    setUpdateNote(`Downloading ${displayVersion(tag)}…`);
    let unlisten: (() => void) | null = null;
    try {
      unlisten = await listen<UpdateProgress>("vgallery:update-progress", (event) => {
        const { received, total, phase } = event.payload;
        if (phase === "installing") {
          updateProgressBar.classList.remove("indeterminate");
          setProgress(100);
          setUpdateNote("Installing… VGallery will close and reopen on its own.");
          return;
        }
        if (total > 0) {
          updateProgressBar.classList.remove("indeterminate");
          const pct = Math.min(99, Math.round((received / total) * 100));
          setProgress(pct);
          setUpdateNote(
            `Downloading ${displayVersion(tag)}… ${pct}% · ${formatBytes(received)} of ${formatBytes(total)}`,
          );
        } else {
          updateProgressBar.classList.add("indeterminate");
          setUpdateNote(`Downloading ${displayVersion(tag)}… ${formatBytes(received)}`);
        }
      });
      await installWindowsUpdate(asset.browser_download_url);
      setUpdateNote("Installing… VGallery will close and reopen on its own.");
    } catch (error) {
      updateProgress.classList.remove("open");
      const message = error instanceof Error ? error.message : String(error);
      setUpdateNote(message, "warn");
      toast(message, "error");
      updateBusy = false;
      setActionsEnabled(true);
    } finally {
      unlisten?.();
    }
  }

  checkButton.addEventListener("click", async () => {
    if (updateBusy) return;
    updateBusy = true;
    checkButton.disabled = true;
    checkButton.setAttribute("aria-busy", "true");
    checkButton.replaceChildren(icon("refresh", 17), "Checking…");
    setUpdateNote("Asking GitHub for the newest Windows release…");
    const controller = new AbortController();
    const timeout = window.setTimeout(() => controller.abort(), 12_000);
    try {
      const release = await fetchLatestWindowsRelease(controller.signal);
      if (!release?.asset) {
        setUpdateNote("No Windows release is published yet.", "warn");
        return;
      }
      if (!isNewerVersion(release.tag, version)) {
        setUpdateNote(`You're up to date — ${version} is the newest Windows build.`, "ok");
        return;
      }
      const asset = release.asset;
      setUpdateNote(
        `Version ${displayVersion(release.tag)} is ready. Update downloads it here and restarts VGallery.`,
        "ok",
      );
      updateActions.replaceChildren(
        checkButton,
        h(
          "button",
          {
            class: "btn btn-primary",
            type: "button",
            onclick: () => void installInApp(asset, release.tag),
          },
          icon("download", 17),
          "Update",
        ),
        h(
          "button",
          { class: "btn btn-ghost", type: "button", onclick: () => openLink(release.url) },
          "Release notes",
          icon("external", 15),
        ),
      );
    } catch (error) {
      if (error instanceof DOMException && error.name === "AbortError") {
        setUpdateNote("GitHub took too long to answer. Check your connection and try again.", "warn");
      } else {
        setUpdateNote("Could not reach GitHub. Check your connection and try again.", "warn");
        toast(error instanceof Error ? error.message : "Update check failed", "error");
      }
    } finally {
      window.clearTimeout(timeout);
      updateBusy = false;
      checkButton.disabled = false;
      checkButton.removeAttribute("aria-busy");
      checkButton.replaceChildren(icon("refresh", 17), "Check for updates");
    }
  });

  const updatesSection = section(
    "Updates",
    h(
      "div",
      { class: "setting-block" },
      h(
        "div",
        { class: "setting-copy" },
        h("h3", {}, "Windows updates"),
        h(
          "p",
          {},
          "A newer release downloads inside VGallery, installs itself, and restarts the app. Nothing to run by hand.",
        ),
      ),
      updateActions,
      updateProgress,
      updateNote,
    ),
  );

  // --- about -------------------------------------------------------------

  function linkRow(
    iconName: IconName,
    title: string,
    subtitle: string,
    onClick: () => void,
  ): HTMLElement {
    return h(
      "button",
      { class: "setting-link", type: "button", onclick: onClick },
      h(
        "span",
        { class: "setting-link-main" },
        icon(iconName, 19),
        h("span", { class: "setting-copy" }, h("h3", {}, title), h("p", {}, subtitle)),
      ),
      icon("chevron", 17),
    );
  }

  function aboutBullet(iconName: IconName, title: string, body: string): HTMLElement {
    return h(
      "div",
      { class: "about-bullet" },
      icon(iconName, 19),
      h("div", {}, h("h4", {}, title), h("p", {}, body)),
    );
  }

  function sheetLink(title: string, subtitle: string, onClick: () => void): HTMLElement {
    return h(
      "button",
      { class: "sheet-link", type: "button", onclick: onClick },
      h("span", { class: "sheet-link-copy" }, h("h4", {}, title), h("p", {}, subtitle)),
      icon("external", 16),
    );
  }

  function openAboutAppSheet(): void {
    openSheet("About VGallery", (close) => {
      return h(
        "div",
        { class: "sheet-body about-sheet" },
        h(
          "div",
          { class: "about-sheet-brand" },
          h("img", { class: "about-app-icon", src: "/app-icon.png", alt: "", width: "40", height: "40" }),
          h(
            "div",
            {},
            h("h3", {}, "VGallery for Windows"),
            h("p", {}, `Version ${version} · Rust + Tauri`),
          ),
        ),
        h(
          "p",
          { class: "about-text" },
          "Your camera roll, reimagined as reels. Free, offline, and yours — the same idea as the Android app, rebuilt native for the desktop.",
        ),
        aboutBullet(
          "folder",
          "Folder-wise gallery",
          "Every folder in your Pictures, Videos, Desktop and Downloads, newest first, with Photos and Videos tabs and a grid or list.",
        ),
        aboutBullet(
          "play",
          "Continuous feed",
          "Scroll every photo and video in one strip. Pinch or Ctrl + wheel zooms the whole feed from 1× to 10×, and Autoplay walks it hands-free.",
        ),
        aboutBullet(
          "captions",
          "Subtitles & audio",
          "Videos pick up .srt, .vtt and extra audio sidecars next to the file, and remember the track you chose.",
        ),
        aboutBullet(
          "trash",
          "Trash",
          "Deleting goes to a Trash first, restorable for 30 days — it lives in Settings.",
        ),
        aboutBullet(
          "windows",
          "At home on Windows",
          "Explorer › Open with, a single open window, and no account, ads, analytics or uploads.",
        ),
        h(
          "div",
          { class: "sheet-actions spread" },
          h(
            "button",
            { class: "btn btn-ghost", type: "button", onclick: () => openLink(SOURCE_URL) },
            "Source code",
            icon("external", 15),
          ),
          h("button", { class: "btn btn-primary", type: "button", onclick: close }, "Done"),
        ),
      );
    });
  }

  function openAboutDeveloperSheet(): void {
    openSheet("About Developer", (close) => {
      return h(
        "div",
        { class: "sheet-body about-sheet" },
        h(
          "div",
          { class: "about-sheet-brand" },
          icon("person", 26),
          h("div", {}, h("h3", {}, "M Junaid"), h("p", {}, "Android developer · mjunaid.me")),
        ),
        h(
          "p",
          { class: "about-text" },
          "VGallery is made by one developer who wanted a gallery that simply shows your photos and videos. No account, no ads, no feed, no uploads — just the albums already on the device, opened fast.",
        ),
        h(
          "p",
          { class: "about-text" },
          "Ideas and bug reports from real use shape what gets built next: folder-wise albums, the Trash, the continuous viewer, pinch zoom and autoplay all came from that feedback. If something feels wrong, tell me and it gets fixed in the next build.",
        ),
        h(
          "div",
          { class: "about-links" },
          sheetLink("mjunaid.me", "Website — opens in your browser", () =>
            openLink(DEVELOPER_URL),
          ),
          sheetLink("Source code", `github.com/${UPDATE_REPO} — opens on GitHub`, () =>
            openLink(SOURCE_URL),
          ),
          sheetLink("Issues & ideas", "Bug reports and feature requests", () =>
            openLink(ISSUES_URL),
          ),
        ),
        h(
          "div",
          { class: "sheet-actions spread" },
          h("button", { class: "btn btn-primary", type: "button", onclick: close }, "Done"),
        ),
      );
    });
  }

  const about = section(
    "About",
    linkRow("sparkle", "About VGallery", "Version, features and privacy", openAboutAppSheet),
    linkRow("person", "About Developer", "Who makes VGallery", openAboutDeveloperSheet),
    h(
      "div",
      { class: "setting-block" },
      h(
        "div",
        { class: "setting-copy" },
        h("h3", {}, "Local storage"),
        h("p", {}, "Nothing leaves this PC. No account, no analytics, no uploads."),
      ),
      h(
        "div",
        { class: "inline-actions" },
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: () => {
              const dir = ctx.info?.dataDir;
              if (dir) void revealInExplorer(dir).catch((error) => toast(String(error), "error"));
            },
          },
          "Open data folder",
          icon("folder", 15),
        ),
        h(
          "button",
          {
            class: "btn btn-ghost",
            type: "button",
            onclick: () => {
              const dir = ctx.info?.cacheDir;
              if (dir) void revealInExplorer(dir).catch((error) => toast(String(error), "error"));
            },
          },
          "Open cache folder",
          icon("folder", 15),
        ),
      ),
    ),
  );

  const telegramSection = section(
    "Telegram",
    h(
      "div",
      { class: "setting-block" },
      h(
        "p",
        { class: "setting-note" },
        "TeleDrive keeps your photos and videos in your own Telegram account. Add your own api_id and api_hash here (the guide below shows how), then connect from the TeleDrive tab.",
      ),
      (() => {
        const apiId = h("input", {
          class: "search-input",
          type: "text",
          placeholder: "api_id",
          spellcheck: "false",
        }) as HTMLInputElement;
        const apiHash = h("input", {
          class: "search-input",
          type: "password",
          placeholder: "api_hash",
          spellcheck: "false",
        }) as HTMLInputElement;
        const guide = telegramGuide(false) as HTMLDetailsElement;
        void telegramStatus()
          .then((status) => {
            guide.open = !status.apiHashSet;
            apiId.value = status.apiId;
            apiHash.placeholder = status.apiHashSet ? "Saved (enter to replace)" : "api_hash";
          })
          .catch(() => undefined);
        return h(
          "div",
          { class: "setting-fields" },
          h("label", { class: "field-label" }, "api_id"),
          apiId,
          h("label", { class: "field-label" }, "api_hash"),
          apiHash,
          h(
            "div",
            { class: "inline-actions" },
            h(
              "button",
              {
                class: "btn btn-primary",
                type: "button",
                onclick: () => {
                  telegramConfigSave(apiId.value, apiHash.value)
                    .then((status) => {
                      toast("Telegram key saved");
                      apiHash.value = "";
                      apiHash.placeholder = status.apiHashSet ? "Saved (enter to replace)" : "api_hash";
                    })
                    .catch((error) => toast(String(error), "error"));
                },
              },
              "Save key",
            ),
          ),
          guide,
          h(
            "div",
            { class: "inline-actions" },
            (() => {
              const label = h("span", {}, "Clear cache");
              void telegramCacheSize()
                .then((bytes) => {
                  label.textContent = `Clear cache (${formatBytes(bytes)})`;
                })
                .catch(() => undefined);
              return h(
                "button",
                {
                  class: "btn btn-ghost",
                  type: "button",
                  title: "Clear cached TeleDrive files and thumbnails",
                  onclick: () => {
                    void askDialog({
                      title: "Clear TeleDrive cache?",
                      body: h("p", {}, "Cached files and thumbnails are deleted. They download again from Telegram when opened."),
                      actions: [
                        { label: "Cancel", value: false },
                        { label: "Clear cache", value: true, danger: true, primary: true },
                      ],
                    }).then((ok) => {
                      if (!ok) return;
                      telegramCacheClear()
                        .then(() => {
                          label.textContent = "Clear cache";
                          toast("Cache cleared");
                        })
                        .catch((error) => toast(String(error), "error"));
                    });
                  },
                },
                icon("trash", 16),
                label,
              );
            })(),
            h(
              "button",
              {
                class: "btn btn-ghost",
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
                    telegramLogout()
                      .then(() => toast("Signed out of Telegram"))
                      .catch((error) => toast(String(error), "error"));
                  });
                },
              },
              "Sign out",
            ),
          ),
        );
      })(),
    ),
  );

  const body = h(
    "div",
    { class: "settings-body" },
    appearance,
    playback,
    librarySection,
    tagsSection,
    downloadsSection,
    telegramSection,
    backupSection,
    trashSection,
    updatesSection,
    about,
    h("p", { class: "settings-footer" }, "VGallery · offline-first · MIT licensed"),
  );

  container.append(h("div", { class: "settings-page" }, head, body));
}
