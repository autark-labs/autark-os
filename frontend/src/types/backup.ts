export type AppBackup = {
  id: string;
  projectId: string;
  name: string;
  created: string;
  bytes: number;
  scheduled?: boolean;
};

export type BackupAction =
  | { kind: 'create'; projectId: string }
  | { kind: 'restore'; id: string; replace: boolean }
  | { kind: 'delete'; id: string };

export type SchedulePlan = {
  enabled: boolean;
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
  drives: { identity: string; label: string; path: string; usableBytes: number }[];
};
