import { useState } from 'react';
import { apiErrorMessage } from '@/api/httpClient';
import { ProjectDialogBody, ProjectDialogContent } from '@/components/autark-os/ProjectDialogContent';
import { Button } from '@/components/ui/button';
import { Checkbox } from '@/components/ui/checkbox';
import { Dialog, DialogDescription, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { useSaveBackupSchedule } from '@/repositories/backupRepository';
import type { BackupSchedule, SchedulePlan } from '@/types/backup';
import type { AutarkOsJob } from '@/types/jobs';
import { formatStorageBytes } from '../StoragePage/StoragePage.presentation';
import type { AppFolder } from './BackupsPage.logic';

const days = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
const field = 'min-w-0 rounded-lg border px-2 py-2 text-sm';

export function BackupScheduleDialog({ schedule, folders, recent, close }: {
  schedule: BackupSchedule; folders: AppFolder[]; recent: AutarkOsJob[]; close: () => void;
}) {
  const save = useSaveBackupSchedule();
  const apps = folders.filter(folder => folder.app);
  const [drive, setDrive] = useState('');
  const recoveryDrive = schedule.drives.some(d => d.identity === drive && d.restoreOnly);
  const [plan, setPlan] = useState<SchedulePlan>(() => schedule.plan ? {
    ...schedule.plan, projectIds: schedule.plan.projectIds.filter(id => apps.some(app => app.id === id)),
  } : {
    enabled: !!apps.length, complete: false, frequency: 'daily', weekday: 1, time: '02:00',
    zone: Intl.DateTimeFormat().resolvedOptions().timeZone, projectIds: [], retention: 'all', limit: 7,
  });
  const patch = (changes: Partial<SchedulePlan>) => setPlan(current => ({ ...current, ...changes }));
  const invalidLimit = !Number.isInteger(plan.limit) || plan.limit < 1 || plan.limit > 9999;
  const invalid = plan.enabled && ((!plan.complete && !plan.projectIds.length) || !plan.time || (plan.retention !== 'all' && invalidLimit));
  const hourly = plan.frequency === 'hourly';

  return <Dialog open onOpenChange={open => { if (!open && !save.isPending) close(); }}>
    <ProjectDialogContent light>
      <ProjectDialogBody>
        <DialogHeader>
          <DialogTitle className="pr-6 text-xl">{schedule.plan ? 'Backup schedule' : 'Set up backups'}</DialogTitle>
          <DialogDescription>Running apps pause one at a time during copying and restart automatically. Stopped apps stay stopped.</DialogDescription>
        </DialogHeader>
        <label className="project-decision flex items-center gap-3 font-semibold">
          <Checkbox checked={plan.enabled} onCheckedChange={value => patch({ enabled: !!value })} />
          Automatic backups
        </label>
        {plan.enabled ? <>
          <label className="grid gap-2 text-sm font-semibold">What to back up
            <select className={field} value={plan.complete ? 'complete' : 'apps'}
              onChange={e => patch({ complete: e.target.value === 'complete' })}>
              <option value="apps">Selected apps</option>
              <option value="complete">Complete Autark-OS</option>
            </select>
          </label>
          {plan.complete ? <p className="text-sm">Includes Autark settings, this schedule and every app installed at the time of each run.</p> : <fieldset>
            <legend className="mb-2 w-full text-sm font-semibold">
              <span className="flex flex-wrap items-center justify-between gap-1">
                Choose apps · {plan.projectIds.length} selected
                {!!apps.length && <Button variant="outline" size="sm"
                  onClick={() => patch({ projectIds: plan.projectIds.length === apps.length ? [] : apps.map(app => app.id) })}>
                  {plan.projectIds.length === apps.length ? 'Clear selection' : 'Select all'}
                </Button>}
              </span>
            </legend>
            <div className="grid gap-1 sm:grid-cols-2">
              {apps.map(app => <label key={app.id} className="flex min-w-0 cursor-pointer items-center gap-2 rounded-lg border bg-white p-2 text-sm">
                <Checkbox checked={plan.projectIds.includes(app.id)} onCheckedChange={checked => patch({
                  projectIds: checked ? [...plan.projectIds, app.id] : plan.projectIds.filter(id => id !== app.id),
                })} />
                {app.name}
              </label>)}
              {!apps.length && <p className="text-sm">Install an app to schedule backups.</p>}
            </div>
          </fieldset>}
          <fieldset className="flex flex-wrap gap-2">
            <legend className="mb-2 text-sm font-semibold">When · {plan.zone}</legend>
            <select className={field} aria-label="Frequency" value={plan.frequency}
              onChange={e => patch({ frequency: e.target.value as SchedulePlan['frequency'], time: plan.time || '02:00' })}>
              <option value="hourly">Hourly</option><option value="daily">Daily</option><option value="weekly">Weekly</option>
            </select>
            {plan.frequency === 'weekly' && <select aria-label="Day of week" className={field} value={plan.weekday}
              onChange={e => patch({ weekday: Number(e.target.value) })}>
              {days.map((day, index) => <option key={day} value={index + 1}>{day}</option>)}
            </select>}
            {hourly ? <select aria-label="Minute of the hour" className={field} value={plan.time.slice(3)}
              onChange={e => patch({ time: (plan.time.slice(0, 2) || '02') + ':' + e.target.value })}>
              {Array.from({ length: 60 }, (_, i) => String(i).padStart(2, '0')).map(minute =>
                <option key={minute} value={minute}>At :{minute}</option>)}
            </select> : <input type="time" aria-label="Backup time" className={field} value={plan.time} onChange={e => patch({ time: e.target.value })} />}
          </fieldset>
          <fieldset className="flex flex-wrap items-center gap-2">
            <legend className="mb-2 text-sm font-semibold">{plan.complete ? 'Scheduled complete backups' : 'Scheduled copies per app'}</legend>
            <select className={field} aria-label="Keep scheduled copies" value={plan.retention}
              onChange={e => patch({ retention: e.target.value as SchedulePlan['retention'] })}>
              <option value="all">Keep all</option><option value="count">Keep the latest</option><option value="days">Keep for</option>
            </select>
            {plan.retention !== 'all' && <>
              <Input type="number" min={1} max={9999} className="w-24" aria-label="Retention limit" value={plan.limit || ''}
                onChange={e => patch({ limit: Number(e.target.value) })} />
              <span className="text-sm">{plan.retention === 'count' ? plan.complete ? 'sets' : 'copies' : 'days'}</span>
            </>}
            {plan.retention !== 'all' && invalidLimit && <p role="alert" className="text-sm text-red-800">Enter a whole number from 1 to 9,999.</p>}
            <p className="basis-full text-sm text-slate-600">{plan.retention !== 'all' && (plan.complete
              ? 'After a successful run, Autark deletes older scheduled sets and their app copies beyond this limit. '
              : 'After a successful backup, Autark deletes older scheduled copies beyond this limit. ')}Manual and safety copies are always kept.</p>
          </fieldset>
        </> : <p className="text-sm">Saving with automatic backups off keeps all existing copies and stops future runs.</p>}
        <label className="grid gap-2 text-sm font-semibold">Drive for all backups
          <select className={field} value={drive} onChange={e => setDrive(e.target.value)}>
            <option value="">{schedule.location} (current)</option>
            {schedule.drive !== 'internal' && <option value="internal">This server</option>}
            {schedule.drives.filter(d => d.path !== schedule.drive).map(d =>
              <option key={d.identity} value={d.identity}>{d.label} · {formatStorageBytes(d.usableBytes)} free{d.restoreOnly && ' · Recovery only'}</option>)}
          </select>
        </label>
        {!!drive && <p className="project-decision text-sm">{recoveryDrive
          ? 'Restore saved copies now. New backups on this drive need at least 512 MB free.'
          : 'All new backups will use this drive.'} Previous copies stay on the original drive. Switch back to see them. Backups contain unencrypted app secrets.</p>}
        {schedule.warning && !drive && <p role="alert" className="text-sm text-red-800">{schedule.warning}</p>}
        {!!recent.length && <section className="grid gap-2 text-sm">
          <h3 className="font-semibold">Recent scheduled backups</h3>
          {recent.slice(0, 10).map(job => <div key={job.jobId} className="border-t pt-2">
            <b>{job.steps[0].label}</b> · {job.status} · {new Date(job.updatedAt).toLocaleString()}
            {job.error && <p className="text-red-800">{job.error.message}</p>}
          </div>)}
        </section>}
      </ProjectDialogBody>
      <footer className="flex flex-wrap justify-end gap-2 border-t bg-white">
        {save.error && <p className="basis-full text-sm text-red-800" role="alert">{apiErrorMessage(save.error)}</p>}
        <Button variant="outline" disabled={save.isPending} onClick={close}>Cancel</Button>
        <Button className="project-primary" disabled={save.isPending || invalid}
          onClick={() => save.mutate({
            plan: { ...plan, projectIds: plan.complete ? [] : plan.projectIds, time: plan.time || '02:00', limit: invalidLimit ? 7 : plan.limit },
            changeDriveTo: drive || null,
          }, { onSuccess: close })}>
          {save.isPending ? 'Saving…' : plan.enabled ? 'Save schedule' : 'Save changes'}
        </Button>
      </footer>
    </ProjectDialogContent>
  </Dialog>;
}
