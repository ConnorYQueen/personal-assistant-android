# Security

This app can read the screen, send texts and tap buttons on a phone, so security problems matter. Please report them privately.

## Report a problem

Use **Report a vulnerability** on this repo's **Security** tab. Don't open a public issue or pull request for it.

Say what happens, how to repeat it, and which version you used. Never include real API keys, pairing codes, messages or screenshots with private details.

This is a personal project, so there's no promised response time and no reward. Only the newest version gets fixes.

## What counts

- Something serious, such as sending, buying, posting or deleting, happens without the owner's yes.
- Text in a message, web page, app or photo makes the assistant do something the owner didn't ask for.
- The assistant uses an app it wasn't allowed to use, or works its own settings or approvals.
- Another device or person can connect to the hub or control the phone.
- Keys, codes, passwords or saved memories leak.

A model misunderstanding a request is a normal bug, unless it gets past one of the protections above.

## If you run or change it

- Never commit API keys, pairing codes, server tokens or signing keys. Whoever has your signing key can make an update your phone will accept.
- A pairing code gives control of the phone link. Don't share it. If it leaks, stop the hub, delete only `~/.config/york/hub.json`, then run `init`, `nod-token` and `pair` again as the README describes, and give your agent its new token. Don't delete the whole folder: your signing key may be in it.
- Keep the hub on a private Tailscale network. Never open its ports to the internet.
- Only install builds you made yourself or that come from someone you trust. A changed copy could do anything the app has permission to do.
