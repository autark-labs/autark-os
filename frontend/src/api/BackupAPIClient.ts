import type { AppBackup, BackupAction, BackupSchedule, SchedulePlan } from '@/types/backup';
import type { AutarkOsJob } from '@/types/jobs';
import { httpClient } from './httpClient';

const root = '/api/backups';

export const BackupAPIClient = {
  async schedule() {
    return (await httpClient.get<BackupSchedule>(root + '/schedule')).data;
  },
  async saveSchedule(update: { plan: SchedulePlan; changeDriveTo: string | null }) {
    return (await httpClient.put<BackupSchedule>(root + '/schedule', update)).data;
  },
  async list() {
    return (await httpClient.get<AppBackup[]>(root)).data;
  },
  async run(action: BackupAction) {
    if (action.kind === 'create') {
      return (await httpClient.post<AutarkOsJob>(root + '/projects/' + encodeURIComponent(action.projectId), {})).data;
    }
    const path = root + '/' + encodeURIComponent(action.id);
    if (action.kind === 'delete') {
      return (await httpClient.delete<AutarkOsJob>(path, { params: { confirmed: true } })).data;
    }
    return (await httpClient.post<AutarkOsJob>(path + '/restore', { replace: action.replace, confirmed: action.replace })).data;
  },
};
