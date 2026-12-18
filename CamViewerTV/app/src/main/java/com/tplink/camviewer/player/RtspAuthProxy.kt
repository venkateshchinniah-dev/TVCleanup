package com.tplink.camviewer.player

import android.util.Log
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.regex.Pattern
import kotlin.concurrent.thread

/**
 * Local transparent RTSP authentication proxy.
 *
 * Solves the Android/Media3 bug where usernames containing '@' (e.g. user@gmail.com)
 * break Uri.parse() and Media3's RTSP client, which splits authority on the first '@'.
 *
 * Media3 connects to rtsp://127.0.0.1:<localPort>/stream1 without credentials in the URI.
 * This proxy injects standard RFC 2617 Digest authentication headers using the raw email
 * username and password, intercepts 401 challenges, and retries automatically so that
 * ExoPlayer never crashes with DESCRIBE 401.
 */
class RtspAuthProxy(
    private val targetHost: String,
    private val targetPort: Int,
    private val username: String,
    private val password: String
) {
    private val TAG = "RtspAuthProxy"
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var isRunning = false

    var localPort: Int = 0
        private set

    @Volatile
    private var realm: String? = null

    @Volatile
    private var nonce: String? = null

    @Volatile
    private var opaque: String? = null

    @Volatile
    private var qop: String? = null

    fun start(): Int {
        serverSocket = ServerSocket(0).apply {
            reuseAddress = true
        }
        localPort = serverSocket!!.localPort
        isRunning = true
        Log.i(TAG, "Proxy started on 127.0.0.1:$localPort -> $targetHost:$targetPort for user $username")

        // Pre-fetch authentication realm & nonce from camera in background so first DESCRIBE has credentials ready
        thread(name = "RtspProxy-Probe") {
            probeAuth()
        }

        thread(name = "RtspProxy-Accept") {
            while (isRunning) {
                try {
                    val client = serverSocket?.accept() ?: break
                    thread(name = "RtspProxy-Session") {
                        handleSession(client)
                    }
                } catch (e: Exception) {
                    if (isRunning) Log.e(TAG, "Accept error: ${e.message}")
                    break
                }
            }
        }
        return localPort
    }

    fun stop() {
        isRunning = false
        try {
            serverSocket?.close()
        } catch (e: Exception) {
            // Ignore
        }
        serverSocket = null
        Log.i(TAG, "Proxy stopped")
    }

    private fun probeAuth() {
        try {
            Socket().use { s ->
                s.soTimeout = 2000
                s.connect(InetSocketAddress(targetHost, targetPort), 2000)
                val probeReq = "DESCRIBE rtsp://$targetHost:$targetPort/stream1 RTSP/1.0\r\nCSeq: 1\r\nUser-Agent: CamViewer\r\n\r\n"
                s.getOutputStream().write(probeReq.toByteArray(Charsets.UTF_8))
                s.getOutputStream().flush()
                val buf = ByteArray(2048)
                val n = s.getInputStream().read(buf)
                if (n > 0) {
                    val resp = String(buf, 0, n, Charsets.UTF_8)
                    parseAuthHeaders(resp)
                    Log.i(TAG, "probeAuth captured realm='$realm', nonce='$nonce', opaque='$opaque', qop='$qop'")
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "probeAuth note: ${e.message} (in-stream auth handling will handle challenge)")
        }
    }

    private fun parseAuthHeaders(resp: String) {
        val rMatcher = Pattern.compile("realm=\"([^\"]+)\"").matcher(resp)
        val nMatcher = Pattern.compile("nonce=\"([^\"]+)\"").matcher(resp)
        val oMatcher = Pattern.compile("opaque=\"([^\"]+)\"").matcher(resp)
        val qMatcher = Pattern.compile("qop=\"?([^\",\\s]+)\"?").matcher(resp)

        if (rMatcher.find()) realm = rMatcher.group(1)
        if (nMatcher.find()) nonce = nMatcher.group(1)
        if (oMatcher.find()) opaque = oMatcher.group(1)
        if (qMatcher.find()) qop = qMatcher.group(1)
    }

    private fun md5(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun buildDigestHeader(method: String, uri: String): String? {
        val r = realm ?: return null
        val n = nonce ?: return null
        val ha1 = md5("$username:$r:$password")
        val ha2 = md5("$method:$uri")

        val currentQop = qop
        val resp: String
        val extra: String

        if (currentQop != null && (currentQop.equals("auth", ignoreCase = true) || currentQop.contains("auth"))) {
            val cnonce = "0a4f113b"
            val nc = "00000001"
            resp = md5("$ha1:$n:$nc:$cnonce:auth:$ha2")
            extra = ", qop=\"auth\", nc=$nc, cnonce=\"$cnonce\""
        } else {
            resp = md5("$ha1:$n:$ha2")
            extra = ""
        }

        val op = opaque
        val opaquePart = if (!op.isNullOrEmpty()) ", opaque=\"$op\"" else ""

        return "Digest username=\"$username\", realm=\"$r\", nonce=\"$n\", uri=\"$uri\", response=\"$resp\"$extra$opaquePart"
    }

    private fun injectAuthHeader(request: String, authHeader: String?): String {
        if (authHeader == null) return request
        // Remove existing Authorization line if any
        val lines = request.split("\r\n")
        val filtered = lines.filterNot { it.startsWith("Authorization:", ignoreCase = true) }
        val cleaned = filtered.joinToString("\r\n")
        val idx = cleaned.indexOf("\r\n\r\n")
        return if (idx != -1) {
            cleaned.substring(0, idx) + "\r\nAuthorization: $authHeader" + cleaned.substring(idx)
        } else {
            cleaned + "\r\nAuthorization: $authHeader\r\n\r\n"
        }
    }

    private fun handleSession(clientSocket: Socket) {
        val camSocket = Socket()
        try {
            clientSocket.tcpNoDelay = true
            camSocket.tcpNoDelay = true
            camSocket.connect(InetSocketAddress(targetHost, targetPort), 5000)
            Log.i(TAG, "Connected to real camera at $targetHost:$targetPort")

            val clientIn = clientSocket.getInputStream()
            val clientOut = clientSocket.getOutputStream()
            val camIn = camSocket.getInputStream()
            val camOut = camSocket.getOutputStream()

            // State shared across the session
            var lastMethod: String? = null
            var lastUri: String? = null
            var lastRequest: String? = null
            var retryCount = 0

            val t1 = thread(name = "RtspProxy-ClientToCam") {
                val buffer = ByteArray(16384)
                while (isRunning) {
                    val count = clientIn.read(buffer)
                    if (count <= 0) break

                    if (isRtspText(buffer, count)) {
                        var reqStr = String(buffer, 0, count, Charsets.UTF_8)

                        // Rewrite localhost URLs to target camera URLs
                        reqStr = reqStr.replace("127.0.0.1:$localPort", "$targetHost:$targetPort")
                        reqStr = reqStr.replace("127.0.0.1", "$targetHost:$targetPort")

                        val lines = reqStr.split("\r\n")
                        val startLine = lines.firstOrNull() ?: ""
                        val parts = startLine.split(" ")
                        if (parts.size >= 2) {
                            lastMethod = parts[0]
                            lastUri = parts[1]
                            lastRequest = reqStr
                            retryCount = 0

                            // Inject Digest authorization if credentials/nonce are known
                            if (realm != null && nonce != null) {
                                val auth = buildDigestHeader(lastMethod!!, lastUri!!)
                                if (auth != null) {
                                    reqStr = injectAuthHeader(reqStr, auth)
                                    Log.d(TAG, "Injected Digest Authorization for $lastMethod $lastUri")
                                }
                            }
                        }

                        val outBytes = reqStr.toByteArray(Charsets.UTF_8)
                        synchronized(camOut) {
                            camOut.write(outBytes)
                            camOut.flush()
                        }
                    } else {
                        // Binary data
                        synchronized(camOut) {
                            camOut.write(buffer, 0, count)
                            camOut.flush()
                        }
                    }
                }
            }

            val t2 = thread(name = "RtspProxy-CamToClient") {
                val buffer = ByteArray(16384)
                while (isRunning) {
                    val count = camIn.read(buffer)
                    if (count <= 0) break

                    if (isRtspText(buffer, count)) {
                        val respStr = String(buffer, 0, count, Charsets.UTF_8)

                        // Intercept 401 Unauthorized from camera
                        if (respStr.contains("401 Unauthorized")) {
                            parseAuthHeaders(respStr)
                            Log.i(TAG, "Captured 401 Unauthorized from camera (realm='$realm', nonce='$nonce')")

                            val curMethod = lastMethod
                            val curUri = lastUri
                            val curReq = lastRequest

                            // If we have not retried this request yet, retry it with the new nonce
                            if (curMethod != null && curUri != null && curReq != null && retryCount == 0) {
                                retryCount++
                                val authHeader = buildDigestHeader(curMethod, curUri)
                                if (authHeader != null) {
                                    val retryReq = injectAuthHeader(curReq, authHeader)
                                    Log.i(TAG, "Retrying $curMethod internally with new nonce. Suppressing 401 to ExoPlayer.")
                                    synchronized(camOut) {
                                        camOut.write(retryReq.toByteArray(Charsets.UTF_8))
                                        camOut.flush()
                                    }
                                    // Suppress sending 401 to ExoPlayer!
                                    continue
                                }
                            } else {
                                Log.w(TAG, "401 persists after retry. Passing to ExoPlayer (invalid credentials).")
                            }
                        }

                        // Success response or terminal error: rewrite addresses and SDP body
                        retryCount = 0
                        val rewritten = rewriteRtspResponse(respStr)
                        val outBytes = rewritten.toByteArray(Charsets.UTF_8)
                        synchronized(clientOut) {
                            clientOut.write(outBytes)
                            clientOut.flush()
                        }
                    } else {
                        // Interleaved binary RTP packets ($0 or $1)
                        synchronized(clientOut) {
                            clientOut.write(buffer, 0, count)
                            clientOut.flush()
                        }
                    }
                }
            }

            t1.join()
            t2.join()
        } catch (e: Exception) {
            Log.e(TAG, "Session error: ${e.message}")
        } finally {
            try { clientSocket.close() } catch (e: Exception) {}
            try { camSocket.close() } catch (e: Exception) {}
            Log.i(TAG, "Session finished")
        }
    }

    private fun rewriteRtspResponse(respStr: String): String {
        val separator = "\r\n\r\n"
        val idx = respStr.indexOf(separator)
        if (idx == -1) {
            return respStr.replace("$targetHost:$targetPort", "127.0.0.1:$localPort")
                .replace(targetHost, "127.0.0.1:$localPort")
        }

        var headers = respStr.substring(0, idx)
        var body = respStr.substring(idx + separator.length)

        // Rewrite host in headers and body
        headers = headers.replace("$targetHost:$targetPort", "127.0.0.1:$localPort")
            .replace(targetHost, "127.0.0.1:$localPort")

        if (body.isNotEmpty()) {
            body = body.replace("$targetHost:$targetPort", "127.0.0.1:$localPort")
                .replace(targetHost, "127.0.0.1:$localPort")

            val bodyBytes = body.toByteArray(Charsets.UTF_8)
            // Recalculate Content-Length if present so Media3 SDP parser gets exact byte count
            headers = headers.replace(
                Regex("Content-Length:\\s*\\d+", RegexOption.IGNORE_CASE),
                "Content-Length: ${bodyBytes.size}"
            )
        }

        return headers + separator + body
    }

    private fun isRtspText(buf: ByteArray, len: Int): Boolean {
        if (len < 4) return false
        // Interleaved binary RTP packets start with '$' (0x24)
        if (buf[0] == 0x24.toByte()) return false

        val prefix = String(buf, 0, minOf(len, 10), Charsets.US_ASCII)
        return prefix.startsWith("RTSP/") ||
                prefix.startsWith("OPTIONS") ||
                prefix.startsWith("DESCRIBE") ||
                prefix.startsWith("SETUP") ||
                prefix.startsWith("PLAY") ||
                prefix.startsWith("PAUSE") ||
                prefix.startsWith("TEARDOWN") ||
                prefix.startsWith("GET_") ||
                prefix.startsWith("SET_")
    }
}
