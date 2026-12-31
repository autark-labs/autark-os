import { appBrowserAccessReason } from '@/lib/appBrowserAccess';

export type ProjectAudience = 'server' | 'lan' | 'private';

export type ProjectField = {
  key: string;
  label: string;
  type: 'number' | 'text' | 'select' | 'secret';
  default?: string;
  options?: string[];
  advanced?: boolean;
  required?: boolean;
};

export type ProjectTemplate = {
  id: string;
  name: string;
  description: string;
  fields: ProjectField[];
  web: string;
  category: string;
  guide?: string;
  source?: string;
  icon?: string;
  downloadBytes?: number | null;
};

export type ProjectSettings = {
  ownerManaged?: boolean;
  revision: string;
  name: string;
  fields: ProjectField[];
  port: number;
  lan: boolean;
  privateAccess?: boolean;
  yaml: string;
};

export type ImagePlatform = { host: string; status: 'match' | 'mismatch' | 'unknown' };

export type ProjectDraft = {
  projectId?: string;
  revision?: string;
  hostPort?: number;
  template?: string;
  values?: Record<string, string>;
  name?: string;
  yaml?: string;
  image?: string;
  folder?: string;
  environment?: string;
  webPort?: number;
  options?: {
    hostPort?: number;
    restart?: string;
    cpus?: string;
    memoryMiB?: number;
  };
  lan?: boolean;
  privateAccess?: boolean;
};

export type ProjectReview = {
  editableYaml: string;
  changes: string[];
  id: string;
  plan: {
    ownerManaged?: boolean;
    name: string;
    images: string[];
    volumes: string[];
    secrets: string[];
    yaml: string;
    address: string;
    privateUrl?: string | null;
    port: number;
  };
};

export type ProjectView = {
  id: string;
  name: string;
  status: string;
  services: string[];
  logServices?: string[];
  ownerManaged?: boolean;
  privateAccess?: boolean;
  privateUrl?: string | null;
  accessIssue?: string | null;
  internalPorts?: string[];
  images: string[];
  volumes: string[];
  template?: string;
  address: string;
  port: number;
};

export type ProjectAction =
  | { reviewId: string; projectId?: string; manageYaml?: boolean }
  | { id: string; action: 'delete'; name: string; confirmed: true }
  | { id: string; action: 'start' | 'stop' | 'restart' | 'remove' };

export function projectZone(project: ProjectView): ProjectAudience | null {
  if (!project.port) return null;
  if (project.privateAccess) return 'private';
  return project.address === '127.0.0.1' ? 'server' : 'lan';
}

export function projectAudience(project: ProjectView) {
  const zone = projectZone(project);
  return zone ? { private: 'Tailscale', server: 'Server only', lan: 'Home network' }[zone] : 'No web page';
}

// A dashboard behind a proxy does not tell us which LAN the browser can reach.
// Keep the explicit LAN choice in Manage instead of guessing a forwarded port.
export function projectUrl(project: ProjectView, host = window.location.hostname) {
  if (project.status !== 'Running' || project.accessIssue || !project.port || !project.address) return null;
  if (project.privateAccess) return project.privateUrl ?? null;
  const url = 'http://' + project.address + ':' + project.port;
  if (project.address === '127.0.0.1') return appBrowserAccessReason(url, host) ? null : url;
  return host === project.address ? url : null;
}

export type ProjectUsage = { cpuPercent: number; memoryBytes: number };
export type ProjectSamples = Record<string, ProjectUsage[]>;

export function projectStopped(app: ProjectView) {
  return app.status === 'Stopped' || app.status === 'Not started';
}

export function downloadSize(bytes?: number | null) {
  if (!bytes) return 'Size unknown';
  return bytes >= 1e9 ? (bytes / 1e9).toFixed(1) + ' GB' : Math.max(1, Math.round(bytes / 1e6)) + ' MB';
}
