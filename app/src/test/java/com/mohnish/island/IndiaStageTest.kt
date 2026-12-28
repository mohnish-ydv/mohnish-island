package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * India stage parser + diagnostics, pure logic.
 * All samples are invented; no real notification text.
 */
class IndiaStageTest {

    private fun stage(
        pkg: String, title: String, text: String
    ) = IndiaStageParser.parseWithReason(
        IndiaStageParser.Input(pkg, title, text))

    // -- Food / grocery --------------------------------------------

    @Test fun zomatoPreparing() {
        val card = stage(
            "com.application.zomato", "Order confirmed",
            "The restaurant is preparing your order").card
        assertNotNull(card)
        assertEquals(IndiaStageParser.Provider.ZOMATO,
            card!!.provider)
        assertEquals(IndiaStageParser.Category.FOOD, card.category)
        assertEquals(IndiaStageParser.Stage.PREPARING, card.stage)
        assertEquals(1, card.stageIndex)
        assertEquals(6, card.stageCount)
        assertTrue(card.isLive)
        assertEquals(IndiaStageParser.Confidence.HIGH,
            card.confidence)
    }

    @Test fun swiggyOnTheWayWithEta() {
        val card = stage(
            "in.swiggy.android", "Order on the way",
            "Your delivery partner picked up your order and " +
                "is on the way. Arriving in 12 min").card!!
        assertEquals(IndiaStageParser.Stage.ARRIVING, card.stage)
        assertEquals(12, card.etaMinutes)
        assertTrue("eta" in card.signals)
    }

    @Test fun swiggyConfirmedIsMediumConfidence() {
        val card = stage(
            "in.swiggy.android", "Order placed",
            "We have received your order").card!!
        assertEquals(IndiaStageParser.Stage.CONFIRMED, card.stage)
        assertEquals(0, card.stageIndex)
        assertEquals(IndiaStageParser.Confidence.MEDIUM,
            card.confidence)
    }

    @Test fun blinkitPackingAndArriving() {
        val packing = stage(
            "com.grofers.customerapp", "Order confirmed",
            "Packing your order").card!!
        assertEquals(IndiaStageParser.Stage.PACKING, packing.stage)
        assertEquals("Packing your order", packing.stageLabel)

        val arriving = stage(
            "com.grofers.customerapp", "Rider is on the way",
            "Arriving in 8 minutes").card!!
        assertEquals(IndiaStageParser.Stage.ARRIVING,
            arriving.stage)
        assertEquals(8, arriving.etaMinutes)
        assertEquals(IndiaStageParser.Category.GROCERY,
            arriving.category)
    }

    @Test fun zeptoDeliveredIsTerminal() {
        val card = stage(
            "com.zeptoconsumerapp", "Order delivered",
            "Delivered successfully. Enjoy!").card!!
        assertEquals(IndiaStageParser.Stage.DELIVERED, card.stage)
        assertTrue(card.isTerminal)
        assertFalse(card.isLive)
        assertEquals(5, card.stageIndex)
    }

    @Test fun deliveredInTenMinutesPromiseIsPromo() {
        val out = stage(
            "com.grofers.customerapp", "Groceries in minutes",
            "Groceries delivered in 10 minutes. Order now!")
        assertNull(out.card)
        assertEquals(IndiaStageParser.AbstainReason.PROMO,
            out.abstain)
    }

    @Test fun notYetDeliveredFallsToPickedUp() {
        val card = stage(
            "com.application.zomato", "Order update",
            "Your order is not yet delivered. " +
                "Delivery partner picked up your order").card!!
        assertEquals(IndiaStageParser.Stage.PICKED_UP, card.stage)
    }

    @Test fun hinglishStages() {
        val card = stage(
            "in.swiggy.android", "Order update",
            "Aapka order raste mein hai").card!!
        assertEquals(IndiaStageParser.Stage.ON_THE_WAY, card.stage)
    }

    @Test fun foodCancelled() {
        val card = stage(
            "com.application.zomato", "Order cancelled",
            "Your order has been cancelled").card!!
        assertEquals(IndiaStageParser.Stage.CANCELLED, card.stage)
        assertTrue(card.isTerminal)
    }

    // -- Ride -------------------------------------------------------

    @Test fun olaDriverAssignedPlateAndVehicle() {
        val card = stage(
            "com.olacabs.customer", "Driver assigned",
            "White Swift Dzire · DL 1R 1234").card!!
        assertEquals(IndiaStageParser.Stage.DRIVER_ASSIGNED,
            card.stage)
        assertEquals("DL1R1234", card.plate)
        assertEquals("Swift Dzire", card.vehicleLabel)
        assertEquals(IndiaStageParser.VehicleType.CAR,
            card.vehicleType)
        assertTrue(card.dedupeKey.contains("DL1R1234"))
    }

    @Test fun uberArrivingPlateEta() {
        val card = stage(
            "com.ubercab", "Driver is arriving",
            "KA05MN4321 · 4 min away").card!!
        assertEquals(IndiaStageParser.Stage.DRIVER_ARRIVING,
            card.stage)
        assertEquals("KA05MN4321", card.plate)
        assertEquals(4, card.etaMinutes)
    }

    @Test fun rapidoCaptainWaitingBike() {
        val card = stage(
            "com.rapido.passenger", "Captain has arrived",
            "Your captain is waiting for you. " +
                "Bike HR26DQ5555").card!!
        assertEquals(IndiaStageParser.Stage.DRIVER_WAITING,
            card.stage)
        assertEquals("Captain waiting", card.stageLabel)
        assertEquals(IndiaStageParser.VehicleType.BIKE,
            card.vehicleType)
        assertEquals("HR26DQ5555", card.plate)
    }

    @Test fun driverWaitingMinutes() {
        val card = stage(
            "com.olacabs.customer", "Driver is waiting",
            "Waiting since 3 min at the pickup").card!!
        assertEquals(3, card.waitingMinutes)
        assertTrue(card.headline.contains("waiting 3 min"))
    }

    @Test fun rideOtpAbstainsAndCodeNeverPlate() {
        val out = stage(
            "com.ubercab", "Driver arriving in 4 min",
            "Share PIN 4321 with your driver")
        assertNull(out.card)
        assertEquals(IndiaStageParser.AbstainReason.OTP,
            out.abstain)
        // A bare code can never be read as a plate.
        assertNull(IndiaStageParser.plateOf("PIN 4321"))
        assertNull(IndiaStageParser.plateOf("OTP 123456"))
        assertEquals("DL1R1234",
            IndiaStageParser.plateOf("DL-1R-1234"))
    }

    @Test fun tripStartedAndCompleted() {
        assertEquals(
            IndiaStageParser.Stage.TRIP_STARTED,
            stage("com.olacabs.customer", "Trip started",
                "Enjoy your ride").card!!.stage)
        val done = stage(
            "com.ubercab", "Trip completed",
            "You have arrived").card!!
        assertEquals(IndiaStageParser.Stage.TRIP_COMPLETED,
            done.stage)
        assertTrue(done.isTerminal)
    }

    @Test fun autoVehicleType() {
        val card = stage(
            "com.olacabs.customer", "Driver assigned",
            "Auto MH12AB1234").card!!
        assertEquals(IndiaStageParser.VehicleType.AUTO,
            card.vehicleType)
        assertEquals("MH12AB1234", card.plate)
    }

    // -- Parcel -----------------------------------------------------

    @Test fun amazonShippedArrivingTomorrow() {
        val card = stage(
            "in.amazon.mShop.android.shopping", "Shipped",
            "Your package is on the way. Arriving tomorrow")
            .card!!
        assertEquals(IndiaStageParser.Stage.SHIPPED, card.stage)
        assertEquals(2, card.stageIndex)
        assertEquals(5, card.stageCount)
    }

    @Test fun amazonOutForDeliveryClockEta() {
        val card = stage(
            "com.amazon.mShop.android.shopping",
            "Out for delivery", "Arriving by 8:30 pm").card!!
        assertEquals(IndiaStageParser.Stage.OUT_FOR_DELIVERY,
            card.stage)
        assertEquals("8:30 PM", card.etaClock)
    }

    @Test fun amazonWillBeDeliveredIsNotDelivered() {
        val card = stage(
            "in.amazon.mShop.android.shopping", "Package update",
            "Your package will be delivered tomorrow").card!!
        assertEquals(IndiaStageParser.Stage.SHIPPED, card.stage)
        assertFalse(card.isTerminal)
    }

    @Test fun flipkartPackedMeeshoAttempted() {
        assertEquals(
            IndiaStageParser.Stage.PACKING,
            stage("com.flipkart.android", "Order packed",
                "Your item is being packed").card!!.stage)
        assertEquals(
            IndiaStageParser.Stage.DELIVERY_ATTEMPTED,
            stage("com.meesho.supply", "Delivery attempted",
                "We could not deliver your package")
                .card!!.stage)
    }

    @Test fun parcelDeliveredToday() {
        val card = stage(
            "com.flipkart.android", "Delivered today",
            "Package delivered to your doorstep").card!!
        assertEquals(IndiaStageParser.Stage.DELIVERED, card.stage)
        assertTrue(card.isTerminal)
    }

    // -- Transit ----------------------------------------------------

    @Test fun trainNextStopPlatformDelayNumber() {
        val card = stage(
            "com.example.rail", "Train 12951 running late",
            "Delayed by 40 minutes. Next station: Kota Jn. " +
                "Platform 2").card!!
        assertEquals(IndiaStageParser.Provider.TRAIN,
            card.provider)
        assertEquals(IndiaStageParser.Stage.NEXT_STOP, card.stage)
        assertEquals("Kota Jn", card.nextStop)
        assertEquals("2", card.platform)
        assertEquals(40, card.delayMinutes)
        assertEquals("12951", card.trainNumber)
        assertTrue(card.headline.contains("Next stop: Kota Jn"))
    }

    @Test fun metroLineNextStationUnknownPkg() {
        val card = stage(
            "com.example.cityapp", "Blue Line metro update",
            "Next station Rajiv Chowk. Delayed by 10 minutes")
            .card!!
        assertEquals(IndiaStageParser.Provider.METRO,
            card.provider)
        assertEquals("Blue Line", card.lineName)
        assertEquals("Rajiv Chowk", card.nextStop)
        assertEquals(10, card.delayMinutes)
    }

    @Test fun busNextStop() {
        val card = stage(
            "com.example.cityapp", "Bus route 500D",
            "Next stop Silk Board").card!!
        assertEquals(IndiaStageParser.Provider.BUS, card.provider)
        assertEquals("Silk Board", card.nextStop)
    }

    @Test fun platformAnnouncedOnly() {
        val card = stage(
            "cris.org.in.prs.ima", "Train update",
            "Train 22436 will depart from platform 5").card!!
        assertEquals(IndiaStageParser.Stage.PLATFORM_ANNOUNCED,
            card.stage)
        assertEquals("5", card.platform)
        assertEquals("22436", card.trainNumber)
        assertEquals("Platform 5", card.headline)
    }

    @Test fun platformChangedAndDelayHours() {
        val card = stage(
            "com.example.railway", "Train delayed",
            "Delayed by 1 hr 20 min. Platform changed to 7")
            .card!!
        assertEquals(IndiaStageParser.Stage.DELAYED, card.stage)
        assertEquals(80, card.delayMinutes)
        assertEquals("7", card.platform)
    }

    @Test fun metroTowardsDestination() {
        val card = stage(
            "org.example.dmrc", "Yellow Line metro",
            "Next station: Hauz Khas. Train towards Samaypur")
            .card!!
        assertEquals("Yellow Line", card.lineName)
        assertEquals("Samaypur", card.destination)
    }

    @Test fun genericTransitPromoAbstains() {
        val out = stage(
            "com.example.cityapp", "Travel more",
            "Book now and save on your next metro ride")
        assertNull(out.card)
    }

    // -- Abstain guards ---------------------------------------------

    @Test fun promoAbstains() {
        val out = stage(
            "com.application.zomato", "50% off today",
            "Hungry? Order now with coupon SAVE50")
        assertNull(out.card)
        assertEquals(IndiaStageParser.AbstainReason.PROMO,
            out.abstain)
    }

    @Test fun promoWithWeakStageAbstains() {
        val out = stage(
            "in.swiggy.android", "Order confirmed",
            "Get 50% off your next order. Use code NEXT50")
        assertNull(out.card)
        assertEquals(IndiaStageParser.AbstainReason.PROMO,
            out.abstain)
    }

    @Test fun promoTailDoesNotKillStrongStage() {
        val card = stage(
            "in.swiggy.android", "Order on the way",
            "Your order is on the way. " +
                "Get 50% off your next order").card!!
        assertEquals(IndiaStageParser.Stage.ON_THE_WAY, card.stage)
    }

    @Test fun paymentAbstains() {
        val out = stage(
            "in.swiggy.android", "Payment successful",
            "₹499 paid via UPI. Order confirmed")
        assertNull(out.card)
        assertEquals(IndiaStageParser.AbstainReason.PAYMENT,
            out.abstain)
    }

    @Test fun bareAmountOnOrderStillParses() {
        val card = stage(
            "com.application.zomato", "Order confirmed",
            "Order total ₹499. Restaurant is preparing")
            .card!!
        assertEquals(IndiaStageParser.Stage.PREPARING, card.stage)
    }

    @Test fun foodOtpAbstains() {
        val out = stage(
            "com.zeptoconsumerapp", "Arriving in 5 min",
            "Share OTP 123456 with the delivery partner")
        assertNull(out.card)
        assertEquals(IndiaStageParser.AbstainReason.OTP,
            out.abstain)
    }

    @Test fun cancelledPlusDeliveredIsAmbiguous() {
        val out = stage(
            "com.flipkart.android", "Order update",
            "Order cancelled. Order delivered")
        assertNull(out.card)
        assertEquals(IndiaStageParser.AbstainReason.AMBIGUOUS,
            out.abstain)
    }

    @Test fun unknownProviderAbstains() {
        val out = stage(
            "com.example.foodclone", "Order delivered",
            "Your food is on the way")
        assertNull(out.card)
        assertEquals(
            IndiaStageParser.AbstainReason.UNKNOWN_PROVIDER,
            out.abstain)
    }

    @Test fun mapsOwnedByNavigationFlow() {
        val out = stage(
            "com.google.android.apps.maps", "Next stop",
            "Next station: Andheri, platform 3")
        assertNull(out.card)
        assertEquals(IndiaStageParser.AbstainReason.OTHER_FLOW,
            out.abstain)
    }

    @Test fun emptyAndNoStageAbstain() {
        assertEquals(IndiaStageParser.AbstainReason.EMPTY,
            stage("in.swiggy.android", "", "").abstain)
        val out = stage(
            "in.swiggy.android", "Update on your order",
            "Tap to see details")
        assertNull(out.card)
        assertEquals(IndiaStageParser.AbstainReason.NO_STAGE,
            out.abstain)
    }

    @Test fun detailIsRedacted() {
        val card = stage(
            "com.application.zomato", "Order on the way",
            "Rider on the way. Call 9876543210 or " +
                "rider@example.com").card!!
        assertFalse(card.detail.contains("9876543210"))
        assertFalse(card.detail.contains("rider@example.com"))
    }


    // -- Download parser --------------------------------------------

    private fun download(
        pkg: String, title: String, text: String,
        extrasPercent: Int? = null,
        extrasIndeterminate: Boolean = false
    ) = DownloadTextParser.parse(
        DownloadTextParser.Input(
            pkg, title, text,
            extrasPercent = extrasPercent,
            extrasIndeterminate = extrasIndeterminate))

    @Test fun chromeTextOnlyProgress() {
        val card = download(
            "com.android.chrome", "movie.mp4",
            "Downloading · 45% · 12 MB / 27 MB · " +
                "1.2 MB/s · 12 sec left")!!
        assertEquals(DownloadTextParser.State.DOWNLOADING,
            card.state)
        assertEquals(45, card.percent)
        assertEquals("movie.mp4", card.fileName)
        assertEquals("12 MB", card.bytesDoneText)
        assertEquals("27 MB", card.bytesTotalText)
        assertEquals("1.2 MB/s", card.speedText)
        assertEquals("12 sec left", card.etaText)
        assertEquals(DownloadTextParser.SourceKind.BROWSER,
            card.sourceKind)
        assertFalse(card.indeterminate)
    }

    @Test fun bytesOnlyDerivesPercent() {
        val card = download(
            "org.mozilla.firefox", "files.zip",
            "Downloading 25 MB of 100 MB")!!
        assertEquals(25, card.percent)
        assertTrue("percent_bytes" in card.signals)
    }

    @Test fun browserIndeterminateTextOnly() {
        val card = download(
            "com.brave.browser", "Downloading file…", "")!!
        assertNull(card.percent)
        assertTrue(card.indeterminate)
    }

    @Test fun unknownAppBareDownloadingAbstains() {
        assertNull(download(
            "com.example.random", "Downloading…", ""))
    }

    @Test fun appFilenameIndeterminateParses() {
        val card = download(
            "com.example.files", "report.pdf", "Downloading…")!!
        assertEquals("report.pdf", card.fileName)
        assertTrue(card.indeterminate)
    }

    @Test fun extrasPercentFallback() {
        val card = download(
            "com.example.files", "app.apk", "Downloading",
            extrasPercent = 70)!!
        assertEquals(70, card.percent)
        assertTrue("percent_extras" in card.signals)
    }

    @Test fun downloadCompletePausedFailedQueued() {
        val done = download(
            "com.android.chrome", "app.apk",
            "Download complete")!!
        assertEquals(DownloadTextParser.State.COMPLETE, done.state)
        assertEquals(100, done.percent)
        assertTrue(done.isTerminal)
        assertEquals(
            DownloadTextParser.State.PAUSED,
            download("com.android.chrome", "app.apk",
                "Download paused · 30%")!!.state)
        assertEquals(
            DownloadTextParser.State.FAILED,
            download("com.android.chrome", "app.apk",
                "Download failed")!!.state)
        assertEquals(
            DownloadTextParser.State.QUEUED,
            download("com.android.chrome", "app.apk",
                "Download queued")!!.state)
    }

    @Test fun uploadingParses() {
        val card = download(
            "com.whatsapp", "video.mp4", "Uploading 60%")!!
        assertEquals(DownloadTextParser.State.UPLOADING,
            card.state)
        assertEquals(60, card.percent)
    }

    @Test fun downloadPromoAbstains() {
        assertNull(download(
            "com.example.shop", "Download now",
            "Download our app and get 50% off"))
        assertNull(download(
            "com.example.bank", "Statement ready",
            "Tap to download your statement"))
    }

    @Test fun downloadSensitiveAbstains() {
        assertNull(download(
            "com.example.bank", "Download receipt",
            "Payment successful. Download complete"))
        assertNull(download(
            "com.android.chrome", "file.pdf",
            "Downloading 40%. Your OTP is 123456"))
    }

    @Test fun impossiblePercentAndBytesIgnored() {
        val card = download(
            "com.android.chrome", "file.zip",
            "Downloading 150% · 60 MB / 50 MB")!!
        assertNull(card.percent)
        assertNull(card.bytesDoneText)
        assertTrue(card.indeterminate)
    }

    // -- Try a notification ------------------------------------------

    @Test fun tryExplainsStageCard() {
        val ex = TryNotificationLogic.explain(
            "com.ubercab", "Driver is arriving",
            "KA05MN4321 · 4 min away")
        assertEquals(
            TryNotificationLogic.Verdict.INDIA_STAGE_CARD,
            ex.verdict)
        assertNotNull(ex.stageCard)
        assertTrue(ex.reasons.any { it.contains("KA05MN4321") })
        assertTrue(ex.reasons.any { it.contains("live stage") })
    }

    @Test fun tryOtpNeverEchoesCode() {
        val ex = TryNotificationLogic.explain(
            "com.ubercab", "Your OTP is 123456",
            "Share it with your driver")
        assertEquals(TryNotificationLogic.Verdict.OTP_FLOW,
            ex.verdict)
        assertFalse(ex.reasons.joinToString(" ")
            .contains("123456"))
        assertNull(ex.stageCard)
    }

    @Test fun tryPaymentPromoGenericDownload() {
        assertEquals(
            TryNotificationLogic.Verdict.PAYMENT_FLOW,
            TryNotificationLogic.explain(
                "in.swiggy.android", "Payment successful",
                "₹499 paid via UPI").verdict)
        assertEquals(
            TryNotificationLogic.Verdict.PROMO_FILTERED,
            TryNotificationLogic.explain(
                "com.application.zomato", "50% off",
                "Order now, hungry?").verdict)
        assertEquals(
            TryNotificationLogic.Verdict.GENERIC_NOTIFICATION,
            TryNotificationLogic.explain(
                "com.example.chat", "Hello",
                "See you at 5").verdict)
        val dl = TryNotificationLogic.explain(
            "com.android.chrome", "movie.mp4",
            "Downloading · 45%")
        assertEquals(
            TryNotificationLogic.Verdict.DOWNLOAD_CARD,
            dl.verdict)
        assertEquals(45, dl.downloadCard!!.percent)
    }

    @Test fun tryKnownAppNoStageExplainsNoGuess() {
        val ex = TryNotificationLogic.explain(
            "in.swiggy.android", "Update on your order",
            "Tap to see details")
        assertEquals(
            TryNotificationLogic.Verdict.GENERIC_NOTIFICATION,
            ex.verdict)
        assertTrue(ex.reasons.any {
            it.contains("does not guess") })
    }

    // -- Why didn't it show ------------------------------------------

    @Test fun whyMasterOffIsPrimaryAndAllListed() {
        val d = WhyDidntShowLogic.diagnose(
            WhyDidntShowLogic.Gates(
                masterEnabled = false,
                perAppHidden = true,
                dndOn = true))
        assertFalse(d.wouldShow)
        assertEquals(WhyDidntShowLogic.Reason.MASTER_OFF,
            d.primary.reason)
        assertEquals(
            listOf(
                WhyDidntShowLogic.Reason.MASTER_OFF,
                WhyDidntShowLogic.Reason.PER_APP_HIDDEN,
                WhyDidntShowLogic.Reason.DND),
            d.blockers.map { it.reason })
    }

    @Test fun whyAccessAndListenerStates() {
        assertEquals(
            WhyDidntShowLogic.Reason.NO_NOTIFICATION_ACCESS,
            WhyDidntShowLogic.diagnose(
                WhyDidntShowLogic.Gates(
                    notificationAccessGranted = false,
                    notificationAccessBound = false))
                .primary.reason)
        assertEquals(
            WhyDidntShowLogic.Reason.LISTENER_NOT_BOUND,
            WhyDidntShowLogic.diagnose(
                WhyDidntShowLogic.Gates(
                    notificationAccessBound = false))
                .primary.reason)
    }

    @Test fun whyApLimitedBeatsA11yToggleAdvice() {
        val d = WhyDidntShowLogic.diagnose(
            WhyDidntShowLogic.Gates(
                advancedProtectionLimited = true,
                accessibilityBound = false))
        assertEquals(WhyDidntShowLogic.Reason.AP_LIMITED,
            d.primary.reason)
        assertEquals(1, d.blockers.size)
        assertTrue(d.primary.body.contains(
            "off and on will not"))
    }

    @Test fun whyDndAllowedThroughIsNoBlocker() {
        val d = WhyDidntShowLogic.diagnose(
            WhyDidntShowLogic.Gates(
                dndOn = true, dndBlocksIsland = false))
        assertTrue(d.wouldShow)
        assertEquals(WhyDidntShowLogic.Reason.NO_BLOCKER,
            d.primary.reason)
        assertTrue(d.blockers.isEmpty())
    }

    @Test fun whyDuplicateFilteredKeywordSession() {
        assertEquals(
            WhyDidntShowLogic.Reason.DUPLICATE,
            WhyDidntShowLogic.diagnose(
                WhyDidntShowLogic.Gates(duplicate = true))
                .primary.reason)
        val filtered = WhyDidntShowLogic.diagnose(
            WhyDidntShowLogic.Gates(
                filtered = true,
                filterDetail = WhyDidntShowLogic
                    .FilterDetail.PROMO))
        assertEquals(WhyDidntShowLogic.Reason.FILTERED,
            filtered.primary.reason)
        assertTrue(filtered.primary.body.contains("promotion"))
        assertEquals(
            WhyDidntShowLogic.Reason.KEYWORD_AUTO_DISMISS,
            WhyDidntShowLogic.diagnose(
                WhyDidntShowLogic.Gates(
                    keywordAutoDismissed = true))
                .primary.reason)
        assertEquals(
            WhyDidntShowLogic.Reason.SESSION_HIDDEN,
            WhyDidntShowLogic.diagnose(
                WhyDidntShowLogic.Gates(sessionHidden = true))
                .primary.reason)
        assertEquals(
            WhyDidntShowLogic.Reason.INTEGRATION_OFF,
            WhyDidntShowLogic.diagnose(
                WhyDidntShowLogic.Gates(
                    integrationEnabled = false))
                .primary.reason)
    }

}
