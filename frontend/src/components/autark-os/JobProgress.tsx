import { Progress } from '@/components/ui/progress';
import { actionNotificationFromJob } from '@/lib/actionNotifications.logic';
import { cn } from '@/lib/utils';
import type { AutarkOsJob } from '@/types/jobs';
import { currentJobStep, jobProgressPercent, jobTypeLabel, terminalJob } from '@/repositories/jobRepository';
import { FeedbackIcon, JobTrack } from './JobFeedback';

type JobProgressProps = {
  className?: string;
  compact?: boolean;
  job: AutarkOsJob;
  subjectLabel?: string;
};

export function JobProgress({ className, compact = false, job, subjectLabel }: JobProgressProps) {
  const active = !terminalJob(job);
  const feedback = actionNotificationFromJob(job, subjectLabel);
  const currentStep = currentJobStep(job);
  const progressLabel = jobTypeLabel(job.type) + ' progress';
  return (
    <section
      className={cn('feedback-card flex items-center gap-3 text-sm', className)}
      aria-atomic="true"
      aria-live={active ? 'polite' : undefined}
      aria-label={feedback.title}
    >
      <FeedbackIcon tone={active ? job.status : feedback.severity} />
      <div className="min-w-0 flex-1 break-words">
        <p className="font-semibold">{feedback.title}</p>
        {feedback.message && <p className="text-[13px] text-slate-600">{feedback.message}</p>}
        {job.status === 'running' && (job.steps.length <= 1
          ? <JobTrack label={progressLabel} />
          : <Progress aria-label={progressLabel} className="mt-2 bg-sky-100 [&_[data-slot=progress-indicator]]:bg-cyan-700" value={jobProgressPercent(job)} />)}
        {!compact && job.status === 'running' && currentStep?.label && currentStep.label !== feedback.message && (
          <p className="mt-2 text-xs text-slate-600">{currentStep.label}</p>
        )}
      </div>
    </section>
  );
}
