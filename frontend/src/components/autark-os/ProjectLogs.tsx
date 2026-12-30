import { useState } from 'react';
import { Logs, RefreshCw } from 'lucide-react';
import { apiErrorMessage } from '@/api/httpClient';
import { Button } from '@/components/ui/button';
import { useProjectLogs } from '@/repositories/discoverRepository';
import { ProjectDisclosure } from './ProjectDialogContent';

export function ProjectLogs({ id, services }: { id: string; services: string[] }) {
  const [open, setOpen] = useState(false);
  const [selected, select] = useState('');
  const service = services.includes(selected) ? selected : services[0];
  return (
    <ProjectDisclosure title="Service logs" icon={Logs} onOpenChange={setOpen}>
      {!service ? (
        <p>No container logs are available. Check Activity for the last deployment result.</p>
      ) : (
        <>
          <label className="grid gap-1 text-sm font-semibold">
            Service
            <select
              className="h-10 min-w-0 rounded-lg border px-2"
              value={service}
              onChange={event => select(event.target.value)}
            >
              {services.map(name => <option key={name}>{name}</option>)}
            </select>
          </label>
          <p className="text-xs">Up to 80 recent lines. Check for private information before sharing.</p>
          <div className="grid min-h-56 min-w-0 gap-2">
            {open && <LogTail id={id} service={service} />}
          </div>
        </>
      )}
    </ProjectDisclosure>
  );
}

function LogTail({ id, service }: { id: string; service: string }) {
  const logs = useProjectLogs(id, service);
  return (
    <>
      <div className="min-w-0" aria-busy={logs.isFetching}>
        {logs.error ? (
          <p role="alert" className="text-red-800">{apiErrorMessage(logs.error)}</p>
        ) : logs.isPending ? (
          <p role="status">Reading logs…</p>
        ) : logs.data.length ? (
          <pre
            aria-label={service + ' logs'}
            tabIndex={0}
            className="max-h-64 overflow-y-auto rounded-lg bg-slate-950 p-3 font-mono text-xs leading-relaxed whitespace-pre-wrap text-slate-100 [overflow-wrap:anywhere]"
          >
            {logs.data.join('\n')}
          </pre>
        ) : (
          <p role="status">This service hasn’t written any logs yet.</p>
        )}
      </div>
      <Button
        className="w-fit self-end"
        variant="outline"
        disabled={logs.isFetching}
        onClick={() => void logs.refetch()}
      >
        <RefreshCw />
        {logs.error ? 'Try again' : 'Refresh logs'}
      </Button>
    </>
  );
}
