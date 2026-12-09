package com.ketabkhan.app.domain.text

data class SpokenSegment(
  val spokenText: String,
  val pauseAfterMs: Long = 0L,
)

/**
 * Pure Kotlin, deterministic spoken-form normalizer applied strictly at the Phonon TTS
 * synthesis boundary (never modifying display text, extraction cache, or ReadingItem.spokenText).
 *
 * Converts cleaned Persian sentences into pure spoken words (and prosodic pause segments) so
 * Phonon running with language code `none` (and no Persian G2P) never vocalizes punctuation,
 * enclosures, ZWNJ, diacritics, raw digits, reference brackets, or hamza forms as gibberish phonemes.
 *
 * Guarantees:
 * - Zero Android / network / ML dependencies
 * - Idempotent: `normalize(normalize(x)) == normalize(x)`
 * - Output contains only Persian letters, Latin letters (untouched), and single ASCII spaces
 */
object PersianSpeechNormalizer {

  const val CLAUSE_PAUSE_MS = 150L
  const val PARENTHETICAL_PAUSE_MS = 250L

  private const val PAUSE_CLAUSE_MARKER = '\uE001'
  private const val PAUSE_PARENTHETICAL_MARKER = '\uE002'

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
  private val privateUseRegex = Regex("[\\uE000-\\uF8FF]")
  private val whitespaceRegex = Regex("[\\s\\u00A0\\u2000-\\u200A\\u202F\\u205F\\u3000]+")

  // Strip both healthy ([11], (11)) and mirrored ([11[, ]11], (11(, )11)) reference marks before digit expansion
  private val referenceMarkRegex = Regex(
    "\\[[0-9]+(?:\\]|\\[)|\\][0-9]+\\]|\\([0-9]+(?:\\)|\\()|\\)[0-9]+\\)"
  )
  private val thousandsSeparatorRegex = Regex("(?<=[0-9])\\u066C(?=[0-9])")
  private val percentAfterNumberRegex = Regex("(?<=[0-9])[ \\t]*[%٪]")
  private val negativePrefixRegex = Regex("(?:(?<=^)|(?<=[\\s(\\[«\"':،؛]))[-−](?=[0-9])")
  private val spacelessDigitDashRegex = Regex("(?<=[0-9])[-–—]+(?=[0-9])")
  private val spacelessLetterDashRegex = Regex("(?<=[\\u0621-\\u06D5a-zA-Z])[-–—]+(?=[\\u0621-\\u06D5a-zA-Z])")
  private val slashDateOrFractionRegex = Regex("(?<![0-9])[0-9]+(?:/[0-9]+)+(?![0-9])")
  private val decimalRegex = Regex("(?<![0-9])([0-9]+)[٫.]([0-9]+)(?![0-9])")
  private val ordinalRegex = Regex("(?<![0-9])([0-9]+)(مین|م)(?![\\u0621-\\u06D5a-zA-Z0-9])")
  private val cardinalRegex = Regex("[0-9]+")
  private val ellipsisPauseRegex = Regex("\\u2026|\\.{2,}")
  private val clausePauseRegex = Regex("[،؛:]")
  private val multiSpaceRegex = Regex(" {2,}")

  fun normalize(input: String): String {
    val segments = toSpokenSegments(input)
    if (segments.isEmpty()) return ""
    return segments.joinToString(" ") { it.spokenText }
  }

  fun toSpokenSegments(input: String): List<SpokenSegment> {
    if (input.isBlank()) return emptyList()

    // 1. Handle هٔ (U+0647 + U+0654) and precomposed ۀ (U+06C0) BEFORE stripping combining marks
    var text = normalizeHamzaAndArabicLetters(input)

    // 2. Remove ZWNJ, zero-width chars, bidi isolates (LRI/PDI/...), tatweel, diacritics, and any PUA sentinels
    text = zeroWidthAndBidiRegex.replace(text, "")
    text = diacriticsAndTatweelRegex.replace(text, "")
    text = privateUseRegex.replace(text, "")

    // 3. Normalize whitespace and digits (Persian/Arabic/ASCII -> ASCII 0..9 internally)
    text = whitespaceRegex.replace(text, " ").trim()
    if (text.isEmpty()) return emptyList()
    text = foldDigitsToAscii(text)

    // 4. Strip healthy and mirrored reference marks BEFORE number-to-words conversion
    text = referenceMarkRegex.replace(text, " ")
    text = whitespaceRegex.replace(text, " ").trim()
    if (text.isEmpty()) return emptyList()

    // 5. Normalize Arabic thousands separator between digits and percentage symbols after numbers
    text = thousandsSeparatorRegex.replace(text, "")
    text = percentAfterNumberRegex.replace(text, " درصد ")

    // 6. Handle negative sign immediately preceding a number (excluding range hyphens like 1299-1300)
    text = negativePrefixRegex.replace(text, " منفی ")

    // 7. Convert spaceless dashes between digits or letters into spaces (no pause)
    text = spacelessDigitDashRegex.replace(text, " ")
    text = spacelessLetterDashRegex.replace(text, " ")

    // 8. Mark parenthetical/edge dashes (-, –, — with adjacent whitespace or at edge of text) as 250ms pauses
    text = replaceDashesWithPauseMarkers(text)

    // 9. Convert slash-separated numeric sequences (e.g., 1399/02/15 -> each part as spoken words)
    text = slashDateOrFractionRegex.replace(text) { match ->
      val spokenParts = match.value.split('/').map { part ->
        digitsToPersianWords(part)
      }
      " ${spokenParts.joinToString(" ")} "
    }

    // 10. Convert decimals (3٫14 or 3.14 -> سه ممیز چهارده) BEFORE stripping/marking dots
    text = decimalRegex.replace(text) { match ->
      val intPart = digitsToPersianWords(match.groupValues[1])
      val fracRaw = match.groupValues[2]
      val fracPart = fractionDigitsToPersianWords(fracRaw)
      " $intPart ممیز $fracPart "
    }

    // 11. Convert ordinals attached to numbers (15مین -> پانزدهمین, 3م -> سوم)
    text = ordinalRegex.replace(text) { match ->
      val cardinal = digitsToPersianWords(match.groupValues[1])
      val suffix = match.groupValues[2]
      " ${toOrdinalPersianWords(cardinal, suffix)} "
    }

    // 12. Convert all remaining cardinal numbers to Persian words
    text = cardinalRegex.replace(text) { match ->
      " ${digitsToPersianWords(match.value)} "
    }

    // 13. Mark ellipsis (…, ...) as 250ms pause and clause punctuation (،, ؛, :) as 150ms pause
    text = ellipsisPauseRegex.replace(text, " $PAUSE_PARENTHETICAL_MARKER ")
    text = clausePauseRegex.replace(text, " $PAUSE_CLAUSE_MARKER ")

    // 14. Split into spoken text runs and merge consecutive/edge pauses
    return buildSegmentsFromMarkedText(text)
  }

  private fun replaceDashesWithPauseMarkers(input: String): String {
    if (!input.any { it == '-' || it == '–' || it == '—' }) return input
    val sb = StringBuilder(input.length + 8)
    var i = 0
    while (i < input.length) {
      val ch = input[i]
      if (ch == '-' || ch == '–' || ch == '—') {
        val start = i
        while (i < input.length && (input[i] == '-' || input[i] == '–' || input[i] == '—')) {
          i++
        }
        val atStart = start == 0
        val atEnd = i == input.length
        val hasLeftSpace = start > 0 && input[start - 1].isWhitespace()
        val hasRightSpace = i < input.length && input[i].isWhitespace()
        if (atStart || atEnd || hasLeftSpace || hasRightSpace) {
          sb.append(' ').append(PAUSE_PARENTHETICAL_MARKER).append(' ')
        } else {
          sb.append(' ')
        }
      } else {
        sb.append(ch)
        i++
      }
    }
    return sb.toString()
  }

  private fun buildSegmentsFromMarkedText(marked: String): List<SpokenSegment> {
    val spokenParts = mutableListOf<String>()
    val pendingPauseAfterPart = mutableListOf<Long>()
    val currentBuf = StringBuilder()

    fun cleanChunk(raw: String): String {
      if (raw.isBlank()) return ""
      val filtered = buildString(raw.length) {
        for (c in raw) {
          append(if (isAllowedSpokenChar(c)) c else ' ')
        }
      }
      return multiSpaceRegex.replace(filtered, " ").trim()
    }

    for (ch in marked) {
      val markerPause = when (ch) {
        PAUSE_CLAUSE_MARKER -> CLAUSE_PAUSE_MS
        PAUSE_PARENTHETICAL_MARKER -> PARENTHETICAL_PAUSE_MS
        else -> 0L
      }
      if (markerPause > 0L) {
        val cleaned = cleanChunk(currentBuf.toString())
        currentBuf.setLength(0)
        if (cleaned.isNotEmpty()) {
          spokenParts.add(cleaned)
          pendingPauseAfterPart.add(markerPause)
        } else if (spokenParts.isNotEmpty()) {
          // Merge consecutive pauses when an empty punctuation-only span sits between markers
          val lastIdx = pendingPauseAfterPart.lastIndex
          pendingPauseAfterPart[lastIdx] = maxOf(pendingPauseAfterPart[lastIdx], markerPause)
        }
        // Leading pause before the first non-empty spoken part is ignored (edge pause removal)
      } else {
        currentBuf.append(ch)
      }
    }

    val tailCleaned = cleanChunk(currentBuf.toString())
    if (tailCleaned.isNotEmpty()) {
      spokenParts.add(tailCleaned)
      pendingPauseAfterPart.add(0L)
    } else if (pendingPauseAfterPart.isNotEmpty()) {
      // Strip trailing edge pause after the final non-empty spoken segment
      pendingPauseAfterPart[pendingPauseAfterPart.lastIndex] = 0L
    }

    if (spokenParts.isEmpty()) return emptyList()

    return spokenParts.mapIndexed { idx, text ->
      val pause = if (idx == spokenParts.lastIndex) 0L else pendingPauseAfterPart[idx]
      SpokenSegment(spokenText = text, pauseAfterMs = pause)
    }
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
