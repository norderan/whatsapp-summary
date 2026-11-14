# Plan / status

1. [x] Toolchain on server, project skeleton, crypt15 key derivation (tested against wa-crypt-tools)
2. [x] Decrypt the real backup on the server — done, output identical to wa-crypt-tools (sha256)
3. [x] Read groups and new messages from msgstore.db; senders: LID -> jid_map -> phone -> contacts (display_name is often a masked number)
4. [ ] Summaries via OpenRouter, tune the prompt on real groups
5. [ ] Android app: setup (folder, keys), group picker, daily job, notification, history
6. [ ] Self-update from the server over Tailscale
