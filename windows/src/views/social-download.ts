import { listen } from "@tauri-apps/api/event";
import {
  browserCurrentUrl,
  browserEval,
  downloadsAdd,
  socialFromPage,
  socialInspect,
  type SocialOption,
  type SocialVideo,
} from "../lib/api";
import { h, hasOverlay, openSheet, toast } from "../lib/dom";
import { formatBytes } from "../lib/format";
import { icon } from "../lib/icons";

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

/** The qualities YouTube's own player already knows; the backend checks every value. */
const PLAYER_SCRIPT = `(() => {
  const str = (v, max) => (typeof v === "string" ? v.slice(0, max) : "");
  const num = (v) => { const n = Math.floor(Number(v)); return n > 0 && n < 1e13 ? n : 0; };
  for (const name of ["shorts-player", "movie_player"]) {
    try {
      const r = document.getElementById(name)?.getPlayerResponse?.();
      const d = r?.videoDetails;
      const list = r?.streamingData?.adaptiveFormats;
      if (!d || !Array.isArray(list) || !location.href.includes(d.videoId)) continue;
      return {
        id: str(d.videoId, 20), title: str(d.title, 300), author: str(d.author, 200), seconds: num(d.lengthSeconds),
        formats: list.slice(0, 200).map((f) => ({
          mime: str(f.mimeType, 100), width: num(f.width), height: num(f.height),
          fps: num(f.fps), bitrate: num(f.averageBitrate || f.bitrate), size: num(f.contentLength),
        })),
      };
    } catch {}
  }
  return null;
})()`;

async function readPlayer(label: string, url: string): Promise<SocialVideo | null> {
  if (!/^https:\/\/([\w-]+\.)*youtube\.com\//i.test(url)) return null;
  const page = await browserEval(label, PLAYER_SCRIPT);
  return page ? socialFromPage(url, page) : null;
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

/**
 * Reads a video page while it plays; the first time this also fetches the video tools.
 * YouTube changes videos without a load, so ask the page for its address.
 */
export function readAhead(label: string, isVisible: () => boolean): void {
  window.clearTimeout(readTimer);
  readTimer = window.setTimeout(() => {
    if (!isVisible()) return;
    void browserCurrentUrl(label)
      .then((url) => {
        if (VIDEO_PAGE.test(url)) return readVideo(url, true);
        return undefined;
      })
      .catch(() => {});
  }, 800);
}

export interface SocialDownloadPage {
  /** Used when the webview cannot tell its address. */
  url: string;
  title: string;
  /** Keeps the page on screen behind the sheet. */
  freeze: () => Promise<void>;
  onQueued: () => void;
}

/** The Download button under a social video: pick a resolution or audio only. */
export async function openSocialDownload(label: string, page: SocialDownloadPage): Promise<void> {
  if (hasOverlay()) return;
  // YouTube and Facebook change videos without a page load, so ask the page.
  const url = await browserCurrentUrl(label).catch(() => page.url);
  if (!url) return;
  let player: SocialVideo | null = null;
  const playerRead = readPlayer(label, url)
    .then((video) => (player = video))
    .catch(() => null);
  await page.freeze();
  // The player normally answers in a few milliseconds; a stuck page must not hold the window.
  await Promise.race([playerRead, new Promise((done) => window.setTimeout(done, 300))]);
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
    const show = (video: SocialVideo, loading: string) => {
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
            page.onQueued();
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
      note = loading ? h("p", { class: "social-note" }, loading) : null;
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
    const showPlayer = (video: SocialVideo) => show(video, "Checking for more qualities\u2026 you can pick now.");
    let settled = false;
    if (player) showPlayer(player);
    else {
      // Nothing to wait for: these work before the video has been read.
      show(
        { title: page.title || "video", thumbnail: "", uploader: "", duration: 0, options: QUICK_OPTIONS },
        "Getting sizes\u2026 you can pick now.",
      );
      void playerRead.then((video) => {
        if (video && !settled) showPlayer(video);
      });
    }
    readVideo(url, false)
      .then((video) => {
        settled = true;
        show(video, "");
      })
      .catch((error) => {
        settled = true;
        body.replaceChildren(h("p", { class: "social-note" }, String(error)));
      })
      .finally(off);
    return body;
  });
}
