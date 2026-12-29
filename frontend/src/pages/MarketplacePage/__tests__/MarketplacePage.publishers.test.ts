import { expect, it } from 'vitest';
import type { MarketplaceApp } from '@/types/marketplace';
import { downloadSources, imagePublishers } from '../extensions/MarketplacePage.logic';

it('distinguishes recipe origin, publisher and download registry across services', () => {
  const app = { source: 'Community', runtime: { services: [
    { image: 'linuxserver/lidarr@sha256:abc' }, { image: 'ghcr.io/example/foo:v1' },
    { image: 'docker.io/library/adminer:latest' }, { image: 'postgres:17' },
  ] } } as MarketplaceApp;
  expect(imagePublishers(app)).toEqual(['LinuxServer.io', 'ghcr.io/example', 'Docker Official Images']);
  expect(downloadSources(app)).toEqual(['Docker Hub', 'ghcr.io']);
});
