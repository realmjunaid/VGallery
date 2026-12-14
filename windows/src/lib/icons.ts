const NS = "http://www.w3.org/2000/svg";

export type IconName =
  | "search"
  | "settings"
  | "photos"
  | "videos"
  | "grid"
  | "list"
  | "back"
  | "play"
  | "pause"
  | "trash"
  | "restore"
  | "folder"
  | "close"
  | "info"
  | "external"
  | "check"
  | "plus"
  | "minus"
  | "refresh"
  | "share"
  | "clock"
  | "sparkle"
  | "expand"
  | "windows"
  | "heart"
  | "captions"
  | "audio"
  | "person"
  | "download"
  | "chevron"
  | "globe"
  | "telegram"
  | "bookmark"
  | "tabs"
  | "home"
  | "forward"
  | "more"
  | "lock"
  | "star"
  | "puzzle";

/**
 * Inner markup for a 24x24 icon. Static, author-controlled strings only.
 *
 * House rules for the set:
 * - 24x24 canvas, content kept inside a 3.5..20.5 optical box.
 * - Coordinates on the 0.5 grid wherever the geometry allows.
 * - Line first; fill only where it clearly helps (play, pause, dots).
 * - Large panels use rx 2.5, medium shapes rx 2, small tiles rx 1.5.
 */
const PATHS: Record<IconName, string> = {
  search:
    '<circle cx="11" cy="11" r="7"/><path d="m16.5 16.5 4 4"/>',
  settings:
    '<path d="M4 7h9"/><circle cx="15" cy="7" r="2"/><path d="M17 7h3"/><path d="M4 17h3"/><circle cx="9" cy="17" r="2"/><path d="M11 17h9"/>',
  photos:
    '<rect x="3" y="4" width="18" height="16" rx="2.5"/><circle cx="8.5" cy="9" r="1.5"/><path d="m4 19 6.6-5.5a2 2 0 0 1 2.8 0l6.6 5.5"/>',
  videos:
    '<rect x="3" y="4" width="18" height="16" rx="2.5"/><path d="M10 9.2v5.6a.6.6 0 0 0 .92.5l4.5-2.8a.6.6 0 0 0 0-1l-4.5-2.8a.6.6 0 0 0-.92.5Z" fill="currentColor" stroke="none"/>',
  grid:
    '<rect x="3.5" y="3.5" width="7" height="7" rx="1.5"/><rect x="13.5" y="3.5" width="7" height="7" rx="1.5"/><rect x="3.5" y="13.5" width="7" height="7" rx="1.5"/><rect x="13.5" y="13.5" width="7" height="7" rx="1.5"/>',
  list:
    '<path d="M4 6h2M10 6h10M4 12h2M10 12h10M4 18h2M10 18h10"/>',
  back: '<path d="M19 12H5"/><path d="m11 6-6 6 6 6"/>',
  play: '<path d="M8 5.5v13a.75.75 0 0 0 1.13.65l10.75-6.5a.75.75 0 0 0 0-1.3L9.13 4.85A.75.75 0 0 0 8 5.5Z" fill="currentColor" stroke="none"/>',
  pause:
    '<rect x="7.5" y="5" width="3" height="14" rx="1" fill="currentColor" stroke="none"/><rect x="13.5" y="5" width="3" height="14" rx="1" fill="currentColor" stroke="none"/>',
  trash:
    '<path d="M4 7h16"/><path d="M9.5 7V5.5A1.5 1.5 0 0 1 11 4h2a1.5 1.5 0 0 1 1.5 1.5V7"/><path d="m6 7 .8 12.1a2 2 0 0 0 2 1.9h6.4a2 2 0 0 0 2-1.9L18 7"/><path d="M10 11v6"/><path d="M14 11v6"/>',
  restore:
    '<path d="M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8"/><path d="M3 3v5h5"/>',
  folder:
    '<path d="M3.5 17.5V6.5A2 2 0 0 1 5.5 4.5h3.7a2 2 0 0 1 1.6.8l1 1.2h6.7a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2Z"/>',
  close: '<path d="m6 6 12 12"/><path d="m18 6-12 12"/>',
  info: '<circle cx="12" cy="12" r="8.5"/><path d="M12 11.5v5"/><circle cx="12" cy="8" r="1" fill="currentColor" stroke="none"/>',
  external:
    '<path d="M14 4.5h5.5V10"/><path d="M19.5 4.5 11 13"/><path d="M18 14v4.5a1.5 1.5 0 0 1-1.5 1.5h-11A1.5 1.5 0 0 1 4 18.5v-11A1.5 1.5 0 0 1 5.5 6H10"/>',
  check: '<path d="m5 12.5 4.5 4.5L19 7"/>',
  plus: '<path d="M12 5v14"/><path d="M5 12h14"/>',
  minus: '<path d="M5 12h14"/>',
  refresh:
    '<path d="M21 12a9 9 0 1 1-9-9c2.52 0 4.93 1 6.74 2.74L21 8"/><path d="M21 3v5h-5"/>',
  share:
    '<circle cx="6.5" cy="12" r="2.2"/><circle cx="17.5" cy="6" r="2.2"/><circle cx="17.5" cy="18" r="2.2"/><path d="m8.4 11 7.2-4"/><path d="m8.4 13 7.2 4"/>',
  clock: '<circle cx="12" cy="12" r="8.5"/><path d="M12 7.5V12l3 2"/>',
  sparkle:
    '<path d="M12 3C12.5 8 16 11.5 21 12 16 12.5 12.5 16 12 21 11.5 16 8 12.5 3 12 8 11.5 11.5 8 12 3Z"/>',
  expand:
    '<path d="M4 9V6a2 2 0 0 1 2-2h3"/><path d="M15 4h3a2 2 0 0 1 2 2v3"/><path d="M20 15v3a2 2 0 0 1-2 2h-3"/><path d="M9 20H6a2 2 0 0 1-2-2v-3"/>',
  windows:
    '<path d="M4 6.8 11 5.8v5.7H4Z"/><path d="M12.5 5.6 20 4.4v7.1h-7.5Z"/><path d="M4 13h7v5.7l-7-1Z"/><path d="M12.5 13H20v7.1l-7.5-1.2Z"/>',
  heart:
    '<path d="M12 20.5C8 17 4 13.5 4 9.5A4.5 4.5 0 0 1 12 6.5a4.5 4.5 0 0 1 8 3c0 4-4 7.5-8 11Z"/>',
  captions:
    '<rect x="3" y="4.5" width="18" height="15" rx="2.5"/><path d="M10.5 9a3 3 0 1 0 0 6"/><path d="M16.5 9a3 3 0 1 0 0 6"/>',
  audio:
    '<path d="M4 9.5h3.5L12 6v12l-4.5-3.5H4Z"/><path d="M15.5 9a4.2 4.2 0 0 1 0 6"/><path d="M18.5 6.5a8 8 0 0 1 0 11"/>',
  person:
    '<circle cx="12" cy="8" r="3.5"/><path d="M5 20.5v-1.5a6 6 0 0 1 6-6h2a6 6 0 0 1 6 6v1.5"/>',
  download:
    '<path d="M12 4v10.5"/><path d="m7.5 10 4.5 4.5 4.5-4.5"/><path d="M4.5 15v3A1.5 1.5 0 0 0 6 19.5h12a1.5 1.5 0 0 0 1.5-1.5v-3"/>',
  chevron: '<path d="m9 6 6 6-6 6"/>',
  globe:
    '<circle cx="12" cy="12" r="8.5"/><path d="M3.5 12h17"/><path d="M12 3.5a14 14 0 0 1 0 17"/><path d="M12 3.5a14 14 0 0 0 0 17"/>',
  telegram:
    '<path d="M20.5 3.5 3.5 10.5l6.5 2.5 2.5 6.5Z"/><path d="m10 13 10.5-9.5"/>',
  bookmark:
    '<path d="M6.5 20V6a2.5 2.5 0 0 1 2.5-2.5h6A2.5 2.5 0 0 1 17.5 6v14L12 16l-5.5 4Z"/>',
  tabs:
    '<rect x="3.5" y="8" width="12.5" height="12" rx="2"/><path d="M7.5 8V6a2 2 0 0 1 2-2h8.5a2 2 0 0 1 2 2v8.5a2 2 0 0 1-2 2h-2"/>',
  home:
    '<path d="M4 10.5 12 4l8 6.5"/><path d="M6.5 9.5V20h11V9.5"/><path d="M10 20v-4h4v4"/>',
  forward: '<path d="M5 12h14"/><path d="m13 6 6 6-6 6"/>',
  more: '<circle cx="5" cy="12" r="1.5" fill="currentColor" stroke="none"/><circle cx="12" cy="12" r="1.5" fill="currentColor" stroke="none"/><circle cx="19" cy="12" r="1.5" fill="currentColor" stroke="none"/>',
  lock:
    '<rect x="5" y="10.5" width="14" height="9.5" rx="2"/><path d="M8.5 10.5V7.5a3.5 3.5 0 0 1 7 0v3"/>',
  star: '<path d="M12 3.7l2.5 5.4 5.9.7-4.4 4.1 1.2 5.8-5.2-2.9-5.2 2.9 1.2-5.8-4.4-4.1 5.9-.7Z"/>',
  puzzle:
    '<path d="M9.5 4.2a2.3 2.3 0 0 1 4.6 0v1.3h2.4a1.8 1.8 0 0 1 1.8 1.8v2.4h1.3a2.3 2.3 0 0 1 0 4.6h-1.3v2.4a1.8 1.8 0 0 1-1.8 1.8h-2.4v-1.3a2.3 2.3 0 0 0-4.6 0v1.3H7.1a1.8 1.8 0 0 1-1.8-1.8v-2.4H4a2.3 2.3 0 0 1 0-4.6h1.3V7.3a1.8 1.8 0 0 1 1.8-1.8h2.4Z"/>',
};

export function icon(name: IconName, size = 20, strokeWidth = 1.6): SVGSVGElement {
  const svg = document.createElementNS(NS, "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("width", String(size));
  svg.setAttribute("height", String(size));
  svg.setAttribute("fill", "none");
  svg.setAttribute("stroke", "currentColor");
  svg.setAttribute("stroke-width", String(strokeWidth));
  svg.setAttribute("stroke-linecap", "round");
  svg.setAttribute("stroke-linejoin", "round");
  svg.setAttribute("aria-hidden", "true");
  svg.innerHTML = PATHS[name];
  return svg;
}
