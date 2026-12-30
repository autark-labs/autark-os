import { FileCode2, Settings } from 'lucide-react';
import { useState } from 'react';
import { apiErrorMessage } from '@/api/httpClient';
import { JobProgress } from '@/components/autark-os/JobProgress';
import { ProjectDarkControlButton as Control, ProjectOpenButton, ProjectWarningButton } from '@/components/primitives/ProjectButtons';
import { showActionNotification } from '@/lib/actionNotifications';
import { useProjectAction } from '@/repositories/discoverRepository';
import { terminalJob, useAutarkOsJobsQuery } from '@/repositories/jobRepository';
import { projectUrl, type ProjectAction, type ProjectView } from '@/types/compose';

export function ProjectEndpoint({ project }: { project: Pick<ProjectView, 'address' | 'port'> }) {
  if (!project.port) return <p>No published port or browser link</p>;
  const url = projectUrl(project);
  if (!url) return <p>Server only · 127.0.0.1:{project.port}</p>;
  return <div className="flex flex-wrap items-center gap-2">
    <ProjectOpenButton asChild><a target="_blank" rel="noopener noreferrer" href={url}>Open app</a></ProjectOpenButton>
    <span className="break-all text-xs">{url}</span>
  </div>;
}

export function ProjectControls({ project, onEdit }: { project: ProjectView; onEdit: (compose: boolean) => void }) {
  const [confirm, setConfirm] = useState(false);
  const mutation = useProjectAction();
  const jobs = useAutarkOsJobsQuery();
  const active = jobs.data?.find(j => j.subjectId === project.id && !terminalJob(j));
  const recent = jobs.data?.find(j => j.subjectId === project.id);
  const job = active ?? (recent?.status === 'failed' || recent?.jobId === mutation.data?.jobId ? recent : undefined);
  function run(action: ProjectAction) {
    mutation.mutate(action, { onSuccess: () => {
      setConfirm(false);
      showActionNotification({ ok: true, title: project.name, message: 'Project action queued. Follow progress in Activity.' });
    } });
  }
  const id = project.id;
  const stopped = project.status === 'Stopped' || project.status === 'Not started';
  return <div className="grid min-w-0 gap-3">
    <h3 className="font-medium">{project.status}</h3>
    <p className="break-words text-xs text-muted-foreground">{project.services.join(' / ')}</p>
    {job && <JobProgress job={job} subjectLabel={project.name} compact />}
    {project.status === 'Running' && <ProjectEndpoint project={project} />}
    <details>
      <summary className="cursor-pointer font-medium">Images and storage</summary>
      <div className="mt-2 grid gap-2 rounded-lg bg-muted p-3 text-xs">
        {project.images.map((image, i) => <code key={i} className="break-all">{image}</code>)}
        <p>{project.volumes.length ? 'Persistent volumes · ' + project.volumes.join(', ') : 'No persistent volumes'}</p>
        <p>Keep independent backups of your data and secrets.</p>
      </div>
    </details>
    {mutation.error && <p role="alert">{apiErrorMessage(mutation.error)}</p>}
    <fieldset disabled={mutation.isPending || !!active} className="flex min-w-0 flex-wrap gap-2">
      {confirm ? <>
        <p className="w-full">Remove containers? Files outside named volumes will be lost. Start recreates the project with the saved settings, secrets and volumes.</p>
        <Control onClick={() => setConfirm(false)}>Cancel</Control>
        <ProjectWarningButton onClick={() => run({ id, action: 'remove' })}>Confirm removal</ProjectWarningButton>
      </> : <>
        <div className="mb-1 flex w-full flex-wrap gap-2 border-b border-border pb-3">
          <Control onClick={() => onEdit(false)}><Settings />Edit settings</Control>
          <Control onClick={() => onEdit(true)}><FileCode2 />Edit Compose</Control>
        </div>
        {stopped ? <Control onClick={() => run({ id, action: 'start' })}>Start</Control> : <>
          <Control onClick={() => run({ id, action: 'stop' })}>Stop</Control>
          <Control onClick={() => run({ id, action: 'restart' })}>Restart</Control>
        </>}
        {!!project.services.length && <Control onClick={() => setConfirm(true)}>Remove containers</Control>}
      </>}
    </fieldset>
  </div>;
}
