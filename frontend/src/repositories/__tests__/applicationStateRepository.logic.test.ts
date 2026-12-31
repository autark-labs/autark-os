import assert from 'node:assert/strict';
import { test } from 'vitest';
import {
  visibleInventory, applications, managedProjects, otherApplications, applicationStateFreshness, applicationStateUpdatedAt,
  catalogAppIsManaged, managedApplications, completeOperation,
} from '../applicationStateRepository.logic';
import type { AppRuntimeView } from '@/types/app';
import type { ApplicationState, ApplicationView } from '@/types/applicationState';

const updatedAt = '2026-06-21T12:00:00Z';

test('only registered projects with matching managed IDs are exposed to actions and catalog lookup', () => {
  const app = application('project-vault', 'managed', runtimeApp('project-vault'));
  const foreign = application('foreign', 'recovery_required', null);
  const mismatched = application('wrong', 'managed', runtimeApp('wrong'));
  foreign.project = app.project;
  mismatched.project = app.project;
  app.hiddenFromHome = true;
  const inventory = state({ applications: [app, foreign, mismatched] });
  assert.deepEqual(managedProjects(inventory).map(p => [p.id, p.hiddenFromHome]), [['project-vault', true]]);
  assert.deepEqual(otherApplications(inventory).map(a => a.id), ['foreign']);
  assert.equal(catalogAppIsManaged(inventory, 'vault'), true);
  assert.equal(catalogAppIsManaged(inventory, 'project-vault'), false);
});

test('managed actions honor the app operation, restart preference and current repair permission', () => {
  const app = application('vault', 'managed', runtimeApp('vault'));
  app.operation = { kind: 'backing_up', label: 'Creating backup' };
  app.availableActions = [{ ...app.primaryAction, id: 'repair', disabled: true }];
  const snapshot = state({ applications: [app] });
  const [busy] = managedProjects(snapshot);
  assert.equal(busy.activeOperation, 'Creating backup');
  assert.equal(busy.repairAvailable, false);
  assert.equal(busy.autoRepairEnabled, false);
  app.operation = { kind: 'failed', label: 'Backup failed' };
  app.availableActions[0].disabled = false;
  const [available] = managedProjects(snapshot);
  assert.equal(available.activeOperation, null);
  assert.equal(available.repairAvailable, true);
});

test('freshness distinguishes initial, current, refreshing, and failed snapshots', () => {
  assert.equal(applicationStateFreshness(state({ updatedAt: null, stale: true, refreshStatus: 'stale' })).phase, 'checking');
  assert.equal(applicationStateFreshness(state()).phase, 'current');
  assert.equal(applicationStateFreshness(state({ stale: true, refreshStatus: 'running' })).phase, 'refreshing');
  assert.equal(applicationStateFreshness(state({ updatedAt: null, stale: true, refreshStatus: 'error', lastError: 'failed' })).phase, 'unavailable');
  assert.equal(applicationStateUpdatedAt(state())?.getTime(), new Date(updatedAt).getTime());
});

test('complete jobs lock every managed project before the next inventory poll', () => {
  const app = application('project-vault', 'managed', runtimeApp('project-vault'));
  const job = { jobId: 'all', type: 'backup', status: 'running', subjectId: 'autark-all-projects', steps: [], createdAt: updatedAt, updatedAt };
  assert.equal(managedProjects(state({ applications: [app] }), completeOperation([job]))[0].activeOperation, 'Creating backup');
  assert.equal(completeOperation([{ ...job, type: 'backup_restore', status: 'queued' }]), 'Restoring');
  assert.equal(completeOperation([{ ...job, status: 'failed' }]), null);
  assert.equal(completeOperation([{ ...job, subjectId: app.id }]), null);
  assert.equal(completeOperation([{ ...job, steps: [{ id: 'delete-backup', status: 'running', label: '', message: '' }] }]), null);
});

test('all selectors read the same canonical application collection', () => {
  const canonical = state({ applications: [application('vaultwarden', 'managed', runtimeApp('vaultwarden')), application('jellyfin', 'blocked', null)] });
  assert.deepEqual(applications(canonical).map((app) => app.id), ['vaultwarden', 'jellyfin']);
  assert.deepEqual(managedApplications(canonical).map((app) => app.id), ['vaultwarden']);
  assert.equal(catalogAppIsManaged(canonical, 'vaultwarden'), true);
  assert.equal(catalogAppIsManaged(canonical, 'jellyfin'), false);
  assert.equal(managedApplications(canonical)[0].runtime?.healthSnapshot?.status, 'Ready');
  assert.equal(managedApplications(canonical)[0].runtime?.healthSnapshot?.localAccessStatus, 'reachable');
});

test('a runtime alone cannot confer ownership and missing runtime never grants controls', () => {
  const inventory = state({ applications: [
    application('foreign', 'blocked', runtimeApp('foreign')),
    application('recoverable', 'recovery_required', null),
    application('incomplete', 'managed', null),
    application('new', 'available', null),
  ] });
  assert.deepEqual(managedApplications(inventory), []);
  for (const app of inventory.applications) {
    assert.equal(catalogAppIsManaged(inventory, app.id), false);
  }
});

function state(overrides: Partial<ApplicationState> = {}): ApplicationState {
  return { applications: [], updatedAt, stale: false, refreshStatus: 'idle', refreshStartedAt: updatedAt, refreshCompletedAt: updatedAt, nextRefreshAt: '2026-06-21T12:00:10Z', lastError: null, ...overrides };
}

function application(id: string, relationship: ApplicationView['relationship'], runtime: AppRuntimeView | null): ApplicationView {
  return {
    id, name: id, category: 'Apps', image: '', summary: '', description: '', relationship, catalogAppId: id,
    appInstanceId: relationship === 'managed' ? id : '', operation: { kind: 'idle' }, issues: [],
    relationshipLabel: relationship === 'managed' ? 'Installed' : 'Blocked', relationshipDescription: '',
    statusTone: relationship === 'managed' ? 'success' : 'danger', cardTone: relationship === 'managed' ? 'success' : 'danger',
    primaryAction: { id: 'manage', label: 'Manage', kind: 'route', href: '/apps', method: null, disabled: false, reason: '' },
    availableActions: [], runtime, evidence: null,
    project: runtime ? { id, template: id.replace('project-', ''), name: id, status: 'Running', audience: 'none',
      accessRoute: null, address: '', port: 0, images: [], services: [], volumes: [] } : null,
  };
}

function runtimeApp(appId: string): AppRuntimeView {
  return {
    appId, appName: appId, category: 'Apps', description: '', version: '', image: '', state: 'ready', runtimePath: '', composeProject: '', accessUrl: `http://localhost/${appId}`,
    desiredAccess: null, observedAccess: { localUrl: `http://localhost/${appId}`, privateUrl: null, localPort: null, protocol: 'http', privateLinkStatus: 'not_configured', lastAccessCheckAt: null, lastSuccessfulAccessAt: null, lastRepairAttemptAt: null, lastRepairStatus: null },
    installedAt: updatedAt, lastBackup: 'Backups disabled', backupProtection: 'backup_disabled', settings: null,
    telemetry: { cpuPercent: '2%', memoryUsage: '128MiB / 1GiB', memoryPercent: '12%', networkIo: '0B / 0B', blockIo: '0B / 0B', checkedAt: updatedAt },
    healthSnapshot: { appId, status: 'Ready', message: 'Ready', detail: '', dockerStatus: 'Ready', localAccessStatus: 'reachable', privateAccessStatus: 'not_configured', startupGrace: false, checkedAt: updatedAt },
    usageGuide: null, setupGuide: null, appConfiguration: [], recentEvents: [],
  };
}

test('stale inventory retains the app without confirming the old backup drive', () => {
  const runtime = { ...runtimeApp('notes'), backupProtection: 'protected_by_restore_point' };
  const saved = state({ applications: [application('notes', 'managed', runtime)] });
  const stale = applicationStateFreshness(saved, { transportError: new Error('Offline') });
  assert.equal(visibleInventory(saved, stale.phase)?.applications[0].runtime?.backupProtection, 'backup_unknown');
  assert.equal(visibleInventory(saved, applicationStateFreshness(saved).phase), saved);
  assert.equal(runtime.backupProtection, 'protected_by_restore_point');
});
