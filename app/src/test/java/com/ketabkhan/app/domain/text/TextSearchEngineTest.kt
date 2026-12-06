package com.ketabkhan.app.domain.text

import com.ketabkhan.app.data.pdf.ExtractedPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextSearchEngineTest {

  @Test
  fun `returns empty list when query is empty or shorter than 2 characters`() {
    val pages = listOf(
      ExtractedPage(pageNumber = 1, cleanedText = "این یک متن آزمایشی است.", isEmpty = false, charCount = 22),
    )
    assertTrue(TextSearchEngine.searchInPages(pages, "").isEmpty())
    assertTrue(TextSearchEngine.searchInPages(pages, "ا").isEmpty())
    assertTrue(TextSearchEngine.searchInPages(pages, "   ").isEmpty())
    assertTrue(TextSearchEngine.searchInPages(pages, "مَ").isEmpty())
  }

  @Test
  fun `finds simple word match and computes valid matchIndex and snippet`() {
    val pages = listOf(
      ExtractedPage(
        pageNumber = 1,
        cleanedText = "در این کتاب درباره تاریخ معاصر و تحولات فرهنگی گفتگو شده است.",
        isEmpty = false,
        charCount = 60,
      ),
    )
    val results = TextSearchEngine.searchInPages(pages, "تحولات")
    assertEquals(1, results.size)
    val result = results[0]
    assertEquals(1, result.pageNumber)
    assertEquals(
      "تحولات",
      result.matchedText.substring(result.matchIndex, result.matchIndex + result.length),
    )
  }

  @Test
  fun `performs case insensitive search for Latin text`() {
    val pages = listOf(
      ExtractedPage(
        pageNumber = 2,
        cleanedText = "All Rights Reserved by KetabKhan Publishing.",
        isEmpty = false,
        charCount = 44,
      ),
    )
    val lowerQueryResults = TextSearchEngine.searchInPages(pages, "ketabkhan")
    assertEquals(1, lowerQueryResults.size)
    assertEquals(2, lowerQueryResults[0].pageNumber)
    assertEquals(
      "KetabKhan",
      lowerQueryResults[0].matchedText.substring(
        lowerQueryResults[0].matchIndex,
        lowerQueryResults[0].matchIndex + lowerQueryResults[0].length,
      ),
    )

    val upperQueryResults = TextSearchEngine.searchInPages(pages, "RIGHTS")
    assertEquals(1, upperQueryResults.size)
    assertEquals(
      "Rights",
      upperQueryResults[0].matchedText.substring(
        upperQueryResults[0].matchIndex,
        upperQueryResults[0].matchIndex + upperQueryResults[0].length,
      ),
    )
  }

  @Test
  fun `performs diacritic insensitive search for Persian text`() {
    val pages = listOf(
      ExtractedPage(
        pageNumber = 1,
        cleanedText = "کتابخانه‌ی مرکزی دارای مَتْن مهمی است.",
        isEmpty = false,
        charCount = 38,
      ),
    )
    val resultsFromPlain = TextSearchEngine.searchInPages(pages, "متن")
    assertEquals(1, resultsFromPlain.size)
    assertEquals(1, resultsFromPlain[0].pageNumber)
    assertTrue(resultsFromPlain[0].matchedText.contains("متن"))

    val resultsFromDiacritic = TextSearchEngine.searchInPages(pages, "مَتْن")
    assertEquals(1, resultsFromDiacritic.size)
    assertEquals(1, resultsFromDiacritic[0].pageNumber)
  }

  @Test
  fun `supports both persian and latin digits interchangeably`() {
    val pages = listOf(
      ExtractedPage(pageNumber = 1, cleanedText = "فصل ۱۲ و بخش ۳۴ در کتاب وجود دارد.", isEmpty = false, charCount = 33),
      ExtractedPage(pageNumber = 2, cleanedText = "فصل 12 ادامه دارد.", isEmpty = false, charCount = 18),
    )
    val resultsPersian = TextSearchEngine.searchInPages(pages, "۱۲")
    assertEquals(2, resultsPersian.size)
    assertEquals(1, resultsPersian[0].pageNumber)
    assertEquals(2, resultsPersian[1].pageNumber)

    val resultsLatin = TextSearchEngine.searchInPages(pages, "12")
    assertEquals(2, resultsLatin.size)
    assertEquals(1, resultsLatin[0].pageNumber)
    assertEquals(2, resultsLatin[1].pageNumber)
  }

  @Test
  fun `searches across multiple pages and builds bounded context window around matches`() {
    val longPrefix = "الف ".repeat(30)
    val longSuffix = " ب".repeat(30)
    val pages = listOf(
      ExtractedPage(pageNumber = 1, cleanedText = "${longPrefix}تاریخ ایران${longSuffix}", isEmpty = false, charCount = 200),
      ExtractedPage(pageNumber = 2, cleanedText = "صفحه دوم هیچ ارتباطی با موضوع ندارد.", isEmpty = false, charCount = 36),
      ExtractedPage(pageNumber = 3, cleanedText = "تاریخ علم و تاریخ فرهنگ بسیار غنی است.", isEmpty = false, charCount = 39),
    )
    val results = TextSearchEngine.searchInPages(pages, "تاریخ")
    assertEquals(3, results.size)
    assertEquals(1, results[0].pageNumber)
    assertTrue(results[0].matchedText.startsWith("…"))
    assertTrue(results[0].matchedText.endsWith("…"))
    assertEquals(3, results[1].pageNumber)
    assertEquals(3, results[2].pageNumber)
  }
}
