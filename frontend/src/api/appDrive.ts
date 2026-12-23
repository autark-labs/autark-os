import { httpClient } from './httpClient';
import type { AutarkOsJob } from '@/types/jobs';

export type DriveChoice = { id: string; label: string; free: number; reason: string };
export type DriveStatus = {
  current: string;
  previous: string | null;
  free: number;
  connected: boolean;
  choices: DriveChoice[];
  backup: string;
};
export type DriveReview = {
  token: string;
  current: string;
  target: DriveChoice;
  apps: { name: string; running: boolean }[];
  bytes: number;
  backup: string;
};
const path = '/api/system/app-drive';
export const appDrive = {
  status: async () => (await httpClient.get<DriveStatus>(path)).data,
  setup: async (id: string) => (await httpClient.post<DriveStatus>(path + '/setup', { id })).data,
  reconnect: async () => (await httpClient.post<DriveStatus>(path + '/reconnect')).data,
  review: async (id: string) => (await httpClient.post<DriveReview>(path + '/review', { id })).data,
  move: async (token: string) => (await httpClient.post<AutarkOsJob>(path + '/move', { token })).data,
};
