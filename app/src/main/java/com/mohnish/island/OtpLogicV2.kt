package com.mohnish.island

/**
 * OTP v2 (v4.2.43): classify the SOURCE first, extract second.
 *
 * The v1 parser (keyword somewhere + 4-8 digits within 48 chars)
 * judged a bank SMS and Muse prose identically, which is how
 * chat/AI/news notifications became OTP pills. v2 assigns a
 * trust tier from package / category / style / actions / SMS
 * sender, then requires a syntactic anchor between keyword and
 * code in the same sentence, candidate-label vetoes regardless
 * of keyword, and a score margin over any rival code.
 * Ambiguous => abstain (normal notification pill), never guess.
 *
 * Locked rules kept: the real code is shown directly (never an
 * "OTP received" first render), diagnostics are structure-only
 * (never code / content / sender / hash), no INTERNET, fields
 * are length-bounded and every pattern is precompiled so the
 * parse stays sub-millisecond.
 */
object OtpLogicV2 {

    enum class Trust { T0, T1, T2, T3 }

    enum class PkgClass {
        SMS, EMAIL, BANK, CHAT, AI, NEWS, SHOP, FILE, UNKNOWN
    }

    enum class SenderClass {
        DLT_TRANSACTIONAL, DLT_SERVICE, DLT_GOVT, DLT_PROMO,
        DLT_UNKNOWN, BANK_NAME, PERSONAL, NUMERIC, UNKNOWN
    }

    /**
     * Everything known about where a notification/SMS came from.
     * [sender] is the SMS originating address (or the SMS-app
     * notification title, which is the sender header); it is used
     * in memory for classification only, never logged or stored.
     */
    data class Source(
        val pkg: String = "",
        val category: String = "",
        val template: String = "",
        val hasCopyAction: Boolean = false,
        /** Label/icon of the Copy action, if any. Redacted
         *  fallback trusts only "Copy OTP/code"-shaped labels,
         *  never a generic Copy (link/address/text). */
        val copyActionLabel: String = "",
        val hasReplyAction: Boolean = false,
        val sender: String = "",
        val isSms: Boolean = false,
        val redacted: Boolean = false
    )

    /** Structure-only diagnostics. No code/content/sender/hash. */
    data class Diag(
        val pkgClass: PkgClass,
        val trust: Trust,
        val senderClass: SenderClass,
        val categoryClass: String,
        val styleClass: String,
        val rule: String,
        val kwClass: String,
        val fieldsPresent: String,
        val distBucket: String,
        val candCount: Int,
        val candLen: Int,
        val grouped: Boolean,
        val negClass: String,
        val authClass: String,
        val scoreBucket: String,
        val marginBucket: String,
        val copy: Boolean,
        val reply: Boolean,
        val redacted: Boolean,
        val rejectClass: String
    ) {
        fun line(route: String): String =
            "otpDiag v=4 pkgClass=${pkgClass.name.lowercase()} " +
                "trust=${trust.name.lowercase()} " +
                "senderClass=${senderClass.name.lowercase()} " +
                "category=$categoryClass style=$styleClass " +
                "rule=$rule kw=$kwClass fields=$fieldsPresent " +
                "dist=$distBucket cand=$candCount " +
                "candLen=$candLen grouped=$grouped " +
                "neg=$negClass auth=$authClass " +
                "score=$scoreBucket margin=$marginBucket " +
                "copy=$copy reply=$reply redacted=$redacted " +
                "reject=$rejectClass route=$route"
    }

    data class Outcome(val result: OtpLogic.Result?, val diag: Diag)

    // ---------------------------------------------------------------
    // Source classification
    // ---------------------------------------------------------------

    private val SMS_PKGS = OtpDedupeLogic.SMS_PKGS +
        PaymentLogic.SMS_PKGS + setOf(
            "com.miui.mms", "com.sonyericsson.conversations"
        )
    private val EMAIL_PKGS = setOf(
        "com.google.android.gm", "com.microsoft.office.outlook",
        "com.yahoo.mobile.client.android.mail",
        "ch.protonmail.android", "me.proton.mail",
        "com.samsung.android.email.provider",
        "com.coloros.email", "com.oplus.email",
        "com.oneplus.email", "com.miui.email",
        "com.fsck.k9", "eu.faircode.email"
    )
    private val CHAT_PKGS = setOf(
        "com.whatsapp", "com.whatsapp.w4b",
        "org.telegram.messenger", "org.telegram.messenger.web",
        "com.instagram.android", "com.facebook.orca",
        "com.facebook.mlite", "com.snapchat.android",
        "com.discord", "org.thoughtcrime.securesms"
    )
    private val AI_PKGS = setOf(
        "com.anthropic.claude", "com.openai.chatgpt",
        "com.google.android.apps.bard",
        "com.google.android.apps.gemini",
        "ai.perplexity.app.android",
        "com.microsoft.copilot", "com.deepseek.chat",
        "com.x.grok"
    )
    private val FILE_PKGS = setOf(
        "com.dubox.drive", "com.terabox.app",
        "com.google.android.apps.docs",
        "com.dropbox.android", "com.microsoft.skydrive",
        "com.google.android.apps.nbu.files"
    )
    private val SHOP_PKGS = setOf(
        "in.amazon.mShop.android.shopping",
        "com.amazon.mShop.android.shopping",
        "com.flipkart.android", "com.meesho.supply",
        "com.myntra.android", "in.swiggy.android",
        "com.application.zomato", "com.grofers.customerapp",
        "com.zeptoconsumerapp", "com.bigbasket.mobileapp",
        "com.jio.jiomart", "com.dunzo.user"
    )

    fun pkgClassOf(pkg: String): PkgClass {
        val p = pkg.lowercase()
        // Segment trust (v4.2.60): a whole dot-segment must
        // match — "com.evil.bankscam" / "com.evil.notmail"
        // earn no bank/email trust from a substring.
        val segments = p.split('.').toSet()
        return when {
            p.isEmpty() || p == "sms" -> PkgClass.UNKNOWN
            pkg in SMS_PKGS -> PkgClass.SMS
            pkg in EMAIL_PKGS ||
                segments.any {
                    it in setOf("mail", "email", "gmail", "outlook")
                } -> PkgClass.EMAIL
            // Chat/AI/file/shop before bank: WhatsApp and
            // Amazon sit in PaymentLogic.UPI_PKGS for payments
            // but are prose sources for OTP.
            pkg in CHAT_PKGS -> PkgClass.CHAT
            pkg in AI_PKGS -> PkgClass.AI
            pkg in FILE_PKGS || "terabox" in segments ||
                "dubox" in segments -> PkgClass.FILE
            pkg in SHOP_PKGS -> PkgClass.SHOP
            pkg in PaymentLogic.UPI_PKGS ||
                segments.any {
                    it in setOf(
                        "bank", "hdfc", "hdfcbank", "icici",
                        "icicibank", "axis", "axisbank", "kotak",
                        "sbi", "pnb", "bob", "canara", "unionbank",
                        "idfc", "idfcfirst", "yesbank", "indusind",
                        "federal", "rbl", "bandhan", "aubank")
                } -> PkgClass.BANK
            segments.any {
                it in setOf("news", "inshorts", "dailyhunt")
            } -> PkgClass.NEWS
            else -> PkgClass.UNKNOWN
        }
    }

    // TRAI DLT header: XX-HEADER with optional -P/-S/-T/-G suffix
    // (promo / service / transactional / government).
    private val dltRe = Regex(
        """^([A-Za-z]{2})-([A-Za-z0-9]{3,9})(?:-([PpSsTtGg]))?$"""
    )
    private val phoneRe = Regex("""^\+?\d[\d\s\-]{6,}$""")

    fun senderClassOf(sender: String): SenderClass {
        val s = sender.trim()
        if (s.isEmpty()) return SenderClass.UNKNOWN
        dltRe.matchEntire(s)?.let { m ->
            return when (m.groupValues[3].uppercase()) {
                "P" -> SenderClass.DLT_PROMO
                "T" -> SenderClass.DLT_TRANSACTIONAL
                "S" -> SenderClass.DLT_SERVICE
                "G" -> SenderClass.DLT_GOVT
                else -> SenderClass.DLT_UNKNOWN
            }
        }
        if (phoneRe.matches(s)) {
            return if (s.count { it.isDigit() } >= 10) {
                SenderClass.PERSONAL
            } else SenderClass.NUMERIC
        }
        if (PaymentLogic.isBankSender(s)) {
            return SenderClass.BANK_NAME
        }
        // A spaced alphabetic name is a person (or a saved
        // contact), not a bulk sender header.
        if (s.contains(' ') && s.any { it.isLetter() }) {
            return SenderClass.PERSONAL
        }
        return SenderClass.UNKNOWN
    }

    data class Classification(
        val trust: Trust,
        val pkgClass: PkgClass,
        val senderClass: SenderClass
    )

    fun classify(source: Source): Classification {
        val pkgClass = if (source.isSms) PkgClass.SMS
            else pkgClassOf(source.pkg)
        val senderClass = senderClassOf(source.sender)
        val category = source.category.lowercase()
        val messagingStyle = source.template
            .contains("MessagingStyle", ignoreCase = true)
        val trust = when {
            // SMS route / SMS app: the sender header decides.
            // -P promo headers never carry a real OTP.
            pkgClass == PkgClass.SMS -> when (senderClass) {
                SenderClass.DLT_TRANSACTIONAL,
                SenderClass.DLT_SERVICE,
                SenderClass.DLT_GOVT,
                SenderClass.DLT_UNKNOWN -> Trust.T0
                SenderClass.BANK_NAME -> Trust.T1
                SenderClass.DLT_PROMO,
                SenderClass.PERSONAL,
                SenderClass.NUMERIC -> Trust.T3
                SenderClass.UNKNOWN ->
                    if (source.isSms) Trust.T3 else Trust.T1
            }
            pkgClass == PkgClass.EMAIL ||
                pkgClass == PkgClass.BANK ->
                if (category == "promo") Trust.T2 else Trust.T1
            pkgClass == PkgClass.CHAT ||
                pkgClass == PkgClass.AI ||
                pkgClass == PkgClass.NEWS ||
                pkgClass == PkgClass.SHOP ||
                pkgClass == PkgClass.FILE -> Trust.T3
            category == "msg" || category == "message" ||
                category == "social" || category == "promo" ->
                Trust.T3
            messagingStyle -> Trust.T3
            source.hasReplyAction -> Trust.T3
            else -> Trust.T2
        }
        return Classification(trust, pkgClass, senderClass)
    }

    /**
     * Redacted (ASI placeholder) fallback gate: only a trusted
     * source or an explicit Copy action may claim "this redacted
     * notification is an OTP". A redacted chat/AI/news post falls
     * through to the normal pill instead.
     */
    /** "Copy OTP" / "Copy code" shaped label only. */
    fun isOtpCopyLabel(label: String): Boolean {
        val l = label.lowercase()
        return l.contains("copy") &&
            listOf("otp", "code", "pin", "passcode",
                "verification").any { l.contains(it) }
    }

    fun redactedFallbackAllowed(source: Source): Boolean {
        // Generic Copy (link/address) proves nothing; only a
        // Copy-OTP/code action or a T0/T1 source may claim a
        // redacted notification is an OTP (v4.2.60).
        if (isOtpCopyLabel(source.copyActionLabel)) return true
        val c = classify(source)
        if (c.senderClass == SenderClass.DLT_PROMO) return false
        return c.trust == Trust.T0 || c.trust == Trust.T1
    }

    // ---------------------------------------------------------------
    // Keywords / context (precompiled, word-boundary)
    // ---------------------------------------------------------------

    // Explicit Unicode boundaries, NOT the JVM-only unicode-
    // character-class inline flag: Android ICU rejects that
    // flag at Pattern.compile time, which poisoned this whole
    // object (ExceptionInInitializerError on first touch, then
    // NoClassDefFoundError for every later notification).
    // Lookarounds on letter/number/underscore keep Devanagari
    // keywords working and "hotpot" never matches "otp".
    // Guarded by OtpAndroidRegexGuardTest (src/main scan).
    private val strongKwRe = Regex(
        """(?<![\p{L}\p{N}_])(?:otp|one[\s\-]time\s+(?:password|passcode|pin)|""" +
            """verification\s+code|security\s+code|""" +
            """authentication\s+code|login\s+code|""" +
            """sign[\s\-]?in\s+code|confirmation\s+code|""" +
            """passcode|सत्यापन\s+कोड|पासकोड|आपका\s+कोड)(?![\p{L}\p{N}_])""",
        RegexOption.IGNORE_CASE
    )
    private val weakKwRe = Regex(
        """(?<![\p{L}\p{N}_])(?:code\s+is|your\s+code|use\s+(?:the\s+)?code|""" +
            """enter\s+(?:the\s+)?code|कोड\s+है)(?![\p{L}\p{N}_])|""" +
            """(?<![\p{L}\p{N}_])code\s*:""",
        RegexOption.IGNORE_CASE
    )
    private val validityRe = Regex(
        """(?<![\p{L}\p{N}_])(?:valid\s+(?:for|till|until|upto|up\s+to)|""" +
            """expires?|expiry|do\s+not\s+share|never\s+share|""" +
            """don'?t\s+share|साझा\s+न\s+करें|मान्य)(?![\p{L}\p{N}_])""",
        RegexOption.IGNORE_CASE
    )
    private val authRe = Regex(
        """(?<![\p{L}\p{N}_])(?:log\s?in|sign\s?in|verify|verification|""" +
            """account|bank|transaction|payment|authenticate|""" +
            """authentication)(?![\p{L}\p{N}_])""",
        RegexOption.IGNORE_CASE
    )
    // Discussion about OTPs (AI/chat/news prose) is not an OTP.
    // Vetoes T2/T3 only; a bank header saying "test" is still
    // judged on its anchor.
    private val discussionRe = Regex(
        """(?<![\p{L}\p{N}_])(?:test|testing|demo|sample|example|build|""" +
            """version|screen|screenshot|debug|fake|dummy|""" +
            """placeholder|lorem|tutorial|guide|how\s+to)(?![\p{L}\p{N}_])""",
        RegexOption.IGNORE_CASE
    )
    // Explicit non-OTP code labels in the candidate's sentence.
    private val negativeRe = Regex(
        """(?<![\p{L}\p{N}_])(?:share\s+code|sharing\s+code|file\s+code|""" +
            """extraction\s+code|pick[\s\-]?up\s+code|""" +
            """download\s+code|invite\s+code|referral\s+code|""" +
            """promo\s+code|coupon|voucher|gift\s+card|""" +
            """terabox|shared\s+file|file\s+shared|""" +
            """drive\s+link)(?![\p{L}\p{N}_])""",
        RegexOption.IGNORE_CASE
    )
    // Candidate-label veto: the digits are introduced as an
    // order/AWB/PNR/ref/amount/... whatever keyword sits nearby.
    private val labelBeforeRe = Regex(
        """(?<![\p{L}\p{N}_])(?:order|awb|pnr|tracking|invoice|ref|""" +
            """reference|utr|otp[\s\-]*id|request[\s\-]*id|""" +
            """transaction[\s\-]*id|txn[\s\-]*id|booking|""" +
            """ticket|account|a/c|acct|card\s+ending|ending|""" +
            """amount|rs\.?|inr|build|version|id)""" +
            """(?:\s*(?:no\.?|number|id|#|:|-|is))*\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val labelAfterRe = Regex(
        """^\s*(?:is\s+)?(?:your\s+|the\s+)?""" +
            """(?:order|tracking|awb|pnr|invoice|reference|""" +
            """ref)\b""",
        RegexOption.IGNORE_CASE
    )
    private val unitAfterRe = Regex(
        """^\s*(?:mb|gb|kb|tb|mins?|minutes?|hours?|hrs?|""" +
            """days?|km|kg|sec|seconds?|%|off\b|points?\b|""" +
            """coins?\b|""" +
            """rupees?\b|rs\.?\b|/-)""",
        RegexOption.IGNORE_CASE
    )
    // Proximity denylist (v4.2.60): words between keyword and
    // digits that make the digits a helpline/attempts/support
    // number, never the code — even for T0/T1 prox anchors
    // ("OTP helpline 0804719", "login code attempts left 3").
    private val proxDenyRe = Regex(
        """(?<![\p{L}\p{N}_])(?:helpline|help\s*line|attempts?|""" +
            """tries|left|remaining|support|customer\s+care|""" +
            """contact|call|dial|toll[\s\-]?free)""" +
            """(?![\p{L}\p{N}_])""",
        RegexOption.IGNORE_CASE
    )
    private val monthRe = Regex(
        """\b(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|""" +
            """oct|nov|dec|january|february|march|april|june|""" +
            """july|august|september|october|november|""" +
            """december)\b""",
        RegexOption.IGNORE_CASE
    )

    // Candidate shapes: explicit G- prefix, grouped
    // 3+3 / 4+4 / 2+2 / 3+4, then bare 4-8 digits. Other
    // groupings (dates, phone fragments) never become candidates.
    private val gPrefixRe = Regex("""(?<![A-Za-z0-9])G-(\d{4,8})(?!\d)""")
    private val groupedRe = Regex(
        """(?<!\d)(?:(\d{3})[ \-](\d{3})|(\d{4})[ \-](\d{4})|""" +
            """(\d{2})[ \-](\d{2})|(\d{3})[ \-](\d{4}))(?!\d)"""
    )
    private val bareRe = Regex("""(?<!\d)(\d{4,8})(?!\d)""")

    // Anchor gap shapes (text between keyword and code).
    private val a1GapRe = Regex(
        """^\s*(?:is\s+)?(?:your\s+|the\s+|a\s+)?""" +
            """(?:[A-Z][A-Za-z0-9]*\s+)?[\-:,]?\s*$"""
    )
    private val a1GapHindiRe = Regex(
        """^\s*(?:आपका|आपकी|आपके)?\s*[\-:,]?\s*$"""
    )
    // Keyword-first gap words: only function/auth words may sit
    // between keyword and code ("login code attempts left: 4654"
    // and "OTP helpline 080-4719" are not anchors).
    private val a2GapRe = Regex(
        """^\s*(?:(?:is|for|your|the|to|log\s?in|sign\s?in|""" +
            """verify|verification|account|transaction|payment|""" +
            """bank|valid|expires?|in|on|at|of|a|an|please|""" +
            """enter|use|now|below|following|आपका|आपकी|के|""" +
            """लिए|है)\s+)*[:\-=]?\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val a2ForIsGapRe = Regex(
        """^\s+for\s+.{1,40}?\s+(?:is\s*[:\-]?|[:\-])\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val a2ValidityGapRe = Regex(
        """^\s*(?:is\s+)?valid\s+(?:for|till|until)\s+""" +
            """\d+\s*(?:mins?|minutes?|hours?|hrs?|sec|seconds?)?""" +
            """\s*[:\-]?\s*$""",
        RegexOption.IGNORE_CASE
    )

    private const val TITLE_CAP = 200
    private const val TEXT_CAP = 600
    private const val BIG_CAP = 1200

    private data class Cand(
        val code: String,
        val field: Int,
        val start: Int,
        val end: Int,
        val grouped: Boolean,
        val gPrefix: Boolean
    )

    private data class Kw(
        val field: Int,
        val start: Int,
        val end: Int,
        val strong: Boolean
    )

    private data class Scored(
        val cand: Cand,
        val score: Int,
        val rule: String,
        val kwStrong: Boolean,
        val dist: Int
    )

    /** Devanagari digits -> ASCII, same length, positions kept. */
    private fun normalizeDigits(s: String): String {
        if (s.none { it in '०'..'९' }) return s
        val sb = StringBuilder(s.length)
        for (ch in s) {
            sb.append(if (ch in '०'..'९') '0' + (ch - '०') else ch)
        }
        return sb.toString()
    }

    private fun sentenceBounds(field: String, pos: Int): IntRange {
        var start = 0
        var i = pos - 1
        while (i >= 0) {
            if (field[i] in ".!?।") { start = i + 1; break }
            i--
        }
        var end = field.length
        i = pos
        while (i < field.length) {
            if (field[i] in ".!?।") { end = i; break }
            i++
        }
        return start until end
    }

    private fun bucketDist(d: Int): String = when {
        d < 0 -> "na"
        d <= 8 -> "0-8"
        d <= 16 -> "9-16"
        d <= 24 -> "17-24"
        else -> "25+"
    }

    private fun bucketScore(s: Int): String = when {
        s <= 0 -> "0"
        s < 50 -> "1-49"
        s < 60 -> "50-59"
        s < 70 -> "60-69"
        else -> "70+"
    }

    fun parseV2(
        source: Source,
        title: String,
        text: String,
        bigText: String = ""
    ): Outcome {
        val cls = classify(source)
        val rawFields = listOf(
            title.take(TITLE_CAP),
            text.take(TEXT_CAP),
            bigText.take(BIG_CAP)
        )
        // Keep field indices stable (0 title, 1 text, 2 bigText);
        // duplicate text/bigText collapses to the first copy.
        val fields = rawFields.mapIndexed { i, f ->
            val t = normalizeDigits(f.trim())
            if (t.isEmpty() ||
                (i == 2 && t == normalizeDigits(rawFields[1].trim()))
            ) "" else t
        }
        val fieldsPresent = listOf("t", "x", "b")
            .mapIndexed { i, n -> "$n=${if (fields[i].isEmpty()) 0 else 1}" }
            .joinToString(",")
        val categoryClass = when (source.category.lowercase()) {
            "" -> "empty"
            "msg", "message" -> "message"
            "social" -> "social"
            "promo" -> "promo"
            "email" -> "email"
            else -> "other"
        }
        val styleClass = when {
            source.template.contains(
                "MessagingStyle", ignoreCase = true
            ) -> "messaging"
            source.template.contains(
                "BigTextStyle", ignoreCase = true
            ) -> "bigtext"
            source.template.isBlank() -> "none"
            else -> "other"
        }

        fun outcome(
            result: OtpLogic.Result?,
            rule: String = "none",
            kwClass: String = "none",
            dist: Int = -1,
            candCount: Int = 0,
            candLen: Int = 0,
            grouped: Boolean = false,
            negClass: String = "none",
            authClass: String = "none",
            score: Int = 0,
            margin: Int = -1,
            rejectClass: String
        ): Outcome = Outcome(
            result,
            Diag(
                pkgClass = cls.pkgClass,
                trust = cls.trust,
                senderClass = cls.senderClass,
                categoryClass = categoryClass,
                styleClass = styleClass,
                rule = rule,
                kwClass = kwClass,
                fieldsPresent = fieldsPresent,
                distBucket = bucketDist(dist),
                candCount = candCount,
                candLen = candLen,
                grouped = grouped,
                negClass = negClass,
                authClass = authClass,
                scoreBucket = bucketScore(score),
                marginBucket = bucketDist(margin),
                copy = source.hasCopyAction,
                reply = source.hasReplyAction,
                redacted = source.redacted,
                rejectClass = rejectClass
            )
        )

        // -P promo headers never carry a real OTP.
        if (cls.senderClass == SenderClass.DLT_PROMO) {
            return outcome(null, rejectClass = "promo_sender")
        }
        if (fields.all { it.isEmpty() }) {
            return outcome(null, rejectClass = "no_candidate")
        }

        val keywords = mutableListOf<Kw>()
        fields.forEachIndexed { fi, field ->
            if (field.isEmpty()) return@forEachIndexed
            strongKwRe.findAll(field).forEach {
                keywords += Kw(fi, it.range.first, it.range.last + 1, true)
            }
            weakKwRe.findAll(field).forEach {
                keywords += Kw(fi, it.range.first, it.range.last + 1, false)
            }
        }
        if (keywords.isEmpty()) {
            return outcome(null, rejectClass = "no_keyword")
        }
        val kwClass = if (keywords.any { it.strong }) "strong" else "weak"

        // Candidates, vetoed or not (count is structure-only).
        val allCands = mutableListOf<Cand>()
        fields.forEachIndexed { fi, field ->
            if (field.isEmpty()) return@forEachIndexed
            val taken = mutableListOf<IntRange>()
            gPrefixRe.findAll(field).forEach { m ->
                allCands += Cand(
                    m.groupValues[1], fi,
                    m.range.first, m.range.last + 1,
                    grouped = false, gPrefix = true
                )
                taken += m.range
            }
            groupedRe.findAll(field).forEach { m ->
                if (taken.any { m.range.first in it }) return@forEach
                val code = m.groupValues.drop(1)
                    .filter { it.isNotEmpty() }.joinToString("")
                allCands += Cand(
                    code, fi, m.range.first, m.range.last + 1,
                    grouped = true, gPrefix = false
                )
                taken += m.range
            }
            bareRe.findAll(field).forEach { m ->
                if (taken.any {
                        m.range.first in it || m.range.last in it
                    }
                ) return@forEach
                allCands += Cand(
                    m.groupValues[1], fi,
                    m.range.first, m.range.last + 1,
                    grouped = false, gPrefix = false
                )
            }
        }
        if (allCands.isEmpty()) {
            return outcome(
                null, kwClass = kwClass,
                rejectClass = "no_candidate"
            )
        }

        var firstNeg = "none"
        val scored = mutableListOf<Scored>()
        var sawAnchorless = false
        var sawDiscussion = false

        for (cand in allCands) {
            val field = fields[cand.field]
            val sent = sentenceBounds(field, cand.start)
            val sentence = field.substring(sent.first, sent.last + 1)
            val before = field.substring(
                maxOf(0, cand.start - 32), cand.start
            )
            val after = field.substring(
                cand.end, minOf(field.length, cand.end + 24)
            )

            // --- candidate vetoes (regardless of keyword) ---
            val veto: String? = when {
                labelBeforeRe.containsMatchIn(before) -> "label"
                labelAfterRe.containsMatchIn(after) -> "label"
                unitAfterRe.containsMatchIn(after) -> "unit"
                before.trimEnd().endsWith("₹") ||
                    before.trimEnd().endsWith("$") -> "amount"
                // Decimal / date / time / grouping adjacency.
                after.startsWith(".") &&
                    after.getOrNull(1)?.isDigit() == true -> "amount"
                after.startsWith("/") ||
                    before.endsWith("/") -> "date"
                after.startsWith(":") ||
                    before.endsWith(":") &&
                    before.getOrNull(before.length - 2)
                        ?.isDigit() == true -> "date"
                after.startsWith(",") &&
                    after.getOrNull(1)?.isDigit() == true -> "amount"
                before.endsWith(",") &&
                    before.getOrNull(before.length - 2)
                        ?.isDigit() == true -> "amount"
                // Letter-hyphen prefix (AWB-123456 style);
                // the G- shape is extracted separately.
                !cand.gPrefix && before.length >= 2 &&
                    before[before.length - 1] == '-' &&
                    before[before.length - 2].isLetter() -> "label"
                // Year beside a month name is a date.
                cand.code.length == 4 &&
                    (cand.code.startsWith("19") ||
                        cand.code.startsWith("20")) &&
                    monthRe.containsMatchIn(sentence) -> "date"
                // Phone adjacency.
                before.lowercase().let {
                    it.contains("+91") || it.contains("call ") ||
                        it.contains("dial ")
                } -> "label"
                // Explicit non-OTP code label in the sentence.
                negativeRe.containsMatchIn(sentence) -> "negative"
                else -> null
            }
            if (veto != null) {
                if (firstNeg == "none") firstNeg = veto
                continue
            }

            // --- discussion veto (prose tiers) ---
            if ((cls.trust == Trust.T2 || cls.trust == Trust.T3) &&
                discussionRe.containsMatchIn(field)
            ) {
                sawDiscussion = true
                if (firstNeg == "none") firstNeg = "discussion"
                continue
            }

            val hasValidity = validityRe.containsMatchIn(field) ||
                validityRe.containsMatchIn(fields[0])
            val hasAuth = hasValidity ||
                authRe.containsMatchIn(field)

            // --- anchors ---
            var best: Scored? = null
            fun consider(rule: String, base: Int, kw: Kw, dist: Int) {
                // Weak-code gate (A4): T0/T1 free, T2 needs
                // auth context, T3 needs Copy + validity.
                if (!kw.strong) {
                    val ok = when (cls.trust) {
                        Trust.T0, Trust.T1 -> true
                        Trust.T2 -> hasAuth
                        Trust.T3 -> source.hasCopyAction && hasValidity
                    }
                    if (!ok) return
                }
                var score = base + when (cls.trust) {
                    Trust.T0 -> 20
                    Trust.T1 -> 15
                    Trust.T2 -> 5
                    Trust.T3 -> 0
                }
                if (hasValidity) score += 10
                else if (hasAuth) score += 5
                if (source.hasCopyAction) score += 10
                if (cand.code.length == 6) score += 5
                if (cand.grouped || cand.gPrefix) score += 5
                if (cand.code.length == 4 &&
                    (cand.code.startsWith("19") ||
                        cand.code.startsWith("20"))
                ) score -= 30
                val s = Scored(cand, score, rule, kw.strong, dist)
                if (best == null || score > best!!.score) best = s
            }

            for (kw in keywords) {
                if (kw.field != cand.field) continue
                // Same sentence only: proximity across a full
                // stop is not a syntactic relation.
                val kwSent = sentenceBounds(field, kw.start)
                if (kwSent.first != sent.first) continue
                when {
                    cand.end <= kw.start -> {
                        val gap = field.substring(cand.end, kw.start)
                        val dist = gap.length
                        if (dist <= 20 &&
                            (a1GapRe.matches(gap) ||
                                a1GapHindiRe.matches(gap))
                        ) {
                            consider(
                                if (kw.strong) "a1" else "a4",
                                if (kw.strong) 60 else 50, kw, dist
                            )
                        } else if (
                            (cls.trust == Trust.T0 ||
                                cls.trust == Trust.T1) && dist <= 24 &&
                            !proxDenyRe.containsMatchIn(gap)
                        ) {
                            consider("prox", 50, kw, dist)
                        }
                    }
                    cand.start >= kw.end -> {
                        val gap = field.substring(kw.end, cand.start)
                        val dist = gap.length
                        when {
                            dist <= 16 &&
                                gap.none { it.isDigit() } &&
                                a2GapRe.matches(gap) ->
                                consider(
                                    if (kw.strong) "a2" else "a4",
                                    if (kw.strong) 60 else 50,
                                    kw, dist
                                )
                            a2ForIsGapRe.matches(gap) ||
                                a2ValidityGapRe.matches(gap) ->
                                consider(
                                    if (kw.strong) "a2" else "a4",
                                    if (kw.strong) 60 else 50,
                                    kw, dist
                                )
                            (cls.trust == Trust.T0 ||
                                cls.trust == Trust.T1) &&
                                dist <= 24 &&
                                !proxDenyRe.containsMatchIn(gap) ->
                                consider("prox", 50, kw, dist)
                        }
                    }
                    else -> consider(
                        if (kw.strong) "a2" else "a4",
                        if (kw.strong) 60 else 50, kw, 0
                    )
                }
            }

            // A3: title/subject anchor + digit-dominant body
            // (or validity/auth in the body), single candidate.
            if (best == null && cand.field != 0 &&
                allCands.distinctBy { it.code }.size == 1
            ) {
                val titleKw = keywords.firstOrNull {
                    it.field == 0 && it.strong
                }
                if (titleKw != null) {
                    val letters = field.count { it.isLetter() }
                    val digitDominant = field.length <= 40 &&
                        letters <= 12
                    if (digitDominant || hasValidity || hasAuth) {
                        consider("a3", 55, titleKw, -1)
                    }
                }
            }

            if (best == null) {
                sawAnchorless = true
            } else {
                scored += best!!
            }
        }

        val authClass = when {
            fields.any { validityRe.containsMatchIn(it) } ->
                "validity"
            fields.any { authRe.containsMatchIn(it) } -> "auth"
            else -> "none"
        }

        if (scored.isEmpty()) {
            return outcome(
                null, kwClass = kwClass,
                candCount = allCands.size,
                negClass = firstNeg, authClass = authClass,
                rejectClass = when {
                    sawDiscussion && !sawAnchorless -> "discussion"
                    sawAnchorless -> "no_anchor"
                    else -> "vetoed"
                }
            )
        }

        // Same code via text + bigText is one candidate; rival
        // codes must lose by a clear margin or we abstain.
        val byCode = scored.groupBy { it.cand.code }
            .values.map { group -> group.maxByOrNull { it.score }!! }
            .sortedByDescending { it.score }
        val top = byCode.first()
        val margin = if (byCode.size > 1) {
            top.score - byCode[1].score
        } else 99

        val threshold = when (cls.trust) {
            Trust.T0, Trust.T1 -> 55
            Trust.T2 -> 60
            Trust.T3 -> 50
        }
        // T3 hard gate: anchor + validity/do-not-share or Copy.
        val t3GateOk = cls.trust != Trust.T3 ||
            authClass == "validity" || source.hasCopyAction

        val reject = when {
            !t3GateOk -> "t3_gate"
            top.score < threshold -> "below_threshold"
            margin < 20 -> "margin"
            else -> "none"
        }
        return outcome(
            if (reject == "none") {
                OtpLogic.Result(top.cand.code)
            } else null,
            rule = top.rule,
            kwClass = if (top.kwStrong) "strong" else "weak",
            dist = top.dist,
            candCount = allCands.size,
            candLen = top.cand.code.length,
            grouped = top.cand.grouped || top.cand.gPrefix,
            negClass = firstNeg,
            authClass = authClass,
            score = top.score,
            margin = margin,
            rejectClass = reject
        )
    }
}
