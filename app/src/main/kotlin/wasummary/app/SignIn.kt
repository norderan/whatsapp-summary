package wasummary.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import wasummary.OpenRouter
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * "Sign in with OpenRouter" (OAuth PKCE). The callback goes to a tiny one-shot web server on this
 * phone's loopback address (never reachable from the network), then the code is traded for a key.
 */
object SignIn {
    suspend fun run(context: Context): String = withContext(Dispatchers.IO) {
        val verifier = b64(ByteArray(32).also { SecureRandom().nextBytes(it) })
        val challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

        val v4 = ServerSocket().apply { bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0)) }
        val port = v4.localPort
        // Chrome may try ::1 first for "localhost"; listen there too if possible.
        val v6 = runCatching { ServerSocket().apply { bind(InetSocketAddress(Inet6Address.getByName("::1"), port)) } }.getOrNull()
        try {
            val callback = "http://localhost:$port/callback"
            val url = "https://openrouter.ai/auth?callback_url=" + Uri.encode(callback) +
                "&code_challenge=$challenge&code_challenge_method=S256&key_label=" + Uri.encode("Chat Digest")
            withContext(Dispatchers.Main) {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            val code = withTimeout(10 * 60_000) {
                coroutineScope {
                    val servers = listOfNotNull(v4, v6)
                    val waits = servers.map { s -> async(Dispatchers.IO) { awaitCode(s) } }
                    select { waits.forEach { w -> w.onAwait { it } } }.also { servers.forEach { runCatching { it.close() } } }
                }
            }
            OpenRouter.exchangeOAuthCode(code, verifier)
        } finally {
            runCatching { v4.close() }; runCatching { v6?.close() }
        }
    }

    private fun awaitCode(server: ServerSocket): String {
        while (true) {
            server.accept().use { s ->
                val line = s.getInputStream().bufferedReader().readLine() ?: return@use
                val path = line.split(' ').getOrNull(1) ?: return@use
                val code = Regex("[?&]code=([^&]+)").find(path)?.groupValues?.get(1)?.let { URLDecoder.decode(it, "UTF-8") }
                val body = if (code != null) {
                    """<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
  <meta http-equiv="refresh" content="0;url=chatdigest://signed-in">
  <title>Signed in | Chat Digest</title>
  <style>
    :root { color-scheme: light dark; }
    body {
      margin: 0;
      min-block-size: 100dvh;
      display: grid;
      place-items: center;
      font-family: system-ui, -apple-system, sans-serif;
      line-height: 1.5;
      background: Canvas;
      color: CanvasText;
      padding: max(1.25rem, env(safe-area-inset-top)) max(1.25rem, env(safe-area-inset-right)) max(1.25rem, env(safe-area-inset-bottom)) max(1.25rem, env(safe-area-inset-left));
      box-sizing: border-box;
    }
    main {
      max-inline-size: 28rem;
      inline-size: 100%;
    }
    h1 {
      font-size: 1.5rem;
      margin: 0 0 0.5rem;
      text-wrap: balance;
    }
    p {
      margin: 0 0 1.25rem;
      text-wrap: pretty;
    }
    a.btn {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      min-block-size: 48px;
      padding: 0.75rem 1.25rem;
      border-radius: 999px;
      background: LinkText;
      color: Canvas;
      text-decoration: none;
      font-weight: 600;
      border: 2px solid transparent;
    }
    a.btn:focus-visible {
      outline: 3px solid CanvasText;
      outline-offset: 3px;
    }
    @media (prefers-reduced-motion: no-preference) {
      a.btn { transition: scale 150ms ease-out; }
      a.btn:active { scale: 0.97; }
    }
  </style>
</head>
<body>
  <main>
    <h1><span aria-hidden="true">✓ </span>Signed in to OpenRouter</h1>
    <p>You can return to Chat Digest to finish setup.</p>
    <a class="btn" href="chatdigest://signed-in">Return to Chat Digest</a>
  </main>
</body>
</html>"""
                } else {
                    """<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
  <title>Sign-in cancelled | Chat Digest</title>
  <style>
    :root { color-scheme: light dark; }
    body {
      margin: 0;
      min-block-size: 100dvh;
      display: grid;
      place-items: center;
      font-family: system-ui, -apple-system, sans-serif;
      line-height: 1.5;
      background: Canvas;
      color: CanvasText;
      padding: max(1.25rem, env(safe-area-inset-top)) max(1.25rem, env(safe-area-inset-right)) max(1.25rem, env(safe-area-inset-bottom)) max(1.25rem, env(safe-area-inset-left));
      box-sizing: border-box;
    }
    main { max-inline-size: 28rem; inline-size: 100%; }
    h1 { font-size: 1.5rem; margin: 0 0 0.5rem; text-wrap: balance; }
    p { margin: 0 0 1.25rem; text-wrap: pretty; }
    a.btn {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      min-block-size: 48px;
      padding: 0.75rem 1.25rem;
      border-radius: 999px;
      border: 2px solid CanvasText;
      color: CanvasText;
      text-decoration: none;
      font-weight: 600;
    }
    a.btn:focus-visible { outline: 3px solid CanvasText; outline-offset: 3px; }
  </style>
</head>
<body>
  <main>
    <h1>Sign-in was cancelled</h1>
    <p>Return to Chat Digest to try signing in again.</p>
    <a class="btn" href="chatdigest://signed-in">Return to Chat Digest</a>
  </main>
</body>
</html>"""
                }
                val bytes = body.toByteArray()
                s.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    write(bytes); flush()
                }
                if (code != null) return code
                if (path.startsWith("/callback")) throw IllegalStateException("Sign-in was cancelled")
            }
        }
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
}
