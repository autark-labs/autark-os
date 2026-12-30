import { ChevronDown, Database, FileCode2, KeyRound, Network } from 'lucide-react';
import { ProjectDarkControlButton as Control } from '@/components/primitives/ProjectButtons';
import { Checkbox } from '@/components/ui/checkbox';
import type { ProjectReview as Review } from '@/types/compose';

type Props = {
  review: Review;
  editing: boolean;
  lan: boolean;
  trusted: boolean;
  pending: boolean;
  updating: boolean;
  setAccess: (lan: boolean) => void;
  setTrusted: (trust: boolean) => void;
  editYaml: () => void;
};

export function ProjectReview({ review, editing, lan, trusted, pending, updating, setAccess, setTrusted, editYaml }: Props) {
  const { plan, changes } = review;
  const persistent = plan.volumes.length > 0;
  return <>
    {editing && <div className="grid gap-1">
      <h3 className="font-semibold">Review changes</h3>
      {changes.map(change => <p key={change} className="break-words text-muted-foreground">{change}</p>)}
      <p className="text-muted-foreground">Back up first. Files outside persistent storage can be lost.</p>
    </div>}
    <div className="divide-y divide-border rounded-xl border border-border bg-background/40">
      <div className="flex gap-3 p-3 sm:p-4">
        <Database aria-hidden className="mt-0.5 size-4 shrink-0 text-app-accent" />
        <div>
          <h3 className="font-medium">{persistent ? editing ? 'Existing storage stays connected' : 'Persistent storage' : 'No persistent storage'}</h3>
          <p className="mt-1 text-xs leading-5 text-muted-foreground">{persistent
            ? 'Files in the app’s storage volumes survive container replacement.'
            : 'Files inside the container may be lost when it is replaced.'}</p>
        </div>
      </div>
      {plan.secrets.length > 0 && <div className="flex items-start gap-3 p-3 sm:p-4">
        <KeyRound aria-hidden className="mt-0.5 size-4 shrink-0 text-app-accent" />
        <span>{editing ? 'Autark will reuse the existing private keys.' : 'Autark generates and saves private keys for this app.'}</span>
      </div>}
      <div className="flex items-start gap-3 p-3 sm:p-4">
        <Network aria-hidden className="mt-0.5 size-4 shrink-0 text-app-accent" />
        {plan.port ? <div className="min-w-0 flex-1">
          <label className="flex cursor-pointer items-start justify-between gap-3 font-medium">
            Allow access from the local network
            <Checkbox className="mt-0.5 border-app-accent/60" aria-disabled={pending} checked={lan} onCheckedChange={v => { if (!pending) setAccess(v === true); }} />
          </label>
          <p className="mt-1 text-xs leading-5 text-muted-foreground">When enabled, other devices can connect over HTTP before you finish setup.</p>
          <p role="status" className="mt-1 min-h-10 break-words text-xs leading-5 tabular-nums text-app-accent min-[400px]:min-h-5">
            {updating ? 'Checking address…' : (lan ? 'Local network' : 'Server only') + ' · ' + plan.address + ':' + plan.port}
          </p>
        </div> : <p>No published port or browser link</p>}
      </div>
    </div>
    <details className="group">
      <summary className="flex cursor-pointer list-none items-center gap-2 font-medium">
        <ChevronDown className="size-4 group-open:rotate-180" />Technical details
        <span className="ml-auto text-xs text-muted-foreground">{plan.images.length} {plan.images.length === 1 ? 'service' : 'services'}</span>
      </summary>
      <div className="mt-3 grid min-w-0 grid-cols-1 gap-3 text-xs">
        {plan.images.map((image, i) => <code key={i} className="break-all">{image}</code>)}
        {persistent && <p className="break-words">Volumes · {plan.volumes.join(', ')}</p>}
        {!!plan.secrets.length && <p className="break-words">Generated keys · {plan.secrets.join(', ')}</p>}
        <pre className="max-h-64 overflow-auto rounded-lg bg-background p-3">{plan.yaml}</pre>
        <Control className="w-fit" disabled={pending} onClick={editYaml}><FileCode2 />Edit Compose</Control>
      </div>
    </details>
    <label className="flex cursor-pointer items-start gap-3 border-t border-border pt-4">
      <Checkbox className="mt-0.5 border-app-accent/60" disabled={pending} checked={trusted} onCheckedChange={v => setTrusted(v === true)} />
      <span>I trust these images and will handle setup and backups. Tags can change.</span>
    </label>
  </>;
}
