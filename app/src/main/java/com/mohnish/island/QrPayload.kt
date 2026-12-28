package com.mohnish.island

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// ------------------------------------------------------------------
// QR payload types (shared by the Toolbox QR scanner and
// Screen Sense QR hits).
//
// A scanned code is never dumped as raw text when it is a
// known type: contact (vCard / MECARD / BIZCARD), Wi-Fi,
// email, SMS, phone, geo, calendar event, UPI and links each
// parse into a titled card with one primary action, exactly
// like the phone's own scanner. Parsing is pure (unit-tested);
// [QrPayloadIntents] turns a payload into the platform intent
// (add-contact / join-Wi-Fi / compose / dial / maps /
// add-event / open). UPI keeps its dedicated preview card
// (UpiLogic); here it is only classified.
// ------------------------------------------------------------------

enum class QrKind(val label: String, val primaryLabel: String?) {
    CONTACT("Contact", "Add contact"),
    WIFI("Wi-Fi", "Join Wi-Fi"),
    EMAIL("Email", "Mail"),
    SMS("Message", "Message"),
    PHONE("Phone", "Call"),
    GEO("Location", "Maps"),
    CALENDAR("Event", "Add event"),
    UPI("UPI payment", "Pay"),
    LINK("Link", "Open"),
    PRODUCT("Product", "Search"),
    CRYPTO("Wallet", "Open wallet"),
    AUTH("Authenticator", "Add account"),
    APP("App", "Open store"),
    MESSAGING("Chat", "Chat"),
    PAYMENT("Payment", "Copy"),
    ID_CARD("ID card", null),
    BOARDING("Boarding pass", "Search"),
    TEXT("Text", null)
}

sealed interface QrPayload {
    val raw: String
    val kind: QrKind
    /** Card headline — name / SSID / address / host… */
    val title: String
    /** Up to 3 quiet detail lines under the title. */
    val details: List<String>
    /** What Copy puts on the clipboard (never raw vCard). */
    val copyText: String
    val primaryLabel: String? get() = kind.primaryLabel
    /** What Save-to-history stores (readable, not truncated raw). */
    val saveText: String get() = copyText
}

data class ContactPayload(
    override val raw: String,
    val name: String?,
    val phones: List<String>,
    val emails: List<String>,
    val org: String?,
    val jobTitle: String?,
    val address: String?,
    val url: String?,
    val note: String?
) : QrPayload {
    override val kind get() = QrKind.CONTACT
    override val title get() = name ?: phones.firstOrNull()
        ?: emails.firstOrNull() ?: "Contact"
    override val details get() = listOfNotNull(
        phones.firstOrNull()?.takeIf { it != title },
        emails.firstOrNull()?.takeIf { it != title },
        listOfNotNull(jobTitle, org).joinToString(" · ")
            .takeIf { it.isNotBlank() },
        address
    ).take(3)
    override val copyText get() = listOfNotNull(
        name, phones.joinToString("\n").takeIf { it.isNotBlank() },
        emails.joinToString("\n").takeIf { it.isNotBlank() },
        org, address, url
    ).joinToString("\n")
}

data class WifiPayload(
    override val raw: String,
    val ssid: String,
    val password: String?,
    /** Raw T: value — WPA / WPA3 / WEP / nopass / WPA2-EAP… */
    val security: String,
    val hidden: Boolean
) : QrPayload {
    override val kind get() = QrKind.WIFI
    override val title get() = ssid
    val isOpen: Boolean get() =
        security.isBlank() || security.equals("nopass", true) ||
            security.equals("open", true)
    val isWpa3: Boolean get() =
        security.contains("WPA3", true) ||
            security.equals("SAE", true)
    val isWpa: Boolean get() =
        security.contains("WPA", true) && !isEnterprise
    val isEnterprise: Boolean get() =
        security.contains("EAP", true)
    /**
     * True when Android's add-network flow can join directly
     * (open or WPA2/WPA3 passphrase). WEP and enterprise
     * networks have no suggestion API — those fall back to
     * copy-password + Wi-Fi settings, honestly labelled.
     */
    val joinable: Boolean get() = isOpen ||
        ((isWpa || isWpa3) && (password?.length ?: 0) >= 8)
    override val primaryLabel: String
        get() = if (joinable) "Join Wi-Fi" else "Wi-Fi settings"
    override val details get() = listOfNotNull(
        when {
            isOpen -> "Open network"
            isEnterprise -> "Enterprise network"
            else -> security.uppercase(Locale.ROOT) + " network"
        } + if (hidden) " · Hidden" else "",
        if (password.isNullOrEmpty()) null
        else "Password hidden · Copy copies it"
    )
    override val copyText get() = password ?: ssid
    override val saveText get() = "Wi-Fi · $ssid"
}

data class EmailPayload(
    override val raw: String,
    val addresses: List<String>,
    val subject: String?,
    val body: String?,
    val cc: List<String> = emptyList(),
    val bcc: List<String> = emptyList()
) : QrPayload {
    override val kind get() = QrKind.EMAIL
    override val title get() = addresses.firstOrNull() ?: "Email"
    override val details get() = listOfNotNull(
        addresses.drop(1).joinToString(", ")
            .takeIf { it.isNotBlank() },
        subject?.takeIf { it.isNotBlank() },
        body?.replace('\n', ' ')?.takeIf { it.isNotBlank() }
    ).take(3)
    override val copyText get() = addresses.joinToString(", ")
}

data class SmsPayload(
    override val raw: String,
    val number: String,
    val body: String?
) : QrPayload {
    override val kind get() = QrKind.SMS
    override val title get() = number
    override val details get() =
        listOfNotNull(body?.takeIf { it.isNotBlank() })
    override val copyText get() = number
}

data class PhonePayload(
    override val raw: String,
    val number: String
) : QrPayload {
    override val kind get() = QrKind.PHONE
    override val title get() = number
    override val details get() = emptyList<String>()
    override val copyText get() = number
}

data class GeoPayload(
    override val raw: String,
    val lat: Double,
    val lng: Double,
    val label: String?
) : QrPayload {
    override val kind get() = QrKind.GEO
    val coords: String get() = String.format(
        Locale.US, "%.6f, %.6f", lat, lng)
    override val title get() = label ?: coords
    override val details get() =
        if (label == null) emptyList() else listOf(coords)
    override val copyText get() = label ?: coords
    /** Normalised geo: URI for the Maps intent. */
    val geoUri: String get() {
        val base = String.format(Locale.US, "geo:%.6f,%.6f", lat, lng)
        return if (label.isNullOrBlank()) base
        else base + "?q=" + QrPayloadLogic.percentEncode(label)
    }
}

data class CalendarPayload(
    override val raw: String,
    val eventTitle: String,
    val beginMs: Long?,
    val endMs: Long?,
    val allDay: Boolean,
    val timeZoneId: String?,
    val location: String?,
    val description: String?
) : QrPayload {
    override val kind get() = QrKind.CALENDAR
    override val title get() = eventTitle
    override val details get() = listOfNotNull(
        QrPayloadLogic.eventWhenLine(this),
        location?.takeIf { it.isNotBlank() }
    )
    override val copyText get() = listOfNotNull(
        eventTitle, QrPayloadLogic.eventWhenLine(this), location
    ).joinToString("\n")
}

data class LinkPayload(
    override val raw: String,
    val url: String,
    val host: String
) : QrPayload {
    override val kind get() = QrKind.LINK
    override val title get() = host
    override val details get() = listOf(url)
    override val copyText get() = url
}

data class UpiPayload(override val raw: String) : QrPayload {
    override val kind get() = QrKind.UPI
    override val title get() = "UPI payment"
    override val details get() = emptyList<String>()
    override val copyText get() = raw.trim()
}

/**
 * Generic smart card for plugin payload types (product,
 * crypto, authenticator, app, messaging, EPC/EMV payment,
 * ID card, boarding pass): titled card + one action, where
 * the action is a VIEW uri, a web search, or copy-only.
 */
data class SmartPayload(
    override val raw: String,
    override val kind: QrKind,
    override val title: String,
    override val details: List<String>,
    override val copyText: String,
    val actionUri: String? = null,
    val searchQuery: String? = null,
    val primaryOverride: String? = null,
    val hasPrimaryOverride: Boolean = false
) : QrPayload {
    override val primaryLabel: String?
        get() = if (hasPrimaryOverride) primaryOverride
            else kind.primaryLabel
}

data class TextPayload(override val raw: String) : QrPayload {
    override val kind get() = QrKind.TEXT
    override val title get() = raw.trim()
    override val details get() = emptyList<String>()
    override val copyText get() = raw.trim()
}

// ------------------------------------------------------------------
// Pure parser
// ------------------------------------------------------------------

object QrPayloadLogic {

    /**
     * Smart-plugin registry: each plugin claims a payload
     * type or returns null. Order matters — specific types
     * (contact, Wi-Fi, payment…) before generic link/text.
     * Adding a type = one plugin + one QrKind, no UI change:
     * every payload renders as the same titled action card.
     */
    fun interface QrPlugin {
        fun parse(raw: String): QrPayload?
    }

    private fun plugin(
        test: (String) -> Boolean,
        parse: (String) -> QrPayload?
    ) = QrPlugin { raw ->
        if (test(raw.lowercase(Locale.ROOT))) parse(raw) else null
    }

    val plugins: List<QrPlugin> = listOf(
        plugin({ it.startsWith("begin:vcard") }) { parseVCard(it) },
        plugin({ it.startsWith("mecard:") }) { parseMecard(it) },
        plugin({ it.startsWith("bizcard:") }) { parseBizcard(it) },
        plugin({ it.startsWith("wifi:") }) { parseWifi(it) },
        plugin({
            it.startsWith("begin:vevent") ||
                it.startsWith("begin:vcalendar")
        }) { parseCalendar(it) },
        plugin({ it.startsWith("upi://") }) { UpiPayload(it) },
        plugin({ it.startsWith("otpauth://") }) { parseAuth(it) },
        plugin({ it.startsWith("mailto:") ||
            it.startsWith("matmsg:") }) { parseEmail(it) },
        plugin({ it.startsWith("smsto:") ||
            it.startsWith("sms:") ||
            it.startsWith("mmsto:") }) { parseSms(it) },
        plugin({ it.startsWith("tel:") }) { parsePhone(it) },
        plugin({ it.startsWith("geo:") }) { parseGeo(it) },
        QrPlugin { parseMessaging(it) },
        QrPlugin { parseAppLink(it) },
        QrPlugin { parseCrypto(it) },
        QrPlugin { parseEpcPayment(it) },
        QrPlugin { parseEmvPayment(it) },
        QrPlugin { parseIdCard(it) },
        QrPlugin { parseBoardingPass(it) },
        QrPlugin { parseProduct(it) },
        QrPlugin { parseLink(it) },
        QrPlugin { raw ->
            if (EMAIL_REGEX.matches(raw)) {
                EmailPayload(raw, listOf(raw), null, null)
            } else null
        }
    )

    fun parse(rawInput: String): QrPayload {
        val raw = rawInput.trimStart('\uFEFF').trim()
        for (plugin in plugins) {
            plugin.parse(raw)?.let { return it }
        }
        return TextPayload(raw)
    }

    private val EMAIL_REGEX = Regex(
        "(?i)^[a-z0-9._%+-]+@[a-z0-9-]+(\\.[a-z0-9-]+)+$")

    // ---- contact: vCard ---------------------------------------

    fun parseVCard(raw: String): ContactPayload? {
        // Quoted-printable soft breaks first, then unfold
        // continuation lines (CRLF + space/tab).
        val unfolded = raw.replace("=\r\n", "").replace("=\n", "")
            .replace(Regex("\r?\n[ \t]"), "")
        var name: String? = null
        var structuredName: String? = null
        var org: String? = null
        var jobTitle: String? = null
        var address: String? = null
        var url: String? = null
        var note: String? = null
        val phones = mutableListOf<String>()
        val emails = mutableListOf<String>()
        for (line in unfolded.lines()) {
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val head = line.substring(0, colon)
            var value = line.substring(colon + 1).trim()
            val parts = head.split(';')
            // Strip group prefix: item1.TEL -> TEL
            val prop = parts[0].substringAfterLast('.')
                .uppercase(Locale.ROOT)
            val params = parts.drop(1).joinToString(";")
                .uppercase(Locale.ROOT)
            if (params.contains("QUOTED-PRINTABLE")) {
                value = decodeQuotedPrintable(value)
            }
            when (prop) {
                "FN" -> name = unescapeText(value)
                    .takeIf { it.isNotBlank() }
                "N" -> {
                    // Family;Given;Additional;Prefix;Suffix
                    val c = splitEscaped(value, ';')
                        .map { unescapeText(it).trim() }
                    structuredName = listOfNotNull(
                        c.getOrNull(3)?.takeIf { it.isNotBlank() },
                        c.getOrNull(1)?.takeIf { it.isNotBlank() },
                        c.getOrNull(2)?.takeIf { it.isNotBlank() },
                        c.getOrNull(0)?.takeIf { it.isNotBlank() }
                    ).joinToString(" ").takeIf { it.isNotBlank() }
                }
                "TEL" -> cleanTelValue(value)?.let {
                    if (it !in phones) phones += it
                }
                "EMAIL" -> unescapeText(value)
                    .takeIf { it.contains('@') }?.let {
                        if (it !in emails) emails += it
                    }
                "ORG" -> org = splitEscaped(value, ';')
                    .map { unescapeText(it).trim() }
                    .filter { it.isNotBlank() }
                    .joinToString(" · ").takeIf { it.isNotBlank() }
                "TITLE" -> jobTitle = unescapeText(value)
                    .takeIf { it.isNotBlank() }
                "ADR" -> address = splitEscaped(value, ';')
                    .map { unescapeText(it).trim() }
                    .filter { it.isNotBlank() }
                    .joinToString(", ").takeIf { it.isNotBlank() }
                "URL" -> url = value.takeIf { it.isNotBlank() }
                "NOTE" -> note = unescapeText(value)
                    .takeIf { it.isNotBlank() }
            }
        }
        val displayName = name ?: structuredName
        if (displayName == null && phones.isEmpty() &&
            emails.isEmpty()
        ) return null
        return ContactPayload(
            raw, displayName, phones, emails, org, jobTitle,
            address, url, note)
    }

    /** vCard TEL value: plain number or tel: URI (v4). */
    private fun cleanTelValue(value: String): String? {
        var v = value.trim()
        if (v.lowercase(Locale.ROOT).startsWith("tel:")) {
            v = v.substring(4)
            val ext = Regex("(?i);ext=([^;]+)").find(v)
                ?.groupValues?.get(1)
            v = v.substringBefore(';').trim()
            if (!ext.isNullOrBlank()) v = "$v ext $ext"
        }
        return v.takeIf { it.count { c -> c.isDigit() } >= 3 }
    }

    // ---- contact: MECARD / BIZCARD ----------------------------

    fun parseMecard(raw: String): ContactPayload? {
        val fields = keyedFields(raw.substring(7))
        var name: String? = null
        val phones = mutableListOf<String>()
        val emails = mutableListOf<String>()
        var org: String? = null
        var address: String? = null
        var url: String? = null
        var note: String? = null
        for ((key, value) in fields) {
            when (key) {
                // N:Last,First
                "N" -> name = value.split(',')
                    .map { it.trim() }.filter { it.isNotBlank() }
                    .reversed().joinToString(" ")
                    .takeIf { it.isNotBlank() }
                "TEL" -> cleanTelValue(value)?.let {
                    if (it !in phones) phones += it
                }
                "EMAIL" -> value.takeIf { it.contains('@') }
                    ?.let { if (it !in emails) emails += it }
                "ORG" -> org = value.takeIf { it.isNotBlank() }
                "ADR" -> address = value.replace(',', ' ')
                    .replace(Regex("\\s+"), " ").trim()
                    .takeIf { it.isNotBlank() }
                "URL" -> url = value.takeIf { it.isNotBlank() }
                "NOTE" -> note = value.takeIf { it.isNotBlank() }
            }
        }
        if (name == null && phones.isEmpty() && emails.isEmpty()) {
            return null
        }
        return ContactPayload(
            raw, name, phones, emails, org, null, address, url, note)
    }

    fun parseBizcard(raw: String): ContactPayload? {
        val fields = keyedFields(raw.substring(8))
        var name: String? = null
        val phones = mutableListOf<String>()
        val emails = mutableListOf<String>()
        var org: String? = null
        var address: String? = null
        for ((key, value) in fields) {
            when (key) {
                "N" -> name = value.takeIf { it.isNotBlank() }
                "T", "M" -> cleanTelValue(value)?.let {
                    if (it !in phones) phones += it
                }
                "E" -> value.takeIf { it.contains('@') }
                    ?.let { if (it !in emails) emails += it }
                "C" -> org = value.takeIf { it.isNotBlank() }
                "A" -> address = value.takeIf { it.isNotBlank() }
            }
        }
        if (name == null && phones.isEmpty() && emails.isEmpty()) {
            return null
        }
        return ContactPayload(
            raw, name, phones, emails, org, null, address, null, null)
    }

    /** `KEY:value;KEY:value;;` with backslash escapes. */
    private fun keyedFields(body: String): List<Pair<String, String>> =
        splitEscaped(body, ';').mapNotNull { token ->
            val colon = indexOfUnescaped(token, ':')
            if (colon <= 0) null
            else token.substring(0, colon).trim()
                .uppercase(Locale.ROOT) to
                unescapeField(token.substring(colon + 1)).trim()
        }

    // ---- Wi-Fi --------------------------------------------------

    fun parseWifi(raw: String): WifiPayload? {
        val fields = keyedFields(raw.substring(5)).toMap()
        val ssid = fields["S"]?.takeIf { it.isNotBlank() }
            ?: return null
        return WifiPayload(
            raw = raw,
            ssid = ssid,
            password = fields["P"]?.takeIf { it.isNotEmpty() },
            security = fields["T"] ?: "",
            hidden = fields["H"]?.equals("true", true) == true
        )
    }

    // ---- email --------------------------------------------------

    fun parseEmail(raw: String): EmailPayload? {
        val low = raw.lowercase(Locale.ROOT)
        if (low.startsWith("matmsg:")) {
            val fields = keyedFields(raw.substring(7)).toMap()
            val to = fields["TO"]?.takeIf { it.contains('@') }
                ?: return null
            return EmailPayload(
                raw, listOf(to),
                fields["SUB"]?.takeIf { it.isNotBlank() },
                fields["BODY"]?.takeIf { it.isNotBlank() })
        }
        val rest = raw.substring(7) // mailto:
        val addrPart = rest.substringBefore('?')
        val addresses = addrPart.split(',')
            .map { percentDecode(it.trim()) }
            .filter { it.contains('@') }
        if (addresses.isEmpty()) return null
        val query = parseQuery(rest.substringAfter('?', ""))
        fun list(key: String) = query[key]
            ?.split(',')?.map { it.trim() }
            ?.filter { it.contains('@') } ?: emptyList()
        return EmailPayload(
            raw, addresses,
            query["subject"]?.takeIf { it.isNotBlank() },
            query["body"]?.takeIf { it.isNotBlank() },
            list("cc"), list("bcc"))
    }

    // ---- SMS / phone --------------------------------------------

    fun parseSms(raw: String): SmsPayload? {
        val low = raw.lowercase(Locale.ROOT)
        val rest = when {
            low.startsWith("smsto:") -> raw.substring(6)
            low.startsWith("mmsto:") -> raw.substring(6)
            else -> raw.substring(4)
        }
        // Forms: number:body | number?body= | number&body=
        val queryAt = rest.indexOfFirst { it == '?' || it == '&' }
        var numberPart = rest
        var body: String? = null
        if (queryAt >= 0) {
            numberPart = rest.substring(0, queryAt)
            body = parseQuery(
                rest.substring(queryAt + 1).replace('&', '&')
            )["body"]
        }
        val colon = numberPart.indexOf(':')
        if (colon >= 0) {
            if (body == null) {
                body = numberPart.substring(colon + 1)
            }
            numberPart = numberPart.substring(0, colon)
        }
        val number = percentDecode(numberPart.trim())
        if (number.count { it.isDigit() } < 3 &&
            number.isBlank()
        ) return null
        if (number.isBlank()) return null
        return SmsPayload(
            raw, number, body?.takeIf { it.isNotBlank() })
    }

    fun parsePhone(raw: String): PhonePayload? {
        val number = cleanTelValue(raw.substring(4)) ?: return null
        return PhonePayload(raw, number)
    }

    // ---- geo ------------------------------------------------------

    fun parseGeo(raw: String): GeoPayload? {
        val rest = raw.substring(4)
        val coordPart = rest.substringBefore('?')
            .substringBefore(';')
        val bits = coordPart.split(',')
        if (bits.size < 2) return null
        val lat = bits[0].trim().toDoubleOrNull() ?: return null
        val lng = bits[1].trim().toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) {
            return null
        }
        var label: String? = null
        val query = parseQuery(rest.substringAfter('?', ""))
        query["q"]?.takeIf { it.isNotBlank() }?.let { q ->
            // q=lat,lng(Label) google style, or plain label.
            val paren = Regex("\\(([^)]+)\\)\\s*$").find(q)
            label = paren?.groupValues?.get(1)?.trim()
                ?: q.takeIf {
                    // A bare "lat,lng" query is not a label.
                    !Regex("^-?[0-9.]+\\s*,\\s*-?[0-9.]+$")
                        .matches(it.trim())
                }?.trim()
        }
        return GeoPayload(raw, lat, lng, label)
    }

    // ---- calendar -------------------------------------------------

    fun parseCalendar(raw: String): CalendarPayload? {
        val unfolded = raw.replace(Regex("\r?\n[ \t]"), "")
        var title: String? = null
        var begin: Pair<Long, Boolean>? = null // ms, allDay
        var end: Pair<Long, Boolean>? = null
        var tzId: String? = null
        var location: String? = null
        var description: String? = null
        var durationMs: Long? = null
        var inEvent = false
        for (line in unfolded.lines()) {
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val head = line.substring(0, colon)
            val value = line.substring(colon + 1).trim()
            val parts = head.split(';')
            val prop = parts[0].substringAfterLast('.')
                .uppercase(Locale.ROOT)
            val params = parts.drop(1)
            when (prop) {
                "BEGIN" -> if (value.equals("VEVENT", true)) {
                    inEvent = true
                }
                "END" -> if (value.equals("VEVENT", true)) {
                    inEvent = false
                }
                "SUMMARY" -> if (inEvent || title == null) {
                    title = unescapeText(value)
                        .takeIf { it.isNotBlank() }
                }
                "DTSTART", "DTEND" -> {
                    val tz = params.firstNotNullOfOrNull { p ->
                        if (p.startsWith("TZID=", true)) {
                            p.substring(5).trim('"')
                        } else null
                    }
                    if (tz != null &&
                        tz in TimeZone.getAvailableIDs()
                    ) tzId = tz
                    val parsed = parseIcalDate(value, tzId)
                    if (prop == "DTSTART") begin = parsed
                    else end = parsed
                }
                "DURATION" -> durationMs = parseDuration(value)
                "LOCATION" -> location = unescapeText(value)
                    .takeIf { it.isNotBlank() }
                "DESCRIPTION" -> description = unescapeText(value)
                    .takeIf { it.isNotBlank() }
            }
        }
        val eventTitle = title ?: return null
        val allDay = begin?.second == true
        val beginMs = begin?.first
        var endMs = end?.first
        if (endMs == null && beginMs != null) {
            endMs = beginMs + (durationMs
                ?: if (allDay) 24 * 60 * 60 * 1000L
                else 60 * 60 * 1000L)
        }
        return CalendarPayload(
            raw, eventTitle, beginMs, endMs, allDay, tzId,
            location, description)
    }

    /**
     * iCal date/time -> (epochMs, allDay).
     * 20261227 (all-day) · 20261227T180000 (floating, [tzId]
     * or device zone) · 20261227T180000Z (UTC).
     */
    fun parseIcalDate(
        value: String, tzId: String?
    ): Pair<Long, Boolean>? {
        val v = value.trim()
        val dateOnly = Regex("^(\\d{4})(\\d{2})(\\d{2})$")
            .matchEntire(v)
        if (dateOnly != null) {
            val (y, mo, d) = dateOnly.destructured
            val cal = Calendar.getInstance(
                TimeZone.getTimeZone("UTC"))
            cal.clear()
            cal.set(y.toInt(), mo.toInt() - 1, d.toInt())
            return cal.timeInMillis to true
        }
        val dt = Regex(
            "^(\\d{4})(\\d{2})(\\d{2})T(\\d{2})(\\d{2})(\\d{2})?(Z)?$")
            .matchEntire(v) ?: return null
        val g = dt.groupValues
        val zone = when {
            g[7] == "Z" -> TimeZone.getTimeZone("UTC")
            tzId != null -> TimeZone.getTimeZone(tzId)
            else -> TimeZone.getDefault()
        }
        val cal = Calendar.getInstance(zone)
        cal.clear()
        cal.set(
            g[1].toInt(), g[2].toInt() - 1, g[3].toInt(),
            g[4].toInt(), g[5].toInt(),
            g[6].toIntOrNull() ?: 0)
        return cal.timeInMillis to false
    }

    /** ISO-8601 duration: P1W, P2D, PT1H30M, P1DT2H… */
    fun parseDuration(value: String): Long? {
        val m = Regex(
            "^P(?:(\\d+)W)?(?:(\\d+)D)?" +
                "(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?$")
            .matchEntire(value.trim().uppercase(Locale.ROOT))
            ?: return null
        val g = m.groupValues
        fun n(i: Int) = g[i].toLongOrNull() ?: 0L
        val ms = (((n(1) * 7 + n(2)) * 24 + n(3)) * 60 +
            n(4)) * 60_000L + n(5) * 1000L
        return ms.takeIf { it > 0 }
    }

    /** "Sun, 27 Dec 2026 · 6:00–7:00 pm" style detail line. */
    fun eventWhenLine(
        event: CalendarPayload,
        zone: TimeZone = TimeZone.getDefault()
    ): String? {
        val begin = event.beginMs ?: return null
        if (event.allDay) {
            val fmt = SimpleDateFormat(
                "EEE, d MMM yyyy", Locale.ENGLISH).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val end = event.endMs
            // All-day DTEND is exclusive: show last day.
            return if (end != null &&
                end - begin > 24 * 60 * 60 * 1000L
            ) {
                fmt.format(Date(begin)) + " – " +
                    fmt.format(Date(end - 24 * 60 * 60 * 1000L))
            } else fmt.format(Date(begin))
        }
        val dayFmt = SimpleDateFormat(
            "EEE, d MMM yyyy", Locale.ENGLISH)
            .apply { timeZone = zone }
        val timeFmt = SimpleDateFormat("h:mm a", Locale.ENGLISH)
            .apply { timeZone = zone }
        val end = event.endMs
        return when {
            end == null || end <= begin ->
                dayFmt.format(Date(begin)) + " · " +
                    timeFmt.format(Date(begin))
            dayFmt.format(Date(begin)) ==
                dayFmt.format(Date(end)) ->
                dayFmt.format(Date(begin)) + " · " +
                    timeFmt.format(Date(begin)) + "–" +
                    timeFmt.format(Date(end))
            else -> dayFmt.format(Date(begin)) + " " +
                timeFmt.format(Date(begin)) + " – " +
                dayFmt.format(Date(end)) + " " +
                timeFmt.format(Date(end))
        }
    }

    // ---- link -----------------------------------------------------

    fun parseLink(raw: String): LinkPayload? {
        val low = raw.lowercase(Locale.ROOT)
        val url = when {
            low.startsWith("http://") ||
                low.startsWith("https://") -> raw
            Regex("(?i)^(www\\.)?[a-z0-9-]+(\\.[a-z0-9-]+)+" +
                "(/\\S*)?$").matches(raw) &&
                raw.contains('.') -> "https://$raw"
            else -> return null
        }
        val host = url.substringAfter("://")
            .substringBefore('/').substringBefore('?')
            .substringBefore(':').removePrefix("www.")
        if (host.isBlank() || !host.contains('.')) return null
        return LinkPayload(raw, url, host)
    }

    // ---- messaging links (WhatsApp / Telegram) ----------------

    fun parseMessaging(raw: String): SmartPayload? {
        val low = raw.lowercase(Locale.ROOT)
        // WhatsApp: wa.me/<phone>?text=, api.whatsapp.com/send,
        // whatsapp://send?phone=&text=
        val waPhone: String?
        val waText: String?
        when {
            low.startsWith("https://wa.me/") ||
                low.startsWith("http://wa.me/") -> {
                val rest = raw.substringAfter("wa.me/")
                waPhone = rest.substringBefore('?')
                    .filter { it.isDigit() }
                waText = parseQuery(
                    rest.substringAfter('?', ""))["text"]
            }
            low.contains("api.whatsapp.com/send") ||
                low.startsWith("whatsapp://send") -> {
                val q = parseQuery(raw.substringAfter('?', ""))
                waPhone = q["phone"]?.filter { it.isDigit() }
                waText = q["text"]
            }
            else -> { waPhone = null; waText = null }
        }
        if (!waPhone.isNullOrBlank()) {
            return SmartPayload(
                raw, QrKind.MESSAGING,
                title = "WhatsApp · +$waPhone",
                details = listOfNotNull(
                    waText?.takeIf { it.isNotBlank() }),
                copyText = "+$waPhone",
                actionUri = "https://wa.me/$waPhone" +
                    (waText?.takeIf { it.isNotBlank() }?.let {
                        "?text=" + percentEncode(it)
                    } ?: ""))
        }
        // Telegram: t.me/<user>, telegram.me, tg://resolve
        val tgUser = when {
            low.startsWith("https://t.me/") ||
                low.startsWith("http://t.me/") ||
                low.startsWith("https://telegram.me/") ->
                raw.substringAfter(".me/")
                    .substringBefore('?').substringBefore('/')
            low.startsWith("tg://resolve") ->
                parseQuery(raw.substringAfter('?', ""))["domain"]
            else -> null
        }?.trim()?.removePrefix("@")
        if (!tgUser.isNullOrBlank() &&
            tgUser.all { it.isLetterOrDigit() || it == '_' }
        ) {
            return SmartPayload(
                raw, QrKind.MESSAGING,
                title = "Telegram · @$tgUser",
                details = emptyList(),
                copyText = "@$tgUser",
                actionUri = "https://t.me/$tgUser")
        }
        return null
    }

    // ---- app / Play Store --------------------------------------

    fun parseAppLink(raw: String): SmartPayload? {
        val low = raw.lowercase(Locale.ROOT)
        val pkg = when {
            low.startsWith("market://details") ->
                parseQuery(raw.substringAfter('?', ""))["id"]
            low.contains("play.google.com/store/apps/details") ->
                parseQuery(raw.substringAfter('?', ""))["id"]
            else -> null
        }?.takeIf { it.isNotBlank() } ?: return null
        return SmartPayload(
            raw, QrKind.APP,
            title = pkg,
            details = listOf("Google Play"),
            copyText = pkg,
            actionUri = "market://details?id=$pkg")
    }

    // ---- crypto wallet -------------------------------------------

    private val CRYPTO_SCHEMES = mapOf(
        "bitcoin" to "Bitcoin", "bitcoincash" to "Bitcoin Cash",
        "ethereum" to "Ethereum", "litecoin" to "Litecoin",
        "dogecoin" to "Dogecoin", "monero" to "Monero",
        "solana" to "Solana", "xrp" to "XRP",
        "cardano" to "Cardano", "tron" to "Tron"
    )

    fun parseCrypto(raw: String): SmartPayload? {
        val scheme = raw.substringBefore(':', "")
            .lowercase(Locale.ROOT)
        val coin = CRYPTO_SCHEMES[scheme] ?: return null
        val rest = raw.substring(scheme.length + 1)
        val address = rest.substringBefore('?').trim()
        if (address.length < 8) return null
        val q = parseQuery(rest.substringAfter('?', ""))
        val amount = q["amount"]?.takeIf { it.isNotBlank() }
        val label = q["label"]?.takeIf { it.isNotBlank() }
        val short = if (address.length > 18) {
            address.take(8) + "…" + address.takeLast(6)
        } else address
        return SmartPayload(
            raw, QrKind.CRYPTO,
            title = "$coin wallet",
            details = listOfNotNull(
                short,
                listOfNotNull(
                    amount?.let { "$it $coin" }, label)
                    .joinToString(" · ")
                    .takeIf { it.isNotBlank() }),
            copyText = address,
            actionUri = raw)
    }

    // ---- authenticator (otpauth) ---------------------------------

    fun parseAuth(raw: String): SmartPayload? {
        // otpauth://totp/Issuer:account?secret=…&issuer=…
        // The secret is NEVER shown or copied.
        val rest = raw.substring("otpauth://".length)
        val type = rest.substringBefore('/')
            .lowercase(Locale.ROOT)
        if (type != "totp" && type != "hotp") return null
        val labelPart = percentDecode(
            rest.substringAfter('/', "").substringBefore('?'))
        val q = parseQuery(rest.substringAfter('?', ""))
        if (q["secret"].isNullOrBlank()) return null
        val issuer = q["issuer"]?.takeIf { it.isNotBlank() }
            ?: labelPart.substringBefore(':', "")
                .takeIf { it.isNotBlank() }
        val account = labelPart.substringAfter(':', labelPart)
            .takeIf { it.isNotBlank() }
        return SmartPayload(
            raw, QrKind.AUTH,
            title = issuer ?: account ?: "Authenticator",
            details = listOfNotNull(
                account?.takeIf { it != issuer },
                "One-time code account"),
            copyText = account ?: issuer ?: "Authenticator",
            actionUri = raw)
    }

    // ---- EPC (SEPA) payment QR ------------------------------------

    fun parseEpcPayment(raw: String): SmartPayload? {
        // BCD / 002 / 1 / SCT / BIC / Name / IBAN / EURamt / …
        val lines = raw.lines().map { it.trim() }
        if (lines.size < 7 || lines[0] != "BCD" ||
            lines[3] != "SCT"
        ) return null
        val name = lines[5].takeIf { it.isNotBlank() }
            ?: return null
        val iban = lines[6].replace(" ", "")
            .takeIf { it.length >= 8 } ?: return null
        val amount = lines.getOrNull(7)
            ?.takeIf { it.isNotBlank() }
        val remittance = lines.getOrNull(10)
            ?.takeIf { it.isNotBlank() }
            ?: lines.getOrNull(9)?.takeIf { it.isNotBlank() }
        return SmartPayload(
            raw, QrKind.PAYMENT,
            title = name,
            details = listOfNotNull(
                amount?.let {
                    it.replace("EUR", "€").trim()
                },
                "IBAN ••••" + iban.takeLast(4),
                remittance),
            copyText = iban,
            primaryOverride = "Copy IBAN",
            hasPrimaryOverride = true)
    }

    // ---- EMV / BharatQR payment ------------------------------------

    fun parseEmvPayment(raw: String): SmartPayload? {
        // EMVCo merchant QR: TLV, starts 000201, CRC tag 63.
        if (!raw.startsWith("000201") || raw.length < 40) {
            return null
        }
        val tags = mutableMapOf<String, String>()
        var i = 0
        while (i + 4 <= raw.length) {
            val tag = raw.substring(i, i + 2)
            val len = raw.substring(i + 2, i + 4)
                .toIntOrNull() ?: break
            if (i + 4 + len > raw.length) break
            tags[tag] = raw.substring(i + 4, i + 4 + len)
            i += 4 + len
            if (tag == "63") break
        }
        if (!tags.containsKey("63")) return null
        val merchant = tags["59"]?.trim()
            ?.takeIf { it.isNotBlank() }
        val amount = tags["54"]?.trim()
            ?.takeIf { it.isNotBlank() }
        val currency = when (tags["53"]) {
            "356" -> "₹"; "840" -> "$"; "978" -> "€"
            else -> ""
        }
        val city = tags["60"]?.trim()
            ?.takeIf { it.isNotBlank() }
        val summary = listOfNotNull(
            merchant, amount?.let { "$currency$it" }, city)
            .joinToString(" · ")
        return SmartPayload(
            raw, QrKind.PAYMENT,
            title = merchant ?: "Payment QR",
            details = listOfNotNull(
                amount?.let { "$currency$it" },
                city,
                "Scan with a payment app to pay"),
            copyText = summary.ifBlank { "Payment QR" },
            primaryOverride = null,
            hasPrimaryOverride = true)
    }

    // ---- ID card (AAMVA PDF417) --------------------------------------

    fun parseIdCard(raw: String): SmartPayload? {
        if (!raw.contains("ANSI ") ||
            !raw.contains("DL")
        ) return null
        fun field(code: String): String? =
            Regex("(?m)^$code(.+)$").find(raw)
                ?.groupValues?.get(1)?.trim()
                ?.takeIf { it.isNotBlank() }
        val first = field("DAC") ?: field("DCT")
        val last = field("DCS")
        val name = listOfNotNull(first, last)
            .joinToString(" ")
            .lowercase(Locale.ROOT)
            .split(' ').joinToString(" ") { word ->
                word.replaceFirstChar { it.uppercase() }
            }
            .takeIf { it.isNotBlank() } ?: return null
        val license = field("DAQ")
        return SmartPayload(
            raw, QrKind.ID_CARD,
            title = name,
            details = listOfNotNull(
                "Driving licence",
                license?.let { "Licence ••••" + it.takeLast(4) }),
            copyText = name,
            primaryOverride = null,
            hasPrimaryOverride = true)
    }

    // ---- boarding pass (IATA BCBP) ------------------------------------

    fun parseBoardingPass(raw: String): SmartPayload? {
        // M1<NAME 20><eticket 1><PNR 6><FROM 3><TO 3>
        // <carrier 2><flight 5>…
        if (!raw.startsWith("M1") || raw.length < 43) return null
        val name = raw.substring(2, 22).trim()
            .replace('/', ' ').replace(Regex("\\s+"), " ")
        val from = raw.substring(30, 33).trim()
        val to = raw.substring(33, 36).trim()
        val carrier = raw.substring(36, 38).trim()
        val flight = raw.substring(38, 43).trim()
            .trimStart('0')
        if (from.length != 3 || to.length != 3 ||
            !from.all { it.isLetter() } ||
            !to.all { it.isLetter() }
        ) return null
        val flightCode = "$carrier$flight"
        return SmartPayload(
            raw, QrKind.BOARDING,
            title = "$from → $to",
            details = listOfNotNull(
                name.takeIf { it.isNotBlank() }
                    ?.lowercase(Locale.ROOT)
                    ?.replaceFirstChar { it.uppercase() },
                "Flight $flightCode"),
            copyText = "$from → $to · $flightCode",
            searchQuery = "flight $flightCode status")
    }

    // ---- product / book barcode ----------------------------------------

    fun parseProduct(raw: String): SmartPayload? {
        val digits = raw.trim()
        // ISBN-10: 9 digits + check (digit or X)
        if (Regex("^\\d{9}[\\dXx]$").matches(digits) &&
            isbn10Valid(digits)
        ) {
            return SmartPayload(
                raw, QrKind.PRODUCT,
                title = "Book",
                details = listOf("ISBN $digits"),
                copyText = digits,
                searchQuery = "ISBN $digits")
        }
        if (!digits.all { it.isDigit() }) return null
        val valid = when (digits.length) {
            8, 13 -> eanValid(digits)
            12 -> upcValid(digits)
            else -> false
        }
        if (!valid) return null
        val isBook = digits.length == 13 &&
            (digits.startsWith("978") || digits.startsWith("979"))
        return SmartPayload(
            raw, QrKind.PRODUCT,
            title = if (isBook) "Book" else "Product",
            details = listOf(
                (if (isBook) "ISBN " else "Barcode ") + digits),
            copyText = digits,
            searchQuery = if (isBook) "ISBN $digits" else digits)
    }

    /** EAN-8 / EAN-13 check digit. */
    fun eanValid(digits: String): Boolean {
        if (digits.length != 8 && digits.length != 13) {
            return false
        }
        var sum = 0
        for (i in 0 until digits.length - 1) {
            val d = digits[i] - '0'
            // Weight from the right: 3,1,3,1… (check excluded)
            val fromRight = digits.length - 1 - i
            sum += d * if (fromRight % 2 == 1) 3 else 1
        }
        return (10 - sum % 10) % 10 == digits.last() - '0'
    }

    /** UPC-A check digit. */
    fun upcValid(digits: String): Boolean {
        if (digits.length != 12) return false
        var sum = 0
        for (i in 0 until 11) {
            val d = digits[i] - '0'
            sum += d * if (i % 2 == 0) 3 else 1
        }
        return (10 - sum % 10) % 10 == digits.last() - '0'
    }

    fun isbn10Valid(s: String): Boolean {
        var sum = 0
        for (i in 0 until 10) {
            val d = if (s[i] == 'X' || s[i] == 'x') 10
                else s[i] - '0'
            sum += d * (10 - i)
        }
        return sum % 11 == 0
    }

    // ---- shared helpers -------------------------------------------

    /** Split on unescaped [delim]; escapes stay in tokens. */
    fun splitEscaped(s: String, delim: Char): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                cur.append(c).append(s[i + 1]); i += 2
            } else if (c == delim) {
                out += cur.toString(); cur.clear(); i++
            } else {
                cur.append(c); i++
            }
        }
        out += cur.toString()
        return out
    }

    private fun indexOfUnescaped(s: String, target: Char): Int {
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\') { i += 2; continue }
            if (s[i] == target) return i
            i++
        }
        return -1
    }

    /** ZXing field escapes: \\ \; \: \, \" */
    fun unescapeField(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                sb.append(s[i + 1]); i += 2
            } else {
                sb.append(s[i]); i++
            }
        }
        return sb.toString()
    }

    /** vCard/iCal text escapes: \\ \; \, \n \N */
    fun unescapeText(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'n', 'N' -> sb.append('\n')
                    else -> sb.append(n)
                }
                i += 2
            } else {
                sb.append(c); i++
            }
        }
        return sb.toString().trim()
    }

    fun decodeQuotedPrintable(s: String): String {
        val bytes = mutableListOf<Byte>()
        var i = 0
        while (i < s.length) {
            if (s[i] == '=' && i + 2 < s.length) {
                val hex = s.substring(i + 1, i + 3)
                    .toIntOrNull(16)
                if (hex != null) {
                    bytes += hex.toByte(); i += 3; continue
                }
            }
            s[i].toString().toByteArray(Charsets.UTF_8)
                .forEach { bytes += it }
            i++
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }

    fun percentDecode(s: String, plusAsSpace: Boolean = false): String {
        val bytes = mutableListOf<Byte>()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '%' && i + 2 < s.length &&
                    s.substring(i + 1, i + 3)
                        .toIntOrNull(16) != null -> {
                    bytes += s.substring(i + 1, i + 3)
                        .toInt(16).toByte()
                    i += 3
                }
                c == '+' && plusAsSpace -> {
                    bytes += ' '.code.toByte(); i++
                }
                else -> {
                    c.toString().toByteArray(Charsets.UTF_8)
                        .forEach { bytes += it }
                    i++
                }
            }
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }

    fun percentEncode(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt().toChar()
            if (c.isLetterOrDigit() || c in "-._~") sb.append(c)
            else sb.append('%').append(
                String.format(Locale.US, "%02X", b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    /** Query string -> first-value map, percent-decoded. */
    fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val out = linkedMapOf<String, String>()
        for (pair in query.split('&')) {
            if (pair.isBlank()) continue
            val key = percentDecode(pair.substringBefore('='))
                .lowercase(Locale.ROOT)
            val value = percentDecode(
                pair.substringAfter('=', ""), plusAsSpace = true)
            if (key !in out) out[key] = value
        }
        return out
    }
}

// ------------------------------------------------------------------
// Platform intents for the primary action
// ------------------------------------------------------------------

object QrPayloadIntents {

    /**
     * Intent for the payload's primary action, or null when
     * there is none (text) or it has its own flow (UPI).
     * Wi-Fi on Android < 11, WEP and enterprise networks get
     * the Wi-Fi settings screen — pair with [copyFirstText]
     * so the password is on the clipboard before it opens.
     */
    fun intentFor(payload: QrPayload): Intent? = when (payload) {
        is ContactPayload -> contactIntent(payload)
        is WifiPayload -> wifiIntent(payload)
        is EmailPayload -> Intent(
            Intent.ACTION_SENDTO,
            Uri.parse("mailto:" +
                payload.addresses.joinToString(","))
        ).apply {
            if (payload.addresses.isNotEmpty()) {
                putExtra(Intent.EXTRA_EMAIL,
                    payload.addresses.toTypedArray())
            }
            payload.subject?.let {
                putExtra(Intent.EXTRA_SUBJECT, it)
            }
            payload.body?.let { putExtra(Intent.EXTRA_TEXT, it) }
            if (payload.cc.isNotEmpty()) {
                putExtra(Intent.EXTRA_CC,
                    payload.cc.toTypedArray())
            }
            if (payload.bcc.isNotEmpty()) {
                putExtra(Intent.EXTRA_BCC,
                    payload.bcc.toTypedArray())
            }
        }
        is SmsPayload -> Intent(
            Intent.ACTION_SENDTO,
            Uri.parse("smsto:" + payload.number)
        ).apply {
            payload.body?.let { putExtra("sms_body", it) }
        }
        is PhonePayload -> Intent(
            Intent.ACTION_DIAL,
            Uri.parse("tel:" + payload.number
                .replace(" ", "").replace(" ext ", ";ext="))
        )
        is GeoPayload -> Intent(
            Intent.ACTION_VIEW, Uri.parse(payload.geoUri))
        is CalendarPayload -> Intent(
            Intent.ACTION_INSERT,
            CalendarContract.Events.CONTENT_URI
        ).apply {
            putExtra(CalendarContract.Events.TITLE,
                payload.eventTitle)
            payload.description?.let {
                putExtra(CalendarContract.Events.DESCRIPTION, it)
            }
            payload.location?.let {
                putExtra(CalendarContract.Events.EVENT_LOCATION, it)
            }
            payload.beginMs?.let {
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, it)
            }
            payload.endMs?.let {
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, it)
            }
            putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY,
                payload.allDay)
            payload.timeZoneId?.let {
                putExtra(
                    CalendarContract.Events.EVENT_TIMEZONE, it)
            }
        }
        is LinkPayload -> Intent(
            Intent.ACTION_VIEW, Uri.parse(payload.url))
        is SmartPayload -> when {
            payload.actionUri != null -> Intent(
                Intent.ACTION_VIEW, Uri.parse(payload.actionUri))
            payload.searchQuery != null -> Intent(
                Intent.ACTION_WEB_SEARCH).putExtra(
                    android.app.SearchManager.QUERY,
                    payload.searchQuery)
            else -> null
        }
        is UpiPayload, is TextPayload -> null
    }

    private fun contactIntent(p: ContactPayload): Intent {
        val intent = Intent(Intent.ACTION_INSERT).apply {
            type = ContactsContract.Contacts.CONTENT_TYPE
            p.name?.let {
                putExtra(ContactsContract.Intents.Insert.NAME, it)
            }
            p.phones.firstOrNull()?.let {
                putExtra(ContactsContract.Intents.Insert.PHONE, it)
            }
            p.emails.firstOrNull()?.let {
                putExtra(ContactsContract.Intents.Insert.EMAIL, it)
            }
            p.org?.let {
                putExtra(ContactsContract.Intents.Insert.COMPANY, it)
            }
            p.jobTitle?.let {
                putExtra(
                    ContactsContract.Intents.Insert.JOB_TITLE, it)
            }
            p.address?.let {
                putExtra(ContactsContract.Intents.Insert.POSTAL, it)
            }
            p.note?.let {
                putExtra(ContactsContract.Intents.Insert.NOTES, it)
            }
            putExtra("finishActivityOnSaveCompleted", true)
        }
        // Extra numbers/emails/website ride as data rows so
        // nothing from the card is silently dropped.
        val rows = arrayListOf<ContentValues>()
        p.phones.drop(1).forEach { number ->
            rows += ContentValues().apply {
                put(ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.Phone
                        .CONTENT_ITEM_TYPE)
                put(ContactsContract.CommonDataKinds.Phone.NUMBER,
                    number)
            }
        }
        p.emails.drop(1).forEach { email ->
            rows += ContentValues().apply {
                put(ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.Email
                        .CONTENT_ITEM_TYPE)
                put(ContactsContract.CommonDataKinds.Email.ADDRESS,
                    email)
            }
        }
        p.url?.let { url ->
            rows += ContentValues().apply {
                put(ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.Website
                        .CONTENT_ITEM_TYPE)
                put(ContactsContract.CommonDataKinds.Website.URL,
                    url)
            }
        }
        if (rows.isNotEmpty()) {
            intent.putParcelableArrayListExtra(
                ContactsContract.Intents.Insert.DATA, rows)
        }
        return intent
    }

    private fun wifiIntent(p: WifiPayload): Intent {
        if (p.joinable &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        ) {
            val suggestion = WifiNetworkSuggestion.Builder()
                .setSsid(p.ssid)
                .setIsHiddenSsid(p.hidden)
                .apply {
                    val pass = p.password
                    if (!p.isOpen && !pass.isNullOrEmpty()) {
                        if (p.isWpa3) setWpa3Passphrase(pass)
                        else setWpa2Passphrase(pass)
                    }
                }
                .build()
            return Intent(Settings.ACTION_WIFI_ADD_NETWORKS)
                .putParcelableArrayListExtra(
                    Settings.EXTRA_WIFI_NETWORK_LIST,
                    arrayListOf(suggestion))
        }
        return Intent(Settings.ACTION_WIFI_SETTINGS)
    }

    /**
     * Text to copy before launching, when the platform flow
     * cannot carry it itself (Wi-Fi fallback: password).
     * Null when the intent carries everything.
     */
    fun copyFirstText(
        payload: QrPayload,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): String? {
        if (payload !is WifiPayload) return null
        val direct = payload.joinable &&
            sdkInt >= Build.VERSION_CODES.R
        return if (direct) null else payload.password
    }

    /** True when [intentFor] opens settings, not a join sheet. */
    fun isWifiSettingsFallback(
        payload: QrPayload,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): Boolean = payload is WifiPayload &&
        !(payload.joinable && sdkInt >= Build.VERSION_CODES.R)
}
