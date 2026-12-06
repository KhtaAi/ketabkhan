package com.ketabkhan.app.domain.text

import org.junit.Assert.assertEquals
import org.junit.Test

class PersianCompoundDictionaryTest {

  @Test
  fun `restores exact glued required Persian compounds to ZWNJ form`() {
    val expectedMappings = listOf(
      "نقلقول" to "نقل\u200Cقول",
      "روبهرو" to "روبه\u200Cرو",
      "گفتوگو" to "گفت\u200Cوگو",
      "رفتوآمد" to "رفت\u200Cوآمد",
      "بینالمللی" to "بین\u200Cالمللی",
      "بهاستثنای" to "به\u200Cاستثنای",
      "بهویژه" to "به\u200Cویژه",
      "همچنین" to "هم\u200Cچنین",
      "هیچگاه" to "هیچ\u200Cگاه",
      "هیچوقت" to "هیچ\u200Cوقت",
      "کتابخانه" to "کتاب\u200Cخانه",
      "دانشگاه" to "دانش\u200Cگاه",
      "پژوهشگاه" to "پژوهش\u200Cگاه",
      "روششناسی" to "روش\u200Cشناسی",
    )

    for ((glued, expected) in expectedMappings) {
      assertEquals("Failed for compound '$glued'", expected, PersianCompoundDictionary.restoreExactToken(glued))
    }
  }

  @Test
  fun `applies mapping only when full token matches glued compound`() {
    assertEquals(
      "در دانش\u200Cگاه شهر نقل\u200Cقول تازه‌ای روبه\u200Cرو شد و هم\u200Cچنین روش\u200Cشناسی تغییر یافت.",
      PersianCompoundDictionary.restoreInText(
        "در دانشگاه شهر نقلقول تازه‌ای روبهرو شد و همچنین روششناسی تغییر یافت."
      ),
    )

    // Partial tokens or already-separated forms remain untouched
    assertEquals("کتابخانه‌ای", PersianCompoundDictionary.restoreExactToken("کتابخانه‌ای"))
    assertEquals("سخنانی بدون هیچگونه نقل", PersianCompoundDictionary.restoreInText("سخنانی بدون هیچگونه نقل"))
  }

  @Test
  fun `restores phase 8 expanded compounds and spaced variants`() {
    val phase8Mappings = listOf(
      "راهحل" to "راه\u200Cحل",
      "عقبمانده" to "عقب\u200Cمانده",
      "عقبماندگی" to "عقب\u200Cماندگی",
      "عقبافتادگی" to "عقب\u200Cافتادگی",
      "دستکم" to "دست\u200Cکم",
      "کمکم" to "کم\u200Cکم",
      "یکباره" to "یک\u200Cباره",
      "همهجا" to "همه\u200Cجا",
      "همهکس" to "همه\u200Cکس",
      "آبوهوا" to "آب\u200Cوهوا",
      "دستاندرکاران" to "دست\u200Cاندرکاران",
    )
    for ((glued, expected) in phase8Mappings) {
      assertEquals("Failed for phase 8 compound '$glued'", expected, PersianCompoundDictionary.restoreExactToken(glued))
    }

    assertEquals("عقب\u200Cمانده", PersianZwnjRestorer.restore("عقب مانده"))
  }
}
