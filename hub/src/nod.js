import { randomUUID } from 'node:crypto';

const YES = /^(?:(?:yes|yeah|yep|yup|sure|ok|okay|go ahead|do it|just do it|continue|just continue|keep going|go on|go for it|proceed|approved|i approve|you have my (?:approval|permission)|that is fine|thats fine|sounds good|please|please do|absolutely|of course|correct)\b ?)+$/;
const NO = /^(?:(?:no|nope|nah|dont|do not|dont do (?:it|that)|do not do (?:it|that)|stop|cancel|not now|no thanks|no thank you|never mind|nevermind)\b ?)+$/;
/** true or false for a plain yes or no. Anything with more in it, such as "yes but add cheese", is a new instruction instead. */
export const answered = (said) => {
  const plain = said.toLowerCase().replace(/['\u2019]/g, '').replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
  return NO.test(plain) ? false : YES.test(plain) ? true : undefined;
};

/** Goes with everything the owner says. The test conversations in evals/ send it too. */
export const STYLE = '\n\n[The phone reads your written reply out loud, so always answer in text, never with an audio file. Do the whole job before you answer, without announcing steps. Then say only the result or the one thing you need to know, in one or two short, friendly sentences. Don\u2019t mention tools, tasks, agents or what you didn\u2019t change.]';

/** Sent when a reply has no words in it, such as an answer the agent recorded as a sound file, which the phone can't play. */
const AGAIN = 'Your last reply had no written words, so I heard nothing. Write that same answer as text now. Don\u2019t do or repeat any action.';
const BLANK = 'I finished, but my answer came back empty. Ask me how it went before you try it again.';

export function createNod({ nodUrl, nodToken, pollMs = 350, timeoutMs = 150_000, restMs = 30 * 60_000 }) {
  const call = async (path, body, method = body ? 'POST' : 'GET') => {
    let response;
    try {
      response = await fetch(new URL(path, nodUrl), {
        method,
        headers: { Authorization: `Bearer ${nodToken}`, ...(body && !(body instanceof FormData) ? { 'Content-Type': 'application/json' } : {}) },
        ...(body ? { body: body instanceof FormData ? body : JSON.stringify(body) } : {}),
        redirect: 'error',
        signal: AbortSignal.timeout(20_000),
      });
    } catch { throw new Error('I can\u2019t think right now because my connection is down. Try again in a minute.'); }
    if (response.status === 401) { console.error('The agent refused nodToken. Run: node src/main.js nod-token'); throw new Error('My connection needs to be set up again before I can help with that.'); };
    if (response.status === 403) { console.error('The agent refused this address. Set nodUrl in hub.json.'); throw new Error('My connection needs to be set up again before I can help with that.'); };
    if (!response.ok) { console.error(`The agent answered ${path} with ${response.status}.`); throw new Error('Something went wrong on my side. Try that again.'); };
    return response.json();
  };
  let lastZone;
  /** Turns a request from the phone is following, each with the messages that were there before a later request joined it. */
  const following = new Map();
  /** Reports already passed on, so two requests about the same task don't both get them. */
  const passed = new Set();
  /** What the owner said lately, so a follow-up such as "add mustard" still belongs to the order it was about. */
  let recent = [];
  const pending = (message) => message?.approval?.state === 'pending';
  /** A message as it should be said: for a question before a step, only the short question. */
  const spoken = (message) => (pending(message) && message.approval.cardQuestion?.trim()) || message?.text;
  /** "I'll open the menu and check" is no news to someone waiting for the result. A question always is. */
  const chatter = (text) => !text || (!text.includes('?') && text.length < 300 && /^(?:(?:ok(?:ay)?|sure|got it|on it|alright)[,.!]? )?(?:i(?:\u2019|')?ll|i will|i(?:\u2019|')m (?:going to|about to|checking|opening|looking)|let me)\b/i.test(text));
  const OPEN = new Set(['queued', 'working', 'needs_you', 'waiting']);

  const pause = (ms, signal) => new Promise((resolve) => {
    if (signal?.aborted) return void resolve();
    const done = () => { clearTimeout(timer); signal?.removeEventListener('abort', done); resolve(); };
    const timer = setTimeout(done, ms); signal?.addEventListener('abort', done, { once: true });
  });
  const stop = async () => {
    recent = [];
    // Work the owner called off must not carry on because of one lost request.
    for (let attempt = 0; ; attempt += 1) {
      try { await call('/api/thread/stop', {}); return; } catch (error) { if (attempt === 3) throw error; await pause(Math.min(pollMs * 3, 1_000)); }
    }
  };
  /** The owner's own earlier words. Nothing the agent or an app wrote goes in here, because it reads as coming from the owner. */
  const lately = () => {
    recent = recent.filter(({ at }) => Date.now() - at < 15 * 60_000);
    if (!recent.length) return '';
    const words = recent.map(({ text }) => `\u201c${text.replace(/[[\]\u201c\u201d\p{C}\p{Zl}\p{Zp}]+/gu, ' ').trim().slice(0, 200)}\u201d`).join(' ');
    return `\n\n[What the owner said just before this, oldest first: ${words} If this message goes with those, it is the same job: carry on from where it stopped, on the screen that is open now. Keep what was already decided and don\u2019t start over. Where they differ, only the new message counts. If it is about something else, ignore this.]`;
  };

  /** Calls look with a fresh state until it returns something. Undefined means time ran out. */
  const watch = async (until, signal, ms, look) => {
    let failures = 0;
    while (Date.now() < until) {
      await pause(ms, signal);
      if (signal?.aborted) throw new Error('Cancelled.');
      let state;
      try { state = await call('/api/state'); failures = 0; } catch (error) { if (++failures >= 5) throw error; continue; }
      if (signal?.aborted) throw new Error('Cancelled.');
      const found = look(state);
      if (found !== undefined) return found;
    }
    return undefined;
  };

  /**
   * Resolves with { text } to say, or { joined } when a request that is still being followed took this message in.
   * more: the agent is still working, and rest(tell) passes on each later report until it is done.
   */
  const ask = async (text, { signal, progress = () => {}, zone, said, heard, photos = [], again = false } = {}) => {
    // The agent runs on UTC unless told otherwise. It follows the phone, so times are right while travelling too.
    if (zone && zone !== lastZone) await call('/api/preferences', { timeZone: zone }, 'PATCH').then(() => { lastZone = zone; }, () => {});
    // Which version of each task there was before, to tell which ones this request changes.
    const now = await call('/api/state').catch(() => ({}));
    const before = new Map(now.tasks?.map(({ id, revision }) => [id, revision]));
    if (signal?.aborted) throw new Error('Cancelled.');
    // A yes answers only the question the phone had just said out loud, never an older one or one of two that sound the same.
    const open = said && heard ? (now.messages ?? []).filter((message) => pending(message) && heard(spoken(message))) : [];
    const question = open.length === 1 ? open[0] : undefined;
    const verdict = question && !photos.length ? answered(said) : undefined;
    const earlier = !said || verdict !== undefined ? '' : lately();
    if (said) recent = [...recent, { at: Date.now(), text: said }].slice(-6);
    const attachmentIds = await Promise.all(photos.map(async (photo, index) => {
      const form = new FormData();
      form.append('file', new Blob([photo], { type: 'image/jpeg' }), `photo-${index + 1}.jpg`);
      return (await call('/api/uploads', form)).id;
    }));
    if (signal?.aborted) throw new Error('Cancelled.');
    const sent = await call('/api/messages', { text: text + earlier + (verdict === undefined ? STYLE : ''), clientMessageId: randomUUID(), ...(attachmentIds.length && { attachmentIds }), ...(verdict !== undefined && { replyToMessageId: question.id, approvalAnswer: { approvalId: question.approval.id, approved: verdict } }) });
    let turnId = sent.turnId; let old = new Set(); const told = new Set();
    following.set(turnId, old);
    const look = (state) => {
      const mine = state.messages.find(({ id }) => id === sent.messageId);
      if (mine?.turnId && mine.turnId !== turnId) {
        const seen = new Set(state.messages.map(({ id }) => id));
        following.delete(turnId);
        if (following.has(mine.turnId)) { seen.forEach((id) => following.get(mine.turnId).add(id)); return { text: '', joined: true }; }
        // Nobody on the phone is waiting for the turn that took this in, so this request waits for its answer.
        turnId = mine.turnId; old = seen; following.set(turnId, old);
      }
      const turn = state.turns.find(({ id }) => id === turnId);
      if (!turn) return undefined;
      const all = state.messages.filter((message) => message.role === 'assistant' && message.turnId === turnId && message.text?.trim());
      const replies = turnId === sent.turnId ? all : all.filter(({ id }) => !old.has(id));
      if (turn.status === 'queued' || turn.status === 'running') {
        // Once another request has joined, answers along the way are worth saying at once.
        if (old.size) for (const { id, text: part } of replies) if (!old.has(id) && !told.has(id)) { told.add(id); passed.add(id); progress(part); }
        return undefined;
      }
      if (turn.status === 'cancelled') return { text: 'Cancelled.' };
      const last = replies.at(-1);
      // Longer work goes on as a task after the first answer and reports in a separate message. The task is either
      // new, or an earlier one this request changed, and then there may be no first answer at all.
      const from = new Set(state.messages.filter((message) => message.turnId === turnId).map(({ id }) => id));
      const tasks = (state.tasks ?? []).filter((task) => (from.has(task.messageId) || (before.has(task.id) && task.revision > before.get(task.id)))
        && (OPEN.has(task.status) || (task.finishMessageId && task.finishMessageId !== last?.id && !told.has(task.finishMessageId) && !passed.has(task.finishMessageId)))).map(({ id }) => id);
      if (last) passed.add(last.id);
      if (tasks.length) return { text: chatter(spoken(last)) ? '' : spoken(last), ...(last && told.has(last.id) && { said: true }), more: true, rest: (tell) => reports(tasks, signal, tell) };
      const blank = !last && turn.status === 'succeeded' && state.messages.some((message) => message.role === 'assistant' && message.turnId === turnId && !old.has(message.id) && !message.text?.trim());
      if (blank) return { text: BLANK, blank };
      const answer = { text: spoken(last) ?? (turn.status === 'succeeded' ? 'Done.' : turn.status === 'waiting' ? 'Should I go on?' : FAILED) };
      if (last && told.has(last.id)) answer.said = true;
      return answer;
    };
    const follow = async (ms, every) => {
      following.set(turnId, old);
      try { return await watch(Date.now() + ms, signal, every, look); } finally { following.delete(turnId); }
    };
    const answer = await follow(timeoutMs, pollMs);
    // The work itself went fine, so a problem with asking for the words must not sound as if it failed.
    const written = () => ask(AGAIN, { signal, progress, zone, again: true }).catch((error) => { if (signal?.aborted) throw error; return { text: BLANK }; });
    if (answer?.blank && !again) return written();
    if (answer) return { ...answer, blank: undefined };
    // The owner has waited long enough for a first answer, but the work isn't lost.
    return { text: 'This is taking a while. I\u2019ll tell you when it\u2019s done.', more: true, rest: async (tell) => {
      let late = await follow(restMs, pollMs * 3);
      if (late?.blank && !again) late = await written();
      if (!late) return tell(STILL, false);
      tell(late.joined || late.said ? '' : late.text, Boolean(late.more));
      await late.rest?.(tell);
    } };
  };

  const FAILED = 'I couldn\u2019t finish that. Want me to try again?';
  const STILL = 'I\u2019m still working on that. Ask me how it\u2019s going any time.';
  /** Calls tell(text, more) for each question and result of these tasks. The last call has more = false. */
  const reports = async (ids, signal, tell) => {
    const left = new Set(ids);
    const done = await watch(Date.now() + restMs, signal, pollMs * 3, (state) => {
      for (const id of [...left]) {
        const task = state.tasks?.find((one) => one.id === id);
        if (task && OPEN.has(task.status)) {
          const question = state.messages.find((message) => message.id === task.questionMessageId);
          if (question && !passed.has(question.id)) { passed.add(question.id); tell(spoken(question) || task.question || 'Should I go on?', true); }
          // A question before one step isn't listed with the task. Without this the owner hears nothing and it seems stuck.
          const check = state.messages.findLast((message) => message.work?.id === id && pending(message));
          if (check && !passed.has(check.id)) { passed.add(check.id); tell(spoken(check) || 'Should I go on?', true); }
          continue;
        }
        const finish = task && state.messages.find((message) => message.id === task.finishMessageId);
        // The message can be a moment behind the task.
        if (task?.status === 'done' && !finish && Date.now() - Date.parse(task.closedAt) < 30_000) continue;
        left.delete(id);
        const end = finish?.id ?? `${id} ${task?.revision}`;
        const text = passed.has(end) ? '' : finish ? finish.text : task?.status === 'failed' ? FAILED : task?.status === 'done' ? task.result : '';
        passed.add(end);
        tell(text ?? '', left.size > 0);
      }
      return left.size ? undefined : true;
    });
    if (!done) tell(STILL, false);
  };

  return Object.assign(ask, { stop, forget: () => { recent = []; } });
}
