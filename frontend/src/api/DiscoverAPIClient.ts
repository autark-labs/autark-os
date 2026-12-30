import type { ProjectAction, ProjectDraft, ProjectReview, ProjectTemplate } from '@/types/compose';
import { httpClient } from './httpClient';
import type { AutarkOsJob } from '@/types/jobs';
import type { CustomApproval, CustomDraft, CustomEntry, CustomLibrary, CustomPreview, CatalogSourceStatus, DiscoverAppView, DiscoverInstallPreview, DiscoverInstallRequestOptions, DiscoverSetupSchema } from '@/types/discover';
import { buildDiscoverInstallRequest } from './DiscoverAPIClient.logic';

const projects = "/api/discover/projects";
const customPath = '/api/discover/apps/catalog/custom';

export const DiscoverAPIClient = {
  async projectTemplates() {
    return (await httpClient.get<ProjectTemplate[]>(projects)).data;
  },

  async reviewProject(draft: ProjectDraft) {
    return (await httpClient.post<ProjectReview>(projects + "/preview", draft)).data;
  },

  async runProject(action: ProjectAction) {
    if ("reviewId" in action) {
      return (await httpClient.post<AutarkOsJob>(projects + "/install", { ...action, approved: true })).data;
    }
    return (await httpClient.post<AutarkOsJob>([projects, action.id, action.action].join("/"), {})).data;
  },

  async customLibrary() {
    return (await httpClient.get<CustomLibrary>(customPath)).data;
  },

  async previewCustom(draft: CustomDraft) {
    return (await httpClient.post<CustomPreview>(customPath + '/preview', draft)).data;
  },

  async changeCustom(change: CustomApproval) {
    if ('reviewId' in change) {
      return (await httpClient.post<CustomEntry>(customPath + '/approve', { reviewId: change.reviewId, approved: true })).data;
    }
    return (await httpClient.post<CustomEntry>(customPath + '/' + change.id + '/approval', {
      pin: change.pin, approved: change.approved,
    })).data;
  },

  async starterPreview(appId: string) {
    return (await httpClient.post<DiscoverInstallPreview>('/api/discover/starters/' + appId + '/preview', {})).data;
  },

  async starters() {
    return (await httpClient.get<StarterStatus>('/api/discover/starters')).data;
  },

  async approveStarters(revision: string, choices: { appId: string; planId: string }[]) {
    return (await httpClient.post<StarterStatus>('/api/discover/starters', { revision, choices })).data;
  },

  async configureCommunity(enabled: boolean) {
    return (await httpClient.post<CatalogSourceStatus>('/api/discover/apps/catalog/community', { enabled })).data;
  },

  async catalogStatus() {
    return (await httpClient.get<CatalogSourceStatus>('/api/discover/apps/catalog/status')).data;
  },

  async listApps() {
    const response = await httpClient.get<DiscoverAppView[]>('/api/discover/apps');
    return response.data;
  },

  async getApp(appId: string) {
    const response = await httpClient.get<DiscoverAppView>(`/api/discover/apps/${appId}`);
    return response.data;
  },

  async setupSchema(appId: string) {
    const response = await httpClient.get<DiscoverSetupSchema>(`/api/discover/apps/${appId}/setup-schema`);
    return response.data;
  },

  async installPreview(appId: string, answers: Record<string, unknown>) {
    const response = await httpClient.post<DiscoverInstallPreview>(`/api/discover/apps/${appId}/install-preview`, { answers });
    if (response.data.valid && !response.data.planId?.trim()) {
      throw new Error('The server returned an incomplete install plan. Update Autark-OS on this server, then retry the plan.');
    }
    return response.data;
  },

  async install(appId: string, answers: Record<string, unknown>, options: DiscoverInstallRequestOptions) {
    const response = await httpClient.post<AutarkOsJob>(`/api/discover/apps/${appId}/install`, buildDiscoverInstallRequest(answers, options));
    return response.data;
  },
};

export type StarterStatus = {
  revision: string;
  phase: 'empty' | 'saved' | 'running' | 'paused' | 'complete';
  pending: string[];
  installed: { appId: string; instanceId: string }[];
  jobId: string | null;
};
