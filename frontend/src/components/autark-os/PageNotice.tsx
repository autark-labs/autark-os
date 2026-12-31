import type { ReactNode } from 'react';
import type { LucideIcon } from 'lucide-react';
import { Link } from 'react-router-dom';
import { appRoutes } from '@/appRouteManifest';
import { ProjectDarkControlButton, ProjectPrimaryButton } from '@/components/primitives/ProjectButtons';

export function PageNotice({ icon: Icon, title, message, children }: {
  icon: LucideIcon;
  title: string;
  message: string;
  children: ReactNode;
}) {
  return (
    <section className="mx-auto grid w-full max-w-xl justify-items-start gap-5 px-2 py-12 sm:py-24 lg:py-32">
      <span className="grid size-11 place-items-center rounded-xl bg-cyan-300/10 text-cyan-200"><Icon className="size-5" /></span>
      <h1 className="text-3xl font-bold tracking-tight text-white sm:text-4xl">{title}</h1>
      <p className="leading-relaxed text-slate-300">{message}</p>
      <details className="w-full min-w-0">
        <summary className="w-fit cursor-pointer rounded-xl border border-slate-600 px-3 py-2 text-sm font-semibold hover:bg-slate-800">Details</summary>
        <div className="mt-4 grid min-w-0 gap-4 text-sm leading-6 text-slate-300 wrap-anywhere">{children}</div>
      </details>
      <div className="flex flex-wrap gap-2">
        <ProjectPrimaryButton asChild><Link to={appRoutes.home}>Go to Home</Link></ProjectPrimaryButton>
        <ProjectDarkControlButton asChild><Link to={appRoutes.apps}>My Apps</Link></ProjectDarkControlButton>
      </div>
    </section>
  );
}
