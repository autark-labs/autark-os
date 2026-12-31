import type { AppRuntimeView } from '@/types/app';
import type { AutarkOsJob } from '@/types/jobs';
import { activeJobs, ALL_PROJECTS } from './jobRepository.logic';
import type { ProjectView } from '@/types/compose';
import type { ApplicationState, ApplicationStateFreshness, ApplicationView } from '@/types/applicationState';

export const applicationStateQueryKey = ['application-state'];

export function applications(state?: ApplicationState | null): ApplicationView[] {
  return state?.applications ?? [];
}

// Preserve the cached inventory after a failed refresh without claiming its drive is still present.
export function visibleInventory(state: ApplicationState | undefined, phase: ApplicationStateFreshness['phase']) {
  if (!state || phase !== 'stale') return state;
  return {
    ...state,
    applications: state.applications.map(app => app.runtime?.backupProtection === 'protected_by_restore_point'
      ? { ...app, runtime: { ...app.runtime, backupProtection: 'backup_unknown' } }
      : app),
  };
}

export function isManagedApplication(app: ApplicationView): app is ApplicationView & { runtime: AppRuntimeView; project: ProjectView } {
  return app.relationship === 'managed' && app.runtime?.appId === app.id && app.project?.id === app.id;
}

export function managedApplications(state?: ApplicationState | null) {
  return applications(state).filter(isManagedApplication);
}

export function completeOperation(jobs?: AutarkOsJob[]) {
  const job = activeJobs(jobs, ['backup', 'backup_restore']).find(job =>
    job.subjectId === ALL_PROJECTS && !job.steps.some(step => step.id === 'delete-backup'));
  if (!job) return null;
  return job.type === 'backup_restore' ? 'Restoring' : 'Creating backup';
}

export function managedProjects(state?: ApplicationState | null, complete: string | null = null) {
  return managedApplications(state).map(app => ({
    ...app.project,
    hiddenFromHome: Boolean(app.hiddenFromHome),
    appInstanceId: app.appInstanceId,
    activeOperation: complete ?? (['idle', 'failed'].includes(app.operation.kind) ? null : app.operation.label || 'Updating'),
    autoRepairEnabled: app.runtime.settings?.autoRepairEnabled === true,
    repairAvailable: app.availableActions.some(action => action.id === 'repair' && !action.disabled),
  }));
}

export type ManagedProject = ReturnType<typeof managedProjects>[number];

export function otherApplications(state?: ApplicationState | null) {
  return applications(state).filter(app => app.relationship === 'blocked' || app.relationship === 'recovery_required');
}

export function applicationStateUpdatedAt(state?: ApplicationState | null) {
  if (!state?.updatedAt) {
    return null;
  }
  const updatedAt = new Date(state.updatedAt);
  return Number.isNaN(updatedAt.getTime()) ? null : updatedAt;
}

export function applicationStateFreshness(
  state?: ApplicationState | null,
  options: { transportError?: unknown } = {},
): ApplicationStateFreshness {
  const lastSuccessfulUpdate = applicationStateUpdatedAt(state);
  const hasUsableData = Boolean(lastSuccessfulUpdate);
  const refreshStatus = state?.refreshStatus?.trim().toLowerCase() ?? '';
  const canonicalRefreshFailed = refreshStatus === 'error' || refreshStatus === 'failed' || Boolean(state?.lastError?.trim());
  const refreshStatusUnknown = Boolean(refreshStatus && !['idle', 'running', 'stale', 'error', 'failed'].includes(refreshStatus));
  const refreshFailed = canonicalRefreshFailed || Boolean(options.transportError);

  if (!hasUsableData) {
    return {
      hasUsableData: false,
      isCurrent: false,
      lastSuccessfulUpdate: null,
      phase: refreshFailed ? 'unavailable' : 'checking',
    };
  }

  if (refreshFailed || refreshStatusUnknown || state?.stale || refreshStatus === 'stale') {
    return {
      hasUsableData: true,
      isCurrent: false,
      lastSuccessfulUpdate,
      phase: refreshStatus === 'running' && !refreshFailed ? 'refreshing' : 'stale',
    };
  }

  if (refreshStatus === 'running') {
    return {
      hasUsableData: true,
      isCurrent: false,
      lastSuccessfulUpdate,
      phase: 'refreshing',
    };
  }

  return {
    hasUsableData: true,
    isCurrent: true,
    lastSuccessfulUpdate,
    phase: 'current',
  };
}

export function catalogAppIsManaged(state: ApplicationState | null | undefined, catalogAppId?: string | null) {
  return Boolean(catalogAppId && managedProjects(state).some(project => project.template === catalogAppId));
}
