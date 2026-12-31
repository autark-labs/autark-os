import { appBrowserAccessReason } from '@/lib/appBrowserAccess';
import type { AppAccessRoute } from './app';

export type ProjectAudience = 'server' | 'lan' | 'private' | 'both';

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
  audience: ProjectAudience | 'none';
  accessRoute: AppAccessRoute | null;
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
  | { id: string; action: 'start' | 'stop' | 'restart' | 'remove' | 'repair' };

export function projectZone(project: ProjectView): ProjectAudience | null {
  return project.audience === 'none' ? null : project.audience;
}

export function projectAudience(project: ProjectView) {
  const zone = projectZone(project);
  return zone ? { private: 'Tailscale', server: 'Server only', lan: 'Home network', both: 'Home network and Tailscale' }[zone] : 'No web page';
}

// The server chooses the primary link. A browser on another computer cannot open its loopback address.
export function projectLinks(project: ProjectView, host?: string) {
  const route = project.status === 'Running' ? project.accessRoute : null;
  const local = route?.localUrl ?? null;
  const privateUrl = route?.privateLinkStatus === 'verified' ? route.privateUrl : null;
  const primary = route?.primaryOpenUrl;
  const requiresPrivate = project.audience === 'private' || project.audience === 'both';
  return {
    open: primary && (!requiresPrivate || primary === privateUrl) && !appBrowserAccessReason(primary, host) ? primary : null,
    privateUrl,
    local: project.audience === 'private' ? null : local,
    openLocal: local && project.audience !== 'private' && !appBrowserAccessReason(local, host) ? local : null,
  };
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
