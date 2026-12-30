import { httpClient } from './httpClient';

type DriveStatus = { current: string; connected: boolean };
const path = '/api/system/app-drive';
export const appDrive = {
  status: async () => (await httpClient.get<DriveStatus>(path)).data,
  reconnect: async () => (await httpClient.post<DriveStatus>(path + '/reconnect')).data,
};
