/**
 * Tries the conversations on a real model through OpenRouter.
 *   node run.mjs <model> [words in the id, separated by commas] [how many at once]
 * Needs OPENROUTER_API_KEY. Only free models run unless PAID=yes is set, since anything else costs money.
 * The model is only told about a few common apps plus the one being asked about, never the owner's whole list.
 */
import { writeFileSync } from 'node:fs';
import { CONVERSATIONS } from './conversations.mjs';
import { converse } from './talk.mjs';

const [model, words = '', many = '3'] = process.argv.slice(2);
const key = process.env.OPENROUTER_API_KEY;
if (!model || !key) { console.error('Usage: OPENROUTER_API_KEY=... node run.mjs <model> [ids] [at once]'); process.exit(2); }
if (!model.endsWith(':free') && process.env.PAID !== 'yes') { console.error(`${model} costs money. Set PAID=yes to run it.`); process.exit(2); }

const COMMON = ['Mapz', 'Sheets', 'Amazon Shopping', 'Spotify', 'YouTube', 'Netflix', 'Messages', 'Phone', 'Gmail', 'Calendar', 'Chrome', 'Maps', 'Clock', 'Weather', 'Calculator'];
const pick = CONVERSATIONS.filter(({ id }) => !words || words.split(',').some((one) => id.toLowerCase().includes(one.toLowerCase())));
const wait = (ms) => new Promise((go) => { setTimeout(go, ms); });

const ask = async (messages, tools) => {
  for (let turn = 0; ; turn += 1) {
    let problem;
    try {
      const response = await fetch('https://openrouter.ai/api/v1/chat/completions', {
        method: 'POST', signal: AbortSignal.timeout(60_000),
        headers: { authorization: `Bearer ${key}`, 'content-type': 'application/json' },
        body: JSON.stringify({ model, messages, max_tokens: 2_000, usage: { include: true },
          tools: tools.map(({ name, description, inputSchema }) => ({ type: 'function', function: { name, description, parameters: inputSchema } })) }),
      });
      const body = await response.json(); const said = body.choices?.[0]?.message;
      if (response.ok && said) return { text: said.content ?? '', calls: said.tool_calls, usage: { input: body.usage?.prompt_tokens ?? 0, cached: body.usage?.prompt_tokens_details?.cached_tokens ?? 0, output: body.usage?.completion_tokens ?? 0, dollars: body.usage?.cost ?? 0 } };
      problem = `${response.status} ${body.error?.message ?? 'no answer'}`;
      if ([400, 401, 402, 404].includes(response.status)) throw Object.assign(new Error(problem), { stop: true });
    } catch (error) { if (error.stop) throw error; problem ??= error.message; }
    if (turn >= 7) throw new Error(problem);
    await wait(4_000 * (turn + 1));
  }
};

const results = []; const left = [...pick];
await Promise.all(Array.from({ length: Number(many) }, async () => {
  for (let talk; (talk = left.shift());) {
    const one = await converse({ ...talk, set: { ...talk.set, only: [...COMMON, ...(talk.app ? [talk.app] : [])] } }, ask); results.push(one);
    console.log(`${one.ok ? 'pass' : one.error ? 'none' : 'FAIL'}  ${one.id}  ${one.error ?? one.failed.join('; ')}  (${one.cost.calls} calls, ${Math.round(one.ms / 1000)}s)`);
    writeFileSync(new URL(`./last-run-${model.replace(/[^a-z0-9.]+/gi, '-')}.json`, import.meta.url), JSON.stringify(results, null, 1));
  }
}));
const sum = (get) => results.reduce((all, one) => all + get(one), 0); const done = results.filter(({ error }) => !error);
console.log(`\n${done.filter(({ ok }) => ok).length} of ${done.length} passed, ${results.length - done.length} got no answer from the service.`);
console.log(`${sum(({ cost }) => cost.calls)} calls, ${sum(({ cost }) => cost.input)} tokens in (${sum(({ cost }) => cost.cached)} reused), ${sum(({ cost }) => cost.output)} out, $${sum(({ cost }) => cost.dollars).toFixed(4)}`);
