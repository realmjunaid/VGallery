/**
 * Popup-window rules for the browser: on saved sites, links open in a small
 * popup window instead of a tab. localStorage, same shape as the Chrome
 * extension this feature replaces.
 */

export interface PopupRule {
  host: string;
  includeSubdomains: boolean;
  createdAt: number;
}

export type PopupMode = "newtab" | "all";

export interface PopupSettings {
  mode: PopupMode;
  width: number;
  height: number;
  left: number | null;
  top: number | null;
}

export const POPUP_DEFAULT_SETTINGS: PopupSettings = {
  mode: "newtab",
  width: 980,
  height: 720,
  left: null,
  top: null,
};

const SITES_KEY = "vgallery.popup.sites.v1";
const SETTINGS_KEY = "vgallery.popup.settings.v1";

export function stripWww(host: string): string {
  return String(host || "")
    .trim()
    .toLowerCase()
    .replace(/\.$/, "")
    .replace(/^www\./, "");
}

/** Accepts "example.com", "https://example.com/path" or "*.example.com". */
export function parseSiteInput(raw: string): { host: string } | { error: string } {
  let value = String(raw || "").trim();
  if (!value) return { error: "Enter a domain, like example.com." };
  value = value.replace(/^\*\./, "");
  if (!/^[a-z][a-z0-9+.-]*:\/\//i.test(value)) value = "https://" + value;

  let url: URL;
  try {
    url = new URL(value);
  } catch {
    return { error: "That doesn't look like a domain." };
  }
  if (url.protocol !== "http:" && url.protocol !== "https:") {
    return { error: "Only http and https sites can be saved." };
  }
  const host = stripWww(url.hostname);
  if (!host || host.startsWith(".") || host.endsWith(".") || host.includes("..")) {
    return { error: "That doesn't look like a domain." };
  }
  if (!/^[a-z0-9.-]+$/.test(host)) {
    return { error: "That doesn't look like a domain." };
  }
  return { host };
}

export function hostMatches(rule: PopupRule, hostname: string): boolean {
  const page = stripWww(hostname);
  const saved = stripWww(rule.host);
  if (!page || !saved) return false;
  if (page === saved) return true;
  return rule.includeSubdomains !== false && page.endsWith("." + saved);
}

/** Most specific saved rule wins, like the extension. */
export function findPopupRule(sites: PopupRule[], hostname: string): PopupRule | null {
  const matches = (sites || []).filter((rule) => hostMatches(rule, hostname));
  matches.sort((a, b) => stripWww(b.host).length - stripWww(a.host).length);
  return matches[0] || null;
}

export function normalizePopupSize(width: number, height: number): { width: number; height: number } {
  const w = Math.round(Number(width));
  const h = Math.round(Number(height));
  if (!Number.isFinite(w) || !Number.isFinite(h)) {
    return { width: POPUP_DEFAULT_SETTINGS.width, height: POPUP_DEFAULT_SETTINGS.height };
  }
  return { width: clamp(w, 240, 2400), height: clamp(h, 180, 1600) };
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value));
}

export function popupHostOf(url: string): string {
  try {
    return new URL(url).hostname;
  } catch {
    return "";
  }
}

export function loadPopupSites(): PopupRule[] {
  try {
    const raw = localStorage.getItem(SITES_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw) as PopupRule[];
    if (!Array.isArray(parsed)) return [];
    return parsed
      .filter((rule) => rule && typeof rule.host === "string" && rule.host)
      .map((rule) => ({
        host: stripWww(rule.host),
        includeSubdomains: rule.includeSubdomains !== false,
        createdAt: Number(rule.createdAt) || Date.now(),
      }));
  } catch {
    return [];
  }
}

export function savePopupSites(sites: PopupRule[]): void {
  localStorage.setItem(SITES_KEY, JSON.stringify(sites));
}

export function loadPopupSettings(): PopupSettings {
  try {
    const raw = localStorage.getItem(SETTINGS_KEY);
    const parsed = raw ? (JSON.parse(raw) as Partial<PopupSettings>) : {};
    const size = normalizePopupSize(
      parsed.width ?? POPUP_DEFAULT_SETTINGS.width,
      parsed.height ?? POPUP_DEFAULT_SETTINGS.height,
    );
    return {
      mode: parsed.mode === "all" ? "all" : "newtab",
      width: size.width,
      height: size.height,
      left: Number.isFinite(parsed.left) ? (parsed.left as number) : null,
      top: Number.isFinite(parsed.top) ? (parsed.top as number) : null,
    };
  } catch {
    return { ...POPUP_DEFAULT_SETTINGS };
  }
}

export function savePopupSettings(partial: Partial<PopupSettings>): PopupSettings {
  const next = { ...loadPopupSettings(), ...partial };
  localStorage.setItem(SETTINGS_KEY, JSON.stringify(next));
  return next;
}

export interface PopupConfig {
  enabled: boolean;
  host: string;
  mode: PopupMode;
}

/** What the injected page script should do for this URL right now. */
export function popupConfigFor(url: string): PopupConfig {
  const settings = loadPopupSettings();
  const hostname = popupHostOf(url);
  const rule = hostname ? findPopupRule(loadPopupSites(), hostname) : null;
  return {
    enabled: Boolean(rule),
    host: rule ? rule.host : stripWww(hostname),
    mode: settings.mode,
  };
}
