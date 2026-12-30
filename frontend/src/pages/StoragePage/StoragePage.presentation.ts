import type { AppStorageUsage, StorageReport } from '@/types/system';

export type CapacitySegment = {
  bytes: number;
  label: string;
  tone: 'apps' | 'free' | 'other';
};

export function formatStorageBytes(value: number) {
  if (!Number.isFinite(value) || value < 0) return 'Unavailable';
  if (value === 0) return '0 B';
  const units = ['B', 'KB', 'MB', 'GB', 'TB'];
  let size = value;
  let unitIndex = 0;
  while (size >= 1024 && unitIndex < units.length - 1) {
    size /= 1024;
    unitIndex += 1;
  }
  return `${size >= 10 || unitIndex === 0 ? size.toFixed(0) : size.toFixed(1)} ${units[unitIndex]}`;
}

export function safeStoragePercent(value: number) {
  if (!Number.isFinite(value) || value < 0) return 0;
  return Math.max(0, Math.min(100, value));
}

export function storagePercentLabel(value?: number | null) {
  if (value == null || value < 0) return 'Unknown';
  return `${Math.round(value)}%`;
}

export function storageGrowthLabel(app: AppStorageUsage) {
  if (app.usedBytes < 0) return 'Unavailable';
  if (app.trend.length < 2) return 'Collecting';
  if (app.sevenDayGrowthBytes === 0) return 'No change';
  const sign = app.sevenDayGrowthBytes > 0 ? '+' : '-';
  return `${sign}${formatStorageBytes(Math.abs(app.sevenDayGrowthBytes))}`;
}

export function appStorageTotal(report: StorageReport) {
  const projects = report.apps.filter(app => app.volumes != null);
  if (report.projectsStale || projects.some(app => app.usedBytes < 0)) return -1;
  return projects.reduce((total, app) => total + app.usedBytes, 0);
}

export function weeklyAppGrowth(report: StorageReport) {
  return report.apps.reduce((total, app) => total + app.sevenDayGrowthBytes, 0);
}

export function capacitySegments(report: StorageReport): CapacitySegment[] {
  const { usedBytes, usableBytes } = report.dockerDisk;
  if (usedBytes < 0 || usableBytes < 0) return [];
  const appBytes = Math.min(usedBytes, appStorageTotal(report));
  return [
    ...(appBytes > 0 ? [{ bytes: appBytes, label: 'Saved folders', tone: 'apps' as const }] : []),
    { bytes: usedBytes - Math.max(0, appBytes), label: appBytes < 0 ? 'Used' : 'Other data', tone: 'other' },
    { bytes: usableBytes, label: 'Free room', tone: 'free' },
  ];
}

export function aggregateAppStorageTrend(apps: AppStorageUsage[], limit = 8) {
  const samples = new Map<string, number>();

  apps.forEach((app) => {
    app.trend.forEach((point) => {
      samples.set(point.sampledAt, (samples.get(point.sampledAt) ?? 0) + Math.max(0, point.usedBytes));
    });
  });

  return [...samples.entries()]
    .sort(([left], [right]) => left.localeCompare(right))
    .slice(-limit)
    .map(([sampledAt, usedBytes]) => ({ sampledAt, usedBytes }));
}
