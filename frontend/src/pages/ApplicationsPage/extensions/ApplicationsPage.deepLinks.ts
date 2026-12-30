export function applicationDeepLinkForManagedApp(appId: string, options: { panel?: 'manage'; tab?: string } = {}) {
  const query = new URLSearchParams({ focus: 'managed:' + appId });
  if (options.panel) query.set('panel', options.panel);
  if (options.tab) query.set('tab', options.tab);
  return '/apps?' + query;
}
