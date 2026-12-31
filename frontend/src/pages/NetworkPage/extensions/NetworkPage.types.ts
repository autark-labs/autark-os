import type { LucideIcon } from 'lucide-react';

export type NetworkNodeStatus = 'connected' | 'warning' | 'neutral';

export type NetworkIssueView = {
  appId?: string;
  id: string;
  label: string;
  message: string;
  detail: string;
  actionLabel: string | null;
  source: 'network' | 'app';
  status: NetworkNodeStatus;
};

export type NetworkDeviceView = {
  connectionType: string;
  detail: string;
  dnsName: string;
  icon: LucideIcon;
  ipAddress: string;
  lastSeen: string;
  label: string;
  operatingSystem: string;
  status: NetworkNodeStatus;
  statusLabel: string;
};
