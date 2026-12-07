// Issue #102: a pull request's preview build installs beside the release app and is signed with its own key.
// These read app/build.gradle.kts as text (no Android SDK here), so they check the parts a change would most likely
// break: the preview build type's suffix, which variables each signing config reads, and the preview app's name.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const read = (p) => readFileSync(join(root, p), 'utf8');

// The block that starts at the first line matching [start] and ends at its closing brace, braces counted.
export function block(text, start) {
  const i = text.search(start);
  if (i < 0) return null;
  let depth = 0;
  for (let j = text.indexOf('{', i); j < text.length; j++) {
    if (text[j] === '{') depth++;
    else if (text[j] === '}' && --depth === 0) return text.slice(i, j + 1);
  }
  return null;
}

// The problems with the preview build in [gradle] (app/build.gradle.kts) and [strings] (its preview strings.xml).
export function previewProblems(gradle, strings) {
  const problems = [];
  const type = block(gradle, /create\("preview"\)\s*\{\s*initWith/);
  if (!type) return ['no preview build type made with initWith(release)'];
  if (!/initWith\(getByName\("release"\)\)/.test(type)) problems.push('the preview build type is not made from release');
  if (!/applicationIdSuffix\s*=\s*"\.preview"/.test(type)) problems.push('the preview build type has no .preview applicationIdSuffix');
  if (!/signingConfig\s*=\s*signingConfigs\.findByName\("preview"\)/.test(type)) problems.push('the preview build type is not signed with the preview signing config');
  const release = block(gradle, /create\("release"\)\s*\{\s*storeFile/);
  const preview = block(gradle, /create\("preview"\)\s*\{\s*storeFile/);
  if (!release || !preview) return [...problems, 'a release and a preview signing config are both needed'];
  if (/PV_/.test(release)) problems.push('the release signing config reads a PV_ variable');
  if (/TH_/.test(preview)) problems.push('the preview signing config reads a TH_ variable');
  for (const v of ['PV_KEYSTORE_PASSWORD', 'PV_KEY_ALIAS', 'PV_KEY_PASSWORD']) {
    if (!preview.includes(`System.getenv("${v}")`)) problems.push(`the preview signing config doesn't read ${v}`);
  }
  if (!/val previewKeystorePath[^\n]*System\.getenv\("PV_KEYSTORE_PATH"\)/.test(gradle)) problems.push('the preview keystore path is not read from PV_KEYSTORE_PATH');
  if (!/storeFile\s*=\s*file\(previewKeystorePath\)/.test(preview)) problems.push('the preview signing config does not use the preview keystore path');
  if (!/<string name="app_name">PromptDroid Preview<\/string>/.test(strings ?? '')) problems.push('the preview app is not named PromptDroid Preview');
  return problems;
}

test('the preview build installs as a separate .preview app, signed only with the preview key\'s PV_ variables', () => {
  assert.deepEqual(previewProblems(read('app/build.gradle.kts'), read('app/src/preview/res/values/strings.xml')), []);
});

test('the preview check refuses a build that would share the release app or the release key', () => {
  const gradle = read('app/build.gradle.kts');
  const strings = read('app/src/preview/res/values/strings.xml');
  for (const [why, g, s = strings] of [
    ['no .preview suffix', gradle.replace('applicationIdSuffix = ".preview"', '')],
    ['signed with the release config', gradle.replace('signingConfig = signingConfigs.findByName("preview")', 'signingConfig = signingConfigs.findByName("release")')],
    ['the preview config reads a TH_ variable', gradle.replace('System.getenv("PV_KEY_ALIAS")', 'System.getenv("TH_KEY_ALIAS")')],
    ['the release config reads a PV_ variable', gradle.replace('System.getenv("TH_KEY_ALIAS")', 'System.getenv("PV_KEY_ALIAS")')],
    ['the preview keystore from the release path', gradle.replace('file(previewKeystorePath)', 'file(keystorePath!!)')],
    ['the release app name', gradle, strings.replace('PromptDroid Preview', 'PromptDroid')],
    ['no preview build type', gradle.replace(/create\("preview"\)\s*\{\s*initWith/, 'create("other") { initWith')],
  ]) {
    assert.notDeepEqual(previewProblems(g, s), [], why);
  }
});
