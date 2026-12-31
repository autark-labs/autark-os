import { Code2, Database, FileCode2, KeyRound, LockKeyhole, Network, Server, Wifi } from 'lucide-react';
import { ProjectDarkControlButton as Control } from '@/components/primitives/ProjectButtons';
import { ProjectDisclosure } from '@/components/autark-os/ProjectDialogContent';
import { useTailscaleStatusQuery } from '@/repositories/networkRepository';
import type { ProjectAudience, ProjectReview as Review } from '@/types/compose';

const accessOptions = {
  server: { label: 'This server', icon: Server, hint: 'Only this server can open it. You won’t have access from your laptop or phone.' },
  lan: { label: 'Home network', icon: Wifi, hint: 'Anyone on your home network can reach the setup page. The connection is unencrypted.' },
  private: { label: 'Tailscale', icon: LockKeyhole, hint: 'Only devices allowed by your Tailscale rules can open it, including during setup.' },
  both: { label: 'Both', icon: Network, hint: 'Everyone on your home network can use HTTP. Devices allowed by Tailscale can use HTTPS.' },
};

type Props = {
  review: Review;
  editing: boolean;
  audience: ProjectAudience;
  pending: boolean;
  updating: boolean;
  setAccess: (audience: ProjectAudience) => void;
  editYaml: () => void;
};

export function ProjectReview({ review, editing, audience, pending, updating, setAccess, editYaml }: Props) {
  const { plan, changes } = review;
  const { data: tailscale } = useTailscaleStatusQuery();
  const ready = tailscale?.connected && tailscale.magicDnsReady && tailscale.httpsReady;
  const persistent = plan.volumes.length > 0;
  return (
    <>
      {editing && (
        <div className="grid gap-1">
          <h3 className="font-semibold">Review changes</h3>
          {changes.map(change => (
            <p key={change} className="break-words text-muted-foreground">
              {change}
            </p>
          ))}
          <p className="text-muted-foreground">Back up first. Files outside persistent storage can be lost.</p>
        </div>
      )}
      {plan.port ? (
        <fieldset className="project-decision project-access" aria-busy={updating}>
          <legend className="sr-only">Who can open {plan.name}?</legend>
          <h3 aria-hidden className="font-semibold">Who can open {plan.name}?</h3>
          <div className="access-options">
            {(Object.keys(accessOptions) as ProjectAudience[]).map(value => {
              const { label, icon: Icon } = accessOptions[value];
              const disabled = (value === 'private' || value === 'both') && !ready;
              return (
                <label key={value}>
                  <input
                    type="radio"
                    name="access"
                    checked={audience === value}
                    disabled={disabled}
                    aria-disabled={disabled || pending}
                    aria-describedby="access-hint"
                    onChange={() => {
                      if (!pending) setAccess(value);
                    }}
                  />
                  <Icon aria-hidden />
                  {label}
                </label>
              );
            })}
          </div>
          <p id="access-hint" role="status" className="text-[13px] leading-5 text-slate-700">
            {(audience === 'private' || audience === 'both') && !ready
              ? 'Tailscale needs a connection, MagicDNS and HTTPS on this server.'
              : accessOptions[audience].hint}
            {updating && <span className="sr-only"> Checking access…</span>}
          </p>
          {!ready && (
            <a className="text-xs font-medium underline underline-offset-2" href="/access?tab=advanced" target="_blank" rel="noopener noreferrer">
              Set up Tailscale in Access ↗
            </a>
          )}
        </fieldset>
      ) : (
        <div className="project-decision">This app has no web page. No port will be shared outside the project.</div>
      )}
      <p className="flex gap-2 text-[13px]">
        <Database aria-hidden className="mt-0.5 size-4 shrink-0" />
        {persistent
          ? 'Updates keep your saved folders. You can back up this app in My Apps.'
          : 'This app has no saved folders. Updating it can erase files stored inside the app.'}
      </p>
      <ProjectDisclosure icon={Code2} title="Technical details">
        <div className="grid min-w-0 grid-cols-1 gap-3 text-xs">
          {plan.privateUrl && <p>Tailscale · <code>{plan.privateUrl}</code></p>}
          {!!plan.port && audience !== 'private' && (
            <p>{audience === 'server' ? 'This server' : 'Home network'} · <code>{plan.address}</code> · Port {plan.port}</p>
          )}
          {plan.secrets.length > 0 && (
            <p className="flex gap-2">
              <KeyRound className="size-4" />
              {editing ? 'Autark reuses your private keys.' : 'Autark creates and saves the private keys.'}
            </p>
          )}
          {plan.images.map((image, i) => (
            <code key={i} className="break-all">
              {image}
            </code>
          ))}
          {persistent && <p className="break-words">Volumes · {plan.volumes.join(', ')}</p>}
          {!!plan.secrets.length && <p className="break-words">Generated keys · {plan.secrets.join(', ')}</p>}
          <pre className="max-h-64 overflow-auto rounded-lg bg-slate-950 p-3 text-slate-100">{plan.yaml}</pre>
          <Control className="w-fit" disabled={pending} onClick={editYaml}>
            <FileCode2 />
            Edit Compose
          </Control>
        </div>
      </ProjectDisclosure>
    </>
  );
}
