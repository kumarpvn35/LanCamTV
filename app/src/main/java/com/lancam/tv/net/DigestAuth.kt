package com.lancam.tv.net

import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger

/**
 * HTTP Digest (RFC 2617, MD5, qop=auth) for the DVR's ISAPI web API.
 * The last challenge is reused pre-emptively, so most requests need one round trip.
 * It gives up instead of retrying when the DVR rejects the credentials, because
 * repeated failed logins lock the DVR account.
 */
class DigestAuth(private val user: String, private val pass: String) : Authenticator, Interceptor {
    @Volatile private var challenge: Map<String, String>? = null
    private val nc = AtomicInteger(0)
    private val random = SecureRandom()

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val ch = challenge
        val out = if (ch != null && req.header("Authorization") == null) {
            req.newBuilder().header("Authorization", header(ch, req)).build()
        } else req
        return chain.proceed(out)
    }

    override fun authenticate(route: Route?, response: Response): Request? {
        if (priorCount(response) >= 2) return null
        val headers = response.headers("WWW-Authenticate")
        val digest = headers.firstOrNull { it.startsWith("Digest", ignoreCase = true) }
        if (digest == null) {
            if (headers.any { it.startsWith("Basic", ignoreCase = true) } &&
                response.request.header("Authorization") == null
            ) {
                return response.request.newBuilder()
                    .header("Authorization", Credentials.basic(user, pass)).build()
            }
            return null
        }
        val ch = parse(digest)
        val sentAuth = response.request.header("Authorization")
        val stale = ch["stale"].equals("true", ignoreCase = true)
        // Same nonce rejected again and not stale -> wrong username/password.
        if (sentAuth != null && !stale && sentAuth.contains("nonce=\"${ch["nonce"]}\"")) return null
        challenge = ch
        nc.set(0)
        return response.request.newBuilder().header("Authorization", header(ch, response.request)).build()
    }

    private fun priorCount(r: Response): Int {
        var n = 0
        var p = r.priorResponse
        while (p != null) { n++; p = p.priorResponse }
        return n
    }

    private fun header(ch: Map<String, String>, req: Request): String {
        val realm = ch["realm"].orEmpty()
        val nonce = ch["nonce"].orEmpty()
        val qop = ch["qop"]?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }
        val uri = req.url.encodedPath + (req.url.encodedQuery?.let { "?$it" } ?: "")
        val ha1 = md5("$user:$realm:$pass")
        val ha2 = md5("${req.method}:$uri")
        val cnonce = ByteArray(8).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val ncs = "%08x".format(nc.incrementAndGet())
        val resp = if (qop != null) md5("$ha1:$nonce:$ncs:$cnonce:$qop:$ha2") else md5("$ha1:$nonce:$ha2")
        return buildString {
            append("Digest username=\"$user\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", response=\"$resp\"")
            if (qop != null) append(", qop=$qop, nc=$ncs, cnonce=\"$cnonce\"")
            ch["opaque"]?.let { append(", opaque=\"$it\"") }
            ch["algorithm"]?.let { append(", algorithm=$it") }
        }
    }

    private fun parse(h: String): Map<String, String> {
        val body = h.substringAfter(' ', "")
        return Regex("""(\w+)=(?:"([^"]*)"|([^,\s]*))""").findAll(body)
            .associate { m -> m.groupValues[1].lowercase() to (m.groups[2]?.value ?: m.groupValues[3]) }
    }

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
