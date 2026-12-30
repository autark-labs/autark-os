import type { CustomDefinition } from '@/types/discover';

// A contribution is plain recipe data. Reconstruct fields so local approvals and runtime details stay private.
export function contribution(definition: CustomDefinition) {
  const { name, description, source, setup, image, web, settings, generatedSecrets, probe, folders } = definition;
  const slug = image.repository.split('/')[1].replace(/[._-]+/g, '-').slice(0, 40).replace(/-$/, '');
  const id = /^[a-z]/.test(slug) && !slug.startsWith('custom-') ? slug : 'app-' + slug;
  return {
    schemaVersion: 1, id, name, description, source, setup,
    image: {
      ...(image.registry ? { registry: image.registry } : {}),
      repository: image.repository, version: image.version, digest: image.digest, architectures: image.architectures,
    },
    web: { port: web.port, protocol: web.protocol }, probe,
    folders: folders.map(({ name, target }) => ({ name, target })),
    settings, secrets: [], generatedSecrets,
  };
}

export function exportContribution(definition: CustomDefinition) {
  const file = new Blob([JSON.stringify(contribution(definition), null, 2) + '\n'], { type: 'application/json' });
  const url = URL.createObjectURL(file);
  const link = document.createElement('a');
  link.href = url;
  link.download = 'manifest.json';
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
