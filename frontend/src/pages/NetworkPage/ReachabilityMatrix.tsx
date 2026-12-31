import { useEffect, useRef, useState } from 'react';
import { ArrowUpRight, Copy, GripVertical, LoaderCircle, Network, Server, Wifi } from 'lucide-react';
import { Link } from 'react-router-dom';
import { apiErrorMessage } from '@/api/httpClient';
import { DisabledAction } from '@/components/autark-os/DisabledAction';
import { ProjectIcon } from '@/components/autark-os/ProjectIcon';
import { ProjectPrimaryButton } from '@/components/primitives/ProjectButtons';
import { showActionNotification } from '@/lib/actionNotifications';
import { copyText } from '@/lib/copyText';
import { useAccessPreview, useProjectAction, useProjectCatalog } from '@/repositories/discoverRepository';
import { activeJobs, useAutarkOsJobsQuery } from '@/repositories/jobRepository';
import type { ManagedProject } from '@/repositories/applicationStateRepository.logic';
import { projectLinks, projectStopped, projectZone, type ProjectAudience, type ProjectView } from '@/types/compose';
import { applicationDeepLinkForManagedApp } from '../ApplicationsPage/extensions/ApplicationsPage.deepLinks';

const zones = {
  server: {
    name: 'This server',
    icon: Server,
    hint: 'Only on the computer running Autark-OS.',
    color: 'border-cyan-300/25 bg-cyan-400/10 text-cyan-200',
  },
  lan: {
    name: 'Home network',
    icon: Wifi,
    hint: 'Anyone on your home network can connect over HTTP.',
    color: 'border-orange-300/25 bg-orange-400/10 text-orange-200',
  },
  private: {
    name: 'Tailscale',
    icon: Network,
    hint: 'Only devices allowed by your Tailscale rules.',
    color: 'border-violet-300/30 bg-violet-400/10 text-violet-200',
  },
};
const audiences = {
  ...zones,
  both: {
    name: 'Home network and Tailscale',
    hint: 'Anyone on your home network can connect over HTTP. Devices allowed by your Tailscale rules can also connect over HTTPS.',
  },
};
const choices = Object.keys(audiences) as ProjectAudience[];
const columns = Object.keys(zones) as Array<keyof typeof zones>;

// Keep every LAN exposure visible in the Home network column, including dual access.
function column(audience?: ProjectAudience | 'none') {
  return audience === 'both' ? 'lan' : audience;
}

type Move = { id: string; from: ProjectAudience; to: ProjectAudience; stopped: boolean };

async function copyAddress(url: string) {
  const result = await copyText(url);
  showActionNotification(
    result.ok
      ? { ok: true, severity: 'success', title: 'Link copied', message: 'Ready to paste.' }
      : { ok: false, severity: 'warning', title: 'Copy unavailable', message: result.message },
  );
}

function AccessChange({
  app,
  move,
  preview,
  cancel,
  disabled,
}: {
  app: ProjectView;
  move: Move;
  preview: ReturnType<typeof useAccessPreview>;
  cancel: () => void;
  disabled: boolean;
}) {
  const apply = useProjectAction();
  const panel = useRef<HTMLDivElement>(null);
  useEffect(() => {
    panel.current?.focus({ preventScroll: true });
    panel.current?.scrollIntoView({
      block: 'center',
      behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth',
    });
  }, [move]);

  const review = preview.data;
  const failed = preview.error || apply.error;
  const changed = app.audience !== move.from || projectStopped(app) !== move.stopped;
  const blocked = disabled || changed || !review || apply.isPending || !!failed;
  const reason = changed
    ? 'App status changed. Choose access again.'
    : disabled
      ? 'Wait for a current app status.'
      : failed
        ? apiErrorMessage(failed)
        : apply.isPending
          ? 'Saving access…'
          : 'Checking access…';

  return (
    <div
      role="group"
      aria-label={'Confirm access for ' + app.name}
      ref={panel}
      tabIndex={-1}
      className="grid gap-2 rounded-xl bg-sky-50 p-4 text-sm text-slate-900 shadow-md outline-none [overflow-wrap:anywhere]"
      onKeyDown={e => {
        if (e.key === 'Escape' && !apply.isPending) cancel();
      }}
    >
      <strong>{app.name}</strong>
      <p className="text-xs font-semibold">
        {audiences[move.from].name} → {audiences[move.to].name}
      </p>
      <p>{audiences[move.to].hint}</p>
      <p className="text-xs">
        {move.stopped
          ? 'The app stays stopped until you start it.'
          : column(move.to) === 'lan' || column(move.from) === 'lan'
            ? 'The app may briefly restart.'
            : 'No restart needed.'}
      </p>
      {review && <code className="text-xs">{review.address}</code>}
      {blocked && (
        <p role={failed ? 'alert' : 'status'} className="text-xs font-medium">
          {reason}
        </p>
      )}
      {failed && (move.to === 'private' || move.to === 'both') && (
        <Link className="underline" to="/access?tab=advanced">
          Check Tailscale setup
        </Link>
      )}
      <div className="mt-1 flex flex-wrap items-center justify-end gap-2">
        <button className="cursor-pointer p-2 font-medium" disabled={apply.isPending} onClick={cancel}>
          Cancel
        </button>
        <DisabledAction disabled={blocked} reason={reason}>
          <ProjectPrimaryButton
            size="sm"
            disabled={blocked}
            onClick={() => {
              if (blocked || !review) return;
              apply.mutate(
                { projectId: app.id, reviewId: review.id, manageYaml: review.manageYaml },
                {
                  onSuccess: cancel,
                },
              );
            }}
          >
            Apply change
          </ProjectPrimaryButton>
        </DisabledAction>
      </div>
    </div>
  );
}

function AppAddress({ app, url, label, canOpen }: { app: ProjectView; url: string; label: string; canOpen: boolean }) {
  const name = app.name + (app.audience === 'both' ? ' · ' + label : '');
  return (
    <div className="flex items-center gap-1 border-t border-white/10 pt-1 text-slate-200">
      <button
        className="flex min-w-0 flex-1 cursor-pointer items-center gap-2 py-2 text-xs hover:text-white"
        aria-label={'Copy address for ' + name}
        title={url}
        onClick={() => void copyAddress(url)}
      >
        <Copy className="size-3.5 shrink-0" />
        <span className="min-w-0 truncate">
          {app.audience === 'both' && <strong>{label} · </strong>}
          {url.replace(/^https?:\/\//, '')}
        </span>
      </button>
      {canOpen && (
        <a
          href={url}
          target="_blank"
          rel="noopener noreferrer"
          draggable={false}
          aria-label={'Open ' + name}
          title={'Open · ' + label}
          className="rounded-lg bg-white/5 p-2 hover:bg-white/15"
        >
          <ArrowUpRight className="size-4" />
        </a>
      )}
    </div>
  );
}

type Props = { projects: ManagedProject[]; stale: boolean; focus: string | null };

export function ReachabilityMatrix({ projects, stale, focus }: Props) {
  const [expanded, expand] = useState<string | null>(focus);
  const preview = useAccessPreview();
  const move = preview.variables;
  const [drag, setDrag] = useState<ManagedProject>();
  const [over, setOver] = useState<keyof typeof zones>();
  const templates = useProjectCatalog().data;
  const jobs = activeJobs(useAutarkOsJobsQuery().data);
  const moving = projects.find(app => app.id === move?.id);
  const busy = (app: ManagedProject) => !!app.activeOperation || jobs.some(job => job.subjectId === app.id);
  const blocked = (app: ManagedProject) => stale || busy(app) || !(projectStopped(app) || app.status === 'Running');

  useEffect(() => {
    if (focus) document.getElementById('access-' + focus)?.scrollIntoView({ block: 'center' });
  }, [focus]);

  function choose(app: ManagedProject, to: ProjectAudience) {
    const from = projectZone(app);
    if (!from || from === to || blocked(app)) return;
    expand(null);
    preview.mutate({ id: app.id, from, to, stopped: projectStopped(app) });
  }

  function cancel() {
    preview.reset();
    document.getElementById('access-' + move?.id)?.focus();
  }

  function endDrag() {
    setDrag(undefined);
    setOver(undefined);
  }

  return (
    <>
      <p className="flex items-center gap-1 text-xs text-slate-300">
        <GripVertical className="hidden size-4 md:block" />
        <span className="hidden md:inline">Drag an app to another column or select it to change access.</span>
        <span className="md:hidden">Tap an app to change access.</span>
      </p>
      <div className="grid items-stretch gap-4 lg:grid-cols-3">
        {columns.map(zone => {
          const { name, icon: Icon, color, hint } = zones[zone];
          const apps = projects.filter(app => column(app.audience) === zone);
          const allowed = drag && column(drag.audience) !== zone;
          return (
            <section
              key={zone}
              aria-label={name}
              className={
                'min-w-0 space-y-3 rounded-2xl border p-3 sm:p-4 ' +
                color +
                (allowed && over === zone ? ' ring-2 ring-current' : '')
              }
              onDragOver={e => {
                if (allowed) {
                  e.preventDefault();
                  e.dataTransfer.dropEffect = 'move';
                  setOver(zone);
                }
              }}
              onDragLeave={e => {
                if (!e.currentTarget.contains(e.relatedTarget as Node | null)) setOver(undefined);
              }}
              onDrop={e => {
                e.preventDefault();
                if (allowed) choose(drag, zone);
                endDrag();
              }}
            >
              <div className="flex items-center gap-2">
                <Icon className="size-8 rounded-xl bg-white/5 p-1.5" />
                <h2 className="text-lg font-semibold tracking-tight">{name}</h2>
                <span className="ml-auto rounded-lg bg-white/5 px-2.5 py-1 text-xs font-bold">{apps.length}</span>
              </div>
              <p className="text-[13px] leading-5 text-slate-200 lg:min-h-10">{hint}</p>
              {moving && move && column(move.to) === zone && (
                <AccessChange
                  key={moving.id}
                  app={moving}
                  move={move}
                  preview={preview}
                  disabled={blocked(moving)}
                  cancel={cancel}
                />
              )}
              {!apps.length && column(move?.to) !== zone && (
                <p className="rounded-xl border border-dashed border-white/15 px-2 py-6 text-center text-sm text-slate-300">
                  {allowed ? 'Drop here to review' : 'No apps here'}
                </p>
              )}
              {apps.map(app => {
                const open = expanded === app.id;
                const { local, openLocal, privateUrl } = projectLinks(app);
                const canDrag = !blocked(app) && !moving;
                const pending = busy(app);
                return (
                  <article
                    key={app.id}
                    draggable={canDrag}
                    aria-label={app.name}
                    onDragStart={e => {
                      if (!canDrag) {
                        e.preventDefault();
                        return;
                      }
                      e.dataTransfer.effectAllowed = 'move';
                      e.dataTransfer.setData('text/plain', app.name);
                      setDrag(app);
                    }}
                    onDragEnd={endDrag}
                    className={
                      'space-y-2 rounded-2xl border border-white/10 bg-slate-900/85 p-3 text-white shadow-sm ' +
                      (drag?.id === app.id ? 'opacity-50' : open || moving?.id === app.id ? 'ring-1 ring-sky-200' : '')
                    }
                  >
                    <button
                      id={'access-' + app.id}
                      aria-label={'Change access for ' + app.name}
                      aria-expanded={open}
                      className="flex w-full min-w-0 cursor-pointer items-center gap-3 text-left"
                      onClick={() => expand(open ? null : app.id)}
                    >
                      <ProjectIcon
                        name={app.name}
                        template={templates?.find(t => t.id === app.template)}
                        className="pointer-events-none size-10"
                      />
                      <span className="min-w-0 flex-1">
                        <strong className="block truncate font-semibold">{app.name}</strong>
                        <span role="status" className="flex items-center gap-1.5 text-xs text-slate-300">
                          {pending ? (
                            <LoaderCircle className="size-3 animate-spin" />
                          ) : (
                            <span
                              className={
                                'size-1.5 rounded-full ' +
                                (app.accessIssue
                                  ? 'bg-amber-300'
                                  : app.status === 'Running'
                                    ? 'bg-emerald-300'
                                    : 'bg-slate-400')
                              }
                            />
                          )}
                          {pending ? 'Updating…' : app.status}
                          {app.audience === 'both' && <span className="text-violet-200">+ Tailscale</span>}
                        </span>
                      </span>
                      {canDrag && <GripVertical className="hidden size-4 cursor-grab text-slate-400 lg:block" />}
                    </button>
                    {app.accessIssue && <p className="text-xs text-amber-200">{app.accessIssue}</p>}
                    {!stale && !pending && privateUrl && (
                      <AppAddress app={app} url={privateUrl} label={zones.private.name} canOpen />
                    )}
                    {!stale && !pending && local && (
                      <AppAddress app={app} url={local} label={name} canOpen={!!openLocal} />
                    )}
                    {open && (
                      <div className="grid gap-2 rounded-xl bg-sky-50 p-3 text-sm text-slate-900">
                        {blocked(app) || moving ? (
                          <p>
                            {stale
                              ? 'Refresh app status first.'
                              : moving
                                ? 'Finish the pending access change first.'
                                : pending
                                  ? 'Wait for the current task to finish.'
                                  : 'Check the services in My Apps first.'}
                          </p>
                        ) : (
                          <>
                            <strong>Change access to</strong>
                            {choices
                              .filter(to => to !== app.audience)
                              .map(to => (
                                <button
                                  key={to}
                                  className="cursor-pointer rounded-lg border border-slate-300 bg-white px-3 py-2 text-left font-medium hover:bg-sky-100"
                                  onClick={() => choose(app, to)}
                                >
                                  {audiences[to].name}
                                </button>
                              ))}
                          </>
                        )}
                        <details className="text-xs [overflow-wrap:anywhere]">
                          <summary className="cursor-pointer py-1 font-medium">Technical details</summary>
                          <p>
                            HTTP · {app.address}:{app.port}
                          </p>
                          {!stale && !pending && privateUrl && <p>{privateUrl}</p>}
                          {app.services.map(service => (
                            <p key={service}>{service}</p>
                          ))}
                          {app.ownerManaged && <p>Your custom Compose settings are preserved.</p>}
                        </details>
                        <Link className="font-medium underline" to={applicationDeepLinkForManagedApp(app.id)}>
                          Manage app
                        </Link>
                      </div>
                    )}
                  </article>
                );
              })}
            </section>
          );
        })}
      </div>
    </>
  );
}
