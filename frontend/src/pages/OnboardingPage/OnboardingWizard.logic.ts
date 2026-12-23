import type { OnboardingState } from '@/types/system';
export type BackupPosture = 'routine' | 'external' | 'later';
export type PrivateAccessChoice = 'setup-now' | 'local-only' | 'already-connected';

export type OnboardingDraft = {
  automaticBackups: boolean;
  backupDestination: string;
  backupPosture: BackupPosture;
  deviceName: string;
  privateAccessChoice: PrivateAccessChoice;
  selectedApps: string[];
};

// Keep persisted checkpoints compatible with earlier appliances. The original
// Device through Apps steps are now a single Server form.
export const REVIEW_STEP = 5;

export function completedOnboardingSteps(connected: boolean) {
  return ['device', 'doctor', ...(connected ? ['tailscale'] : []), 'storage', 'backups', 'apps'];
}

export function validateServer(draft: OnboardingDraft): string | null {
  if (!draft.deviceName.trim()) return 'Give this device a name before continuing.';
  if (draft.backupPosture !== 'external') return null;
  const destination = draft.backupDestination.trim();
  if (!destination) return 'Choose a backup destination, or pick a different backup option.';
  if (!destination.startsWith('/')) return 'Backup destination must be an absolute path that starts with /.';
  if (destination === '/' || destination === '/tmp') return 'Choose a dedicated backup folder instead of a system or temporary folder.';
  return null;
}

export function cleanPrivateAccessChoice(value: string, tailscaleConnected: boolean): PrivateAccessChoice {
  if (value === 'setup-now' || value === 'local-only' || value === 'already-connected') return value;
  return tailscaleConnected ? 'already-connected' : 'local-only';
}

export function draftFromState(state: OnboardingState): OnboardingDraft {
  return {
    automaticBackups: state.automaticBackupsEnabled,
    backupDestination: state.backupPosture === 'external' ? state.backupDestination : '',
    backupPosture: state.backupPosture,
    deviceName: state.deviceName || 'Autark-OS',
    privateAccessChoice: cleanPrivateAccessChoice(state.privateAccessChoice, state.tailscaleConnected),
    selectedApps: state.recommendedApps,
  };
}
