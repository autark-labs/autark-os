import type { ProjectAction, ProjectDraft, ProjectReview, ProjectTemplate } from '@/types/compose';
import { httpClient } from './httpClient';
import type { AutarkOsJob } from '@/types/jobs';

const projects = '/api/discover/projects';

export const DiscoverAPIClient = {
  async projectTemplates() {
    return (await httpClient.get<ProjectTemplate[]>(projects)).data;
  },

  async reviewProject(draft: ProjectDraft) {
    return (await httpClient.post<ProjectReview>(projects + '/preview', draft)).data;
  },

  async runProject(action: ProjectAction) {
    if ('reviewId' in action) {
      return (await httpClient.post<AutarkOsJob>(projects + '/install', { ...action, approved: true })).data;
    }
    return (await httpClient.post<AutarkOsJob>([projects, action.id, action.action].join('/'), {})).data;
  },
};
