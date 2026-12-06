package com.ketabkhan.build;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

/**
 * Validates Base64-encoded and decoded SFNT/TrueType/OpenType/TTC font payloads
 * for the Vazirmatn Persian font family before copying into Android res/font.
 */
public final class VazirmatnFontValidator {

  public static final int MIN_FONT_SIZE_BYTES = 20 * 1024;

  public static final List<String> REQUIRED_FONT_BASES = Collections.unmodifiableList(
      Arrays.asList("vazirmatn_regular", "vazirmatn_medium", "vazirmatn_bold")
  );

  private VazirmatnFontValidator() {}

  public static final class FontValidationException extends RuntimeException {
    public FontValidationException(String message) {
      super(message);
    }

    public FontValidationException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  public static final class ValidatedFontInfo {
    public final int sizeBytes;
    public final String signatureLabel;
    public final int tableCount;
    public final List<String> tableTags;

    public ValidatedFontInfo(
        int sizeBytes,
        String signatureLabel,
        int tableCount,
        List<String> tableTags
    ) {
      this.sizeBytes = sizeBytes;
      this.signatureLabel = signatureLabel;
      this.tableCount = tableCount;
      this.tableTags = tableTags;
    }
  }

  public static final class DecodedFontResult {
    public final byte[] bytes;
    public final ValidatedFontInfo info;

    public DecodedFontResult(byte[] bytes, ValidatedFontInfo info) {
      this.bytes = bytes;
      this.info = info;
    }
  }

  public static DecodedFontResult decodeAndValidate(String rawContent, String fileName) {
    String safeName = (fileName == null || fileName.isBlank()) ? "unknown.b64" : fileName;
    if (rawContent == null) {
      throw new FontValidationException(
          "فایل مشکل‌دار: " + safeName + " | نوع مشکل: محتوای Base64 خالی یا نامعتبر است."
      );
    }

    String cleaned = rawContent
        .replace("\uFEFF", "")
        .replace("\u200B", "")
        .replace("\u200C", "")
        .replace("\u200D", "")
        .replaceAll("\\s+", "");

    if (cleaned.isEmpty()) {
      throw new FontValidationException(
          "فایل مشکل‌دار: " + safeName + " | نوع مشکل: محتوای Base64 خالی است."
      );
    }

    byte[] decoded;
    try {
      decoded = Base64.getDecoder().decode(cleaned);
    } catch (IllegalArgumentException e) {
      throw new FontValidationException(
          "فایل مشکل‌دار: " + safeName + " | نوع مشکل: رمزگشایی Base64 ناموفق بود.",
          e
      );
    }

    ValidatedFontInfo info = validateFontBytes(decoded, safeName);
    return new DecodedFontResult(decoded, info);
  }

  public static ValidatedFontInfo validateFontBytes(byte[] bytes, String fileName) {
    String safeName = (fileName == null || fileName.isBlank()) ? "unknown.ttf" : fileName;
    if (bytes == null || bytes.length < MIN_FONT_SIZE_BYTES) {
      throw new FontValidationException(
          "فایل مشکل‌دار: " + safeName + " | نوع مشکل: حجم فایل فونت کمتر از حداقل مجاز (۲۰ کیلوبایت) است."
      );
    }

    String signatureLabel = identifySfntOrTtcSignature(bytes, 0);
    if (signatureLabel == null) {
      throw new FontValidationException(
          "فایل مشکل‌دار: " + safeName + " | نوع مشکل: امضای فایل فونت (SFNT/TTC) نامعتبر است."
      );
    }

    int sfntOffset = 0;
    if ("ttcf".equals(signatureLabel)) {
      if (bytes.length < 16) {
        throw new FontValidationException(
            "فایل مشکل‌دار: " + safeName + " | نوع مشکل: هدر مجموعه فونت TTC ناقص است."
        );
      }
      long numFonts = readUInt32(bytes, 8);
      if (numFonts < 1 || numFonts > 64) {
        throw new FontValidationException(
            "فایل مشکل‌دار: " + safeName + " | نوع مشکل: تعداد فونت‌های داخل TTC نامعتبر است."
        );
      }
      long firstOffset = readUInt32(bytes, 12);
      if (firstOffset < 12 || firstOffset + 12 > bytes.length) {
        throw new FontValidationException(
            "فایل مشکل‌دار: " + safeName + " | نوع مشکل: افست فونت داخلی TTC خارج از محدوده است."
        );
      }
      sfntOffset = (int) firstOffset;
      String innerSig = identifySfntSignature(bytes, sfntOffset);
      if (innerSig == null) {
        throw new FontValidationException(
            "فایل مشکل‌دار: " + safeName + " | نوع مشکل: امضای فونت داخلی TTC نامعتبر است."
        );
      }
    }

    if (sfntOffset + 12 > bytes.length) {
      throw new FontValidationException(
          "فایل مشکل‌دار: " + safeName + " | نوع مشکل: هدر SFNT فونت ناقص است."
      );
    }

    int numTables = ((bytes[sfntOffset + 4] & 0xFF) << 8) | (bytes[sfntOffset + 5] & 0xFF);
    if (numTables < 4 || numTables > 128) {
      throw new FontValidationException(
          "فایل مشکل‌دار: " + safeName + " | نوع مشکل: تعداد جدول‌های SFNT نامعتبر است (" + numTables + ")."
      );
    }

    long directoryEnd = sfntOffset + 12L + (numTables * 16L);
    if (directoryEnd > bytes.length) {
      throw new FontValidationException(
          "فایل مشکل‌دار: " + safeName + " | نوع مشکل: جدول راهنمای SFNT از اندازهٔ فایل فراتر رفته است."
      );
    }

    List<String> tableTags = new ArrayList<>(numTables);
    for (int i = 0; i < numTables; i++) {
      int recPos = sfntOffset + 12 + i * 16;
      String tag = new String(bytes, recPos, 4, StandardCharsets.US_ASCII);
      long offset = readUInt32(bytes, recPos + 8);
      long length = readUInt32(bytes, recPos + 12);
      if (offset + length > bytes.length) {
        throw new FontValidationException(
            "فایل مشکل‌دار: " + safeName + " | نوع مشکل: جدول '" + tag + "' خارج از محدودهٔ فایل است."
        );
      }
      tableTags.add(tag);
    }

    if (!tableTags.contains("head")) {
      throw new FontValidationException(
          "فایل مشکل‌دار: " + safeName + " | نوع مشکل: جدول الزامی head یافت نشد."
      );
    }
    if (!tableTags.contains("cmap")) {
      throw new FontValidationException(
          "فایل مشکل‌دار: " + safeName + " | نوع مشکل: جدول الزامی cmap یافت نشد."
      );
    }
    if (!tableTags.contains("glyf") && !tableTags.contains("CFF ") && !tableTags.contains("CFF2")) {
      throw new FontValidationException(
          "فایل مشکل‌دار: " + safeName + " | نوع مشکل: جدول خطوط بیرونی glyf/CFF یافت نشد."
      );
    }

    return new ValidatedFontInfo(
        bytes.length,
        signatureLabel,
        numTables,
        Collections.unmodifiableList(tableTags)
    );
  }

  private static String identifySfntOrTtcSignature(byte[] bytes, int offset) {
    if (offset + 4 > bytes.length) return null;
    if (bytes[offset] == 't' && bytes[offset + 1] == 't' &&
        bytes[offset + 2] == 'c' && bytes[offset + 3] == 'f') {
      return "ttcf";
    }
    return identifySfntSignature(bytes, offset);
  }

  private static String identifySfntSignature(byte[] bytes, int offset) {
    if (offset + 4 > bytes.length) return null;
    int b0 = bytes[offset] & 0xFF;
    int b1 = bytes[offset + 1] & 0xFF;
    int b2 = bytes[offset + 2] & 0xFF;
    int b3 = bytes[offset + 3] & 0xFF;
    if (b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) {
      return "0x00010000";
    }
    if (b0 == 'O' && b1 == 'T' && b2 == 'T' && b3 == 'O') {
      return "OTTO";
    }
    if (b0 == 't' && b1 == 'r' && b2 == 'u' && b3 == 'e') {
      return "true";
    }
    return null;
  }

  private static long readUInt32(byte[] bytes, int offset) {
    return ((bytes[offset] & 0xFFL) << 24)
        | ((bytes[offset + 1] & 0xFFL) << 16)
        | ((bytes[offset + 2] & 0xFFL) << 8)
        | (bytes[offset + 3] & 0xFFL);
  }
}
