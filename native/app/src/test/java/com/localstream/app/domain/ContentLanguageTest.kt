package com.localstream.app.domain

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class ContentLanguageTest {

    private fun system(tag: String) =
        ContentLanguage.resolve(ContentLanguage.SYSTEM, Locale.forLanguageTag(tag))

    @Test
    fun `the phone language is used until another one is chosen`() {
        assertEquals("en-US", system("en-US"))
        assertEquals("fr-CA", system("fr-CA"))
        assertEquals("de-DE", ContentLanguage.resolve("de-DE", Locale.FRANCE))
    }

    @Test
    fun `a country or a language that is not listed still works`() {
        assertEquals("fr-FR", system("fr-BE"))
        assertEquals("en-US", system("en"))
        assertEquals("zh-CN", system("zh-Hans-SG"))
        assertEquals("sv", system("sv-SE"))
    }

    @Test
    fun `subtitles are searched in the language and in English`() {
        assertEquals("en,fr", ContentLanguage.subtitleCodes("fr-FR"))
        assertEquals("en", ContentLanguage.subtitleCodes("en-US"))
        assertEquals("en,pt-br", ContentLanguage.subtitleCodes("pt-BR"))
    }

    @Test
    fun `each language is named in its own words`() {
        assertEquals("Français (France)", ContentLanguage.displayName("fr-FR"))
    }
}
