import { listen, type UnlistenFn } from "@tauri-apps/api/event";
import {
  downloadsAdd,
  downloadsCancel,
  downloadsClearFinished,
  downloadsFolder,
  downloadsList,
  downloadsMarkExtracted,
  downloadsPause,
  downloadsRemove,
  downloadsRename,
  downloadsResume,
  downloadsRetry,
  downloadsSchedule,
  downloadsSetSpeedLimit,
  downloadsStart,
  downloadsVerifyChecksum,
  galleryAlbumStart,
  openExternal,
  revealInExplorer,
  type DownloadCategory,
  type DownloadItem,
  type DownloadPrefs,
} from "../lib/api";
import { askDialog, animateOut, clear, enterNow, enterOnce, h, hasOverlay, iconButton, openSheet, toast } from "../lib/dom";
import { formatBytes } from "../lib/format";
import { icon, type IconName } from "../lib/icons";

type Filter = "all" | "active" | "scheduled" | "completed" | "failed";
type TypeFilter =
  | "any"
  | "video"
  | "music"
  | "programs"
  | "archives"
  | "documents"
  | "images"
  | "other";
type GalleryPhase = "SCANNING" | "DOWNLOADING" | "DONE" | "FAILED";

interface GalleryJob {
  id: string;
  title: string;
  galleryUrl: string;
  phase: GalleryPhase;
  grabDone: number;
  grabTotal: number;
  downloadCompleted: number;
  downloadRunning: number;
  downloadQueued: number;
  downloadFailed: number;
  downloadTotal: number;
  message: string;
  error: string | null;
  local: boolean;
}

interface MenuEntry {
  label: string;
  icon?: IconName;
  danger?: boolean;
  run: () => void;
}

interface EnqueueOptions {
  mode: "file" | "gallery" | "auto";
  fileName?: string;
  folderName?: string;
  referer?: string;
}

interface EnqueueResult {
  magnets: number;
  queued: number;
  albums: number;
  error: string;
}

export interface DownloadsContext {
  onOpenBrowser?: (url: string) => void;
}

const MAGNET_TOAST = "Torrent / magnet links are not supported";

const GALLERY_URL =
  /https?:\/\/(?:(?:e-hentai|exhentai)\.org\/g\/\d+\/[0-9a-f]+|(?:www\.)?pawchive\.pw\/[a-z0-9_-]+\/user\/\d+\/post\/\d+)/i;

function isScheduled(item: DownloadItem): boolean {
  return (
    (item.scheduledAtMs ?? 0) > Date.now() &&
    (item.status === "QUEUED" || item.status === "PAUSED")
  );
}

/** Status bucket for the filter chips; PAUSED stays only under All. */
function statusGroup(item: DownloadItem): Exclude<Filter, "all"> | null {
  if (isScheduled(item)) return "scheduled";
  if (item.status === "COMPLETED") return "completed";
  if (item.status === "FAILED" || item.status === "CANCELLED") return "failed";
  if (item.status === "RUNNING" || item.status === "QUEUED") return "active";
  return null;
}

const EXT_TYPE: Record<string, TypeFilter> = {
  mp4: "video", mkv: "video", avi: "video", webm: "video", mov: "video",
  mp3: "music", m4a: "music", flac: "music", wav: "music", opus: "music",
  exe: "programs", msi: "programs", iso: "programs", dmg: "programs",
  zip: "archives", rar: "archives", "7z": "archives", tar: "archives", gz: "archives",
  pdf: "documents", doc: "documents", docx: "documents", txt: "documents", epub: "documents",
  jpg: "images", jpeg: "images", png: "images", webp: "images", gif: "images", bmp: "images",
};

function fileExtension(name: string): string {
  const clean = (name || "").split(/[\\/]/).pop() || "";
  const dot = clean.lastIndexOf(".");
  if (dot <= 0 || dot === clean.length - 1) return "";
  return clean.slice(dot + 1).toLowerCase();
}

/** Type chip bucket: extension first, category when the name has none. */
function itemType(item: DownloadItem): TypeFilter {
  const ext = fileExtension(item.fileName);
  if (ext) return EXT_TYPE[ext] ?? "other";
  switch (item.category) {
    case "VIDEO": return "video";
    case "AUDIO": return "music";
    case "ARCHIVE": return "archives";
    case "IMAGE": return "images";
    default: return "other";
  }
}

function typeLabel(type: TypeFilter): string {
  switch (type) {
    case "video": return "Video";
    case "music": return "Music";
    case "programs": return "Programs";
    case "archives": return "Archives";
    case "documents": return "Documents";
    case "images": return "Images";
    case "other": return "Other";
    default: return "Any type";
  }
}

function errorText(error: unknown): string {
  if (typeof error === "string" && error.trim()) return error;
  if (error instanceof Error && error.message.trim()) return error.message;
  return "Something went wrong";
}

function eventElement(event: Event): Element | null {
  const target = event.target;
  if (target instanceof Element) return target;
  if (target instanceof Node) return target.parentElement;
  return null;
}

type ParsedUrl =
  | { kind: "empty" }
  | { kind: "magnet" }
  | { kind: "http"; url: string }
  | { kind: "bad" };

function parseDownloadUrl(raw: string): ParsedUrl {
  const value = raw.trim();
  if (!value) return { kind: "empty" };
  if (/^magnet:/i.test(value)) return { kind: "magnet" };
  let url = value;
  if (url.startsWith("//")) url = `https:${url}`;
  else if (!/^[a-z][a-z0-9+.-]*:/i.test(url)) url = `https://${url}`;
  if (/^https?:\/\//i.test(url)) return { kind: "http", url };
  return { kind: "bad" };
}

function isGalleryAlbumUrl(url: string): boolean {
  return GALLERY_URL.test(url.trim());
}

function isArchive(item: DownloadItem): boolean {
  const name = (item.fileName || "").toLowerCase();
  const mime = (item.mimeType || "").toLowerCase();
  return (
    item.category === "ARCHIVE" ||
    name.endsWith(".zip") ||
    name.endsWith(".rar") ||
    name.endsWith(".7z") ||
    mime.includes("zip") ||
    mime.includes("rar")
  );
}

function categoryIcon(category: DownloadCategory): IconName {
  if (category === "VIDEO") return "videos";
  if (category === "IMAGE") return "photos";
  if (category === "ARCHIVE") return "folder";
  if (category === "AUDIO") return "audio";
  return "download";
}

function categoryLabel(category: DownloadCategory): string {
  if (category === "VIDEO") return "Video";
  if (category === "IMAGE") return "Image";
  if (category === "ARCHIVE") return "Archive";
  if (category === "AUDIO") return "Audio";
  return "Other";
}

function formatSpeed(bps: number): string {
  if (bps <= 0) return "";
  if (bps < 1024) return `${Math.round(bps)} B/s`;
  if (bps < 1024 * 1024) return `${(bps / 1024).toFixed(0)} KB/s`;
  return `${(bps / (1024 * 1024)).toFixed(1)} MB/s`;
}

function formatSpeedDetailed(bps: number): string {
  if (bps <= 0) return "—";
  const kb = bps / 1024;
  if (kb < 1024) return `${kb.toFixed(2)} KB/s`;
  return `${(kb / 1024).toFixed(2)} MB/s`;
}

function formatDuration(ms: number): string {
  const total = Math.max(0, Math.floor(ms / 1000));
  const hours = Math.floor(total / 3600);
  const minutes = Math.floor((total % 3600) / 60);
  const seconds = total % 60;
  if (hours > 0) return `${hours}h${minutes}m${seconds}s`;
  if (minutes > 0) return `${minutes}m${seconds}s`;
  return `${seconds}s`;
}

function formatStamp(ms: number): string {
  if (!ms) return "—";
  return new Date(ms).toLocaleString(undefined, {
    month: "short",
    day: "numeric",
    year: "numeric",
    hour: "numeric",
    minute: "2-digit",
  });
}

function formatBytesExact(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return "—";
  return `${formatBytes(bytes)} (${Math.round(bytes)} bytes)`;
}

function progressPct(item: DownloadItem): number {
  if (item.status === "COMPLETED") return 100;
  const total = item.totalBytes || 0;
  const done = item.bytesDownloaded || 0;
  if (total <= 0) return 0;
  return Math.min(100, Math.round((done / total) * 100));
}

function sizeCell(item: DownloadItem): string {
  const done = item.bytesDownloaded || 0;
  const total = item.totalBytes || 0;
  if (total > 0) return `${formatBytes(done)} / ${formatBytes(total)}`;
  if (done > 0) return `${formatBytes(done)} / -`;
  return "-";
}

function formatEta(ms: number): string {
  const total = Math.max(0, Math.floor(ms / 1000));
  const hours = Math.floor(total / 3600);
  const minutes = Math.floor((total % 3600) / 60);
  const seconds = total % 60;
  if (hours > 0) return `${hours}h ${minutes}m ${seconds}s`;
  if (minutes > 0) return `${minutes}m ${seconds}s`;
  return `${seconds}s`;
}

function etaText(item: DownloadItem): string {
  const total = item.totalBytes || 0;
  const speed = item.speedBytesPerSec || 0;
  const done = item.bytesDownloaded || 0;
  if (total <= 0 || speed <= 0) return "";
  const left = total - done;
  if (left <= 0) return "";
  return formatEta((left * 1000) / speed);
}

function speedCell(item: DownloadItem): string {
  if (item.status !== "RUNNING" || item.speedBytesPerSec <= 0) return "-";
  return formatSpeed(item.speedBytesPerSec);
}

function formatModified(ms: number): string {
  if (!ms) return "-";
  const date = new Date(ms);
  const sameYear = date.getFullYear() === new Date().getFullYear();
  return date.toLocaleString(undefined, {
    month: "short",
    day: "numeric",
    ...(sameYear ? {} : { year: "numeric" }),
    hour: "numeric",
    minute: "2-digit",
  });
}

function snippet(message: string | undefined): string {
  const text = (message || "").replace(/\s+/g, " ").trim();
  if (!text) return "";
  return text.length > 48 ? `${text.slice(0, 45)}…` : text;
}

interface StatusInfo {
  label: string;
  tone: string;
}

function statusInfo(item: DownloadItem): StatusInfo {
  if (isScheduled(item)) return { label: "Scheduled", tone: "scheduled" };
  switch (item.status) {
    case "RUNNING": return { label: "Downloading", tone: "running" };
    case "QUEUED": return { label: "Queued", tone: "queued" };
    case "PAUSED": return { label: "Paused", tone: "paused" };
    case "COMPLETED": return { label: "Completed", tone: "completed" };
    case "FAILED": return { label: "Failed", tone: "failed" };
    case "CANCELLED": return { label: "Cancelled", tone: "cancelled" };
  }
}

function activeMs(item: DownloadItem): number {
  if (typeof item.activeTimeMs === "number" && item.activeTimeMs >= 0) return item.activeTimeMs;
  return Math.max(0, item.updatedAt - item.createdAt);
}

function speedLabel(prefs: DownloadPrefs): string {
  if (!prefs.speedLimitKbps) return "Unlimited";
  return `${prefs.speedLimitKbps} KB/s`;
}

function nextSpeed(kbps: number): number {
  if (kbps === 0) return 512;
  if (kbps === 512) return 1024;
  if (kbps === 1024) return 2048;
  return 0;
}

function emptyTitle(filter: Filter, type: TypeFilter): string {
  if (type !== "any") return `No ${typeLabel(type).toLowerCase()} downloads`;
  if (filter === "active") return "Nothing active";
  if (filter === "scheduled") return "Nothing scheduled";
  if (filter === "completed") return "No completed downloads";
  if (filter === "failed") return "No failed downloads";
  return "No downloads yet";
}

function asRecord(value: unknown): Record<string, unknown> | null {
  if (value && typeof value === "object") return value as Record<string, unknown>;
  return null;
}

function num(value: unknown): number {
  if (typeof value === "number" && Number.isFinite(value)) return value;
  if (typeof value === "string" && value.trim() && Number.isFinite(Number(value))) return Number(value);
  return 0;
}

function str(value: unknown): string {
  return typeof value === "string" ? value : "";
}

function normalizeGallery(payload: unknown): GalleryJob | null {
  let raw = asRecord(payload);
  if (!raw) return null;
  if (!raw.phase && !raw.id && !raw.jobId && !raw.job_id) {
    const nested = asRecord(raw.job) ?? asRecord(raw.progress);
    if (nested) raw = nested;
  }
  const galleryUrl = str(raw.galleryUrl) || str(raw.gallery_url) || str(raw.url);
  const id = str(raw.id) || str(raw.jobId) || str(raw.job_id) || galleryUrl;
  if (!id) return null;
  const phaseRaw = (str(raw.phase) || str(raw.status)).toUpperCase();
  const phase: GalleryPhase =
    phaseRaw === "DONE" || phaseRaw === "FAILED" || phaseRaw === "DOWNLOADING" || phaseRaw === "SCANNING"
      ? phaseRaw
      : "SCANNING";
  const error = str(raw.error);
  const grabDone = num(raw.grabDone ?? raw.grab_done ?? raw.grabbed);
  const grabTotal = num(raw.grabTotal ?? raw.grab_total ?? raw.total);
  const downloadCompleted = num(
    raw.downloadCompleted ?? raw.download_completed ?? raw.completed ?? raw.done,
  );
  const downloadRunning = num(
    raw.downloadRunning ?? raw.download_running ?? raw.running ?? raw.active,
  );
  const downloadQueued = num(raw.downloadQueued ?? raw.download_queued ?? raw.queued);
  const downloadFailed = num(raw.downloadFailed ?? raw.download_failed ?? raw.failed);
  const downloadTotal = num(
    raw.downloadTotal ?? raw.download_total ?? (downloadCompleted || downloadRunning || downloadQueued || downloadFailed ? grabTotal : 0),
  );
  const message =
    str(raw.message) ||
    str(raw.statusLine) ||
    str(raw.status_line) ||
    (phase === "FAILED" ? error : "");
  return {
    id,
    title: str(raw.title) || str(raw.name) || str(raw.folder) || "Gallery album",
    galleryUrl,
    phase,
    grabDone,
    grabTotal,
    downloadCompleted,
    downloadRunning,
    downloadQueued,
    downloadFailed,
    downloadTotal,
    message,
    error: error || null,
    local: false,
  };
}

function galleryStatusLine(job: GalleryJob): string {
  if (job.phase === "SCANNING") {
    if (job.grabTotal > 0) return `Grabbing ${job.grabDone} / ${job.grabTotal} files…`;
    if (job.grabDone > 0) return `Grabbing links… (${job.grabDone})`;
    return job.message || "Scanning post…";
  }
  if (job.phase === "DOWNLOADING") {
    const total = job.downloadTotal || job.grabTotal;
    const bits = [`Downloaded ${job.downloadCompleted} / ${total}`];
    if (job.downloadRunning > 0) bits.push(`${job.downloadRunning} downloading`);
    if (job.downloadQueued > 0) bits.push(`${job.downloadQueued} queued`);
    if (job.downloadFailed > 0) bits.push(`${job.downloadFailed} failed`);
    return bits.join(" · ");
  }
  if (job.phase === "DONE") {
    const total = job.downloadTotal || job.downloadCompleted;
    return `Done — ${job.downloadCompleted} / ${total} saved`;
  }
  return job.error || job.message || "Failed";
}

function galleryFraction(job: GalleryJob): number {
  if (job.phase === "DONE") return 100;
  if (job.phase === "SCANNING") {
    if (job.grabTotal <= 0) return 0;
    return Math.min(100, Math.round((job.grabDone / job.grabTotal) * 100));
  }
  const total = job.downloadTotal || job.grabTotal;
  if (total <= 0) return 0;
  return Math.min(100, Math.round((job.downloadCompleted / total) * 100));
}

function galleryPhaseLabel(phase: GalleryPhase): string {
  if (phase === "SCANNING") return "Gallery · grabbing originals";
  if (phase === "DOWNLOADING") return "Gallery · downloading";
  if (phase === "DONE") return "Gallery · finished";
  return "Gallery · failed";
}

function checksumFrom(result: unknown): string {
  if (typeof result === "string") return result.trim();
  const rec = asRecord(result);
  if (!rec) return "";
  const value = rec.checksumSha256 ?? rec.sha256 ?? rec.checksum;
  return typeof value === "string" ? value.trim() : "";
}

export async function renderDownloads(root: HTMLElement, ctx: DownloadsContext = {}): Promise<() => void> {
  let items: DownloadItem[] = [];
  let prefs: DownloadPrefs = { speedLimitKbps: 0 };
  let filter: Filter = "all";
  let typeFilter: TypeFilter = "any";
  let folder = "";
  let pollTimer = 0;
  let disposed = false;
  let fabOpen = false;
  let headerMenu = false;
  let rowMenuId: string | null = null;
  let listScroll = 0;
  let lockingScroll = false;
  let suppressClick = false;
  let loaded = false;
  /** True for the paint right after the FAB opens, so its speed items animate once. */
  let fabFresh = false;
  /** Pause repaints for the few frames an exit animation plays. */
  let holdPaint = false;
  /** True for the paint that follows opening a menu, so it animates once. */
  let menuFresh = false;
  /** Last painted progress per row, so each repaint glides instead of jumping. */
  const lastPct = new Map<string, number>();
  const selectedIds = new Set<string>();
  const galleryJobs = new Map<string, GalleryJob>();
  const dismissed = new Set<string>();
  const extractedLocal = new Set<string>();
  const unlisteners: UnlistenFn[] = [];

  const shell = h("div", { class: "downloads-view" });
  root.append(shell);

  function rememberExtracted(list: DownloadItem[]): DownloadItem[] {
    return list.map((item) => {
      if (item.extracted) extractedLocal.add(item.id);
      else if (item.extracted === false) extractedLocal.delete(item.id);
      else if (extractedLocal.has(item.id)) return { ...item, extracted: true };
      return item;
    });
  }

  function storeItem(next: DownloadItem): void {
    let item = next;
    if (item.extracted) extractedLocal.add(item.id);
    else if (item.extracted === false) extractedLocal.delete(item.id);
    else if (extractedLocal.has(item.id)) item = { ...item, extracted: true };
    const idx = items.findIndex((entry) => entry.id === item.id);
    if (idx >= 0) items[idx] = item;
    else items.unshift(item);
  }

  function hasActiveJobs(): boolean {
    return items.some((item) => item.status === "RUNNING" || item.status === "QUEUED");
  }

  function syncPoll(): void {
    if (hasActiveJobs()) {
      if (!pollTimer) {
        pollTimer = window.setInterval(() => {
          void refresh({ silent: true });
        }, 1000);
      }
    } else if (pollTimer) {
      window.clearInterval(pollTimer);
      pollTimer = 0;
    }
  }

  async function refresh(options: { silent?: boolean } = {}): Promise<void> {
    try {
      const snap = await downloadsList();
      if (disposed) return;
      items = rememberExtracted(snap.items);
      prefs = snap.prefs;
      for (const id of selectedIds) {
        if (!items.some((item) => item.id === id)) selectedIds.delete(id);
      }
      loaded = true;
      paint();
      syncPoll();
    } catch (error) {
      loaded = true;
      if (!options.silent && !disposed) toast(errorText(error), "error");
    }
  }

  async function run(action: () => Promise<unknown>, okMessage?: string): Promise<boolean> {
    try {
      await action();
      if (okMessage) toast(okMessage);
      return true;
    } catch (error) {
      toast(errorText(error), "error");
      return false;
    }
  }

  function filtered(): DownloadItem[] {
    return items.filter((item) => {
      if (filter !== "all" && statusGroup(item) !== filter) return false;
      if (typeFilter !== "any" && itemType(item) !== typeFilter) return false;
      return true;
    });
  }

  function counts(): Record<Filter, number> {
    const out: Record<Filter, number> = {
      all: items.length,
      active: 0,
      scheduled: 0,
      completed: 0,
      failed: 0,
    };
    for (const item of items) {
      const group = statusGroup(item);
      if (group) out[group] += 1;
    }
    return out;
  }

  function visibleJobs(): GalleryJob[] {
    if (typeFilter !== "any" && typeFilter !== "images") return [];
    return [...galleryJobs.values()].filter((job) => {
      if (filter === "all") return true;
      if (filter === "active") return job.phase === "SCANNING" || job.phase === "DOWNLOADING";
      if (filter === "completed") return job.phase === "DONE";
      if (filter === "failed") return job.phase === "FAILED";
      return false;
    });
  }

  function findAnchor(id: string): HTMLElement | null {
    for (const node of shell.querySelectorAll<HTMLElement>("[data-menu-anchor]")) {
      if (node.dataset.menuAnchor === id) return node;
    }
    return null;
  }

  function paint(): void {
    if (disposed || holdPaint) return;
    const prevList = shell.querySelector(".dl-list");
    if (prevList) listScroll = prevList.scrollTop;
    if (rowMenuId && !items.some((item) => item.id === rowMenuId)) rowMenuId = null;
    clear(shell);

    if (selectedIds.size > 0) shell.append(selectionBar());

    const list = h("div", { class: "dl-list" });
    const jobs = visibleJobs();
    const rows = filtered();
    if (jobs.length === 0 && rows.length === 0) {
      if (!loaded) {
        // First fetch is still in flight: shimmer instead of an empty state.
        for (let i = 0; i < 6; i += 1) {
          list.append(h("div", { class: "dl-skeleton", style: { animationDelay: `${i * 90}ms` } }));
        }
      } else {
        list.append(
          h(
            "div",
            { class: "empty-state compact dl-empty" },
            icon("download", 40),
            h("h2", {}, emptyTitle(filter, typeFilter)),
            h(
              "p",
              {},
              typeFilter === "any"
                ? "Use + to add a link, grab a gallery, or import a text file."
                : "Nothing matches this type filter yet.",
            ),
            h(
              "div",
              { class: "dl-empty-actions" },
              h(
                "button",
                { class: "btn btn-ghost", type: "button", onclick: () => showAddSheet({ url: "", gallery: false }) },
                "Add link",
              ),
            ),
          ),
        );
      }
    } else {
      jobs.forEach((job, index) => list.append(enterOnce(galleryRow(job), `dl-gallery:${job.id}`, index)));
      if (rows.length > 0) {
        list.append(tableHead());
        rows.forEach((item, index) => list.append(enterOnce(downloadRow(item), `dl:${item.id}`, index)));
      }
    }
    if (selectedIds.size > 0) {
      shell.append(list);
    } else {
      const main = h("div", { class: "dl-main" }, filterRow(), list);
      const rail = h("aside", { class: "dl-type-rail", "aria-label": "File type" }, typeFilterRow());
      shell.append(header(), h("div", { class: "dl-body" }, rail, main));
    }
    if (selectedIds.size === 0) shell.append(fabDock());

    if (headerMenu) {
      const anchor = findAnchor("header");
      if (anchor) mountMenu(anchor, headerEntries());
    } else if (rowMenuId) {
      const item = items.find((entry) => entry.id === rowMenuId);
      const anchor = findAnchor(rowMenuId);
      if (item && anchor) mountMenu(anchor, entriesFor(item));
    }

    lockingScroll = true;
    list.scrollTop = listScroll;
    lockingScroll = false;
    list.addEventListener("scroll", onListScroll, { passive: true });
  }

  function onListScroll(event: Event): void {
    const list = event.currentTarget;
    if (!(list instanceof HTMLElement) || lockingScroll) return;
    listScroll = list.scrollTop;
    if (!headerMenu && !rowMenuId) return;
    headerMenu = false;
    rowMenuId = null;
    paint();
  }

  function header(): HTMLElement {
    const path = folder || "Download\\VGallery";
    const action = (name: IconName, label: string, onClick: () => void): HTMLButtonElement =>
      iconButton(
        name,
        label,
        (event) => {
          event.stopPropagation();
          onClick();
        },
        "dl-head-btn",
      );
    return h(
      "header",
      { class: "dl-head" },
      h("div", { class: "dl-title" }, h("h2", {}, "Downloads"), h("p", { title: path }, path)),
      h(
        "div",
        { class: "dl-head-actions" },
        action("plus", "Add link", () => showAddSheet({ url: "", gallery: false })),
        action("share", "From clipboard", () => void fromClipboard()),
        action("photos", "Gallery album", () => showAddSheet({ url: "", gallery: true })),
        action("clock", `Speed limit: ${speedLabel(prefs)}`, () => void cycleSpeed()),
        action("check", "Clear finished", () => void clearFinished()),
        h(
          "div",
          { class: "dl-more-anchor", dataset: { menuAnchor: "header" } },
          iconButton(
            "more",
            "Download options",
            (event) => {
              event.stopPropagation();
              rowMenuId = null;
              headerMenu = !headerMenu;
              menuFresh = headerMenu;
              paint();
            },
            "dl-head-menu-btn",
          ),
        ),
      ),
    );
  }

  function filterRow(): HTMLElement {
    const c = counts();
    return h(
      "div",
      { class: "dl-filters", role: "tablist", "aria-label": "Status" },
      filterBtn("all", "All", c.all),
      filterBtn("active", "Active", c.active),
      filterBtn("scheduled", "Scheduled", c.scheduled),
      filterBtn("completed", "Completed", c.completed),
      filterBtn("failed", "Failed", c.failed),
    );
  }

  function typeFilterRow(): HTMLElement {
    const types: TypeFilter[] = [
      "any",
      "video",
      "music",
      "programs",
      "archives",
      "documents",
      "images",
      "other",
    ];
    return h(
      "div",
      { class: "dl-type-filters", role: "tablist", "aria-label": "Type" },
      ...types.map((type) =>
        h(
          "button",
          {
            class: `dl-filter dl-type-filter ${typeFilter === type ? "active" : ""}`.trim(),
            type: "button",
            role: "tab",
            "aria-pressed": typeFilter === type ? "true" : "false",
            onclick: () => {
              typeFilter = type;
              rowMenuId = null;
              paint();
            },
          },
          typeLabel(type),
        ),
      ),
    );
  }

  function filterBtn(id: Filter, label: string, count: number): HTMLButtonElement {
    return h(
      "button",
      {
        class: `dl-filter ${filter === id ? "active" : ""}`.trim(),
        type: "button",
        role: "tab",
        "aria-pressed": filter === id ? "true" : "false",
        onclick: () => {
          filter = id;
          rowMenuId = null;
          paint();
        },
      },
      label,
      h("span", {}, String(count)),
    );
  }

  function selectionBar(): HTMLElement {
    const visible = filtered();
    const allOn = visible.length > 0 && visible.every((item) => selectedIds.has(item.id));
    return h(
      "div",
      { class: "dl-select-bar" },
      iconButton("close", "Cancel selection", () => {
        selectedIds.clear();
        paint();
      }),
      h("strong", {}, `${selectedIds.size} selected`),
      h(
        "button",
        { class: "btn btn-ghost", type: "button", onclick: () => selectAllVisible() },
        allOn ? "Clear all" : "Select all",
      ),
      iconButton("trash", "Delete selected", () => void confirmRemove([...selectedIds]), "danger-text"),
    );
  }

  function selectAllVisible(): void {
    const ids = filtered().map((item) => item.id);
    const allOn = ids.length > 0 && ids.every((id) => selectedIds.has(id));
    selectedIds.clear();
    if (!allOn) {
      for (const id of ids) selectedIds.add(id);
    }
    paint();
  }

  function toggleSelect(id: string): void {
    if (selectedIds.has(id)) selectedIds.delete(id);
    else selectedIds.add(id);
    paint();
  }

  function tableHead(): HTMLElement {
    const visible = filtered();
    const allOn = visible.length > 0 && visible.every((item) => selectedIds.has(item.id));
    return h(
      "div",
      { class: "dl-table-head" },
      h(
        "div",
        { class: "dl-cell dl-col-check" },
        h("input", {
          class: "dl-select dl-select-all",
          type: "checkbox",
          checked: allOn ? true : undefined,
          "aria-label": allOn ? "Clear selection" : "Select all",
          onchange: () => selectAllVisible(),
        }),
      ),
      h("span", { class: "dl-cell dl-col-name" }, "Name"),
      h("span", { class: "dl-cell dl-col-type" }, "Type"),
      h("span", { class: "dl-cell dl-col-size" }, "Size"),
      h("span", { class: "dl-cell dl-col-progress" }, "Progress"),
      h("span", { class: "dl-cell dl-col-speed" }, "Speed"),
      h("span", { class: "dl-cell dl-col-eta" }, "ETA"),
      h("span", { class: "dl-cell dl-col-status" }, "Status"),
      h("span", { class: "dl-cell dl-col-modified" }, "Modified"),
      h("span", { class: "dl-cell dl-col-actions", "aria-hidden": "true" }),
    );
  }

  /**
   * A progress fill that starts at the last painted width and eases to the new
   * one. Rows are rebuilt on every poll, so a plain width transition on a new
   * element would never run; seeding the old width makes each repaint glide.
   */
  function progressFill(key: string, pct: number, extraClass = ""): HTMLElement {
    const previous = lastPct.get(key);
    lastPct.set(key, pct);
    const fill = h("div", { class: `dl-progress-fill ${extraClass}`.trim() });
    fill.style.width = `${previous ?? pct}%`;
    if (previous !== undefined && previous !== pct) {
      requestAnimationFrame(() => {
        fill.style.width = `${pct}%`;
      });
    }
    return fill;
  }

  function downloadRow(item: DownloadItem): HTMLElement {
    const pct = progressPct(item);
    const name = item.fileName || "download";
    const category = item.category || "OTHER";
    const ext = fileExtension(item.fileName);
    const typeText = ext ? ext.toUpperCase() : categoryLabel(category).toUpperCase();
    const status = statusInfo(item);
    const error = item.errorMessage ? snippet(item.errorMessage) : "";
    const canResume =
      item.bytesDownloaded > 0 ||
      item.status === "PAUSED" ||
      item.status === "RUNNING" ||
      item.status === "COMPLETED";
    const row = h(
      "article",
      {
        class: `dl-row status-${item.status.toLowerCase()} ${selectedIds.has(item.id) ? "is-selected" : ""}`.trim(),
        title: `Resume: ${canResume ? "Yes" : "No"}`,
        dataset: { dlId: item.id },
      },
      h(
        "div",
        { class: "dl-cell dl-col-check" },
        h("input", {
          class: "dl-select",
          type: "checkbox",
          checked: selectedIds.has(item.id) ? true : undefined,
          "aria-label": `Select ${name}`,
          onclick: (event: Event) => {
            event.stopPropagation();
            toggleSelect(item.id);
          },
        }),
      ),
      h(
        "div",
        { class: "dl-cell dl-col-name" },
        h(
          "span",
          { class: `dl-file-icon cat-${category.toLowerCase()}`, title: categoryLabel(category) },
          icon(categoryIcon(category), 15),
        ),
        h("strong", { class: "dl-name", title: name }, name),
        item.extracted
          ? enterOnce(
              h("span", { class: "dl-extracted", title: "Extracted" }, "Extracted"),
              `extracted:${item.id}`,
            )
          : null,
      ),
      h("span", { class: "dl-cell dl-col-type" }, h("span", { class: "dl-type-chip" }, typeText)),
      h("span", { class: "dl-cell dl-col-size" }, sizeCell(item)),
      h(
        "div",
        { class: "dl-cell dl-col-progress" },
        h(
          "div",
          { class: "dl-progress-track" },
          progressFill(`dl:${item.id}`, pct),
        ),
        h("span", { class: "dl-progress-pct" }, `${pct}%`),
      ),
      h(
        "span",
        { class: "dl-cell dl-col-speed" },
        item.status === "RUNNING" && item.speedBytesPerSec > 0
          ? h("span", { class: "dl-speed-arrow", "aria-hidden": "true" }, "↓")
          : null,
        speedCell(item),
      ),
      h("span", { class: "dl-cell dl-col-eta" }, etaText(item) || "-"),
      h(
        "div",
        { class: "dl-cell dl-col-status" },
        h(
          "span",
          { class: "dl-status" },
          h("span", { class: `dl-status-dot tone-${status.tone}`, "aria-hidden": "true" }),
          status.label,
        ),
        error ? h("span", { class: "dl-status-error", title: item.errorMessage }, error) : null,
      ),
      h("span", { class: "dl-cell dl-col-modified" }, formatModified(item.updatedAt)),
      h(
        "div",
        { class: "dl-cell dl-col-actions" },
        transportFor(item),
        h(
          "div",
          { class: "dl-more-anchor", dataset: { menuAnchor: item.id } },
          iconButton(
            "more",
            "More",
            (event) => {
              event.stopPropagation();
              headerMenu = false;
              rowMenuId = rowMenuId === item.id ? null : item.id;
              menuFresh = rowMenuId !== null;
              paint();
            },
            "dl-more-btn",
          ),
        ),
      ),
    );
    bindRow(row, item);
    return row;
  }

  function transportFor(item: DownloadItem): HTMLButtonElement | null {
    if (item.status === "RUNNING") return transportButton("pause", "Pause", () => void pauseItem(item));
    if (item.status === "PAUSED") return transportButton("play", "Resume", () => void resumeItem(item));
    if (item.status === "QUEUED") return transportButton("play", "Start", () => void startItem(item));
    return null;
  }

  function transportButton(name: IconName, label: string, action: () => void): HTMLButtonElement {
    return h(
      "button",
      {
        class: "dl-transport",
        type: "button",
        title: label,
        "aria-label": label,
        onclick: (event: Event) => {
          event.stopPropagation();
          action();
        },
      },
      icon(name, 16),
    );
  }

  function bindRow(row: HTMLElement, item: DownloadItem): void {
    let timer = 0;
    let startX = 0;
    let startY = 0;
    const clearTimer = () => {
      if (timer) window.clearTimeout(timer);
      timer = 0;
    };
    row.addEventListener("pointerdown", (event) => {
      if (event.button !== 0) return;
      const target = eventElement(event);
      if (target?.closest("button, input, a, .dl-menu")) return;
      startX = event.clientX;
      startY = event.clientY;
      clearTimer();
      timer = window.setTimeout(() => {
        timer = 0;
        suppressClick = true;
        selectedIds.add(item.id);
        paint();
        window.setTimeout(() => {
          suppressClick = false;
        }, 400);
      }, 480);
    });
    row.addEventListener("pointermove", (event) => {
      if (!timer) return;
      if (Math.hypot(event.clientX - startX, event.clientY - startY) > 10) clearTimer();
    });
    row.addEventListener("pointerup", clearTimer);
    row.addEventListener("pointercancel", clearTimer);
    row.addEventListener("click", (event) => {
      if (suppressClick) {
        suppressClick = false;
        event.preventDefault();
        event.stopPropagation();
        return;
      }
      const target = eventElement(event);
      if (target?.closest("button, input, a, .dl-menu")) return;
      if (selectedIds.size > 0) {
        toggleSelect(item.id);
        return;
      }
      void activate(item);
    });
  }

  function galleryRow(job: GalleryJob): HTMLElement {
    const pct = galleryFraction(job);
    const failed = job.phase === "FAILED";
    const canDismiss = job.phase === "DONE" || job.phase === "FAILED" || job.local;
    return h(
      "article",
      { class: `dl-row dl-gallery phase-${job.phase.toLowerCase()}`, dataset: { dlId: `gallery:${job.id}` } },
      h("div", { class: "dl-gallery-icon", title: "Gallery" }, icon("photos", 18)),
      h(
        "div",
        { class: "dl-gallery-main" },
        h(
          "div",
          { class: "dl-gallery-top" },
          h("strong", { class: "dl-name", title: job.title }, job.title),
          h("span", { class: "dl-gallery-phase" }, galleryPhaseLabel(job.phase)),
        ),
        h(
          "div",
          { class: "dl-progress-track" },
          progressFill(`dl-gallery:${job.id}`, pct, failed ? "is-error" : ""),
        ),
        h(
          "p",
          { class: `dl-gallery-status ${failed ? "is-error" : ""}`.trim() },
          galleryStatusLine(job),
        ),
      ),
      canDismiss
        ? iconButton("close", "Dismiss", (event) => {
            event.stopPropagation();
            dismissGallery(job.id);
          })
        : null,
    );
  }

  function fabDock(): HTMLElement {
    const fresh = fabFresh;
    fabFresh = false;
    const button = h(
      "button",
      {
        class: `dl-fab ${fabOpen ? "is-open" : ""}`.trim(),
        type: "button",
        title: fabOpen ? "Close" : "Add download",
        "aria-label": fabOpen ? "Close" : "Add download",
        "aria-expanded": fabOpen ? "true" : "false",
        onclick: (event: Event) => {
          event.stopPropagation();
          fabOpen = !fabOpen;
          fabFresh = fabOpen;
          headerMenu = false;
          rowMenuId = null;
          paint();
        },
      },
      icon("plus", 18),
    );
    const dock = h("div", { class: "dl-fab-dock" }, button);
    if (fabOpen) {
      const galleryItem = speedItem("Gallery album", "photos", "#AB47BC", () => showAddSheet({ url: "", gallery: true }));
      const linkItem = speedItem("Add link", "download", "#42A5F5", () => showAddSheet({ url: "", gallery: false }));
      dock.prepend(
        fresh ? enterNow(galleryItem, 0) : galleryItem,
        fresh ? enterNow(linkItem, 1) : linkItem,
      );
    }
    return dock;
  }

  function speedItem(label: string, name: IconName, color: string, action: () => void): HTMLButtonElement {
    return h(
      "button",
      {
        class: "dl-speed-item",
        type: "button",
        onclick: (event: Event) => {
          event.stopPropagation();
          fabOpen = false;
          paint();
          action();
        },
      },
      h("span", { class: "dl-speed-label" }, label),
      h("span", { class: "dl-speed-icon", style: { background: color } }, icon(name, 18)),
    );
  }

  function mountMenu(anchor: HTMLElement, entries: MenuEntry[]): void {
    const menu = h(
      "div",
      { class: "dl-menu", role: "menu" },
      ...entries.map((entry) =>
        h(
          "button",
          {
            type: "button",
            role: "menuitem",
            class: entry.danger ? "danger-text" : "",
            onclick: (event: Event) => {
              event.stopPropagation();
              headerMenu = false;
              rowMenuId = null;
              paint();
              entry.run();
            },
          },
          entry.icon ? icon(entry.icon, 16) : null,
          entry.label,
        ),
      ),
    );
    shell.append(menu);
    const anchorRect = anchor.getBoundingClientRect();
    const menuRect = menu.getBoundingClientRect();
    const margin = 8;
    let top = anchorRect.bottom + 6;
    if (top + menuRect.height > window.innerHeight - margin) {
      top = Math.max(margin, anchorRect.top - menuRect.height - 6);
    }
    let left = anchorRect.right - menuRect.width;
    left = Math.max(margin, Math.min(left, window.innerWidth - menuRect.width - margin));
    menu.style.top = `${top}px`;
    menu.style.left = `${left}px`;
    if (menuFresh) {
      menuFresh = false;
      menu.classList.add("menu-in");
    }
  }

  function headerEntries(): MenuEntry[] {
    return [
      { label: `Speed: ${speedLabel(prefs)}`, icon: "clock", run: () => void cycleSpeed() },
      { label: "Clear finished", icon: "check", run: () => void clearFinished() },
    ];
  }

  function entriesFor(item: DownloadItem): MenuEntry[] {
    const terminal = item.status === "COMPLETED" || item.status === "FAILED" || item.status === "CANCELLED";
    if (!terminal) {
      const entries: MenuEntry[] = [
        { label: "Cancel", icon: "close", run: () => void cancelItem(item) },
      ];
      if (item.status === "QUEUED" || item.status === "PAUSED") {
        if ((item.scheduledAtMs ?? 0) > Date.now()) {
          entries.push({ label: "Clear schedule", icon: "clock", run: () => void scheduleItem(item, 0) });
        }
        entries.push({ label: "Schedule in 1 hour", icon: "clock", run: () => void scheduleItem(item, 1) });
      }
      entries.push(
        { label: "Properties", icon: "info", run: () => showProperties(item) },
        { label: "Copy link", icon: "globe", run: () => void copyLink(item) },
        { label: "Rename", run: () => void renameItem(item) },
        { label: "Remove", icon: "trash", danger: true, run: () => void confirmRemove([item.id]) },
      );
      return entries;
    }
    const entries: MenuEntry[] = [
      { label: "Open", icon: "external", run: () => void openItem(item) },
      { label: "Reveal folder", icon: "folder", run: () => void revealItem(item) },
      { label: "Share", icon: "share", run: () => void shareItem(item) },
      { label: "Redownload", icon: "refresh", run: () => void retryItem(item) },
      { label: "Remove", icon: "trash", danger: true, run: () => void confirmRemove([item.id]) },
      { label: "Copy link", icon: "globe", run: () => void copyLink(item) },
      { label: "Rename", run: () => void renameItem(item) },
      { label: "Properties", icon: "info", run: () => showProperties(item) },
    ];
    if (isArchive(item)) {
      entries.push({
        label: item.extracted ? "Extracted" : "Mark extracted",
        icon: "check",
        run: () => void markExtracted(item),
      });
    }
    return entries;
  }

  async function activate(item: DownloadItem): Promise<void> {
    if (item.status === "COMPLETED") {
      await openItem(item);
      return;
    }
    if (item.status === "PAUSED") {
      await resumeItem(item);
      return;
    }
    if (item.status === "QUEUED") {
      await startItem(item);
      return;
    }
    if (item.status === "FAILED" || item.status === "CANCELLED") await retryItem(item);
  }

  async function pauseItem(item: DownloadItem): Promise<void> {
    if (await run(() => downloadsPause(item.id))) await refresh();
  }

  async function resumeItem(item: DownloadItem): Promise<void> {
    if (await run(() => downloadsResume(item.id))) await refresh();
  }

  async function startItem(item: DownloadItem): Promise<void> {
    if (await run(() => downloadsStart(item.id))) await refresh();
  }

  async function cancelItem(item: DownloadItem): Promise<void> {
    if (await run(() => downloadsCancel(item.id))) await refresh();
  }

  async function retryItem(item: DownloadItem): Promise<void> {
    if (await run(() => downloadsRetry(item.id), "Download queued")) await refresh();
  }

  async function scheduleItem(item: DownloadItem, hours: number): Promise<void> {
    const atMs = hours <= 0 ? 0 : Date.now() + hours * 3_600_000;
    const ok = await run(
      () => downloadsSchedule(item.id, atMs),
      hours <= 0 ? "Schedule cleared" : "Scheduled for 1 hour from now",
    );
    if (!ok) return;
    const idx = items.findIndex((entry) => entry.id === item.id);
    if (idx >= 0) items[idx] = { ...items[idx], scheduledAtMs: atMs };
    paint();
    await refresh();
  }

  async function cycleSpeed(): Promise<void> {
    try {
      prefs = await downloadsSetSpeedLimit(nextSpeed(prefs.speedLimitKbps));
      toast(`Speed limit: ${speedLabel(prefs)}`);
      paint();
    } catch (error) {
      toast(errorText(error), "error");
    }
  }

  async function clearFinished(): Promise<void> {
    try {
      const removed = await downloadsClearFinished();
      toast(removed ? `Cleared ${removed}` : "Nothing finished to clear");
      // Query after the backend call: a poll may have replaced the rows since.
      const rows = [...shell.querySelectorAll<HTMLElement>(
        ".dl-row.status-completed[data-dl-id], .dl-row.status-failed[data-dl-id], .dl-row.status-cancelled[data-dl-id]",
      )];
      if (removed && rows.length > 0) {
        holdPaint = true;
        await Promise.all(rows.map((row) => animateOut(row)));
        holdPaint = false;
      }
      await refresh();
    } catch (error) {
      toast(errorText(error), "error");
    }
  }

  async function openItem(item: DownloadItem): Promise<void> {
    if (!item.localPath) {
      toast("File not available yet", "error");
      return;
    }
    try {
      await openExternal(item.localPath);
    } catch (error) {
      toast(errorText(error), "error");
      return;
    }
    if (!isArchive(item) || item.extracted) return;
    const yes = await askDialog({
      title: "Extracted?",
      body: h("p", {}, "Opened the archive. Mark it extracted after you unpack it."),
      actions: [
        { label: "Later", value: false },
        { label: "Mark extracted", value: true, primary: true },
      ],
    });
    if (yes) await markExtracted(item);
  }

  async function revealItem(item: DownloadItem): Promise<void> {
    const target = item.localPath || folder;
    if (!target) {
      toast("Folder not available yet", "error");
      return;
    }
    try {
      await revealInExplorer(target);
    } catch (error) {
      toast(errorText(error), "error");
    }
  }

  async function shareItem(item: DownloadItem): Promise<void> {
    if (!item.localPath) {
      toast("File not available yet", "error");
      return;
    }
    try {
      await navigator.clipboard.writeText(item.localPath);
      toast("Path copied");
    } catch {
      toast("Could not copy the path", "error");
    }
  }

  async function copyLink(item: DownloadItem): Promise<void> {
    try {
      await navigator.clipboard.writeText(item.url);
      toast("Link copied");
    } catch {
      toast("Could not copy the link", "error");
    }
  }

  async function renameItem(item: DownloadItem): Promise<void> {
    const input = h("input", {
      class: "dl-text",
      type: "text",
      value: item.fileName,
    }) as HTMLInputElement;
    input.spellcheck = false;
    input.addEventListener("keydown", (event) => {
      if (event.key !== "Enter") return;
      event.preventDefault();
      input.closest(".dialog")?.querySelector<HTMLButtonElement>(".btn-primary")?.click();
    });
    window.setTimeout(() => input.focus(), 40);
    const ok = await askDialog({
      title: "Rename",
      body: h("div", {}, h("label", { class: "field-label" }, "File name"), input),
      actions: [
        { label: "Cancel", value: false },
        { label: "Save", value: true, primary: true },
      ],
    });
    if (!ok) return;
    const name = input.value.trim();
    if (!name || name === item.fileName) return;
    if (await run(() => downloadsRename(item.id, name))) await refresh();
  }

  async function markExtracted(item: DownloadItem): Promise<void> {
    const ok = await run(() => downloadsMarkExtracted(item.id, true), "Marked extracted");
    if (!ok) return;
    extractedLocal.add(item.id);
    await refresh();
    const current = items.find((entry) => entry.id === item.id);
    if (current && !current.extracted) {
      current.extracted = true;
      paint();
    }
  }

  async function confirmRemove(ids: string[]): Promise<void> {
    if (ids.length === 0) return;
    const box = h("input", { type: "checkbox" }) as HTMLInputElement;
    const ok = await askDialog({
      title: ids.length > 1 ? `Remove ${ids.length} downloads?` : "Remove download?",
      body: h(
        "div",
        {},
        h("p", {}, "Remove from the list. Optionally delete the file from storage."),
        h("label", { class: "dl-check-line" }, box, "Also delete file from storage"),
      ),
      actions: [
        { label: "Cancel", value: false },
        { label: "Remove", value: true, danger: true, primary: true },
      ],
    });
    if (!ok) return;
    try {
      const removed = await downloadsRemove(ids, box.checked);
      for (const id of ids) selectedIds.delete(id);
      toast(removed ? `Removed ${removed}` : "Nothing removed");
      const rows = ids
        .map((id) => shell.querySelector<HTMLElement>(`[data-dl-id="${CSS.escape(id)}"]`))
        .filter((row): row is HTMLElement => row !== null);
      if (rows.length > 0) {
        holdPaint = true;
        await Promise.all(rows.map((row) => animateOut(row)));
        holdPaint = false;
      }
      await refresh();
    } catch (error) {
      toast(errorText(error), "error");
    }
  }

  function showProperties(item: DownloadItem): void {
    const referer = (item.referer || "").trim();
    const link = (item.url || "").trim();
    const path = item.localPath || (item.subfolder ? `Download\\VGallery\\${item.subfolder}` : folder || "Download\\VGallery");
    const spent = activeMs(item);
    const average = spent > 0 && item.bytesDownloaded > 0 ? (item.bytesDownloaded * 1000) / spent : 0;
    const hashNode = h("span", { class: "dl-sha-value" }, item.checksumSha256 || "—");
    const verifyBtn = h(
      "button",
      {
        class: "btn btn-ghost dl-verify",
        type: "button",
        onclick: () => {
          verifyBtn.disabled = true;
          void (async () => {
            try {
              const result = await downloadsVerifyChecksum(item.id);
              const hash = checksumFrom(result);
              if (!hash) throw new Error("No checksum returned");
              hashNode.textContent = hash;
              const idx = items.findIndex((entry) => entry.id === item.id);
              if (idx >= 0) items[idx] = { ...items[idx], checksumSha256: hash };
              toast("SHA-256 verified");
            } catch (error) {
              toast(errorText(error), "error");
            } finally {
              verifyBtn.disabled = false;
            }
          })();
        },
      },
      "Verify",
    );

    const close = openSheet("Properties", () =>
      h(
        "div",
        { class: "sheet-body" },
        h(
          "div",
          { class: "detail-list dl-props" },
          propRow("Name", item.fileName),
          propRow("Download page", referer || "—", referer ? () => openInBrowser(referer, close) : undefined),
          propRow("Download link", link || "—", link ? () => openInBrowser(link, close) : undefined),
          propRow("Path", path, undefined, true),
          propRow("Resume", "Yes"),
          propRow("Size", formatBytesExact(item.totalBytes)),
          propRow("Finished bytes", formatBytesExact(item.bytesDownloaded)),
          propRow("Avg speed", formatSpeedDetailed(average)),
          propRow("Date added", formatStamp(item.createdAt)),
          propRow("Active time", formatDuration(spent)),
          item.status === "COMPLETED"
            ? propRow("Date completed", formatStamp(item.completedAt || item.updatedAt))
            : null,
          (item.errorMessage || "").trim() ? propRow("Error", item.errorMessage) : null,
        ),
        h("p", { class: "field-label" }, "Additional information"),
        h(
          "div",
          { class: "detail-list dl-props" },
          propRow("Category", categoryLabel(item.category)),
          propRow("MIME", (item.mimeType || "").trim() || "—"),
          h(
            "div",
            { class: "detail-row" },
            h("span", { class: "detail-label" }, "SHA-256"),
            h("span", { class: "detail-value dl-sha" }, hashNode, verifyBtn),
          ),
        ),
        h(
          "div",
          { class: "sheet-actions spread" },
          h(
            "button",
            {
              class: "btn btn-ghost",
              type: "button",
              onclick: () => {
                close();
                void shareItem(item);
              },
            },
            "Share",
          ),
          h(
            "button",
            {
              class: "btn btn-primary",
              type: "button",
              onclick: () => {
                close();
                void openItem(item);
              },
            },
            "Open",
          ),
        ),
      ),
    );
  }

  function propRow(label: string, value: string, action?: () => void, mono = false): HTMLElement {
    const body = action
      ? h("button", { class: "dl-prop-link", type: "button", onclick: action }, value)
      : value;
    return h(
      "div",
      { class: "detail-row" },
      h("span", { class: "detail-label" }, label),
      h("span", { class: `detail-value ${mono ? "path" : ""}`.trim() }, body),
    );
  }

  function openInBrowser(url: string, closeSheet?: () => void): void {
    closeSheet?.();
    if (ctx.onOpenBrowser) {
      ctx.onOpenBrowser(url);
      return;
    }
    void navigator.clipboard.writeText(url).then(
      () => toast("Link copied"),
      () => toast("Could not open that link", "error"),
    );
  }

  function showAddSheet(initial: { url: string; gallery: boolean }): void {
    const urlInput = h("textarea", {
      class: "input-area",
      rows: "4",
      placeholder: "https://… (one URL per line)",
    }) as HTMLTextAreaElement;
    urlInput.value = initial.url;
    urlInput.spellcheck = false;
    const refererInput = h("input", {
      class: "search-input",
      type: "text",
      placeholder: "leave empty if not sure",
    }) as HTMLInputElement;
    refererInput.spellcheck = false;
    const nameInput = h("input", {
      class: "search-input",
      type: "text",
      placeholder: "File name (optional)",
    }) as HTMLInputElement;
    const nameLabel = h("label", { class: "field-label" }, "Save as");
    const galleryBox = h("input", { type: "checkbox" }) as HTMLInputElement;
    galleryBox.checked = initial.gallery;
    const hint = h("p", { class: "dl-path-hint" }, "");
    const note = h("p", { class: "sheet-note" }, "");
    const submitLabel = h("span", {}, "Add");
    let busy = false;

    const pathHint = () => {
      if (!galleryBox.checked) return "Path: Download\\VGallery";
      const name = nameInput.value.trim();
      return name ? `Path: Download\\VGallery\\${name}\\` : "Path: Download\\VGallery\\<gallery title>\\";
    };
    const syncMode = () => {
      const gallery = galleryBox.checked;
      nameLabel.textContent = gallery ? "Folder name" : "Save as";
      nameInput.placeholder = gallery ? "Uses the gallery title if empty" : "File name (optional)";
      submitLabel.textContent = gallery ? "Grab all" : "Add";
      note.textContent = gallery
        ? "Photos, GIFs, and videos. Each file starts as soon as it is grabbed."
        : "Supports direct HTTP(S) download links.";
      hint.textContent = pathHint();
    };
    syncMode();
    urlInput.addEventListener("input", () => {
      const hit = urlInput.value.split(/\r?\n/).some((line) => {
        const parsed = parseDownloadUrl(line);
        return parsed.kind === "http" && isGalleryAlbumUrl(parsed.url);
      });
      if (hit) galleryBox.checked = true;
      syncMode();
    });
    nameInput.addEventListener("input", syncMode);
    galleryBox.addEventListener("change", syncMode);

    const close = openSheet(initial.gallery ? "Download gallery album" : "Add download", () =>
      h(
        "div",
        { class: "sheet-body" },
        h("label", { class: "field-label" }, "Link"),
        urlInput,
        h("label", { class: "field-label" }, "Referer"),
        refererInput,
        nameLabel,
        nameInput,
        hint,
        h("label", { class: "dl-check-line" }, galleryBox, "Grab all images (gallery mode)"),
        note,
        h(
          "div",
          { class: "sheet-actions spread" },
          h("button", { class: "btn btn-ghost", type: "button", onclick: () => close() }, "Cancel"),
          h(
            "button",
            {
              class: "btn btn-primary",
              type: "button",
              onclick: () => {
                if (busy) return;
                busy = true;
                void submit().finally(() => {
                  busy = false;
                });
              },
            },
            icon("download", 16),
            submitLabel,
          ),
        ),
      ),
    );

    async function submit(): Promise<void> {
      const refererRaw = refererInput.value.trim();
      let referer = "";
      if (refererRaw) {
        const parsed = parseDownloadUrl(refererRaw);
        if (parsed.kind === "magnet") {
          toast(MAGNET_TOAST, "error");
          return;
        }
        if (parsed.kind !== "http") {
          toast("Referer must be an http(s) link", "error");
          return;
        }
        referer = parsed.url;
      }
      const lines = urlInput.value
        .split(/\r?\n/)
        .map((line) => line.trim())
        .filter(Boolean);
      if (lines.length === 0) {
        toast("Paste a link first", "error");
        return;
      }
      const gallery = galleryBox.checked;
      const name = nameInput.value.trim();
      const result = await enqueueLines(lines, {
        mode: gallery ? "gallery" : "file",
        fileName: gallery ? undefined : name,
        folderName: gallery ? name : undefined,
        referer,
      });
      reportEnqueue(result);
      if (result.queued || result.albums) await refresh();
      if (gallery && result.albums > 0 && !result.error) {
        urlInput.value = "";
        nameInput.value = "";
        syncMode();
        urlInput.focus();
        return;
      }
      if ((result.queued || result.albums) && !result.error) close();
    }
  }

  function reportEnqueue(result: EnqueueResult): void {
    if (result.magnets) toast(MAGNET_TOAST, "error");
    if (result.error) toast(result.error, "error");
    if (result.queued || result.albums) {
      const parts: string[] = [];
      if (result.queued) parts.push(result.queued === 1 ? "Download queued" : `${result.queued} downloads queued`);
      if (result.albums) parts.push(result.albums === 1 ? "Album queued" : `${result.albums} albums queued`);
      toast(parts.join(" · "));
      return;
    }
    if (!result.magnets && !result.error) toast("No download links found", "error");
  }

  async function enqueueLines(lines: string[], options: EnqueueOptions): Promise<EnqueueResult> {
    let magnets = 0;
    let queued = 0;
    let albums = 0;
    let error = "";
    let namedFile = false;
    let namedFolder = false;
    for (const line of lines) {
      const parsed = parseDownloadUrl(line);
      if (parsed.kind === "magnet") {
        magnets += 1;
        continue;
      }
      if (parsed.kind !== "http") continue;
      const asGallery = options.mode === "gallery" || (options.mode === "auto" && isGalleryAlbumUrl(parsed.url));
      try {
        if (asGallery) {
          const folderName = options.mode === "gallery" && !namedFolder ? options.folderName || "" : "";
          if (options.mode === "gallery") namedFolder = true;
          const jobId = await galleryAlbumStart(parsed.url, options.referer || "", folderName);
          albums += 1;
          rememberGallery(parsed.url, folderName, typeof jobId === "string" ? jobId : undefined);
        } else {
          await downloadsAdd({
            url: parsed.url,
            fileName: !namedFile ? options.fileName || undefined : undefined,
            referer: options.referer || undefined,
          });
          namedFile = true;
          queued += 1;
        }
      } catch (err) {
        if (!error) error = errorText(err);
      }
    }
    return { magnets, queued, albums, error };
  }

  function rememberGallery(url: string, title: string, jobId?: string): void {
    const id = jobId && jobId.trim() ? jobId.trim() : `local-${crypto.randomUUID()}`;
    galleryJobs.set(id, {
      id,
      title: title || "Gallery album",
      galleryUrl: url,
      phase: "SCANNING",
      grabDone: 0,
      grabTotal: 0,
      downloadCompleted: 0,
      downloadRunning: 0,
      downloadQueued: 0,
      downloadFailed: 0,
      downloadTotal: 0,
      message: "Scanning post…",
      error: null,
      local: !jobId,
    });
    paint();
  }

  function upsertGallery(job: GalleryJob): void {
    if (dismissed.has(job.id)) return;
    if (job.galleryUrl) {
      for (const [id, existing] of galleryJobs) {
        if (existing.local && existing.galleryUrl === job.galleryUrl) galleryJobs.delete(id);
      }
    }
    galleryJobs.set(job.id, job);
    paint();
  }

  function dismissGallery(id: string): void {
    dismissed.add(id);
    galleryJobs.delete(id);
    const row = shell.querySelector<HTMLElement>(`[data-dl-id="gallery:${CSS.escape(id)}"]`);
    if (!row) {
      paint();
      return;
    }
    // Keep the row's exit on screen before the list is rebuilt.
    holdPaint = true;
    void animateOut(row).then(() => {
      holdPaint = false;
      paint();
    });
  }

  async function fromClipboard(): Promise<void> {
    let text = "";
    try {
      text = (await navigator.clipboard.readText()).trim();
    } catch {
      toast("Clipboard unavailable", "error");
      return;
    }
    if (!text) {
      toast("Clipboard is empty", "error");
      return;
    }
    if (/^magnet:/i.test(text)) toast(MAGNET_TOAST, "error");
    const gallery = text.split(/\r?\n/).some((line) => {
      const parsed = parseDownloadUrl(line);
      return parsed.kind === "http" && isGalleryAlbumUrl(parsed.url);
    });
    showAddSheet({ url: text, gallery });
  }

  function onDocPointer(event: PointerEvent): void {
    if (disposed) return;
    const target = eventElement(event);
    if (!target) return;
    const inMenu = Boolean(target.closest(".dl-menu, .dl-more-btn, .dl-head-menu-btn"));
    const inFab = Boolean(target.closest(".dl-fab-dock"));
    let changed = false;
    if (fabOpen && !inFab) {
      fabOpen = false;
      changed = true;
    }
    if ((headerMenu || rowMenuId) && !inMenu && !inFab) {
      headerMenu = false;
      rowMenuId = null;
      changed = true;
    }
    if (changed) paint();
  }

  function onKey(event: KeyboardEvent): void {
    if (disposed || event.key !== "Escape" || hasOverlay()) return;
    if (!fabOpen && !headerMenu && !rowMenuId && selectedIds.size === 0) return;
    event.preventDefault();
    fabOpen = false;
    headerMenu = false;
    rowMenuId = null;
    selectedIds.clear();
    paint();
  }

  const cleanup = () => {
    disposed = true;
    document.removeEventListener("pointerdown", onDocPointer);
    document.removeEventListener("keydown", onKey);
    if (pollTimer) window.clearInterval(pollTimer);
    for (const off of unlisteners) off();
    unlisteners.length = 0;
  };

  document.addEventListener("pointerdown", onDocPointer);
  document.addEventListener("keydown", onKey);
  paint();

  folder = await downloadsFolder().catch(() => "");
  if (!disposed) paint();
  await refresh();

  const track = (pending: Promise<UnlistenFn>) => {
    void pending.then((off) => {
      if (disposed) off();
      else unlisteners.push(off);
    }).catch(() => undefined);
  };
  if (!disposed) {
    track(
      listen<DownloadItem>("vgallery:download-update", (event) => {
        if (disposed || !event.payload) return;
        storeItem(event.payload);
        paint();
        syncPoll();
      }),
    );
    track(
      listen("vgallery:gallery-progress", (event) => {
        if (disposed) return;
        const job = normalizeGallery(event.payload);
        if (job) upsertGallery(job);
      }),
    );
  }

  return cleanup;
}
