// Rules every workflow in .github/workflows must keep now that the repository is public
// (documentation/GOING_PUBLIC.md). The workflows are read as text, since the repository has no YAML parser.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const dir = join(dirname(fileURLToPath(import.meta.url)), '..', '.github', 'workflows');
const workflows = readdirSync(dir)
  .filter((f) => /\.ya?ml$/.test(f))
  .map((f) => ({ name: f, text: readFileSync(join(dir, f), 'utf8') }));

test('there are workflows to check', () => {
  assert.ok(workflows.length >= 2);
});

test('every action is pinned to a full commit SHA, with the version it stands for in a comment', () => {
  // A tag like @v4 can be moved by whoever controls the action's repository; a commit SHA can't.
  for (const { name, text } of workflows) {
    const uses = [...text.matchAll(/^\s*-?\s*uses:\s*(\S+)(.*)$/gm)];
    assert.ok(uses.length > 0, name);
    for (const [line, ref, rest] of uses) {
      assert.match(ref, /^[\w.-]+\/[\w./-]+@[0-9a-f]{40}$/, `${name}: ${line.trim()}`);
      assert.match(rest, /^\s+#\s*v\d+/, `${name}: ${line.trim()} needs a "# vN" comment`);
    }
  }
});

// Each step that uses [action]: its "- uses:" line and the lines indented deeper below it.
function stepBlocks(text, action) {
  const lines = text.split('\n');
  const blocks = [];
  lines.forEach((line, i) => {
    const m = /^(\s*)- uses:\s*(\S+)/.exec(line);
    if (!m || !m[2].startsWith(`${action}@`)) return;
    const block = [line];
    for (let j = i + 1; j < lines.length; j++) {
      if (lines[j].trim() === '' || lines[j].search(/\S/) <= m[1].length) break;
      block.push(lines[j]);
    }
    blocks.push(block.join('\n'));
  });
  return blocks;
}

test('no checkout leaves the job token in .git/config for later steps', () => {
  // Gradle, its plugins and the scripts run after checkout; they get no token they did not ask for.
  for (const { name, text } of workflows) {
    for (const block of stepBlocks(text, 'actions/checkout')) {
      assert.match(block, /^\s+persist-credentials:\s*false\s*$/m, `${name}:\n${block}`);
    }
  }
});
