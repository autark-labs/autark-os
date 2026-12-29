import { forwardRef, type ComponentPropsWithoutRef } from 'react';
import { Cable } from 'lucide-react';
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle, DialogTrigger } from '@/components/ui/dialog';
import { privateConnection } from '@/lib/appBrowserAccess';

/** A remote browser must never navigate to its own localhost as if it were the server. */
export const AppBrowserLink = forwardRef<HTMLAnchorElement, ComponentPropsWithoutRef<'a'>>(function AppBrowserLink({ href, className, children, ...props }, ref) {
  const connection = href && privateConnection(href);
  if (connection) {
    const label = props['aria-label']?.replace(/^Open /, 'Connection steps for ') || 'Connection steps';
    return (
      <Dialog>
        <DialogTrigger asChild>
          <button type="button" className={className} title={label} aria-label={label} onClick={event => event.stopPropagation()}>
            {props['aria-label'] ? <Cable className="size-4" /> : 'Connection steps'}
          </button>
        </DialogTrigger>
        <DialogContent onClick={event => event.stopPropagation()}>
          <DialogHeader>
            <DialogTitle>Connect privately</DialogTitle>
            <DialogDescription>This app listens only on the server. You can use a browser on that server or connect from this device with SSH.</DialogDescription>
          </DialogHeader>
          <ol className="grid list-decimal gap-3 pl-5 text-sm leading-6">
            <li>On this device, replace <code>user@server</code> with your SSH login and the address of the machine running Autark-OS. For a virtual machine, use the guest’s address.</li>
            <li>Run this command and keep the terminal open.
              <code className="mt-2 block select-all break-all rounded bg-muted p-3">{connection.command}</code>
            </li>
            <li>After connecting, open <code className="select-all break-all">{connection.address}</code> in this browser. Press Ctrl+C in the terminal to disconnect.</li>
          </ol>
          <p className="text-sm text-muted-foreground">If you don’t have SSH access, ask the server owner for a private link.</p>
        </DialogContent>
      </Dialog>
    );
  }
  return <a {...props} ref={ref} className={className} href={href}>{children}</a>;
});
