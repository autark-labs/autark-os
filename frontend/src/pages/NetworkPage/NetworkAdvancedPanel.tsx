import { usePrivateAccessSetup } from '@/repositories/networkRepository';
import { ExternalLink, Settings2 } from 'lucide-react';
import { PageLoadError } from '@/components/autark-os/PageLoadError';
import { StatusBadge } from '@/components/autark-os/StatusBadge';
import { ProjectPrimaryButton } from '@/components/primitives/ProjectButtons';
import type { NetworkDiagnosticsReport, TailscaleStatus } from '@/types/network';
import { DiagnosticRow, InfoLine, NetworkPanel } from './NetworkPage.shared';

export function NetworkAdvancedPanel({
  diagnostics,
  tailscale,
}: {
  diagnostics: NetworkDiagnosticsReport | null;
  tailscale: TailscaleStatus | null;
}) {
  const connected = Boolean(tailscale?.connected);
  const privateSetupReady = connected && tailscale?.magicDnsReady === true && tailscale?.httpsReady === true;
  return (
    <div className="grid gap-5 xl:grid-cols-[minmax(0,1fr)_380px]">
      <NetworkPanel
        action={
            <StatusBadge tone={privateSetupReady ? 'success' : 'warning'}>
              {privateSetupReady ? 'Connected' : 'Setup needed'}
            </StatusBadge>
        }
        description={tailscale?.message || 'Checking Tailscale status.'}
        title="Tailscale setup"
      >
          {privateSetupReady ? (
            <div className="grid gap-3">
              <InfoLine label="Private DNS" value={tailscale?.dnsName || 'Using Tailscale IP'} />
              <p className="text-sm">Choose app access in the Matrix tab</p>
            </div>
          ) : (
            connected ? (
              <div className="grid gap-3 text-sm">
                <h3 className="font-bold">Finish private-link setup</h3>
                <p>This server is signed in. Check MagicDNS and HTTPS certificates in Tailscale, then return here to check again.</p>
                <ExternalSetupLink href="https://login.tailscale.com/admin/dns" label="DNS and HTTPS settings" />
              </div>
            ) : tailscale?.state === 'needs_approval' ? (
              <ExternalSetupLink href="https://login.tailscale.com/admin/machines" label="Approve this server" />
            ) : <OnboardingGuide installed={Boolean(tailscale?.installed)} />
          )}
      </NetworkPanel>

      <NetworkPanel
        description="Technical connection details for power users."
        title={(
          <span className="flex items-center gap-2">
            <Settings2 className="size-4 text-slate-400" />
            Advanced details
          </span>
        )}
      >
        <div className="grid gap-3 sm:grid-cols-2">
          <InfoLine label="State" value={tailscale?.state || 'Unknown'} />
          <InfoLine label="Login" value={tailscale?.loginName || 'Not signed in'} />
          <InfoLine label="DNS name" value={tailscale?.dnsName || 'Not assigned'} />
          <InfoLine label="Tailnet IPs" value={tailscale?.tailnetIps?.join(', ') || 'None'} />
          <InfoLine label="Tailnet name" value={tailscale?.tailnetName || 'Unavailable'} />
          <InfoLine label="Device" value={tailscale?.deviceName || 'Autark-OS'} />
        </div>
      </NetworkPanel>

      <NetworkPanel
        className="xl:col-span-2"
        description="Full network and app-link diagnostics."
        title="All checks"
      >
        <div className="grid gap-2 md:grid-cols-2">
          {(diagnostics?.checks || []).map((item) => <DiagnosticRow item={item} key={item.id} />)}
          {(diagnostics?.appChecks || []).map((item) => <DiagnosticRow item={item} key={item.id} />)}
          {!diagnostics && <p className="text-sm text-sky-100/70">No diagnostics are available yet.</p>}
        </div>
      </NetworkPanel>
    </div>
  );
}

function ExternalSetupLink({ href, label }: { href: string; label: string }) {
  return (
    <ProjectPrimaryButton asChild>
      <a href={href} rel="noreferrer" target="_blank">
        <ExternalLink data-icon="inline-start" />
        {label}
      </a>
    </ProjectPrimaryButton>
  );
}

function OnboardingGuide({ installed }: { installed: boolean }) {
  const { guide, busy, enable, failure } = usePrivateAccessSetup();
  if (busy) return <p role="status">Preparing Tailscale on this server. You can follow progress in Activity.</p>;
  if (guide.isPending) return <p role="status">Checking sign-in options…</p>;
  if (guide.isError) return <PageLoadError model={{ title: 'Connection guide unavailable', message: 'Check this server again.' }} onRetry={() => void guide.refetch()} />;
  const { headline, enrollmentUrl } = guide.data;
  return (
    <div className="grid gap-3 text-sm">
      <h3 className="font-bold">{headline}</h3>
      <p>After sign-in, Autark-OS automatically creates missing links for apps already set to private access. Your Tailscale rules control who can connect.</p>
      {enrollmentUrl ? (
        <>
          <p>Sign in and approve this server in the new tab. Return here to check the connection.</p>
          <ExternalSetupLink href={enrollmentUrl} label="Sign in to Tailscale" />
        </>
      ) : (
        <>
          <p>{installed ? 'Autark-OS will start Tailscale on this server.' : 'Autark-OS will add the official Tailscale package source, install Tailscale and start it on this server.'} It will start automatically after a restart.</p>
          {(enable.isError || failure) && <p role="alert">{enable.isError ? 'Check Activity for a running setup before trying again.' : failure}</p>}
          <ProjectPrimaryButton type="button" onClick={() => enable.mutate()}>
            {failure || enable.isError ? 'Try again' : 'Enable private access'}
          </ProjectPrimaryButton>
        </>
      )}
    </div>
  );
}
