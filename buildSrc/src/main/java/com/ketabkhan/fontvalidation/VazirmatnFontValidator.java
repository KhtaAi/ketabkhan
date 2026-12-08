package com.ketabkhan.fontvalidation;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure-Java Base64 & SFNT/TTC binary validator for Vazirmatn font assets.
 * Shared by Gradle buildSrc (decodeVazirmatnFonts) and JVM unit tests.
 * Note: Kept under com.ketabkhan.fontvalidation (never a folder named "build")
 * so snapshot/ignore rules for build/ never strip this source file.
 */
public final class VazirmatnFontValidator {

    public static final int MIN_FONT_SIZE_BYTES = 20 * 1024;
    private static final int MIN_TABLE_COUNT = 4;
    private static final int MAX_TABLE_COUNT = 256;

    private static final int SIG_TRUETYPE = 0x00010000;
    private static final int SIG_OTTO = 0x4F54544F; // "OTTO"
    private static final int SIG_TRUE = 0x74727565; // "true"
    private static final int SIG_TTCF = 0x74746366; // "ttcf"

    public static final List<String> REQUIRED_FONT_BASES = Collections.unmodifiableList(
            Arrays.asList(
                    "vazirmatn_regular",
                    "vazirmatn_medium",
                    "vazirmatn_bold"
            )
    );

    private VazirmatnFontValidator() {
    }

    public static final class FontValidationException extends RuntimeException {
        public FontValidationException(String message) {
            super(message);
        }

        public FontValidationException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public static final class ValidatedFontInfo {
        public final String signatureLabel;
        public final int tableCount;
        public final int sizeBytes;
        public final Set<String> tableTags;

        public ValidatedFontInfo(
                String signatureLabel,
                int tableCount,
                int sizeBytes,
                Set<String> tableTags
        ) {
            this.signatureLabel = signatureLabel;
            this.tableCount = tableCount;
            this.sizeBytes = sizeBytes;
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

    public static DecodedFontResult decodeAndValidate(String rawBase64, String sourceName) {
        if (rawBase64 == null) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: محتوای Base64 تهی است | " +
                            "اقدام لازم maintainer: فایل TTF رسمی وزیرمتن را با «base64 -w 0» رمزگذاری کنید."
            );
        }

        String cleaned = sanitizeBase64(rawBase64);
        if (cleaned.isEmpty()) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: فایل Base64 خالی است | " +
                            "اقدام لازم maintainer: محتوای Base64 معتبر فونت وزیرمتن را در فایل قرار دهید."
            );
        }

        final byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(cleaned);
        } catch (IllegalArgumentException e) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: کدگذاری Base64 نامعتبر یا مخدوش است | " +
                            "اقدام لازم maintainer: فایل رسمی TTF/OTF را مجدداً با «base64 -w 0» تولید و جایگزین کنید.",
                    e
            );
        }

        ValidatedFontInfo info = validateFontBytes(decoded, sourceName);
        return new DecodedFontResult(decoded, info);
    }

    public static ValidatedFontInfo validateFontBytes(byte[] bytes, String sourceName) {
        if (bytes == null || bytes.length < MIN_FONT_SIZE_BYTES) {
            int actualSize = bytes == null ? 0 : bytes.length;
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: حجم فونت کمتر از حد مجاز ۲۰ کیلوبایت است (" +
                            actualSize + " بایت) | " +
                            "اقدام لازم maintainer: مطمئن شوید فایل کامل TTF/OTF وزیرمتن رمزگذاری شده است و نه صفحهٔ HTML خطا."
            );
        }

        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
        int rawSig = buffer.getInt(0);
        final String signatureLabel;
        final int sfntOffset;

        if (rawSig == SIG_TRUETYPE) {
            signatureLabel = "0x00010000";
            sfntOffset = 0;
        } else if (rawSig == SIG_OTTO) {
            signatureLabel = "OTTO";
            sfntOffset = 0;
        } else if (rawSig == SIG_TRUE) {
            signatureLabel = "true";
            sfntOffset = 0;
        } else if (rawSig == SIG_TTCF) {
            signatureLabel = "ttcf";
            if (bytes.length < 16) {
                throw new FontValidationException(
                        "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: سرآیند مجموعه فونت ttcf ناقص است | " +
                                "اقدام لازم maintainer: فایل فونت استاندارد TTF/OTF/TTC وزیرمتن را جایگزین کنید."
                );
            }
            int ttcVersion = buffer.getInt(4);
            if (ttcVersion != 0x00010000 && ttcVersion != 0x00020000) {
                throw new FontValidationException(
                        "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: نسخهٔ نامعتبر در امضای ttcf | " +
                                "اقدام لازم maintainer: فایل استاندارد فونت وزیرمتن را جایگزین کنید."
                );
            }
            int numFonts = buffer.getInt(8);
            long firstOffset = buffer.getInt(12) & 0xFFFFFFFFL;
            if (numFonts < 1 || firstOffset < 16 || firstOffset + 12 > bytes.length) {
                throw new FontValidationException(
                        "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: آفست داخلی فونت در فایل ttcf نامعتبر است | " +
                                "اقدام لازم maintainer: فایل استاندارد TTF/OTF وزیرمتن را جایگزین کنید."
                );
            }
            sfntOffset = (int) firstOffset;
            int innerSig = buffer.getInt(sfntOffset);
            if (innerSig != SIG_TRUETYPE && innerSig != SIG_OTTO && innerSig != SIG_TRUE) {
                throw new FontValidationException(
                        "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: امضای داخلی فونت در ttcf معتبر نیست | " +
                                "اقدام لازم maintainer: فایل استاندارد TTF/OTF وزیرمتن را جایگزین کنید."
                );
            }
        } else {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: امضای باینری فونت نامعتبر است (SFNT/OTF/TTC نیست) | " +
                            "اقدام لازم maintainer: احتمالاً فایل متنی/HTML به جای فونت باینری ذخیره شده است؛ نسخهٔ رسمی وزیرمتن را قرار دهید."
            );
        }

        if (sfntOffset + 12 > bytes.length) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: سرآیند SFNT فونت ناقص است | " +
                            "اقدام لازم maintainer: فایل استاندارد TTF/OTF وزیرمتن را جایگزین کنید."
            );
        }

        int numTables = buffer.getShort(sfntOffset + 4) & 0xFFFF;
        if (numTables < MIN_TABLE_COUNT || numTables > MAX_TABLE_COUNT) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: تعداد جدول‌های SFNT نامعقول است (" + numTables + ") | " +
                            "اقدام لازم maintainer: فایل استاندارد TTF/OTF وزیرمتن را جایگزین کنید."
            );
        }

        long directoryEnd = (long) sfntOffset + 12L + (long) numTables * 16L;
        if (directoryEnd > bytes.length) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: فهرست جدول‌های فونت از انتهای فایل فراتر رفته است | " +
                            "اقدام لازم maintainer: فایل فونت وزیرمتن مخدوش است؛ نسخهٔ کامل را جایگزین کنید."
            );
        }

        Set<String> tags = new LinkedHashSet<>();
        for (int i = 0; i < numTables; i++) {
            int recordPos = sfntOffset + 12 + i * 16;
            String tag = new String(bytes, recordPos, 4, StandardCharsets.US_ASCII);
            long tableOffset = buffer.getInt(recordPos + 8) & 0xFFFFFFFFL;
            long tableLength = buffer.getInt(recordPos + 12) & 0xFFFFFFFFL;

            if (tableLength == 0 || tableOffset + tableLength > bytes.length) {
                throw new FontValidationException(
                        "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: جدول «" + tag + "» با اندازه یا موقعیت نامعتبر است | " +
                                "اقدام لازم maintainer: فایل رسمی TTF/OTF وزیرمتن را مجدداً استخراج و جایگزین کنید."
                );
            }
            tags.add(tag);
        }

        if (!tags.contains("head") || !tags.contains("cmap")) {
            String missing = !tags.contains("head") ? "head" : "cmap";
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: جدول ضروری «" + missing + "» در فونت یافت نشد | " +
                            "اقدام لازم maintainer: فایل استاندارد TTF/OTF وزیرمتن را جایگزین کنید."
            );
        }

        if (!tags.contains("glyf") && !tags.contains("CFF ") && !tags.contains("CFF2")) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: جدول خطوط حروف (glyf/CFF) در فونت یافت نشد | " +
                            "اقدام لازم maintainer: فونت استاندارد TTF/OTF وزیرمتن را جایگزین کنید."
            );
        }

        try (ByteArrayInputStream ignore = new ByteArrayInputStream(bytes, 0, 16)) {
            ignore.read();
        } catch (IOException ignored) {
            // ByteArrayInputStream never throws on read
        }

        return new ValidatedFontInfo(signatureLabel, numTables, bytes.length, Collections.unmodifiableSet(tags));
    }

    private static String sanitizeBase64(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\uFEFF' || c == '\u200B' || Character.isWhitespace(c)) {
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }
}
