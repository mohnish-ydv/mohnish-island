package com.mohnish.island

import kotlin.math.abs
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// v4.2.26 packed update: pure decision logic for OTP glimpse, payment
// success, Android 16 Live Updates and animation presets. Everything here
// is side-effect free and unit-tested; Android wiring lives in the listener
// and GlimpseCards. OTP codes / amounts are never logged or persisted by
// callers — parsers return them for in-memory display only.
// ---------------------------------------------------------------------------

object OtpLogic {
    data class Result(val code: String)

    // Only for senderLabel (a bare keyword is never a sender).
    // Detection keywords live in OtpLogicV2.
    private val keywords = listOf(
        "otp", "one-time password", "one time password",
        "verification code", "security code", "passcode",
        "code is", "your code", "use code", "enter code"
    )
    private val bareRe = Regex("""(?<!\d)(\d{4,8})(?!\d)""")

    /**
     * v4.2.43: delegates to [OtpLogicV2] with an unknown (T2)
     * source. Callers that know the package/category/style/
     * actions/sender must use parseV2 directly so trust tiers
     * apply; this shim keeps the old signature for tests and
     * any context-free call site, with v2's stricter anchors.
     */
    fun parse(title: String, text: String, bigText: String = ""): Result? =
        OtpLogicV2.parseV2(OtpLogicV2.Source(), title, text, bigText)
            .result

    /** Longest digit-run length only (structure-only diag). */
    fun digitCount(vararg fields: String): Int =
        fields.maxOfOrNull { field ->
            Regex("""\d+""").findAll(field)
                .maxOfOrNull { it.value.length } ?: 0
        } ?: 0

    /** Display groups: 4→2+2, 5→2+3, 6→3+3, 7→3+4, 8→4+4. */
    fun groups(code: String): List<String> = when (code.length) {
        4 -> listOf(code.take(2), code.drop(2))
        5 -> listOf(code.take(2), code.drop(2))
        6 -> listOf(code.take(3), code.drop(3))
        7 -> listOf(code.take(3), code.drop(3))
        8 -> listOf(code.take(4), code.drop(4))
        else -> listOf(code)
    }

    fun grouped(code: String): String = groups(code).joinToString(" ")

    /** v4.2.29 font-fit: full code always visible, 4-8 digits.
     *  Card digit block sits beside the 96dp Copy button in a
     *  ~340dp card; 8 digits at 32sp overflowed. */
    fun cardDigitFontSp(codeLength: Int): Float = when {
        codeLength <= 6 -> 32f
        codeLength == 7 -> 28f
        else -> 25f
    }

    fun cardDigitSpacingSp(codeLength: Int): Float = when {
        codeLength <= 6 -> 2.4f
        codeLength == 7 -> 1.6f
        else -> 1.2f
    }

    /** Collapsed pill digit slot is 64dp wide. */
    fun pillDigitFontSp(codeLength: Int): Float = when {
        codeLength <= 5 -> 13f
        codeLength == 6 -> 12f
        codeLength == 7 -> 11f
        else -> 10.5f
    }

    /** Estimated rendered width (dp) of the grouped card digits:
     *  tabular digit ~0.62em + letter spacing + 14dp group gap.
     *  Must stay under the ~200dp available beside Copy. */
    fun estimatedCardDigitsWidthDp(codeLength: Int): Float {
        val font = cardDigitFontSp(codeLength)
        val perDigit = font * 0.62f + cardDigitSpacingSp(codeLength)
        val gap = if (codeLength >= 4) 14f else 0f
        return perDigit * codeLength + gap
    }

    /** Clipboard content: bare digits only, so paste into OTP
     *  fields works. NOT marked sensitive (v4.2.29): the
     *  IS_SENSITIVE flag masked the clip as dots and keyboards
     *  suppressed the paste suggestion, making Copy useless.
     *  Trade-off accepted by owner; 60s auto-clear remains. */
    const val CLIP_IS_SENSITIVE = false

    fun clipText(code: String): String = code.filter { it.isDigit() }

    /** Sender line: notification title unless it carries the code or
     *  is a bare keyword; never the message body. */
    fun senderLabel(title: String, appName: String): String {
        val t = title.trim()
        val lower = t.lowercase()
        val usable = t.isNotEmpty() && t.length <= 40 &&
            keywords.none { lower == it } &&
            !bareRe.containsMatchIn(t) &&
            !lower.contains("otp")
        return if (usable) t else appName
    }
}


/**
 * Redacted-fallback hold (v4.2.41): never render "OTP received"
 * then replace with the real code. Hold the fallback invisibly
 * while SMS / Shizuku / repost routes race; real code publishes
 * first (direct expanded, no flicker). Fallback only on expiry.
 */
object OtpHoldLogic {
    const val HOLD_WITH_ROUTE_MS = 2000L
    const val HOLD_REPOST_ONLY_MS = 1500L

    fun holdMs(smsRouteOn: Boolean, shizukuReady: Boolean): Long =
        if (smsRouteOn || shizukuReady) HOLD_WITH_ROUTE_MS
        else HOLD_REPOST_ONLY_MS

    enum class Decision { HOLD, PUBLISH_FALLBACK, REAL_FIRST }

    fun decision(
        realArrived: Boolean, elapsedMs: Long, holdMs: Long
    ): Decision = when {
        realArrived -> Decision.REAL_FIRST
        elapsedMs >= holdMs -> Decision.PUBLISH_FALLBACK
        else -> Decision.HOLD
    }
}

/**
 * v4.2.27 Android 15+ sensitive-notification redaction. An
 * untrusted NotificationListener receives the literal placeholder
 * instead of the body for OTP notifications (ASI). The island
 * must never render that placeholder; it becomes a clean OTP
 * fallback card instead.
 */
object RedactionLogic {
    private val patterns = listOf(
        Regex("""sensitive\s+notification\s+content\s+hidden""", RegexOption.IGNORE_CASE),
        Regex("""sensitive\s+content\s+hidden""", RegexOption.IGNORE_CASE),
        Regex("""notification\s+content\s+hidden""", RegexOption.IGNORE_CASE),
        Regex("""sensitive\s+notification\s+hidden""", RegexOption.IGNORE_CASE),
        Regex("""sensitive\b[^.]{0,40}\bhidden\b""", RegexOption.IGNORE_CASE)
    )

    fun isRedacted(vararg fields: String): Boolean =
        fields.any { field ->
            val lower = field.lowercase()
            patterns.any { it.containsMatchIn(lower) }
        }

    /** Remove placeholder text; collapse leftover spacing. */
    fun sanitize(text: String): String {
        var out = text
        for (pattern in patterns) {
            out = pattern.replace(out, " ")
        }
        return out.replace(Regex("""\s{2,}"""), " ")
            .trim(' ', '·', '-', ':', '\n')
    }
}

/**
 * v4.2.27 pure parser for `dumpsys notification --noredact`
 * output (shell uid via Shizuku). Extracts ONLY records for the
 * requested package; callers discard the dump immediately and
 * never log/store it or any code. Liberal about format:
 * records are split on the NotificationRecord marker and the
 * android.title/text/bigText extras are pulled from each block.
 */
object DumpsysOtpLogic {
    data class Record(
        val title: String, val text: String, val bigText: String,
        val stampMs: Long
    )

    fun recordsFor(dump: String, pkg: String): List<Record> {
        if (dump.isBlank() || pkg.isBlank()) return emptyList()
        val chunks = dump.split("NotificationRecord")
        val out = mutableListOf<Record>()
        for (chunk in chunks.drop(1)) {
            if (!isForPackage(chunk, pkg)) continue
            val title = extraValue(chunk, "android.title")
            // v4.2.28: MessagingStyle bodies live in
            // android.messages / android.textLines, not
            // android.text — scan every text-bearing extra.
            val text = listOf(
                extraValue(chunk, "android.text"),
                extraValue(chunk, "android.messages"),
                extraValue(chunk, "android.textLines"),
                extraValue(chunk, "android.subText"),
                extraValue(chunk, "android.infoText")
            ).firstOrNull { it.isNotBlank() } ?: ""
            val bigText = extraValue(chunk, "android.bigText")
            if (title.isBlank() && text.isBlank() &&
                bigText.isBlank()
            ) continue
            if (RedactionLogic.isRedacted(title, text, bigText)) {
                continue
            }
            out += Record(title, text, bigText, stampOf(chunk))
        }
        // Most recent first when stamps exist; stable otherwise.
        return out.sortedByDescending { it.stampMs }
    }

    /**
     * First OTP found in the matching package's records.
     * v4.2.43: when [anchorPostTimeMs] is given (the redacted
     * notification's own postTime), only records stamped in
     * -15s..+10s of it may upgrade the fallback — a stale code
     * from an older notification of the same app must never be
     * shown as the fresh one. Unstamped records cannot prove
     * freshness and are skipped in that mode. Parsing is
     * source-aware (package + title-as-sender for SMS apps).
     * This route stays opportunistic: it runs only if Shizuku
     * happens to be ready; nothing requires it (one-time rule).
     */
    fun findOtp(
        dump: String, pkg: String,
        anchorPostTimeMs: Long? = null
    ): OtpLogic.Result? {
        for (record in recordsFor(dump, pkg)) {
            if (anchorPostTimeMs != null) {
                val delta = record.stampMs - anchorPostTimeMs
                if (record.stampMs <= 0L ||
                    delta !in -15_000L..10_000L
                ) continue
            }
            val source = OtpLogicV2.Source(
                pkg = pkg,
                sender = if (
                    OtpLogicV2.pkgClassOf(pkg) ==
                    OtpLogicV2.PkgClass.SMS
                ) record.title else ""
            )
            OtpLogicV2.parseV2(
                source, record.title, record.text, record.bigText
            ).result?.let { return it }
        }
        return null
    }

    private fun isForPackage(chunk: String, pkg: String): Boolean {
        val head = chunk.take(600)
        val marker = Regex(
            """(?:pkg|package)\s*[=:]\s*""" + Regex.escape(pkg) +
                """(?![A-Za-z0-9_.])"""
        )
        return marker.containsMatchIn(head)
    }

    private fun stampOf(chunk: String): Long {
        val stamps = Regex(
            """(?:postTime|when|mPostTime|creationTime)\s*[=:]\s*(\d{10,})"""
        ).findAll(chunk).mapNotNull {
            it.groupValues[1].toLongOrNull()
        }.toList()
        return stamps.maxOrNull() ?: 0L
    }

    private fun extraValue(chunk: String, key: String): String {
        val start = chunk.indexOf(key)
        if (start < 0) return ""
        var rest = chunk.substring(start + key.length)
        rest = rest.trimStart()
        if (!rest.startsWith("=") && !rest.startsWith(":")) return ""
        rest = rest.drop(1).trimStart()
        // Typed form: String (value) / CharSequence (value)
        val typed = Regex(
            """^(?:String|CharSequence|SpannableString)\s*\("""
        ).find(rest)
        if (typed != null) {
            rest = rest.substring(typed.range.last + 1)
            // Value runs to the closing paren that ends the line,
            // or to the next extra key.
            val nextKey = Regex(
                """\n\s*android\.[A-Za-z]+="""
            ).find(rest)
            var value = if (nextKey != null) {
                rest.substring(0, nextKey.range.first)
            } else {
                rest.lineSequence().firstOrNull() ?: ""
            }
            value = value.trim()
            if (value.endsWith(")")) value = value.dropLast(1)
            return value.trim().trim('"')
        }
        // Bare form: value to end of line, cut at ", android." tail.
        var value = rest.lineSequence().firstOrNull() ?: ""
        val tail = value.indexOf(", android.")
        if (tail >= 0) value = value.substring(0, tail)
        return value.trim().trimEnd(',', '}', ')').trim().trim('"')
    }
}

/**
 * v4.2.27 OTP dedupe (pure): the same code arriving via SMS and
 * via notification (or a repost) inside the window is one card.
 * Only a hash + timestamp are kept, in memory.
 */
object OtpDedupeLogic {
    const val WINDOW_MS = 120_000L
    // v4.2.28: a redacted twin (Truecaller etc.) arriving after
    // the real card was copied/dismissed is still the SAME OTP
    // arrival — suppress it for this long after a real code was
    // handled, even though no card is showing any more.
    const val REDACTED_SUPPRESS_MS = 180_000L

    /** Primary SMS apps: their redacted fallback is the arrival
     *  itself, never a twin. */
    val SMS_PKGS = setOf(
        "com.android.mms", "com.google.android.apps.messaging",
        "com.samsung.android.messaging", "com.oneplus.mms",
        "com.oplus.mms", "com.coloros.mms"
    )

    /**
     * v4.2.28 dedupe decision (pure). Same code inside the
     * window is a duplicate ONLY while a real OTP card is
     * actually showing. If a fallback is showing, the real code
     * must UPGRADE it; if the card was copied/dismissed, a new
     * arrival of the same code must RE-SHOW. The old logic
     * swallowed both (owner diag 15:14:43 sms_deduped, fallback
     * stayed forever).
     */
    fun shouldSwallowDuplicate(
        duplicate: Boolean, realCardShowing: Boolean
    ): Boolean = duplicate && realCardShowing

    /**
     * v4.2.28 cross-app redacted suppression (pure): suppress a
     * redacted fallback when a real OTP was handled recently
     * (card may already be gone) — unless it is the primary SMS
     * app and the SMS route is off, in which case the fallback
     * is the only signal the user gets.
     */
    fun shouldSuppressRedacted(
        pkg: String, smsRouteOn: Boolean,
        lastRealAtMs: Long, nowMs: Long
    ): Boolean {
        if (lastRealAtMs <= 0L) return false
        if (nowMs - lastRealAtMs !in 0..REDACTED_SUPPRESS_MS) {
            return false
        }
        return pkg !in SMS_PKGS || smsRouteOn
    }

    fun hashOf(code: String): Int = code.hashCode()

    fun isDuplicate(
        lastHash: Int?, lastAtMs: Long, code: String, nowMs: Long
    ): Boolean {
        if (lastHash == null || code.isEmpty()) return false
        if (nowMs - lastAtMs !in 0..WINDOW_MS) return false
        return lastHash == hashOf(code)
    }
}

/**
 * v4.2.27 Shizuku bind-death limiter (pure). The old circuit
 * breaker counted only consecutive FAILED calls; a bind that
 * died then succeeded on retry reset the count, so repeated
 * bind-deaths (owner diag 14:50:47-53 during recording) never
 * opened it and every shell call paid a dead bind + retry.
 * Deaths inside the window now open a fail-fast cooldown even
 * when retries succeed.
 */
class BindDeathLimiter(
    private val windowMs: Long = 30_000L,
    private val threshold: Int = 3,
    private val cooldownMs: Long = 30_000L
) {
    private val deaths = ArrayDeque<Long>()
    private var openUntilMs = 0L
    var totalDeaths = 0
        private set

    /** Record a bind death; true when this death opens cooldown. */
    @Synchronized
    fun recordDeath(nowMs: Long): Boolean {
        totalDeaths++
        while (deaths.isNotEmpty() &&
            nowMs - deaths.first() > windowMs
        ) deaths.removeFirst()
        deaths.addLast(nowMs)
        if (deaths.size >= threshold && nowMs >= openUntilMs) {
            openUntilMs = nowMs + cooldownMs
            deaths.clear()
            return true
        }
        return false
    }

    @Synchronized
    fun isOpen(nowMs: Long): Boolean = nowMs < openUntilMs

    @Synchronized
    fun remainingMs(nowMs: Long): Long =
        (openUntilMs - nowMs).coerceAtLeast(0L)
}

object PaymentLogic {
    data class Result(
        val amountText: String,      // "₹499" or "" when unknown
        val amountValue: Double?,
        val payee: String,           // "" when unsure — omit, never guess
        // Structure-only pattern class for payDiag (never a value):
        // success_phrase / debited / paid / sent / transferred / hindi.
        val pattern: String = "paid"
    )

    val UPI_PKGS = setOf(
        "com.phonepe.app",
        "com.google.android.apps.nbu.paisa.user", // Google Pay
        "net.one97.paytm",
        "in.org.npci.upiapp",                     // BHIM
        "com.whatsapp",                           // WhatsApp Pay
        "com.amazon.mShop.android.shopping"       // Amazon Pay
    )

    val SMS_PKGS = setOf(
        "com.google.android.apps.messaging", "com.android.mms",
        "com.samsung.android.messaging", "com.coloros.mms",
        "com.oplus.mms", "com.miui.mms",
        "com.oneplus.mms", "com.truecaller"
    )

    // Chat apps whose MessagingStyle posts are people talking,
    // never a payment receipt (masquerade guard, v4.2.30).
    private val CHAT_PKGS = setOf(
        "com.whatsapp", "com.amazon.mShop.android.shopping",
        "org.telegram.messenger", "com.instagram.android",
        "com.facebook.orca", "com.snapchat.android",
        "com.discord", "org.thoughtcrime.securesms"
    )

    /** Candidate for payDiag: UPI/bank-SMS pkg, or a strong
     *  debit pattern from any pkg. Structure only. */
    fun isCandidatePkg(pkg: String): Boolean =
        pkg in UPI_PKGS || pkg in SMS_PKGS ||
            pkg.contains("bank", ignoreCase = true)

    // Hard veto (v4.2.30): these never celebrate, even beside a
    // success word ("payment successful" + "will be debited"
    // is a future debit, not a payment).
    private val hardVeto = listOf(
        "failed", "declined", "unsuccessful", "not successful",
        "payment failure", "transaction failure", "reversed",
        "will be debited", "to be debited", "otp",
        "enter pin", "upi pin", "enter your pin"
    )

    // Soft veto: balance/received/cashback/recharge/offer/
    // request etc. only veto when there is NO debit/paid-success
    // signal beside them. Real bank SMS routinely appends
    // "Avbl Bal Rs…" / cashback lines to a genuine debit —
    // the old blanket veto killed those (owner audit).
    private val softVeto = listOf(
        "balance", "avbl", "received", "credited", "cashback",
        "recharge", "offer", "request", "collect", "refund",
        "bill due", "due on", "top up", "top-up",
        "added to wallet", "money request", "payment request",
        "pending", "processing"
    )

    // Ordered longest-first; class is structure-only for diag.
    private val verbs: List<Pair<String, String>> = listOf(
        "payment successful" to "success_phrase",
        "successfully paid" to "success_phrase",
        "paid successfully" to "success_phrase",
        "transaction successful" to "success_phrase",
        "txn successful" to "success_phrase",
        "payment success" to "success_phrase",
        "payment done" to "success_phrase",
        "payment completed" to "success_phrase",
        "you paid" to "success_phrase",
        "भुगतान सफल" to "hindi",
        "सफलतापूर्वक भुगतान" to "hindi",
        "पैसे भेजे" to "hindi",
        "debited" to "debited",
        "debit of" to "debited",
        "transferred" to "transferred",
        "paid" to "paid",
        "sent" to "sent"
    )

    private val amountRe = Regex(
        """(?:₹|rs\.?|inr)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""",
        RegexOption.IGNORE_CASE
    )

    /** Pattern class of a haystack (structure only, for payDiag
     *  on rejected candidates). "none" = no payment verb. */
    fun patternClass(hay: String): String {
        val lower = hay.lowercase()
        return verbs.firstOrNull { lower.contains(it.first) }
            ?.second ?: "none"
    }

    fun hasAmountToken(hay: String): Boolean =
        amountRe.containsMatchIn(hay)

    /**
     * v4.2.30 two-tier parse:
     *  Tier 1 — allowlisted UPI app, or bank-sender SMS.
     *  Tier 2 — ANY pkg with a strong pattern (verb + currency
     *           amount + upi/debited token), so a bank app /
     *           wallet we never listed still celebrates.
     * Chat masquerade (MessagingStyle from a chat app) is
     * rejected in both tiers. [extraFields] carries subText /
     * messageTexts / textLines the old parse never saw.
     * Amount/payee are returned for in-memory display only.
     */
    fun parse(
        pkg: String, title: String, text: String,
        bigText: String = "", isMessageStyle: Boolean = false,
        extraFields: List<String> = emptyList()
    ): Result? {
        val hay = (listOf(title, text, bigText) + extraFields)
            .map { it.trim() }.filter { it.isNotEmpty() }
            .distinct().joinToString(" · ")
        if (hay.isBlank()) return null
        val lower = hay.lowercase()
        if (hardVeto.any { lower.contains(it) }) return null
        val verbHit = verbs.firstOrNull { lower.contains(it.first) }
            ?: return null
        val (verb, pattern) = verbHit
        // Debit/paid-success signal rescues soft-veto words.
        val strongSignal = pattern == "success_phrase" ||
            pattern == "debited" || pattern == "hindi" ||
            lower.contains("paid")
        if (!strongSignal && softVeto.any { lower.contains(it) }) {
            return null
        }
        // Pending/processing beside a bare "paid" is not done;
        // only a real success phrase overrides them.
        if ((lower.contains("pending") ||
                lower.contains("processing")) &&
            pattern != "success_phrase"
        ) return null

        val isUpiApp = pkg in UPI_PKGS
        val isBankSms = pkg in SMS_PKGS && isBankSender(title) &&
            (lower.contains("debited") || lower.contains("paid") ||
                pattern == "success_phrase")
        if (isMessageStyle && pkg in CHAT_PKGS) return null
        if (isMessageStyle && !isUpiApp && !isBankSms) return null

        val (amountValue, sawInsane) = extractAmount(hay)
        // Bare amount near the verb ("Paid 499 to…", "499 paid").
        val bare = if (amountValue == null && !sawInsane &&
            !amountRe.containsMatchIn(hay)
        ) {
            bareAmountNearVerb(hay, lower, verb)
        } else null
        val amount = amountValue ?: bare
        if (amount == null && sawInsane) return null

        if (!isUpiApp && !isBankSms) {
            // Tier 2 strong pattern only.
            val strong = amount != null &&
                amountRe.containsMatchIn(hay) &&
                (lower.contains("upi") ||
                    lower.contains("debited"))
            if (!strong) return null
        }

        val payee = extractPayee(hay)
        // Both-signals rule: verb + amount, or verb + named payee.
        // Bare "sent" needs amount AND payee (sent a photo, sent ₹…).
        val ok = when {
            verb == "sent" -> amount != null && payee.isNotEmpty()
            amount != null -> true
            payee.isNotEmpty() && verb != "debited" -> true
            else -> false
        }
        if (!ok) return null
        return Result(
            amountText = amount?.let { "₹" + formatIndian(it) } ?: "",
            amountValue = amount,
            payee = payee,
            pattern = pattern
        )
    }

    /** SMS route (v4.2.30): sender is used in memory only to
     *  classify bank vs not — never logged, stored or shown. */
    fun parseSms(sender: String, body: String): Result? {
        // Non-bank sender: only a strong debit body with UPI /
        // account context (a person texting "paid Rs 499" or a
        // spoofed plain-text claim never celebrates).
        if (!isBankSender(sender)) {
            val lower = body.lowercase()
            val strong = lower.contains("debited") &&
                (lower.contains("upi") || lower.contains("a/c") ||
                    lower.contains("acct"))
            if (!strong) return null
        }
        return parse(
            pkg = "com.google.android.apps.messaging",
            title = sender, text = body
        )
    }

    /**
     * First sane ₹/Rs amount not tied to a/c/card/ref/balance/
     * cashback context. Second value = an amount token existed
     * but was insane (₹0, ref-sized) — vetoes payee-only.
     */
    fun extractAmount(hay: String): Pair<Double?, Boolean> {
        var sawInsane = false
        for (m in amountRe.findAll(hay)) {
            val before = hay.substring(
                maxOf(0, m.range.first - 32), m.range.first
            ).lowercase()
            val after = hay.substring(
                m.range.last + 1,
                minOf(hay.length, m.range.last + 25)
            ).lowercase()
            if (listOf(
                    "a/c", "acct", "account", "card ending",
                    "ending", "ref", "utr", "balance", "avbl",
                    "available", "cashback", "limit"
                ).any { before.contains(it) }
            ) continue
            // "₹50 cashback earned · ₹499 paid" — skip the
            // cashback/balance amount, keep scanning.
            if (listOf("cashback", "balance", "received",
                    "credited", "offer")
                    .any { after.contains(it) } &&
                !after.contains("paid") &&
                !after.contains("debited")
            ) continue
            val raw = m.groupValues[1].replace(",", "")
            if (raw.count { it.isDigit() } >= 9) {
                sawInsane = true; continue
            }
            val v = raw.toDoubleOrNull() ?: continue
            if (v <= 0.0 || v > 1_000_000.0) {
                sawInsane = true; continue
            }
            return v to sawInsane
        }
        return null to sawInsane
    }

    private val bareNumRe = Regex(
        """(?<![0-9₹.,])(\d{1,3}(?:,\d{2,3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)(?![0-9])"""
    )

    /** Bare amount hugging the verb: "Paid 499", "499 paid to",
     *  "You paid 1,250". Dates/refs/account fragments rejected
     *  by context; sane range only. */
    fun bareAmountNearVerb(
        hay: String, lower: String, verb: String
    ): Double? {
        var idx = lower.indexOf(verb)
        while (idx >= 0) {
            val winStart = maxOf(0, idx - 28)
            val winEnd = minOf(hay.length, idx + verb.length + 28)
            val window = hay.substring(winStart, winEnd)
            for (m in bareNumRe.findAll(window)) {
                val raw = m.groupValues[1].replace(",", "")
                if (raw.count { it.isDigit() } >= 9) continue
                val v = raw.toDoubleOrNull() ?: continue
                if (v < 1.0 || v > 1_000_000.0) continue
                // Year-like bare number is a date, not an amount.
                if (v in 1900.0..2100.0 && !raw.contains(".")) {
                    val around = window.lowercase()
                    if (!around.contains("to ")) continue
                }
                val before = window.substring(
                    maxOf(0, m.range.first - 20), m.range.first
                ).lowercase()
                if (listOf("a/c", "acct", "account", "ref", "utr",
                        "ending", "card", "otp", "txn")
                        .any { before.contains(it) }
                ) continue
                return v
            }
            idx = lower.indexOf(verb, idx + verb.length)
        }
        return null
    }

    /**
     * TRAI sender-ids: VM-HDFCBK, AD-SBIBNK-S, BP-ICICIB-T,
     * JM-AXISBK, bare HDFCBK/SBIBNK, or a bank name. The old
     * regex missed the -S/-T/-P suffix forms entirely.
     */
    fun isBankSender(title: String): Boolean {
        val t = title.trim()
        if (t.isEmpty()) return false
        if (Regex(
                """^[A-Za-z]{2}-[A-Za-z0-9]{3,}(-[A-Za-z])?$"""
            ).matches(t)
        ) return true
        val lower = t.lowercase()
        if (lower.contains("bank")) return true
        // Short sender token carrying a bank code (HDFCBK,
        // SBIBNK, ICICIB, AXISBK…): substring, not word-boundary.
        if (t.length <= 12 && !t.contains(' ') &&
            listOf("hdfc", "sbi", "icici", "axis", "kotak",
                "pnb", "bob", "upi", "paytm", "phonepe")
                .any { lower.contains(it) }
        ) return true
        return Regex(
            """\b(hdfc|sbi|icici|axis|kotak|pnb|bob|upi)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(t)
    }

    private val payeeRes = listOf(
        // paid to X / sent to X / payment to X / transferred to X
        Regex(
            """(?:paid to|sent to|payment to|transferred to|""" +
                """debited[^.]{0,40}?\bto)\s+""" +
                """([A-Za-z][A-Za-z0-9 .&'\-]{1,38})""",
            RegexOption.IGNORE_CASE
        ),
        // ₹499 to X / 499 to X (amount-first, no verb-to)
        Regex(
            """(?:₹|rs\.?|inr)?\s*[0-9][0-9,]*(?:\.\d{1,2})?\s+to\s+""" +
                """([A-Za-z][A-Za-z0-9 .&'\-]{1,38})""",
            RegexOption.IGNORE_CASE
        ),
        // Paid X ₹499 / You paid X / Sent X 499 (payee, no "to")
        Regex(
            """(?:you paid|paid|sent|transferred)\s+""" +
                """([A-Za-z][A-Za-z0-9 .&'\-]{1,38}?)\s+""" +
                """(?:₹|rs\.?|inr|[0-9])""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """(?:you paid|paid to|paid)\s+""" +
                """([A-Za-z][A-Za-z0-9 .&'\-]{1,38})$""",
            RegexOption.IGNORE_CASE
        )
    )

    private val payeeStop = setOf(
        "you", "me", "upi", "bank", "your", "account", "wallet",
        "recharge", "bill", "successful", "successfully", "the",
        "a", "an", "from", "via", "using", "for", "rs", "inr"
    )

    fun extractPayee(hay: String): String {
        for (re in payeeRes) {
            val m = re.find(hay) ?: continue
            // "paid to chai@okhdfc": captured prefix of a VPA
            // is still a UPI id — never show it.
            val groupEnd = m.groups[1]?.range?.last ?: -1
            if (groupEnd >= 0 &&
                hay.getOrNull(groupEnd + 1) == '@'
            ) continue
            var name = m.groupValues[1].trim()
            // Sentence/separator tail: "Chai Point. Avbl Bal…"
            name = name.substringBefore(". ")
                .substringBefore(" ·").trim()
            // Cut at connective tails: "X via UPI", "X using GPay".
            val cut = Regex(
                """\s+(via|using|on|through|from|ref|upi|""" +
                    """successfully|for|at|using)\b.*$""",
                RegexOption.IGNORE_CASE
            )
            name = cut.replace(name, "")
                .trim().trim('.', ',', '·', '-')
            // A VPA/UPI id is never shown as a payee.
            if (name.contains('@')) continue
            if (name.length < 2 || name.none { it.isLetter() }) {
                continue
            }
            val first = name.lowercase()
                .split(Regex("""\s+""")).firstOrNull() ?: ""
            if (first in payeeStop) continue
            if (name.lowercase() in payeeStop) continue
            return name.take(30).trim()
        }
        return ""
    }

    /** Indian grouping: 100000 → 1,00,000; paise only if non-zero. */
    fun formatIndian(value: Double): String {
        val paise = ((value - value.toLong()) * 100).roundToInt()
        val whole = value.toLong() + if (paise == 100) 1 else 0
        val digits = whole.toString()
        val grouped = if (digits.length <= 3) digits else {
            val tail = digits.takeLast(3)
            var head = digits.dropLast(3)
            val parts = mutableListOf<String>()
            while (head.length > 2) {
                parts.add(0, head.takeLast(2))
                head = head.dropLast(2)
            }
            if (head.isNotEmpty()) parts.add(0, head)
            (parts + tail).joinToString(",")
        }
        val p = if (paise == 100) 0 else paise
        return if (p == 0) grouped
        else grouped + "." + p.toString().padStart(2, '0')
    }

    /** Count-up only for small round-ish amounts (design §2c). */
    fun shouldCountUp(value: Double?): Boolean =
        value != null && value in 1.0..2000.0 &&
            abs(value - value.roundToInt()) < 0.005

    /** Shared cross-route dedupe key (in memory only; the key
     *  itself is never logged — diag carries structure only). */
    fun dedupeKey(result: Result): String =
        (result.amountText) + "|" +
            result.payee.lowercase().trim()
}

/**
 * v4.2.30 payment default-OFF migration (pure). New installs
 * off. Existing users: a stored value could only have been
 * written by the Settings toggle (the old default never
 * wrote the pref), so stored = explicit choice and is kept;
 * no stored value = was only ever the old default-on, and
 * migrates to off.
 */
object PaymentPrefLogic {
    fun migratedValue(
        hasStored: Boolean, stored: Boolean,
        explicitSet: Boolean
    ): Boolean = when {
        explicitSet -> stored
        hasStored -> stored // legacy explicit toggle
        else -> false
    }
}

/**
 * v4.2.30 a11y success-screen logic (pure, unit-tested).
 * The accessibility service supplies visible node texts from
 * a foreground UPI app only; everything here is in-memory
 * classification. Amount/payee leave only as a card.
 *
 * Speed contract (owner order, <300ms): [hasSuccessPhrase]
 * is the cheap first pass over event texts / a shallow node
 * sweep; the full [evaluate] runs only when it hits.
 * Patterns are precompiled constants, no polling anywhere.
 */
object PaymentScreenLogic {
    enum class Decision {
        FIRE, ABSENT, EXCLUDED_HISTORY, EXCLUDED_FAILED,
        EXCLUDED_PENDING, EXCLUDED_PIN, NO_AMOUNT_PAYEE,
        WEAK_WHATSAPP
    }

    data class Eval(
        val decision: Decision,
        val result: PaymentLogic.Result? = null
    )

    // Strong success phrases only — a bare "paid" in a list
    // row must never fire the instant route.
    private val successPhrases = listOf(
        "payment successful", "successfully paid",
        "paid successfully", "you paid", "payment done",
        "payment completed", "transaction successful",
        "txn successful", "payment success",
        "भुगतान सफल", "सफलतापूर्वक भुगतान", "पैसे भेजे गए"
    )

    private val failedPhrases = listOf(
        "payment failed", "transaction failed", "failed",
        "declined", "unsuccessful", "not successful",
        "payment unsuccessful"
    )
    private val pendingPhrases = listOf(
        "payment pending", "transaction pending", "pending",
        "processing", "in progress"
    )
    private val pinPhrases = listOf(
        "enter upi pin", "enter pin", "upi pin",
        "enter your pin", "mpin"
    )
    private val historyPhrases = listOf(
        "transaction history", "all transactions",
        "payment history", "recent transactions"
    )

    private val dateRe = Regex(
        """\b\d{1,2}\s+(jan|feb|mar|apr|may|jun|jul|aug|sep|""" +
            """oct|nov|dec)\b|\b\d{1,2}/\d{1,2}/\d{2,4}\b""",
        RegexOption.IGNORE_CASE
    )
    private val standaloneAmountRe = Regex(
        """^(?:₹|rs\.?|inr)?\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)$""",
        RegexOption.IGNORE_CASE
    )

    /** Cheap first pass: any text carries a success phrase. */
    fun hasSuccessPhrase(texts: List<String>): Boolean {
        for (t in texts) {
            if (t.isEmpty()) continue
            val lower = t.lowercase()
            for (p in successPhrases) {
                if (lower.contains(p)) return true
            }
        }
        return false
    }

    fun evaluate(pkg: String, texts: List<String>): Eval {
        val clean = texts.map { it.trim() }
            .filter { it.isNotEmpty() }
        if (clean.isEmpty()) return Eval(Decision.ABSENT)
        val hay = clean.joinToString(" · ")
        val lower = hay.lowercase()
        if (pinPhrases.any { lower.contains(it) }) {
            return Eval(Decision.EXCLUDED_PIN)
        }
        if (failedPhrases.any { lower.contains(it) }) {
            return Eval(Decision.EXCLUDED_FAILED)
        }
        if (pendingPhrases.any { lower.contains(it) }) {
            return Eval(Decision.EXCLUDED_PENDING)
        }
        if (!hasSuccessPhrase(clean)) return Eval(Decision.ABSENT)
        // History/list screens: explicit history wording, or a
        // list shape (many amounts + dates). A success screen
        // shows one amount, maybe a balance/fee beside it.
        val amountTokens = Regex(
            """(?:₹|rs\.?|inr)\s*[0-9]""", RegexOption.IGNORE_CASE
        ).findAll(hay).count()
        val dateTokens = dateRe.findAll(hay).count()
        if (historyPhrases.any { lower.contains(it) } ||
            (amountTokens >= 3 && dateTokens >= 2) ||
            amountTokens >= 4
        ) return Eval(Decision.EXCLUDED_HISTORY)

        // Amount: currency amount in joined text, else a
        // standalone numeric node ("499", "1,250.00").
        var amount = PaymentLogic.extractAmount(hay).first
        if (amount == null) {
            for (t in clean) {
                val m = standaloneAmountRe.matchEntire(t)
                    ?: continue
                val v = m.groupValues[1].replace(",", "")
                    .toDoubleOrNull() ?: continue
                if (v in 1.0..1_000_000.0) { amount = v; break }
            }
        }
        // Payee: joined-text patterns, else a "To" label node
        // followed by the name node.
        var payee = PaymentLogic.extractPayee(hay)
        if (payee.isEmpty()) {
            for (i in clean.indices) {
                val label = clean[i].lowercase()
                if (label == "to" || label == "paid to" ||
                    label == "payee" || label == "paid"
                ) {
                    val next = clean.getOrNull(i + 1) ?: continue
                    if (next.length in 2..30 &&
                        next.any { it.isLetter() } &&
                        !next.contains('@') &&
                        standaloneAmountRe
                            .matchEntire(next) == null &&
                        !hasSuccessPhrase(listOf(next))
                    ) { payee = next; break }
                }
            }
        }
        if (amount == null && payee.isEmpty()) {
            return Eval(Decision.NO_AMOUNT_PAYEE)
        }
        // WhatsApp is a chat app first: only a strong screen
        // (success phrase + amount + payee) may fire.
        if (pkg == "com.whatsapp" &&
            (amount == null || payee.isEmpty())
        ) return Eval(Decision.WEAK_WHATSAPP)
        return Eval(
            Decision.FIRE,
            PaymentLogic.Result(
                amountText = amount?.let {
                    "₹" + PaymentLogic.formatIndian(it)
                } ?: "",
                amountValue = amount,
                payee = payee,
                pattern = "success_phrase"
            )
        )
    }

    /**
     * Once-per-success-screen-session debounce (pure).
     * Fires on the first FIRE eval; stays latched while the
     * success pattern remains (even if amount/payee text
     * flickers); re-arms only when the pattern is absent or
     * the UPI pkg leaves the foreground. A genuine repeat
     * payment therefore fires again after absence.
     */
    class Session {
        private var latched = false
        private var latchedPkg = ""

        /** Returns true exactly once per success session. */
        fun onEval(pkg: String, eval: Eval): Boolean {
            return when (eval.decision) {
                Decision.FIRE -> {
                    if (latched && latchedPkg == pkg) {
                        false
                    } else {
                        latched = true
                        latchedPkg = pkg
                        true
                    }
                }
                Decision.ABSENT -> {
                    latched = false
                    latchedPkg = ""
                    false
                }
                // Excluded screens (history/failed/pending/PIN)
                // neither fire nor re-arm: browsing history
                // after a payment must not re-fire on return.
                else -> false
            }
        }

        fun onPkgLeftForeground() {
            latched = false
            latchedPkg = ""
        }

        fun isLatched(): Boolean = latched
    }
}

object LiveUpdateLogic {
    data class Segment(val length: Int, val color: Int)
    data class Point(val position: Int, val color: Int)

    data class Input(
        val pkg: String,
        val category: String,
        val ongoing: Boolean,
        val groupSummary: Boolean,
        val template: String,
        val promoted: Boolean,
        val requestPromoted: Boolean,
        val shortCriticalText: String,
        val title: String,
        val text: String,
        val progress: Int,
        val progressMax: Int,
        val indeterminate: Boolean,
        val segments: List<Segment>,
        val points: List<Point>,
        val styledByProgress: Boolean
    )

    enum class Tier { PROGRESS_STYLE, PROMOTED, CLASSIC_PROGRESS, HEURISTIC }

    data class Result(
        val tier: Tier,
        val fraction: Float,          // -1 = indeterminate / no bar
        val segments: List<Segment>,
        val points: List<Point>,
        val stageText: String,
        val shortCritical: String,
        val stageIndex: Int,
        val styledByProgress: Boolean
    ) {
        /** Session-hide resurrection signature: stage, not percent. */
        val liveState: String get() = "stage$stageIndex|" +
            stageText.lowercase().take(24)
        /** Repost dedupe: identical sig = no publish, no pill steal. */
        fun dedupeSig(): String = listOf(
            stageText, shortCritical,
            if (fraction < 0f) "ind" else (fraction * 100).toInt().toString(),
            segments.joinToString(",") { it.length.toString() }
        ).joinToString("|")
    }

    val JOURNEY_PKGS = setOf(
        "in.swiggy.android", "com.application.zomato",
        "com.ubercab", "com.olacabs.customer", "com.rapido.passenger",
        "com.grofers.customerapp", "com.zeptoconsumerapp",
        "com.dunzo.user", "com.flipkart.android",
        "com.amazon.mShop.android.shopping", "com.meesho.supply",
        "com.bigbasket.mobileapp", "com.jio.jiomart"
    )

    // Ordered journey stages (index = stage). Minimal Hindi variants.
    private val stageKeywords = listOf(
        listOf("order confirmed", "order placed", "confirmed",
            "driver assigned", "cab assigned", "booked"),
        listOf("preparing", "being prepared", "packing", "taiyaar"),
        listOf("picked up", "pickedup", "collected"),
        listOf("on the way", "out for delivery", "arriving",
            "raste mein", "reaching"),
        listOf("delivered", "completed", "arrived", "pahunch")
    )

    private val downloadHints = listOf(
        "mb/s", "kb/s", "downloading", "uploading", "download",
        "upload", ".apk", ".zip", ".mp4", ".pdf", ".mp3"
    )
    private val housekeepingHints = listOf(
        "vpn", "syncing", "backing up", "backup in progress",
        "running in the background", "battery saver", "thermal"
    )
    private val clockRe = Regex(
        """\b\d{1,2}:\d{2}\s*(?:am|pm)?\b|\b\d+\s*min\b""",
        RegexOption.IGNORE_CASE
    )

    fun stageOf(title: String, text: String): Int {
        val hay = "$title $text".lowercase()
        var best = -1
        stageKeywords.forEachIndexed { i, words ->
            if (words.any { hay.contains(it) }) best = i
        }
        return best
    }

    fun classify(input: Input): Result? {
        if (!input.ongoing || input.groupSummary) return null
        if (input.category in setOf(
                "navigation", "transport", "call", "alarm", "reminder"
            )
        ) return null
        val hay = "${input.title} ${input.text}".lowercase()
        val journeyStage = stageOf(input.title, input.text)
        val journeySignal = input.pkg in JOURNEY_PKGS ||
            journeyStage >= 0
        // Downloads/uploads and FGS housekeeping never become a
        // stepper (the classic progress card owns downloads).
        if (downloadHints.any { hay.contains(it) }) return null
        if (housekeepingHints.any { hay.contains(it) } &&
            !journeySignal
        ) return null

        val stageText = input.text.ifBlank { input.title }
        val sct = input.shortCriticalText.trim()
        val cleanSegments = sanitizeSegments(input.segments)
        val isProgressStyle = input.template.endsWith("ProgressStyle") ||
            input.segments.isNotEmpty()

        // Tier A — real ProgressStyle Live Update.
        if (isProgressStyle) {
            val segments = cleanSegments.ifEmpty {
                listOf(Segment(maxOf(input.progressMax, 1), 0))
            }
            val total = segments.sumOf { it.length }.toFloat()
            val fraction = when {
                input.indeterminate -> -1f
                total > 0f && input.progress >= 0 ->
                    (input.progress / total).coerceIn(0f, 1f)
                else -> -1f
            }
            return Result(
                Tier.PROGRESS_STYLE, fraction, segments,
                sanitizePoints(input.points, total.toInt()),
                stageText, sct,
                stageIndexFor(fraction, segments, journeyStage),
                input.styledByProgress
            )
        }
        // Tier B — promoted non-progress live update (chip text).
        if ((input.promoted || input.requestPromoted) &&
            sct.isNotBlank()
        ) {
            return Result(
                Tier.PROMOTED, -1f, emptyList(), emptyList(),
                stageText, sct, maxOf(journeyStage, 0), false
            )
        }
        val hasEta = clockRe.containsMatchIn(hay) || sct.isNotBlank()
        // Tier C — classic progress + journey signal.
        if ((input.progressMax > 0 || input.indeterminate) &&
            (journeySignal || hasEta)
        ) {
            val fraction = when {
                input.indeterminate || input.progressMax <= 0 -> -1f
                else -> (input.progress.toFloat() / input.progressMax)
                    .coerceIn(0f, 1f)
            }
            val segments = listOf(Segment(1, 0))
            return Result(
                Tier.CLASSIC_PROGRESS, fraction, segments, emptyList(),
                stageText, sct,
                stageIndexFor(fraction, segments, journeyStage), true
            )
        }
        // Tier D — heuristic journey, no progress extras. Keyword
        // alone is never enough: known pkg or ETA/chip required.
        if (journeyStage >= 0 &&
            (input.pkg in JOURNEY_PKGS || hasEta)
        ) {
            val segments = List(4) { Segment(1, 0) }
            val stage = journeyStage.coerceIn(0, 3)
            return Result(
                Tier.HEURISTIC, (stage + 0.5f) / 4f, segments,
                emptyList(), stageText, sct, stage, true
            )
        }
        return null
    }

    private fun stageIndexFor(
        fraction: Float, segments: List<Segment>, journeyStage: Int
    ): Int {
        if (fraction < 0f || segments.isEmpty()) {
            return maxOf(journeyStage, 0)
        }
        val total = segments.sumOf { it.length }.toFloat()
        if (total <= 0f) return maxOf(journeyStage, 0)
        var acc = 0f
        segments.forEachIndexed { i, seg ->
            acc += seg.length / total
            if (fraction <= acc) return i
        }
        return segments.lastIndex
    }

    fun sanitizeSegments(segments: List<Segment>): List<Segment> {
        if (segments.isEmpty() || segments.size > 12) return emptyList()
        if (segments.any { it.length <= 0 }) return emptyList()
        if (segments.sumOf { it.length.toLong() } > 10_000_000L) {
            return emptyList()
        }
        return segments.map {
            // Force opaque; transparent/0 = accent fallback at render.
            if (it.color == 0) it
            else it.copy(color = it.color or 0xFF000000.toInt())
        }
    }

    fun sanitizePoints(points: List<Point>, total: Int): List<Point> =
        points.filter { it.position in 0..maxOf(total, 0) }
            .take(12)
            .map {
                if (it.color == 0) it
                else it.copy(color = it.color or 0xFF000000.toInt())
            }

    /** Segment/point extras encoding for CardData.extra (in-memory). */
    fun encodeSegments(segments: List<Segment>): String =
        segments.joinToString(",") { "${it.length}:${it.color}" }

    fun decodeSegments(raw: String?): List<Segment> =
        raw?.split(",")?.mapNotNull { part ->
            val bits = part.split(":")
            if (bits.size != 2) null else {
                val len = bits[0].toIntOrNull() ?: return@mapNotNull null
                val col = bits[1].toIntOrNull() ?: 0
                Segment(len, col)
            }
        } ?: emptyList()

    fun encodePoints(points: List<Point>): String =
        points.joinToString(",") { "${it.position}:${it.color}" }

    fun decodePoints(raw: String?): List<Point> =
        raw?.split(",")?.mapNotNull { part ->
            val bits = part.split(":")
            if (bits.size != 2) null else {
                val pos = bits[0].toIntOrNull() ?: return@mapNotNull null
                val col = bits[1].toIntOrNull() ?: 0
                Point(pos, col)
            }
        } ?: emptyList()
}

/**
 * Animation presets (v4.2.26). Smooth = v4.2.25 constants verbatim
 * (default, zero feel change). Snappy = stiffness ×~1.55, damping up,
 * lifecycle tweens ×0.78. Bouncy = stiffness ×~0.92, damping down with
 * safety floors (expand ≥0.75 inside the ±3% geometry clamp, card
 * exit ≥0.90, pill drag critically damped in every preset).
 */
object AnimPresetLogic {
    enum class Preset { SMOOTH, SNAPPY, BOUNCY }

    data class SpringSpec(val damping: Float, val stiffness: Float)

    data class Specs(
        val expand: SpringSpec,
        val collapse: SpringSpec,
        val pillWidth: SpringSpec,
        val stackHeight: SpringSpec,
        val cardEnter: SpringSpec,
        val cardExit: SpringSpec,
        val cardSwipe: SpringSpec,
        val longPressPop: SpringSpec,
        val chevron: SpringSpec,
        val dragOmega: Float,
        val tweenScale: Float,
        val delayScale: Float,
        val popStaggerMs: Long
    )

    fun fromName(name: String?): Preset = when (name) {
        "Snappy" -> Preset.SNAPPY
        "Bouncy" -> Preset.BOUNCY
        else -> Preset.SMOOTH
    }

    fun nameOf(preset: Preset): String = when (preset) {
        Preset.SMOOTH -> "Smooth"
        Preset.SNAPPY -> "Snappy"
        Preset.BOUNCY -> "Bouncy"
    }

    fun specs(preset: Preset): Specs = when (preset) {
        Preset.SMOOTH -> Specs(
            expand = SpringSpec(0.88f, 300f),
            collapse = SpringSpec(0.92f, 420f),
            pillWidth = SpringSpec(1.00f, 380f),
            stackHeight = SpringSpec(0.90f, 340f),
            cardEnter = SpringSpec(0.86f, 320f),
            cardExit = SpringSpec(0.92f, 460f),
            cardSwipe = SpringSpec(0.92f, 520f),
            longPressPop = SpringSpec(0.55f, 500f),
            chevron = SpringSpec(0.80f, 400f),
            dragOmega = 20f, tweenScale = 1.00f, delayScale = 1.00f,
            popStaggerMs = 50L
        )
        Preset.SNAPPY -> Specs(
            expand = SpringSpec(0.92f, 465f),
            collapse = SpringSpec(0.95f, 650f),
            pillWidth = SpringSpec(1.00f, 590f),
            stackHeight = SpringSpec(0.94f, 530f),
            cardEnter = SpringSpec(0.90f, 500f),
            cardExit = SpringSpec(0.95f, 710f),
            cardSwipe = SpringSpec(0.95f, 810f),
            longPressPop = SpringSpec(0.68f, 775f),
            chevron = SpringSpec(0.88f, 620f),
            dragOmega = 26f, tweenScale = 0.78f, delayScale = 0.70f,
            popStaggerMs = 35L
        )
        Preset.BOUNCY -> Specs(
            expand = SpringSpec(0.75f, 280f),
            collapse = SpringSpec(0.80f, 390f),
            pillWidth = SpringSpec(0.82f, 350f),
            stackHeight = SpringSpec(0.74f, 315f),
            cardEnter = SpringSpec(0.68f, 295f),
            cardExit = SpringSpec(0.90f, 425f),
            cardSwipe = SpringSpec(0.80f, 480f),
            longPressPop = SpringSpec(0.42f, 460f),
            chevron = SpringSpec(0.62f, 370f),
            dragOmega = 17f, tweenScale = 1.05f, delayScale = 1.15f,
            popStaggerMs = 60L
        )
    }

    fun scaleMs(ms: Int, preset: Preset): Int =
        if (ms <= 0) 0
        else (ms * specs(preset).tweenScale).roundToInt()
            .coerceAtLeast(1)

    fun scaleDelayMs(ms: Long, preset: Preset): Long =
        (ms * specs(preset).delayScale).roundToInt().toLong()
            .coerceAtLeast(0L)
}
