import type { AppRuntimeView, AppTelemetry } from '@/types/app';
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

export function isManagedApplication(application: ApplicationView): application is ApplicationView & { runtime: AppRuntimeView } {
  return application.relationship === 'managed' && Boolean(application.runtime);
}

export function managedApplications(state?: ApplicationState | null) {
  return applications(state).filter(isManagedApplication);
}

export function applicationOpenUrl(application?: Pick<ApplicationView, 'availableActions'> | null): string | undefined {
  return application?.availableActions.find((action) => action.id === 'open' && action.kind === 'external' && !action.disabled)?.href || undefined;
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

export function telemetryByAppId(state?: ApplicationState | null): Record<string, AppTelemetry> {
  return Object.fromEntries(managedApplications(state).map(({ id, runtime }) => [id, runtime?.telemetry ?? unavailableTelemetry()]));
}

export function catalogAppIsManaged(state: ApplicationState | null | undefined, catalogAppId?: string | null) {
  return Boolean(catalogAppId && applications(state).some((application) => application.id === catalogAppId && isManagedApplication(application)));
}

function unavailableTelemetry(): AppTelemetry {
  return { cpuPercent: 'Unavailable', memoryUsage: 'Unavailable', memoryPercent: 'Unavailable', networkIo: 'Unavailable', blockIo: 'Unavailable', checkedAt: '' };
}
