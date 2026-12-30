import { Boxes, Braces, Clapperboard, Code2, Gauge, Globe, House, MessagesSquare, NotebookText, ShieldCheck, Wrench } from 'lucide-react';
import { cn } from '@/lib/utils';
import type { ProjectTemplate } from '@/types/compose';

const categories = {
  Development: [Code2, 'bg-indigo-400/15 text-indigo-200'],
  Productivity: [NotebookText, 'bg-sky-400/15 text-sky-200'],
  Monitoring: [Gauge, 'bg-amber-400/15 text-amber-200'],
  Media: [Clapperboard, 'bg-pink-400/15 text-pink-200'],
  Home: [House, 'bg-emerald-400/15 text-emerald-200'],
  Communication: [MessagesSquare, 'bg-teal-400/15 text-teal-200'],
  'Web & feeds': [Globe, 'bg-cyan-400/15 text-cyan-200'],
  Utilities: [Wrench, 'bg-violet-400/15 text-violet-200'],
  Security: [ShieldCheck, 'bg-amber-400/15 text-amber-200'],
} as const;

export function ProjectIcon({ template }: { template?: ProjectTemplate }) {
  const [Icon, color] = categories[template?.category as keyof typeof categories] ??
    [template ? Braces : Boxes, 'bg-sky-400/15 text-sky-200'];
  const icon = template?.icon;
  return <span className={cn('grid size-12 shrink-0 place-items-center rounded-xl', icon ? 'bg-slate-100' : color)}>
    {icon ? <img alt="" className="size-9 object-contain" src={icon} /> : <Icon aria-hidden className="size-6" />}
  </span>;
}
