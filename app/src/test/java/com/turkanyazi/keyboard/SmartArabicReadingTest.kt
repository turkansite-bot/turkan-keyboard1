package com.turkanyazi.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

/** Conventional (everyday) Arabic-script spelling read back into Latin. Expected values were
 *  produced by the reference prototype in the project notes and checked by hand. */
class SmartArabicReadingTest {

    private val lexicon = ArabicLexicon(
        listOf(
            "Azərbaycan", "türkcə", "salam", "Təbriz", "sən", "mən", "yaxşı", "ev", "iş", "gün", "ana",
            "dağ", "qardaş", "bir", "iki", "üç", "beş", "uşaq", "yazmaq", "oxumaq", "kitab", "çox", "yeni",
            "el", "gəl", "gəlmək", "şəhər", "Tehran", "işıq", "dost", "gözəl", "gecə", "sevgi", "gəlirəm"
        )
    )

    private fun read(s: String) = ScriptConverter.arabicToLatinSmart(s, lexicon)

    @Test fun wordsInTheDictionaryAreFoundEvenWithoutWrittenVowels() {
        val cases = listOf(
            "تورکجه" to "türkcə", "آذربایجان" to "Azərbaycan", "سلام" to "salam", "تبریز" to "Təbriz",
            "سن" to "sən", "من" to "mən", "یاخشی" to "yaxşı", "ائو" to "ev", "ایش" to "iş", "گون" to "gün",
            "آنا" to "ana", "داغ" to "dağ", "قارداش" to "qardaş", "اوچ" to "üç", "اوشاق" to "uşaq",
            "ایشیق" to "işıq", "شهر" to "şəhər", "تهران" to "Tehran"
        )
        for ((arabic, latin) in cases) assertEquals(arabic, latin, read(arabic))
    }

    @Test fun stemPlusSuffix() {
        val cases = listOf(
            "ائوده" to "evdə", "کیتابلار" to "kitablar", "گلمک" to "gəlmək", "اوشاقلار" to "uşaqlar",
            "داغدا" to "dağda", "سنین" to "sənin", "گلیرم" to "gəlirəm", "تورکجه\u200Cسی" to "türkcəsi"
        )
        for ((arabic, latin) in cases) assertEquals(arabic, latin, read(arabic))
    }

    @Test fun sentencesKeepPunctuationAndDigits() {
        assertEquals("salam, mən Təbrizdən gəlirəm! 123", read("سلام، من تبریزدن گلیرم! ۱۲۳"))
    }

    @Test fun unknownWordsUseVowelHarmonyRules() {
        val cases = listOf(
            "قارداشلیق" to "qardaşlıq", "گؤروشمک" to "görüşmək", "اوخویورام" to "oxuyuram",
            "یاشاسین" to "yaşasın", "سن" to "sən", "من" to "mən", "ایشلر" to "işlər"
        )
        for ((arabic, latin) in cases) assertEquals(arabic, latin, ScriptConverter.arabicToLatinSmart(arabic))
    }

    @Test fun keyboardOwnOutputStaysExactlyReversible() {
        val text = "salam, nec\u0259s\u0259n? \u0131 i y o \u00F6 u \u00FC v"
        val arabic = ScriptConverter.latinToArabic(text)
        assertEquals(ScriptConverter.arabicToLatin(arabic), ScriptConverter.arabicToLatinSmart(arabic, lexicon))
    }

    @Test fun ainBecomesSchwaAndHamzaIsDropped() {
        assertEquals("\u0259mr", ScriptConverter.arabicToLatin("\u0639\u0645\u0631"))
        assertEquals("cz", ScriptConverter.arabicToLatin("\u062C\u0632\u0621"))
    }

    @Test fun madaAlefIsAAndPlainInitialAlefIsSchwa() {
        assertEquals("ana", read("\u0622\u0646\u0627"))
        assertEquals("\u0259l", ScriptConverter.arabicToLatinSmart("\u0627\u0644"))
        assertEquals("el", ScriptConverter.arabicToLatinSmart("\u0627\u0626\u0644"))
    }
}
