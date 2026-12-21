import { listen } from "@tauri-apps/api/event";
import type { TgProgress } from "./api";
import { h } from "./dom";

/**
 * A small floating pill over the app that shows TeleDrive upload/download progress on any tab.
 * It fades in on the first progress event and out a moment after the last one.
 */
const IDLE_HIDE_MS = 1800;

let pill: HTMLElement | null = null;
let label: HTMLElement;
let count: HTMLElement;
let fill: HTMLElement;
let hideTimer: number | undefined;
let started = false;

function ensure(): HTMLElement {
  if (pill) return pill;
  label = h("span", { class: "sync-pill-label" });
  count = h("span", { class: "sync-pill-count" });
  fill = h("div", {});
  pill = h(
    "div",
    { class: "sync-pill", role: "status", "aria-live": "polite" },
    h("div", { class: "sync-pill-row" }, label, count),
    h("div", { class: "sync-pill-bar" }, fill),
  );
  document.body.append(pill);
  return pill;
}

export function showSyncProgress(p: TgProgress): void {
  const el = ensure();
  const word = p.phase === "upload" ? "Uploading" : "Downloading";
  label.textContent = `${word} ${p.name.split(/[\\/]/).filter(Boolean).pop() ?? p.name}`;
  count.textContent = p.total > 0 ? `${Math.min(p.done, p.total)}/${p.total}` : "";
  fill.style.width = p.total > 0 ? `${Math.min(100, (p.done / p.total) * 100)}%` : "12%";
  el.classList.toggle("indeterminate", p.total <= 0);
  el.classList.add("show");
  window.clearTimeout(hideTimer);
  hideTimer = window.setTimeout(hideSyncProgress, IDLE_HIDE_MS);
}

export function hideSyncProgress(): void {
  window.clearTimeout(hideTimer);
  pill?.classList.remove("show");
}

/** Listens once for the backend's progress events; call at app start. */
export function initSyncOverlay(): void {
  if (started) return;
  started = true;
  void listen<TgProgress>("vgallery:tg-progress", (event) => showSyncProgress(event.payload)).catch(
    () => undefined,
  );
}
