package com.ketabkhan.app.domain.text

import com.ketabkhan.app.data.pdf.BlockLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BidiDirectionIsolatorTest {

  @Test
  fun `classifies PERSIAN LATIN and MIXED text blocks accurately`() {
    val persian = "در آن روزگار، ایرانیان هنوز شناسنامه نداشتند."
    val englishCopyright = "All rights reserved. No part of this book may be reproduced without permission in writing from the author."
    val mixed = "واژهٔ PDF برای پردازش کتاب‌های فارسی در Android بسیار مهم است."

    assertEquals(BlockLanguage.PERSIAN, BidiDirectionIsolator.classifyBlockLanguage(persian))
    assertEquals(BlockLanguage.LATIN, BidiDirectionIsolator.classifyBlockLanguage(englishCopyright))
    assertEquals(BlockLanguage.MIXED, BidiDirectionIsolator.classifyBlockLanguage(mixed))
  }

  @Test
  fun `leaves LATIN logical text untouched while isolating embedded LTR runs in PERSIAN or MIXED text`() {
    val copyright = "All rights reserved. No part of this publication may be reproduced without permission in writing from the author."
    val latinDisplay = BidiDirectionIsolator.formatForDisplay(copyright, BlockLanguage.LATIN)
    assertEquals(copyright, latinDisplay)
    assertFalse(latinDisplay.contains(BidiDirectionIsolator.LRI))

    val mixed = "کتاب Android Studio در سال ۲۰۲۶ منتشر شد."
    val mixedDisplay = BidiDirectionIsolator.formatForDisplay(mixed, BlockLanguage.MIXED)
    assertTrue(mixedDisplay.contains("${BidiDirectionIsolator.LRI}Android Studio${BidiDirectionIsolator.PDI}"))
    // Idempotent if called again
    assertEquals(mixedDisplay, BidiDirectionIsolator.formatForDisplay(mixedDisplay, BlockLanguage.MIXED))
  }

  @Test
  fun `repairs mirrored reference marks in display output only without mutating stored text and remains idempotent`() {
    val storedCachedText = "روایتی از [11[ تجربه و ]2] و (۳( و )4) است."
    val displayBlock = BidiDirectionIsolator.formatForDisplay(storedCachedText, BlockLanguage.PERSIAN)
    assertTrue(displayBlock.contains("[11]"))
    assertTrue(displayBlock.contains("[2]"))
    assertTrue(displayBlock.contains("(۳)"))
    assertTrue(displayBlock.contains("(4)"))
    // Space-preceded references must not be wrapped with LRI/PDI (prevents unwanted line breaks)
    assertFalse(displayBlock.contains("\u2066[11]\u2069"))
    assertFalse(displayBlock.contains("\u2066[2]\u2069"))
    assertFalse(displayBlock.contains("[11["))
    // Original stored string remains untouched
    assertTrue(storedCachedText.contains("[11["))
    // Idempotent on second display formatting pass
    assertEquals(displayBlock, BidiDirectionIsolator.formatForDisplay(displayBlock, BlockLanguage.PERSIAN))

    val multilineDisplay = BidiDirectionIsolator.formatMultilineForDisplay("بند نخست از [11[ تجربه")
    assertEquals("بند نخست از [11] تجربه", multilineDisplay)
    assertEquals(multilineDisplay, BidiDirectionIsolator.formatMultilineForDisplay(multilineDisplay))
  }

  @Test
  fun `wraps only non-whitespace-preceded references with LRI PDI and adds no extra space before newlines`() {
    val atStart = BidiDirectionIsolator.isolateReferenceMarks("[11] تجربه")
    assertEquals("[11] تجربه", atStart)
    assertFalse(atStart.contains(BidiDirectionIsolator.LRI))

    val afterSpace = BidiDirectionIsolator.isolateReferenceMarks("از [11] تجربه و از (۲) بند")
    assertEquals("از [11] تجربه و از (۲) بند", afterSpace)
    assertFalse(afterSpace.contains(BidiDirectionIsolator.LRI))

    val attachedToWord = BidiDirectionIsolator.isolateReferenceMarks("رسمی[2] او و بند(۳) ادامه")
    assertEquals("رسمی\u2066[2]\u2069 او و بند\u2066(۳)\u2069 ادامه", attachedToWord)
    // Idempotent on second pass
    assertEquals(attachedToWord, BidiDirectionIsolator.isolateReferenceMarks(attachedToWord))

    val multilineWithEndOfLineRef = BidiDirectionIsolator.formatMultilineForDisplay(
      "رسمی[2]\n[11] تجربه\nاز (۴) بند"
    )
    assertEquals("رسمی\u2066[2]\u2069\n[11] تجربه\nاز (۴) بند", multilineWithEndOfLineRef)
    assertFalse(multilineWithEndOfLineRef.contains("\u2069 \n"))
    assertEquals(
      multilineWithEndOfLineRef,
      BidiDirectionIsolator.formatMultilineForDisplay(multilineWithEndOfLineRef),
    )
  }
}
