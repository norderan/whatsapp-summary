# WhatsApp Summary

A personal Android app (Pixel 8a, installed directly, not from the Play Store) that summarizes new messages
in chosen WhatsApp groups every day with an LLM through OpenRouter (default model: Gemini Flash).

## How it works

- WhatsApp makes an encrypted local backup every night (~2 AM) in
  `Android/media/com.whatsapp/WhatsApp/Databases/msgstore.db.crypt15`.
- The backup uses the **64-digit key** option of end-to-end encrypted backups, so the user holds the key.
  (Password-protected backups can't be used: the real key stays on Meta's servers.)
- The app reads the backup folder through Android's folder picker, decrypts the newest backup on the phone,
  pulls messages from the chosen groups since the last run, and asks the LLM (via OpenRouter) for a summary.
- Nothing talks to WhatsApp's servers, so there is no ban risk.

## The app ("Chat Digest")

- **Home:** backup freshness ("Backup: today 02:04", *Back up WhatsApp now*), jobs with *Run*, recent results, *New job*, *Run once*.
- **Job editor:** name, chats (searchable picker, groups + private), how far back (*since last run* or a fixed window),
  schedule (time + weekdays), instructions for the AI, model (or default), notification. *Run once* = same editor, not saved.
- **Run:** reads the backup, shows message count, mentions of you, estimated cost, then *Summarize*.
- **Result:** one summary per job: "🔔 For you" (mentions/replies to you, not @everyone), then a card per chat. Share/Delete. History keeps 300 runs.
- **Settings:** Sign in with OpenRouter (OAuth PKCE, one-shot loopback server) or paste key, credit left, default model
  (picker with price per typical run), backup folder + 64-digit key (Keystore-encrypted) + your number + *Test backup*,
  contacts/notification permissions, version + *Check for updates*.
- Scheduling: exact alarm (USE_EXACT_ALARM, fine for a sideloaded app) → expedited WorkManager job → notification. Re-armed on boot/update.
- Decrypted database lives in the app's private no-backup storage, re-decrypted only when the backup file changes.

## Install and update

- APK + `version.json` are published to `dist/` by `./release.sh "what changed"` (bumps `version.properties`).
- `dist/` is served on the tailnet: `tailscale serve --bg --https=8445 /home/yazan/apps/whatsapp-summary/dist`
  (persists across reboots; off: `tailscale serve --https=8445 off`).
- First install: open https://captain.tail02c823.ts.net:8445/chat-digest.apk in Chrome on the phone (Tailscale on).
  After that the app shows "Update available" on Home, or Settings → *Check for updates*.
- Signed with the debug key `~/.android/debug.keystore`. **Keep it**: a different key means uninstalling to update (jobs and settings would be lost).

## Layout

- `core/` — plain Kotlin shared by the app and the CLI: backup decryption (`Crypt15.kt`), OpenRouter client (`OpenRouter.kt`).
- `cli/` — server-side test tool that runs `core` against the real backup.
- `app/` — the Android app (Compose). `ui/` has the screens; `Backup.kt` (folder + decrypt + contacts), `Repo.kt` (settings, Keystore secrets, jobs, history), `App.kt` (runner, alarms, worker, notifications), `SignIn.kt`, `Updater.kt`.

## Server setup (for testing)

- Toolchain (no root): JDK 17 in `~/.local/android/jdk`, Android SDK in `~/.local/android/sdk` (compileSdk 37.0, platform-tools, build-tools 36).
  Build with `JAVA_HOME=~/.local/android/jdk ./gradlew ...`.
- Backups arrive by Syncthing (folder `whatsapp_databases`, **receive-only**) in `~/whatsapp-backup`.
- Keys (never in git): `~/.config/wa-summary/key` (64-digit WhatsApp key), `~/.config/wa-summary/openrouter_key` (OpenRouter). Both `chmod 600`.
- Decrypted database (never in git): `~/.cache/wa-summary/msgstore.db`.

## CLI

```
./gradlew -q :cli:installDist
cli/build/install/cli/bin/cli decrypt          # newest backup -> ~/.cache/wa-summary/msgstore.db
cli/build/install/cli/bin/cli sql "select ..." # query the decrypted database
cli/build/install/cli/bin/cli chats             # chat ids and names
cli/build/install/cli/bin/cli run 8162,8166 72  # summarize chats over the last 72 h (WA_ME=<number> marks mentions)
```

## Repo

GitHub: private repo `whatsapp-summary`. Every commit is pushed to `main`.
