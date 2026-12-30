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
};

export type ProjectDraft = {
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

export type ProjectAction = { reviewId: string } | { id: string; action: 'start' | 'stop' | 'restart' | 'remove' };

export function projectUrl(project: Pick<ProjectView, 'address' | 'port'>) {
  if (!project.port || !project.address || project.address === '127.0.0.1') return null;
  return 'http://' + project.address + ':' + project.port;
}
