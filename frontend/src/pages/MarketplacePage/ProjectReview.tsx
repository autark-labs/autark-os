import { Code2, Database, FileCode2, KeyRound, Server, Wifi } from 'lucide-react';
import { ProjectDarkControlButton as Control } from '@/components/primitives/ProjectButtons';
import { ProjectDisclosure } from '@/components/autark-os/ProjectDialogContent';
import type { ProjectReview as Review } from '@/types/compose';

type Props = {
  review: Review;
  editing: boolean;
  lan: boolean;
  pending: boolean;
  updating: boolean;
  setAccess: (lan: boolean) => void;
  editYaml: () => void;
};

export function ProjectReview({ review, editing, lan, pending, updating, setAccess, editYaml }: Props) {
  const { plan, changes } = review;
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
        <fieldset className="project-decision grid gap-2" aria-busy={updating}>
          <legend className="sr-only">Access</legend>
          <h3 className="mb-1 text-lg font-semibold">Where will you use {plan.name}?</h3>
          {[
            { allow: false, icon: Server, label: 'Only on this server', hint: 'You can’t open it from your laptop or phone.' },
            {
              allow: true,
              icon: Wifi,
              label: 'On my home network',
              hint: 'Everyone on this network can open the app, even during setup. The connection isn’t encrypted.',
            },
          ].map(({ allow, icon: Icon, label, hint }) => (
            <label
              key={label}
              className="flex cursor-pointer items-center gap-3 rounded-xl border border-slate-300 bg-white/50 p-3 has-checked:border-cyan-700 has-checked:bg-white"
            >
              <input
                className="size-4 shrink-0 accent-cyan-700 [color-scheme:light]"
                type="radio"
                name="access"
                checked={lan === allow}
                aria-disabled={pending}
                onChange={() => {
                  if (!pending) setAccess(allow);
                }}
              />
              <span className="grid gap-1">
                <b>{label}</b>
                <span className="text-xs text-slate-600">{hint}</span>
              </span>
              <Icon className="ml-auto hidden size-5 shrink-0 text-slate-600 sm:block" />
            </label>
          ))}
          <span role="status" className="sr-only">
            {updating ? 'Checking access…' : lan ? 'Home network' : 'Server only'}
          </span>
        </fieldset>
      ) : (
        <div className="project-decision">This app runs in the background. It has no web page.</div>
      )}
      <p className="flex gap-2 text-[13px]">
        <Database aria-hidden className="mt-0.5 size-4 shrink-0" />
        {persistent
          ? 'Updates keep files in saved folders. Keep a separate backup too.'
          : 'This app has no saved folder. Updating it may erase files stored inside it.'}
      </p>
      <ProjectDisclosure icon={Code2} title="Technical details">
        <div className="grid min-w-0 grid-cols-1 gap-3 text-xs">
          {!!plan.port && (
            <p>
              Web address ·{' '}
              <code>
                http://{plan.address}:{plan.port}
              </code>
            </p>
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
