package com.reel.tv.ui.home

import com.reel.core.model.HomeSectionPref
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvHomeSectionPolicyTest {

    @Test
    fun defaultSections_hasShortDramaDisabledByDefault() {
        val resolved = TvHomeSectionPolicy.resolveSections(emptyList())
        val shortDrama = resolved.firstOrNull { it.id == TvHomeSectionPolicy.SHORT_DRAMA_ID }
        assertTrue(shortDrama != null)
        assertFalse(shortDrama!!.enabled)
    }

    @Test
    fun savedSections_respectsUserEnablingShortDrama() {
        val saved = listOf(HomeSectionPref(TvHomeSectionPolicy.SHORT_DRAMA_ID, "短剧精选", enabled = true))
        val resolved = TvHomeSectionPolicy.resolveSections(saved)
        val shortDrama = resolved.first { it.id == TvHomeSectionPolicy.SHORT_DRAMA_ID }
        assertTrue(shortDrama.enabled)
    }
}
