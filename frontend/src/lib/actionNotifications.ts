import { createElement } from 'react';
import { FeedbackIcon, ProgressDescription } from '@/components/autark-os/JobFeedback';
import { toast } from 'sonner';
import type { AutarkOsJob } from '@/types/jobs';
import type { AutarkOsAction } from '@/types/app';
import { actionNotificationFromError, actionNotificationFromJob, actionNotificationFromResult, notificationToastMethod, projectJobName } from './actionNotifications.logic';
import { setAutarkOsJobCache, terminalJob } from '@/repositories/jobRepository';
import { queryClient } from '@/repositories/queryClient';
import { adminSessionEnded } from './adminSecuritySession';

export type ActionNotificationResult = {
  persist?: boolean;
  ok?: boolean;
  severity?: string | null;
  title?: string | null;
  status?: string | null;
  message?: string | null;
  summary?: string | null;
};

export const ACTION_NOTIFICATION_EVENT = 'autark-os:action-notification';
export const OPEN_ACTIVITY_EVENT = 'autark-os:open-activity';
const resultToastId = 'autark-os-action-result';

export type ActionNotification = {
  persist?: boolean;
  severity: string;
  title: string;
  message?: string;
  sticky: boolean;
};
export type NotificationReceipt = ActionNotification & { id: string; occurredAt: string; jobId?: string; nextAction?: AutarkOsAction | null };

export function showActionNotification(result: ActionNotificationResult, fallbackTitle = 'Action finished') {
  if ('jobId' in result && typeof result.jobId === 'string') return showJobNotification(result as AutarkOsJob);
  return showNotification({ ...actionNotificationFromResult(result, fallbackTitle), persist: result.persist });
}

export function showActionErrorNotification(error: unknown, fallbackTitle = 'Action failed') {
  return showNotification(actionNotificationFromError(error, fallbackTitle));
}

export function showJobNotification(job: AutarkOsJob) {
  if (adminSessionEnded()) return actionNotificationFromJob(job);
  setAutarkOsJobCache(queryClient, job);
  return showNotification(actionNotificationFromJob(job), job.jobId, !terminalJob(job));
}

export function showProjectProgress(job: AutarkOsJob, queued: number, paused: boolean) {
  const running = job.status === 'running' && !paused;
  const result = actionNotificationFromJob(job);
  const label = job.type === 'install_app' ? 'Installation of ' + (projectJobName(job) || 'app') : result.title;
  return showNotification(paused
    ? { ...result, title: 'Progress unavailable', message: 'Waiting for a status update.' }
    : result, job.jobId, true, {
    tone: paused ? 'info' : job.status,
    label: running ? label : undefined,
    queued,
  });
}

export function openInstallActivity() {
  window.dispatchEvent(new CustomEvent(OPEN_ACTIVITY_EVENT, { detail: { tab: 'now' } }));
}

export function dismissActionPopup() { toast.dismiss(resultToastId); }

export function createNotificationReceipt(notification: ActionNotification, jobId?: string): NotificationReceipt {
  return {
    // getRandomValues also works on plain HTTP home-network connections.
    id: Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) => byte.toString(16).padStart(2, '0')).join(''),
    occurredAt: new Date().toISOString(),
    jobId,
    ...notification,
    severity: notificationToastMethod(notification.severity),
  };
}

function showNotification(notification: ActionNotification, jobId?: string, activeJob = false,
  progress?: { tone: string; label?: string; queued: number }) {
  // Late completions from the previous session must not expose app details on
  // the login screen. Session feedback itself explicitly opts out of history.
  if (adminSessionEnded() && notification.persist !== false) return notification;
  const method = notificationToastMethod(notification.severity);
  toast[method](notification.title, {
    id: resultToastId,
    icon: progress ? createElement(FeedbackIcon, { tone: progress.tone }) : undefined,
    description: progress
      ? createElement(ProgressDescription, { ...progress, message: notification.message })
      : notification.message ? createElement('span', { className: 'line-clamp-2' }, notification.message) : undefined,
    duration: notification.sticky || progress ? Infinity : undefined,
    action: notification.persist === false ? undefined : {
      label: 'Details',
      onClick: (event) => {
        // Finish Sonner's focus restoration before Radix opens and takes focus.
        event.currentTarget.blur();
        window.dispatchEvent(new CustomEvent(OPEN_ACTIVITY_EVENT, { detail: { tab: activeJob ? 'now' : 'history' } }));
      },
    },
  });
  if (typeof window !== 'undefined') {
    window.dispatchEvent(new CustomEvent(ACTION_NOTIFICATION_EVENT, {
      detail: createNotificationReceipt(notification, jobId),
    }));
  }
  return notification;
}
