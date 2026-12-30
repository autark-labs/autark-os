import { useEffect, useRef, useState } from 'react';
import { ProjectDarkControlButton, ProjectPrimaryButton, ProjectWarningButton } from '@/components/primitives/ProjectButtons';
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle, DialogTrigger } from '@/components/ui/dialog';
import { Checkbox } from '@/components/ui/checkbox';
import { apiErrorMessage } from '@/api/httpClient';
import { showActionNotification } from '@/lib/actionNotifications';
import { useCustomRecipes } from '@/repositories/discoverRepository';
import type { CustomApproval, CustomDefinition, CustomDraft, CustomEntry } from '@/types/discover';
import { CustomAppForm } from './CustomAppForm';
import { exportContribution } from './extensions/CustomRecipe';

type CatalogChange = (id?: string) => Promise<void>;

export function CustomAppsDialog({ onChange }: { onChange: CatalogChange }) {
  const [open, setOpen] = useState(false);
  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogTrigger asChild><ProjectDarkControlButton type="button">Private recipes</ProjectDarkControlButton></DialogTrigger>
      <DialogContent className="max-h-[90dvh] min-w-0 grid-cols-1 overflow-y-auto sm:max-w-lg">
        <CustomApps onChange={async id => { setOpen(false); await onChange(id); }} />
      </DialogContent>
    </Dialog>
  );
}

function CustomApps({ onChange }: { onChange: CatalogChange }) {
  const { library, preview, change } = useCustomRecipes();
  const [draft, setDraft] = useState<CustomDraft>();
  const [selected, setSelected] = useState<CustomEntry>();
  const [creating, setCreating] = useState(false);
  const [trusted, setTrusted] = useState(false);
  const [revoking, setRevoking] = useState(false);
  const data = library.data;
  const review = selected?.definition ?? preview.data?.definition;
  const form = data?.configurable && (creating || !data.entries.length);
  const title = revoking ? 'Revoke approval?' : review ? 'Review custom app' : form ? 'Add a custom app' : 'Custom apps';

  const heading = useRef<HTMLSpanElement>(null);
  useEffect(() => { heading.current?.focus(); }, [title]);

  function back() {
    if (revoking) { setRevoking(false); return; }
    if (selected) setSelected(undefined);
    else if (preview.data) preview.reset();
    else { setCreating(false); setDraft(undefined); preview.reset(); }
    setTrusted(false);
    change.reset();
  }

  async function save(request: CustomApproval) {
    const entry = await change.mutateAsync(request).catch(() => null);
    if (!entry) return;
    showActionNotification({ ok: true, title: entry.approved ? 'Custom app approved' : 'Approval revoked',
      message: entry.approved ? 'Saved to Discover. Installation requires a separate review.' : 'Installed apps and data are unchanged.' });
    await onChange(entry.approved ? entry.definition.id : undefined);
  }

  return <>
    <DialogHeader>
      <DialogTitle><span ref={heading} tabIndex={-1}>{title}</span></DialogTitle>
      <DialogDescription>{revoking ? 'This removes the listing from Discover and blocks new installations. Running apps and their data stay in My Apps. You can restore the same approval later.'
        : 'Private to this server. You maintain these recipes and their backups. Saving a recipe never installs an app.'}</DialogDescription>
    </DialogHeader>
    {library.isLoading && <p role="status">Loading private recipes…</p>}
    {library.isError && <div role="alert">{apiErrorMessage(library.error)} <ProjectDarkControlButton onClick={() => void library.refetch()}>Retry</ProjectDarkControlButton></div>}
    {data && !data.configurable && <p>A server administrator manages these recipes with a snapshot. In Discover, select All apps and filter by Custom to see approved listings.</p>}
    {data?.configurable && (review ? <>
      <RecipeReview definition={review} architecture={data.architecture} />
      {!selected?.approved && <label className="flex items-start gap-2">
        <Checkbox className="mt-0.5" checked={trusted} onCheckedChange={value => setTrusted(value === true)} />
        <span>I trust this publisher and approve only this exact image and recipe. I accept the risks of using an unverified app.</span>
      </label>}
      {selected && !revoking && <div className="grid gap-2">
        <p className="text-xs text-muted-foreground">Export a contribution draft with public links, descriptions and secret names. Review the text before sharing. Secret values and local approvals stay private.</p>
        <ProjectDarkControlButton className="w-fit" onClick={() => exportContribution(review)}>Export recipe</ProjectDarkControlButton>
      </div>}
      <div className="flex flex-wrap justify-end gap-2">
        <ProjectDarkControlButton disabled={change.isPending} onClick={back}>{selected ? 'Back' : 'Edit recipe'}</ProjectDarkControlButton>
        {selected?.approved ? revoking
          ? <ProjectWarningButton disabled={change.isPending} onClick={() => void save({ id: review.id, pin: selected.pin, approved: false })}>Confirm revocation</ProjectWarningButton>
          : <>
            <ProjectDarkControlButton onClick={() => setRevoking(true)}>Revoke approval</ProjectDarkControlButton>
            <ProjectPrimaryButton onClick={() => void onChange(review.id)}>View in Discover</ProjectPrimaryButton>
          </>
          : <ProjectPrimaryButton disabled={!trusted || change.isPending} onClick={() => {
            if (selected) void save({ id: review.id, pin: selected.pin, approved: true });
            else if (preview.data) void save({ reviewId: preview.data.reviewId });
          }}>{selected ? 'Restore approval' : 'Approve and save'}</ProjectPrimaryButton>}
      </div>
      {change.isPending && <p role="status">Updating Discover…</p>}
    </> : form ? <CustomAppForm draft={draft} pending={preview.isPending}
      onBack={data.entries.length ? back : undefined}
      onReview={input => { setDraft(input); preview.mutate(input); }} /> : <>
        <ProjectPrimaryButton className="w-fit" onClick={() => setCreating(true)}>Add a custom app</ProjectPrimaryButton>
        {data.entries.map(entry => <button key={entry.definition.id} type="button" className="grid min-w-0 gap-1 rounded-lg border border-border p-3 text-left hover:bg-muted" onClick={() => setSelected(entry)}>
          <span className="break-words font-medium">{entry.definition.name} · {entry.approved ? 'Approved' : 'Revoked'}</span>
          <span className="break-all text-xs text-muted-foreground">{entry.definition.image.registry || 'docker.io'}/{entry.definition.image.repository} · {entry.definition.image.version}</span>
        </button>)}
    </>)}
    {(preview.error || change.error) && <p role="alert" className="text-app-status-warning-text">{apiErrorMessage(preview.error || change.error)}</p>}
  </>;
}

function RecipeReview({ definition: app, architecture }: { definition: CustomDefinition; architecture: string }) {
  return <section className="grid min-w-0 gap-2 break-words rounded-lg border border-border p-3 leading-5">
    <h3 className="font-semibold">{app.name} · Custom</h3>
    <p>{app.description}</p>
    <p className="break-words">{app.image.registry || 'docker.io'}/{app.image.repository} · {app.image.version} · Linux {architecture}</p>
    <code className="select-all break-all text-xs text-muted-foreground">{app.image.digest}</code>
    <a href={app.source} target="_blank" rel="noreferrer" className="break-all text-app-accent underline">{app.source}</a>
    {app.setup !== app.source && <a href={app.setup} target="_blank" rel="noreferrer" className="break-all text-app-accent underline">{app.setup}</a>}
    <p>One unprivileged container. A free port on 127.0.0.1 will forward to HTTP port {app.web.port}. Health check at <code>{app.probe}</code>.</p>
    {app.folders.length ? <div>Private storage
      {app.folders.map(folder => <p key={folder.name} className="break-all font-mono text-xs">{folder.name} → {folder.target}</p>)}
    </div> : <p>No persistent folders. Container files can disappear on reinstall.</p>}
    {!!app.settings.length && <p>Managed user and group 1000{app.settings.includes('TZ') && ', time zone Etc/UTC'}. Check folder permissions.</p>}
    {!!app.generatedSecrets.length && <p>Generated on install · {app.generatedSecrets.join(', ')}. Back up the secret file with the app data.</p>}
  </section>;
}
