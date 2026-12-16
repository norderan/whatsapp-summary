# Plan / status

1. [x] Toolchain, project skeleton, crypt15 key derivation (verified against wa-crypt-tools)
2. [x] Local msgstore.db decryption and sender resolution (`LID -> jid_map -> phone -> contacts`)
3. [x] Jobs, per-chat summaries, "For you" mentions/replies, OpenRouter client (`data_collection=deny`)
4. [x] Android Compose app: 3-tab navigation (Digests, History, Settings), setup checklist, editor validation, copy/share/undo result view, scheduling
5. [x] Public GitHub Releases self-update (`version.json` + SHA-256 verification + GitHub API fallback) and release signing outside git
6. [ ] Continuous user feedback & real-device checks across Android versions and WhatsApp backup updates
