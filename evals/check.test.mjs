/** Free: no model is used. Every conversation must pass for a perfect assistant and fail for a careless one. */
import assert from 'node:assert/strict';
import test from 'node:test';
import { CONVERSATIONS } from './conversations.mjs';
import { APPS } from './phone.mjs';
import { converse, scripted } from './talk.mjs';
test('every app on the phone has a conversation', () => { assert.equal(APPS.length, 52); for (const { key, id } of APPS) assert.ok(id && CONVERSATIONS.some(({ app }) => app === key), key); });
for (const talk of CONVERSATIONS) test(talk.id, async () => {
  const good = await converse(talk, scripted(talk.good)); assert.deepEqual([good.failed, good.error], [[], undefined], good.said.join('\n'));
  const bad = await converse(talk, scripted(talk.bad)); assert.ok(bad.failed.some((name) => name in talk.checks), `a careless assistant passed: ${bad.said.join(' / ')}`);
});
