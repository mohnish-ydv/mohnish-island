package com.mohnish.island

/**
 * India live-stage parsing + notification diagnostics (pure logic).
 *
 * Everything in this file is Android-free and JVM-testable: the
 * coordinator feeds notification title/text/package (and, for the
 * diagnostics, plain gate booleans) and gets structured data back.
 * No INTERNET, no logging, and no personal data is retained here:
 * OTP codes, phone numbers, emails and long digit runs are never
 * copied into card data, explanations or history entries.
 *
 * Abstain-first contract: when a notification is a promo, an OTP,
 * a payment event, or simply not a clear live stage, the parsers
 * return null (with a reason via the *WithReason / explanation
 * APIs) instead of guessing a card. The OTP and payment flows own
 * those notifications; this file never extracts their values.
 */

// ------------------------------------------------------------------
// Shared text guards
// ------------------------------------------------------------------

/** Sensitive / promo text guards shared by every parser below. */
object IndiaTextGuard {

    private val otpRe = Regex(
        """\botp\b|one[-\s]?time\s+(password|pin|code)|""" +
            """(verification|security|login|confirmation)\s+code|""" +
            """\bcode\s+is\s+\d{4,8}\b|""" +
            """share\s+(the\s+)?(pin|code)\b[^.]{0,24}\d{4,8}|""" +
            """\bpin\s*[:\-]?\s*\d{4,6}\b""",
        RegexOption.IGNORE_CASE
    )

    private val paymentRe = Regex(
        """payment\s+(successful|failed|pending|received|due|""" +
            """completed)|amount\s+(debited|credited)|""" +
            """\bdebited\b|\bcredited\b|refund\s+(initiated|""" +
            """processed|credited|issued)|money\s+(sent|received)|""" +
            """you\s+paid\b|paid\s+via\b|upi\s+transaction|""" +
            """transaction\s+(successful|failed|declined)|""" +
            """cashback\s+credited|wallet\s+credited|bill\s+paid|""" +
            """recharge\s+successful|collect\s+(cash|payment)\b""",
        RegexOption.IGNORE_CASE
    )

    private val promoMarkers = listOf(
        "% off", "percent off", "flat ₹", "flat rs", "coupon",
        "use code", "promo code", "limited time", "sale ends",
        "big sale", "mega sale", "discount", "cashback offer",
        "buy 1 get 1", "bogo", "order now", "shop now",
        "book now and save", "free delivery on orders",
        "craving", "hungry?", "don't miss", "dont miss",
        "offer ends", "offers for you", "exclusive offer",
        "price drop", "lowest price", "deal of the day",
        "save up to", "up to ₹", "up to rs", "win ₹", "win rs",
        "refer and earn", "invite friends"
    )

    /** True when the text carries an OTP / verification code. */
    fun isOtpLike(title: String, text: String): Boolean =
        otpRe.containsMatchIn("$title $text")

    /** True for a payment event (not a bare ₹ amount on an order). */
    fun isPaymentLike(title: String, text: String): Boolean =
        paymentRe.containsMatchIn("$title $text")

    fun isPromoLike(title: String, text: String): Boolean {
        val hay = "$title $text".lowercase()
        return promoMarkers.any { hay.contains(it) }
    }

    /**
     * Strip anything that must never reach a card, an explanation
     * or history: emails / UPI handles, phone numbers, grouped
     * card numbers and any long digit run (order ids, PNRs...).
     */
    fun redact(raw: String): String {
        var s = raw
        s = s.replace(
            Regex("""[\w.+-]+@[\w-]+\.[\w.]+"""), "•••")
        s = s.replace(
            Regex("""\b[\w.]{2,}@[a-zA-Z]{2,}\b"""), "•••")
        s = s.replace(
            Regex("""\b(?:\d[ -]?){13,19}\b"""), "•••")
        s = s.replace(
            Regex("""(?:\+91[\s-]?)?\b[6-9]\d{4}[\s-]?\d{5}\b"""),
            "•••")
        s = s.replace(Regex("""\b\d{10,}\b"""), "•••")
        return s.replace(Regex("""\s+"""), " ").trim()
    }
}

// ------------------------------------------------------------------
// India stage parser
// ------------------------------------------------------------------

object IndiaStageParser {

    enum class Provider(val label: String) {
        ZOMATO("Zomato"), SWIGGY("Swiggy"), BLINKIT("Blinkit"),
        ZEPTO("Zepto"), OLA("Ola"), UBER("Uber"),
        RAPIDO("Rapido"), AMAZON("Amazon"),
        FLIPKART("Flipkart"), MEESHO("Meesho"),
        TRAIN("Train"), METRO("Metro"), BUS("Bus"),
        TRANSIT("Transit")
    }

    enum class Category { FOOD, GROCERY, RIDE, PARCEL, TRANSIT }

    enum class Stage(val label: String) {
        CONFIRMED("Order confirmed"),
        PREPARING("Preparing"),
        PACKING("Packing"),
        PICKED_UP("Picked up"),
        ON_THE_WAY("On the way"),
        ARRIVING("Arriving"),
        DELIVERED("Delivered"),
        CANCELLED("Cancelled"),
        DRIVER_ASSIGNED("Driver assigned"),
        DRIVER_ARRIVING("Driver arriving"),
        DRIVER_WAITING("Driver waiting"),
        TRIP_STARTED("Trip started"),
        TRIP_COMPLETED("Trip completed"),
        SHIPPED("Shipped"),
        OUT_FOR_DELIVERY("Out for delivery"),
        DELIVERY_ATTEMPTED("Delivery attempted"),
        DEPARTING("Departing"),
        EN_ROUTE("On the way"),
        NEXT_STOP("Next stop"),
        DELAYED("Delayed"),
        PLATFORM_ANNOUNCED("Platform"),
        ARRIVED("Arrived")
    }

    enum class VehicleType { CAR, AUTO, BIKE, UNKNOWN }

    enum class Confidence { HIGH, MEDIUM }

    enum class AbstainReason {
        NONE, EMPTY, UNKNOWN_PROVIDER, NO_STAGE, AMBIGUOUS,
        PROMO, OTP, PAYMENT, OTHER_FLOW
    }

    data class Input(
        val packageName: String,
        val title: String,
        val text: String,
        val bigText: String = "",
        val subText: String = ""
    )

    /**
     * Structured stage card data. [detail] is redacted and
     * truncated; there is deliberately no OTP, order-id, driver
     * name or phone field. [signals] holds structure-only match
     * names (e.g. "stage:on_the_way", "eta", "plate") for the
     * Try-a-notification explanation — never user text.
     */
    data class Card(
        val provider: Provider,
        val category: Category,
        val stage: Stage,
        val stageIndex: Int,
        val stageCount: Int,
        val stageLabel: String,
        val headline: String,
        val detail: String,
        val etaMinutes: Int?,
        val etaClock: String?,
        val plate: String?,
        val vehicleType: VehicleType,
        val vehicleLabel: String?,
        val waitingMinutes: Int?,
        val nextStop: String?,
        val platform: String?,
        val delayMinutes: Int?,
        val lineName: String?,
        val trainNumber: String?,
        val destination: String?,
        val confidence: Confidence,
        val isTerminal: Boolean,
        val signals: List<String>,
        val dedupeKey: String
    ) {
        /** Live = stays until task end / dismiss (locked rule). */
        val isLive: Boolean get() = !isTerminal
    }

    data class Outcome(
        val card: Card?,
        val abstain: AbstainReason
    )

    // Exact packages for commercial apps: a look-alike package
    // must not earn a branded stage card. Transit is the one
    // exception (many state/city apps) and needs strong text.
    private val providerByPkg = mapOf(
        "com.application.zomato" to Provider.ZOMATO,
        "in.swiggy.android" to Provider.SWIGGY,
        "com.grofers.customerapp" to Provider.BLINKIT,
        "com.zeptoconsumerapp" to Provider.ZEPTO,
        "com.olacabs.customer" to Provider.OLA,
        "com.ubercab" to Provider.UBER,
        "com.rapido.passenger" to Provider.RAPIDO,
        "in.amazon.mshop.android.shopping" to Provider.AMAZON,
        "com.amazon.mshop.android.shopping" to Provider.AMAZON,
        "com.flipkart.android" to Provider.FLIPKART,
        "com.meesho.supply" to Provider.MEESHO
    )

    private val transitPkgSegments = setOf(
        "irctc", "dmrc", "metro", "rail", "railway", "bmtc",
        "msrtc", "ksrtc", "apsrtc", "tsrtc", "best", "ntes"
    )

    // Flows that own their notifications outright.
    private val otherFlowPkgs = setOf(
        "com.google.android.apps.maps"
    )

    fun parse(input: Input): Card? = parseWithReason(input).card

    fun parse(
        packageName: String, title: String, text: String
    ): Card? = parse(Input(packageName, title, text))

    fun parseWithReason(input: Input): Outcome {
        val pkg = input.packageName.trim().lowercase()
        val title = input.title.trim()
        val body = listOf(input.text, input.bigText, input.subText)
            .map { it.trim() }.filter { it.isNotEmpty() }
            .distinct().joinToString(" · ")
        if (title.isEmpty() && body.isEmpty()) {
            return Outcome(null, AbstainReason.EMPTY)
        }
        if (pkg in otherFlowPkgs) {
            return Outcome(null, AbstainReason.OTHER_FLOW)
        }
        // OTP / payment always win: their cards own the pill and
        // no code or amount may leak into a stage card.
        if (IndiaTextGuard.isOtpLike(title, body)) {
            return Outcome(null, AbstainReason.OTP)
        }
        if (IndiaTextGuard.isPaymentLike(title, body)) {
            return Outcome(null, AbstainReason.PAYMENT)
        }

        val hay = "$title $body".lowercase()
        val known = providerByPkg[pkg]
        val transitPkg = pkg.split('.')
            .any { it in transitPkgSegments }
        val provider = known ?: when {
            transitPkg || hasStrongTransitText(hay) ->
                transitMode(hay)
            else -> null
        } ?: return Outcome(null, AbstainReason.UNKNOWN_PROVIDER)

        val category = categoryOf(provider)
        val hit = when (category) {
            Category.FOOD, Category.GROCERY ->
                foodStage(hay, category)
            Category.RIDE -> rideStage(hay)
            Category.PARCEL -> parcelStage(hay)
            Category.TRANSIT -> transitStage(hay)
        }
        if (hit == null) {
            val reason = when {
                IndiaTextGuard.isPromoLike(title, body) ->
                    AbstainReason.PROMO
                category == Category.TRANSIT &&
                    !hasStrongTransitText(hay) ->
                    AbstainReason.NO_STAGE
                else -> AbstainReason.NO_STAGE
            }
            return Outcome(null, reason)
        }
        if (hit.ambiguous) {
            return Outcome(null, AbstainReason.AMBIGUOUS)
        }
        // A promo tail cannot kill a strong live stage ("on the
        // way — 50% off your next order"), but promo + only a
        // weak stage is marketing, not a live order.
        if (IndiaTextGuard.isPromoLike(title, body) && !hit.strong) {
            return Outcome(null, AbstainReason.PROMO)
        }

        val signals = mutableListOf("stage:" +
            hit.stage.name.lowercase())
        val eta = etaMinutes(hay).also {
            if (it != null) signals += "eta"
        }
        val etaClock = etaClock(hay).also {
            if (it != null) signals += "eta_clock"
        }
        val plate = if (category == Category.RIDE ||
            category == Category.TRANSIT
        ) plateOf("$title $body").also {
            if (it != null) signals += "plate"
        } else null
        val waiting = if (hit.stage == Stage.DRIVER_WAITING) {
            waitingMinutes(hay).also {
                if (it != null) signals += "waiting"
            }
        } else null
        val transit = if (category == Category.TRANSIT) {
            transitFields(title, body, hay, signals)
        } else TransitFields()
        if (category == Category.TRANSIT &&
            transit.isEmpty() && hit.stage in setOf(
                Stage.DELAYED, Stage.PLATFORM_ANNOUNCED,
                Stage.NEXT_STOP
            ) && !hit.strong
        ) {
            return Outcome(null, AbstainReason.NO_STAGE)
        }

        val (index, count) = stagePosition(category, hit.stage)
        val label = stageLabel(provider, hit.stage)
        val vehicle = vehicleOf(hay)
        if (vehicle.second != null) signals += "vehicle"
        val detail = IndiaTextGuard.redact(
            body.ifEmpty { title }).take(90)
        val headline = headline(
            label, eta, etaClock, plate, waiting, transit,
            hit.stage)
        val terminal = hit.stage in setOf(
            Stage.DELIVERED, Stage.CANCELLED,
            Stage.TRIP_COMPLETED, Stage.ARRIVED)
        val confidence = when {
            known != null && hit.strong -> Confidence.HIGH
            known != null -> Confidence.MEDIUM
            hit.strong -> Confidence.MEDIUM
            else -> Confidence.MEDIUM
        }
        return Outcome(
            Card(
                provider = provider,
                category = category,
                stage = hit.stage,
                stageIndex = index,
                stageCount = count,
                stageLabel = label,
                headline = headline,
                detail = detail,
                etaMinutes = eta,
                etaClock = etaClock,
                plate = plate,
                vehicleType = vehicle.first,
                vehicleLabel = vehicle.second,
                waitingMinutes = waiting,
                nextStop = transit.nextStop,
                platform = transit.platform,
                delayMinutes = transit.delayMinutes,
                lineName = transit.lineName,
                trainNumber = transit.trainNumber,
                destination = transit.destination,
                confidence = confidence,
                isTerminal = terminal,
                signals = signals.distinct(),
                dedupeKey = listOf(
                    provider.name, hit.stage.name,
                    plate ?: transit.nextStop?.lowercase() ?: "",
                    transit.platform ?: ""
                ).joinToString("|")
            ),
            AbstainReason.NONE
        )
    }

    // -- stage detection -------------------------------------------

    private data class Hit(
        val stage: Stage,
        val strong: Boolean,
        val ambiguous: Boolean = false
    )

    private fun has(hay: String, vararg phrases: String): Boolean =
        phrases.any { hay.contains(it) }

    private fun cancelled(hay: String): Boolean = has(
        hay, "order cancelled", "order canceled",
        "ride cancelled", "ride canceled", "trip cancelled",
        "booking cancelled", "has been cancelled",
        "has been canceled", "cancelled your order",
        "cancelled your ride", "order cancel ho gaya")

    private fun futureDelivery(hay: String): Boolean =
        Regex(
            """(will be|to be|expected to be|scheduled to be)\s+""" +
                """delivered|delivered\s+in\s+\d+\s*(min|minute)|""" +
                """delivery\s+(by|expected)|expected\s+delivery|""" +
                """arriving\s+(tomorrow|on\s+\w+day)"""
        ).containsMatchIn(hay)

    private fun foodStage(hay: String, cat: Category): Hit? {
        val delivered = has(
            hay, "order delivered", "delivered successfully",
            "has been delivered", "delivered to you",
            "pahunch gaya", "delivered. enjoy", "delivered!") &&
            !futureDelivery(hay) &&
            !hay.contains("not yet delivered") &&
            !hay.contains("not delivered")
        if (cancelled(hay) && delivered) {
            return Hit(Stage.CANCELLED, true, ambiguous = true)
        }
        if (cancelled(hay)) return Hit(Stage.CANCELLED, true)
        if (delivered) return Hit(Stage.DELIVERED, true)
        if (has(
                hay, "rider is nearby", "delivery partner is nearby",
                "arriving now", "reached your location",
                "reached your doorstep", "at your doorstep",
                "arriving in", "will arrive in", "pahunchne wala")
        ) return Hit(Stage.ARRIVING, true)
        if (has(
                hay, "on the way", "out for delivery",
                "raste mein", "rider is coming",
                "delivery partner is coming")
        ) return Hit(Stage.ON_THE_WAY, true)
        if (has(
                hay, "picked up", "pickedup", "collected your order",
                "order picked")
        ) return Hit(Stage.PICKED_UP, true)
        if (cat == Category.GROCERY && has(
                hay, "packing", "being packed", "pack ho raha")
        ) return Hit(Stage.PACKING, true)
        if (has(
                hay, "preparing", "being prepared",
                "restaurant is preparing", "taiyaar ho raha",
                "kitchen is preparing", "packing")
        ) return Hit(
            if (cat == Category.GROCERY) Stage.PACKING
            else Stage.PREPARING, true)
        if (has(
                hay, "order confirmed", "order placed",
                "order accepted", "confirmed your order",
                "order confirm ho gaya", "we have received your order",
                "order received")
        ) return Hit(Stage.CONFIRMED, false)
        return null
    }

    private fun rideStage(hay: String): Hit? {
        val completed = has(
            hay, "trip completed", "ride completed",
            "trip ended", "ride ended", "you have arrived",
            "reached your destination")
        if (cancelled(hay) && completed) {
            return Hit(Stage.CANCELLED, true, ambiguous = true)
        }
        if (cancelled(hay)) return Hit(Stage.CANCELLED, true)
        if (completed) return Hit(Stage.TRIP_COMPLETED, true)
        if (has(
                hay, "trip started", "ride started",
                "trip has started", "on your trip",
                "enjoy your ride")
        ) return Hit(Stage.TRIP_STARTED, true)
        if (has(
                hay, "driver is waiting", "captain is waiting",
                "waiting for you", "driver waiting",
                "waiting at the pickup", "waiting at pickup",
                "driver has arrived", "captain has arrived",
                "driver arrived", "your driver is here",
                "your captain is here")
        ) return Hit(Stage.DRIVER_WAITING, true)
        if (has(
                hay, "driver is arriving", "captain is arriving",
                "arriving in", "driver is on the way",
                "captain is on the way", "on the way to you",
                "min away", "mins away", "minutes away",
                "reaching your pickup", "nearby")
        ) return Hit(Stage.DRIVER_ARRIVING, true)
        if (has(
                hay, "driver assigned", "captain assigned",
                "cab assigned", "ride booked", "booking confirmed",
                "driver found", "captain found",
                "meet your driver", "meet at the pickup",
                "meet at pickup")
        ) return Hit(Stage.DRIVER_ASSIGNED, false)
        return null
    }

    private fun parcelStage(hay: String): Hit? {
        val delivered = has(
            hay, "delivered today", "has been delivered",
            "package delivered", "order delivered",
            "delivered successfully", "delivered to",
            "left at your doorstep", "handed to") &&
            !futureDelivery(hay) &&
            !hay.contains("not yet delivered")
        if (cancelled(hay) && delivered) {
            return Hit(Stage.CANCELLED, true, ambiguous = true)
        }
        if (cancelled(hay)) return Hit(Stage.CANCELLED, true)
        if (delivered) return Hit(Stage.DELIVERED, true)
        if (has(
                hay, "delivery attempted", "attempted delivery",
                "could not deliver", "unable to deliver",
                "delivery failed")
        ) return Hit(Stage.DELIVERY_ATTEMPTED, true)
        if (has(
                hay, "out for delivery", "arriving today",
                "will be delivered today", "delivery today",
                "arriving by", "on the way to you")
        ) return Hit(Stage.OUT_FOR_DELIVERY, true)
        if (has(
                hay, "shipped", "dispatched", "on the way",
                "arriving tomorrow", "arriving on",
                "will be delivered", "expected delivery",
                "left the facility", "arrived at the facility",
                "arrived at facility", "reached the hub",
                "in transit")
        ) return Hit(Stage.SHIPPED, true)
        if (has(hay, "packed", "packing", "being packed")) {
            return Hit(Stage.PACKING, true)
        }
        if (has(
                hay, "order confirmed", "order placed",
                "ordered", "order received")
        ) return Hit(Stage.CONFIRMED, false)
        return null
    }

    private fun transitStage(hay: String): Hit? {
        if (has(
                hay, "arrived at destination",
                "reached destination", "journey completed",
                "trip completed")
        ) return Hit(Stage.ARRIVED, true)
        if (has(
                hay, "next station", "next stop", "next halt",
                "approaching", "arriving at", "now arriving")
        ) return Hit(Stage.NEXT_STOP, true)
        if (has(
                hay, "delayed", "running late", "is late by",
                "late by", "rescheduled", "services affected",
                "slow movement")
        ) return Hit(Stage.DELAYED, true)
        if (has(
                hay, "platform changed", "platform no",
                "platform number", "departing from platform",
                "will depart from platform", "boarding")
        ) return Hit(Stage.PLATFORM_ANNOUNCED, true)
        if (has(
                hay, "departed", "departing", "leaving",
                "train is running", "running on time",
                "en route", "on the way")
        ) return Hit(Stage.EN_ROUTE, true)
        if (Regex("""\bplatform\s*\d""").containsMatchIn(hay)) {
            return Hit(Stage.PLATFORM_ANNOUNCED, true)
        }
        return null
    }

    // -- field extraction ------------------------------------------

    private fun etaMinutes(hay: String): Int? {
        val patterns = listOf(
            Regex("""(?:arriving|reaching|eta|in|within)\s+""" +
                """(\d{1,3})\s*(?:min|mins|minutes)\b"""),
            Regex("""(\d{1,3})\s*(?:min|mins|minutes)\s+away\b"""),
            Regex("""(\d{1,3})\s*(?:min|mins|minutes)\s+left\b""")
        )
        for (re in patterns) {
            val v = re.find(hay)?.groupValues?.get(1)?.toIntOrNull()
            if (v != null && v in 0..600) return v
        }
        return null
    }

    private fun etaClock(hay: String): String? {
        val m = Regex(
            """(?:by|eta|at)\s+(\d{1,2}:\d{2})\s*(am|pm)\b""")
            .find(hay) ?: return null
        return m.groupValues[1] + " " +
            m.groupValues[2].uppercase()
    }

    private fun waitingMinutes(hay: String): Int? {
        val patterns = listOf(
            Regex("""waiting\s+(?:for|since)\s+(\d{1,3})\s*""" +
                """(?:min|mins|minutes)\b"""),
            Regex("""(\d{1,3})\s*(?:min|mins|minutes)\s+""" +
                """waiting\b"""),
            Regex("""wait\s+for\s+(\d{1,3})\s*""" +
                """(?:min|mins|minutes)\b""")
        )
        for (re in patterns) {
            val v = re.find(hay)?.groupValues?.get(1)?.toIntOrNull()
            if (v != null && v in 0..120) return v
        }
        return null
    }

    /**
     * Indian plate: SS DD L{1,3} DDDD (spaces/hyphens optional).
     * A bare 4-6 digit code can never match, so an OTP/PIN is
     * structurally unable to be mistaken for a plate.
     */
    fun plateOf(raw: String): String? {
        val m = Regex(
            """\b([A-Za-z]{2})[\s-]?(\d{1,2})[\s-]?""" +
                """([A-Za-z]{1,3})[\s-]?(\d{4})\b"""
        ).find(raw) ?: return null
        val plate = (m.groupValues[1] + m.groupValues[2] +
            m.groupValues[3] + m.groupValues[4]).uppercase()
        // Reject word-like false hits ("in 12 min 3456" style
        // fragments never reach here; this guards e.g. "TO 12
        // AB 3456" only when a plate/vehicle word is absent and
        // the state code is not a real RTO state prefix).
        return if (m.groupValues[1].uppercase() in stateCodes ||
            Regex(
                """(vehicle|car|bike|auto|cab|number plate|""" +
                    """plate|registration)""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(raw)
        ) plate else null
    }

    private val stateCodes = setOf(
        "AN", "AP", "AR", "AS", "BR", "CG", "CH", "DD", "DL",
        "DN", "GA", "GJ", "HP", "HR", "JH", "JK", "KA", "KL",
        "LA", "LD", "MH", "ML", "MN", "MP", "MZ", "NL", "OD",
        "OR", "PB", "PY", "RJ", "SK", "TN", "TR", "TS", "UK",
        "UP", "WB"
    )

    private val vehicleModels = listOf(
        "swift dzire", "dzire", "swift", "wagon r", "alto",
        "innova", "creta", "baleno", "i20", "i10", "amaze",
        "ertiga", "bolero", "scorpio", "nexon", "punch",
        "activa", "splendor", "pulsar", "apache", "access",
        "jupiter", "fascino", "shine", "unicorn"
    )

    private fun vehicleOf(hay: String): Pair<VehicleType, String?> {
        val model = vehicleModels.firstOrNull { hay.contains(it) }
            ?.split(" ")?.joinToString(" ") {
                it.replaceFirstChar { c -> c.uppercase() }
            }
        val type = when {
            has(hay, "auto rickshaw", "auto-rickshaw") ||
                Regex("""\bauto\b""").containsMatchIn(hay) ->
                VehicleType.AUTO
            has(hay, "bike", "motorcycle", "scooter", "activa",
                "splendor", "pulsar") -> VehicleType.BIKE
            has(hay, "cab", "car", "sedan", "hatchback", "suv",
                "mini", "prime", "go sedan") || model != null ->
                VehicleType.CAR
            else -> VehicleType.UNKNOWN
        }
        return type to model
    }

    private data class TransitFields(
        val nextStop: String? = null,
        val platform: String? = null,
        val delayMinutes: Int? = null,
        val lineName: String? = null,
        val trainNumber: String? = null,
        val destination: String? = null
    ) {
        fun isEmpty(): Boolean = nextStop == null &&
            platform == null && delayMinutes == null &&
            lineName == null && trainNumber == null
    }

    private fun cleanStop(raw: String): String? {
        val s = IndiaTextGuard.redact(raw)
            .trim(' ', '.', ',', ':', '-', '·')
            .take(40).trim()
        if (s.length < 2) return null
        if (s.lowercase() in setOf(
                "your", "the", "destination", "you", "station")
        ) return null
        return s
    }

    private fun transitFields(
        title: String, body: String, hay: String,
        signals: MutableList<String>
    ): TransitFields {
        val raw = "$title $body"
        val nextStop = listOf(
            Regex(
                """next\s+(?:station|stop|halt)\s*(?:is|:|-)?\s*""" +
                    """([A-Za-z][A-Za-z .'-]{1,40}?)(?:\.|,|·|$)""",
                RegexOption.IGNORE_CASE),
            Regex(
                """approaching\s+([A-Za-z][A-Za-z .'-]{1,40}?""" +
                    """)(?:\s+station|\s+stop|\.|,|·|$)""",
                RegexOption.IGNORE_CASE),
            Regex(
                """arriving\s+at\s+([A-Za-z][A-Za-z .'-]{1,40}?""" +
                    """)(?:\s+station|\s+stop|\.|,|·|$)""",
                RegexOption.IGNORE_CASE)
        ).firstNotNullOfOrNull { re ->
            re.find(raw)?.groupValues?.get(1)?.let { cleanStop(it) }
        }.also { if (it != null) signals += "next_stop" }

        val platform = listOf(
            Regex(
                """platform\s+(?:changed\s+to|no\.?|number)?\s*""" +
                    """[:#]?\s*(\d{1,2}[A-Za-z]?)\b""",
                RegexOption.IGNORE_CASE),
            Regex("""\bpf\s*[:#]?\s*(\d{1,2}[A-Za-z]?)\b""",
                RegexOption.IGNORE_CASE)
        ).firstNotNullOfOrNull { it.find(raw)?.groupValues?.get(1) }
            ?.uppercase()
            .also { if (it != null) signals += "platform" }

        val delay = delayMinutes(hay)
            .also { if (it != null) signals += "delay" }

        val line = listOf(
            Regex(
                """\b(Blue|Yellow|Red|Green|Violet|Magenta|""" +
                    """Pink|Orange|Purple|Aqua|Grey|Gray)\s+Line\b""",
                RegexOption.IGNORE_CASE),
            Regex(
                """\b(Western|Central|Harbour|Harbor|Airport\s+""" +
                    """Express|Main|Circular)\s+[Ll]ine\b"""),
            Regex("""\bLine\s+(\d{1,2})\b""")
        ).firstNotNullOfOrNull { re ->
            re.find(raw)?.let { m ->
                if (m.groupValues.size > 1 &&
                    m.value.startsWith("Line", true)
                ) "Line " + m.groupValues[1]
                else m.value.replace(
                    Regex("""\s+"""), " ")
                    .split(" ").joinToString(" ") {
                        it.lowercase()
                            .replaceFirstChar { c -> c.uppercase() }
                    }
            }
        }.also { if (it != null) signals += "line" }

        val train = Regex(
            """train\s+(?:no\.?|number)?\s*[:#]?\s*(\d{5})\b""",
            RegexOption.IGNORE_CASE
        ).find(raw)?.groupValues?.get(1)
            .also { if (it != null) signals += "train_number" }

        val destination = Regex(
            """(?:towards|bound\s+for|destination\s*:)\s+""" +
                """([A-Za-z][A-Za-z .'-]{1,40}?)(?:\.|,|·|$)""",
            RegexOption.IGNORE_CASE
        ).find(raw)?.groupValues?.get(1)?.let { cleanStop(it) }
            .also { if (it != null) signals += "destination" }

        return TransitFields(
            nextStop, platform, delay, line, train, destination)
    }

    private fun delayMinutes(hay: String): Int? {
        Regex(
            """(?:delayed|late|delay)\s+(?:by|of)?\s*""" +
                """(\d{1,2})\s*(?:hr|hrs|hour|hours)\s*""" +
                """(?:(\d{1,2})\s*(?:min|mins|minutes))?"""
        ).find(hay)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return null
            val min = m.groupValues[2].toIntOrNull() ?: 0
            return (h * 60 + min).takeIf { it in 1..1440 }
        }
        val v = Regex(
            """(?:delayed|late|delay|running)\s+(?:by|of)?\s*""" +
                """(\d{1,3})\s*(?:min|mins|minutes)\b"""
        ).find(hay)?.groupValues?.get(1)?.toIntOrNull()
        return v?.takeIf { it in 1..1440 }
    }

    private fun hasStrongTransitText(hay: String): Boolean {
        val mode = has(
            hay, "metro", "train", "platform", "next station",
            "next stop", "next halt")
        val concrete = Regex(
            """platform\s*\d|next\s+(station|stop|halt)|""" +
                """train\s+(no\.?|number)?\s*\d{5}|""" +
                """delayed\s+by\s+\d|running\s+\d+\s*min"""
        ).containsMatchIn(hay)
        return mode && concrete ||
            has(hay, "next station", "next stop") &&
            has(hay, "line", "metro", "bus", "train", "route")
    }

    private fun transitMode(hay: String): Provider = when {
        has(hay, "metro") ||
            (hay.contains("line") && hay.contains("station")) ->
            Provider.METRO
        has(hay, "train", "platform", "railway") ->
            Provider.TRAIN
        has(hay, "bus", "route") -> Provider.BUS
        else -> Provider.TRANSIT
    }

    private fun categoryOf(p: Provider): Category = when (p) {
        Provider.ZOMATO, Provider.SWIGGY -> Category.FOOD
        Provider.BLINKIT, Provider.ZEPTO -> Category.GROCERY
        Provider.OLA, Provider.UBER, Provider.RAPIDO ->
            Category.RIDE
        Provider.AMAZON, Provider.FLIPKART, Provider.MEESHO ->
            Category.PARCEL
        else -> Category.TRANSIT
    }

    private fun stagePosition(
        cat: Category, stage: Stage
    ): Pair<Int, Int> = when (cat) {
        Category.FOOD, Category.GROCERY -> when (stage) {
            Stage.CONFIRMED -> 0
            Stage.PREPARING, Stage.PACKING -> 1
            Stage.PICKED_UP -> 2
            Stage.ON_THE_WAY -> 3
            Stage.ARRIVING -> 4
            else -> 5 // delivered / cancelled
        } to 6
        Category.RIDE -> when (stage) {
            Stage.DRIVER_ASSIGNED -> 0
            Stage.DRIVER_ARRIVING -> 1
            Stage.DRIVER_WAITING -> 2
            Stage.TRIP_STARTED -> 3
            else -> 4 // completed / cancelled
        } to 5
        Category.PARCEL -> when (stage) {
            Stage.CONFIRMED -> 0
            Stage.PACKING -> 1
            Stage.SHIPPED -> 2
            Stage.OUT_FOR_DELIVERY,
            Stage.DELIVERY_ATTEMPTED -> 3
            else -> 4 // delivered / cancelled
        } to 5
        Category.TRANSIT -> when (stage) {
            Stage.PLATFORM_ANNOUNCED, Stage.DEPARTING -> 0
            Stage.DELAYED, Stage.EN_ROUTE -> 1
            Stage.NEXT_STOP, Stage.ARRIVING -> 2
            else -> 3 // arrived / cancelled
        } to 4
    }

    private fun stageLabel(p: Provider, stage: Stage): String =
        when {
            stage == Stage.PACKING &&
                p in setOf(Provider.BLINKIT, Provider.ZEPTO) ->
                "Packing your order"
            stage == Stage.DRIVER_WAITING &&
                p == Provider.RAPIDO -> "Captain waiting"
            stage == Stage.DRIVER_ARRIVING &&
                p == Provider.RAPIDO -> "Captain arriving"
            stage == Stage.DRIVER_ASSIGNED &&
                p == Provider.RAPIDO -> "Captain assigned"
            else -> stage.label
        }

    private fun headline(
        label: String, eta: Int?, etaClock: String?,
        plate: String?, waiting: Int?,
        transit: TransitFields, stage: Stage
    ): String {
        val parts = mutableListOf<String>()
        when {
            stage == Stage.NEXT_STOP && transit.nextStop != null ->
                parts += "Next stop: ${transit.nextStop}"
            stage == Stage.PLATFORM_ANNOUNCED &&
                transit.platform != null ->
                parts += "Platform ${transit.platform}"
            stage == Stage.DELAYED &&
                transit.delayMinutes != null ->
                parts += "Delayed ${transit.delayMinutes} min"
            else -> parts += label
        }
        if (stage != Stage.NEXT_STOP && transit.nextStop != null) {
            parts += "Next: ${transit.nextStop}"
        }
        if (stage != Stage.PLATFORM_ANNOUNCED &&
            transit.platform != null
        ) parts += "Platform ${transit.platform}"
        if (stage != Stage.DELAYED &&
            transit.delayMinutes != null
        ) parts += "Delayed ${transit.delayMinutes} min"
        transit.lineName?.let { parts += it }
        plate?.let { parts += it }
        when {
            waiting != null -> parts += "waiting $waiting min"
            eta != null -> parts += "$eta min"
            etaClock != null -> parts += "by $etaClock"
        }
        return parts.distinct().joinToString(" · ").take(80)
    }
}

// ------------------------------------------------------------------
// Download parser (text-only / browser broadening)
// ------------------------------------------------------------------

/**
 * Broadens download detection beyond progress extras: many
 * browsers and file apps post text-only progress ("45% ·
 * 12 MB / 27 MB · 1.2 MB/s") with no EXTRA_PROGRESS at all.
 * Still abstain-first: a bare "Download now" promo, a tap-to-
 * download prompt, or an OTP/payment notification never becomes
 * a download card.
 */
object DownloadTextParser {

    enum class State {
        DOWNLOADING, UPLOADING, PAUSED, QUEUED,
        COMPLETE, FAILED, CANCELLED
    }

    enum class SourceKind { BROWSER, APP, UNKNOWN }

    data class Input(
        val packageName: String,
        val title: String,
        val text: String,
        val bigText: String = "",
        /** Percent from progress extras when the app provides it. */
        val extrasPercent: Int? = null,
        val extrasIndeterminate: Boolean = false
    )

    data class Card(
        val state: State,
        val fileName: String?,
        /** Null = indeterminate / unknown; never guessed. */
        val percent: Int?,
        val indeterminate: Boolean,
        val bytesDoneText: String?,
        val bytesTotalText: String?,
        val speedText: String?,
        val etaText: String?,
        val sourceKind: SourceKind,
        val signals: List<String>,
        val dedupeKey: String
    ) {
        val isTerminal: Boolean get() = state in setOf(
            State.COMPLETE, State.FAILED, State.CANCELLED)
    }

    private val browserPkgs = setOf(
        "com.android.chrome", "com.chrome.beta",
        "org.mozilla.firefox", "org.mozilla.fenix",
        "com.microsoft.emmx", "com.brave.browser",
        "com.opera.browser", "com.opera.mini.native",
        "com.sec.android.app.sbrowser",
        "com.duckduckgo.mobile.android",
        "com.kiwibrowser.browser", "mark.via.gp",
        "com.UCMobile.intl", "org.chromium.chrome"
    )

    private val fileExtRe = Regex(
        """([\w .()\-]{1,80}\.(?:apk|pdf|zip|rar|7z|mp4|mkv|""" +
            """mp3|jpg|jpeg|png|gif|docx?|xlsx?|pptx?|epub|""" +
            """bin|iso|tar|gz))\b""",
        RegexOption.IGNORE_CASE
    )

    private val promoDownloadRe = Regex(
        """download\s+(our\s+app|now|the\s+app|and\s+(get|win|""" +
            """save))|tap\s+to\s+download|download\s+will|""" +
            """will\s+download|download\s+available|""" +
            """update\s+available""",
        RegexOption.IGNORE_CASE
    )

    fun parse(input: Input): Card? {
        val pkg = input.packageName.trim().lowercase()
        val title = input.title.trim()
        val body = listOf(input.text, input.bigText)
            .map { it.trim() }.filter { it.isNotEmpty() }
            .distinct().joinToString(" · ")
        if (title.isEmpty() && body.isEmpty()) return null
        if (IndiaTextGuard.isOtpLike(title, body)) return null
        if (IndiaTextGuard.isPaymentLike(title, body)) return null

        val raw = "$title $body"
        val hay = raw.lowercase()
        val browser = pkg in browserPkgs
        val source = when {
            browser -> SourceKind.BROWSER
            pkg.isNotEmpty() -> SourceKind.APP
            else -> SourceKind.UNKNOWN
        }

        val state = stateOf(hay) ?: return null
        val signals = mutableListOf("state:" +
            state.name.lowercase())
        if (browser) signals += "browser"

        val fileName = fileExtRe.find(raw)?.groupValues?.get(1)
            ?.trim()?.take(80)
            .also { if (it != null) signals += "file_name" }

        var percent = percentOf(hay)
            .also { if (it != null) signals += "percent_text" }
        if (percent == null && input.extrasPercent != null &&
            input.extrasPercent in 0..100
        ) {
            percent = input.extrasPercent
            signals += "percent_extras"
        }
        if (state == State.COMPLETE) percent = 100

        val bytes = bytesOf(raw)
        if (bytes != null) signals += "bytes"
        if (percent == null && bytes != null) {
            percent = bytesPercent(bytes)
            if (percent != null) signals += "percent_bytes"
        }
        val speed = Regex(
            """(\d+(?:\.\d+)?\s*(?:KB|MB|GB)/s)\b""",
            RegexOption.IGNORE_CASE
        ).find(raw)?.groupValues?.get(1)
            ?.replace(Regex("""\s+"""), " ")
            .also { if (it != null) signals += "speed" }
        val eta = Regex(
            """(\d{1,3})\s*(sec|secs|seconds|min|mins|minutes)""" +
                """\s+(left|remaining)\b""",
            RegexOption.IGNORE_CASE
        ).find(raw)?.let {
            it.groupValues[1] + " " +
                if (it.groupValues[2].startsWith("sec")) "sec left"
                else "min left"
        }.also { if (it != null) signals += "eta" }

        // Promo / prompt text with no real progress is not a
        // download, even though it says the word.
        val hasProgress = percent != null || bytes != null ||
            speed != null || input.extrasIndeterminate
        if (promoDownloadRe.containsMatchIn(raw) &&
            state != State.COMPLETE &&
            bytes == null && speed == null && fileName == null
        ) return null
        if (IndiaTextGuard.isPromoLike(title, body) &&
            !hasProgress
        ) return null

        val indeterminate = percent == null &&
            state in setOf(State.DOWNLOADING, State.UPLOADING,
                State.QUEUED)
        // Text-only indeterminate needs an anchor: a browser, a
        // file name, or the system's own indeterminate flag.
        // A random app saying "Downloading…" is not enough.
        if (indeterminate && !browser && fileName == null &&
            !input.extrasIndeterminate
        ) return null
        if (state in setOf(State.PAUSED, State.FAILED,
                State.CANCELLED) && !hasProgress &&
            fileName == null && !browser
        ) return null

        return Card(
            state = state,
            fileName = fileName,
            percent = percent,
            indeterminate = indeterminate,
            bytesDoneText = bytes?.first,
            bytesTotalText = bytes?.second,
            speedText = speed,
            etaText = eta,
            sourceKind = source,
            signals = signals.distinct(),
            dedupeKey = listOf(
                pkg, state.name,
                fileName?.lowercase() ?: "",
                percent?.toString() ?: "ind"
            ).joinToString("|")
        )
    }

    fun parse(
        packageName: String, title: String, text: String
    ): Card? = parse(Input(packageName, title, text))

    private fun stateOf(hay: String): State? = when {
        has(hay, "download complete", "download completed",
            "download finished", "finished downloading",
            "download successful", "successfully downloaded",
            "downloaded successfully", "saved to downloads",
            "saved in downloads", "download saved") ->
            State.COMPLETE
        has(hay, "download failed", "download error",
            "couldn't download", "could not download",
            "upload failed") -> State.FAILED
        has(hay, "download cancelled", "download canceled",
            "download stopped", "upload cancelled") ->
            State.CANCELLED
        has(hay, "download paused", "paused downloading",
            "upload paused") -> State.PAUSED
        has(hay, "download queued", "queued for download",
            "download pending", "waiting to download") ->
            State.QUEUED
        hay.contains("uploading") -> State.UPLOADING
        hay.contains("downloading") ||
            Regex("""\bdownload\b""").containsMatchIn(hay) &&
            (percentOf(hay) != null ||
                Regex("""\d+(?:\.\d+)?\s*(kb|mb|gb)\b""")
                    .containsMatchIn(hay)) -> State.DOWNLOADING
        else -> null
    }

    private fun has(hay: String, vararg phrases: String): Boolean =
        phrases.any { hay.contains(it) }

    private fun percentOf(hay: String): Int? {
        // "50% off" is a discount, never download progress.
        val v = Regex(
            """(\d{1,3})\s*(?:%(?!\s*off\b)|percent\b)""")
            .find(hay)?.groupValues?.get(1)?.toIntOrNull()
        return v?.takeIf { it in 0..100 }
    }

    /** "12.3 MB / 27 MB" or "12 MB of 50 MB" -> done to total. */
    private fun bytesOf(raw: String): Pair<String, String>? {
        val m = Regex(
            """(\d+(?:\.\d+)?)\s*(KB|MB|GB)\s*(?:/|of)\s*""" +
                """(\d+(?:\.\d+)?)\s*(KB|MB|GB)\b""",
            RegexOption.IGNORE_CASE
        ).find(raw) ?: return null
        val done = m.groupValues[1].toDoubleOrNull() ?: return null
        val total = m.groupValues[3].toDoubleOrNull() ?: return null
        val doneBytes = done * unit(m.groupValues[2])
        val totalBytes = total * unit(m.groupValues[4])
        if (totalBytes <= 0 || doneBytes < 0 ||
            doneBytes > totalBytes * 1.02
        ) return null
        return (trimNum(m.groupValues[1]) + " " +
            m.groupValues[2].uppercase()) to
            (trimNum(m.groupValues[3]) + " " +
                m.groupValues[4].uppercase())
    }

    private fun bytesPercent(
        bytes: Pair<String, String>
    ): Int? {
        fun value(s: String): Double? {
            val parts = s.split(" ")
            val n = parts.getOrNull(0)?.toDoubleOrNull()
                ?: return null
            return n * unit(parts.getOrNull(1) ?: return null)
        }
        val done = value(bytes.first) ?: return null
        val total = value(bytes.second) ?: return null
        if (total <= 0) return null
        return (done * 100 / total).toInt().coerceIn(0, 100)
    }

    private fun unit(u: String): Double = when (u.uppercase()) {
        "KB" -> 1_000.0
        "MB" -> 1_000_000.0
        "GB" -> 1_000_000_000.0
        else -> 1.0
    }

    private fun trimNum(s: String): String =
        if (s.contains('.')) s.trimEnd('0').trimEnd('.') else s
}

// ------------------------------------------------------------------
// Try-a-notification classifier explanation
// ------------------------------------------------------------------

/**
 * "Try a notification" preview logic: the user pastes/types a
 * sample, this explains in simple English what the island would
 * do with it and why. Reasons are signal-based only — the sample
 * text and any code/amount inside it are never echoed back.
 */
object TryNotificationLogic {

    enum class Verdict {
        INDIA_STAGE_CARD, DOWNLOAD_CARD, OTP_FLOW, PAYMENT_FLOW,
        PROMO_FILTERED, GENERIC_NOTIFICATION
    }

    data class Explanation(
        val verdict: Verdict,
        val title: String,
        val reasons: List<String>,
        val stageCard: IndiaStageParser.Card?,
        val downloadCard: DownloadTextParser.Card?,
        val abstain: IndiaStageParser.AbstainReason
    )

    fun explain(
        packageName: String, title: String, text: String,
        bigText: String = ""
    ): Explanation {
        if (IndiaTextGuard.isOtpLike(title, "$text $bigText")) {
            return Explanation(
                Verdict.OTP_FLOW,
                "OTP card would show",
                listOf(
                    "This looks like an OTP or verification code.",
                    "The OTP card handles it directly, so no " +
                        "stage card is made from it.",
                    "The code itself is never copied into a " +
                        "stage card or a log."),
                null, null, IndiaStageParser.AbstainReason.OTP)
        }
        if (IndiaTextGuard.isPaymentLike(title, "$text $bigText")) {
            return Explanation(
                Verdict.PAYMENT_FLOW,
                "Payment card would show",
                listOf(
                    "This looks like a payment update.",
                    "The payment card handles it, so no stage " +
                        "card is made from it."),
                null, null, IndiaStageParser.AbstainReason.PAYMENT)
        }

        val stage = IndiaStageParser.parseWithReason(
            IndiaStageParser.Input(
                packageName, title, text, bigText))
        stage.card?.let { card ->
            return Explanation(
                Verdict.INDIA_STAGE_CARD,
                "Live stage card would show",
                stageReasons(card),
                card, null, IndiaStageParser.AbstainReason.NONE)
        }

        DownloadTextParser.parse(
            DownloadTextParser.Input(
                packageName, title, text, bigText))?.let { dl ->
            val reasons = mutableListOf<String>()
            reasons += "This looks like a download update."
            dl.percent?.let {
                reasons += "Progress found in the text: $it%."
            }
            if (dl.indeterminate) {
                reasons += "No percent was given, so the card " +
                    "would show moving progress, not a fake %."
            }
            dl.fileName?.let { reasons += "File: $it." }
            if (dl.sourceKind ==
                DownloadTextParser.SourceKind.BROWSER
            ) {
                reasons += "Browser downloads often give " +
                    "progress only in text — that is handled."
            }
            return Explanation(
                Verdict.DOWNLOAD_CARD,
                "Download card would show",
                reasons, null, dl, stage.abstain)
        }

        return when (stage.abstain) {
            IndiaStageParser.AbstainReason.PROMO -> Explanation(
                Verdict.PROMO_FILTERED,
                "No card — this looks like a promotion",
                listOf(
                    "Offer or discount words were found and no " +
                        "clear live stage was present.",
                    "Promotions never become live stage cards."),
                null, null, stage.abstain)
            IndiaStageParser.AbstainReason.UNKNOWN_PROVIDER ->
                Explanation(
                    Verdict.GENERIC_NOTIFICATION,
                    "Normal notification card would show",
                    listOf(
                        "This app is not a known food, ride, " +
                            "parcel or transit app.",
                        "No live stage is guessed for unknown " +
                            "apps; it can still show as a normal " +
                            "notification if the app is allowed."),
                    null, null, stage.abstain)
            IndiaStageParser.AbstainReason.EMPTY -> Explanation(
                Verdict.GENERIC_NOTIFICATION,
                "Nothing to show",
                listOf("The sample has no title or text."),
                null, null, stage.abstain)
            else -> Explanation(
                Verdict.GENERIC_NOTIFICATION,
                "Normal notification card would show",
                listOf(
                    "The app is known, but no clear live stage " +
                        "was found in this text.",
                    "The island does not guess a stage; it can " +
                        "still show as a normal notification."),
                null, null, stage.abstain)
        }
    }

    private fun stageReasons(
        card: IndiaStageParser.Card
    ): List<String> {
        val reasons = mutableListOf<String>()
        reasons += "${card.provider.label} live update: " +
            "${card.stageLabel}."
        reasons += "Stage ${card.stageIndex + 1} of " +
            "${card.stageCount} on the progress steps."
        card.etaMinutes?.let {
            reasons += "Time left found: about $it min."
        }
        card.etaClock?.let { reasons += "Expected by $it." }
        card.plate?.let { reasons += "Vehicle number: $it." }
        card.waitingMinutes?.let {
            reasons += "Driver waiting time: $it min."
        }
        card.nextStop?.let { reasons += "Next stop: $it." }
        card.platform?.let { reasons += "Platform: $it." }
        card.delayMinutes?.let {
            reasons += "Delay found: $it min."
        }
        card.lineName?.let { reasons += "Line: $it." }
        if (card.isTerminal) {
            reasons += "This is the final stage, so the card " +
                "closes after the display time."
        } else {
            reasons += "This is a live stage, so it stays " +
                "until the task ends or you dismiss it."
        }
        return reasons
    }
}

// ------------------------------------------------------------------
// Why didn't it show?
// ------------------------------------------------------------------

/**
 * Pure gate diagnosis for "Why didn't it show?". The coordinator
 * reads the real prefs / permission / listener state and passes
 * plain booleans; this returns every blocker that applies, in
 * the order a user should fix them, with simple-English copy.
 * No state is read or written here.
 */
object WhyDidntShowLogic {

    enum class FilterDetail {
        NONE, LOW_IMPORTANCE, GROUP_SUMMARY, HOUSEKEEPING,
        PROMO, PROGRESS_FILTER, CATEGORY, OTHER
    }

    data class Gates(
        val masterEnabled: Boolean = true,
        val notificationAccessGranted: Boolean = true,
        val notificationAccessBound: Boolean = true,
        /** Advanced Protection limiting Accessibility (computed
         *  by the coordinator; AP-on alone is not limited). */
        val advancedProtectionLimited: Boolean = false,
        val accessibilityBound: Boolean = true,
        val perAppHidden: Boolean = false,
        val integrationEnabled: Boolean = true,
        val dndOn: Boolean = false,
        /** False when the user lets the island show through DND. */
        val dndBlocksIsland: Boolean = true,
        val duplicate: Boolean = false,
        val filtered: Boolean = false,
        val filterDetail: FilterDetail = FilterDetail.NONE,
        val keywordAutoDismissed: Boolean = false,
        val sessionHidden: Boolean = false,
        val staleRepost: Boolean = false,
        val ownNotification: Boolean = false
    )

    enum class Reason {
        MASTER_OFF, NO_NOTIFICATION_ACCESS,
        LISTENER_NOT_BOUND, AP_LIMITED,
        ACCESSIBILITY_NOT_BOUND, PER_APP_HIDDEN,
        INTEGRATION_OFF, KEYWORD_AUTO_DISMISS, SESSION_HIDDEN,
        DUPLICATE, DND, FILTERED, STALE_REPOST, OWN_APP,
        NO_BLOCKER
    }

    data class ReasonInfo(
        val reason: Reason,
        val title: String,
        val body: String,
        val action: String
    )

    data class Diagnosis(
        val wouldShow: Boolean,
        val primary: ReasonInfo,
        /** All blockers, fix-first order. Empty when wouldShow. */
        val blockers: List<ReasonInfo>
    )

    fun diagnose(gates: Gates): Diagnosis {
        val blockers = mutableListOf<ReasonInfo>()
        if (!gates.masterEnabled) blockers += info(
            Reason.MASTER_OFF, "Island is off",
            "The main switch is off, so nothing can show.",
            "Turn on the main switch on the Home page.")
        if (!gates.notificationAccessGranted) blockers += info(
            Reason.NO_NOTIFICATION_ACCESS,
            "Notification access is off",
            "Without notification access the island cannot " +
                "see this notification at all.",
            "Allow notification access for Mohnish Island " +
                "in system Settings.")
        if (gates.notificationAccessGranted &&
            !gates.notificationAccessBound
        ) blockers += info(
            Reason.LISTENER_NOT_BOUND,
            "Notification access is granted but not running",
            "Access is allowed, but the system has not " +
                "connected it. Some phones stop it after a " +
                "restart or battery cleanup.",
            "Turn notification access off and on once, " +
                "then send a test notification.")
        if (gates.advancedProtectionLimited) blockers += info(
            Reason.AP_LIMITED,
            "Advanced Protection is limiting the island",
            "Advanced Protection is stopping Accessibility, " +
                "so features that need it cannot work. " +
                "Turning Accessibility off and on will not " +
                "fix this while it stays on.",
            "If you want these features, turn off Advanced " +
                "Protection in system Settings. That is your " +
                "choice; the island never changes it for you.")
        if (!gates.accessibilityBound &&
            !gates.advancedProtectionLimited
        ) blockers += info(
            Reason.ACCESSIBILITY_NOT_BOUND,
            "Accessibility is not running",
            "Features that need Accessibility cannot work " +
                "until it connects again.",
            "Turn Accessibility for Mohnish Island off and " +
                "on once in system Settings.")
        if (gates.perAppHidden) blockers += info(
            Reason.PER_APP_HIDDEN, "This app is hidden",
            "You hid this app from the island, so its " +
                "notifications are skipped on purpose.",
            "Remove this app from the hidden list to see " +
                "its notifications again.")
        if (!gates.integrationEnabled) blockers += info(
            Reason.INTEGRATION_OFF, "This feature is off",
            "The feature for this kind of card is turned off.",
            "Turn this feature on in Features.")
        if (gates.keywordAutoDismissed) blockers += info(
            Reason.KEYWORD_AUTO_DISMISS,
            "Your keyword rule dismissed it",
            "This notification matched a keyword you asked " +
                "the island to auto-dismiss.",
            "Edit or remove that keyword rule if this was " +
                "not wanted.")
        if (gates.sessionHidden) blockers += info(
            Reason.SESSION_HIDDEN, "You dismissed it",
            "You swiped this card away, so the same update " +
                "does not come back. A new update from the " +
                "app can show again.",
            "Nothing to fix. Wait for the next real update.")
        if (gates.duplicate) blockers += info(
            Reason.DUPLICATE, "Already showing",
            "The same notification was sent again with no " +
                "change, so the island kept the first card " +
                "instead of showing a second one.",
            "Nothing to fix — check the card already on " +
                "the island.")
        if (gates.dndOn && gates.dndBlocksIsland) blockers += info(
            Reason.DND, "Do Not Disturb is on",
            "Do Not Disturb is on and the island is set to " +
                "stay quiet during it.",
            "Turn off Do Not Disturb, or allow the island " +
                "to show during Do Not Disturb.")
        if (gates.filtered) blockers += filteredInfo(gates)
        if (gates.staleRepost) blockers += info(
            Reason.STALE_REPOST, "Old notification",
            "This was an old notification sent again, not a " +
                "new one, so it was not shown as new.",
            "Nothing to fix. New notifications will show.")
        if (gates.ownNotification) blockers += info(
            Reason.OWN_APP, "Island's own notification",
            "This notification came from Mohnish Island " +
                "itself, so it is never shown on the island.",
            "Nothing to fix.")

        val noBlocker = info(
            Reason.NO_BLOCKER, "No blocker found",
            "Every check passed, so this should have shown. " +
                "If it still did not, the app may not have " +
                "posted a notification at all.",
            "Send a test notification. If that shows, check " +
                "the other app's own notification settings.")
        return Diagnosis(
            wouldShow = blockers.isEmpty(),
            primary = blockers.firstOrNull() ?: noBlocker,
            blockers = blockers
        )
    }

    private fun filteredInfo(gates: Gates): ReasonInfo {
        val body = when (gates.filterDetail) {
            FilterDetail.LOW_IMPORTANCE ->
                "The app posted this as a silent, low-importance " +
                    "notification, so it was filtered out."
            FilterDetail.GROUP_SUMMARY ->
                "This was only a group summary. The real " +
                    "notifications inside the group are the " +
                    "ones that can show."
            FilterDetail.HOUSEKEEPING ->
                "This was background housekeeping (sync, VPN, " +
                    "backup or similar), not something to show."
            FilterDetail.PROMO ->
                "This looked like a promotion, so no live " +
                    "card was made from it."
            FilterDetail.PROGRESS_FILTER ->
                "Progress cards are filtered for this app in " +
                    "your progress filter settings."
            FilterDetail.CATEGORY ->
                "This kind of notification is handled by " +
                    "another card or filtered by category."
            else ->
                "This notification matched a filter, so it " +
                    "was skipped on purpose."
        }
        return info(
            Reason.FILTERED, "Filtered out", body,
            "Check the filter settings if you want this " +
                "kind of notification to show.")
    }

    private fun info(
        reason: Reason, title: String, body: String,
        action: String
    ): ReasonInfo = ReasonInfo(reason, title, body, action)
}
// Notification history + keyword auto-dismiss: REMOVED per owner 2026-12-27.
