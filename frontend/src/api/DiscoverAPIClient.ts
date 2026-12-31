import type { ImagePlatform, ProjectAudience, ProjectUsage, ProjectAction, ProjectDraft, ProjectReview, ProjectSettings, ProjectTemplate } from '@/types/compose';
import { httpClient } from './httpClient';
import type { AutarkOsJob } from '@/types/jobs';

const projects = '/api/discover/projects';

export const DiscoverAPIClient = {
  async imagePlatform(reviewId: string, signal: AbortSignal) {
    return (await httpClient.get<ImagePlatform>(projects + '/' + reviewId + '/platform', { signal })).data;
  },

  async projectLogs(id: string, service: string, signal: AbortSignal) {
    return (await httpClient.get<string[]>(projects + '/' + id + '/logs', { params: { service }, signal })).data;
  },

  async projectUsage() {
    return (await httpClient.get<Record<string, ProjectUsage>>(projects + '/usage')).data;
  },

  async projectTemplates() {
    return (await httpClient.get<ProjectTemplate[]>(projects)).data;
  },

  async projectSettings(id: string) {
    return (await httpClient.get<ProjectSettings>(projects + '/' + id + '/settings')).data;
  },

  async setAutoRepair({ id, enabled }: { id: string; enabled: boolean }) {
    await httpClient.put(projects + '/' + id + '/auto-repair', { enabled });
  },

  async reviewAccess({ id, ...change }: { id: string; from: ProjectAudience; to: ProjectAudience; stopped: boolean }) {
    return (await httpClient.post<{ id: string; address: string; manageYaml: boolean }>(
      projects + '/' + id + '/access-preview', change,
    )).data;
  },

  async reviewProject({ projectId, ...draft }: ProjectDraft) {
    const base = projectId ? projects + '/' + projectId : projects;
    return (await httpClient.post<ProjectReview>(base + '/preview', draft)).data;
  },

  async runProject(action: ProjectAction) {
    if ('reviewId' in action) {
      const path = action.projectId ? '/' + action.projectId + '/redeploy' : '/install';
      return (await httpClient.post<AutarkOsJob>(projects + path, { reviewId: action.reviewId, approved: true, manageYaml: action.manageYaml })).data;
    }
    const body = action.action === 'delete' ? { confirmed: action.confirmed, name: action.name } : {};
    return (await httpClient.post<AutarkOsJob>([projects, action.id, action.action].join('/'), body)).data;
  },
};
