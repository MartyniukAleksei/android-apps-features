package com.martyniuk.ytshortsblocker

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsLabelMatcherTest {

    @Test
    fun matchesStandardShortsLabels() {
        assertTrue(ShortsLabelMatcher.isShortsTabLabel("Shorts"))
        assertTrue(ShortsLabelMatcher.isShortsTabLabel("shorts"))
        assertTrue(ShortsLabelMatcher.isShortsTabLabel("  Shorts  "))
        assertTrue(ShortsLabelMatcher.isShortsTabLabel("Shorts, new content available"))
        assertTrue(ShortsLabelMatcher.isShortsTabLabel("Shorts, вкладка 2 из 5"))
        assertTrue(ShortsLabelMatcher.isShortsTabLabel("Shorts: есть новые видео"))
        assertTrue(ShortsLabelMatcher.isShortsTabLabel("Shorts (2)"))
    }

    @Test
    fun rejectsUnrelatedLabels() {
        assertFalse(ShortsLabelMatcher.isShortsTabLabel(null))
        assertFalse(ShortsLabelMatcher.isShortsTabLabel(""))
        assertFalse(ShortsLabelMatcher.isShortsTabLabel("Home"))
        assertFalse(ShortsLabelMatcher.isShortsTabLabel("Главная"))
        assertFalse(ShortsLabelMatcher.isShortsTabLabel("Subscriptions"))
        assertFalse(ShortsLabelMatcher.isShortsTabLabel("You"))
        assertFalse(ShortsLabelMatcher.isShortsTabLabel("Shortcut"))
        assertFalse(ShortsLabelMatcher.isShortsTabLabel("How to make YouTube Shorts"))
    }

    @Test
    fun validatesBottomNavigationTabBounds() {
        // Standard 1080x2400 screen, 5 tabs across bottom bar
        assertTrue(
            ShortsLabelMatcher.isValidBottomTabBounds(
                left = 216,
                top = 2190,
                right = 432,
                bottom = 2330,
                screenWidth = 1080,
                screenHeight = 2400
            )
        )

        // Reject element near top of screen (e.g. home feed shelf title)
        assertFalse(
            ShortsLabelMatcher.isValidBottomTabBounds(
                left = 24,
                top = 420,
                right = 240,
                bottom = 500,
                screenWidth = 1080,
                screenHeight = 2400
            )
        )

        // Reject overly wide container
        assertFalse(
            ShortsLabelMatcher.isValidBottomTabBounds(
                left = 0,
                top = 2190,
                right = 1080,
                bottom = 2330,
                screenWidth = 1080,
                screenHeight = 2400
            )
        )
    }
}
