import { useEffect, useRef, useState } from 'react';
import { DisabledAction } from '@/components/autark-os/DisabledAction';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import { apiErrorMessage } from '@/api/httpClient';
import { JobProgress } from '@/components/autark-os/JobProgress';
import { ProjectDarkControlButton as Control, ProjectPrimaryButton as Primary } from '@/components/primitives/ProjectButtons';
import { Checkbox } from '@/components/ui/checkbox';
import { Dialog, DialogClose, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { Textarea } from '@/components/ui/textarea';
import { showActionNotification } from '@/lib/actionNotifications';
import { useProjectAction, useProjectPreview } from '@/repositories/discoverRepository';
import { useAutarkOsJobQuery } from '@/repositories/jobRepository';
import type { ProjectDraft, ProjectField, ProjectTemplate } from '@/types/compose';
import { ProjectEndpoint } from '@/components/autark-os/ComposeProjects';

type Props = { template?: ProjectTemplate; source?: 'image' | 'compose'; close: () => void };

export function ComposeDialog(props: Props) {
  return <Dialog open onOpenChange={open => { if (!open) props.close(); }}>
    <DialogContent className="max-h-[90dvh] min-w-0 grid-cols-1 overflow-y-auto sm:max-w-xl">
      <CreateProject {...props} />
    </DialogContent>
  </Dialog>;
}

function Setting({ field, value, change }: { field: ProjectField; value: string; change: (value: string) => void }) {
  return <label className="grid min-w-0 gap-1">{field.label}
    {field.type === 'select'
      ? <select required={field.required} className="h-10 rounded-lg border border-input bg-popover px-2" value={value} onChange={e => change(e.target.value)}>
          <option value="">Choose an option</option>
          {field.options?.map(option => <option key={option}>{option}</option>)}
        </select>
      : <Input required={field.required} type={field.type} value={value} onChange={e => change(e.target.value)} />}
  </label>;
}

function CreateProject({ template: selected, source, close }: Props) {
  const preview = useProjectPreview();
  const { freshness } = useApplicationStateRepository();
  const install = useProjectAction();
  const [draft, setDraft] = useState<ProjectDraft>(() => selected ? { template: selected.id }
    : source === 'image' ? { image: '' } : { yaml: '' });
  const [trusted, setTrusted] = useState(false);
  const heading = useRef<HTMLSpanElement>(null);
  const template = draft.template ? selected : undefined;
  const review = preview.data;
  const plan = review?.plan;
  const job = useAutarkOsJobQuery(install.data?.jobId ?? null);
  const title = install.data ? plan?.name : plan ? 'Review ' + plan.name
    : draft?.template ? template?.name : draft?.yaml !== undefined ? 'Compose editor' : 'Install from an image';
  useEffect(() => { heading.current?.focus(); }, [title]);

  const change = (update: ProjectDraft) => setDraft({ ...draft, ...update });
  function edit(next: ProjectDraft) {
    setTrusted(false);
    setDraft(next);
    preview.reset();
    install.reset();
  }
  const fields = template?.fields.filter(f => f.type !== 'secret') ?? [];
  const opened = useRef(false);
  useEffect(() => {
    if (opened.current) return;
    opened.current = true;
    if (template && !fields.length) preview.mutate(draft);
  }, [draft, fields.length, preview, template]);
  const setting = (f: ProjectField) => <Setting field={f} key={f.key} value={draft?.values?.[f.key] ?? f.default ?? ''}
    change={value => change({ values: { ...draft?.values, [f.key]: value } })} />;
  const lockReason = !freshness.isCurrent ? 'Refresh app information before installing.' : !trusted ? 'Confirm that you trust the images first.' : install.isPending ? 'Queuing the installation.' : '';
  const error = preview.error || install.error;
  return <>
    <DialogHeader>
      <DialogTitle><span ref={heading} tabIndex={-1}>{title}</span></DialogTitle>
      <DialogDescription>{install.data ? 'You can close this window and follow progress in Activity. Manage the project in My Apps.'
        : template?.description || (plan ? 'Review the images, storage and access before installing.'
        : 'Use an image this server can pull. Keep credentials out of the editor.')}</DialogDescription>
    </DialogHeader>
    {template?.guide && <a className="w-fit text-primary underline underline-offset-4" href={template.guide} rel="noopener noreferrer" target="_blank">Setup guide ↗</a>}
    {install.data && plan ? <>
      <JobProgress job={job.data ?? install.data} subjectLabel={plan.name} />
      {job.error && <p role="alert">Progress unavailable. Check Activity.</p>}
      {job.data?.status === 'succeeded' && <ProjectEndpoint project={plan} />}
      <div className="flex flex-wrap justify-end gap-2">
        <DialogClose asChild><Primary>Done</Primary></DialogClose>
      </div>
    </> : review && plan ? <>
      <div className="grid gap-2 rounded-lg border border-border p-3">
        <p className="font-medium">{plan.images.length === 1 ? 'One service' : plan.images.length + ' services'}</p>
        {plan.images.map((image, i) => <code key={i} className="break-all text-xs">{image.split('@')[0]}</code>)}
        <p>{plan.volumes.length ? 'Persistent volumes · ' + plan.volumes.join(', ') : 'No persistent storage requested'}</p>
        {!!plan.secrets.length && <p className="break-words">Generated once and kept privately · {plan.secrets.join(', ')}</p>}
        {plan.port ? <>
          <label className="flex items-center gap-2">
            <Checkbox disabled={install.isPending} checked={!!draft.lan} onCheckedChange={value => {
              const next = { ...draft, lan: value === true };
              edit(next);
              preview.mutate(next);
            }} />Allow access from the local network
          </label>
          <p className="text-xs text-muted-foreground">{draft.lan ? 'Devices on the network can connect over HTTP, even before you create an account.' : 'Server only. Other devices cannot connect.'} {plan.address}:{plan.port}</p>
        </> : <p>No published port or browser link</p>}
      </div>
      <details>
        <summary className="cursor-pointer font-medium">View Compose</summary>
        <pre className="my-2 max-h-64 overflow-auto rounded-md bg-muted p-3 text-xs">{plan.yaml}</pre>
        <p className="mb-2 text-xs text-muted-foreground">Editing switches to manual configuration. The form will stop updating this file.</p>
        <Control disabled={install.isPending} onClick={() => edit({ name: plan.name, lan: draft.lan,
          yaml: review.editableYaml })}>Edit Compose</Control>
      </details>
      <label className="flex items-start gap-2">
        <Checkbox className="mt-0.5" disabled={install.isPending} checked={trusted} onCheckedChange={v => setTrusted(v === true)} />
        I trust these images and accept responsibility for setup and backups. Tags can change.
      </label>
      <div className="flex flex-wrap justify-end gap-2">
        <Control disabled={install.isPending} onClick={() => template && !fields.length ? close() : edit(draft)}>Back</Control>
        <DisabledAction disabled={!!lockReason} reason={lockReason}>
        <Primary disabled={!!lockReason} onClick={() => install.mutate({ reviewId: review.id }, {
          onSuccess: () => showActionNotification({ ok: true, title: plan.name + ' queued', message: 'Follow the installation in Activity.' }),
        })}>{install.isPending ? 'Queuing…' : 'Install'}</Primary>
        </DisabledAction>
      </div>
    </> : preview.isPending ? <p role="status">Preparing your review…</p> : <form className="grid min-w-0 gap-4" autoComplete="off" onSubmit={e => {
      e.preventDefault();
      setTrusted(false);
      preview.mutate(draft);
    }}>
      <fieldset disabled={preview.isPending} className="grid min-w-0 gap-3">
        {draft.template ? <>
          {fields.filter(f => !f.advanced).map(setting)}
          {fields.some(f => f.advanced) && <details>
            <summary className="cursor-pointer font-medium">Advanced settings</summary>
            <div className="mt-3 grid gap-3">{fields.filter(f => f.advanced).map(setting)}</div>
          </details>}
        </> : <>
          <label className="grid gap-1">Project name<Input required value={draft.name ?? ''} onChange={e => change({ name: e.target.value })} maxLength={70} /></label>
          {draft.yaml !== undefined ? <>
            <label className="grid min-w-0 gap-1">Compose YAML
              <Textarea className="max-h-80 min-h-56 font-mono" required spellCheck={false} maxLength={32768} value={draft.yaml} onChange={e => change({ yaml: e.target.value })}
                placeholder={'services:\n  web:\n    image: nginx:alpine\n    ports: ["80"]'} />
            </label>
            <p className="text-xs text-muted-foreground">Use images, named volumes, environment, restart policies, depends_on lists and one HTTP port. Choose network access at review. Host mounts and privileged options are blocked.</p>
          </> : <>
            <label className="grid gap-1">Image reference<Input required placeholder="nginx:alpine" value={draft.image} onChange={e => change({ image: e.target.value.trim() })} /></label>
            <label className="grid gap-1">Container HTTP port<Input type="number" min={1} max={65535} placeholder="Leave blank for no web access" value={draft.webPort ?? ''} onChange={e => change({ webPort: e.target.value ? Number(e.target.value) : undefined })} /></label>
            <label className="grid gap-1">Persistent folder inside the container<Input placeholder="Optional, e.g. /data" value={draft.folder ?? ''} onChange={e => change({ folder: e.target.value })} /></label>
            <label className="grid gap-1">Environment settings<Textarea placeholder="One KEY=value per line" value={draft.environment ?? ''} onChange={e => change({ environment: e.target.value })} /></label>
          </>}
          <p className="text-xs text-muted-foreground">Use <code>{'${KEY_NAME}'}</code> as a whole value for an automatically generated secret. Matching names share one value.</p>
        </>}
      </fieldset>
      <div className="flex flex-wrap justify-end gap-2">
        <Control type="button" onClick={close}>Cancel</Control>
        <Primary type="submit">Review</Primary>
      </div>
    </form>}
    {error && <p role="alert" className="text-app-status-warning-text">{apiErrorMessage(error)}</p>}
  </>;
}
