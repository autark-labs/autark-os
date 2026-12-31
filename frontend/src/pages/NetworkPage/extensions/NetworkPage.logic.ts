import { MonitorSmartphone, ShieldCheck } from 'lucide-react';
import type { NetworkDiagnosticsReport, PrivateAccessReconciliationReport, TailscaleDevice, TailscaleStatus } from '@/types/network';
import type { NetworkDeviceView, NetworkIssueView, NetworkNodeStatus } from './NetworkPage.types';

export function buildNetworkIssues(diagnostics: NetworkDiagnosticsReport | null, reconciliation?: PrivateAccessReconciliationReport | null): NetworkIssueView[] {
  const diagnosticIssues = diagnostics
    ? [...diagnostics.checks.map((item) => ({ item, source: 'network' as const })), ...diagnostics.appChecks.map((item) => ({ item, source: 'app' as const }))]
    .filter(({ item, source }) => item.status === 'warning' && !(source === 'app' && reconciliation?.apps.some(app => item.id === `serve-${app.appId}`)) && !(reconciliation?.apps.length && item.id === 'private-apps'))
    .map(({ item, source }) => ({
      actionLabel: item.actionLabel,
      detail: item.detail,
      id: item.id,
      label: item.label,
      message: item.message,
      source,
      status: 'warning' as const,
    }))
    : [];
  const staleIssues = (reconciliation?.staleMappings || []).map((mapping) => ({
    actionLabel: mapping.actionLabel,
    detail: [mapping.endpoint, mapping.target, mapping.detail].filter(Boolean).join(' · '),
    id: `stale-${mapping.id}`,
    label: `Unassigned link on port ${mapping.servePort ?? 'unknown'}`,
    message: mapping.message,
    source: 'network' as const,
    status: 'warning' as const,
  }));
  const privateLinkIssues = (reconciliation?.apps || [])
    .filter((app) => app.status !== 'healthy')
    .map((app) => ({
      actionLabel: app.actionLabel,
      detail: app.detail,
      id: `private-link-${app.appId}`,
      appId: app.appId,
      label: `${app.appName} private link`,
      message: app.message,
      source: 'app' as const,
      status: 'warning' as const,
    }));
  return [...diagnosticIssues, ...privateLinkIssues, ...staleIssues];
}

export function buildDeviceViews(tailscale: TailscaleStatus | null, tailnetDevices: TailscaleDevice[]): NetworkDeviceView[] {
  const connected = Boolean(tailscale?.connected);
  if (!connected || tailnetDevices.length === 0) {
    return [{
      connectionType: 'waiting',
      detail: connected ? 'Connected, waiting for peer details' : 'Connect Tailscale, then add your phone or laptop',
      dnsName: tailscale?.dnsName || '',
      icon: connected ? ShieldCheck : MonitorSmartphone,
      ipAddress: tailscale?.tailnetIps?.[0] || '',
      lastSeen: '',
      label: tailscale?.deviceName || 'Autark-OS',
      operatingSystem: '',
      status: connected ? 'neutral' : 'warning',
      statusLabel: connected ? 'Syncing' : 'Waiting',
    }];
  }
  return tailnetDevices.map((device) => {
    const status: NetworkNodeStatus = device.online ? 'connected' : 'neutral';
    return {
      connectionType: friendlyConnectionType(device),
      detail: device.self ? 'This Autark-OS device' : formatLastSeen(device.lastSeen, device.online),
      dnsName: device.dnsName,
      icon: device.self ? ShieldCheck : MonitorSmartphone,
      ipAddress: device.tailnetIps[0] || '',
      lastSeen: device.lastSeen,
      label: device.name || device.dnsName || 'Tailnet device',
      operatingSystem: friendlyOs(device.operatingSystem),
      status,
      statusLabel: device.online ? 'Online' : 'Offline',
    };
  });
}

function friendlyConnectionType(device: TailscaleDevice) {
  if (!device.online) return 'offline';
  if (device.connectionType === 'direct') return 'direct';
  if (device.connectionType === 'relay') return device.relay ? `relay ${device.relay}` : 'relay';
  return 'online';
}

function friendlyOs(os: string) {
  const value = os.toLowerCase();
  if (value === 'macos') return 'macOS';
  if (value === 'ios') return 'iOS';
  if (value === 'android') return 'Android';
  if (value === 'windows') return 'Windows';
  if (value === 'linux') return 'Linux';
  return os;
}

function formatLastSeen(lastSeen: string, online: boolean) {
  if (online) return 'Available right now';
  if (!lastSeen) return 'Offline';
  const timestamp = Date.parse(lastSeen);
  if (Number.isNaN(timestamp)) return `Last seen ${lastSeen}`;
  const minutes = Math.max(1, Math.round((Date.now() - timestamp) / 60000));
  if (minutes < 60) return `Last seen ${minutes} min ago`;
  const hours = Math.round(minutes / 60);
  if (hours < 48) return `Last seen ${hours} hr ago`;
  return `Last seen ${Math.round(hours / 24)} days ago`;
}
