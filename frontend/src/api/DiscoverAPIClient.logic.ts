import type { DiscoverInstallRequestOptions } from '@/types/discover';

export function buildDiscoverInstallRequest(
  answers: Record<string, unknown> = {},
  options: DiscoverInstallRequestOptions,
) {
  return {
    answers,
    planId: options.planId,
    ...(options.communityAcknowledged ? { communityAcknowledged: true } : {}),
    ...(options.duplicateAcknowledged ? { duplicateAcknowledged: true } : {}),
  };
}
