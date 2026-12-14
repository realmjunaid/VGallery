/** App-only tag folders — virtual albums that group folder paths / item paths. */

export interface TagFolder {
  id: string;
  name: string;
  createdAt: number;
  /** Absolute file paths tagged individually. */
  mediaPaths: string[];
  /** Folder names (album buckets) included wholesale. */
  folderNames: string[];
}

const KEY = "vgallery.tags.v1";

function uid(): string {
  return `tag-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 7)}`;
}

export function loadTags(): TagFolder[] {
  try {
    const raw = localStorage.getItem(KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw) as TagFolder[];
    if (!Array.isArray(parsed)) return [];
    return parsed
      .filter((t) => t && typeof t.name === "string" && t.name.trim())
      .map((t) => ({
        id: t.id || uid(),
        name: t.name.trim(),
        createdAt: t.createdAt || Date.now(),
        mediaPaths: Array.isArray(t.mediaPaths) ? t.mediaPaths : [],
        folderNames: Array.isArray(t.folderNames) ? t.folderNames : [],
      }));
  } catch {
    return [];
  }
}

export function saveTags(tags: TagFolder[]): void {
  localStorage.setItem(KEY, JSON.stringify(tags));
}

export function createTag(name: string): TagFolder[] {
  const trimmed = name.trim();
  if (!trimmed) return loadTags();
  const tags = loadTags();
  tags.push({ id: uid(), name: trimmed, createdAt: Date.now(), mediaPaths: [], folderNames: [] });
  saveTags(tags);
  return tags;
}

export function renameTag(id: string, name: string): TagFolder[] {
  const trimmed = name.trim();
  const tags = loadTags().map((t) => (t.id === id ? { ...t, name: trimmed || t.name } : t));
  saveTags(tags);
  return tags;
}

export function deleteTag(id: string): TagFolder[] {
  const tags = loadTags().filter((t) => t.id !== id);
  saveTags(tags);
  return tags;
}

export function addPathsToTag(id: string, paths: string[], folderNames: string[] = []): TagFolder[] {
  const tags = loadTags().map((t) => {
    if (t.id !== id) return t;
    const mediaPaths = [...t.mediaPaths];
    for (const path of paths) {
      if (!mediaPaths.includes(path)) mediaPaths.push(path);
    }
    const folders = [...t.folderNames];
    for (const name of folderNames) {
      if (!folders.includes(name)) folders.push(name);
    }
    return { ...t, mediaPaths, folderNames: folders };
  });
  saveTags(tags);
  return tags;
}

/** Puts a folder in `id` and takes it out of every other tag (one home only). */
export function setFolderTag(id: string, folderName: string): TagFolder[] {
  const name = folderName.trim();
  if (!name) return loadTags();
  const tags = loadTags().map((t) => {
    const folderNames = t.folderNames.filter((entry) => entry !== name);
    if (t.id === id) folderNames.push(name);
    return { ...t, folderNames };
  });
  saveTags(tags);
  return tags;
}

export function removeFolderFromTag(id: string, folderName: string): TagFolder[] {
  const tags = loadTags().map((t) =>
    t.id === id ? { ...t, folderNames: t.folderNames.filter((entry) => entry !== folderName) } : t,
  );
  saveTags(tags);
  return tags;
}

/** The tag that currently owns a folder, if any. */
export function tagOfFolder(folderName: string): TagFolder | null {
  return loadTags().find((tag) => tag.folderNames.includes(folderName)) ?? null;
}

export function tagKey(id: string): string {
  return `__vgallery_tag__:${id}`;
}

export function parseTagKey(key: string): string | null {
  return key.startsWith("__vgallery_tag__:") ? key.slice("__vgallery_tag__:".length) : null;
}

export function exportTagsJson(): string {
  return JSON.stringify(loadTags());
}

export function importTagsJson(raw: string): void {
  try {
    const parsed = JSON.parse(raw) as TagFolder[];
    if (Array.isArray(parsed)) saveTags(parsed);
  } catch {
    /* ignore */
  }
}
