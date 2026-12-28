package app.pubky.observability

import java.util.Locale

/**
 * Redacts what identifies a user from text that leaves the device as diagnostics: pubky keys and URIs,
 * homeserver hosts, email addresses, phone numbers, invite codes and device file paths.
 *
 * The pubky, homeserver, email, phone and sensitive-key rules match the iPhone app's
 * `TelemetryScrubber.swift` and the web app's `sentry.constants.ts`, so the same input produces the
 * same output on every client.
 */
object TelemetryScrubber {
    const val PUBKY_REDACTED = "[redacted: pubky identifier]"
    const val EMAIL_REDACTED = "[redacted: email]"
    const val PHONE_REDACTED = "[redacted: phone]"
    const val INVITE_REDACTED = "[redacted: invite code]"
    const val PATH_REDACTED = "[redacted: path]"
    const val SENSITIVE_VALUE_REDACTED = "[redacted: sensitive field]"

    private const val Z32 = "ybndrfg8ejkmcpqxot1uwisza345h769"

    /**
     * Applied in order: URI forms first so a key inside one is redacted with its whole URI; then
     * device file URIs and filesystem paths so paths carrying keys or digits are redacted whole
     * without touching HTTP API paths such as `/v0/stream/posts`; then bare keys, emails, invite
     * codes and phone numbers.
     */
    private val patterns: List<Pair<Regex, String>> = listOf(
        Regex("""\bpubky://[^\s"'<>]+""", RegexOption.IGNORE_CASE) to PUBKY_REDACTED,
        Regex("""\bhttps?://_pubky\.[^\s"'<>]+""", RegexOption.IGNORE_CASE) to PUBKY_REDACTED,
        Regex("""\bpubky[$Z32]{52}(?:/[^\s"'<>]*)?""", RegexOption.IGNORE_CASE) to PUBKY_REDACTED,
        Regex("""\b(?:file|content)://[^\s"'<>()]+""", RegexOption.IGNORE_CASE) to PATH_REDACTED,
        Regex("""(?<![A-Za-z0-9._~:/-])/(?:data|storage|sdcard|mnt|Users|home|var|tmp|private)/[^\s"'<>()]+""") to PATH_REDACTED,
        Regex("""\b[$Z32]{52}\b""", RegexOption.IGNORE_CASE) to PUBKY_REDACTED,
        Regex("""\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}\b""", RegexOption.IGNORE_CASE) to EMAIL_REDACTED,
        Regex("""\b(?:signup_token|signup_code|invite_code|invite)=[^\s"'<>&#]+""", RegexOption.IGNORE_CASE) to INVITE_REDACTED,
        Regex("""(?<![A-Za-z0-9-])[A-Za-z0-9]{4}-[A-Za-z0-9]{4}-[A-Za-z0-9]{4}(?![A-Za-z0-9-])""") to INVITE_REDACTED,
        Regex("""\+?\d[\d\s().-]{7,}\d""") to PHONE_REDACTED,
    )

    /** Keys whose whole value is redacted, compared lowercased with everything but letters and digits removed. */
    private val sensitiveKeys: Set<String> = setOf(
        "avatar", "bio", "displayname", "email", "file", "filepath", "firstname", "image", "invite", "invitecode",
        "lastname", "name", "phone", "phonenumber", "publickey", "pubky", "signature", "signupcode", "signuptoken",
        "user", "userid", "username",
        "author", "authorid", "followee", "follower", "mutee", "muter", "taggerid",
    )

    fun scrub(text: String): String =
        patterns.fold(text) { result, (regex, replacement) ->
            regex.replace(result) { replacement }
        }

    fun isSensitiveKey(key: String): Boolean =
        key.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() } in sensitiveKeys

    /** Redacts sensitive keys outright and scrubs every string below the others. */
    fun scrub(map: Map<String, Any?>): Map<String, Any?> =
        buildMap(map.size) {
            for ((key, value) in map) {
                put(key, if (isSensitiveKey(key)) SENSITIVE_VALUE_REDACTED else scrubValue(value))
            }
        }

    private fun scrubValue(value: Any?): Any? = when (value) {
        is String -> scrub(value)
        is Map<*, *> -> buildMap(value.size) {
            for ((k, v) in value) {
                val key = k?.toString()
                if (key != null && isSensitiveKey(key)) {
                    put(k, SENSITIVE_VALUE_REDACTED)
                } else {
                    put(k, scrubValue(v))
                }
            }
        }
        is List<*> -> value.map(::scrubValue)
        is Array<*> -> value.map(::scrubValue)
        is Iterable<*> -> value.map(::scrubValue)
        else -> value
    }
}
