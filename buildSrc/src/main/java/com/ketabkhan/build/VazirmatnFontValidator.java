package com.ketabkhan.build;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Validates Base64-encoded and raw SFNT/TTF/OTF/TTC font binaries before APK bundling.
 */
public final class VazirmatnFontValidator {

    public static final List<String> REQUIRED_FONT_BASES = Arrays.asList(
            "vazirmatn_regular",
            "vazirmatn_medium",
            "vazirmatn_bold"
    );

    public static final int MIN_FONT_SIZE_BYTES = 20 * 1024;
    private static final int MIN_SFNT_TABLES = 4;
    private static final int MAX_SFNT_TABLES = 256;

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
        private final String signatureLabel;
        private final int tableCount;
        private final int sizeBytes;
        private final List<String> tableTags;

        public ValidatedFontInfo(String signatureLabel, int tableCount, int sizeBytes, List<String> tableTags) {
            this.signatureLabel = signatureLabel;
            this.tableCount = tableCount;
            this.sizeBytes = sizeBytes;
            this.tableTags = tableTags;
        }

        public String getSignatureLabel() {
            return signatureLabel;
        }

        public int getTableCount() {
            return tableCount;
        }

        public int getSizeBytes() {
            return sizeBytes;
        }

        public List<String> getTableTags() {
            return tableTags;
        }
    }

    public static final class DecodedFontResult {
        private final byte[] bytes;
        private final ValidatedFontInfo info;

        public DecodedFontResult(byte[] bytes, ValidatedFontInfo info) {
            this.bytes = bytes;
            this.info = info;
        }

        public byte[] getBytes() {
            return bytes;
        }

        public ValidatedFontInfo getInfo() {
            return info;
        }
    }

    public static DecodedFontResult decodeAndValidate(String rawBase64Text, String sourceName) {
        if (rawBase64Text == null || rawBase64Text.isBlank()) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: فایل Base64 خالی است | " +
                            "اقدام لازم maintainer: فایل فونت رسمی را با «base64 -w 0» به Base64 تبدیل و جایگزین کنید."
            );
        }

        String sanitized = sanitizeBase64(rawBase64Text);
        if (sanitized.isEmpty()) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: محتوای Base64 قابل استفاده وجود ندارد | " +
                            "اقدام لازم maintainer: فایل را دوباره با «base64 -w 0» رمزگذاری کنید."
            );
        }

        final byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(sanitized);
        } catch (IllegalArgumentException e) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: کدگذاری Base64 نامعتبر یا خراب است | " +
                            "اقدام لازم maintainer: مطمئن شوید فایل بدون تغییر متنی و فقط خروجی خالص «base64 -w 0» است.",
                    e
            );
        }

        ValidatedFontInfo info = validateFontBytes(decoded, sourceName);
        return new DecodedFontResult(decoded, info);
    }

    public static ValidatedFontInfo validateFontBytes(byte[] bytes, String sourceName) {
        if (bytes == null || bytes.length == 0) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: بایت‌های فونت خالی است | " +
                            "اقدام لازم maintainer: فایل فونت رسمی وزیرمتن را دوباره با «base64 -w 0» قرار دهید."
            );
        }

        if (bytes.length < MIN_FONT_SIZE_BYTES) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: حجم فونت (" + bytes.length +
                            " بایت) کمتر از حداقل ۲۰ کیلوبایت است | " +
                            "اقدام لازم maintainer: فایل کامل و غیرناقص فونت وزیرمتن را جایگزین کنید."
            );
        }

        if (bytes.length < 16) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: سرآیند فایل فونت ناقص است | " +
                            "اقدام لازم maintainer: فایل استاندارد TTF/OTF وزیرمتن را استفاده کنید."
            );
        }

        String sigAscii = new String(bytes, 0, 4, StandardCharsets.US_ASCII);
        if ("ttcf".equals(sigAscii)) {
            return validateTrueTypeCollection(bytes, sourceName);
        }

        return validateSfntAtOffset(bytes, 0, sourceName);
    }

    private static ValidatedFontInfo validateTrueTypeCollection(byte[] bytes, String sourceName) {
        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
        int numFonts = buf.getInt(8);
        if (numFonts <= 0 || numFonts > 64 || 12 + numFonts * 4 > bytes.length) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: سرآیند مجموعهٔ ttcf نامعتبر است | " +
                            "اقدام لازم maintainer: یک فایل TTF تکی وزیرمتن را قرار دهید."
            );
        }
        int firstOffset = buf.getInt(12);
        if (firstOffset < 12 || firstOffset + 12 > bytes.length) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: آفست فونت نخست در ttcf نامعتبر است | " +
                            "اقدام لازم maintainer: فایل فونت معتبر جایگزین شود."
            );
        }
        ValidatedFontInfo inner = validateSfntAtOffset(bytes, firstOffset, sourceName);
        return new ValidatedFontInfo("ttcf", inner.getTableCount(), bytes.length, inner.getTableTags());
    }

    private static ValidatedFontInfo validateSfntAtOffset(byte[] bytes, int sfntOffset, String sourceName) {
        if (sfntOffset < 0 || sfntOffset + 12 > bytes.length) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: سرآیند SFNT خارج از محدوده است | " +
                            "اقدام لازم maintainer: فایل فونت سالم جایگزین کنید."
            );
        }

        int b0 = bytes[sfntOffset] & 0xFF;
        int b1 = bytes[sfntOffset + 1] & 0xFF;
        int b2 = bytes[sfntOffset + 2] & 0xFF;
        int b3 = bytes[sfntOffset + 3] & 0xFF;
        String asciiSig = new String(bytes, sfntOffset, 4, StandardCharsets.US_ASCII);

        final String signatureLabel;
        if (b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) {
            signatureLabel = "0x00010000";
        } else if ("OTTO".equals(asciiSig)) {
            signatureLabel = "OTTO";
        } else if ("true".equals(asciiSig)) {
            signatureLabel = "true";
        } else {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: امضای آغازین فونت نامعتبر است (" +
                            String.format("0x%02X%02X%02X%02X", b0, b1, b2, b3) + ") | " +
                            "اقدام لازم maintainer: مطمئن شوید فایل اصلی .ttf یا .otf است و با «base64 -w 0» تبدیل شده است."
            );
        }

        ByteBuffer buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
        int numTables = buf.getShort(sfntOffset + 4) & 0xFFFF;
        if (numTables < MIN_SFNT_TABLES || numTables > MAX_SFNT_TABLES) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: تعداد جدول‌های فونت (" + numTables +
                            ") غیرعادی است | " +
                            "اقدام لازم maintainer: فایل معتبر و کامل وزیرمتن را جایگزین کنید."
            );
        }

        int directoryEnd = sfntOffset + 12 + numTables * 16;
        if (directoryEnd > bytes.length) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: جدول فهرست SFNT ناقص یا بریده شده است | " +
                            "اقدام لازم maintainer: فایل فونت کامل جایگزین شود."
            );
        }

        List<String> tags = new ArrayList<>(numTables);
        Set<String> tagSet = new HashSet<>();
        for (int i = 0; i < numTables; i++) {
            int recPos = sfntOffset + 12 + i * 16;
            String tag = new String(bytes, recPos, 4, StandardCharsets.US_ASCII);
            int tableOffset = buf.getInt(recPos + 8);
            int tableLength = buf.getInt(recPos + 12);
            if (tableOffset < 0 || tableLength < 0 || ((long) tableOffset + (long) tableLength) > bytes.length) {
                throw new FontValidationException(
                        "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: جدول «" + tag + "» خارج از اندازهٔ فایل است | " +
                                "اقدام لازم maintainer: فایل فونت آسیب‌دیده را با نسخهٔ اصلی جایگزین کنید."
                );
            }
            tags.add(tag);
            tagSet.add(tag);
        }

        if (!tagSet.contains("head")) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: جدول ضروری head در فونت یافت نشد | " +
                            "اقدام لازم maintainer: فونت استاندارد TTF/OTF وزیرمتن را جایگزین کنید."
            );
        }
        if (!tagSet.contains("cmap")) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: جدول ضروری cmap در فونت یافت نشد | " +
                            "اقدام لازم maintainer: فونت استاندارد TTF/OTF وزیرمتن را جایگزین کنید."
            );
        }
        boolean hasOutlines = tagSet.contains("glyf") || tagSet.contains("CFF ") || tagSet.contains("CFF2");
        if (!hasOutlines) {
            throw new FontValidationException(
                    "فایل مشکل‌دار: " + sourceName + " | نوع مشکل: جدول خطوط حروف (glyf/CFF) در فونت یافت نشد | " +
                            "اقدام لازم maintainer: فونت استاندارد TTF/OTF وزیرمتن را جایگزین کنید."
            );
        }

        // Quick stream check so InputStream reads cleanly
        try (ByteArrayInputStream ignore = new ByteArrayInputStream(bytes, 0, 16)) {
            ignore.read();
        } catch (IOException ignored) {
            // ByteArrayInputStream never throws on read
        }

        return new ValidatedFontInfo(signatureLabel, numTables, bytes.length, tags);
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
