import { CircleAlert, CircleCheck, Clock3, Info, LoaderCircle, OctagonX } from 'lucide-react';
import './job-feedback.css';

export function FeedbackIcon({ tone }: { tone: string }) {
  const Icon = tone === 'running' ? LoaderCircle : tone === 'queued' ? Clock3
    : tone === 'success' ? CircleCheck : tone === 'warning' ? CircleAlert
    : tone === 'error' || tone === 'critical' ? OctagonX : Info;
  return (
    <span className="feedback-icon" data-tone={tone} aria-hidden>
      <Icon className={tone === 'running' ? 'animate-spin motion-reduce:animate-none' : undefined} />
    </span>
  );
}

// Compose reports a phase, not bytes downloaded or percent complete.
export function JobTrack({ label }: { label: string }) {
  return <span role="progressbar" aria-label={label} className="job-track" />;
}

export function ProgressDescription({ label, queued, message }: { label?: string; queued: number; message?: string }) {
  return (
    <span className="block">
      {message && <span className="line-clamp-2">{message}</span>}
      {queued > 0 && <span className="block text-xs font-medium text-cyan-800">+{queued} queued</span>}
      {label && <JobTrack label={label} />}
    </span>
  );
}
