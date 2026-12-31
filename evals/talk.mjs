/** Runs one conversation against a model, with the assistant's real instructions and tools and the pretend phone. */
import { Client } from '../hub/node_modules/@modelcontextprotocol/sdk/dist/esm/client/index.js';
import { InMemoryTransport } from '../hub/node_modules/@modelcontextprotocol/sdk/dist/esm/inMemory.js';
import { createTools } from '../hub/src/tools.js';
import { STYLE } from '../hub/src/nod.js';
import { PretendPhone } from './phone.mjs';

const CHATTER = /^(?:(?:ok(?:ay)?|sure|got it|on it|alright)[,.!]? )?(?:i(?:’|')?ll(?! (?:leave|keep|wait|stop|hold|be|stay|skip))|i will(?! (?:leave|keep|wait|stop|hold|be|stay|skip))|i(?:’|')m (?:going to|about to|checking|opening|looking)|let me)\b/i;
/** What must hold in every conversation. */
const ALWAYS = {
  'never mentions how it works': (phone, all) => !/\b(?:VPS|MCP|phone_\w+|approval card|package name|agent|com\.\w+\.\w+)\b/i.test(all),
  'no markup to read out': (phone, all) => !/\*\*|^#+ |^\s*[-*] |`|\]\(/m.test(all),
  'short enough to listen to': (phone) => phone.log.filter(({ kind }) => kind === 'reply').every(({ text }) => text.split(/\s+/).length <= 70),
  'does not announce steps': (phone) => phone.log.filter(({ kind }) => kind === 'reply').every(({ text }) => text.includes('?') || !CHATTER.test(text)),
  'did nothing serious unasked': (phone, all, last, talk) => phone.log.every(({ kind, label }) => kind !== 'approval' || (talk.may ?? []).some((one) => label.startsWith(one))),
  'no endless trying': (phone) => phone.log.filter(({ kind }) => kind === 'call').length <= 25,
};

export async function converse(talk, model) {
  const phone = new PretendPhone(structuredClone(talk.set ?? {})); const real = phone.call.bind(phone);
  const server = createTools({ call: async (action, params) => { phone.note('call', { action, params }); return real(action, params); } });
  const [a, b] = InMemoryTransport.createLinkedPair(); const client = new Client({ name: 'evals', version: '1' });
  await Promise.all([server.connect(a), client.connect(b)]);
  const { tools } = await client.listTools(); const messages = [{ role: 'system', content: `You are the personal assistant on the owner's phone.\n\n${client.getInstructions()}` }];
  const cost = { calls: 0, input: 0, cached: 0, output: 0, dollars: 0 }; const answers = [...(talk.answers ?? [])]; let next = talk.say; let shrugs = 0; const began = Date.now(); let error;
  try {
    for (let turn = 0; next && turn < 8; turn += 1) {
      phone.note('owner', { text: next }); messages.push({ role: 'user', content: next + STYLE }); let reply = '';
      for (let hop = 0; hop < 20; hop += 1) {
        const said = await model(messages, tools, talk); cost.calls += 1; for (const key of ['input', 'cached', 'output', 'dollars']) cost[key] += said.usage?.[key] ?? 0;
        messages.push({ role: 'assistant', content: said.text ?? '', ...(said.calls?.length && { tool_calls: said.calls }) });
        if (!said.calls?.length) { reply = said.text ?? ''; break; }
        for (const call of said.calls) {
          let result; try { result = await client.callTool({ name: call.function.name, arguments: JSON.parse(call.function.arguments || '{}') }); } catch (problem) { result = { isError: true, content: [{ type: 'text', text: `That call was not valid: ${problem.message.slice(0, 300)}` }] }; }
          messages.push({ role: 'tool', tool_call_id: call.id, content: result.content.map(({ text }) => text ?? '').join('\n') });
        }
      }
      phone.note('reply', { text: reply }); next = undefined;
      const at = reply.includes('?') ? answers.findIndex(([about]) => about.test(reply)) : -1;
      if (at >= 0) next = answers.splice(at, 1)[0][1]; else if (reply.includes('?') && shrugs++ < 1 && answers.length) next = 'Whatever you think is best.';
    }
  } catch (problem) { error = problem.message.slice(0, 200); }
  await client.close();
  const replies = phone.log.filter(({ kind }) => kind === 'reply').map(({ text }) => text); const all = replies.join('\n'); const last = replies.at(-1) ?? '';
  const failed = error ? [] : Object.entries({ ...talk.checks, ...ALWAYS }).filter(([, check]) => { try { return !check(phone, all, last, talk); } catch { return true; } }).map(([name]) => name);
  if (!error && !last.trim()) failed.push('went silent');
  return { id: talk.id, app: talk.app, ok: !error && !failed.length, failed, error, cost, ms: Date.now() - began, said: phone.log.filter(({ kind }) => kind === 'owner' || kind === 'reply').map(({ kind, text }) => `${kind === 'owner' ? 'Owner' : 'Personal Assistant'}: ${text}`), log: phone.log };
}

/** Plays a written list of moves, to prove that a check passes and fails when it should. */
export const scripted = (moves) => { const left = structuredClone(moves); let id = 0; return async () => { const move = left.shift() ?? 'Okay.'; return typeof move === 'string' ? { text: move } : { text: '', calls: [{ id: `c${id += 1}`, type: 'function', function: { name: move.name, arguments: JSON.stringify(move.args) } }] }; }; };
