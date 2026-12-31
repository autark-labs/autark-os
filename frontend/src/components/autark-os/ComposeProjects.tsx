import { Link } from 'react-router-dom';
import { accessDeepLinkForManagedApp } from '@/pages/NetworkPage/extensions/NetworkPage.deepLinks';
import { Boxes, Code2, ExternalLink, FileCode2, Play, RotateCcw, Settings2, Square, Trash2 } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { apiErrorMessage } from '@/api/httpClient';
import { JobProgress } from '@/components/autark-os/JobProgress';
import { Button } from '@/components/ui/button';
import { useProjectAction } from '@/repositories/discoverRepository';
import { terminalJob, useAutarkOsJobsQuery } from '@/repositories/jobRepository';
import { projectAudience, projectStopped, projectUrl, type ProjectView } from '@/types/compose';
import { ProjectBackup } from './ProjectBackup';
import { ProjectLogs } from './ProjectLogs';
import { centerInDialog, ProjectDisclosure } from './ProjectDialogContent';

type Lifecycle = 'start' | 'stop' | 'restart' | 'remove';
const startStyle = 'relative bg-emerald-700 text-white hover:bg-emerald-800';
const stopStyle = 'bg-red-600 text-white hover:bg-red-700';

export function StartProject({ start }: { start: () => void }) {
  return (
    <Button className={startStyle} onClick={start}>
      <Play />
      Start
    </Button>
  );
}

export function useLifecycleAction() {
  const mutation = useProjectAction();
  function run(project: ProjectView, action: Lifecycle) {
    mutation.mutate({ id: project.id, action });
  }
  return { mutation, run };
}

const confirmations = {
  stop: 'The app will be unavailable until you start it again. Your saved files will stay here.',
  restart: 'Anyone using the app will be disconnected briefly.',
  delete:
    'This stops the app and permanently deletes its containers, saved folders, settings and keys. Existing backups stay available. This cannot be undone.',
  remove:
    'Container-only files will be lost. Autark keeps settings, keys and saved folders for the next start. Permanently deleting volumes or keys separately can make recovery impossible.',
};

const actionLabels = {
  stop: 'Stop app',
  restart: 'Restart app',
  remove: 'Remove containers',
  delete: 'Delete app permanently',
};

export function ProjectControls({
  project,
  guide,
  onEdit,
}: {
  project: ProjectView;
  guide?: string;
  onEdit: (compose: boolean) => void;
}) {
  const [confirm, setConfirm] = useState<keyof typeof confirmations>();
  const { mutation, run } = useLifecycleAction();
  const jobs = useAutarkOsJobsQuery();
  const active = jobs.data?.find(j => j.subjectId === project.id && !terminalJob(j));
  const recent = jobs.data?.find(j => j.subjectId === project.id);
  const job = active ?? (recent?.status === 'failed' || recent?.jobId === mutation.data?.jobId ? recent : undefined);
  const stopped = projectStopped(project);
  const live = project.status === 'Running';
  const url = projectUrl(project);
  const lan = projectAudience(project) === 'Home network';
  const webAddress = project.privateAccess ? project.privateUrl : 'http://' + project.address + ':' + project.port;
  const decision = useRef<HTMLDivElement>(null);
  const error = useRef<HTMLParagraphElement>(null);
  useEffect(() => {
    if (confirm && decision.current) {
      decision.current.focus({ preventScroll: true });
      centerInDialog(decision.current);
    }
  }, [confirm]);
  useEffect(() => {
    if (mutation.error && error.current) centerInDialog(error.current);
  }, [mutation.error]);
  function connection() {
    if (stopped) return ['This app is stopped', project.accessIssue || 'Start it when you want to use it again.'];
    if (!live) return [project.status, 'Check Services & storage, then open Service logs for the affected service.'];
    if (project.accessIssue) return ['Check app access', project.accessIssue];
    if (!project.port)
      return [
        'Runs in the background',
        'No web page or external port. Only services inside the project can use its internal ports.',
      ];
    if (project.privateAccess)
      return url
        ? ['Private link ready', 'Use a device signed in to Tailscale with permission to reach this app.']
        : ['Private link unavailable', 'Check Tailscale in Access and restart this app.'];
    if (lan)
      return url
        ? ['On your home network', 'Use this link while connected to your home network.']
        : [
            'Can this device reach your home network?',
            'This app uses a different address from Autark. If you’re away or the server is in a virtual machine, try Tailscale instead.',
          ];
    return [
      'Only this server can open it',
      url ? 'The link works on this server.' : 'Change access to use the app from your phone or laptop.',
    ];
  }
  const [title, hint] = connection();
  return (
    <>
      {job && <JobProgress job={job} subjectLabel={project.name} compact />}
      {mutation.error && (
        <p ref={error} role="alert" className="text-red-800">
          {apiErrorMessage(mutation.error)}
        </p>
      )}
      <fieldset className="grid min-w-0 gap-4" disabled={mutation.isPending || !!active}>
        <div className="project-decision outline-none" ref={decision} tabIndex={-1}>
          {confirm ? (
            <>
              <h3 className="text-lg font-semibold">
                {actionLabels[confirm]} · {project.name}?
              </h3>
              <p className="mt-2 text-[13px]">{confirmations[confirm]}</p>
              <div className="mt-4 flex flex-wrap gap-2">
                <Button variant="outline" onClick={() => setConfirm(undefined)}>
                  Cancel
                </Button>
                <Button
                  className={confirm === 'restart' ? 'project-primary' : stopStyle}
                  onClick={() => {
                    if (confirm === 'delete') {
                      mutation.mutate({ id: project.id, action: 'delete', confirmed: true, name: project.name });
                    } else run(project, confirm);
                    setConfirm(undefined);
                  }}
                >
                  {confirm === 'remove' ? 'Confirm removal' : actionLabels[confirm]}
                </Button>
              </div>
            </>
          ) : (
            <>
              <h3 className="text-lg font-semibold">{title}</h3>
              <p className="mt-1 text-[13px] text-slate-700">{hint}</p>
              {live &&
                !project.port &&
                project.internalPorts?.map(endpoint => (
                  <code className="block break-all" key={endpoint}>
                    {endpoint}
                  </code>
                ))}
              {live && !url && lan && !project.accessIssue && (
                <a
                  className="mt-2 block break-all text-sm underline"
                  href={webAddress || undefined}
                  target="_blank"
                  rel="noopener noreferrer"
                >
                  Try home network link · {webAddress}
                </a>
              )}
              <div className="mt-4 flex flex-wrap gap-2">
                {stopped ? (
                  <>
                    <StartProject start={() => run(project, 'start')} />
                    {project.privateAccess && project.accessIssue && (
                      <Button variant="outline" onClick={() => run(project, 'stop')}>Retry link removal</Button>
                    )}
                  </>
                ) : (
                  <>
                    {live &&
                      !!project.port &&
                      (url ? (
                        <Button asChild className="project-primary">
                          <a target="_blank" rel="noopener noreferrer" href={url}>
                            Open app
                            <ExternalLink />
                          </a>
                        </Button>
                      ) : (
                        <Button className="project-primary" asChild>
                          <Link to={accessDeepLinkForManagedApp(project.id)}>Change access</Link>
                        </Button>
                      ))}
                    <Button variant="outline" onClick={() => setConfirm('restart')}>
                      <RotateCcw />
                      Restart
                    </Button>
                    <Button className={stopStyle} onClick={() => setConfirm('stop')}>
                      <Square />
                      Stop
                    </Button>
                  </>
                )}
              </div>
            </>
          )}
        </div>
        <div className="flex flex-wrap gap-2">
          {!project.ownerManaged && (
            <Button variant="outline" className="flex-1" onClick={() => onEdit(false)}>
              <Settings2 />
              Edit settings
            </Button>
          )}
          <Button variant="outline" className="flex-1" onClick={() => onEdit(true)}>
            <FileCode2 />
            Edit Compose
          </Button>
        </div>
        {project.ownerManaged && (
          <p className="text-sm text-slate-700">You manage the Compose file. Use Edit Compose for settings or Access to change who can connect.</p>
        )}
      </fieldset>
      <div className="grid grid-cols-1 [&_details+details]:border-t-0">
        <ProjectDisclosure icon={Boxes} title="Services & storage">
          {project.services.map(service => (
            <p key={service}>{service}</p>
          ))}
          <p>{project.volumes.length ? 'Saved folders · ' + project.volumes.join(', ') : 'No saved folders'}</p>
          <p>Keep separate backups of your data and private keys.</p>
        </ProjectDisclosure>
        <ProjectBackup key={'backup-' + project.id} project={project} busy={!!active || mutation.isPending} />
        <ProjectLogs key={project.id} id={project.id} services={project.logServices ?? []} />
        <ProjectDisclosure icon={Code2} title="Technical details">
          {project.port > 0 && webAddress && !project.accessIssue && (
            <p>
              Web address · <code>{webAddress}</code>
            </p>
          )}
          {project.images.map((image, i) => (
            <code key={i} className="break-all text-xs">
              {image}
            </code>
          ))}
        </ProjectDisclosure>
      </div>
      <div className="flex flex-wrap items-center gap-2 text-xs font-medium">
        {guide && (
          <a className="flex items-center gap-1 text-cyan-800" href={guide} rel="noopener noreferrer" target="_blank">
            Setup guide <ExternalLink className="size-3" />
          </a>
        )}
        {!!project.services.length && !confirm && !active && (
          <button
            className="ml-auto flex cursor-pointer items-center gap-1 text-slate-700"
            disabled={mutation.isPending}
            onClick={() => setConfirm('remove')}
          >
            <Trash2 className="size-4" />
            Remove containers
          </button>
        )}
        {!confirm && !active && (
          <button
            className="flex cursor-pointer items-center gap-1 text-red-700"
            disabled={mutation.isPending}
            onClick={() => setConfirm('delete')}
          >
            <Trash2 className="size-4" />
            Delete app permanently
          </button>
        )}
      </div>
    </>
  );
}
