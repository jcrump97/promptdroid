import { test } from 'node:test';
import assert from 'node:assert/strict';
import { checkMessage, checkPrBody, checkPrTitle } from './check-commit-messages.mjs';

test('a tagged message passes', () => {
  assert.deepEqual(checkMessage('(feat) Add the snippet editor\n\nDetails.'), []);
  for (const tag of ['fix', 'doc', 'chore', 'test', 'refactor', 'security', 'perf']) {
    assert.deepEqual(checkMessage(`(${tag}) Something`), []);
  }
});

test('a missing or trailing tag is refused', () => {
  assert.equal(checkMessage('Add the editor').length, 1);
  assert.equal(checkMessage('Add the editor (feat)').length, 1);
  assert.equal(checkMessage('(feature) Add the editor').length, 1);
});

test('an AI co-author trailer is refused', () => {
  assert.equal(checkMessage('(fix) Thing\n\nCo-Authored-By: Claude <noreply@anthropic.com>').length, 1);
  assert.equal(checkMessage('(fix) Thing\n\nco-authored-by: Copilot <x@y>').length, 1);
});

test('a human co-author is fine', () => {
  assert.deepEqual(checkMessage('(fix) Thing\n\nCo-Authored-By: Sam Lee <sam@example.com>'), []);
});

test('a generated-with footer is refused anywhere in a line, but may be quoted', () => {
  assert.equal(checkPrBody('Summary\n\n🤖 Generated with [Claude Code](https://claude.com/claude-code)').length, 1);
  assert.equal(checkPrBody('<sub>generated with claude</sub>').length, 1);
  assert.deepEqual(checkPrBody('The check refuses "generated with Claude" footers.'), []);
  assert.deepEqual(checkPrBody(undefined), []);
});

test('the PR title needs a tag', () => {
  assert.deepEqual(checkPrTitle('(feat) Typing Hero v1'), []);
  assert.equal(checkPrTitle('Typing Hero v1').length, 1);
});
