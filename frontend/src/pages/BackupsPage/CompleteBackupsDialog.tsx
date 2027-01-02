import { useState } from 'react';
import { ChevronRight, Layers, Trash2 } from 'lucide-react';
import { apiErrorMessage } from '@/api/httpClient';
import { ContextChip } from '@/components/autark-os/ContextChip';
import { ProjectDialogBody, ProjectDialogContent } from '@/components/autark-os/ProjectDialogContent';
import { Button } from '@/components/ui/button';
import { Dialog, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { useBackupAction, useBackupSets } from '@/repositories/backupRepository';
import type { BackupAction } from '@/types/backup';

const access = { server: 'Server only', lan: 'Local network', privateLink: 'Tailscale', both: 'Home network and Tailscale', none: 'No web port' };

export function CompleteBackupsDialog({ appCount, blocked, drive, writeWarning, busy, close, inspect }: {
  appCount: number; blocked: boolean; drive: string; writeWarning?: string | null; busy: boolean; close: () => void; inspect: (id: string) => void;
}) {
  const sets = useBackupSets();
  const mutation = useBackupAction();
  const [id, select] = useState<string>();
  const [confirm, setConfirm] = useState<'restoreSet' | 'deleteSet'>();
  const unavailable = sets.data?.unavailable ?? 0;
  const selected = sets.data?.entries.find(set => set.id === id);
  const disabled = busy || mutation.isPending || sets.isError;
  const run = (action: BackupAction) => mutation.mutate(action, { onSuccess: close });
  function back() {
    mutation.reset();
    if (confirm) setConfirm(undefined);
    else if (id) select(undefined);
    else close();
  }

  return <Dialog open onOpenChange={open => { if (!open && !mutation.isPending) close(); }}>
    <ProjectDialogContent light>
      <ProjectDialogBody>
        <DialogHeader>
          <DialogTitle className="pr-7 text-xl">{confirm === 'deleteSet' ? 'Delete this backup set?' : confirm === 'restoreSet'
            ? 'Restore Autark-OS?' : 'Complete backups'}</DialogTitle>
          <DialogDescription>{selected ? new Date(selected.created).toLocaleString() + ' · ' : ''}{drive}</DialogDescription>
        </DialogHeader>
        {!id ? <>
          <div className="project-decision grid gap-3 text-sm">
            <b>Autark settings, your schedule and all {appCount} apps</b>
            <p>Running apps pause one at a time and restart after copying. Each copy also appears in its app folder.</p>
            {blocked && <p>Review unverified installations in My Apps before backing up all apps.</p>}
            {writeWarning && <p>{writeWarning}</p>}
            <Button className="project-primary" disabled={disabled || blocked || !!writeWarning} onClick={() => run({ kind: 'complete' })}>
              <Layers />Run complete backup
            </Button>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <h3 className="font-semibold">Saved backups</h3>
            {unavailable > 0 && <ContextChip label={unavailable === 1 ? '1 set unavailable' : unavailable + ' sets unavailable'} title="Unreadable backup sets">
              <p>Autark could not read every set. Check the backup drive. You can still restore available copies from each app’s folder.</p>
            </ContextChip>}
          </div>
          {sets.isPending ? <p>Reading backups…</p> : !sets.isError && !unavailable && !sets.data.entries.length && <p className="text-sm">No complete backups on this drive yet.</p>}
          {sets.data?.entries.map(set => {
            const count = set.members.filter(member => member.copyId).length;
            return <button key={set.id} className="flex items-center justify-between gap-2 rounded-xl border bg-white p-3 text-left text-sm"
              onClick={() => select(set.id)}>
              <span><b>{new Date(set.created).toLocaleString()}</b>
                <span className="mt-1 block">{set.scheduled ? 'Scheduled' : 'Manual'} · {count} of {set.members.length} apps</span>
                {!set.complete && <strong className="text-amber-800">Incomplete</strong>}
              </span><ChevronRight className="size-4 shrink-0" />
            </button>;
          })}
        </> : !selected ? <p role="alert">This backup is no longer available. Go back to the list.</p> : <>
          {confirm === 'deleteSet' ? <p className="rounded-xl bg-red-50 p-4 text-red-900">This permanently deletes the set and its available copies from every app folder. Other backups and live apps stay untouched.</p>
            : confirm === 'restoreSet' ? <div className="project-decision grid gap-2 text-sm">
              <b>Only restore from a drive you trust.</b>
              <p>This replaces Autark preferences and the backup schedule. Your current admin login and drive selection stay in place.</p>
              <p>Previously running apps will start with the access shown below. Local network apps will be reachable on this network. Private links require Tailscale on this server.</p>
            </div> : <>
              {!selected.complete && <p className="rounded-xl bg-amber-50 p-3 text-sm text-amber-900">Incomplete backup. You can still restore the available apps individually.</p>}
              <p className="text-sm">Choose an app to open its saved copy.{appCount > 0 && ' Restoring the whole set requires a clean installation with no apps.'}</p>
            </>}
          {selected.members.map(({ app, copyId, problem }) => <button key={app.id}
            className="flex items-center justify-between gap-2 rounded-xl border bg-white p-3 text-left text-sm"
            disabled={!copyId || !!confirm} onClick={() => copyId && inspect(copyId)}>
            <span className="min-w-0"><b>{app.name}</b>
              <span className="block">{app.running ? 'Running' : 'Stopped'} · {access[app.access]}{app.port > 0 && ' · ' + app.port}</span>
              {problem && <span className="block text-amber-800">{problem}</span>}
            </span>
            {copyId && !confirm && <ChevronRight className="size-4 shrink-0" />}
          </button>)}
        </>}
        {sets.isError && <Button variant="outline" onClick={() => void sets.refetch()}>Retry loading backups</Button>}
      </ProjectDialogBody>
      <footer className="flex flex-wrap justify-end gap-2 border-t bg-white">
        {mutation.error && <p className="basis-full text-sm text-red-800" role="alert">{apiErrorMessage(mutation.error)}</p>}
        <Button variant="outline" disabled={mutation.isPending} onClick={back}>{confirm ? 'Cancel' : id ? 'Back' : 'Close'}</Button>
        {selected && !confirm && <>
          <Button variant="outline" className="text-red-800" disabled={disabled} onClick={() => setConfirm('deleteSet')}><Trash2 />Delete set</Button>
          {selected.complete && !appCount && <Button className="project-primary" disabled={disabled}
            onClick={() => setConfirm('restoreSet')}>Restore Autark-OS</Button>}
        </>}
        {selected && confirm && <Button className={confirm === 'deleteSet' ? 'bg-red-700 text-white hover:bg-red-800' : 'project-primary'}
          disabled={disabled || (confirm === 'restoreSet' && (!selected.complete || !!appCount))}
          onClick={() => run({ kind: confirm, id: selected.id })}>
          {confirm === 'deleteSet' ? 'Delete set and copies' : 'Restore settings and apps'}
        </Button>}
      </footer>
    </ProjectDialogContent>
  </Dialog>;
}
