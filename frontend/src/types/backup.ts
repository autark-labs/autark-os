export type AppBackup = {
  id: string;
  projectId: string;
  name: string;
  created: string;
  bytes: number;
  scheduled?: boolean;
  setId?: string | null;
};

export type BackupSet = {
  id: string;
  created: string;
  scheduled: boolean;
  complete: boolean;
  members: {
    app: { id: string; name: string; port: number; access: 'server' | 'lan' | 'privateLink' | 'both' | 'none'; running: boolean };
    copyId: string | null;
    problem: string | null;
  }[];
};

export type BackupAction =
  | { kind: 'complete' }
  | { kind: 'restoreSet'; id: string }
  | { kind: 'deleteSet'; id: string }
  | { kind: 'create'; projectId: string }
  | { kind: 'restore'; id: string; replace: boolean }
  | { kind: 'delete'; id: string };

export type SchedulePlan = {
  enabled: boolean;
  complete: boolean;
  projectIds: string[];
  frequency: 'hourly' | 'daily' | 'weekly';
  time: string;
  weekday: number;
  zone: string;
  retention: 'all' | 'count' | 'days';
  limit: number;
};

export type BackupSchedule = {
  plan: SchedulePlan | null;
  nextRun: string | null;
  drive: string;
  location: string;
  warning: string | null;
  drives: { identity: string; label: string; path: string; usableBytes: number; restoreOnly?: boolean }[];
};
