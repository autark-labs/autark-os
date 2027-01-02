import { useState } from 'react';
import { Archive } from 'lucide-react';
import { Link } from 'react-router-dom';
import { apiErrorMessage } from '@/api/httpClient';
import { Button } from '@/components/ui/button';
import { useAppBackups, useBackupAction, useBackupSchedule } from '@/repositories/backupRepository';
import { projectStopped, type ProjectView } from '@/types/compose';
import { ProjectDisclosure } from './ProjectDialogContent';

export function backupNotice(app: ProjectView) {
  return projectStopped(app)
    ? 'This app will stay stopped.'
    : 'Autark will stop this app while copying its data and restart it automatically.';
}

export function ProjectBackup({ project, busy }: { project: ProjectView; busy: boolean }) {
  const [open, setOpen] = useState(false);
  const copies = useAppBackups(open);
  const writeWarning = useBackupSchedule(open).data?.warning;
  const action = useBackupAction();
  const count = copies.data?.entries.filter(copy => copy.projectId === project.id).length;
  return (
    <ProjectDisclosure icon={Archive} title="Backups" onOpenChange={setOpen}>
      <p>Save settings, keys and data folders on your backup drive. Each backup saves a separate copy.</p>
      <p className="project-decision">{writeWarning || backupNotice(project)}</p>
      {action.error && <p role="alert" className="text-red-800">{apiErrorMessage(action.error)}</p>}
      <div className="flex flex-wrap gap-2">
        <Button className="project-primary" disabled={busy || !!writeWarning || action.isPending}
          onClick={() => action.mutate({ kind: 'create', projectId: project.id })}>Back up now</Button>
        <Button variant="outline" asChild>
          <Link to={'/backups?app=' + encodeURIComponent(project.id)}>
            View backups{count != null && !copies.isError ? ' (' + count + ')' : ''}
          </Link>
        </Button>
      </div>
    </ProjectDisclosure>
  );
}
