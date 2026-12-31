import type { AppBackup } from '@/types/backup';
import type { ProjectView } from '@/types/compose';

export type AppFolder = {
  id: string;
  name: string;
  app?: ProjectView;
  copies: AppBackup[];
};

export type Entry = { id: string; folder: AppFolder; copy?: AppBackup };
export type SortKey = 'Name' | 'Created' | 'Size';

// Keys identify the original instance even after deletion and reinstallation under the same name.
export function backupFolders(apps: ProjectView[], backups: AppBackup[]) {
  const folders = new Map<string, AppFolder>();
  for (const app of apps) folders.set(app.id, { id: app.id, name: app.name, app, copies: [] });
  // The backup API lists newest first. Keep that order within each folder.
  for (const copy of backups) {
    if (!folders.has(copy.projectId)) folders.set(copy.projectId, { id: copy.projectId, name: copy.name, copies: [] });
    folders.get(copy.projectId)!.copies.push(copy);
  }
  const ordered = Array.from(folders.values()).sort((a, b) => a.name.localeCompare(b.name));
  return ordered.map((folder, i) => {
    if (folder.name !== ordered[i-1]?.name && folder.name !== ordered[i+1]?.name) return folder;
    const suffix = folder.app?.port ? 'Port ' + folder.app.port : folder.id.slice(-6);
    return { ...folder, name: folder.name + ' · ' + suffix };
  });
}

export function folderEntries(folders: AppFolder[], location: string, query: string, sort: SortKey, descending: boolean) {
  const filter = query.trim().toLowerCase();
  const entries: Entry[] = [];
  for (const folder of folders) {
    if (location === 'missing' ? folder.copies.length : location && location !== folder.id) continue;
    if (!folder.copies.length) entries.push({ id: folder.id, folder });
    for (const copy of folder.copies) entries.push({ id: copy.id, folder, copy });
  }
  const visible = !filter ? entries : entries.filter(({ folder, copy }) =>
    [folder.name, copy?.name, copy?.id, copy && new Date(copy.created).toLocaleString()]
      .some(value => value?.toLowerCase().includes(filter)),
  );
  return visible.sort((a, b) => {
    if (Boolean(a.copy) !== Boolean(b.copy)) return a.copy ? -1 : 1;
    const delta = !a.copy || !b.copy || sort === 'Name'
      ? a.folder.name.localeCompare(b.folder.name)
      : sort === 'Size' ? a.copy.bytes - b.copy.bytes : Date.parse(a.copy.created) - Date.parse(b.copy.created);
    return descending ? -delta : delta;
  });
}
