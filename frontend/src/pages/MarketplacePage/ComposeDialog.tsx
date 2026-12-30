import { Checkbox } from '@/components/ui/checkbox';
import { useEffect, useRef, useState } from 'react';
import { ExternalLink, FileCode2 } from 'lucide-react';
import { DisabledAction } from '@/components/autark-os/DisabledAction';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import { apiErrorMessage } from '@/api/httpClient';
import { centerInDialog, ProjectDialogBody, ProjectDialogContent } from '@/components/autark-os/ProjectDialogContent';
import { ProjectIcon } from '@/components/autark-os/ProjectIcon';
import {
  ProjectDarkControlButton as Control,
  ProjectPrimaryButton as Primary,
} from '@/components/primitives/ProjectButtons';
import { Dialog, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { showActionNotification } from '@/lib/actionNotifications';
import {
  useImagePlatform,
  useProjectAction,
  useProjectPreview,
  useProjectSettings,
} from '@/repositories/discoverRepository';
import { downloadSize } from '@/types/compose';
import type {
  ProjectAudience,
  ProjectDraft,
  ProjectReview as Review,
  ProjectSettings,
  ProjectTemplate,
  ProjectView,
} from '@/types/compose';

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
  if (settings.data) return <ProjectWorkflow {...props} installed={{ ...settings.data, id: project.id }} />;
  return (
    <ProjectDialogBody>
      <DialogTitle>{project.name}</DialogTitle>
      <DialogDescription>
        {settings.error ? apiErrorMessage(settings.error) : 'Reading installed settings…'}
      </DialogDescription>
      {settings.error && <Control onClick={() => void settings.refetch()}>Try again</Control>}
    </ProjectDialogBody>
  );
}

export function ComposeDialog(props: Props) {
  return (
    <Dialog
      open
      onOpenChange={open => {
        if (!open) props.close();
      }}
    >
      <ProjectDialogContent>
        <ProjectWorkflow {...props} />
      </ProjectDialogContent>
    </Dialog>
  );
}

function initialDraft({ installed, source, template }: Props): ProjectDraft {
  if (installed)
    return {
      projectId: installed.id,
      revision: installed.revision,
      name: installed.name,
      lan: installed.lan,
      privateAccess: installed.privateAccess,
      ...(source === 'compose' || installed.ownerManaged
        ? { yaml: installed.yaml }
        : { hostPort: installed.port || undefined }),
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
  const platform = useImagePlatform(draft.image, review?.id);
  const checkingImage = !!draft.image && !!review && platform.isPending;
  const fields = installed?.fields ?? template?.fields.filter(f => f.type !== 'secret') ?? [];
  const direct = !!draft.template && !fields.length;
  const automaticTemplate = direct ? draft.template : undefined;
  const { mutate: requestReview } = preview;
  const heading = useRef<HTMLSpanElement>(null);
  const stage =
    review || direct
      ? installed
        ? 'Review changes'
        : 'Review installation'
      : draft.yaml !== undefined
        ? 'Compose editor'
        : 'Settings';
  const title =
    plan?.name ??
    installed?.name ??
    template?.name ??
    (draft.yaml !== undefined ? 'Compose editor' : 'Install from an image');

  useEffect(() => {
    if (automaticTemplate) requestReview({ template: automaticTemplate }, { onSuccess: setReview });
  }, [automaticTemplate, requestReview]);
  useEffect(() => {
    heading.current?.focus({ preventScroll: true });
    if (heading.current) centerInDialog(heading.current);
  }, [stage]);

  function edit(next: ProjectDraft) {
    setTrusted(false);
    setDraft(next);
    setReview(undefined);
    preview.reset();
    install.reset();
  }

  function editYaml(result: Review) {
    edit({
      projectId: draft.projectId,
      revision: draft.revision,
      name: result.plan.name,
      lan: draft.lan,
      privateAccess: draft.privateAccess,
      yaml: result.editableYaml,
    });
  }

  const selection = preview.isPending ? preview.variables : draft;
  const audience = selection?.privateAccess ? 'private' : selection?.lan ? 'lan' : 'server';
  function access(value: ProjectAudience) {
    const next = { ...draft, lan: value === 'lan', privateAccess: value === 'private' };
    install.reset();
    preview.mutate(next, {
      onSuccess: result => {
        setDraft(next);
        setReview(result);
      },
    });
  }

  const pending = preview.isPending || install.isPending;
  const lockReason = !freshness.isCurrent
    ? 'Refresh app information before proceeding.'
    : checkingImage
      ? 'Checking image compatibility…'
      : pending
        ? 'Wait for the current request.'
        : preview.error
          ? 'Review the network setting again before continuing.'
          : !trusted
            ? 'Confirm that you trust the images first.'
            : '';
  const error = preview.error || install.error;
  const alert = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (error && alert.current) centerInDialog(alert.current);
  }, [error]);
  const description = installed
    ? review
      ? 'Redeploying starts the app and may briefly interrupt service.'
      : 'Change your settings without replacing saved folders.'
    : template?.description ||
      (plan
        ? 'Review access and storage before installing.'
        : draft.image !== undefined
          ? 'Use the settings from the image documentation. Review checks this server first and may contact the image registry.'
          : 'Use images this server can pull. Keep credentials out of the editor.');
  return (
    <>
      <ProjectDialogBody>
        <DialogHeader className="gap-3">
          <div className="flex items-center gap-4 pr-6">
            <ProjectIcon template={template} name={installed?.name} className="size-14" />
            <div className="min-w-0">
              <p className="text-xs font-semibold tracking-wide text-app-accent">{stage}</p>
              <DialogTitle className="break-words text-2xl leading-tight font-semibold">
                <span ref={heading} tabIndex={-1} className="outline-none">
                  {title}
                </span>
              </DialogTitle>
            </div>
          </div>
          <DialogDescription className="leading-relaxed text-current/80">
            {description}{' '}
            {!installed && template?.guide && (
              <a
                className="inline-flex items-center gap-1 text-xs font-semibold text-app-accent hover:underline"
                href={template.guide}
                rel="noopener noreferrer"
                target="_blank"
              >
                Setup guide <ExternalLink className="size-3" />
              </a>
            )}
          </DialogDescription>
          {template && !installed && draft.template && (
            <dl className="grid grid-cols-3 divide-x divide-white/10 rounded-xl border border-white/10 bg-slate-950/20 py-2.5 text-center">
              <div>
                <dt className="text-xs text-slate-300">Est. download</dt>
                <dd className="font-semibold">{downloadSize(template.downloadBytes)}</dd>
              </div>
              <div>
                <dt className="text-xs text-slate-300">Source</dt>
                <dd className="font-semibold">{template.source || 'Bundled'}</dd>
              </div>
              <div>
                <dt className="text-xs text-slate-300">Category</dt>
                <dd className="font-semibold">{template.category}</dd>
              </div>
            </dl>
          )}
        </DialogHeader>
        {draft.yaml !== undefined && !installed?.ownerManaged && (
          <div className="project-decision">
            <h3 className="font-semibold">You’ll manage the Compose file</h3>
            <p className="mt-1 text-sm">
              After you {installed ? 'redeploy' : 'install'}, future changes use the Compose editor. The guided settings form
              will be unavailable. Autark still manages access, saved folders and generated keys.
            </p>
          </div>
        )}
        {review && draft.image && (
          <div className="project-decision grid gap-1 break-words" role="status">
            <b>{draft.image}</b>
            {checkingImage ? (
              <span>Checking image compatibility…</span>
            ) : platform.data?.status === 'mismatch' ? (
              <span>
                This image doesn’t list a build for {platform.data.host}. Go back and choose another tag unless you know it
                runs here.
              </span>
            ) : platform.data?.status === 'match' ? (
              <span>Image lists support for {platform.data.host}.</span>
            ) : (
              <span>Platform support is unknown. Check the image documentation before installing.</span>
            )}
          </div>
        )}
        {review ? (
          <ProjectReview
            review={review}
            editing={!!installed}
            audience={audience}
            pending={pending}
            updating={preview.isPending}
            setAccess={access}
            editYaml={() => editYaml(review)}
          />
        ) : direct && !error ? (
          <div className="min-h-80 rounded-xl bg-background/40 p-4 text-muted-foreground" role="status">
            Preparing review…
          </div>
        ) : (
          <form
            id="project-settings"
            autoComplete="off"
            onSubmit={event => {
              event.preventDefault();
              preview.mutate(draft, { onSuccess: setReview });
            }}
          >
            <fieldset disabled={pending} className="grid min-w-0 grid-cols-1 gap-4">
              <ProjectForm fields={fields} draft={draft} change={update => setDraft({ ...draft, ...update })} />
              {installed && draft.yaml === undefined && (
                <Control type="button" className="w-fit" onClick={() => preview.mutate(draft, { onSuccess: editYaml })}>
                  <FileCode2 />
                  Edit Compose
                </Control>
              )}
            </fieldset>
          </form>
        )}
        {error && (
          <div ref={alert} role="alert" className="grid justify-items-start gap-2 text-app-status-warning-text">
            {apiErrorMessage(error)}
            {preview.error && review && <Control onClick={() => access(audience)}>Retry current access</Control>}
          </div>
        )}
      </ProjectDialogBody>
      <footer className="flex flex-wrap items-center justify-end gap-2 border-t border-current/10">
        {review && (
          <label className="mb-2 flex w-full cursor-pointer items-start gap-3 text-[13px]">
            <Checkbox
              className="mt-0.5 border-app-accent/60"
              disabled={pending || checkingImage}
              checked={trusted}
              onCheckedChange={v => setTrusted(v === true)}
            />
            <span>
              {platform.data?.status === 'mismatch'
                ? 'I trust this image and understand it may not run on this server.'
                : plan?.ownerManaged
                  ? 'I trust this software and will manage its Compose file and backups.'
                  : 'I trust this software and will handle setup and backups.'}
            </span>
          </label>
        )}
        {review && plan ? (
          <>
            <Control size="lg" disabled={pending} onClick={() => (direct ? close() : edit(draft))}>
              {direct ? 'Cancel' : 'Back'}
            </Control>
            <DisabledAction disabled={!!lockReason} reason={lockReason}>
              <Primary
                size="lg"
                className="project-primary min-w-24"
                disabled={!!lockReason}
                onClick={() =>
                  install.mutate(
                    { reviewId: review.id, projectId: draft.projectId, manageYaml: plan.ownerManaged },
                    {
                      onSuccess: () => {
                        close();
                        if (installed)
                          showActionNotification({
                            ok: true,
                            title: plan.name + ' queued',
                            message: 'Follow progress in Activity.',
                          });
                      },
                    },
                  )
                }
              >
                {install.isPending ? 'Queuing…' : installed ? 'Redeploy' : 'Install'}
              </Primary>
            </DisabledAction>
          </>
        ) : (
          <>
            <Control size="lg" onClick={close}>
              Cancel
            </Control>
            <Primary
              className="project-primary"
              size="lg"
              disabled={pending || (direct && !error)}
              type="submit"
              form="project-settings"
            >
              {direct ? 'Retry' : 'Review'}
            </Primary>
          </>
        )}
      </footer>
    </>
  );
}
