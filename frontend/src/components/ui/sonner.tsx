import { FeedbackIcon } from '@/components/autark-os/JobFeedback';
import { createContext, useCallback, useContext, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { Toaster as Sonner, type ToasterProps } from 'sonner';

const NotificationHostContext = createContext<{
  mount: HTMLElement;
  register: (host: HTMLElement) => () => void;
} | null>(null);

export function NotificationHostProvider({ children }: { children: ReactNode }) {
  const [mount] = useState(() => {
    const element = document.createElement('div');
    element.popover = 'manual';
    element.className = 'pointer-events-none fixed inset-0 m-0 size-full max-h-none max-w-none border-0 bg-transparent p-0 text-inherit [&::backdrop]:pointer-events-none';
    return element;
  });
  const [hosts, setHosts] = useState<HTMLElement[]>([]);
  const register = useCallback((host: HTMLElement) => {
    setHosts((current) => [...current, host]);
    return () => setHosts((current) => current.filter((item) => item !== host));
  }, []);
  useLayoutEffect(() => {
    // Move the same portal target: remounting Sonner would lose existing popups.
    (hosts.at(-1) ?? document.body).append(mount);
    // The browser top layer escapes modal transforms/clipping without escaping its focus scope.
    mount.showPopover();
    return () => mount.remove();
  }, [hosts, mount]);
  const value = useMemo(() => ({ mount, register }), [mount, register]);
  return <NotificationHostContext.Provider value={value}>{children}</NotificationHostContext.Provider>;
}

export function NotificationModalHost() {
  const register = useContext(NotificationHostContext)?.register;
  const ref = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    if (ref.current) return register?.(ref.current);
  }, [register]);
  return <div ref={ref} className="contents" />;
}

const Toaster = ({ ...props }: ToasterProps) => {
  const host = useContext(NotificationHostContext);
  if (!host) throw new Error('Toaster requires NotificationHostProvider');
  return createPortal(
  <Sonner
    className="toaster group !pointer-events-auto !w-[calc(100%-2rem)] !max-w-sm"
    offset={16}
    mobileOffset={16}
    icons={{
      success: <FeedbackIcon tone="success" />,
      info: <FeedbackIcon tone="info" />,
      warning: <FeedbackIcon tone="warning" />,
      error: <FeedbackIcon tone="error" />,
    }}
    theme="light"
    toastOptions={{
      classNames: {
        toast: 'feedback-card !w-full !gap-3 !rounded-2xl !border-sky-100 !bg-[#edf9ff] !p-3.5 !text-[#11283c]',
        icon: '!m-0 !size-auto !shrink-0',
        content: 'min-w-0 flex-1',
        title: 'line-clamp-2 !text-sm !font-semibold',
        description: '!text-[13px] !text-[#425e72]',
        actionButton: '!m-0 !shrink-0 !bg-transparent !px-1 !text-[13px] !font-semibold !text-cyan-800',
        closeButton: '!bg-white !text-slate-800',
      },
    }}
    {...props}
  />, host.mount);
};

export { Toaster };
