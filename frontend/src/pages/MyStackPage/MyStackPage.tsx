import { Link } from 'react-router-dom';
import { Camera, Home, Network, Radar, RefreshCw, Server, ShieldCheck, Tv } from 'lucide-react';
import type { LucideIcon } from 'lucide-react';
import { PageHeader } from '@/components/layout/PageHeader';
import { PageShell } from '@/components/layout/PageShell';
import { ProjectDarkControlButton, ProjectPrimaryButton } from '@/components/primitives/ProjectButtons';
import { StatusPill } from '@/components/primitives/StatusPill';
import { ProjectEmptyState } from '@/components/primitives/EmptyState';
import { ProjectInset, ProjectPanel } from '@/components/primitives/Surface';
import { apiErrorMessage } from '@/api/httpClient';
import { showActionErrorNotification, showActionNotification } from '@/lib/actionNotifications';
import {
  useMyStackRepository,
  useUpdateReplacementStatusMutation,
} from '@/repositories/networkRepository';
import type { MyStackItem, ReplacementStatus } from '@/types/network';

const categoryIcons: Record<string, LucideIcon> = {
  CAMERA: Camera,
  MEDIA: Tv,
  NETWORK: Network,
  SERVER: Server,
  SMART_HOME: Home,
  UNKNOWN: ShieldCheck,
};

function MyStackPage() {
  const repository = useMyStackRepository();
  const updateReplacementStatus = useUpdateReplacementStatusMutation();

  async function markReplacementStatus(itemId: string, replacementStatus: ReplacementStatus) {
    try {
      const result = await updateReplacementStatus.mutateAsync({ itemId, replacementStatus });
      showActionNotification(result, 'Replacement decision updated');
    } catch (error) {
      showActionErrorNotification(error, 'Replacement decision failed');
    }
  }

  const pageError = repository.error ? apiErrorMessage(repository.error, 'Unable to load My Stack.') : null;
  const deviceItems = repository.items.filter((item) => item.stackItemType === 'DEVICE');

  return (
    <PageShell>
      <PageHeader
        description="Keep track of the devices Project OS recognizes on this network and review cloud-dependent hardware at your own pace."
        title="My Stack"
      >
        <div className="flex flex-wrap items-center justify-between gap-3 p-4">
          <div className="flex flex-wrap gap-2">
            <StatusPill tone="neutral">{deviceItems.length} devices</StatusPill>
            <StatusPill tone={deviceItems.some((item) => item.replacementCandidate && item.replacementStatus === 'NOT_REVIEWED') ? 'warning' : 'success'}>
              {deviceItems.filter((item) => item.replacementCandidate && item.replacementStatus === 'NOT_REVIEWED').length} to review
            </StatusPill>
          </div>
          <ProjectDarkControlButton onClick={repository.refresh} size="sm" type="button">
            <RefreshCw className="size-4" />
            Refresh
          </ProjectDarkControlButton>
        </div>
      </PageHeader>

      {pageError && (
        <div className="rounded-xl border border-red-400/30 bg-red-500/10 p-4 text-sm text-red-100">
          {pageError}
        </div>
      )}

      <ProjectPanel className="grid gap-4">
        {repository.isLoading ? (
          <ProjectEmptyState
            className="min-h-[320px]"
            description="Loading saved devices and replacement notes."
            icon={<Radar className="size-5" />}
            mediaClassName="border border-sky-400/20 bg-slate-900 text-sky-100/75"
            title="Loading My Stack"
          />
        ) : deviceItems.length === 0 ? (
          <div className="grid justify-items-center gap-4">
            <ProjectEmptyState
              className="min-h-[320px] w-full"
              description="Claim devices from Access after a discovery scan to start building this view."
              icon={<Radar className="size-5" />}
              mediaClassName="border border-sky-400/20 bg-slate-900 text-sky-100/75"
              title="No saved devices yet"
            />
            <ProjectPrimaryButton asChild>
              <Link to="/access">Review found devices</Link>
            </ProjectPrimaryButton>
          </div>
        ) : (
          <div className="grid gap-3">
            {deviceItems.map((item) => (
              <StackItemCard
                busy={updateReplacementStatus.isPending && updateReplacementStatus.variables?.itemId === item.id}
                item={item}
                key={item.id}
                onReplacementStatus={markReplacementStatus}
              />
            ))}
          </div>
        )}
      </ProjectPanel>
    </PageShell>
  );
}

function StackItemCard({
  busy,
  item,
  onReplacementStatus,
}: {
  busy: boolean;
  item: MyStackItem;
  onReplacementStatus: (itemId: string, replacementStatus: ReplacementStatus) => Promise<void>;
}) {
  const Icon = categoryIcons[item.category] || ShieldCheck;
  const needsReview = item.replacementCandidate && item.replacementStatus === 'NOT_REVIEWED';
  const riskTone = item.cloudDependencyRisk === 'HIGH' ? 'danger' : item.cloudDependencyRisk === 'MEDIUM' ? 'warning' : 'neutral';

  return (
    <ProjectInset className="grid gap-4 md:grid-cols-[minmax(0,1fr)_auto] md:items-center">
      <div className="flex min-w-0 gap-3">
        <span className="grid size-11 shrink-0 place-items-center rounded-xl border border-cyan-300/35 bg-cyan-400/10 text-cyan-100">
          <Icon className="size-5" />
        </span>
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-2">
            <h3 className="truncate text-base font-black text-white">{item.displayName}</h3>
            <StatusPill tone="neutral">{readableCategory(item.category)}</StatusPill>
            {item.replacementCandidate && <StatusPill tone={riskTone}>{item.cloudDependencyRisk.toLowerCase()} cloud dependency</StatusPill>}
            {!item.replacementCandidate && <StatusPill tone="success">No review needed</StatusPill>}
          </div>
          <p className="mt-1 text-sm text-sky-100/65">
            {[item.brand, item.deviceType, item.lastSeenAt ? `Last seen ${shortDate(item.lastSeenAt)}` : null].filter(Boolean).join(' / ') || 'Device details unavailable'}
          </p>
          {item.replacementSummary && <p className="mt-2 max-w-3xl text-sm leading-6 text-orange-100/75">{item.replacementSummary}</p>}
        </div>
      </div>

      <div className="flex flex-wrap gap-2 md:justify-end">
        {needsReview ? (
          <>
            <ProjectPrimaryButton disabled={busy} onClick={() => onReplacementStatus(item.id, 'KEEP')} size="sm" type="button">
              Keep
            </ProjectPrimaryButton>
            <ProjectDarkControlButton disabled={busy} onClick={() => onReplacementStatus(item.id, 'DO_NOT_REPLACE')} size="sm" type="button">
              Do not replace
            </ProjectDarkControlButton>
          </>
        ) : (
          <StatusPill tone={item.replacementStatus === 'KEEP' ? 'success' : item.replacementStatus === 'DO_NOT_REPLACE' ? 'neutral' : 'info'}>
            {readableStatus(item.replacementStatus)}
          </StatusPill>
        )}
      </div>
    </ProjectInset>
  );
}

function readableCategory(category: string) {
  return category.toLowerCase().replaceAll('_', ' ');
}

function readableStatus(status: string) {
  return status.toLowerCase().replaceAll('_', ' ');
}

function shortDate(value: string) {
  return new Date(value).toLocaleString([], { dateStyle: 'short', timeStyle: 'short' });
}

export default MyStackPage;
