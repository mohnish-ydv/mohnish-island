package com.mohnish.island

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Telephony
import androidx.compose.ui.graphics.Color

/**
 * Optional SMS route (v4.2.27 OTP, v4.2.30 + payments).
 * Inert unless the owner enabled "Read SMS for OTP &
 * payments" AND granted RECEIVE_SMS. OTP is gated by the
 * OTP toggle, payment by the Payment toggle (default off);
 * if an OTP is found it wins and no payment card fires.
 * Privacy: body + sender are parsed in memory only — never
 * logged, stored, or shown except the extracted code /
 * amount+payee on the card. Sender is used only to classify
 * bank vs not; the payment card is labelled "Messages".
 */
class SmsOtpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) {
            return
        }
        val eventElapsedMs = SystemClock.elapsedRealtime()
        safeCallback("smsOtp") {
            Prefs.init(context)
            DiagLog.init(context)
            val permGranted = context.checkSelfPermission(
                android.Manifest.permission.RECEIVE_SMS
            ) == PackageManager.PERMISSION_GRANTED
            // Structure-only diag on EVERY SMS arrival so a
            // silent route is provable from one paste.
            DiagLog.log(
                DiagLog.NOTIF,
                "otpDiag v=4 route=sms_received " +
                    "toggle=${Prefs.smsOtpEnabled} " +
                    "otpOn=${Prefs.otpEnabled} " +
                    "payOn=${Prefs.paymentEnabled} " +
                    "master=${Prefs.masterEnabled} " +
                    "perm=$permGranted"
            )
            if (!Prefs.masterEnabled || !Prefs.smsOtpEnabled ||
                !permGranted ||
                (!Prefs.otpEnabled && !Prefs.paymentEnabled)
            ) {
                return@safeCallback
            }
            val messages = try {
                Telephony.Sms.Intents.getMessagesFromIntent(intent)
            } catch (e: Exception) { null } ?: return@safeCallback
            // Multi-part SMS: join bodies in order, in memory only.
            val body = messages.joinToString("") {
                it.messageBody ?: ""
            }
            if (body.isBlank()) return@safeCallback
            // Sender address: in memory only, classification
            // only, never logged/stored/shown.
            val sender = messages.firstOrNull()
                ?.originatingAddress ?: ""

            // v4.2.43 OTP v2: sender header classifies trust
            // (DLT -T/-S/-G = T0, -P promo never OTP, personal
            // number = strict T3). Sender stays in memory only.
            val otpOutcome = if (Prefs.otpEnabled) {
                OtpLogicV2.parseV2(
                    OtpLogicV2.Source(
                        pkg = "sms", sender = sender,
                        isSms = true
                    ),
                    "", body
                )
            } else null
            val otp = otpOutcome?.result
            if (otp != null) {
                // OTP wins: no payment parse for this SMS.
                val route = if (
                    GlimpseHub.shouldSwallowDuplicate(otp.code)
                ) "sms_deduped_showing" else "sms"
                DiagLog.log(
                    DiagLog.NOTIF,
                    (otpOutcome?.diag?.line(route)
                        ?: "otpDiag v=4 route=$route") +
                        " fresh=true detected=true"
                )
                if (route == "sms_deduped_showing") {
                    return@safeCallback
                }
                val expandedMode = Prefs.otpMode != "Compact"
                val card = CardData(
                    type = CardType.OTP, id = "sms_otp",
                    title = "Messages",
                    appName = "Messages",
                    accent = Color(0xFFFFB040),
                    extra = mapOf(
                        "arrivedElapsedMs" to
                            SystemClock.elapsedRealtime().toString(),
                        "undo" to "false",
                        "source" to "sms"
                    ),
                    isOngoing = false
                )
                // Publish FIRST; service/overlay start guarded
                // separately so a background-start throw can
                // never drop the arrival.
                IslandState.upsertCard(card)
                try { IslandService.start(context) } catch (e: Exception) {
                    DiagLog.log(DiagLog.NOTIF,
                        "otpDiag v=4 route=sms serviceStart=failed")
                }
                try {
                    OverlayController.attach(context)
                } catch (e: Exception) {
                    DiagLog.log(DiagLog.NOTIF,
                        "otpDiag v=4 route=sms attach=failed")
                }
                GlimpseHub.onOtpPublished(
                    context, card, otp.code, expandedMode
                )
                IslandState.bringToTopId(card.id)
                val callCurrent = IslandState.state.value.cards.any {
                    it.extra["call"] == "true" && it.id != card.id
                }
                if (expandedMode && !callCurrent) {
                    IslandState.setExpanded(true)
                }
                OverlayController.refreshVisibility()
                return@safeCallback
            }
            DiagLog.log(
                DiagLog.NOTIF,
                (otpOutcome?.diag?.line("none")
                    ?: "otpDiag v=4 route=none") +
                    " fresh=true detected=false"
            )

            // Payment fallback (v4.2.30): gated by the Payment
            // toggle only, not the OTP toggle.
            if (!Prefs.paymentEnabled) return@safeCallback
            val payment = PaymentLogic.parseSms(sender, body)
            if (payment == null) {
                // Candidate = bank sender or debit pattern;
                // non-candidates stay silent (no log flood).
                val candidate = PaymentLogic.isBankSender(sender) ||
                    PaymentLogic.patternClass(body) != "none"
                if (candidate) {
                    PaymentPublisher.logDiag(
                        "sms", "sms", null, "rejected",
                        eventElapsedMs,
                        pattern = PaymentLogic.patternClass(body),
                        hasAmount =
                            PaymentLogic.hasAmountToken(body)
                    )
                }
                return@safeCallback
            }
            PaymentPublisher.publish(
                context = context,
                pkg = "sms",
                result = payment,
                route = "sms",
                eventElapsedMs = eventElapsedMs,
                cardId = "sms_payment",
                ensureOverlay = true
            )
        }
    }
}
