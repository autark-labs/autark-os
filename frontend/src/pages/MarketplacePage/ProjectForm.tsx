import { Settings2 } from 'lucide-react';
import { ProjectDisclosure } from '@/components/autark-os/ProjectDialogContent';
import { Input } from '@/components/ui/input';
import { Textarea } from '@/components/ui/textarea';
import type { ProjectDraft, ProjectField } from '@/types/compose';

function Setting({ field, value, change }: { field: ProjectField; value: string; change: (value: string) => void }) {
  return (
    <label className="grid min-w-0 gap-1">
      {field.label}
      {field.type === 'select' ? (
        <select
          required={field.required}
          className="h-10 rounded-lg border border-input bg-popover px-2"
          value={value}
          onChange={e => change(e.target.value)}
        >
          <option value="">Choose an option</option>
          {field.options?.map(option => (
            <option key={option}>{option}</option>
          ))}
        </select>
      ) : (
        <Input required={field.required} type={field.type} value={value} onChange={e => change(e.target.value)} />
      )}
    </label>
  );
}

type Props = {
  draft: ProjectDraft;
  fields: ProjectField[];
  change: (update: ProjectDraft) => void;
};

export function ProjectForm({ draft, fields, change }: Props) {
  const setting = (f: ProjectField) => (
    <Setting
      field={f}
      key={f.key}
      value={draft.values?.[f.key] ?? f.default ?? ''}
      change={value => change({ values: { ...draft.values, [f.key]: value } })}
    />
  );
  const guided = draft.template || (draft.projectId && draft.yaml === undefined);
  return (
    <>
      {!draft.template && (
        <label className="grid gap-1">
          App name
          <Input required value={draft.name ?? ''} onChange={e => change({ name: e.target.value })} maxLength={70} />
        </label>
      )}
      {guided ? (
        <>
          {fields.filter(f => !f.advanced).map(setting)}
          {(draft.hostPort !== undefined || fields.some(f => f.advanced)) && (
            <ProjectDisclosure icon={Settings2} title="Advanced settings">
              {draft.hostPort !== undefined && (
                <label className="grid gap-1">
                  Server port
                  <Input
                    required
                    type="number"
                    min="1024"
                    max="65535"
                    value={draft.hostPort || ''}
                    onChange={e => change({ hostPort: Number(e.target.value) })}
                  />
                </label>
              )}
              {fields.filter(f => f.advanced).map(setting)}
            </ProjectDisclosure>
          )}
        </>
      ) : (
        <>
          {draft.yaml !== undefined ? (
            <>
              <label className="grid min-w-0 gap-1">
                Compose YAML
                <Textarea
                  className="max-h-80 min-h-56 font-mono"
                  required
                  spellCheck={false}
                  maxLength={32768}
                  value={draft.yaml}
                  onChange={e => change({ yaml: e.target.value })}
                  placeholder={'services:\n  web:\n    image: nginx:alpine\n    ports: ["80"]'}
                />
              </label>
              <p className="text-xs text-muted-foreground">
                Use images, named volumes, environment, restart policies, cpus, mem_limit, depends_on lists and one HTTP
                port. Choose network access at review. Host mounts and privileged options are blocked.
              </p>
            </>
          ) : (
            <ImageFields draft={draft} change={change} />
          )}
          {draft.projectId ? (
            <p className="text-xs text-muted-foreground">
              Keep service names, storage paths and generated secret references unchanged.
            </p>
          ) : (
            <p className="text-xs text-muted-foreground">
              Use <code>{'${KEY_NAME}'}</code> as a whole value for an automatically generated secret. Matching names share
              one value.
            </p>
          )}
        </>
      )}
    </>
  );
}

function ImageFields({ draft, change }: Pick<Props, 'draft' | 'change'>) {
  const options = draft.options ?? {};
  const update = (patch: ProjectDraft['options']) => change({ options: { ...options, ...patch } });
  return (
    <>
      <label className="grid gap-1">
        Image reference
        <Input
          required
          maxLength={320}
          placeholder="nginx:alpine"
          value={draft.image}
          onChange={e => change({ image: e.target.value.trim() })}
        />
      </label>
      <label className="grid gap-1">
        Container HTTP port
        <Input
          type="number"
          min={1}
          max={65535}
          placeholder="Leave blank for a background service"
          value={draft.webPort ?? ''}
          onChange={e =>
            change(
              e.target.value
                ? { webPort: Number(e.target.value) }
                : { webPort: undefined, options: { ...options, hostPort: undefined } },
            )
          }
        />
      </label>
      <label className="grid gap-1">
        Folders to keep
        <Textarea
          placeholder={'/data\n/config'}
          value={draft.folder ?? ''}
          onChange={e => change({ folder: e.target.value })}
        />
        <span className="text-xs text-muted-foreground">
          Enter one folder inside the container per line. Autark creates separate storage for each.
        </span>
      </label>
      <label className="grid gap-1">
        Environment settings
        <Textarea
          placeholder="One NAME=value per line"
          spellCheck={false}
          value={draft.environment ?? ''}
          onChange={e => change({ environment: e.target.value })}
        />
      </label>
      <ProjectDisclosure icon={Settings2} title="Advanced settings">
        {draft.webPort !== undefined && (
          <label className="grid gap-1">
            Server port
            <Input
              type="number"
              min={1024}
              max={65535}
              placeholder="Choose automatically"
              value={options.hostPort ?? ''}
              onChange={e => update({ hostPort: e.target.value ? Number(e.target.value) : undefined })}
            />
          </label>
        )}
        <label className="grid gap-1">
          Restart behavior
          <select
            className="h-10 min-w-0 rounded-lg border border-input bg-popover px-2"
            value={options.restart ?? 'unless-stopped'}
            onChange={e => update({ restart: e.target.value })}
          >
            <option value="unless-stopped">Unless I stop it</option>
            <option value="on-failure">Only after a failure</option>
            <option value="always">Always</option>
            <option value="no">Never</option>
          </select>
        </label>
        <label className="grid gap-1">
          CPU limit (cores)
          <Input
            type="number"
            min={0.01}
            step={0.01}
            placeholder="No limit"
            value={options.cpus ?? ''}
            onChange={e => update({ cpus: e.target.value || undefined })}
          />
        </label>
        <label className="grid gap-1">
          Memory limit (MiB)
          <Input
            type="number"
            min={6}
            placeholder="No limit"
            value={options.memoryMiB ?? ''}
            onChange={e => update({ memoryMiB: e.target.value ? Number(e.target.value) : undefined })}
          />
        </label>
      </ProjectDisclosure>
    </>
  );
}
