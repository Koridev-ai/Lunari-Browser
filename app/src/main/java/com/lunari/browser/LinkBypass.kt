package com.lunari.browser

import android.content.Context
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object LinkBypass {

    private const val PREFS = "lunari"
    private const val KEY = "bypass_links"
    private const val TIMEOUT_MS = 15000
    private const val MAX_BODY = 2_000_000
    private const val MAX_HOPS = 5
    private const val MAX_B64_LAYERS = 5
    private const val EXEY_REQUESTS = 12
    private const val EXEY_BUDGET_MS = 45_000L
    private const val EXEY_RETRY_WAIT_MS = 8_000L
    private const val UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    private val CLKSH_HOSTS = setOf(
        "clksz.com",
        "clk.sh",
        "clkom.com",
        "cliksh.com",
        "clks.pro",
        "clkim.com",
        "clksite.com",
        "clk.asia",
        "srnky.com"
    )

    private val EXEY_HOSTS = setOf("exeygo.com", "exe.io")

    private val CAPTCHA = Regex("recaptcha|hcaptcha|turnstile|cf-challenge", RegexOption.IGNORE_CASE)
    private val HUMAN_FIELDS = Regex("name=[\"'](?:visit_token|ad_type)[\"']", RegexOption.IGNORE_CASE)
    private val FORM_RE = Regex("<form\\b[\\s\\S]*?</form>", RegexOption.IGNORE_CASE)
    private val OPEN_FORM_RE = Regex("<form\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val INPUT_RE = Regex("<input\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val B64_CHARS = Regex("[A-Za-z0-9+/]+=*")
    private val HTTP_ENCODED = Regex("^https?%3A", RegexOption.IGNORE_CASE)
    private val HTTP_URL = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
    private val AUTH_PATH = Regex(
        "(?i)/(login|logout|signin|signout|sign-in|sign-out|auth|oauth2?|sso|callback|account|checkout|pay)(/|$)"
    )

    @Volatile
    var enabled: Boolean = true
        private set

    fun init(context: Context) {
        enabled = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)
    }

    fun setEnabled(context: Context, on: Boolean) {
        enabled = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY, on)
            .apply()
    }

    fun matches(uri: Uri): Boolean {
        if (!enabled) return false
        val scheme = uri.scheme ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.lowercase() ?: return false
        if (host in CLKSH_HOSTS || host in EXEY_HOSTS) return true
        return findBase64Target(uri.toString()) != null
    }

    fun resolveFinal(url: String): String? {
        var current = url
        val seen = HashSet<String>()
        seen.add(current)
        var hops = 0
        while (hops < MAX_HOPS) {
            hops++
            val next = resolveOnce(current) ?: break
            if (!next.startsWith("http://", true) && !next.startsWith("https://", true)) break
            if (!seen.add(next)) break
            current = next
            if (!matches(Uri.parse(current))) break
        }
        return if (current == url) null else current
    }

    private fun resolveOnce(url: String): String? {
        val host = hostOf(url) ?: return null
        val viaHost = try {
            when {
                host in CLKSH_HOSTS -> resolveClksh(url)
                host in EXEY_HOSTS -> resolveExeygo(url)
                else -> null
            }
        } catch (e: Exception) {
            null
        }
        return viaHost ?: findBase64Target(url)
    }

    private class Response(
        val status: Int,
        val location: String?,
        val cookies: List<String>,
        val text: String
    ) {
        val redirect: Boolean get() = status in 300..399 && !location.isNullOrEmpty()
    }

    private class Form(val action: String, val body: String)

    private fun hostOf(url: String): String? = Uri.parse(url).host?.lowercase()

    private fun firstSegment(url: String): String? =
        Uri.parse(url).pathSegments.firstOrNull { it.isNotEmpty() }

    private fun absolute(base: String, relative: String): String =
        URL(URL(base), relative).toString()

    private fun originOf(url: String): String {
        val u = URL(url)
        return u.protocol + "://" + u.host + (if (u.port != -1) ":" + u.port else "")
    }

    private fun unescapeAmp(text: String): String = text.replace("&amp;", "&")

    private fun getAttr(tag: String, name: String): String? =
        Regex("(?<![\\w-])" + name + "\\s*=\\s*[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)
            .find(tag)?.groupValues?.get(1)

    private fun readLimited(stream: InputStream?, max: Int): String {
        if (stream == null) return ""
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        try {
            stream.use { s ->
                while (out.size() < max) {
                    val n = s.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
            }
        } catch (e: Exception) {
        }
        return out.toString("UTF-8")
    }

    private fun fetch(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        maxBytes: Int = MAX_BODY
    ): Response {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.requestMethod = method
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Accept", "text/html,*/*;q=0.8")
            for ((key, value) in headers) conn.setRequestProperty(key, value)
            if (body != null) {
                val bytes = body.toByteArray(StandardCharsets.UTF_8)
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val status = conn.responseCode
            val location = conn.getHeaderField("Location")
            val cookies = conn.headerFields
                .filterKeys { it.equals("set-cookie", ignoreCase = true) }
                .values
                .flatten()
            val type = conn.contentType ?: ""
            val readable = type.isEmpty() || type.startsWith("text/", true) ||
                type.contains("xml", true) || type.contains("json", true) || type.contains("javascript", true)
            val redirect = status in 300..399 && !location.isNullOrEmpty()
            val text = if (redirect || !readable || method == "HEAD") {
                ""
            } else {
                readLimited(if (status >= 400) conn.errorStream else conn.inputStream, maxBytes)
            }
            return Response(status, location, cookies, text)
        } finally {
            conn.disconnect()
        }
    }

    private fun parseSetCookie(list: List<String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (cookie in list) {
            val pair = cookie.substringBefore(';')
            val eq = pair.indexOf('=')
            if (eq > 0) out[pair.substring(0, eq).trim()] = pair.substring(eq + 1).trim()
        }
        return out
    }

    private fun cookieHeader(jar: Map<String, String>): String =
        jar.entries.joinToString("; ") { it.key + "=" + it.value }

    private fun rot13(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text) {
            when {
                c in 'a'..'z' -> sb.append('a' + (c - 'a' + 13) % 26)
                c in 'A'..'Z' -> sb.append('A' + (c - 'A' + 13) % 26)
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun tryBase64Url(input: String, depth: Int = 0): String? {
        if (input.length < 12 || depth >= MAX_B64_LAYERS) return null
        val raw = Uri.decode(input).replace('-', '+').replace('_', '/')
        if (!B64_CHARS.matches(raw)) return null
        for (candidate in listOf(raw, rot13(raw))) {
            val decoded = try {
                String(Base64.decode(candidate, Base64.DEFAULT), StandardCharsets.UTF_8)
            } catch (e: IllegalArgumentException) {
                continue
            }
            var text = decoded
            if (HTTP_ENCODED.containsMatchIn(text)) text = Uri.decode(text)
            if (HTTP_URL.matches(text)) return text
            val inner = tryBase64Url(text, depth + 1)
            if (inner != null) return inner
        }
        return null
    }

    private fun isSafeTarget(source: Uri, target: String): Boolean {
        val targetHost = Uri.parse(target).host?.lowercase()?.removePrefix("www.") ?: return false
        val sourceHost = source.host?.lowercase()?.removePrefix("www.") ?: return false
        if (targetHost == sourceHost) return false
        return !AUTH_PATH.containsMatchIn(source.path ?: "")
    }

    private fun findBase64Target(url: String): String? {
        val uri = Uri.parse(url)
        if (uri.encodedQuery.isNullOrEmpty() && uri.encodedFragment.isNullOrEmpty()) return null
        val candidates = ArrayList<String>()
        uri.encodedQuery?.let { candidates.add(it) }
        uri.encodedFragment?.let { candidates.add(it) }
        try {
            for (name in uri.queryParameterNames) {
                candidates.add(name)
                uri.getQueryParameter(name)?.let { candidates.add(it) }
            }
        } catch (e: UnsupportedOperationException) {
        }
        for (candidate in candidates) {
            val decoded = tryBase64Url(candidate.replace(' ', '+')) ?: continue
            if (isSafeTarget(uri, decoded)) return decoded
        }
        return null
    }

    private fun resolveClksh(url: String): String? {
        val alias = firstSegment(url) ?: return null
        val jar = LinkedHashMap<String, String>()

        val first = fetch(url, maxBytes = 1000)
        jar.putAll(parseSetCookie(first.cookies))

        val second = fetch(url, headers = mapOf("Cookie" to cookieHeader(jar)))
        jar.putAll(parseSetCookie(second.cookies))
        val html = second.text

        if (HUMAN_FIELDS.containsMatchIn(html)) return null

        val actionRe = Regex(
            "action=[\"']([^\"']*?/b/" + Regex.escape(alias) + "\\?[^\"']*\\bd=[^\"']+\\bs=[^\"']+)[\"']",
            RegexOption.IGNORE_CASE
        )
        val match = actionRe.find(html) ?: return null

        val endpoint = absolute(url, unescapeAmp(match.groupValues[1]))
        val b64 = Uri.parse(endpoint).getQueryParameter("d")
        val decoded = b64?.let { tryBase64Url(it.replace(' ', '+')) }
        if (decoded != null) return decoded

        val post = try {
            fetch(
                endpoint,
                "POST",
                mapOf(
                    "Content-Type" to "application/x-www-form-urlencoded",
                    "Cookie" to cookieHeader(jar),
                    "Referer" to url
                ),
                "",
                1000
            )
        } catch (e: Exception) {
            return null
        }
        return if (post.redirect) absolute(endpoint, post.location!!) else null
    }

    private fun isExeyHost(url: String): Boolean = hostOf(url) in EXEY_HOSTS

    private fun findExeyForm(html: String, alias: String, base: String): Form? {
        var fallback: Form? = null
        for (match in FORM_RE.findAll(html)) {
            val block = match.value
            val open = OPEN_FORM_RE.find(block)?.value ?: continue
            if ((getAttr(open, "method") ?: "").lowercase() != "post") continue

            val action = try {
                absolute(base, unescapeAmp(getAttr(open, "action") ?: ""))
            } catch (e: Exception) {
                continue
            }
            if (!isExeyHost(action)) continue

            val fields = LinkedHashMap<String, String>()
            for (input in INPUT_RE.findAll(block)) {
                val tag = input.value
                val name = getAttr(tag, "name")
                if (!name.isNullOrEmpty() && (getAttr(tag, "type") ?: "").lowercase() == "hidden") {
                    fields[name] = unescapeAmp(getAttr(tag, "value") ?: "")
                }
            }
            if (!fields.containsKey("_token")) continue

            val body = fields.entries.joinToString("&") {
                URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
            }
            val form = Form(action, body)
            if (firstSegment(action) == alias) return form
            if (Uri.parse(action).path != "/locale" && fallback == null) fallback = form
        }
        return fallback
    }

    private fun resolveExeygo(url: String): String? {
        val alias = firstSegment(url) ?: return null
        val jars = HashMap<String, LinkedHashMap<String, String>>()

        fun send(
            target: String,
            method: String = "GET",
            headers: Map<String, String> = emptyMap(),
            body: String? = null,
            maxBytes: Int = MAX_BODY
        ): Response {
            val jar = jars.getOrPut(hostOf(target) ?: "") { LinkedHashMap() }
            val merged = HashMap(headers)
            merged["Cookie"] = cookieHeader(jar)
            val res = fetch(target, method, merged, body, maxBytes)
            jar.putAll(parseSetCookie(res.cookies))
            return res
        }

        val deadline = System.currentTimeMillis() + EXEY_BUDGET_MS
        var current = url
        var pageText: String? = null
        var pageUrl = url
        var last: String? = null
        var waited = false
        var requests = 0

        while (requests < EXEY_REQUESTS && System.currentTimeMillis() < deadline) {
            requests++

            if (pageText == null) {
                val res = send(current)
                if (res.redirect) {
                    val next = absolute(current, res.location!!)
                    if (!isExeyHost(next)) return next
                    current = next
                    continue
                }
                pageText = res.text
                pageUrl = current
            }

            val text = pageText ?: return null
            val form = findExeyForm(text, alias, pageUrl) ?: return null

            val signature = form.action + "|" + form.body
            if (signature == last) {
                if (waited) return null
                waited = true
                Thread.sleep(EXEY_RETRY_WAIT_MS)
            }
            last = signature

            val post = send(
                form.action,
                "POST",
                mapOf(
                    "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                    "Content-Type" to "application/x-www-form-urlencoded",
                    "Referer" to pageUrl,
                    "Origin" to originOf(form.action)
                ),
                form.body,
                500_000
            )

            if (post.redirect) {
                val next = absolute(form.action, post.location!!)
                if (!isExeyHost(next)) return next
                current = next
                pageText = null
                continue
            }
            pageText = post.text
            pageUrl = form.action
            if (CAPTCHA.containsMatchIn(post.text)) return null
        }
        return null
    }
}
