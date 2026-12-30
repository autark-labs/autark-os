import type { ProjectUsage, ProjectAction, ProjectDraft, ProjectReview, ProjectSettings, ProjectTemplate } from '@/types/compose';
import { httpClient } from './httpClient';
import type { AutarkOsJob } from '@/types/jobs';

const projects = '/api/discover/projects';

export const DiscoverAPIClient = {
  async projectUsage() {
    return (await httpClient.get<Record<string, ProjectUsage>>(projects + '/usage')).data;
  },

  async projectTemplates() {
    return (await httpClient.get<ProjectTemplate[]>(projects)).data;
  },

  async projectSettings(id: string) {
    return (await httpClient.get<ProjectSettings>(projects + '/' + id + '/settings')).data;
  },

  async reviewProject({ projectId, ...draft }: ProjectDraft) {
    const base = projectId ? projects + '/' + projectId : projects;
    return (await httpClient.post<ProjectReview>(base + '/preview', draft)).data;
  },

  async runProject(action: ProjectAction) {
    if ('reviewId' in action) {
      const path = action.projectId ? '/' + action.projectId + '/redeploy' : '/install';
      return (await httpClient.post<AutarkOsJob>(projects + path, { reviewId: action.reviewId, approved: true })).data;
    }
    return (await httpClient.post<AutarkOsJob>([projects, action.id, action.action].join('/'), {})).data;
  },
};
