package io.extend.android.core.protocol

/**
 * Mirrors phone/receiver.js and enforces app/server.js strict answer SDP invariants:
 * - No candidate / remote-candidates / end-of-candidates lines
 * - Contains a=recvonly
 * - Exactly one m= media section
 * - Length < 64000 characters
 */
object SdpSanitizer {
    const val MAX_SDP_LENGTH = 64000

    private val strippedLineRegex = Regex(
        pattern = "^a=(?:candidate:.*|remote-candidates:.*|end-of-candidates)\\r?\\n?",
        options = setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE),
    )
    private val forbiddenCandidateRegex = Regex(
        pattern = "^a=(?:candidate:|remote-candidates:)",
        options = setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE),
    )
    private val recvOnlyRegex = Regex(
        pattern = "^a=recvonly\\r?$",
        options = setOf(RegexOption.MULTILINE),
    )
    private val mediaSectionRegex = Regex(
        pattern = "^m=",
        options = setOf(RegexOption.MULTILINE),
    )

    fun sanitizeAndValidateAnswer(rawSdp: String): Result<String> = runCatching {
        val cleaned = strippedLineRegex.replace(rawSdp, "")
        require(cleaned.isNotEmpty() && cleaned.length < MAX_SDP_LENGTH) {
            "Answer SDP exceeds allowed size"
        }
        require(!forbiddenCandidateRegex.containsMatchIn(cleaned)) {
            "Answer SDP still contains candidate lines"
        }
        require(recvOnlyRegex.containsMatchIn(cleaned)) {
            "Answer SDP must negotiate recvonly video"
        }
        val mediaCount = mediaSectionRegex.findAll(cleaned).count()
        require(mediaCount == 1) {
            "Answer SDP must contain exactly one media section (found $mediaCount)"
        }
        cleaned
    }
}
