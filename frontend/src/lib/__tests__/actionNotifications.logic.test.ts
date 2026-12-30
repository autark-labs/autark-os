import assert from 'node:assert/strict';
import { AxiosError, AxiosHeaders } from 'axios';
import { test } from 'vitest';
import { actionNotificationFromError, actionNotificationFromJob, actionNotificationFromResult, notificationToastMethod } from '../actionNotifications.logic';

test('job conflicts retain the actionable server message instead of a generic HTTP error', () => {
  const message = 'Another operation is already running: Restart app. This request was not started. Wait for that operation to finish, then try again.';
  const error = new AxiosError('Request failed with status code 409', 'ERR_BAD_REQUEST', undefined, undefined, {
    status: 409, statusText: 'Conflict', headers: {}, config: { headers: new AxiosHeaders() },
    data: { code: 'job_conflict', message, activeJobId: 'job_existing', activeJobType: 'restart_app' },
  });
  const notification = actionNotificationFromError(error, 'Backup could not start');
  assert.equal(notification.message, message);
  assert.equal(notification.sticky, true);
  assert.equal(notification.severity, 'error');
});

test('maps completed app action results to concise success notifications', () => {
  const notification = actionNotificationFromResult({
    action: 'restart',
    status: 'completed',
    message: 'Vaultwarden restarted.',
  }, 'App action finished');

  assert.equal(notification.severity, 'success');
  assert.equal(notification.title, 'App action finished');
  assert.equal(notification.message, 'Vaultwarden restarted.');
  assert.equal(notification.sticky, false);
});

test('maps skipped app action results to info notifications', () => {
  const notification = actionNotificationFromResult({
    action: 'repair',
    status: 'skipped',
    message: 'Vaultwarden already looks ready. No repair was needed.',
  }, 'Repair finished');

  assert.equal(notification.severity, 'info');
  assert.equal(notification.title, 'Repair finished');
  assert.equal(notification.sticky, false);
});

test('maps warning action results to sticky warning notifications', () => {
  const notification = actionNotificationFromResult({
    ok: false,
    severity: 'warning',
    title: 'Confirmation required',
    message: 'Type the confirmation text exactly before Autark-OS takes control.',
  }, 'Service action finished');

  assert.equal(notification.severity, 'warning');
  assert.equal(notification.title, 'Confirmation required');
  assert.equal(notification.sticky, true);
});

test('maps failed action results to sticky error notifications', () => {
  const notification = actionNotificationFromResult({
    action: 'restart',
    status: 'failed',
    message: 'Vaultwarden could not restart because Docker is unavailable.',
  }, 'App action failed');

  assert.equal(notification.severity, 'error');
  assert.equal(notification.title, 'App action failed');
  assert.equal(notification.sticky, true);
});

test('maps severities to sonner toast methods', () => {
  assert.equal(notificationToastMethod('success'), 'success');
  assert.equal(notificationToastMethod('info'), 'info');
  assert.equal(notificationToastMethod('warning'), 'warning');
  assert.equal(notificationToastMethod('error'), 'error');
  assert.equal(notificationToastMethod('critical'), 'error');
});

test('maps running backup jobs to non-sticky progress notifications', () => {
  const notification = actionNotificationFromJob({
    jobId: 'job-1',
    type: 'backup',
    subjectId: 'vaultwarden',
    status: 'running',
    currentStep: 'archive',
    steps: [{ id: 'archive', label: 'Archive app data', status: 'running', message: 'Archiving Vaultwarden data.' }],
  });

  assert.equal(notification.severity, 'info');
  assert.equal(notification.title, 'Backup started');
  assert.equal(notification.message, 'Archiving Vaultwarden data.');
  assert.equal(notification.sticky, false);
});

test('maps queued installs to honest waiting notifications', () => {
  const notification = actionNotificationFromJob({
    jobId: 'job-install',
    type: 'install_app',
    subjectId: 'jellyfin',
    status: 'queued',
    currentStep: 'start_app',
    steps: [{ id: 'start_app', label: 'Starting Jellyfin', status: 'pending', message: '' }],
  });

  assert.equal(notification.severity, 'info');
  assert.equal(notification.title, 'Install queued');
  assert.equal(notification.message, 'jellyfin is waiting to install. Autark-OS installs one app at a time to keep its network setup safe.');
  assert.equal(notification.sticky, false);
});

test('maps succeeded backup jobs to concise success notifications', () => {
  const notification = actionNotificationFromJob({
    jobId: 'job-2',
    type: 'backup_restore',
    subjectId: 'vaultwarden',
    status: 'succeeded',
    steps: [],
  });

  assert.equal(notification.severity, 'success');
  assert.equal(notification.title, 'Restore completed');
  assert.equal(notification.sticky, false);
});

test('maps failed backup jobs to sticky user-actionable errors', () => {
  const notification = actionNotificationFromJob({
    jobId: 'job-3',
    type: 'backup_verify',
    subjectId: 'vaultwarden',
    status: 'failed',
    steps: [],
    error: { message: 'Restore point archive is missing.', code: 'missing_archive', advancedDetails: {} },
  });

  assert.equal(notification.severity, 'error');
  assert.equal(notification.title, 'Backup verification failed');
  assert.equal(notification.message, 'Restore point archive is missing.');
  assert.equal(notification.sticky, true);
});


test('maps thrown errors to sticky action notifications', () => {
  const notification = actionNotificationFromError(new Error('Docker is not running.'), 'App action failed');

  assert.equal(notification.severity, 'error');
  assert.equal(notification.title, 'App action failed');
  assert.equal(notification.message, 'Docker is not running.');
  assert.equal(notification.sticky, true);
});

test('terminal jobs never describe an operation as still running', () => {
  assert.equal(actionNotificationFromJob({ type: 'install_app', status: 'cancelled' }).title, 'Install cancelled');
  assert.equal(actionNotificationFromJob({ type: 'install_app', status: 'succeeded', subjectId: 'syncthing' }).message, 'Install for syncthing completed.');
});

test('project jobs use the same readable app name across phases and keep opaque IDs out of messages', () => {
  const job = { subjectId: 'project-abcdef', type: 'install_app', steps: [{ label: 'Install Family Photos' }] };
  assert.equal(actionNotificationFromJob({ ...job, status: 'running' }).title, 'Installing Family Photos');
  assert.equal(actionNotificationFromJob({ ...job, status: 'succeeded' }).title, 'Family Photos installed');
  const failed = actionNotificationFromJob({ ...job, steps: [{ label: 'Compose' }], status: 'failed', error: { message: 'Port already in use.' } });
  assert.equal(failed.message, 'Port already in use.');
  assert.equal(failed.sticky, true);
  assert.doesNotMatch(failed.title, /project-|Compose/);
  assert.equal(actionNotificationFromJob({ ...job, type: 'stop_app', steps: [{ label: 'stop Family Photos' }], status: 'succeeded' }).title, 'Family Photos stopped');
});
