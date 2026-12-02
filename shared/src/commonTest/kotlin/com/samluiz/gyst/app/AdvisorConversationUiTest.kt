package com.samluiz.gyst.app

import com.samluiz.gyst.domain.service.AdvisorProviderPresetId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AdvisorConversationUiTest {
    @Test
    fun blankConversationTitleUsesLocalizedFallback() {
        assertEquals("Nova conversa", displayConversationTitle("   ", "Nova conversa"))
        assertEquals("New conversation", displayConversationTitle(null, "New conversation"))
    }

    @Test
    fun manualConversationTitleIsTrimmed() {
        assertEquals("Emergency fund", displayConversationTitle("  Emergency fund  ", "New conversation"))
    }

    @Test
    fun everyProviderPresetHasNonEmptyLocalizedGuideInPtAndEn() {
        listOf("pt", "en").forEach { lang ->
            val s = appStringsForLanguage(lang)
            assertTrue(s.advisorDisconnectedTitle.isNotBlank())
            assertTrue(s.advisorDisconnectedBody.isNotBlank())
            assertTrue(s.advisorConnectCta.isNotBlank())
            AdvisorProviderPresetId.entries.forEach { presetId ->
                val guide = advisorProviderGuideText(presetId, s)
                assertTrue(guide.length >= 25, "Guide too short for $presetId ($lang): $guide")
            }
        }
    }
}
