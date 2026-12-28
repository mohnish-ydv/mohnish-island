package com.mohnish.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Assistant tile: selected default opens directly, no picker. */
class AssistantLogicTest {

    @Test fun packageOfParsesFlattenedComponents() {
        assertEquals(
            "com.google.android.googlequicksearchbox",
            AssistantLogic.packageOf(
                "com.google.android.googlequicksearchbox/" +
                    "com.google.android.voiceinteraction" +
                    ".GsaVoiceInteractionService"))
        assertEquals(
            "com.example.assist",
            AssistantLogic.packageOf("com.example.assist/.AssistActivity"))
        assertNull(AssistantLogic.packageOf(""))
        assertNull(AssistantLogic.packageOf(null))
        assertNull(AssistantLogic.packageOf("none"))
        assertNull(AssistantLogic.packageOf("/.AssistActivity"))
    }

    @Test fun holderPrefersSelectedAssistantSetting() {
        // Even if ACTION_ASSIST would resolve elsewhere (or to
        // the resolver), the selected holder wins and the
        // intent gets pinned to it: no chooser.
        assertEquals(
            "com.example.assist",
            AssistantLogic.holderPackage(
                assistantSetting = "com.example.assist/.AssistActivity",
                voiceSetting = "",
                resolvedPackage = "android",
                resolvedClass =
                    "com.android.internal.app.ResolverActivity"))
        assertEquals(
            "com.example.voice",
            AssistantLogic.holderPackage(
                assistantSetting = "",
                voiceSetting = "com.example.voice/.VoiceService",
                resolvedPackage = "com.other.app",
                resolvedClass = "com.other.app.AssistActivity"))
    }

    @Test fun holderFallsBackOnlyToRealPreferredHandler() {
        assertEquals(
            "com.other.app",
            AssistantLogic.holderPackage(
                assistantSetting = "",
                voiceSetting = "",
                resolvedPackage = "com.other.app",
                resolvedClass = "com.other.app.AssistActivity"))
    }

    @Test fun noSelectionAndResolverOnlyMeansNoHolder() {
        // None selected: launching the resolver would be the
        // picker dialog, so there is no holder and the tile
        // toasts instead.
        assertNull(
            AssistantLogic.holderPackage(
                assistantSetting = "",
                voiceSetting = "",
                resolvedPackage = "android",
                resolvedClass =
                    "com.android.internal.app.ResolverActivity"))
        assertNull(
            AssistantLogic.holderPackage(
                assistantSetting = null,
                voiceSetting = null,
                resolvedPackage = null,
                resolvedClass = null))
    }

    @Test fun resolverDetection() {
        assertTrue(AssistantLogic.isResolver(
            "android", "com.android.internal.app.ResolverActivity"))
        assertTrue(AssistantLogic.isResolver(
            "com.android.systemui",
            "com.android.internal.app.ChooserActivity"))
        assertFalse(AssistantLogic.isResolver(
            "com.example.assist", "com.example.assist.AssistActivity"))
    }

    @Test fun assistActivityComponentOnlyForActivityType() {
        assertEquals(
            "com.example.assist" to
                "com.example.assist.AssistActivity",
            AssistantLogic.assistActivityComponent(
                "com.example.assist/.AssistActivity", ""))
        assertEquals(
            "com.example.assist" to "org.other.FullActivity",
            AssistantLogic.assistActivityComponent(
                "com.example.assist/org.other.FullActivity", null))
        // Service-type: the assistant component is a
        // VoiceInteractionService, not a launchable activity.
        assertNull(
            AssistantLogic.assistActivityComponent(
                "com.example.voice/.VoiceService",
                "com.example.voice/.VoiceService"))
        assertNull(AssistantLogic.assistActivityComponent("", ""))
        assertNull(AssistantLogic.assistActivityComponent(null, null))
    }

    @Test fun geminiHolderLaunchesGeminiNotGoogleApp() {
        val plan = AssistantLogic.routePlan(
            holder = AssistantLogic.GOOGLE_PKG,
            assistantSetting =
                AssistantLogic.GOOGLE_PKG + "/.VoiceService",
            voiceSetting =
                AssistantLogic.GOOGLE_PKG + "/.VoiceService",
            geminiInstalled = true,
            assistActivities = listOf(
                "com.google.SearchActivity"))
        assertEquals(
            AssistantLogic.Route.LaunchApp(
                AssistantLogic.GEMINI_PKG),
            plan.first())
        // Google app launch is last resort only.
        assertEquals(
            AssistantLogic.Route.LaunchApp(
                AssistantLogic.GOOGLE_PKG),
            plan.last())
    }

    @Test fun selfHolderTileOpensGeminiNotToolbox() {
        // We hold the role (Hold Power -> Toolbox): the
        // Assistant tile must never summon ourselves.
        assertEquals(
            AssistantLogic.TilePlan.GEMINI_APP,
            AssistantLogic.selfTilePlan(
                holder = "com.mohnish.island",
                ownPackage = "com.mohnish.island",
                roleHeldBySelf = true,
                geminiInstalled = true))
        // OEM that does not mirror the holder: role-held
        // alone still guards the loop.
        assertEquals(
            AssistantLogic.TilePlan.GEMINI_APP,
            AssistantLogic.selfTilePlan(
                holder = null,
                ownPackage = "com.mohnish.island",
                roleHeldBySelf = true,
                geminiInstalled = true))
        assertEquals(
            AssistantLogic.TilePlan.GEMINI_MISSING,
            AssistantLogic.selfTilePlan(
                holder = "com.mohnish.island",
                ownPackage = "com.mohnish.island",
                roleHeldBySelf = true,
                geminiInstalled = false))
        // Someone else holds it: normal routing.
        assertEquals(
            AssistantLogic.TilePlan.NORMAL,
            AssistantLogic.selfTilePlan(
                holder = AssistantLogic.GOOGLE_PKG,
                ownPackage = "com.mohnish.island",
                roleHeldBySelf = false,
                geminiInstalled = true))
    }

    @Test fun explicitAssistActivityBeatsImplicit() {
        val plan = AssistantLogic.routePlan(
            holder = "com.example.assist",
            assistantSetting =
                "com.example.assist/.AssistActivity",
            voiceSetting = "",
            geminiInstalled = false,
            assistActivities = emptyList())
        assertEquals(
            AssistantLogic.Route.Component(
                "com.example.assist",
                "com.example.assist.AssistActivity"),
            plan.first())
    }
}
