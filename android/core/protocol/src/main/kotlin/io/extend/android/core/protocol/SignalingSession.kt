package io.extend.android.core.protocol

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

sealed interface SignalingEvent {
    data object SocketOpened : SignalingEvent
    class Authenticating(val usingResumeKey: Boolean, val provisionalKey: String) : SignalingEvent
    class Authenticated(val challengeId: String, val resumeKey: String) : SignalingEvent
    data object OfferReceived : SignalingEvent
    data object AnswerSent : SignalingEvent
    data class DiagnosticsSubscriptionChanged(val active: Boolean, val seq: Long) : SignalingEvent
    data class AuthRejected(val reason: String) : SignalingEvent
    data class Disconnected(val recoverable: Boolean, val reason: String) : SignalingEvent
}

/**
 * Single-connection Extend signaling state machine.
 * Enforces pairing HMAC authentication, one-time code erasure upon acceptance,
 * authenticated offer/answer exchange, and signed desktop diagnostics feedback.
 */
class SignalingSession(
    private val scope: CoroutineScope,
    private val transport: SignalingTransport,
    private val endpoint: ExtendEndpoint,
    initialPairingCode: String?,
    initialResumeKey: String?,
    private val onEvent: (SignalingEvent) -> Unit,
    private val onOffer: suspend (offerSdp: String) -> Result<String>,
) {
    private val closed = AtomicBoolean(false)

    @Volatile
    private var pairingCode: String? = initialPairingCode?.takeIf { it.isNotEmpty() }

    @Volatile
    private var resumeKey: String? = initialResumeKey?.takeIf { it.isNotEmpty() }

    @Volatile
    private var challengeId: String? = null

    @Volatile
    private var pendingResumeKey: String? = null

    @Volatile
    private var accepted: Boolean = false

    @Volatile
    private var activeDiagnosticsSeq: Long = 0L

    @Volatile
    private var diagnosticsActive: Boolean = false

    private val offerSeen = AtomicBoolean(false)
    private val metricsSampleSeq = AtomicLong(0L)

    fun start() {
        transport.connect(
            endpoint = endpoint,
            listener = object : SignalingTransport.Listener {
                override fun onOpen() {
                    if (!closed.get()) onEvent(SignalingEvent.SocketOpened)
                }

                override fun onTextMessage(text: String) {
                    if (!closed.get()) handleMessage(text)
                }

                override fun onClosed(code: Int, reason: String) {
                    if (!closed.compareAndSet(false, true)) return
                    clearEphemeralCode()
                    if (code == SignalingTransport.AUTH_REJECTED_CLOSURE) {
                        resumeKey = null
                        onEvent(
                            SignalingEvent.AuthRejected(
                                "Код истёк, неверен или экран уже занят",
                            ),
                        )
                    } else {
                        onEvent(
                            SignalingEvent.Disconnected(
                                recoverable = true,
                                reason = "Соединение прервано ($code)",
                            ),
                        )
                    }
                }

                override fun onFailure(error: Throwable) {
                    if (!closed.compareAndSet(false, true)) return
                    clearEphemeralCode()
                    val recoverable = error !is SecurityException
                    onEvent(
                        SignalingEvent.Disconnected(
                            recoverable = recoverable,
                            reason = error.message ?: "Не удалось подключиться к компьютеру",
                        ),
                    )
                }
            },
        )
    }

    fun sendDesktopDiagnostics(bodyJson: String): Boolean {
        if (closed.get() || !accepted || !diagnosticsActive) return false
        val id = challengeId ?: return false
        val key = resumeKey ?: return false
        val subSeq = activeDiagnosticsSeq
        if (subSeq <= 0L) return false
        if (bodyJson.length > 1500) return false

        val sampleSeq = metricsSampleSeq.incrementAndGet()
        val signature = PairingCrypto.signMetrics(
            resumeKey = key,
            challengeId = id,
            subscriptionSeq = subSeq,
            sampleSeq = sampleSeq,
            bodyJson = bodyJson,
        )
        val wire = SignalingCodec.encodeClientMessage(
            ClientMessage.Metrics(
                seq = sampleSeq,
                body = bodyJson,
                signature = signature,
            ),
        )
        return transport.sendText(wire)
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        clearEphemeralCode()
        diagnosticsActive = false
        transport.close(SignalingTransport.NORMAL_CLOSURE, "Client disconnect")
    }

    private fun handleMessage(rawJson: String) {
        val message = SignalingCodec.decodeServerMessage(rawJson).getOrElse {
            failSession("Некорректное сигнальное сообщение")
            return
        }

        when (message) {
            is ServerMessage.Challenge -> handleChallenge(message)
            ServerMessage.Accepted -> handleAccepted()
            is ServerMessage.Offer -> handleOffer(message)
            is ServerMessage.DiagnosticsSubscription -> handleDiagnosticsSubscription(message)
        }
    }

    private fun handleChallenge(challenge: ServerMessage.Challenge) {
        if (challengeId != null) {
            failSession("Повторный challenge от сервера")
            return
        }
        challengeId = challenge.id
        val secret: String
        val nextResumeKey: String
        if (challenge.paired) {
            val savedKey = resumeKey
            if (savedKey.isNullOrEmpty()) {
                // Server is already paired with another session/device; fail closed with auth rejected.
                closed.set(true)
                clearEphemeralCode()
                transport.close(SignalingTransport.AUTH_REJECTED_CLOSURE, "Missing resume key")
                onEvent(
                    SignalingEvent.AuthRejected(
                        "Экран занят другим устройством или требуется новый QR-код на ПК",
                    ),
                )
                return
            }
            secret = savedKey
            nextResumeKey = savedKey
            onEvent(SignalingEvent.Authenticating(true, nextResumeKey))
        } else {
            val code = pairingCode
            if (code.isNullOrEmpty()) {
                closed.set(true)
                resumeKey = null
                transport.close(SignalingTransport.AUTH_REJECTED_CLOSURE, "Pairing code required")
                onEvent(
                    SignalingEvent.AuthRejected(
                        "Сеанс сброшен на компьютере. Отсканируйте новый QR-код или введите код",
                    ),
                )
                return
            }
            secret = code
            nextResumeKey = PairingCrypto.deriveResumeKey(code, challenge.id)
            onEvent(SignalingEvent.Authenticating(false, nextResumeKey))
        }

        pendingResumeKey = nextResumeKey
        val proof = PairingCrypto.joinProof(secret, challenge.id)
        val sent = transport.sendText(SignalingCodec.encodeClientMessage(ClientMessage.Join(proof)))
        if (!sent) {
            failSession("Не удалось отправить подтверждение сопряжения")
        }
    }

    private fun handleAccepted() {
        val id = challengeId ?: run {
            failSession("Получен accepted до challenge")
            return
        }
        val confirmedKey = pendingResumeKey ?: run {
            failSession("Отсутствует ключ восстановления после accepted")
            return
        }
        accepted = true
        resumeKey = confirmedKey
        pendingResumeKey = null
        // Immediately discard the one-time pairing code from memory.
        clearEphemeralCode()
        onEvent(SignalingEvent.Authenticated(challengeId = id, resumeKey = confirmedKey))
    }

    private fun handleOffer(offer: ServerMessage.Offer) {
        val id = challengeId
        val key = resumeKey
        if (!accepted || id == null || key == null) {
            failSession("Offer получен до завершения аутентификации")
            return
        }
        if (!offerSeen.compareAndSet(false, true) ||
            !PairingCrypto.verifyOffer(key, id, offer.sdp, offer.signature) ||
            !SdpSanitizer.isLocalOffer(offer.sdp, endpoint.host)
        ) {
            failSession("Неверная подпись WebRTC offer")
            return
        }
        onEvent(SignalingEvent.OfferReceived)

        scope.launch {
            if (closed.get()) return@launch
            val rawAnswer = runCatching { onOffer(offer.sdp).getOrThrow() }.getOrElse {
                failSession("Ошибка согласования WebRTC")
                return@launch
            }
            if (closed.get()) return@launch
            val sanitized = SdpSanitizer.sanitizeAndValidateAnswer(rawAnswer).getOrElse { err ->
                failSession(err.message ?: "Недопустимый WebRTC answer")
                return@launch
            }
            val signature = PairingCrypto.signAnswer(key, id, sanitized)
            val wire = SignalingCodec.encodeClientMessage(
                ClientMessage.Answer(sdp = sanitized, signature = signature),
            )
            if (closed.get()) return@launch
            if (!transport.sendText(wire)) {
                failSession("Не удалось отправить WebRTC answer")
                return@launch
            }
            onEvent(SignalingEvent.AnswerSent)
        }
    }

    private fun handleDiagnosticsSubscription(sub: ServerMessage.DiagnosticsSubscription) {
        val id = challengeId ?: return
        val key = resumeKey ?: return
        if (!accepted) return
        if (sub.seq <= activeDiagnosticsSeq) return
        if (!PairingCrypto.verifyDiagnosticsSubscription(key, id, sub.seq, sub.active, sub.signature)) {
            return
        }
        activeDiagnosticsSeq = sub.seq
        diagnosticsActive = sub.active
        metricsSampleSeq.set(0L)
        onEvent(SignalingEvent.DiagnosticsSubscriptionChanged(active = sub.active, seq = sub.seq))
    }

    private fun failSession(reason: String) {
        if (!closed.compareAndSet(false, true)) return
        clearEphemeralCode()
        diagnosticsActive = false
        transport.close(1002, "Protocol error")
        onEvent(SignalingEvent.Disconnected(recoverable = true, reason = reason))
    }

    private fun clearEphemeralCode() {
        pairingCode = null
    }
}
