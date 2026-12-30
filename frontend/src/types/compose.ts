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
  revision: string;
  name: string;
  fields: ProjectField[];
  port: number;
  lan: boolean;
  yaml: string;
};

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
  lan?: boolean;
};

export type ProjectReview = {
  editableYaml: string;
  changes: string[];
  id: string;
  plan: {
    name: string;
    images: string[];
    volumes: string[];
    secrets: string[];
    yaml: string;
    address: string;
    port: number;
  };
};

export type ProjectView = {
  id: string;
  name: string;
  status: string;
  services: string[];
  images: string[];
  volumes: string[];
  template?: string;
  address: string;
  port: number;
};

export type ProjectAction = { reviewId: string; projectId?: string } | { id: string; action: 'start' | 'stop' | 'restart' | 'remove' };

export function projectUrl(project: Pick<ProjectView, 'address' | 'port'>) {
  if (!project.port || !project.address || project.address === '127.0.0.1') return null;
  return 'http://' + project.address + ':' + project.port;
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
