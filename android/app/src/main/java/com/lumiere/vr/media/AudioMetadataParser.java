package com.lumiere.vr.media;

import android.content.ContentResolver;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;

/**
 * Zero-dependency FLAC (VORBIS_COMMENT/PICTURE) and MP3 (ID3v2) metadata parser for Android URIs.
 */
public final class AudioMetadataParser {

    public static final class AudioMeta {
        public String title;
        public String artist;
        public String album;
        public byte[] coverBytes;
    }

    private AudioMetadataParser() {}

    public static AudioMeta parse(ContentResolver resolver, Uri uri, String displayName) {
        int dot = displayName.lastIndexOf('.');
        String ext = dot >= 0 ? displayName.substring(dot).toLowerCase(Locale.ROOT) : "";
        String baseName = dot >= 0 ? displayName.substring(0, dot) : displayName;

        AudioMeta meta = new AudioMeta();
        meta.title = baseName;
        meta.artist = "Unknown Artist";
        meta.album = (ext.startsWith(".") ? ext.substring(1) : ext).toUpperCase(Locale.ROOT) + " Audio";

        try (InputStream is = resolver.openInputStream(uri)) {
            if (is != null) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] chunk = new byte[16384];
                int total = 0;
                int limit = 2 * 1024 * 1024;
                int r;
                while (total < limit && (r = is.read(chunk, 0, Math.min(chunk.length, limit - total))) > 0) {
                    bos.write(chunk, 0, r);
                    total += r;
                }
                byte[] buf = bos.toByteArray();
                if (".flac".equals(ext) && buf.length >= 4 && matchAscii(buf, 0, "fLaC")) {
                    parseFlac(buf, meta);
                } else if (".mp3".equals(ext) && buf.length >= 10 && matchAscii(buf, 0, "ID3")) {
                    parseId3v2(buf, meta);
                }
            }
        } catch (Exception ignored) {}

        if ("Unknown Artist".equals(meta.artist) && baseName.contains(" - ")) {
            int idx = baseName.indexOf(" - ");
            meta.artist = baseName.substring(0, idx).trim();
            if (baseName.equals(meta.title)) {
                meta.title = baseName.substring(idx + 3).trim();
            }
        }
        return meta;
    }

    private static void parseFlac(byte[] buf, AudioMeta meta) {
        int offset = 4;
        while (offset + 4 <= buf.length) {
            int header = buf[offset] & 0xFF;
            boolean isLast = (header & 0x80) != 0;
            int type = header & 0x7F;
            int len = ((buf[offset + 1] & 0xFF) << 16) | ((buf[offset + 2] & 0xFF) << 8) | (buf[offset + 3] & 0xFF);
            offset += 4;
            if (offset + len > buf.length) break;

            if (type == 4) {
                int p = offset;
                if (p + 4 <= offset + len) {
                    int vendorLen = readU32LE(buf, p);
                    p += 4 + vendorLen;
                    if (p + 4 <= offset + len) {
                        int count = readU32LE(buf, p);
                        p += 4;
                        for (int i = 0; i < count && p + 4 <= offset + len; i++) {
                            int cLen = readU32LE(buf, p);
                            p += 4;
                            if (cLen < 0 || p + cLen > offset + len) break;
                            String comment = new String(buf, p, cLen, StandardCharsets.UTF_8);
                            p += cLen;
                            int eq = comment.indexOf('=');
                            if (eq > 0) {
                                String key = comment.substring(0, eq).toUpperCase(Locale.ROOT);
                                String val = comment.substring(eq + 1).trim();
                                if ("TITLE".equals(key) && !val.isEmpty()) meta.title = val;
                                else if ("ARTIST".equals(key) && !val.isEmpty()) meta.artist = val;
                                else if ("ALBUM".equals(key) && !val.isEmpty()) meta.album = val;
                            }
                        }
                    }
                }
            } else if (type == 6 && meta.coverBytes == null) {
                int p = offset + 4;
                if (p + 4 <= offset + len) {
                    int mimeLen = readU32BE(buf, p);
                    p += 4 + mimeLen;
                    if (p + 4 <= offset + len) {
                        int descLen = readU32BE(buf, p);
                        p += 4 + descLen + 16;
                        if (p + 4 <= offset + len) {
                            int dataLen = readU32BE(buf, p);
                            p += 4;
                            if (dataLen > 0 && p + dataLen <= offset + len) {
                                meta.coverBytes = Arrays.copyOfRange(buf, p, p + dataLen);
                            }
                        }
                    }
                }
            }
            offset += len;
            if (isLast) break;
        }
    }

    private static void parseId3v2(byte[] buf, AudioMeta meta) {
        int version = buf[3] & 0xFF;
        int size = ((buf[6] & 0x7F) << 21) | ((buf[7] & 0x7F) << 14) | ((buf[8] & 0x7F) << 7) | (buf[9] & 0x7F);
        int limit = Math.min(buf.length, 10 + size);
        int pos = 10;

        while (pos + 10 <= limit) {
            String id = new String(buf, pos, 4, StandardCharsets.US_ASCII);
            if (!id.matches("^[A-Z0-9]{4}$")) break;
            int frameSize = (version == 4)
                ? (((buf[pos + 4] & 0x7F) << 21) | ((buf[pos + 5] & 0x7F) << 14) | ((buf[pos + 6] & 0x7F) << 7) | (buf[pos + 7] & 0x7F))
                : readU32BE(buf, pos + 4);
            pos += 10;
            if (frameSize <= 0 || pos + frameSize > limit) break;

            if ("TIT2".equals(id) || "TPE1".equals(id) || "TALB".equals(id)) {
                int enc = buf[pos] & 0xFF;
                String text = decodeId3Text(buf, pos + 1, pos + frameSize, enc);
                if (!text.isEmpty()) {
                    if ("TIT2".equals(id)) meta.title = text;
                    else if ("TPE1".equals(id)) meta.artist = text;
                    else if ("TALB".equals(id)) meta.album = text;
                }
            } else if ("APIC".equals(id) && meta.coverBytes == null) {
                int enc = buf[pos] & 0xFF;
                int p = pos + 1;
                int mimeEnd = indexOfZero(buf, p, pos + frameSize);
                if (mimeEnd > p) {
                    p = mimeEnd + 2;
                    if (enc == 1 || enc == 2) {
                        while (p + 1 < pos + frameSize && !(buf[p] == 0 && buf[p + 1] == 0)) p += 2;
                        p += 2;
                    } else {
                        int descEnd = indexOfZero(buf, p, pos + frameSize);
                        p = descEnd >= 0 ? descEnd + 1 : p;
                    }
                    if (p < pos + frameSize) {
                        meta.coverBytes = Arrays.copyOfRange(buf, p, pos + frameSize);
                    }
                }
            }
            pos += frameSize;
        }
    }

    private static String decodeId3Text(byte[] buf, int start, int end, int enc) {
        if (start >= end) return "";
        String str;
        if (enc == 1 || enc == 2) {
            int offset = (start + 1 < end && (buf[start] & 0xFF) == 0xFF && (buf[start + 1] & 0xFF) == 0xFE) ? start + 2 : start;
            str = new String(buf, offset, Math.max(0, end - offset), StandardCharsets.UTF_16LE);
        } else {
            str = new String(buf, start, end - start, StandardCharsets.UTF_8);
        }
        return str.replace("\0", "").trim();
    }

    private static int indexOfZero(byte[] buf, int from, int limit) {
        for (int i = from; i < limit; i++) if (buf[i] == 0) return i;
        return -1;
    }

    private static boolean matchAscii(byte[] buf, int off, String s) {
        if (off + s.length() > buf.length) return false;
        for (int i = 0; i < s.length(); i++) if (buf[off + i] != (byte) s.charAt(i)) return false;
        return true;
    }

    private static int readU32LE(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    private static int readU32BE(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }
}
