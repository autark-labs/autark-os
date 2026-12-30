import { useState } from 'react';
import { apiErrorMessage } from '@/api/httpClient';
import { JobProgress } from '@/components/autark-os/JobProgress';
import { ProjectDarkControlButton as Control, ProjectOpenButton, ProjectWarningButton } from '@/components/primitives/ProjectButtons';
import { Dialog, DialogContent, DialogHeader, DialogTitle, DialogDescription, DialogTrigger } from '@/components/ui/dialog';
import { showActionNotification } from '@/lib/actionNotifications';
import { useApplicationStateRepository } from '@/repositories/applicationStateRepository';
import { useProjectAction } from '@/repositories/discoverRepository';
import { terminalJob, useAutarkOsJobsQuery } from '@/repositories/jobRepository';
import type { ProjectAction, ProjectView } from '@/types/compose';

export function ProjectEndpoint({ project }: { project: Pick<ProjectView, 'address' | 'port'> }) {
  if (!project.port) return <p>No published port or browser link</p>;
  if (project.address === '127.0.0.1') return <p>Server only · 127.0.0.1:{project.port}</p>;
  const url = 'http://' + project.address + ':' + project.port;
  return <div className="flex flex-wrap items-center gap-2">
    <ProjectOpenButton asChild><a target="_blank" rel="noopener noreferrer" href={url}>Open app</a></ProjectOpenButton>
    <span className="break-all text-xs">{url}</span>
  </div>;
}

function ProjectControls({ project }: { project: ProjectView }) {
  const [confirm, setConfirm] = useState(false);
  const mutation = useProjectAction();
  const jobs = useAutarkOsJobsQuery();
  const active = jobs.data?.find(j => j.subjectId === project.id && !terminalJob(j));
  const recent = jobs.data?.find(j => j.jobId === mutation.data?.jobId);
  const job = active ?? recent ?? mutation.data;
  function run(action: ProjectAction) {
    mutation.mutate(action, { onSuccess: () => {
      setConfirm(false);
      showActionNotification({ ok: true, title: project.name, message: 'Project action queued. Follow progress in Activity.' });
    } });
  }
  const id = project.id;
  const stopped = project.status === 'Stopped' || project.status === 'Not started';
  return <article className="grid min-w-0 gap-3 rounded-lg border border-border p-3">
    <h3 className="break-words font-medium">{project.name} · {project.status}</h3>
    <p className="break-words text-xs text-muted-foreground">{project.services.join(' / ')}</p>
    {job && <JobProgress job={job} subjectLabel={project.name} compact />}
    {project.status === 'Running' && <ProjectEndpoint project={project} />}
    {mutation.error && <p role="alert">{apiErrorMessage(mutation.error)}</p>}
    <fieldset disabled={mutation.isPending || !!active} className="flex min-w-0 flex-wrap gap-2">
      {confirm ? <>
        <p className="w-full">Remove containers? Files outside named volumes will be lost. Start recreates the project with the saved settings, secrets and volumes.</p>
        <Control onClick={() => setConfirm(false)}>Cancel</Control>
        <ProjectWarningButton onClick={() => run({ id, action: 'remove' })}>Confirm removal</ProjectWarningButton>
      </> : <>
        {stopped ? <Control onClick={() => run({ id, action: 'start' })}>Start</Control> : <>
          <Control onClick={() => run({ id, action: 'stop' })}>Stop</Control>
          <Control onClick={() => run({ id, action: 'restart' })}>Restart</Control>
        </>}
        {!!project.services.length && <Control onClick={() => setConfirm(true)}>Remove containers</Control>}
      </>}
    </fieldset>
  </article>;
}

export function ComposeProjects() {
  const state = useApplicationStateRepository();
  const projects = state.applicationState?.projects ?? [];
  if (!projects.length) return null;
  return <Dialog>
    <DialogTrigger asChild><Control>Projects ({projects.length})</Control></DialogTrigger>
    <DialogContent className="max-h-[90dvh] min-w-0 grid-cols-1 overflow-y-auto sm:max-w-xl">
      <DialogHeader>
        <DialogTitle>Compose projects</DialogTitle>
        <DialogDescription>Running describes the containers. Apps may still be starting or need initial setup. Keep your own backups.</DialogDescription>
      </DialogHeader>
      {state.applicationState?.stale && <p role="alert">Showing the last known service status.</p>}
      <Control disabled={state.isFetching} onClick={() => void state.refresh().catch(() => undefined)}>Refresh status</Control>
      {projects.map(project => <ProjectControls key={project.id} project={project} />)}
    </DialogContent>
  </Dialog>;
}
