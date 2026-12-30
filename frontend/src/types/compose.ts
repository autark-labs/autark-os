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
  address: string;
  port: number;
};

export type ProjectAction = { reviewId: string } | { id: string; action: 'start' | 'stop' | 'restart' | 'remove' };
