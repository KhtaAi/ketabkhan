package com.ketabkhan.app.domain.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PersianSpeechNormalizerTest {

  @Test
  fun `converts simple, multi-digit, and up to billion scale numbers to Persian words`() {
    assertEquals("پنج", PersianSpeechNormalizer.normalize("۵"))
    assertEquals("پنج", PersianSpeechNormalizer.normalize("5"))
    assertEquals("پنج", PersianSpeechNormalizer.normalize("٥"))
    assertEquals("هزار و دویست و نود و نه", PersianSpeechNormalizer.normalize("۱۲۹۹"))
    assertEquals("دو میلیون و پانصد هزار", PersianSpeechNormalizer.normalize("۲۵۰۰۰۰۰"))
    assertEquals(
      "یک میلیارد و دویست و سی و چهار میلیون و پانصد و شصت و هفت هزار و هشتصد و نود",
      PersianSpeechNormalizer.normalize("1234567890"),
    )
  }

  @Test
  fun `converts zero cleanly`() {
    assertEquals("صفر", PersianSpeechNormalizer.normalize("۰"))
    assertEquals("صفر", PersianSpeechNormalizer.normalize("0"))
  }

  @Test
  fun `converts decimals with both Persian momayyez and ASCII dot`() {
    assertEquals("سه ممیز چهارده", PersianSpeechNormalizer.normalize("۳٫۱۴"))
    assertEquals("سه ممیز چهارده", PersianSpeechNormalizer.normalize("3.14"))
    assertEquals("صفر ممیز پنج", PersianSpeechNormalizer.normalize("۰٫۵"))
    assertEquals("سه ممیز صفر پنج", PersianSpeechNormalizer.normalize("۳٫۰۵"))
  }

  @Test
  fun `converts percentages with both Persian and ASCII percent symbols`() {
    assertEquals("شصت درصد", PersianSpeechNormalizer.normalize("۶۰٪"))
    assertEquals("شصت درصد", PersianSpeechNormalizer.normalize("60%"))
    assertEquals("سه ممیز پنج درصد", PersianSpeechNormalizer.normalize("۳٫۵ ٪"))
  }

  @Test
  fun `converts slash-separated dates and fractions part by part`() {
    assertEquals(
      "هزار و سیصد و نود و نه دو پانزده",
      PersianSpeechNormalizer.normalize("۱۳۹۹/۰۲/۱۵"),
    )
    assertEquals("یک دو", PersianSpeechNormalizer.normalize("1/2"))
  }

  @Test
  fun `converts attached ordinals while leaving distinct words separate`() {
    assertEquals("پانزدهمین", PersianSpeechNormalizer.normalize("۱۵مین"))
    assertEquals("پانزدهمین", PersianSpeechNormalizer.normalize("۱۵\u200Cمین"))
    assertEquals("سومین", PersianSpeechNormalizer.normalize("۳مین"))
    assertEquals("بیست و سوم", PersianSpeechNormalizer.normalize("۲۳م"))
    assertEquals("یکم", PersianSpeechNormalizer.normalize("۱م"))
    assertEquals("سی امین", PersianSpeechNormalizer.normalize("۳۰مین"))
    assertEquals("دوازده متر", PersianSpeechNormalizer.normalize("۱۲متر"))
  }

  @Test
  fun `converts negative numbers while keeping range hyphens as pauses`() {
    assertEquals("منفی دوازده", PersianSpeechNormalizer.normalize("-۱۲"))
    assertEquals("دمای منفی پنج درجه", PersianSpeechNormalizer.normalize("دمای (-۵) درجه"))
    assertEquals("منفی سه ممیز چهارده", PersianSpeechNormalizer.normalize("-۳٫۱۴"))
    assertEquals(
      "هزار و دویست و نود و نه هزار و سیصد",
      PersianSpeechNormalizer.normalize("۱۲۹۹-۱۳۰۰"),
    )
  }

  @Test
  fun `strips all punctuation and enclosures in realistic sentence while preserving parenthetical content`() {
    val input = "در سال ۱۲۹۹، رضاخان (۶۰٪) به «تهران» رفت؛..."
    val actual = PersianSpeechNormalizer.normalize(input)
    assertEquals(
      "در سال هزار و دویست و نود و نه رضاخان شصت درصد به تهران رفت",
      actual,
    )
    assertFalse(actual.any { it.isDigit() })
    assertFalse(actual.contains('،'))
    assertFalse(actual.contains('('))
    assertFalse(actual.contains(')'))
    assertFalse(actual.contains('«'))
    assertFalse(actual.contains('»'))
    assertFalse(actual.contains('؛'))
    assertFalse(actual.contains('.'))
  }

  @Test
  fun `normalizes hamza carriers and heh-hamza into attached heh-yeh`() {
    assertEquals("صفحهی اول", PersianSpeechNormalizer.normalize("صفحهٔ اول"))
    assertEquals("خانهی پدری", PersianSpeechNormalizer.normalize("خانۀ پدری"))
    assertEquals("مساله سوال و رییس جز شی", PersianSpeechNormalizer.normalize("مسأله، سؤال و رئیس؛ جزء شیء"))
    assertEquals("انسان", PersianSpeechNormalizer.normalize("إنسان"))
    assertEquals("امر", PersianSpeechNormalizer.normalize("ٱمر"))
  }

  @Test
  fun `strips ZWNJ, zero-width, tatweel, diacritics, and bidi isolates while keeping Latin words untouched`() {
    val input = "\u2066می\u200Cزَد\u2069 و نوش\u200Cآفرین\u200B بـا cilla\uFEFF"
    val actual = PersianSpeechNormalizer.normalize(input)
    assertEquals("میزد و نوشآفرین با cilla", actual)
    assertFalse(actual.contains('\u200C'))
    assertFalse(actual.contains('\u2066'))
    assertFalse(actual.contains('\u2069'))
    assertFalse(actual.contains('\u0640'))
  }

  @Test
  fun `normalization is strictly idempotent`() {
    val samples = listOf(
      "در سال ۱۲۹۹، رضاخان (۶۰٪) به «تهران» رفت؛...",
      "صفحهٔ ۱۵‌مین از ۱۳۹۹/۰۲/۱۵ تا دمای -۳٫۱۴ درجه و cilla",
      "سؤال، رئیس، مسأله و جزء",
      "«...—–-*•»",
    )
    for (sample in samples) {
      val once = PersianSpeechNormalizer.normalize(sample)
      val twice = PersianSpeechNormalizer.normalize(once)
      assertEquals("Not idempotent for: $sample", once, twice)
    }
  }

  @Test
  fun `punctuation-only or control-only input produces empty string`() {
    assertEquals("", PersianSpeechNormalizer.normalize("،؛:.؟!…«»\"'()[]{}–—-/\\*•"))
    assertEquals("", PersianSpeechNormalizer.normalize("\u200C\u200B\u2066\u2069   "))
    assertEquals("", PersianSpeechNormalizer.normalize("٪"))
    assertEquals(emptyList<SpokenSegment>(), PersianSpeechNormalizer.toSpokenSegments("،؛:.؟!…«»\"'()[]{}–—-/\\*•"))
  }

  @Test
  fun `toSpokenSegments emits 150ms pauses for comma semicolon colon and 250ms for spaced or edge dashes and ellipsis`() {
    assertEquals(150L, PersianSpeechNormalizer.CLAUSE_PAUSE_MS)
    assertEquals(250L, PersianSpeechNormalizer.PARENTHETICAL_PAUSE_MS)
    val commaSegments = PersianSpeechNormalizer.toSpokenSegments("نخست، دوم؛ سوم: چهارم.")
    assertEquals(
      listOf(
        SpokenSegment("نخست", PersianSpeechNormalizer.CLAUSE_PAUSE_MS),
        SpokenSegment("دوم", PersianSpeechNormalizer.CLAUSE_PAUSE_MS),
        SpokenSegment("سوم", PersianSpeechNormalizer.CLAUSE_PAUSE_MS),
        SpokenSegment("چهارم", 0L),
      ),
      commaSegments,
    )

    val dashAndEllipsis = PersianSpeechNormalizer.toSpokenSegments("آغاز — میانه… پایان؟")
    assertEquals(
      listOf(
        SpokenSegment("آغاز", PersianSpeechNormalizer.PARENTHETICAL_PAUSE_MS),
        SpokenSegment("میانه", PersianSpeechNormalizer.PARENTHETICAL_PAUSE_MS),
        SpokenSegment("پایان", 0L),
      ),
      dashAndEllipsis,
    )
  }

  @Test
  fun `spaceless dashes between digits or letters convert to single space without segment pauses`() {
    assertEquals(
      listOf(SpokenSegment("هزار و دویست و نود و نه هزار و سیصد", 0L)),
      PersianSpeechNormalizer.toSpokenSegments("۱۲۹۹-۱۳۰۰"),
    )
    assertEquals(
      listOf(SpokenSegment("خوب بد", 0L)),
      PersianSpeechNormalizer.toSpokenSegments("خوب-بد"),
    )
  }

  @Test
  fun `strips healthy and mirrored reference marks before number conversion and strips edge pauses while max-merging consecutive pauses`() {
    val withMirrored = PersianSpeechNormalizer.toSpokenSegments(
      "- از [11[ تجربه ]2] و (۳( تا )۴) و [۵] رسید؛ ... پایان!"
    )
    assertEquals(
      listOf(
        SpokenSegment("از تجربه و تا و رسید", PersianSpeechNormalizer.PARENTHETICAL_PAUSE_MS),
        SpokenSegment("پایان", 0L),
      ),
      withMirrored,
    )
    val joined = withMirrored.joinToString(" ") { it.spokenText }
    assertFalse(joined.contains("یازده"))
    assertFalse(joined.contains("دو"))
    assertFalse(joined.contains("سه"))
    assertFalse(joined.contains("چهار"))
    assertFalse(joined.contains("پنج"))
    assertEquals(0L, withMirrored.last().pauseAfterMs)
  }

  @Test
  fun `handles realistic Persian sentence with comma, parenthetical dashes, and mirrored reference mark accurately`() {
    val sample = "در بسیاری از داستان های اساطیری و تاریخی، قهرمانان - موسی و عیسی تا کوروش و گیلگمش- حکایت و روایتی از [11[ تجربه نزدیگ به مرگ"
    val segments = PersianSpeechNormalizer.toSpokenSegments(sample)
    assertEquals(
      listOf(
        SpokenSegment("در بسیاری از داستان های اساطیری و تاریخی", 150L),
        SpokenSegment("قهرمانان", 250L),
        SpokenSegment("موسی و عیسی تا کوروش و گیلگمش", 250L),
        SpokenSegment("حکایت و روایتی از تجربه نزدیگ به مرگ", 0L),
      ),
      segments,
    )
    val joined = PersianSpeechNormalizer.normalize(sample)
    assertFalse(joined.contains("یازده"))
    assertEquals(joined, PersianSpeechNormalizer.normalize(joined))
  }
}
