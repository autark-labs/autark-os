import type { ReactNode, SyntheticEvent } from 'react';
import { HomeScene } from '@/components/autark-os/HomeScene';
import { centerInDialog } from '@/components/autark-os/ProjectDialogContent';
import { SetupProgress } from './SetupProgress';

type SetupPanelProps = {
  step?: 'Owner' | 'Server' | 'Review';
  title: string;
  children: ReactNode;
  actions: ReactNode;
};

export function revealSetupDetails(event: SyntheticEvent<HTMLDetailsElement>) {
  if (event.currentTarget.open) centerInDialog(event.currentTarget);
}

export function SetupPanel({ step, title, children, actions }: SetupPanelProps) {
  return (
    <main className="relative isolate flex min-h-dvh items-center justify-center overflow-hidden bg-indigo-950 px-3 py-4">
      <HomeScene className="pointer-events-none absolute right-0 bottom-0 -z-10 w-full min-w-[94rem] mask-t-from-75%" />
      <div className="w-full min-w-0 max-w-[30.625rem]">
        <div className="mb-5 flex items-center justify-center gap-2.5 text-lg font-bold tracking-tight text-white">
          <span aria-hidden="true" className="grid size-9 place-items-center rounded-xl bg-linear-to-br from-cyan-100 to-cyan-300 font-extrabold text-slate-950">A</span>
          Autark-OS
        </div>
        <section aria-labelledby="setup-heading" className="project-light flex max-h-[calc(100dvh-5.5rem)] flex-col overflow-hidden rounded-3xl text-sm shadow-2xl">
          <div key={step} className="project-scroll min-h-0 leading-5">
            {step && <SetupProgress current={step} />}
            <h1 className="text-2xl font-bold tracking-tight sm:text-3xl" id="setup-heading">{title}</h1>
            {children}
          </div>
          <footer className="flex shrink-0 items-center gap-3 border-t border-slate-200 bg-white px-4 py-4 sm:px-6">
            {actions}
          </footer>
        </section>
      </div>
    </main>
  );
}
