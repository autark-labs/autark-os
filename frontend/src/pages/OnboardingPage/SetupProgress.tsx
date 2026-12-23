import { cn } from '@/lib/utils';

const steps = ['Owner', 'Server', 'Review'] as const;

export function SetupProgress({ current }: { current: typeof steps[number] }) {
  return (
    <ol aria-label="Setup progress" className="mt-5 grid grid-cols-3 gap-2">
      {steps.map((step, index) => (
        <li key={step} aria-current={step === current ? 'step' : undefined}
          className={cn('border-t-4 pt-2 text-xs font-semibold',
            step === current ? 'border-cyan-300 text-cyan-100' :
              index < steps.indexOf(current) ? 'border-emerald-400 text-emerald-200' : 'border-slate-700 text-slate-400')}>
          {step}
        </li>
      ))}
    </ol>
  );
}
