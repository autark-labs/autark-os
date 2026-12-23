import { useQuery } from '@tanstack/react-query';
import { appDrive, type DriveChoice } from '@/api/appDrive';
import { ProjectDarkControlButton } from '@/components/primitives/ProjectButtons';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { formatStorageBytes } from '@/pages/StoragePage/StoragePage.presentation';

export function useAppDrives(enabled: boolean) {
  return useQuery({ queryKey: ['storage', 'app-drive'], queryFn: appDrive.status, enabled, retry: false });
}

export function AppDrivePicker({ drives, selected, onSelect, setup = false }: {
  drives: ReturnType<typeof useAppDrives>;
  selected?: string;
  onSelect: (drive?: DriveChoice) => void;
  setup?: boolean;
}) {
  const data = drives.data;
  return <details className="rounded-xl border border-border p-3 text-sm">
    <summary className="cursor-pointer font-semibold text-cyan-200">Choose another drive</summary>
    <div className="mt-3 grid gap-3">
      {drives.isFetching ? <p role="status">Checking drives…</p> : drives.error || !data ?
        <p role="alert">Couldn’t check drives. Try again.</p> : !data.connected ?
          <p role="alert">Reconnect the original app drive before making changes.</p> : <>
            <RadioGroup aria-label="App drive" value={selected ?? 'current'}
              onValueChange={id => onSelect(data.choices.find(choice => choice.id === id))}>
              {setup && <label className="flex items-center gap-3"><RadioGroupItem value="current" />{data.current} · Current drive</label>}
              {data.choices.map((drive, index) => <label key={index} className="flex items-center gap-3 py-1">
                <RadioGroupItem disabled={!!drive.reason} value={drive.id} />
                <span>{drive.label} · {drive.reason || formatStorageBytes(drive.free) + ' free'}</span>
              </label>)}
            </RadioGroup>
            {!data.choices.some(choice => !choice.reason) && <p>No other drive is ready. Connect a dedicated Linux drive set to mount at startup.</p>}
          </>}
      <ProjectDarkControlButton type="button" disabled={drives.isFetching} onClick={() => void drives.refetch()}>Check again</ProjectDarkControlButton>
    </div>
  </details>;
}
