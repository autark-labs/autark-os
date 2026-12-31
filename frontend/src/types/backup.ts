export type AppBackup = {
  id: string;
  projectId: string;
  name: string;
  created: string;
  bytes: number;
};

export type BackupAction =
  | { kind: 'create'; projectId: string }
  | { kind: 'restore'; id: string; replace: boolean }
  | { kind: 'delete'; id: string };
