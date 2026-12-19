import { useQuery } from '@tanstack/react-query';
import { SystemAPIClient } from '@/api/SystemAPIClient';
import type { SystemDoctorStatus, SystemSummary } from '@/types/system';

export const systemQueryKeys = {
  all: ['system'] as const,
  doctor: ['system', 'doctor'] as const,
  summary: ['system', 'summary'] as const,
};

export function useSystemSummaryQuery() {
  return useQuery<SystemSummary>({
    queryKey: systemQueryKeys.summary,
    queryFn: () => SystemAPIClient.summary(),
    refetchInterval: 30_000,
    staleTime: 30_000,
  });
}

export function useSystemDoctorQuery() {
  return useQuery<SystemDoctorStatus>({
    queryKey: systemQueryKeys.doctor,
    queryFn: () => SystemAPIClient.doctor(),
    refetchInterval: 15_000,
    refetchOnWindowFocus: true,
    staleTime: 15_000,
  });
}

export const diagnosticsOptions = {
  queryKey: ['system', 'diagnostics'] as const,
  queryFn: async () => {
    const [summary, setup] = await Promise.all([SystemAPIClient.supportSummary(), SystemAPIClient.setupStatus()]);
    return { summary, setup };
  },
  retry: false,
  staleTime: 10_000,
};
