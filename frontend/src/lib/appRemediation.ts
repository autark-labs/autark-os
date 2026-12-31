import type { AppReliabilityIssue } from '@/types/app';

type AppActionRemediation = { kind: 'app-action'; action: 'restart'; label: string };
type LinkRemediation = { kind: 'link'; to: string; label: string };

export type AppRemediation = {
  cause: 'private-access' | 'app-health';
  severity: 'warning' | 'critical';
  tone: 'amber' | 'red';
  title: string;
  summary: string;
  nextStep: string;
  safeAction: AppActionRemediation | LinkRemediation;
  checklist: string[];
};

export function buildAppRemediationFromIssue(issue: AppReliabilityIssue | null | undefined): AppRemediation | null {
  if (!issue) {
    return null;
  }
  const text = `${issue.status || ''} ${issue.message || ''} ${issue.detail || ''} ${issue.suggestedAction || ''}`.toLowerCase();
  if (text.includes('private') || text.includes('tailscale')) {
    return privateAccessRemediation({
      appId: issue.appId,
      summary: issue.detail || issue.message || 'Autark-OS could not verify this private Tailscale link.',
    });
  }
  return appHealthRemediation({
    appId: issue.appId,
    appName: issue.appName,
    summary: issue.detail || issue.message || 'The app is not reaching its expected healthy state.',
  });
}

/**
 * @param {{ summary: string }} input
 * @returns {AppRemediation}
 */
function privateAccessRemediation({ summary }: { appId?: string; summary: string }): AppRemediation {
  return {
    cause: 'private-access',
    severity: 'warning',
    tone: 'amber',
    title: 'Private access needs repair',
    summary,
    nextStep: 'Repair the private link from Access, then reopen this app from a private device.',
    safeAction: { kind: 'link', to: '/access', label: 'Open Access' },
    checklist: ['Tailscale must be connected.', 'This app should stay installed.', 'No app data is removed when repairing a private link.'],
  };
}

/**
 * @param {{ appId?: string, appName: string, summary: string }} input
 * @returns {AppRemediation}
 */
function appHealthRemediation({ appName, summary }: { appId?: string; appName: string; summary: string }): AppRemediation {
  return {
    cause: 'app-health',
    severity: 'critical',
    tone: 'red',
    title: `${appName} needs a guided fix`,
    summary,
    nextStep: 'Restart first. If it returns to this state, create a backup before reinstalling or resetting the app.',
    safeAction: { kind: 'app-action', action: 'restart', label: 'Restart app' },
    checklist: ['Check the latest failure reason below.', 'Let the restart finish before trying another fix.', 'Create a backup before reinstalling or resetting.'],
  };
}
