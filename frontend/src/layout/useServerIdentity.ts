import { useQuery } from '@tanstack/react-query';
import { SystemAPIClient } from '@/api/SystemAPIClient';
import { useProjectSettings } from '@/contexts/ProjectSettingsContext';

export function useServerIdentity() {
  const { settings } = useProjectSettings();
  const version = useQuery({ queryKey: ['system', 'version'], queryFn: SystemAPIClient.version, staleTime: Infinity, retry: false });
  const setup = useQuery({ queryKey: ['system', 'setup-status'], queryFn: SystemAPIClient.setupStatus, staleTime: 30_000, retry: false });
  const ready = setup.data?.status === 'ready' || setup.data?.status === 'ready_with_notes';
  return {
    deviceName: settings?.deviceName || setup.data?.runAsUser || 'Autark-OS',
    versionLabel: version.data?.version ? 'v' + version.data.version : 'Version unknown',
    mode: !setup.data ? null : setup.data.devMode ? 'Development mode' : 'Autark-OS appliance',
    setupLabel: !setup.data ? (setup.isPending ? 'Checking setup' : 'Setup unavailable') : ready ? 'Ready for your apps' : 'Setup needs attention',
  };
}
