package com.ketabkhan.app.domain.text

import com.ketabkhan.app.data.pdf.ExtractedPage

data class SearchResult(
  val pageNumber: Int,
  val matchedText: String,
  val matchIndex: Int,
  val length: Int,
)

object TextSearchEngine {

  private const val CONTEXT_CHARS = 50
  private const val MAX_RESULTS = 150

  fun searchInPages(pages: List<ExtractedPage>, query: String): List<SearchResult> {
    val trimmedQuery = query.trim()
    if (trimmedQuery.length < 2) return emptyList()

    val normalizedQuery = PersianTextCleaner.cleanInline(trimmedQuery)
    if (normalizedQuery.length < 2) return emptyList()

    val queryKey = PersianDigits.normalizeToAsciiDigits(normalizedQuery).lowercase()
    if (queryKey.length < 2) return emptyList()

    val results = mutableListOf<SearchResult>()

    for (page in pages) {
      val textSource = if (page.cleanedText.isNotBlank()) {
        page.cleanedText
      } else {
        page.blocks.joinToString("\n") { it.text }
      }
      if (textSource.isBlank()) continue

      val normalizedPageText = PersianTextCleaner.cleanInline(textSource)
      if (normalizedPageText.isBlank()) continue

      // normalizeToAsciiDigits and lowercase preserve 1:1 character indices for Persian/Latin text
      val pageSearchKey = PersianDigits.normalizeToAsciiDigits(normalizedPageText).lowercase()
      if (pageSearchKey.length != normalizedPageText.length) {
        // Safe fallback if a rare locale/Unicode case expansion changed string length
        var searchIdx = 0
        while (results.size < MAX_RESULTS) {
          val foundIdx = pageSearchKey.indexOf(queryKey, searchIdx)
          if (foundIdx == -1) break
          val start = (foundIdx - CONTEXT_CHARS).coerceAtLeast(0)
          val end = (foundIdx + queryKey.length + CONTEXT_CHARS).coerceAtMost(pageSearchKey.length)
          var snippet = pageSearchKey.substring(start, end)
          if (start > 0) snippet = "…$snippet"
          if (end < pageSearchKey.length) snippet = "$snippet…"
          val localMatchIdx = foundIdx - start + if (start > 0) 1 else 0
          results.add(
            SearchResult(
              pageNumber = page.pageNumber,
              matchedText = snippet,
              matchIndex = localMatchIdx,
              length = queryKey.length,
            )
          )
          searchIdx = foundIdx + queryKey.length
        }
        continue
      }

      var searchIdx = 0
      while (results.size < MAX_RESULTS) {
        val foundIdx = pageSearchKey.indexOf(queryKey, searchIdx)
        if (foundIdx == -1) break

        val start = (foundIdx - CONTEXT_CHARS).coerceAtLeast(0)
        val end = (foundIdx + queryKey.length + CONTEXT_CHARS).coerceAtMost(normalizedPageText.length)

        var snippet = normalizedPageText.substring(start, end)
        if (start > 0) snippet = "…$snippet"
        if (end < normalizedPageText.length) snippet = "$snippet…"

        val localMatchIdx = foundIdx - start + if (start > 0) 1 else 0

        results.add(
          SearchResult(
            pageNumber = page.pageNumber,
            matchedText = snippet,
            matchIndex = localMatchIdx,
            length = queryKey.length,
          )
        )

        searchIdx = foundIdx + queryKey.length
      }
      if (results.size >= MAX_RESULTS) break
    }
    return results
  }
}
