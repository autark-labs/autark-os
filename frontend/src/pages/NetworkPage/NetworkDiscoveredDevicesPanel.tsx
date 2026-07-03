import { useEffect, useState } from 'react';
import { EyeOff, Pencil, Radar, ShieldCheck, Undo2 } from 'lucide-react';
import { ProjectDarkControlButton, ProjectPrimaryButton, ProjectWarningButton } from '@/components/primitives/ProjectButtons';
import { StatusPill } from '@/components/primitives/StatusPill';
import { Button } from '@/components/ui/button';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Textarea } from '@/components/ui/textarea';
import { cn } from '@/lib/utils';
import type { NetworkDeviceClaimRequest, NetworkDeviceRenameRequest, NetworkDiscoveredDevice } from '@/types/network';
import { EmptyState, NetworkInset, NetworkPanel } from './NetworkPage.shared';

type DeviceActionState =
  | { kind: 'claim'; device: NetworkDiscoveredDevice }
  | { kind: 'rename'; device: NetworkDiscoveredDevice }
  | null;

export function NetworkDiscoveredDevicesPanel({
  actionDeviceId,
  devices,
  ignoredDevices,
  onClaim,
  onIgnore,
  onRename,
  onUnignore,
}: {
  actionDeviceId: string | null;
  devices: NetworkDiscoveredDevice[];
  ignoredDevices: NetworkDiscoveredDevice[];
  onClaim: (deviceId: string, request: NetworkDeviceClaimRequest) => Promise<void>;
  onIgnore: (deviceId: string) => Promise<void>;
  onRename: (deviceId: string, request: NetworkDeviceRenameRequest) => Promise<void>;
  onUnignore: (deviceId: string) => Promise<void>;
}) {
  const [dialog, setDialog] = useState<DeviceActionState>(null);
  const claimedCount = devices.filter((device) => device.claimed).length;
  const foundCount = devices.filter((device) => !device.claimed).length;

  return (
    <NetworkPanel
      action={<StatusPill tone={foundCount > 0 ? 'warning' : 'success'}>{foundCount > 0 ? `${foundCount} to review` : 'Reviewed'}</StatusPill>}
      description="Project OS can remember devices you recognize and hide noise from this network view."
      title="Found on this network"
    >
      {devices.length === 0 && ignoredDevices.length === 0 ? (
        <EmptyState icon={Radar} text="Run a discovery scan to find devices on this network." title="No discovered devices yet" />
      ) : (
        <div className="grid gap-3">
          <div className="grid gap-3 md:grid-cols-3">
            <NetworkInset>
              <p className="text-xs font-black uppercase tracking-normal text-sky-100/50">Found</p>
              <p className="mt-1 text-2xl font-black text-white">{devices.length}</p>
            </NetworkInset>
            <NetworkInset>
              <p className="text-xs font-black uppercase tracking-normal text-sky-100/50">Claimed</p>
              <p className="mt-1 text-2xl font-black text-white">{claimedCount}</p>
            </NetworkInset>
            <NetworkInset>
              <p className="text-xs font-black uppercase tracking-normal text-sky-100/50">Hidden</p>
              <p className="mt-1 text-2xl font-black text-white">{ignoredDevices.length}</p>
            </NetworkInset>
          </div>

          {devices.map((device) => (
            <DiscoveredDeviceRow
              actionDeviceId={actionDeviceId}
              device={device}
              key={device.id}
              onClaim={() => setDialog({ kind: 'claim', device })}
              onIgnore={() => onIgnore(device.id)}
              onRename={() => setDialog({ kind: 'rename', device })}
            />
          ))}

          {ignoredDevices.length > 0 && (
            <div className="grid gap-2 border-t border-sky-400/20 pt-3">
              <p className="text-xs font-black uppercase tracking-normal text-sky-100/50">Hidden devices</p>
              {ignoredDevices.map((device) => (
                <NetworkInset className="flex items-center justify-between gap-3" key={device.id}>
                  <span className="min-w-0">
                    <span className="block truncate text-sm font-semibold text-slate-50">{device.displayName}</span>
                    <span className="block truncate text-xs text-sky-100/55">{device.primaryIp || device.hostname || 'No address recorded'}</span>
                  </span>
                  <ProjectDarkControlButton disabled={actionDeviceId === device.id} onClick={() => onUnignore(device.id)} size="sm" type="button">
                    <Undo2 className="size-4" />
                    Show
                  </ProjectDarkControlButton>
                </NetworkInset>
              ))}
            </div>
          )}
        </div>
      )}

      <DeviceIdentityDialog
        action={dialog}
        loading={Boolean(dialog && actionDeviceId === dialog.device.id)}
        onClose={() => setDialog(null)}
        onSubmit={async (request) => {
          if (!dialog) return;
          if (dialog.kind === 'claim') {
            await onClaim(dialog.device.id, request as NetworkDeviceClaimRequest);
          } else {
            await onRename(dialog.device.id, request as NetworkDeviceRenameRequest);
          }
          setDialog(null);
        }}
      />
    </NetworkPanel>
  );
}

function DiscoveredDeviceRow({
  actionDeviceId,
  device,
  onClaim,
  onIgnore,
  onRename,
}: {
  actionDeviceId: string | null;
  device: NetworkDiscoveredDevice;
  onClaim: () => void;
  onIgnore: () => void;
  onRename: () => void;
}) {
  const loading = actionDeviceId === device.id;
  const riskTone = device.replacementCandidate ? device.cloudDependencyRisk === 'HIGH' ? 'danger' : 'warning' : 'neutral';

  return (
    <NetworkInset className="grid gap-3 md:grid-cols-[minmax(0,1fr)_auto] md:items-center">
      <div className="flex min-w-0 gap-3">
        <span className={cn('grid size-10 shrink-0 place-items-center rounded-lg border', device.claimed ? 'border-emerald-400/35 bg-emerald-500/10 text-emerald-200' : 'border-orange-400/45 bg-orange-500/10 text-orange-200')}>
          {device.claimed ? <ShieldCheck className="size-5" /> : <Radar className="size-5" />}
        </span>
        <span className="min-w-0">
          <span className="flex flex-wrap items-center gap-2">
            <span className="truncate text-sm font-semibold text-slate-50">{device.displayName}</span>
            <StatusPill tone={device.claimed ? 'success' : 'warning'}>{device.claimed ? 'Claimed' : 'Review'}</StatusPill>
            {device.replacementCandidate && <StatusPill tone={riskTone}>{device.cloudDependencyRisk.toLowerCase()} cloud dependency</StatusPill>}
          </span>
          <span className="mt-1 block text-xs text-sky-100/60">
            {[device.brand || device.macVendor, device.deviceType, device.primaryIp || device.hostname].filter(Boolean).join(' / ') || 'Discovery evidence pending'}
          </span>
          {device.replacementSummary && <span className="mt-1 block text-xs text-orange-100/75">{device.replacementSummary}</span>}
        </span>
      </div>
      <div className="flex flex-wrap gap-2 md:justify-end">
        {device.claimed ? (
          <ProjectDarkControlButton disabled={loading} onClick={onRename} size="sm" type="button">
            <Pencil className="size-4" />
            Rename
          </ProjectDarkControlButton>
        ) : (
          <ProjectPrimaryButton disabled={loading} onClick={onClaim} size="sm" type="button">
            Claim
          </ProjectPrimaryButton>
        )}
        <ProjectWarningButton disabled={loading} onClick={onIgnore} size="sm" type="button">
          <EyeOff className="size-4" />
          Hide
        </ProjectWarningButton>
      </div>
    </NetworkInset>
  );
}

function DeviceIdentityDialog({
  action,
  loading,
  onClose,
  onSubmit,
}: {
  action: DeviceActionState;
  loading: boolean;
  onClose: () => void;
  onSubmit: (request: NetworkDeviceClaimRequest | NetworkDeviceRenameRequest) => Promise<void>;
}) {
  const [displayName, setDisplayName] = useState('');
  const [deviceType, setDeviceType] = useState('UNKNOWN');
  const [brand, setBrand] = useState('');
  const [notes, setNotes] = useState('');

  useEffect(() => {
    if (!action) return;
    setDisplayName(action.device.displayName || '');
    setDeviceType(action.device.deviceType || 'UNKNOWN');
    setBrand(action.device.brand || action.device.macVendor || '');
    setNotes(action.device.notes || '');
  }, [action]);

  return (
    <Dialog onOpenChange={(open) => !open && onClose()} open={Boolean(action)}>
      <DialogContent className="border-sky-400/25 bg-slate-950 text-slate-50 sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>{action?.kind === 'rename' ? 'Rename device' : 'Claim device'}</DialogTitle>
          <DialogDescription>
            Save the name and device type Project OS should show for this device.
          </DialogDescription>
        </DialogHeader>
        <div className="grid gap-4">
          <div className="grid gap-2">
            <Label htmlFor="device-display-name">Name</Label>
            <Input id="device-display-name" onChange={(event) => setDisplayName(event.target.value)} value={displayName} />
          </div>
          {action?.kind === 'claim' && (
            <div className="grid gap-2 md:grid-cols-2">
              <div className="grid gap-2">
                <Label htmlFor="device-type">Type</Label>
                <Input id="device-type" onChange={(event) => setDeviceType(event.target.value)} value={deviceType} />
              </div>
              <div className="grid gap-2">
                <Label htmlFor="device-brand">Brand</Label>
                <Input id="device-brand" onChange={(event) => setBrand(event.target.value)} value={brand} />
              </div>
            </div>
          )}
          <div className="grid gap-2">
            <Label htmlFor="device-notes">Notes</Label>
            <Textarea id="device-notes" onChange={(event) => setNotes(event.target.value)} value={notes} />
          </div>
        </div>
        <DialogFooter>
          <Button className="border-sky-400/30 bg-slate-900 text-sky-50 hover:bg-slate-800 hover:text-white" onClick={onClose} type="button" variant="outline">
            Cancel
          </Button>
          <ProjectPrimaryButton
            disabled={loading || !displayName.trim()}
            onClick={() => onSubmit(action?.kind === 'claim'
              ? { displayName, deviceType, brand, notes }
              : { displayName, notes })}
            type="button"
          >
            {action?.kind === 'rename' ? 'Save name' : 'Claim device'}
          </ProjectPrimaryButton>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
