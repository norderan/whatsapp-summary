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
                val body = if (code != null)
                    """<html><head><meta name=viewport content="width=device-width"><meta http-equiv=refresh content="0;url=chatdigest://signed-in"></head>
                       <body style="font-family:sans-serif;padding:24px"><h2>Signed in ✓</h2>
                       <p><a href="chatdigest://signed-in" style="font-size:20px">Return to Chat Digest</a></p></body></html>"""
                else "<html><body><h2>Sign-in was cancelled.</h2></body></html>"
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
