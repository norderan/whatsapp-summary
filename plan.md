# Plan / status

1. [x] Toolchain on server, project skeleton, crypt15 key derivation (tested against wa-crypt-tools)
2. [x] Decrypt the real backup on the server — done, output identical to wa-crypt-tools (sha256)
3. [x] Read groups and new messages from msgstore.db; senders: LID -> jid_map -> phone -> contacts (display_name is often a masked number)
4. [x] Jobs + summaries via OpenRouter (default google/gemini-3.8-flash): one summary per job, a section per chat, "For you" section for mentions/replies to Me (not @everyone), custom instructions, cost estimate + actual cost. First real run: 4 groups, 83 msgs, $0.009, 10 s
5. [x] Android app built (v0.2): settings, jobs, chat picker, run + cost, results, history, schedule, notifications — **not yet tested on the phone**
6. [x] Self-update from the server over Tailscale (port 8445)
7. [ ] First install on the Pixel; verify folder picker can open Android/media/com.whatsapp, OpenRouter sign-in, schedule

## Decisions (2026-11-14)
- Jobs: chats (groups and private), range (since last run / last N hours), optional schedule (time + weekdays),
  custom instructions, model, notify. "Run once" = same editor, not saved.
- One summary per job, broken into a section per chat. Default language: each chat's own language.
- Mentions of Me + replies to my messages go first; @everyone (mention_type = 1) doesn't count.
- User's own number isn't in the backup: entered once in Settings, mapped to phone jid + LID.
- Cost: estimate before run, actual cost (OpenRouter usage.cost) after, remaining credit in Settings.
- Settings: Sign in with OpenRouter (OAuth PKCE, localhost callback) or paste key; model picker from /api/v1/models;
  backup folder (SAF) + 64-digit key with a Test button.
- Freshness: WhatsApp backs up ~2 AM; show "Data from …" and offer "Back up WhatsApp now".
