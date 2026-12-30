import { Boxes, Code2, ExternalLink, FileCode2, Play, RotateCcw, Settings2, Square, Trash2 } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { apiErrorMessage } from '@/api/httpClient';
import { JobProgress } from '@/components/autark-os/JobProgress';
import { Button } from '@/components/ui/button';
import { showActionNotification } from '@/lib/actionNotifications';
import { useProjectAction } from '@/repositories/discoverRepository';
import { terminalJob, useAutarkOsJobsQuery } from '@/repositories/jobRepository';
import { projectStopped, projectUrl, type ProjectView } from '@/types/compose';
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
    mutation.mutate(
      { id: project.id, action },
      {
        onSuccess: () => {
          showActionNotification({
            ok: true,
            title: project.name,
            message: 'Project action queued. Follow progress in Activity.',
          });
        },
      },
    );
  }
  return { mutation, run };
}

const confirmations = {
  stop: 'The app will be unavailable until you start it again. Your saved files will stay here.',
  restart: 'Anyone using the app will be disconnected briefly.',
  remove:
    'Files outside saved folders will be lost. Starting the app again recreates it with its settings, private keys and saved folders.',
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
  const title = stopped
    ? 'This app is stopped'
    : !live
      ? project.status
      : !project.port
        ? 'Runs in the background'
        : url
          ? 'Available on your home network'
          : 'Only this server can open it';
  const hint = stopped
    ? 'Start it when you want to use it again.'
    : !live
      ? 'Check the service status below.'
      : !project.port
        ? 'This app has no web page.'
        : url
          ? 'Other devices on the same network can reach this app.'
          : 'To open it from your laptop or phone, change access when you review the settings.';
  return (
    <>
      {job && <JobProgress job={job} subjectLabel={project.name} compact className="bg-slate-900" />}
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
                {confirm === 'remove' ? 'Remove containers' : confirm === 'stop' ? 'Stop' : 'Restart'} · {project.name}?
              </h3>
              <p className="mt-2 text-[13px]">{confirmations[confirm]}</p>
              <div className="mt-4 flex flex-wrap gap-2">
                <Button variant="outline" onClick={() => setConfirm(undefined)}>
                  Cancel
                </Button>
                <Button
                  className={confirm === 'restart' ? 'project-primary' : stopStyle}
                  onClick={() => {
                    run(project, confirm);
                    setConfirm(undefined);
                  }}
                >
                  {confirm === 'remove' ? 'Confirm removal' : confirm === 'stop' ? 'Stop app' : 'Restart app'}
                </Button>
              </div>
            </>
          ) : (
            <>
              <h3 className="text-lg font-semibold">{title}</h3>
              <p className="mt-1 text-[13px] text-slate-700">{hint}</p>
              <div className="mt-4 flex flex-wrap gap-2">
                {stopped ? (
                  <StartProject start={() => run(project, 'start')} />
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
                        <Button className="project-primary" onClick={() => onEdit(false)}>
                          Change access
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
          <Button variant="outline" className="flex-1" onClick={() => onEdit(false)}>
            <Settings2 />
            Edit settings
          </Button>
          <Button variant="outline" className="flex-1" onClick={() => onEdit(true)}>
            <FileCode2 />
            Edit Compose
          </Button>
        </div>
      </fieldset>
      <div className="grid grid-cols-1 [&_details+details]:border-t-0">
        <ProjectDisclosure icon={Boxes} title="Services & storage">
          {project.services.map(service => (
            <p key={service}>{service}</p>
          ))}
          <p>{project.volumes.length ? 'Saved folders · ' + project.volumes.join(', ') : 'No saved folders'}</p>
          <p>Keep separate backups of your data and private keys.</p>
        </ProjectDisclosure>
        <ProjectDisclosure icon={Code2} title="Technical details">
          {project.port > 0 && (
            <p>
              Web address ·{' '}
              <code>
                http://{project.address}:{project.port}
              </code>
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
            className="ml-auto flex cursor-pointer items-center gap-1 text-red-700"
            disabled={mutation.isPending}
            onClick={() => setConfirm('remove')}
          >
            <Trash2 className="size-4" />
            Remove containers
          </button>
        )}
      </div>
    </>
  );
}
