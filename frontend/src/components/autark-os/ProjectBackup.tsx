import { useState, type FormEvent } from 'react';
import { Archive, ArchiveRestore } from 'lucide-react';
import { DiscoverAPIClient } from '@/api/DiscoverAPIClient';
import { apiErrorMessage } from '@/api/httpClient';
import { Button } from '@/components/ui/button';
import { Dialog, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { ProjectDarkControlButton as Control } from '@/components/primitives/ProjectButtons';
import { showActionNotification } from '@/lib/actionNotifications';
import { useBackupInfo, useProjectTransfer } from '@/repositories/discoverRepository';
import { formatBackupBytes } from '@/pages/BackupsPage/BackupsPage.logic';
import { projectStopped, type ProjectView } from '@/types/compose';
import type { AutarkOsJob } from '@/types/jobs';
import { ProjectDialogBody, ProjectDialogContent, ProjectDisclosure } from './ProjectDialogContent';

function TransferForm({ id, close }: { id?: string; close?: () => void }) {
  const transfer = useProjectTransfer();
  const [error, setError] = useState('');
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const data = new FormData(form);
    const password = String(data.get('password'));
    if (id && password !== data.get('repeat')) return setError('The passwords don’t match.');
    const file = data.get('backup');
    if (!id && (!(file instanceof File) || !file.size || file.size > 4 * 1024 ** 3))
      return setError('Choose a backup file up to 4 GiB.');
    setError('');
    transfer.mutate(
      () => (id ? DiscoverAPIClient.backup(id, password) : DiscoverAPIClient.restore(data)),
      {
        onSuccess: () => {
          form.reset();
          showActionNotification({
            ok: true,
            title: id ? 'Backup queued' : 'Restore queued',
            message: id ? 'When finished, download your copy here.' : 'Follow progress in Activity. The restored app starts out stopped.',
          });
          close?.();
        },
        onError: e => setError(apiErrorMessage(e)),
        onSettled: () => transfer.reset(),
      },
    );
  }
  return (
    <form onSubmit={submit}>
      <fieldset disabled={transfer.isPending} className="grid min-w-0 gap-3">
        {!id && (
          <label className="grid min-w-0 gap-1">
            Backup file
            <Input className="file:text-slate-800" name="backup" type="file" accept=".autark" required />
          </label>
        )}
        <label className="grid gap-1">
          {id ? 'New backup password' : 'Backup password'}
          <Input name="password" type="password" autoComplete={id ? 'new-password' : 'off'} required minLength={12} maxLength={256} />
        </label>
        {id && (
          <label className="grid gap-1">
            Repeat password
            <Input name="repeat" type="password" autoComplete="new-password" required minLength={12} maxLength={256} />
          </label>
        )}
        {error && <p role="alert" className="text-red-800">{error}</p>}
        <Button className="project-primary" type="submit">
          {transfer.isPending ? (id ? 'Queuing backup…' : 'Uploading backup…') : id ? 'Create encrypted backup' : 'Restore as a separate app'}
        </Button>
      </fieldset>
    </form>
  );
}

export function ProjectBackup({ project, busy, job }: { project: ProjectView; busy: boolean; job?: AutarkOsJob }) {
  const [open, setOpen] = useState(false);
  const info = useBackupInfo(project.id, open && !busy, job && job.jobId + '-' + job.status);
  return (
    <ProjectDisclosure icon={Archive} title="Backup & export" onOpenChange={setOpen}>
      <p>Save your settings, generated keys and named volumes together. Files stored only in a container are excluded.</p>
      {info.data?.created && (
        <div className="grid gap-2 rounded-lg bg-slate-100 p-3">
          <b>Last backup · {new Date(info.data.created).toLocaleString()}</b>
          <a className="text-cyan-800 underline" href={DiscoverAPIClient.downloadUrl(project.id)} download>
            Download encrypted backup ({formatBackupBytes(info.data.bytes)})
          </a>
          <p>Save this file off the server. A new backup replaces the server copy.</p>
        </div>
      )}
      {busy ? (
        <p role="status">Wait for the current action to finish.</p>
      ) : info.isError ? (
        <Button variant="outline" onClick={() => void info.refetch()}>Retry backup status</Button>
      ) : info.isPending ? (
        <p role="status">Checking backups…</p>
      ) : projectStopped(project) ? (
        <>
          <p>Choose at least 12 characters. Use a trusted connection and store the password separately. If you lose it, the backup can’t be recovered. Maximum 4 GiB.</p>
          <TransferForm id={project.id} />
        </>
      ) : (
        <p className="font-semibold">Stop this app first so files stay consistent while they’re copied.</p>
      )}
      <a className="text-cyan-800 underline" href={DiscoverAPIClient.exportUrl(project.id)} download>Export redacted Compose</a>
      <p>The YAML hides environment values and contains no saved files. It cannot restore your data.</p>
    </ProjectDisclosure>
  );
}

export function RestoreProject() {
  const [open, setOpen] = useState(false);
  return (
    <>
      <Control aria-label="Restore app" title="Restore app" onClick={() => setOpen(true)}>
        <ArchiveRestore /><span className="hidden sm:inline">Restore app</span>
      </Control>
      <Dialog open={open} onOpenChange={setOpen}>
        <ProjectDialogContent light>
          <ProjectDialogBody>
            <DialogHeader>
              <DialogTitle>Restore an app</DialogTitle>
              <DialogDescription>Choose your .autark backup and enter its password over a trusted connection. Existing apps stay untouched.</DialogDescription>
            </DialogHeader>
            <div className="project-decision grid gap-2">
              <b>Restore a new, stopped copy</b>
              <p>Autark restores settings, keys and saved folders. Web access stays on this server. Review the images in Edit Compose before starting the app.</p>
              <p>After starting, check your login and saved data before changing access.</p>
            </div>
            <TransferForm close={() => setOpen(false)} />
          </ProjectDialogBody>
        </ProjectDialogContent>
      </Dialog>
    </>
  );
}
