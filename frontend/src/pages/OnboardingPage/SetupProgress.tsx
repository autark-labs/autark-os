import { cn } from '@/lib/utils';

const steps = ['Owner', 'Server', 'Review'] as const;

export function SetupProgress({ current }: { current: typeof steps[number] }) {
  return (
    <ol aria-label="Setup progress" className="grid grid-cols-3 gap-3">
      {steps.map((step, index) => (
        <li key={step} aria-current={step === current ? 'step' : undefined}
          className={cn('border-b-3 pb-2 text-xs font-semibold',
            step === current ? 'border-cyan-700 text-cyan-900' :
              index < steps.indexOf(current) ? 'border-emerald-600 text-emerald-800' : 'border-slate-200 text-slate-600')}>
          <span aria-hidden="true">{index + 1} · </span>{step}
        </li>
      ))}
    </ol>
  );
}
