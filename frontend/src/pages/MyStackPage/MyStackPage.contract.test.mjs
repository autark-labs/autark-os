import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import test from 'node:test';

const root = process.cwd();

function source(relativePath) {
  return readFileSync(resolve(root, relativePath), 'utf8');
}

test('My Stack is a routed page backed by network repository My Stack items', () => {
  const app = source('src/App.tsx');
  const page = source('src/pages/MyStackPage/MyStackPage.tsx');
  const navigation = source('src/layout/navigationModel.js');

  assert.match(app, /MyStackPage/);
  assert.match(app, /path="\/my-stack"/);
  assert.match(page, /useMyStackRepository/);
  assert.match(page, /useUpdateReplacementStatusMutation/);
  assert.match(page, /KEEP/);
  assert.match(page, /DO_NOT_REPLACE/);
  assert.match(navigation, /my-stack/);
});
