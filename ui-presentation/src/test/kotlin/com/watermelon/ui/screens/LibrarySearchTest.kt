package com.watermelon.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySearchTest {
    @Test fun emptyQueryMatches() {
        assertTrue(matchesLibraryQuery("   ", "movie"))
    }

    @Test fun caseInsensitiveTermsCanMatchAcrossFields() {
        assertTrue(matchesLibraryQuery("  MOVIE   mp4 ", "My Movie", "mp4"))
        assertFalse(matchesLibraryQuery("movie mkv", "My Movie", "mp4"))
    }

    @Test fun nonLatinNamesMatchWithoutTransliteration() {
        assertTrue(matchesLibraryQuery("فیلم", "فیلم خانوادگی"))
        assertTrue(matchesLibraryQuery("فيديو", "فيديو جديد"))
    }
}
