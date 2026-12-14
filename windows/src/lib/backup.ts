import { exportBrowserData, importBrowserData } from "./browser-store";
import { DEFAULT_SETTINGS, loadSettings, saveSettings, type Settings } from "./settings";
import { exportTagsJson, importTagsJson } from "./tags";

/** Android AppBackup v1-shaped JSON for theme, library prefs, tags, browser. */
export interface AppBackupV1 {
  version: 1;
  themeMode: Settings["theme"];
  accentChoice: Settings["accent"];
  amoledBlack: boolean;
  groupSimilarFolders: boolean;
  autoAdvanceDelaySeconds: number;
  tagFoldersJson: string;
  browserBookmarksJson: string;
  browserHomeShortcutsJson: string;
  browserHistoryJson: string;
  downloadSpeedLimitKbps?: number;
}

export function buildBackup(downloadSpeedLimitKbps = 0): AppBackupV1 {
  const settings = loadSettings();
  const browser = exportBrowserData();
  return {
    version: 1,
    themeMode: settings.theme,
    accentChoice: settings.accent,
    amoledBlack: settings.amoled,
    groupSimilarFolders: settings.groupSimilar,
    autoAdvanceDelaySeconds: settings.autoplaySeconds,
    tagFoldersJson: exportTagsJson(),
    browserBookmarksJson: browser.browserBookmarksJson,
    browserHomeShortcutsJson: browser.browserHomeShortcutsJson,
    browserHistoryJson: browser.browserHistoryJson,
    downloadSpeedLimitKbps,
  };
}

export function applyBackup(raw: unknown): Settings {
  if (!raw || typeof raw !== "object") throw new Error("That file is not a VGallery backup.");
  const data = raw as Partial<AppBackupV1>;
  if (typeof data.version !== "number" || data.version > 1) {
    throw new Error("This backup is from a newer VGallery. Update the app first.");
  }

  const current = loadSettings();
  const next: Settings = {
    ...current,
    theme: (data.themeMode as Settings["theme"]) || current.theme,
    accent: (data.accentChoice as Settings["accent"]) || current.accent,
    amoled: typeof data.amoledBlack === "boolean" ? data.amoledBlack : current.amoled,
    groupSimilar:
      typeof data.groupSimilarFolders === "boolean" ? data.groupSimilarFolders : current.groupSimilar,
    autoplaySeconds:
      typeof data.autoAdvanceDelaySeconds === "number"
        ? data.autoAdvanceDelaySeconds
        : current.autoplaySeconds,
  };
  // Keep unknown accents from blowing up.
  if (!(next.accent in { violet: 1, blue: 1, green: 1, pink: 1, amber: 1 })) {
    next.accent = DEFAULT_SETTINGS.accent;
  }
  saveSettings(next);

  if (typeof data.tagFoldersJson === "string") importTagsJson(data.tagFoldersJson);
  importBrowserData({
    browserBookmarksJson: data.browserBookmarksJson,
    browserHistoryJson: data.browserHistoryJson,
    browserHomeShortcutsJson: data.browserHomeShortcutsJson,
  });

  return next;
}
