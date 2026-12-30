import { useEffect, useRef, useState } from 'react';
import { ExternalLink, FileCode2 } from 'lucide-react';
import { DisabledAction } from '@/components/autark-os/DisabledAction';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import { apiErrorMessage } from '@/api/httpClient';
import { JobProgress } from '@/components/autark-os/JobProgress';
import { ProjectIcon } from '@/components/autark-os/ProjectIcon';
import { ProjectDarkControlButton as Control, ProjectPrimaryButton as Primary } from '@/components/primitives/ProjectButtons';
import { Dialog, DialogClose, DialogContent, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { showActionNotification } from '@/lib/actionNotifications';
import { useProjectAction, useProjectPreview, useProjectSettings } from '@/repositories/discoverRepository';
import { useAutarkOsJobQuery } from '@/repositories/jobRepository';
import type { ProjectDraft, ProjectReview as Review, ProjectSettings, ProjectTemplate, ProjectView } from '@/types/compose';
import { ProjectEndpoint } from '@/components/autark-os/ComposeProjects';
import { ProjectForm } from './ProjectForm';
import { ProjectReview } from './ProjectReview';

type Props = {
  template?: ProjectTemplate;
  source?: 'image' | 'compose';
  close: () => void;
  installed?: ProjectSettings & { id: string };
};

export function EditProjectDialog({ project, ...props }: Props & { project: ProjectView }) {
  const settings = useProjectSettings(project.id);
  if (settings.data) return <ComposeDialog {...props} installed={{ ...settings.data, id: project.id }} />;
  return <Dialog open onOpenChange={open => { if (!open) props.close(); }}>
    <DialogContent>
      <DialogTitle>{project.name}</DialogTitle>
      <DialogDescription>{settings.error ? apiErrorMessage(settings.error) : 'Reading installed settings…'}</DialogDescription>
      {settings.error && <Control onClick={() => void settings.refetch()}>Try again</Control>}
    </DialogContent>
  </Dialog>;
}

export function ComposeDialog(props: Props) {
  return <Dialog open onOpenChange={open => { if (!open) props.close(); }}>
    <DialogContent className="max-h-[92dvh] min-w-0 grid-cols-1 grid-rows-[minmax(0,1fr)_auto] gap-0 overflow-hidden rounded-2xl bg-app-panel p-0 text-app-text sm:max-w-xl">
      <ProjectWorkflow {...props} />
    </DialogContent>
  </Dialog>;
}

function initialDraft({ installed, source, template }: Props): ProjectDraft {
  if (installed) return {
    projectId: installed.id, revision: installed.revision, name: installed.name,
    lan: installed.lan,
    ...(source === 'compose' ? { yaml: installed.yaml } : { hostPort: installed.port || undefined }),
  };
  if (template) return { template: template.id };
  return source === 'image' ? { image: '' } : { yaml: '' };
}

function ProjectWorkflow(props: Props) {
  const { template, installed, close } = props;
  const preview = useProjectPreview();
  const { freshness } = useApplicationStateRepository();
  const install = useProjectAction();
  const [draft, setDraft] = useState(() => initialDraft(props));
  const [review, setReview] = useState<Review>();
  const [trusted, setTrusted] = useState(false);
  const plan = review?.plan;
  const job = useAutarkOsJobQuery(install.data?.jobId ?? null);
  const fields = installed?.fields ?? template?.fields.filter(f => f.type !== 'secret') ?? [];
  const direct = !!draft.template && !fields.length;
  const automaticTemplate = direct ? draft.template : undefined;
  const { mutate: requestReview } = preview;
  const heading = useRef<HTMLSpanElement>(null);
  const stage = install.data ? 'Activity' : review || direct ? 'Review' : draft.yaml !== undefined ? 'Compose editor' : 'Settings';
  const title = plan?.name ?? installed?.name ?? template?.name ?? (draft.yaml !== undefined ? 'Compose editor' : 'Install from an image');

  useEffect(() => {
    if (automaticTemplate) requestReview({ template: automaticTemplate }, { onSuccess: setReview });
  }, [automaticTemplate, requestReview]);
  useEffect(() => { heading.current?.focus(); }, [stage]);

  function edit(next: ProjectDraft) {
    setTrusted(false);
    setDraft(next);
    setReview(undefined);
    preview.reset();
    install.reset();
  }

  function editYaml(result: Review) {
    edit({ projectId: draft.projectId, revision: draft.revision, name: result.plan.name, lan: draft.lan, yaml: result.editableYaml });
  }

  function access(lan: boolean) {
    const next = { ...draft, lan };
    install.reset();
    preview.mutate(next, { onSuccess: result => {
      setDraft(next);
      setReview(result);
    } });
  }

  const pending = preview.isPending || install.isPending;
  const lockReason = !freshness.isCurrent ? 'Refresh app information before proceeding.' : pending ? 'Wait for the current request.'
    : preview.error ? 'Review the network setting again before continuing.'
    : !trusted ? 'Confirm that you trust the images first.' : '';
  const error = preview.error || install.error;
  const alert = useRef<HTMLDivElement>(null);
  useEffect(() => { if (error) alert.current?.scrollIntoView({ block: 'nearest' }); }, [error]);
  const description = installed && review ? 'Redeploying starts the app and may briefly interrupt service.' : template?.description || (installed ? 'Change the installed settings or edit the Compose file directly.'
    : plan ? 'Review storage, network access and the images this app will run.' : 'Use images this server can pull. Keep credentials out of the editor.');
  const footer = 'flex flex-wrap items-center justify-end gap-2 border-t border-border bg-app-panel px-4 py-3 sm:px-6 sm:py-4';
  return <>
    <div className="min-h-0 overflow-y-auto overscroll-contain">
      <DialogHeader className="gap-2 border-b border-border bg-linear-to-br from-cyan-400/10 to-transparent p-4 sm:gap-3 sm:p-6">
        <div className="flex items-center gap-4 pr-6">
          <ProjectIcon template={template} />
          <div className="min-w-0">
            <p className="text-xs font-semibold tracking-wide text-app-accent">{[template?.category, template?.source, stage === title ? null : stage].filter(Boolean).join(' · ')}</p>
            <DialogTitle className="break-words text-2xl leading-tight font-semibold">
              <span ref={heading} tabIndex={-1} className="outline-none">{title}</span>
            </DialogTitle>
          </div>
        </div>
        <DialogDescription className="leading-relaxed text-app-text/80">{install.data
          ? 'You can close this window and follow progress in Activity.' : description}</DialogDescription>
        {!install.data && !installed && template?.guide && <a className="inline-flex w-fit items-center gap-1.5 text-xs font-semibold text-app-accent hover:underline" href={template.guide} rel="noopener noreferrer" target="_blank">Setup guide <ExternalLink className="size-3" /></a>}
      </DialogHeader>
      <div className="grid min-w-0 grid-cols-1 gap-4 p-4 sm:gap-5 sm:p-6">
        {install.data && plan ? <>
          <JobProgress job={job.data ?? install.data} subjectLabel={plan.name} />
          {job.error && <p role="alert">Progress unavailable. Check Activity.</p>}
          {job.data?.status === 'succeeded' && <ProjectEndpoint project={plan} />}
        </> : review ? <ProjectReview review={review} editing={!!installed}
          lan={!!(preview.isPending ? preview.variables?.lan : draft.lan)} trusted={trusted}
          pending={pending} updating={preview.isPending} setAccess={access} setTrusted={setTrusted} editYaml={() => editYaml(review)} />
          : direct && !error ? <div className="min-h-80 rounded-xl bg-background/40 p-4 text-muted-foreground" role="status">Preparing review…</div>
          : <form id="project-settings" autoComplete="off" onSubmit={event => {
            event.preventDefault();
            preview.mutate(draft, { onSuccess: setReview });
          }}>
            <fieldset disabled={pending} className="grid min-w-0 grid-cols-1 gap-4">
              <ProjectForm fields={fields} draft={draft} change={update => setDraft({ ...draft, ...update })} />
              {installed && draft.yaml === undefined && <Control type="button" className="w-fit" onClick={() => preview.mutate(draft, { onSuccess: editYaml })}><FileCode2 />Edit Compose</Control>}
            </fieldset>
          </form>}
        {error && <div ref={alert} role="alert" className="grid justify-items-start gap-2 text-app-status-warning-text">
          {apiErrorMessage(error)}
          {preview.error && review && <Control onClick={() => access(!!draft.lan)}>Retry current access</Control>}
        </div>}
      </div>
    </div>
    <div className={footer}>
      {install.data ? <DialogClose asChild><Primary size="lg">Done</Primary></DialogClose>
        : review && plan ? <>
          <Control size="lg" disabled={pending} onClick={() => direct ? close() : edit(draft)}>{direct ? 'Cancel' : 'Back'}</Control>
          <DisabledAction disabled={!!lockReason} reason={lockReason}>
            <Primary size="lg" className="min-w-28" disabled={!!lockReason} onClick={() => install.mutate({ reviewId: review.id, projectId: draft.projectId }, {
              onSuccess: () => showActionNotification({ ok: true, title: plan.name + ' queued', message: 'Follow progress in Activity.' }),
            })}>{install.isPending ? 'Queuing…' : installed ? 'Redeploy' : 'Install'}</Primary>
          </DisabledAction>
        </> : <>
          <Control size="lg" onClick={close}>Cancel</Control>
          <Primary size="lg" disabled={pending || (direct && !error)} type="submit" form="project-settings">{direct ? 'Retry' : 'Review'}</Primary>
        </>}
    </div>
  </>;
}
