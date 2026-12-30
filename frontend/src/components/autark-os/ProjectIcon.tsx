import { useState } from 'react';
import {
  BellRing,
  BookHeart,
  Bookmark,
  Boxes,
  CalendarCheck,
  ClipboardList,
  Container,
  Database,
  Dumbbell,
  FileCode2,
  FilePenLine,
  Flower2,
  FolderDown,
  IdCard,
  Kanban,
  Network,
  Nut,
  Route,
  Shapes,
  TrafficCone,
  UserSearch,
  type LucideIcon,
} from 'lucide-react';
import { cn } from '@/lib/utils';
import type { ProjectTemplate } from '@/types/compose';

const logos = import.meta.glob<string>('../../assets/project-icons/*.webp', { eager: true, import: 'default' });
const aliases: Record<string, string> = {
  'apprise-api': 'apprise',
  'changedetection-io': 'changedetection',
  drawio: 'draw-io',
  mylar3: 'mylar-3',
  pushgateway: 'prometheus',
  'shlink-web-client': 'shlink',
  'swagger-editor': 'swagger',
  'swagger-ui': 'swagger',
};
const symbols: Partial<Record<string, LucideIcon>> = {
  clickahabit: CalendarCheck,
  'doocs-md': FilePenLine,
  drawdb: Network,
  'exercise-diary': Dumbbell,
  filecodebox: FileCode2,
  gokapi: FolderDown,
  homelists: ClipboardList,
  httpbin: Route,
  inflower: Flower2,
  kroki: Shapes,
  lightalert: BellRing,
  linksaver: Bookmark,
  miniboard: Kanban,
  pgweb: Database,
  rediary: BookHeart,
  'registry-ui': Container,
  vlc: TrafficCone,
  'watch-your-nuts': Nut,
  'who-dat': UserSearch,
  whoami: IdCard,
};

export function ProjectIcon({ template, name, className }: { template?: ProjectTemplate; name?: string; className?: string }) {
  const [broken, setBroken] = useState<string>();
  const id = template?.id ?? '';
  const Mark = symbols[id];
  const source = logos['../../assets/project-icons/' + (aliases[id] ?? id) + '.webp'] ?? (Mark ? undefined : template?.icon);
  const image = source && source !== broken;
  const label = template?.name || name;
  return (
    <span
      aria-hidden
      className={cn(
        'grid size-12 shrink-0 place-items-center overflow-hidden rounded-xl shadow-sm',
        image ? 'bg-slate-100' : 'bg-linear-to-br from-sky-500 to-indigo-600 font-bold text-white',
        id === 'clickahabit' && 'from-violet-400 to-violet-700',
        className,
      )}
    >
      {image ? (
        <img alt="" className="size-[86%] object-contain" src={source} loading="lazy" onError={() => setBroken(source)} />
      ) : Mark ? (
        <Mark className="size-3/5" />
      ) : label ? (
        label.slice(0, 2).toUpperCase()
      ) : (
        <Boxes />
      )}
    </span>
  );
}
