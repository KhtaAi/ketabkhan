package com.ketabkhan.build;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Validates Base64-encoded and decoded SFNT/OTF/TTC font assets before build integration.
 */
public final class VazirmatnFontValidator {

    public static final List<String> REQUIRED_FONT_BASES = List.of(
            "vazirmatn_regular",
            "vazirmatn_medium",
            "vazirmatn_bold"
    );

    public static final int MIN_FONT_SIZE_BYTES = 20 * 1024;
    private static final int MIN_TABLE_COUNT = 4;
    private static final int MAX_TABLE_COUNT = 128;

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
        public final int sizeBytes;
        public final String signatureLabel;
        public final int tableCount;
        public final List<String> tableTags;

        public ValidatedFontInfo(int sizeBytes, String signatureLabel, int tableCount, List<String> tableTags) {
            this.sizeBytes = sizeBytes;
            this.signatureLabel = signatureLabel;
            this.tableCount = tableCount;
            this.tableTags = Collections.unmodifiableList(new ArrayList<>(tableTags));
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
        if (rawContent == null) {
            throw new FontValidationException(
                    "خطا در «" + fileName + "»: محتوای Base64 خالی است."
            );
        }
        String sanitized = rawContent
                .replace("\uFEFF", "")
                .replace("\u200B", "")
                .replace("\u200C", "")
                .replace("\u200D", "")
                .replaceAll("\\s+", "");

        if (sanitized.isEmpty()) {
            throw new FontValidationException(
                    "خطا در «" + fileName + "»: فایل Base64 پس از پاکسازی خالی است."
            );
        }

        final byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(sanitized);
        } catch (IllegalArgumentException e) {
            throw new FontValidationException(
                    "خطا در «" + fileName + "»: رشتهٔ Base64 معتبر نیست.", e
            );
        }

        ValidatedFontInfo info = validateFontBytes(decoded, fileName);
        return new DecodedFontResult(decoded, info);
    }

    public static ValidatedFontInfo validateFontBytes(byte[] bytes, String fileName) {
        if (bytes == null || bytes.length == 0) {
            throw new FontValidationException(
                    "فایل «" + fileName + "» خالی است؛ حداقل اندازهٔ مجاز ۲۰ کیلوبایت است."
            );
        }
        if (bytes.length < MIN_FONT_SIZE_BYTES) {
            throw new FontValidationException(
                    "حجم فایل «" + fileName + "» (" + bytes.length + " بایت) کمتر از حداقل مجاز ۲۰ کیلوبایت است."
            );
        }

        String sigLabel = identifySignature(bytes);
        if (sigLabel == null) {
            throw new FontValidationException(
                    "امضای ۴ بایتی فایل «" + fileName + "» معتبر نیست (فونت TrueType/OpenType/TTC یافت نشد)."
            );
        }

        int sfntOffset = 0;
        if ("ttcf".equals(sigLabel)) {
            if (bytes.length < 16) {
                throw new FontValidationException(
                        "سرآیند کلکسیون TTC در فایل «" + fileName + "» ناقص است."
                );
            }
            ByteBuffer ttcHeader = ByteBuffer.wrap(bytes, 4, 12).order(ByteOrder.BIG_ENDIAN);
            int ttcVersion = ttcHeader.getInt();
            int numFonts = ttcHeader.getInt();
            int firstFontOffset = ttcHeader.getInt();
            if ((ttcVersion != 0x00010000 && ttcVersion != 0x00020000) || numFonts <= 0) {
                throw new FontValidationException(
                        "نسخه یا تعداد فونت در کلکسیون TTC فایل «" + fileName + "» نامعتبر است."
                );
            }
            if (firstFontOffset < 12 || firstFontOffset + 12 > bytes.length) {
                throw new FontValidationException(
                        "آفست فونت نخست در کلکسیون TTC فایل «" + fileName + "» خارج از محدوده است."
                );
            }
            String innerSig = identifySfntOnlySignature(bytes, firstFontOffset);
            if (innerSig == null) {
                throw new FontValidationException(
                        "امضای فونت درونی در کلکسیون TTC فایل «" + fileName + "» نامعتبر است."
                );
            }
            sfntOffset = firstFontOffset;
        }

        if (sfntOffset + 12 > bytes.length) {
            throw new FontValidationException(
                    "سرآیند SFNT در فایل «" + fileName + "» ناقص است."
            );
        }

        int tableCount = ((bytes[sfntOffset + 4] & 0xFF) << 8) | (bytes[sfntOffset + 5] & 0xFF);
        if (tableCount < MIN_TABLE_COUNT || tableCount > MAX_TABLE_COUNT) {
            throw new FontValidationException(
                    "تعداد جدول‌های فونت در «" + fileName + "» نامعقول است (" + tableCount + ")."
            );
        }

        long directoryEnd = (long) sfntOffset + 12L + (long) tableCount * 16L;
        if (directoryEnd > bytes.length) {
            throw new FontValidationException(
                    "فهرست جدول‌های فونت در «" + fileName + "» از طول فایل فراتر می‌رود."
            );
        }

        List<String> tableTags = new ArrayList<>(tableCount);
        Set<String> tagSet = new HashSet<>();
        for (int i = 0; i < tableCount; i++) {
            int recOffset = sfntOffset + 12 + i * 16;
            String tag = new String(bytes, recOffset, 4, StandardCharsets.US_ASCII);
            long tableOffset = readUInt32BE(bytes, recOffset + 8);
            long tableLength = readUInt32BE(bytes, recOffset + 12);
            if (tableOffset < 0 || tableLength <= 0 || tableOffset + tableLength > bytes.length) {
                throw new FontValidationException(
                        "محدودهٔ جدول «" + tag + "» در فایل «" + fileName + "» نامعتبر است."
                );
            }
            tableTags.add(tag);
            tagSet.add(tag);
        }

        if (!tagSet.contains("head")) {
            throw new FontValidationException(
                    "جدول الزامی «head» در فایل «" + fileName + "» یافت نشد."
            );
        }
        if (!tagSet.contains("cmap")) {
            throw new FontValidationException(
                    "جدول الزامی «cmap» در فایل «" + fileName + "» یافت نشد."
            );
        }
        boolean hasOutlines = tagSet.contains("glyf") || tagSet.contains("CFF ") || tagSet.contains("CFF2");
        if (!hasOutlines) {
            throw new FontValidationException(
                    "جدول خطوط حروف (glyf/CFF) در فایل «" + fileName + "» یافت نشد."
            );
        }

        return new ValidatedFontInfo(bytes.length, sigLabel, tableCount, tableTags);
    }

    private static String identifySignature(byte[] bytes) {
        if (bytes.length < 4) return null;
        if (bytes[0] == 't' && bytes[1] == 't' && bytes[2] == 'c' && bytes[3] == 'f') {
            return "ttcf";
        }
        return identifySfntOnlySignature(bytes, 0);
    }

    private static String identifySfntOnlySignature(byte[] bytes, int offset) {
        if (offset + 4 > bytes.length) return null;
        if (bytes[offset] == 0x00 && bytes[offset + 1] == 0x01
                && bytes[offset + 2] == 0x00 && bytes[offset + 3] == 0x00) {
            return "0x00010000";
        }
        String ascii = new String(bytes, offset, 4, StandardCharsets.US_ASCII);
        if ("OTTO".equals(ascii) || "true".equals(ascii)) {
            return ascii;
        }
        return null;
    }

    private static long readUInt32BE(byte[] bytes, int offset) {
        return ((long) (bytes[offset] & 0xFF) << 24)
                | ((long) (bytes[offset + 1] & 0xFF) << 16)
                | ((long) (bytes[offset + 2] & 0xFF) << 8)
                | ((long) (bytes[offset + 3] & 0xFF));
    }
}
