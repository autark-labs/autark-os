import { httpClient } from './httpClient';
import type {
  DeviceAccessReport,
  DeviceTrustMetadata,
  DeviceTrustUpdateRequest,
  MyStackItem,
  NetworkActionResult,
  NetworkDeviceClaimRequest,
  NetworkDeviceRenameRequest,
  NetworkDiagnosticsReport,
  NetworkDiscoveredDevice,
  PrivateAccessReconciliationReport,
  ReplacementStatus,
  SystemSetupStatus,
  TailscaleConnectGuide,
  TailscaleDevice,
  TailscaleServeResult,
  TailscaleStatus,
} from '@/types/network';

export const NetworkAPIClient = {
  async tailscaleStatus() {
    const response = await httpClient.get<TailscaleStatus>('/api/network/tailscale/status');
    return response.data;
  },

  async tailscaleDevices() {
    const response = await httpClient.get<TailscaleDevice[]>('/api/network/tailscale/devices');
    return response.data;
  },

  async deviceAccessReport() {
    const response = await httpClient.get<DeviceAccessReport>('/api/network/devices/access');
    return response.data;
  },

  async updateDeviceTrust(deviceId: string, request: DeviceTrustUpdateRequest) {
    const response = await httpClient.put<DeviceTrustMetadata>(`/api/network/devices/${encodeURIComponent(deviceId)}/metadata`, request);
    return response.data;
  },

  async diagnostics() {
    const response = await httpClient.get<NetworkDiagnosticsReport>('/api/network/diagnostics');
    return response.data;
  },

  async privateAccessReconciliation() {
    const response = await httpClient.get<PrivateAccessReconciliationReport>('/api/network/private-access/reconciliation');
    return response.data;
  },

  async removeStalePrivateAccess(port: number) {
    const response = await httpClient.delete<TailscaleServeResult>(`/api/network/private-access/stale/${port}`);
    return response.data;
  },

  async connectGuide() {
    const response = await httpClient.get<TailscaleConnectGuide>('/api/network/tailscale/connect-guide');
    return response.data;
  },

  async setupStatus() {
    const response = await httpClient.get<SystemSetupStatus>('/api/system/setup-status');
    return response.data;
  },

  async discoveryDevices(options?: { includeIgnored?: boolean }) {
    const response = await httpClient.get<NetworkDiscoveredDevice[]>('/api/network/discovery/devices', {
      params: options?.includeIgnored ? { includeIgnored: true } : undefined,
    });
    return response.data;
  },

  async claimNetworkDevice(deviceId: string, request: NetworkDeviceClaimRequest) {
    const response = await httpClient.post<NetworkActionResult>(`/api/network/discovery/devices/${encodeURIComponent(deviceId)}/claim`, request);
    return response.data;
  },

  async renameNetworkDevice(deviceId: string, request: NetworkDeviceRenameRequest) {
    const response = await httpClient.post<NetworkActionResult>(`/api/network/discovery/devices/${encodeURIComponent(deviceId)}/rename`, request);
    return response.data;
  },

  async ignoreNetworkDevice(deviceId: string) {
    const response = await httpClient.post<NetworkActionResult>(`/api/network/discovery/devices/${encodeURIComponent(deviceId)}/ignore`);
    return response.data;
  },

  async unignoreNetworkDevice(deviceId: string) {
    const response = await httpClient.post<NetworkActionResult>(`/api/network/discovery/devices/${encodeURIComponent(deviceId)}/unignore`);
    return response.data;
  },

  async myStackItems() {
    const response = await httpClient.get<MyStackItem[]>('/api/my-stack/items');
    return response.data;
  },

  async updateReplacementStatus(itemId: string, replacementStatus: ReplacementStatus) {
    const response = await httpClient.post<NetworkActionResult>(`/api/my-stack/items/${encodeURIComponent(itemId)}/replacement-status`, { replacementStatus });
    return response.data;
  },
};
