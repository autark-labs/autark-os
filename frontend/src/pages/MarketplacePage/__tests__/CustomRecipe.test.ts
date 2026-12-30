import { describe, expect, it } from 'vitest';
import { contribution } from '../extensions/CustomRecipe';

const privateRecipe = {
  id: 'custom-app-privateid', name: 'Inventory', description: 'Track equipment',
  source: 'https://github.com/example/tool', setup: 'https://example.com/setup',
  image: {
    repository: 'example/tool', version: '1.2', digest: 'sha256:' + 'a'.repeat(64), architectures: ['amd64'],
    token: 'registry-token',
  },
  web: { protocol: 'http' as const, port: 8000, host: 'server-only' }, probe: '/',
  generatedSecrets: ['APP_SECRET'], settings: [], folders: [{ name: 'state', target: '/data', hostPath: '/private' }],
  pin: 'owner-pin', secrets: ['runtime-value'],
};

describe('Custom contribution export', () => {
  it('only includes recipe fields and generated names, without private paths and credentials', () => {
    const result = contribution(privateRecipe);
    expect(result.id).toBe('tool');
    expect(result.image).not.toHaveProperty('registry');
    expect(result.folders).toEqual([{ name: 'state', target: '/data' }]);
    expect(result.secrets).toEqual([]);
    expect(result.generatedSecrets).toEqual(['APP_SECRET']);
    expect(JSON.stringify(result)).not.toMatch(/runtime-value|registry-token|owner-pin|private|server-only/);
  });

  it('keeps the public registry and produces a valid contribution id', () => {
    const result = contribution({ ...privateRecipe, image: { ...privateRecipe.image, registry: 'ghcr.io', repository: 'example/3d_editor' } });
    expect(result.id).toBe('app-3d-editor');
    expect(result.image.registry).toBe('ghcr.io');
    expect(result.image.digest).toBe(privateRecipe.image.digest);
  });
});
