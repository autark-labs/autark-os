import { useFieldArray, useForm } from 'react-hook-form';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { ProjectDarkControlButton, ProjectPrimaryButton } from '@/components/primitives/ProjectButtons';
import type { CustomDraft } from '@/types/discover';

type Fields = Omit<CustomDraft, 'generatedSecrets' | 'settings'> & { secrets: string; identity: string };

export function CustomAppForm({ draft, pending, onReview, onBack }: {
  draft?: CustomDraft;
  pending: boolean;
  onReview: (draft: CustomDraft) => void;
  onBack?: () => void;
}) {
  const { register, control, handleSubmit, setValue, watch } = useForm<Fields>({
    defaultValues: {
      ...draft, identity: draft?.settings.join(',') || 'none', secrets: draft?.generatedSecrets.join(', ') || '',
    },
  });
  const { fields, append, remove } = useFieldArray({ name: 'folders', control });
  const submit = handleSubmit(({ identity, secrets, ...input }) => onReview({
    ...input, name: input.name.trim(), image: input.image.trim(), version: input.version.trim(),
    settings: identity === 'none' ? [] : identity.split(','),
    generatedSecrets: secrets.split(',').map(value => value.trim()).filter(Boolean),
  }));

  return (
    <form onSubmit={submit} autoComplete="off" className="grid min-w-0 gap-4">
      <fieldset disabled={pending} className="grid min-w-0 gap-4">
        <label className="grid gap-1">App name
          <Input required maxLength={100} placeholder="My toolbox" {...register('name')} />
        </label>
        <label className="grid gap-1">Public image
          <Input required maxLength={170} placeholder="corentinth/it-tools" {...register('image')} />
          <span className="text-xs text-muted-foreground">Docker Hub uses owner/image or library/image. For GitHub use ghcr.io/owner/image.</span>
        </label>
        <div className="grid grid-cols-2 gap-3">
          <label className="grid min-w-0 gap-1">Version tag
            <Input required maxLength={128} pattern=".*[0-9].*" title="Use a tag containing a number" placeholder="2024.10.22-7ca5933" {...register('version')} />
          </label>
          <label className="grid min-w-0 gap-1">HTTP port
            <Input type="number" min={1} max={65535} required placeholder="80" {...register('port', { valueAsNumber: true })} />
          </label>
        </div>
        <p className="text-xs text-muted-foreground">Use a numbered tag and the container’s web port from the publisher’s instructions. Review contacts the registry to check compatibility.</p>
        <details open={!!(draft?.folders.length || draft?.settings.length || draft?.generatedSecrets.length || draft?.probe || draft?.description || draft?.source || draft?.setup)} className="rounded-lg border border-border p-3">
          <summary className="cursor-pointer font-medium">Storage and advanced settings</summary>
          <div className="mt-3 grid min-w-0 gap-3">
            <p className="text-xs text-muted-foreground">Map private folders to paths inside the container, such as /data, /config or /music. Files outside these folders can disappear on reinstall.</p>
            {fields.map((field, index) => <div key={field.id} className="grid grid-cols-2 items-end gap-2">
              <label className="grid min-w-0 gap-1">Folder name
                <Input required placeholder="state" maxLength={48} {...register(`folders.${index}.name`)} />
              </label>
              <label className="grid min-w-0 gap-1">Container path
                <Input required placeholder="/data" maxLength={160} {...register(`folders.${index}.target`)} />
              </label>
              <ProjectDarkControlButton type="button" size="sm" className="w-fit" onClick={() => remove(index)}>Remove folder</ProjectDarkControlButton>
            </div>)}
            {fields.length < 12 && <ProjectDarkControlButton className="w-fit" type="button" onClick={() => append({ name: 'state' + (fields.length || ''), target: '' })}>Add folder</ProjectDarkControlButton>}
            <label className="grid gap-1">Managed settings
              <Select value={watch('identity')} onValueChange={value => setValue('identity', value)}>
                <SelectTrigger aria-label="Managed settings" className="w-full"><SelectValue /></SelectTrigger>
                <SelectContent>
                  <SelectItem value="none">Image defaults</SelectItem>
                  <SelectItem value="PUID,PGID">PUID and PGID</SelectItem>
                  <SelectItem value="PUID,PGID,TZ">PUID, PGID and TZ</SelectItem>
                </SelectContent>
              </Select>
            </label>
            <label className="grid gap-1">Generated secret names
              <Input placeholder="APP_SECRET, APP_TOKEN" {...register('secrets')} />
              <span className="text-xs text-muted-foreground">Names only, ending in _KEY, _PASSWORD, _SECRET, _PEPPER or _TOKEN. Autark generates the values on install. Never paste passwords or tokens.</span>
            </label>
            <label className="grid gap-1">Health check path<Input placeholder="/" maxLength={150} {...register('probe')} /></label>
            <label className="grid gap-1">Description<Input maxLength={300} {...register('description')} /></label>
            <label className="grid gap-1">Project link<Input type="url" placeholder="https://…" maxLength={500} {...register('source')} /></label>
            <label className="grid gap-1">Setup guide<Input type="url" placeholder="https://…" maxLength={500} {...register('setup')} /></label>
          </div>
        </details>
      </fieldset>
      <div className="flex flex-wrap justify-end gap-2">
        {onBack && <ProjectDarkControlButton type="button" disabled={pending} onClick={onBack}>Back</ProjectDarkControlButton>}
        <ProjectPrimaryButton disabled={pending} type="submit">{pending ? 'Checking image…' : 'Review recipe'}</ProjectPrimaryButton>
      </div>
    </form>
  );
}
