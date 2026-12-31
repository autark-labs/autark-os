import type { ReactNode } from 'react';
import { ChevronDown, type LucideIcon } from 'lucide-react';
import { DialogContent } from '@/components/ui/dialog';
import { cn } from '@/lib/utils';
import './project-surface.css';

export function ProjectDialogContent({ children, light = false, compact = false, onCloseAutoFocus }: {
  children: ReactNode; light?: boolean; compact?: boolean; onCloseAutoFocus?: (event: Event) => void;
}) {
  return (
    <DialogContent
      className={cn('project-dialog', light && 'project-light', compact && 'project-install')}
      onCloseAutoFocus={onCloseAutoFocus}
      onOpenAutoFocus={event => {
        if (!(event.target instanceof HTMLElement)) return;
        event.preventDefault();
        event.target.querySelector<HTMLElement>('.project-scroll')?.focus({ preventScroll: true });
      }}
    >
      {children}
    </DialogContent>
  );
}

export function ProjectDialogBody({ children }: { children: ReactNode }) {
  return (
    <div
      tabIndex={-1}
      className="project-scroll"
      onFocusCapture={event => {
        if (event.target instanceof HTMLSelectElement) centerInDialog(event.target.closest('label') ?? event.target);
      }}
    >
      {children}
    </div>
  );
}

// Scroll just the inner panel. Keep the start of oversized sections visible.
export function centerInDialog(target: HTMLElement) {
  const viewport = target.closest<HTMLElement>('.project-scroll');
  if (!viewport) return;
  const bounds = target.getBoundingClientRect();
  const top = viewport.scrollTop + bounds.top - viewport.getBoundingClientRect().top;
  const available = viewport.clientHeight;
  const offset = Math.max(12, (available - bounds.height) / 2);
  // Make room below the last disclosure so it can reach the middle, too.
  const last = viewport.lastElementChild;
  if (last && target.matches('details[open], label:has(select)')) {
    const end = viewport.scrollTop + last.getBoundingClientRect().bottom - viewport.getBoundingClientRect().top;
    const room = Math.max(0, top - offset + available - end);
    viewport.style.setProperty('--scroll-room', room + 'px');
  }
  viewport.scrollTo({
    top: top - offset,
    behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth',
  });
}

export function ProjectDisclosure({ title, icon: Icon, children, onOpenChange }: {
  title: string;
  icon: LucideIcon;
  children: ReactNode;
  onOpenChange?: (open: boolean) => void;
}) {
  return (
    <details
      className="group border-y border-current/15"
      onToggle={event => {
        onOpenChange?.(event.currentTarget.open);
        if (event.currentTarget.open) centerInDialog(event.currentTarget);
      }}
    >
      <summary className="flex cursor-pointer list-none items-center gap-2 py-3 font-semibold">
        <Icon className="size-4" />
        {title}
        <ChevronDown className="ml-auto size-4 group-open:rotate-180" />
      </summary>
      <div className="grid min-w-0 grid-cols-1 gap-3 pb-4">{children}</div>
    </details>
  );
}
