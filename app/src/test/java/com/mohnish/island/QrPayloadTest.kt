package com.mohnish.island

import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrPayloadTest {

    // ---- contact ---------------------------------------------

    @Test fun vCardFullContact() {
        val p = QrPayloadLogic.parse(
            "BEGIN:VCARD\nVERSION:3.0\n" +
                "FN:Mohnish Yadav\n" +
                "N:Yadav;Mohnish;;;\n" +
                "TEL;TYPE=CELL:+91 98123 45678\n" +
                "TEL;TYPE=WORK:01141555555\n" +
                "EMAIL:mohnish@example.com\n" +
                "ORG:Island Labs\nTITLE:Founder\n" +
                "ADR:;;MG Road;Delhi;;110001;India\n" +
                "URL:https://example.com\nEND:VCARD"
        ) as ContactPayload
        assertEquals(QrKind.CONTACT, p.kind)
        assertEquals("Add contact", p.primaryLabel)
        assertEquals("Mohnish Yadav", p.title)
        assertEquals(
            listOf("+91 98123 45678", "01141555555"), p.phones)
        assertEquals(listOf("mohnish@example.com"), p.emails)
        assertEquals("Island Labs", p.org)
        assertEquals("Founder", p.jobTitle)
        assertEquals("MG Road, Delhi, 110001, India", p.address)
        // Card shows fields, never the raw vCard.
        assertTrue(p.details.contains("+91 98123 45678"))
        assertFalse(p.copyText.contains("BEGIN:VCARD"))
        assertFalse(p.details.joinToString().contains("TEL;"))
    }

    @Test fun vCardStructuredNameEscapesAndFolding() {
        val p = QrPayloadLogic.parse(
            "BEGIN:VCARD\r\nVERSION:4.0\r\n" +
                "N:Sharma;Priya;;Dr.;\r\n" +
                "TEL;VALUE=uri:tel:+91-98123-45678;ext=42\r\n" +
                "ORG:Acme\\; Inc.\r\n" +
                "NOTE:Line one\\nLine two\r\n" +
                "FN:Long folded na\r\n me here\r\n" +
                "END:VCARD"
        ) as ContactPayload
        assertEquals("Long folded name here", p.name)
        assertEquals(listOf("+91-98123-45678 ext 42"), p.phones)
        assertEquals("Acme; Inc.", p.org)
        assertEquals("Line one\nLine two", p.note)
    }

    @Test fun vCardWithoutFnUsesStructuredName() {
        val p = QrPayloadLogic.parse(
            "BEGIN:VCARD\nN:Khan;Aisha;;;\n" +
                "EMAIL:aisha@example.in\nEND:VCARD"
        ) as ContactPayload
        assertEquals("Aisha Khan", p.title)
    }

    @Test fun mecardContact() {
        val p = QrPayloadLogic.parse(
            "MECARD:N:Yadav,Mohnish;TEL:+919812345678;" +
                "TEL:+911141555555;EMAIL:m@example.com;" +
                "ORG:Island;ADR:MG Road\\, Delhi;;"
        ) as ContactPayload
        assertEquals("Mohnish Yadav", p.title)
        assertEquals(2, p.phones.size)
        assertEquals("MG Road Delhi", p.address)
        assertEquals("Add contact", p.primaryLabel)
    }

    @Test fun emptyVCardIsText() {
        assertEquals(
            QrKind.TEXT,
            QrPayloadLogic.parse("BEGIN:VCARD\nVERSION:3.0\nEND:VCARD")
                .kind)
    }

    // ---- Wi-Fi -------------------------------------------------

    @Test fun wifiEscapedFieldsAnyOrder() {
        val p = QrPayloadLogic.parse(
            "WIFI:P:p\\;a\\:ss\\\\word;S:Home\\;Net;T:WPA;H:true;;"
        ) as WifiPayload
        assertEquals("Home;Net", p.ssid)
        assertEquals("p;a:ss\\word", p.password)
        assertTrue(p.hidden)
        assertTrue(p.joinable)
        assertEquals("Join Wi-Fi", p.primaryLabel)
        // Password never shown on the card.
        assertFalse(p.details.joinToString().contains("p;a"))
        assertEquals("p;a:ss\\word", p.copyText)
        assertEquals("Wi-Fi · Home;Net", p.saveText)
    }

    @Test fun wifiOpenAndWepAndEnterprise() {
        val open = QrPayloadLogic.parse(
            "WIFI:T:nopass;S:Cafe;;") as WifiPayload
        assertTrue(open.isOpen)
        assertTrue(open.joinable)
        assertNull(open.password)

        val wep = QrPayloadLogic.parse(
            "WIFI:T:WEP;S:Old;P:abcde;;") as WifiPayload
        assertFalse(wep.joinable)
        assertEquals("Wi-Fi settings", wep.primaryLabel)
        assertEquals(
            "abcde", QrPayloadIntents.copyFirstText(wep, 35))

        val eap = QrPayloadLogic.parse(
            "WIFI:T:WPA2-EAP;S:Office;P:secret123;E:TTLS;I:me;;"
        ) as WifiPayload
        assertTrue(eap.isEnterprise)
        assertFalse(eap.joinable)

        val wpa3 = QrPayloadLogic.parse(
            "WIFI:T:WPA3;S:Fast;P:secret123;;") as WifiPayload
        assertTrue(wpa3.isWpa3)
        assertTrue(wpa3.joinable)
        // Direct join on Android 11+: nothing to copy first.
        assertNull(QrPayloadIntents.copyFirstText(wpa3, 35))
        // Android 10 fallback copies the password.
        assertEquals(
            "secret123", QrPayloadIntents.copyFirstText(wpa3, 29))
    }

    // ---- email / SMS / phone -----------------------------------

    @Test fun mailtoWithSubjectBodyCc() {
        val p = QrPayloadLogic.parse(
            "mailto:a@example.com,b@example.com" +
                "?subject=Hello%20there&body=Line%201%0ALine%202" +
                "&cc=c@example.com"
        ) as EmailPayload
        assertEquals(
            listOf("a@example.com", "b@example.com"), p.addresses)
        assertEquals("Hello there", p.subject)
        assertEquals("Line 1\nLine 2", p.body)
        assertEquals(listOf("c@example.com"), p.cc)
        assertEquals("Mail", p.primaryLabel)
    }

    @Test fun matmsgAndPlainEmail() {
        val p = QrPayloadLogic.parse(
            "MATMSG:TO:a@example.com;SUB:Hi;BODY:There;;"
        ) as EmailPayload
        assertEquals("a@example.com", p.title)
        assertEquals("Hi", p.subject)
        assertEquals(
            QrKind.EMAIL,
            QrPayloadLogic.parse("someone@example.co.in").kind)
        // A UPI VPA (no dot in domain) is not an email.
        assertEquals(
            QrKind.TEXT, QrPayloadLogic.parse("name@okbank").kind)
    }

    @Test fun smsFormsKeepBody() {
        val a = QrPayloadLogic.parse(
            "SMSTO:+919812345678:Hello there") as SmsPayload
        assertEquals("+919812345678", a.number)
        assertEquals("Hello there", a.body)
        assertEquals("Message", a.primaryLabel)

        val b = QrPayloadLogic.parse(
            "sms:+919812345678?body=Hi%20you") as SmsPayload
        assertEquals("Hi you", b.body)

        val c = QrPayloadLogic.parse(
            "sms:+919812345678&body=Yo") as SmsPayload
        assertEquals("Yo", c.body)
    }

    @Test fun telPayload() {
        val p = QrPayloadLogic.parse("tel:+91 98123 45678")
            as PhonePayload
        assertEquals("+91 98123 45678", p.title)
        assertEquals("Call", p.primaryLabel)
        assertEquals(
            QrKind.TEXT, QrPayloadLogic.parse("tel:").kind)
    }

    // ---- geo -----------------------------------------------------

    @Test fun geoWithLabelAndValidation() {
        val p = QrPayloadLogic.parse(
            "geo:28.6139,77.2090?q=India%20Gate") as GeoPayload
        assertEquals("India Gate", p.title)
        assertEquals("28.613900, 77.209000", p.details[0])
        assertEquals("Maps", p.primaryLabel)
        assertTrue(p.geoUri.startsWith("geo:28.613900,77.209000?q="))

        val bare = QrPayloadLogic.parse("geo:-33.86,151.21")
            as GeoPayload
        assertEquals("-33.860000, 151.210000", bare.title)

        val paren = QrPayloadLogic.parse(
            "geo:0,0?q=28.61,77.20(Connaught%20Place)"
        ) as GeoPayload
        assertEquals("Connaught Place", paren.label)

        assertEquals(
            QrKind.TEXT, QrPayloadLogic.parse("geo:999,999").kind)
    }

    // ---- calendar --------------------------------------------------

    @Test fun veventUtcWithLocation() {
        val p = QrPayloadLogic.parse(
            "BEGIN:VEVENT\nSUMMARY:Team lunch\n" +
                "DTSTART:20261227T123000Z\n" +
                "DTEND:20261227T133000Z\n" +
                "LOCATION:Cafe\\, MG Road\n" +
                "DESCRIPTION:Bring notes\nEND:VEVENT"
        ) as CalendarPayload
        assertEquals("Team lunch", p.title)
        assertEquals("Add event", p.primaryLabel)
        assertFalse(p.allDay)
        assertEquals(
            60 * 60 * 1000L, (p.endMs ?: 0) - (p.beginMs ?: 0))
        assertEquals("Cafe, MG Road", p.location)
        val line = QrPayloadLogic.eventWhenLine(
            p, TimeZone.getTimeZone("UTC"))
        assertEquals("Sun, 27 Dec 2026 · 12:30 PM–1:30 PM", line)
    }

    @Test fun veventTzidAndDuration() {
        val p = QrPayloadLogic.parse(
            "BEGIN:VCALENDAR\nBEGIN:VEVENT\n" +
                "SUMMARY:Boards revision\n" +
                "DTSTART;TZID=Asia/Kolkata:20270217T090000\n" +
                "DURATION:PT1H30M\nEND:VEVENT\nEND:VCALENDAR"
        ) as CalendarPayload
        assertEquals("Asia/Kolkata", p.timeZoneId)
        assertEquals(
            90 * 60 * 1000L, (p.endMs ?: 0) - (p.beginMs ?: 0))
        val line = QrPayloadLogic.eventWhenLine(
            p, TimeZone.getTimeZone("Asia/Kolkata"))
        assertEquals("Wed, 17 Feb 2027 · 9:00 AM–10:30 AM", line)
    }

    @Test fun veventAllDay() {
        val p = QrPayloadLogic.parse(
            "BEGIN:VEVENT\nSUMMARY:Holiday\n" +
                "DTSTART;VALUE=DATE:20270101\n" +
                "DTEND;VALUE=DATE:20270103\nEND:VEVENT"
        ) as CalendarPayload
        assertTrue(p.allDay)
        // Exclusive DTEND shows the last day (2 Jan).
        assertEquals(
            "Fri, 1 Jan 2027 – Sat, 2 Jan 2027",
            QrPayloadLogic.eventWhenLine(p))
    }

    // ---- link / UPI / text ------------------------------------------

    @Test fun linkHostTitle() {
        val p = QrPayloadLogic.parse(
            "https://www.example.com/some/path?x=1") as LinkPayload
        assertEquals("example.com", p.title)
        assertEquals("Open", p.primaryLabel)
        assertEquals(
            "https://www.example.com",
            (QrPayloadLogic.parse("www.example.com")
                as LinkPayload).url)
        assertEquals(
            QrKind.TEXT, QrPayloadLogic.parse("Hello World").kind)
    }

    @Test fun upiClassifiedOnly() {
        val p = QrPayloadLogic.parse(
            "upi://pay?pa=a@okbank&am=10")
        assertEquals(QrKind.UPI, p.kind)
        assertEquals("Pay", p.primaryLabel)
    }

    @Test fun everyKindHasDistinctPrimaryLabel() {
        val labels = listOf(
            "BEGIN:VCARD\nFN:A\nTEL:12345\nEND:VCARD",
            "WIFI:T:WPA;S:H;P:secret123;;",
            "mailto:a@example.com",
            "SMSTO:12345:hi",
            "tel:+919812345678",
            "geo:28.6,77.2",
            "BEGIN:VEVENT\nSUMMARY:X\n" +
                "DTSTART:20261227T100000Z\nEND:VEVENT",
            "upi://pay?pa=a@okbank",
            "https://example.com"
        ).map { QrPayloadLogic.parse(it).primaryLabel }
        assertEquals(
            listOf(
                "Add contact", "Join Wi-Fi", "Mail", "Message",
                "Call", "Maps", "Add event", "Pay", "Open"),
            labels)
    }

    // ---- scanner + Screen Sense integration -------------------------

    @Test fun scannerLogicDelegates() {
        assertEquals(
            ScannerLogic.PayloadKind.CONTACT,
            ScannerLogic.classify(
                "BEGIN:VCARD\nFN:A\nTEL:12345\nEND:VCARD"))
        assertEquals(
            ScannerLogic.PayloadKind.CALENDAR,
            ScannerLogic.classify(
                "BEGIN:VEVENT\nSUMMARY:X\nEND:VEVENT"))
        assertEquals(
            "Add contact",
            ScannerLogic.openLabel(
                "MECARD:N:Yadav,Mohnish;TEL:12345;;"))
        assertNull(ScannerLogic.openUri(
            "BEGIN:VCARD\nFN:A\nTEL:12345\nEND:VCARD"))
        assertEquals(
            "sms:+919812345678?body=Hello%20there",
            ScannerLogic.openUri("SMSTO:+919812345678:Hello there"))
        // Contact card taller than a bare phone result.
        assertTrue(
            ScannerLogic.resultHeight(
                "BEGIN:VCARD\nFN:A\nTEL:12345\n" +
                    "EMAIL:a@example.com\nORG:X\nEND:VCARD") >
                ScannerLogic.resultHeight("tel:+919812345678"))
    }

    @Test fun senseClassifyQrActionCards() {
        val contact = SenseScanLogic.classifyQr(
            "BEGIN:VCARD\nFN:Mohnish Yadav\n" +
                "TEL:+919812345678\nEND:VCARD")
        assertEquals(SenseEntityType.CONTACT, contact.kind)
        assertEquals("Mohnish Yadav", contact.title)
        assertFalse(contact.display.contains("BEGIN"))

        assertEquals(
            SenseEntityType.CALENDAR_EVENT,
            SenseScanLogic.classifyQr(
                "BEGIN:VEVENT\nSUMMARY:X\n" +
                    "DTSTART:20261227T100000Z\nEND:VEVENT").kind)
        assertEquals(
            SenseEntityType.SMS,
            SenseScanLogic.classifyQr("SMSTO:12345:hi").kind)
        // Escaped Wi-Fi password survives (old regex cut it).
        assertEquals(
            "p;ss",
            SenseScanLogic.wifiPassword(
                "WIFI:T:WPA;S:H;P:p\\;ss;;"))
    }

    // ---- smart plugin types -------------------------------------

    @Test fun productAndBookBarcodes() {
        val ean = QrPayloadLogic.parse("5901234123457")
            as SmartPayload
        assertEquals(QrKind.PRODUCT, ean.kind)
        assertEquals("Product", ean.title)
        assertEquals("Search", ean.primaryLabel)
        assertEquals("5901234123457", ean.searchQuery)

        val upc = QrPayloadLogic.parse("036000291452")
        assertEquals(QrKind.PRODUCT, upc.kind)

        val book = QrPayloadLogic.parse("9780306406157")
            as SmartPayload
        assertEquals("Book", book.title)
        assertEquals("ISBN 9780306406157", book.searchQuery)

        // Bad check digit / random digits stay plain text.
        assertEquals(
            QrKind.TEXT, QrPayloadLogic.parse("5901234123458").kind)
        assertEquals(
            QrKind.TEXT, QrPayloadLogic.parse("12345678").kind)
    }

    @Test fun cryptoAndAuthNeverLeakSecret() {
        val btc = QrPayloadLogic.parse(
            "bitcoin:bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq" +
                "?amount=0.01&label=Shop") as SmartPayload
        assertEquals(QrKind.CRYPTO, btc.kind)
        assertEquals("Bitcoin wallet", btc.title)
        assertTrue(btc.details.joinToString().contains("0.01"))
        assertEquals(
            "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq",
            btc.copyText)

        val auth = QrPayloadLogic.parse(
            "otpauth://totp/GitHub:mohnish" +
                "?secret=JBSWY3DPEHPK3PXP&issuer=GitHub"
        ) as SmartPayload
        assertEquals(QrKind.AUTH, auth.kind)
        assertEquals("GitHub", auth.title)
        assertEquals("Add account", auth.primaryLabel)
        assertFalse(
            auth.details.joinToString().contains("JBSWY"))
        assertFalse(auth.copyText.contains("JBSWY"))
    }

    @Test fun messagingAndAppLinks() {
        val wa = QrPayloadLogic.parse(
            "https://wa.me/919812345678?text=Hello%20there"
        ) as SmartPayload
        assertEquals(QrKind.MESSAGING, wa.kind)
        assertEquals("WhatsApp · +919812345678", wa.title)
        assertEquals(listOf("Hello there"), wa.details)
        assertEquals("Chat", wa.primaryLabel)

        val tg = QrPayloadLogic.parse("https://t.me/mohnishisland")
            as SmartPayload
        assertEquals("Telegram · @mohnishisland", tg.title)

        val app = QrPayloadLogic.parse(
            "market://details?id=com.example.app") as SmartPayload
        assertEquals(QrKind.APP, app.kind)
        assertEquals("Open store", app.primaryLabel)
        // Plain links still plain links.
        assertEquals(
            QrKind.LINK,
            QrPayloadLogic.parse("https://example.com").kind)
    }

    @Test fun epcAndEmvPayment() {
        val epc = QrPayloadLogic.parse(
            "BCD\n002\n1\nSCT\nDEUTDEFF\nMax Mustermann\n" +
                "DE89370400440532013000\nEUR12.50\n\n\nInvoice 7"
        ) as SmartPayload
        assertEquals(QrKind.PAYMENT, epc.kind)
        assertEquals("Max Mustermann", epc.title)
        assertEquals("Copy IBAN", epc.primaryLabel)
        assertEquals("DE89370400440532013000", epc.copyText)
        assertFalse(
            epc.details.joinToString()
                .contains("DE89370400440532013000"))

        // EMV TLV: merchant (59) + amount (54) + CRC (63)
        val emv = "000201010212" +
            "5303356" + "540525.00" +
            "5802IN" + "5909TEA STALL" + "6005DELHI" +
            "6304ABCD"
        val pay = QrPayloadLogic.parse(emv) as SmartPayload
        assertEquals(QrKind.PAYMENT, pay.kind)
        assertEquals("TEA STALL", pay.title)
        assertTrue(pay.details.contains("₹25.00"))
        assertNull(pay.primaryLabel)
    }

    @Test fun boardingPassAndIdCard() {
        // BCBP: M1 + name(20) + E + PNR(7) + DEL BOM + AI 1234
        val bcbp = "M1" + "YADAV/MOHNISH       " + "E" +
            "ABC1234" + "DEL" + "BOM" + "AI" + " 1234" +
            "180Y012A0001"
        val pass = QrPayloadLogic.parse(bcbp) as SmartPayload
        assertEquals(QrKind.BOARDING, pass.kind)
        assertEquals("DEL → BOM", pass.title)
        assertTrue(
            pass.details.joinToString().contains("AI1234"))

        val id = QrPayloadLogic.parse(
            "@\nANSI 636000100002DL00410288DLDAQD12345678\n" +
                "DCSDOE\nDACJOHN\nDBB01011990"
        ) as SmartPayload
        assertEquals(QrKind.ID_CARD, id.kind)
        assertEquals("John Doe", id.title)
        assertFalse(
            id.details.joinToString().contains("D12345678"))
    }

    @Test fun galleryPickLargestCode() {
        assertEquals(
            "big",
            ScannerLogic.pickGalleryCode(
                listOf("small" to 100, "big" to 9000, "" to 99999)))
        assertNull(ScannerLogic.pickGalleryCode(emptyList()))
        assertNull(
            ScannerLogic.pickGalleryCode(listOf("" to 10)))
    }
}
