import type { OnboardingState } from '@/types/system';
export type PrivateAccessChoice = 'setup-now' | 'local-only' | 'already-connected';

export type OnboardingDraft = {
  deviceName: string;
  privateAccessChoice: PrivateAccessChoice;
};

// Keep persisted checkpoints compatible with earlier appliances. The original
// Device through Apps steps are now a single Server form.
export const REVIEW_STEP = 5;

export function completedOnboardingSteps(connected: boolean) {
  return ['device', 'doctor', ...(connected ? ['tailscale'] : []), 'storage', 'backups', 'apps'];
}

export function validateServer(draft: OnboardingDraft): string | null {
  if (!draft.deviceName.trim()) return 'Give this device a name before continuing.';
  return null;
}

export function cleanPrivateAccessChoice(value: string, tailscaleConnected: boolean): PrivateAccessChoice {
  if (value === 'setup-now' || value === 'local-only' || value === 'already-connected') return value;
  return tailscaleConnected ? 'already-connected' : 'local-only';
}

export function draftFromState(state: OnboardingState): OnboardingDraft {
  return {
    deviceName: state.deviceName || 'Autark-OS',
    privateAccessChoice: cleanPrivateAccessChoice(state.privateAccessChoice, state.tailscaleConnected),
  };
}
