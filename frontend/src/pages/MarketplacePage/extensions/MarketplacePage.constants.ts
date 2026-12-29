export const sortOptions = ['Recommended', 'Easiest to install', 'Recently updated'];

export const marketplaceStatusOptions = [
  { label: 'All statuses', value: 'all' },
  { label: 'Available', value: 'available' },
  { label: 'Installed', value: 'installed' },
] as const;

export type MarketplaceStatusFilter = (typeof marketplaceStatusOptions)[number]['value'];
