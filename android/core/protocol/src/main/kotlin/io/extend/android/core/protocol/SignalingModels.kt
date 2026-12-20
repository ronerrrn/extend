package io.extend.android.core.protocol

sealed interface ServerMessage {
    data class Challenge(
        val id: String,
        val paired: Boolean,
    ) : ServerMessage

    data object Accepted : ServerMessage

    data class Offer(
        val sdp: String,
        val signature: String,
    ) : ServerMessage

    data class DiagnosticsSubscription(
        val active: Boolean,
        val seq: Long,
        val signature: String,
    ) : ServerMessage
}

sealed interface ClientMessage {
    data class Join(
        val proof: String,
    ) : ClientMessage

    data class Answer(
        val sdp: String,
        val signature: String,
    ) : ClientMessage

    data class Metrics(
        val seq: Long,
        val body: String,
        val signature: String,
    ) : ClientMessage
}

object SignalingCodec {
    private val hex48OrMore = Regex("^[a-f0-9]{16,128}$")
    private val hex64 = Regex("^[a-f0-9]{64}$")

    fun decodeServerMessage(rawJson: String): Result<ServerMessage> = runCatching {
        val obj = MinimalJson.parseObject(rawJson)
        val type = obj["type"] as? String ?: throw IllegalArgumentException("Missing message type")
        when (type) {
            "challenge" -> {
                val id = obj["id"] as? String ?: throw IllegalArgumentException("Missing challenge id")
                val paired = obj["paired"] as? Boolean ?: throw IllegalArgumentException("Missing paired flag")
                require(hex48OrMore.matches(id)) { "Invalid challenge id format" }
                ServerMessage.Challenge(id = id, paired = paired)
            }
            "accepted" -> ServerMessage.Accepted
            "offer" -> {
                val sdp = obj["sdp"] as? String ?: throw IllegalArgumentException("Missing offer SDP")
                val sig = obj["signature"] as? String ?: throw IllegalArgumentException("Missing offer signature")
                require(sdp.length < SdpSanitizer.MAX_SDP_LENGTH) { "Offer SDP too large" }
                require(hex64.matches(sig)) { "Invalid offer signature format" }
                ServerMessage.Offer(sdp = sdp, signature = sig)
            }
            "diagnostics" -> {
                val active = obj["active"] as? Boolean ?: throw IllegalArgumentException("Missing active flag")
                val seqNum = obj["seq"] as? Long ?: throw IllegalArgumentException("Missing integer seq")
                val sig = obj["signature"] as? String ?: throw IllegalArgumentException("Missing diagnostics signature")
                require(seqNum > 0) { "Invalid diagnostics sequence number" }
                require(hex64.matches(sig)) { "Invalid diagnostics signature format" }
                ServerMessage.DiagnosticsSubscription(active = active, seq = seqNum, signature = sig)
            }
            else -> throw IllegalArgumentException("Unknown server message type: $type")
        }
    }

    fun encodeClientMessage(message: ClientMessage): String = when (message) {
        is ClientMessage.Join -> MinimalJson.writeObject(
            listOf(
                "type" to "join",
                "proof" to message.proof,
            ),
        )
        is ClientMessage.Answer -> MinimalJson.writeObject(
            listOf(
                "type" to "answer",
                "sdp" to message.sdp,
                "signature" to message.signature,
            ),
        )
        is ClientMessage.Metrics -> MinimalJson.writeObject(
            listOf(
                "type" to "metrics",
                "seq" to message.seq,
                "body" to message.body,
                "signature" to message.signature,
            ),
        )
    }
}
