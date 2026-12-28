package app.pubky.observability

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Port of iOS's `TelemetryScrubberTests`, plus coverage for Android-specific invite codes and file paths.
 */
class TelemetryScrubberTest {
    private val pubky = "zm5a38z6ijwqhwmhgbnt91a8bb5hg9fir39rqmxmi1jc5uitezxy"
    private val redacted = TelemetryScrubber.PUBKY_REDACTED

    @Test
    fun redactsAPubkyURIWithItsPath() {
        assertEquals(
            "PUT $redacted failed",
            TelemetryScrubber.scrub("PUT pubky://$pubky/pub/pubky.app/posts/0034 failed"),
        )
    }

    @Test
    fun redactsAHomeserverHost() {
        assertEquals(
            "GET $redacted returned 404",
            TelemetryScrubber.scrub("GET https://_pubky.$pubky/pub/x returned 404"),
        )
    }

    @Test
    fun redactsTheCompactAndBareKeyForms() {
        assertEquals(
            "user $redacted not found",
            TelemetryScrubber.scrub("user pubky$pubky not found"),
        )
        assertEquals(
            "key $redacted.",
            TelemetryScrubber.scrub("key $pubky."),
        )
        assertEquals(
            "key $redacted",
            TelemetryScrubber.scrub("key ${pubky.uppercase()}"),
        )
    }

    @Test
    fun redactsEmailsAndPhoneNumbers() {
        assertEquals(
            "mail ${TelemetryScrubber.EMAIL_REDACTED} now",
            TelemetryScrubber.scrub("mail bob@example.com now"),
        )
        assertEquals(
            "call ${TelemetryScrubber.PHONE_REDACTED} today",
            TelemetryScrubber.scrub("call +44 20 7946 0958 today"),
        )
    }

    @Test
    fun redactsInviteCodesAndFilePaths() {
        assertEquals(
            "invite ${TelemetryScrubber.INVITE_REDACTED} rejected",
            TelemetryScrubber.scrub("invite TEST-9876-ABCD rejected"),
        )
        assertEquals(
            "callback ${TelemetryScrubber.INVITE_REDACTED}&ok=1",
            TelemetryScrubber.scrub("callback signup_token=secretinvite123&ok=1"),
        )
        assertEquals(
            "open ${TelemetryScrubber.PATH_REDACTED}: ENOENT",
            TelemetryScrubber.scrub("open /data/user/0/app.pubky.mobile/no_backup/session/record: ENOENT"),
        )
        assertEquals(
            "open \"${TelemetryScrubber.PATH_REDACTED}\" failed",
            TelemetryScrubber.scrub("open \"/storage/emulated/0/Download/Alice Smith.jpg\" failed"),
        )
        assertEquals(
            "open ${TelemetryScrubber.PATH_REDACTED}: Permission denied",
            TelemetryScrubber.scrub("open /data/user/0/My(Private)File.jpg: Permission denied"),
        )
        assertEquals(
            "read ${TelemetryScrubber.PATH_REDACTED}\nnext",
            TelemetryScrubber.scrub("read /storage/emulated/0/Download/Alice Smith.jpg\nnext"),
        )
        assertEquals(
            "uri \"${TelemetryScrubber.PATH_REDACTED}\" unreadable",
            TelemetryScrubber.scrub("uri \"content://media/external/images/Alice Smith (1).jpg\" unreadable"),
        )
        assertEquals(
            "uri ${TelemetryScrubber.PATH_REDACTED}: unreadable",
            TelemetryScrubber.scrub("uri content://com.android.providers.downloads/My(Private)File.jpg: unreadable"),
        )
        assertEquals(
            "file ${TelemetryScrubber.PATH_REDACTED}: missing",
            TelemetryScrubber.scrub("file file:///storage/emulated/0/Download/Alice Smith.jpg: missing"),
        )
        assertEquals(
            "file \"${TelemetryScrubber.PATH_REDACTED}\" missing",
            TelemetryScrubber.scrub("file \"file:///data/user/0/My(Private)File.jpg\" missing"),
        )
        assertEquals(
            TelemetryScrubber.PATH_REDACTED,
            TelemetryScrubber.scrub("/storage/emulated/0/Download/O'Connor medical record.pdf"),
        )
        assertEquals(
            "uri ${TelemetryScrubber.PATH_REDACTED}: unreadable",
            TelemetryScrubber.scrub("uri file:/storage/emulated/0/DCIM/Alice.jpg: unreadable"),
        )
        assertEquals(
            "cannot read '${TelemetryScrubber.PATH_REDACTED}: open failed",
            TelemetryScrubber.scrub("cannot read '/storage/emulated/0/Download/O'Connor.pdf': open failed"),
        )
    }

    @Test
    fun handlesOverlapBetweenInviteCodesAndPhoneNumbers() {
        assertEquals(
            "call ${TelemetryScrubber.PHONE_REDACTED} today",
            TelemetryScrubber.scrub("call +44 20 7946-0958-1234 today"),
        )
        assertEquals(
            "digits ${TelemetryScrubber.PHONE_REDACTED} ok",
            TelemetryScrubber.scrub("digits 1234-5678-9012 ok"),
        )
        assertEquals(
            "code ${TelemetryScrubber.INVITE_REDACTED} ok",
            TelemetryScrubber.scrub("code TEST-9876-1234 ok"),
        )
        assertEquals(
            "code ${TelemetryScrubber.INVITE_REDACTED} ok",
            TelemetryScrubber.scrub("code 1234-9876-TEST ok"),
        )
    }

    @Test
    fun leavesOperationalTextAlone() {
        val text = "Nexus stream /v0/stream/posts returned HTTP 503 after 3 retries"
        assertEquals(text, TelemetryScrubber.scrub(text))
        val uuid = "request f47ac10b-58cc-4372-a567-0e02b2c3d479 timed out on /v1/static/files/abc"
        assertEquals(uuid, TelemetryScrubber.scrub(uuid))
        val http = "GET https://nexus.example/v0/data/x returned 200"
        assertEquals(http, TelemetryScrubber.scrub(http))
    }

    @Test
    fun redactsSensitiveKeysAndScrubsNestedStrings() {
        val scrubbed = TelemetryScrubber.scrub(
            mapOf(
                "displayName" to "Alice",
                "author_id" to "anything",
                "invite_code" to "ABCD-1234-EFGH",
                "filePath" to "/data/user/0/app.pubky.mobile/files/x",
                "url" to "pubky://$pubky/pub/x",
                "nested" to mapOf("note" to "from bob@example.com", "count" to 3),
                "list" to listOf("pubky$pubky", 7),
            ),
        )
        assertEquals(TelemetryScrubber.SENSITIVE_VALUE_REDACTED, scrubbed["displayName"])
        assertEquals(TelemetryScrubber.SENSITIVE_VALUE_REDACTED, scrubbed["author_id"])
        assertEquals(TelemetryScrubber.SENSITIVE_VALUE_REDACTED, scrubbed["invite_code"])
        assertEquals(TelemetryScrubber.SENSITIVE_VALUE_REDACTED, scrubbed["filePath"])
        assertEquals(redacted, scrubbed["url"])
        @Suppress("UNCHECKED_CAST")
        val nested = scrubbed["nested"] as Map<String, Any?>
        assertEquals("from ${TelemetryScrubber.EMAIL_REDACTED}", nested["note"])
        assertEquals(3, nested["count"])
        @Suppress("UNCHECKED_CAST")
        val list = scrubbed["list"] as List<Any?>
        assertEquals(redacted, list[0])
        assertEquals(7, list[1])
    }
}
