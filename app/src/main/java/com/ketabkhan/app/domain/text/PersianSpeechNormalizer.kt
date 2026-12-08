package com.ketabkhan.app.domain.text

/**
 * Pure Kotlin, deterministic spoken-form normalizer applied strictly at the Phonon TTS
 * synthesis boundary (never modifying display text, extraction cache, or ReadingItem.spokenText).
 *
 * Converts cleaned Persian sentences into pure spoken words so Phonon running with language
 * code `none` (and no Persian G2P) never vocalizes punctuation, enclosures, ZWNJ, diacritics,
 * raw digits, or hamza forms as gibberish phonemes.
 *
 * Guarantees:
 * - Zero Android / network / ML dependencies
 * - Idempotent: `normalize(normalize(x)) == normalize(x)`
 * - Output contains only Persian letters, Latin letters (untouched), and single ASCII spaces
 */
object PersianSpeechNormalizer {

  private val units = arrayOf(
    "", "یک", "دو", "سه", "چهار", "پنج", "شش", "هفت", "هشت", "نه",
  )

  private val teens = arrayOf(
    "ده", "یازده", "دوازده", "سیزده", "چهارده", "پانزده", "شانزده", "هفده", "هجده", "نوزده",
  )

  private val tens = arrayOf(
    "", "", "بیست", "سی", "چهل", "پنجاه", "شصت", "هفتاد", "هشتاد", "نود",
  )

  private val hundreds = arrayOf(
    "", "صد", "دویست", "سیصد", "چهارصد", "پانصد", "ششصد", "هفتصد", "هشتصد", "نهصد",
  )

  private val scales = arrayOf(
    "", "هزار", "میلیون", "میلیارد", "تریلیون",
  )

  // Combining marks (except U+0654 which must be checked on هٔ first), tatweel, zero-width & bidi isolates
  private val zeroWidthAndBidiRegex = Regex(
    "[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u206F\\uFEFF\\u00AD]"
  )
  private val diacriticsAndTatweelRegex = Regex(
    "[\\u0640\\u064B-\\u065F\\u0670\\u06D6-\\u06ED]"
  )
  private val whitespaceRegex = Regex("[\\s\\u00A0\\u2000-\\u200A\\u202F\\u205F\\u3000]+")

  private val thousandsSeparatorRegex = Regex("(?<=[0-9])\\u066C(?=[0-9])")
  private val percentAfterNumberRegex = Regex("(?<=[0-9])[ \\t]*[%٪]")
  private val negativePrefixRegex = Regex("(?:(?<=^)|(?<=[\\s(\\[«\"':،؛]))[-−](?=[0-9])")
  private val slashDateOrFractionRegex = Regex("(?<![0-9])[0-9]+(?:/[0-9]+)+(?![0-9])")
  private val decimalRegex = Regex("(?<![0-9])([0-9]+)[٫.]([0-9]+)(?![0-9])")
  private val ordinalRegex = Regex("(?<![0-9])([0-9]+)(مین|م)(?![\\u0621-\\u06D5a-zA-Z0-9])")
  private val cardinalRegex = Regex("[0-9]+")
  private val multiSpaceRegex = Regex(" {2,}")

  fun normalize(input: String): String {
    if (input.isBlank()) return ""

    // 1. Handle هٔ (U+0647 + U+0654) and precomposed ۀ (U+06C0) BEFORE stripping combining marks
    var text = normalizeHamzaAndArabicLetters(input)

    // 2. Remove ZWNJ, zero-width chars, bidi isolates (LRI/PDI/...), tatweel, and Arabic diacritics
    text = zeroWidthAndBidiRegex.replace(text, "")
    text = diacriticsAndTatweelRegex.replace(text, "")

    // 3. Normalize whitespace and digits (Persian/Arabic/ASCII -> ASCII 0..9 internally)
    text = whitespaceRegex.replace(text, " ").trim()
    if (text.isEmpty()) return ""
    text = foldDigitsToAscii(text)

    // 4. Normalize Arabic thousands separator between digits and percentage symbols after numbers
    text = thousandsSeparatorRegex.replace(text, "")
    text = percentAfterNumberRegex.replace(text, " درصد ")

    // 5. Handle negative sign immediately preceding a number (excluding range hyphens like 1299-1300)
    text = negativePrefixRegex.replace(text, " منفی ")

    // 6. Convert slash-separated numeric sequences (e.g., 1399/02/15 -> each part as spoken words)
    text = slashDateOrFractionRegex.replace(text) { match ->
      val spokenParts = match.value.split('/').map { part ->
        digitsToPersianWords(part)
      }
      " ${spokenParts.joinToString(" ")} "
    }

    // 7. Convert decimals (3٫14 or 3.14 -> سه ممیز چهارده) before stripping periods
    text = decimalRegex.replace(text) { match ->
      val intPart = digitsToPersianWords(match.groupValues[1])
      val fracRaw = match.groupValues[2]
      val fracPart = fractionDigitsToPersianWords(fracRaw)
      " $intPart ممیز $fracPart "
    }

    // 8. Convert ordinals attached to numbers (15مین -> پانزدهمین, 3م -> سوم)
    text = ordinalRegex.replace(text) { match ->
      val cardinal = digitsToPersianWords(match.groupValues[1])
      val suffix = match.groupValues[2]
      " ${toOrdinalPersianWords(cardinal, suffix)} "
    }

    // 9. Convert all remaining cardinal numbers to Persian words
    text = cardinalRegex.replace(text) { match ->
      " ${digitsToPersianWords(match.value)} "
    }

    // 10. Replace any non-letter symbol/punctuation with space (preserving Persian & untouched Latin letters)
    val cleaned = buildString(text.length) {
      for (ch in text) {
        if (isAllowedSpokenChar(ch)) {
          append(ch)
        } else {
          append(' ')
        }
      }
    }

    return multiSpaceRegex.replace(cleaned, " ").trim()
  }

  fun numberToPersianWords(value: Long): String {
    if (value == 0L) return "صفر"
    if (value < 0L) {
      val positive = if (value == Long.MIN_VALUE) {
        digitsIndividuallyToWords("9223372036854775808")
      } else {
        numberToPersianWords(-value)
      }
      return "منفی $positive"
    }

    var remaining = value
    val chunks = ArrayList<Pair<Int, Int>>() // (chunkValue 0..999, scaleIndex)
    var scaleIndex = 0
    while (remaining > 0L) {
      val chunk = (remaining % 1000L).toInt()
      if (chunk > 0) {
        chunks.add(chunk to scaleIndex)
      }
      remaining /= 1000L
      scaleIndex++
    }

    if (scaleIndex > scales.size) {
      return digitsIndividuallyToWords(value.toString())
    }

    val parts = ArrayList<String>(chunks.size)
    for (i in chunks.indices.reversed()) {
      val (chunk, sIdx) = chunks[i]
      val scaleWord = scales[sIdx]
      val chunkText = when {
        sIdx == 1 && chunk == 1 && chunks.size == i + 1 -> scaleWord // ۱۲۹۹ -> هزار و دویست و نود و نه
        sIdx == 0 -> threeDigitsToPersianWords(chunk)
        else -> "${threeDigitsToPersianWords(chunk)} $scaleWord"
      }
      parts.add(chunkText)
    }

    return parts.joinToString(" و ")
  }

  private fun digitsToPersianWords(rawDigits: String): String {
    val normalized = rawDigits.trimStart('0').ifEmpty { "0" }
    val parsed = normalized.toLongOrNull()
    if (parsed != null && parsed <= 999_999_999_999_999L) {
      return numberToPersianWords(parsed)
    }
    return digitsIndividuallyToWords(rawDigits)
  }

  private fun fractionDigitsToPersianWords(fracDigits: String): String {
    if (fracDigits.isEmpty()) return "صفر"
    val allZeros = fracDigits.all { it == '0' }
    if (allZeros) return "صفر"

    val leadingZeroCount = fracDigits.takeWhile { it == '0' }.length
    val remainder = fracDigits.drop(leadingZeroCount)
    val remainderWords = digitsToPersianWords(remainder)
    return if (leadingZeroCount > 0) {
      val zeros = List(leadingZeroCount) { "صفر" }.joinToString(" ")
      "$zeros $remainderWords"
    } else {
      remainderWords
    }
  }

  private fun digitsIndividuallyToWords(rawDigits: String): String {
    return rawDigits.map { ch ->
      val idx = ch - '0'
      if (idx == 0) "صفر" else if (idx in 1..9) units[idx] else ""
    }.filter { it.isNotEmpty() }.joinToString(" ")
  }

  private fun threeDigitsToPersianWords(number: Int): String {
    if (number <= 0) return ""
    val h = number / 100
    val rem = number % 100
    val parts = ArrayList<String>(3)
    if (h > 0) parts.add(hundreds[h])
    if (rem in 10..19) {
      parts.add(teens[rem - 10])
    } else {
      val t = rem / 10
      val u = rem % 10
      if (t > 0) parts.add(tens[t])
      if (u > 0) parts.add(units[u])
    }
    return parts.joinToString(" و ")
  }

  private fun toOrdinalPersianWords(cardinal: String, suffix: String): String {
    return when {
      cardinal == "سه" -> "سو$suffix"
      cardinal.endsWith(" سه") -> cardinal.dropLast(2) + "سو$suffix"
      cardinal == "سی" || cardinal.endsWith(" سی") -> "$cardinal ا$suffix"
      else -> "$cardinal$suffix"
    }
  }

  private fun normalizeHamzaAndArabicLetters(input: String): String {
    val sb = StringBuilder(input.length + 4)
    var i = 0
    while (i < input.length) {
      val ch = input[i]
      if (ch == '\u0647' && i + 1 < input.length && input[i + 1] == '\u0654') {
        sb.append("هی")
        i += 2
        continue
      }
      when (ch) {
        '\u06C0' -> sb.append("هی") // ۀ
        '\u0623', '\u0625', '\u0671' -> sb.append('\u0627') // أ إ ٱ -> ا
        '\u0624' -> sb.append('\u0648') // ؤ -> و
        '\u0626' -> sb.append('\u06CC') // ئ -> ی
        '\u0621' -> Unit // ء مستقل حذف
        '\u0643' -> sb.append('\u06A9') // ك -> ک
        '\u064A', '\u0649' -> sb.append('\u06CC') // ي ى -> ی
        else -> sb.append(ch)
      }
      i++
    }
    return sb.toString()
  }

  private fun foldDigitsToAscii(input: String): String {
    val sb = StringBuilder(input.length)
    for (ch in input) {
      when (ch) {
        in '\u06F0'..'\u06F9' -> sb.append(('0'.code + (ch.code - '\u06F0'.code)).toChar())
        in '\u0660'..'\u0669' -> sb.append(('0'.code + (ch.code - '\u0660'.code)).toChar())
        else -> sb.append(ch)
      }
    }
    return sb.toString()
  }

  private fun isAllowedSpokenChar(ch: Char): Boolean {
    return ch == ' ' ||
      ch in 'a'..'z' ||
      ch in 'A'..'Z' ||
      ch == '\u0622' || // آ
      ch in '\u0627'..'\u063A' || // ا..غ
      ch in '\u0641'..'\u0648' || // ف..و (excludes تـطویل \u0640, ي/ى normalized above)
      ch == '\u067E' || // پ
      ch == '\u0686' || // چ
      ch == '\u0698' || // ژ
      ch == '\u06A9' || // ک
      ch == '\u06AF' || // گ
      ch == '\u06CC' // ی
  }
}
