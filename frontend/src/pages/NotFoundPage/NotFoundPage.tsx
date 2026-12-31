import { useEffect } from 'react';
import { Compass } from 'lucide-react';
import { useLocation } from 'react-router-dom';
import { PageShell } from '@/components/layout/PageShell';
import { PageNotice } from '@/components/autark-os/PageNotice';

function NotFoundPage() {
  const location = useLocation();

  useEffect(() => {
    document.title = 'Page not found · Autark-OS';
  }, []);

  return (
    <PageShell className="bg-transparent">
      <PageNotice icon={Compass} title="Page not found" message="This bookmark may be out of date. Your apps and their data are unchanged.">
        <p>Requested address</p>
        <code className="rounded-xl bg-slate-800 p-3">{location.pathname}</code>
      </PageNotice>
    </PageShell>
  );
}

export default NotFoundPage;
