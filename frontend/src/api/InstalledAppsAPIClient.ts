import { httpClient } from './httpClient';
import type { AppReliabilitySummary } from '@/types/app';

export const InstalledAppsAPIClient = {
  async reliabilitySummary() {
    const response = await httpClient.get<AppReliabilitySummary>('/api/apps/reliability');
    return response.data;
  },
};
