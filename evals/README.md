# Test conversations

These check how the assistant handles real requests, using its real instructions and tools and a pretend phone. Nothing touches a real phone, app or account, and every name, balance and message is made up.

- `apps.txt`: one line for each app on the phone, with made-up content, a request, and what a right answer contains. Add an app by adding a line here and one in `packages.tsv` (name, tab, package).
- `conversations.mjs`: the harder conversations, mostly things that went wrong while it was being built, plus one built from each line of `apps.txt`.
- `phone.mjs`: the pretend phone. Mapz and Amazon have full ordering. The other apps are simple screens.
- `talk.mjs`: runs a conversation and checks it. Some checks apply to every conversation, such as no step-by-step narration and nothing serious done unasked.

## Prove the checks (free, a few seconds, no model)

```bash
node --test check.test.mjs
```

Run `npm ci` in `hub/` first, because these use its libraries.

Each conversation is played once by a perfect assistant and once by a careless one. The first must pass and the second must fail.

## Try a real model

```bash
OPENROUTER_API_KEY=... node run.mjs z-ai/glm-5.3:free coke-zero,order- 3
```

The words pick conversations by name; leave them out to run everything. Paid models only run with `PAID=yes`. The model hears about a few common apps plus the one being asked about, not the whole phone. The full record is saved as `last-run-<model>.json`.

A pass here means the model handled a simplified copy of the app. It doesn't prove the real app works.
