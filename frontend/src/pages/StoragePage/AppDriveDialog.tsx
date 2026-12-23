import { useEffect, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { appDrive, type DriveReview } from '@/api/appDrive';
import { apiErrorMessage } from '@/api/httpClient';
import { AppDrivePicker, useAppDrives } from '@/components/autark-os/AppDrivePicker';
import { JobProgress } from '@/components/autark-os/JobProgress';
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle, DialogTrigger } from '@/components/ui/dialog';
import { ProjectDarkControlButton, ProjectPrimaryButton } from '@/components/primitives/ProjectButtons';
import { showActionErrorNotification, showActionNotification, showJobNotification } from '@/lib/actionNotifications';
import { setAutarkOsJobCache, terminalJob, useAutarkOsJobQuery, useAutarkOsJobsQuery } from '@/repositories/jobRepository';
import { invalidateStorageCleanupQueries } from '@/repositories/storageRepository';
import { formatStorageBytes } from './StoragePage.presentation';

export function AppDriveDialog({ connected }: { connected: boolean }) {
  const [open, setOpen] = useState(false);
  const [selection, select] = useState<string>();
  const [review, setReview] = useState<DriveReview>();
  const [jobId, setJobId] = useState<string>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const cache = useQueryClient();
  const drives = useAppDrives(open);
  const data = drives.data;
  const jobs = useAutarkOsJobsQuery();
  const active = jobs.data?.find(item => item.type === 'app_drive' && !terminalJob(item));
  const progress = useAutarkOsJobQuery(active?.jobId ?? jobId ?? null, jobs.data);
  const job = progress.data;
  const target = data?.choices.find(choice => !choice.reason && (!selection || selection === choice.id));
  const previous = data?.choices.find(choice => !choice.reason && choice.id === data.previous);
  useEffect(() => {
    if (active) setJobId(active.jobId);
    if (job && terminalJob(job)) void invalidateStorageCleanupQueries(cache);
  }, [active, cache, job]);

  async function act(action: () => Promise<void>) {
    setBusy(true);
    setError('');
    try {
      await action();
    } catch (failure) {
      setError(apiErrorMessage(failure, 'Check the drives and try again.'));
      setReview(undefined);
      void drives.refetch();
      showActionErrorNotification(failure, 'Check app storage');
    } finally {
      setBusy(false);
    }
  }

  function preview(id: string) {
    void act(async () => {
      setJobId(undefined);
      select(id);
      setReview(await appDrive.review(id));
    });
  }

  return <Dialog open={open} onOpenChange={value => {
    setOpen(value);
    if (!value) {
      setError('');
      setReview(undefined);
      select(undefined);
      if (!active) setJobId(undefined);
    }
  }}>
    <DialogTrigger asChild><ProjectDarkControlButton size="sm">
      {active ? 'View move' : connected ? 'Change app drive' : 'Check app drive'}
    </ProjectDarkControlButton></DialogTrigger>
    <DialogContent className="max-h-[90dvh] overflow-y-auto sm:max-w-lg">
      <DialogHeader>
        <DialogTitle>{review ? 'Review move' : 'Apps and data'}</DialogTitle>
        <DialogDescription>Server settings and backups stay where they are. Moving apps doesn’t create a backup.</DialogDescription>
      </DialogHeader>
      {error && <p role="alert">{error}</p>}
      {progress.error || jobs.error || drives.error ? <>
        <p role="alert">Couldn’t check app storage or the current move.</p>
        <ProjectDarkControlButton onClick={() => {
          void drives.refetch();
          void jobs.refetch();
          if (jobId) void progress.refetch();
        }}>Check again</ProjectDarkControlButton>
      </> : job && !terminalJob(job) ? <>
        <JobProgress job={job} />
        <p>Keep both drives connected. You can leave this screen and follow the move in Activity.</p>
      </> : !data || jobs.isPending || (jobId && !job) ? <p role="status">Checking storage…</p>
        : !data.connected ? <>
          <p role="alert">Reconnect the original {data.current} drive. Autark won’t switch to another drive automatically.</p>
          <ProjectPrimaryButton disabled={busy} onClick={() => void act(async () => {
            await appDrive.reconnect();
            await invalidateStorageCleanupQueries(cache);
            showActionNotification({ ok: true, title: 'App drive connected', severity: 'success' }, 'App drive connected');
          })}>Check reconnected drive</ProjectPrimaryButton>
        </> : review ? <>
          <p className="text-lg font-semibold">{review.current} → {review.target.label}</p>
          <p>{formatStorageBytes(review.bytes)} to copy · About {formatStorageBytes(review.target.free - review.bytes)} free afterward</p>
          <ul>{review.apps.map((app, index) => <li key={index}>{app.name} · {app.running ? 'Pauses and restarts' : 'Stays stopped'}</li>)}</ul>
          <p>Keep both drives connected. Autark verifies the latest copy and keeps the original. Backups stay on {review.backup}.</p>
          <div className="flex flex-wrap justify-end gap-2">
            <ProjectDarkControlButton disabled={busy} onClick={() => setReview(undefined)}>Back</ProjectDarkControlButton>
            <ProjectPrimaryButton disabled={busy} onClick={() => void act(async () => {
              const started = await appDrive.move(review.token);
              setAutarkOsJobCache(cache, started);
              setJobId(started.jobId);
              setReview(undefined);
              showJobNotification(started);
            })}>{review.apps.some(app => app.running) ? 'Pause and move apps' : 'Change app drive'}</ProjectPrimaryButton>
          </div>
        </> : <>
          {job && <JobProgress job={job} />}
          <p>Current drive · <strong>{data.current}</strong> · {formatStorageBytes(data.free)} free</p>
          {target ? <div className="rounded-xl border border-cyan-300/30 p-4">
            <p className="text-sm text-cyan-200">{selection ? 'Your selection' : 'Most space available'}</p>
            <p className="font-semibold">{target.label} · {formatStorageBytes(target.free)} free</p>
          </div> : <p role="status">No selected drive is ready. Connect a drive and check again.</p>}
          <AppDrivePicker drives={drives} selected={target?.id} onSelect={choice => select(choice?.id)} />
          <p className="text-sm">Backups stay on {data.backup}. Moving back always copies your latest data.</p>
          <div className="flex flex-wrap justify-end gap-2">
            {previous && previous.id !== target?.id && <ProjectDarkControlButton disabled={busy} onClick={() => preview(previous.id)}>Review moving back</ProjectDarkControlButton>}
            {target && <ProjectPrimaryButton disabled={busy} onClick={() => preview(target.id)}>
              {busy ? 'Checking…' : previous === target ? 'Review moving back' : 'Review move'}
            </ProjectPrimaryButton>}
          </div>
        </>}
    </DialogContent>
  </Dialog>;
}
