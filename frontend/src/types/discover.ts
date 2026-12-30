import type { ApplicationView } from './applicationState';
import type { InstallOptions, InstallPlan, MarketplaceApp } from './marketplace';

export type DiscoverSetupOption = {
  value: string;
  label: string;
  description: string;
  recommended: boolean;
  advanced: boolean;
};

export type DiscoverSetupInput = {
  id: string;
  label: string;
  type: 'text' | 'choice' | 'path' | 'number-or-auto' | string;
  tier: 'required' | 'recommended' | 'app_specific' | 'advanced' | string;
  required: boolean;
  defaultValue: unknown;
  help: string;
  options: DiscoverSetupOption[];
  showWhen: Record<string, string>;
};

export type DiscoverSetupSchema = {
  appId: string;
  version: number;
  inputs: DiscoverSetupInput[];
};

export type CatalogSourceStatus = {
  configurable: boolean;
  state: 'manual' | 'disabled' | 'pending' | 'cached' | 'current' | 'rejected' | 'offline' | 'expired';
  revision: number | null;
  lastChecked: string | null;
  expiresAt: string | null;
};

export type CatalogPolicy = {
  changes?: string[];
  source: 'bundled' | 'community' | 'custom';
  eligible: boolean;
  version: string;
  hostArchitecture: string;
  definitionDigest: string;
  verified: boolean;
  checkedOn: string | null;
  capabilities: Record<'access' | 'backup' | 'restore' | 'updates', 'tested' | 'unknown' | 'deferred'>;
  homeIntegration: string;
};

export type DiscoverAppView = {
  policy?: CatalogPolicy;
  application: ApplicationView;
  app: MarketplaceApp;
  serviceKindLabel: string;
  estimatedInstallTime: string;
  difficulty: string;
  setupSchema: DiscoverSetupSchema;
};

export type DiscoverInstallIssue = {
  fieldId: string;
  severity: 'error' | 'warning' | string;
  message: string;
};

export type DiscoverInstallPreviewItem = {
  label: string;
  description?: string | null;
  tone: 'default' | 'success' | 'warning' | 'danger' | string;
};

export type DiscoverInstallPreviewSection = {
  id: 'create' | 'connect' | 'protect' | 'check' | 'afterInstall' | string;
  title: string;
  items: DiscoverInstallPreviewItem[];
};

export type DiscoverInstallPreview = {
  policy?: CatalogPolicy;
  planId: string | null;
  valid: boolean;
  blockingIssues: DiscoverInstallIssue[];
  warnings: DiscoverInstallIssue[];
  sections: DiscoverInstallPreviewSection[];
  technicalDetails: InstallPlan;
  installOptions: InstallOptions;
};

export type DiscoverInstallRequestOptions = {
  planId: string;
  duplicateAcknowledged?: boolean;
  communityAcknowledged?: boolean;
};

export function isRecipeSource(source?: string): source is 'community' | 'custom' | 'Community' | 'Custom' {
  return source === 'community' || source === 'custom' || source === 'Community' || source === 'Custom';
}

type CustomFolder = { name: string; target: string };

export type CustomDraft = {
  name: string;
  image: string;
  version: string;
  port: number;
  description: string;
  source: string;
  setup: string;
  probe: string;
  folders: CustomFolder[];
  settings: string[];
  generatedSecrets: string[];
};

export type CustomDefinition = Omit<CustomDraft, 'image' | 'version' | 'port'> & {
  id: string;
  image: { registry?: 'ghcr.io' | null; repository: string; version: string; digest: string; architectures: string[] };
  web: { port: number; protocol: 'http' };
};

export type CustomEntry = { definition: CustomDefinition; pin: string; approved: boolean };
export type CustomLibrary = { configurable: boolean; architecture: string; entries: CustomEntry[] };
export type CustomPreview = { definition: CustomDefinition; architecture: string; reviewId: string };
export type CustomApproval = { reviewId: string } | { id: string; pin: string; approved: boolean };
