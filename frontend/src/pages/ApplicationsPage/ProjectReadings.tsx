import { Cpu, MemoryStick } from 'lucide-react';
import { projectStopped, type ProjectSamples, type ProjectUsage, type ProjectView } from '@/types/compose';

const colors = ['#8c61ec', '#e87638', '#159d89', '#397bda', '#eb8139', '#bc5d3a', '#2588a2', '#c55683'];
const accents: Record<string, string> = {
  clickahabit: colors[0],
  mealie: colors[1],
  'uptime-kuma': colors[2],
  memos: colors[3],
  freshrss: colors[4],
  audiobookshelf: colors[5],
  homebox: colors[3],
  navidrome: colors[2],
};

export function projectColor(project: Pick<ProjectView, 'template' | 'id'>) {
  const key = project.template || project.id;
  const index = [...key].reduce((hash, char) => (hash * 31 + char.charCodeAt(0)) | 0, 0);
  return accents[key] ?? colors[Math.abs(index) % colors.length];
}

function memory(bytes: number) {
  if (bytes >= 1024 ** 3) return Number((bytes / 1024 ** 3).toFixed(1)) + ' GB';
  if (bytes > 0 && bytes < 1024 ** 2) return '<1 MB';
  return Math.round(bytes / 1024 ** 2) + ' MB';
}

export function AppTotals({
  projects,
  samples,
  capacity,
}: {
  projects: ProjectView[];
  samples?: ProjectSamples;
  capacity?: number;
}) {
  const active = projects.filter(project => !projectStopped(project));
  const readings = active.flatMap(project => {
    const latest = samples?.[project.id]?.at(-1);
    return latest ? [{ project, ...latest }] : [];
  });
  const complete = readings.length === active.length;
  return (
    <div className="grid gap-3 md:grid-cols-2 md:gap-5" role="group" aria-label="Total resource use across all apps">
      {(['cpuPercent', 'memoryBytes'] as const).map(key => {
        const cpu = key === 'cpuPercent';
        const total = readings.reduce((sum, sample) => sum + sample[key], 0);
        const limit = cpu ? 100 : capacity;
        const value = cpu ? total.toFixed(1) + '%' : memory(total) + (capacity ? ' of ' + memory(capacity) : '');
        return (
          <section key={key} className="rounded-2xl border border-white/10 bg-slate-800/70 px-4 py-3 sm:px-5 sm:py-4">
            <div className="flex flex-wrap items-center justify-between gap-1">
              <h2 className="flex items-center gap-2 text-sm font-medium text-slate-200 [&_svg]:size-5 [&_svg]:text-cyan-200">
                {cpu ? <Cpu /> : <MemoryStick />}
                {cpu ? 'Total CPU' : 'Total memory'}
              </h2>
              <strong className="text-base tracking-tight tabular-nums sm:text-lg">{complete ? value : 'Unavailable'}</strong>
            </div>
            <div className="mt-2 flex h-2 overflow-hidden rounded-full bg-slate-950/60 sm:mt-3">
              {complete &&
                !!limit &&
                readings.map(row => (
                  <span
                    key={row.project.id}
                    title={row.project.name + ' · ' + (cpu ? row.cpuPercent.toFixed(1) + '%' : memory(row.memoryBytes))}
                    style={{ backgroundColor: projectColor(row.project), width: (100 * row[key]) / limit + '%' }}
                  />
                ))}
            </div>
          </section>
        );
      })}
    </div>
  );
}

export function ProjectReadings({ project, samples }: { project?: ProjectView; samples?: ProjectUsage[] }) {
  const history = !project || projectStopped(project) ? [] : (samples ?? []);
  const latest = history.at(-1);
  const peak = Math.max(1, ...history.map(sample => sample.cpuPercent));
  const points = history
    .map((sample, index) => [1 + (150 * index) / Math.max(1, history.length - 1), 33 - (30 * sample.cpuPercent) / peak].join(','))
    .join(' ');
  return (
    <div className="flex min-w-0 items-center gap-4 text-xs tabular-nums sm:gap-6">
      <div>
        CPU<b className="mt-0.5 block text-base tracking-tight">{latest ? latest.cpuPercent.toFixed(1) + '%' : '—'}</b>
      </div>
      <div>
        Memory<b className="mt-0.5 block text-base tracking-tight">{latest ? memory(latest.memoryBytes) : '—'}</b>
      </div>
      {project && history.length > 1 ? (
        <svg
          aria-label="Recent CPU usage"
          role="img"
          className="h-10 min-w-0 flex-1"
          viewBox="0 0 152 36"
          preserveAspectRatio="none"
        >
          <polygon fill={projectColor(project)} opacity=".12" points={'1,36 ' + points + ' 151,36'} />
          <polyline points={points} stroke={projectColor(project)} strokeWidth="2" fill="none" strokeLinejoin="round" />
        </svg>
      ) : (
        <span className="min-w-0 flex-1 text-right text-xs opacity-75">
          {latest ? 'Collecting history' : !project || projectStopped(project) ? '' : 'Usage unavailable'}
        </span>
      )}
    </div>
  );
}
