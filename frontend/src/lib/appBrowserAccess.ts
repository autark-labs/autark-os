export const serverOnlyAccessReason = 'This dashboard is server-only. Open Autark-OS using localhost in a browser on the server, or enable private access in Access.';

/** Browser location is relevant only to using a server-local link, not app health. */
export function appBrowserAccessReason(value?: string | null, browserHostname = typeof window === 'undefined' ? 'localhost' : window.location.hostname): string | null {
  if (!value) return null;
  try {
    const url = new URL(value);
    const loopback = (host: string) => host === 'localhost' || host === '[::1]' || host === '::1' || /^127\.\d+\.\d+\.\d+$/.test(host);
    return loopback(url.hostname) && !loopback(browserHostname) ? serverOnlyAccessReason : null;
  } catch {
    return null;
  }
}

export function privateConnection(value: string, browserHostname?: string) {
  if (!appBrowserAccessReason(value, browserHostname)) return null;
  const url = new URL(value);
  if (!['http:', 'https:'].includes(url.protocol)) return null;
  const port = url.port || (url.protocol === 'https:' ? '443' : '80');
  const destination = url.hostname === 'localhost' ? '127.0.0.1' : url.hostname;
  return {
    command: 'ssh -N -o ExitOnForwardFailure=yes -L 127.0.0.1:8090:' + destination + ':' + port + ' user@server',
    address: url.protocol + '//127.0.0.1:8090' + url.pathname,
  };
}
