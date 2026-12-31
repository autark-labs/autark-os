import { expect, test } from 'vitest';
import type { ProjectView } from '@/types/compose';
import { backupFolders, folderEntries } from '../BackupsPage.logic';

test('a reinstalled app does not take ownership of a removed app’s history', () => {
  const app = { name: 'Vaultwarden', id: 'project-new', port: 18082 } as ProjectView;
  const history = Array.from({ length: 30 }, (_, i) => ({
    id: 'copy-' + i, projectId: 'project-old', name: app.name, bytes: i * 10,
    created: new Date(2026, 1, 30 - i).toISOString(),
  }));
  const folders = backupFolders([app], history);
  expect(folders).toHaveLength(2);
  expect(folders[0].name).not.toEqual(folders[1].name);
  const copies = folderEntries(folders, 'project-old', '', 'Created', true);
  expect(copies).toHaveLength(30);
  expect(copies[0].folder.app).toBeUndefined();
  expect(copies[0].copy?.id).toBe('copy-0');
  expect(folderEntries(folders, 'missing', '', 'Size', true).map(row => row.id)).toEqual(['project-new']);
  expect(folderEntries(folders, '', 'vault', 'Size', true)[0].copy?.id).toBe('copy-29');
});
