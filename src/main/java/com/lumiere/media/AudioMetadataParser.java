package com.lumiere.media;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/**
 * Lightweight zero-dependency reader for embedded title, artist, album, and cover art
 * in MP3 (ID3v2) and FLAC (Vorbis Comment + Picture blocks), with folder cover fallback.
 */
public final class AudioMetadataParser {

    public static final class AudioMeta {
        public String title;
        public String artist;
        public String album;
        public byte[] coverBytes;
        public String coverMime;
    }

    private static final String[] FOLDER_COVERS = {
        "cover.jpg", "cover.png", "folder.jpg", "folder.png", "album.jpg", "front.jpg"
    };

    private AudioMetadataParser() {}

    public static AudioMeta parse(Path filePath) {
        String fileName = filePath.getFileName().toString();
        int dot = fileName.lastIndexOf('.');
        String ext = dot >= 0 ? fileName.substring(dot).toLowerCase(Locale.ROOT) : "";
        String baseName = dot >= 0 ? fileName.substring(0, dot) : fileName;

        AudioMeta meta = new AudioMeta();
        meta.title = baseName;
        meta.artist = "Unknown Artist";
        meta.album = (ext.startsWith(".") ? ext.substring(1) : ext).toUpperCase(Locale.ROOT) + " Audio";

        try (RandomAccessFile raf = new RandomAccessFile(filePath.toFile(), "r")) {
            long len = raf.length();
            int readLen = (int) Math.min(len, 2L * 1024L * 1024L); // Up to 2MB
            byte[] buf = new byte[readLen];
            raf.readFully(buf);

            if (".flac".equals(ext) && readLen >= 4 && matchAscii(buf, 0, "fLaC")) {
                parseFlac(buf, meta);
            } else if (".mp3".equals(ext) && readLen >= 10 && matchAscii(buf, 0, "ID3")) {
                parseId3v2(buf, meta);
            }
        } catch (IOException ignored) {
            // Fallback to filename/folder
        }

        // Try parsing "Artist - Title" from filename if still default
        if ("Unknown Artist".equals(meta.artist) && baseName.contains(" - ")) {
            int idx = baseName.indexOf(" - ");
            meta.artist = baseName.substring(0, idx).trim();
            if (baseName.equals(meta.title)) {
                meta.title = baseName.substring(idx + 3).trim();
            }
        }

        // Fallback to folder cover image if no embedded art
        if (meta.coverBytes == null && filePath.getParent() != null) {
            Path dir = filePath.getParent();
            for (String name : FOLDER_COVERS) {
                Path candidate = dir.resolve(name);
                if (Files.isRegularFile(candidate)) {
                    try {
                        meta.coverBytes = Files.readAllBytes(candidate);
                        meta.coverMime = name.endsWith(".png") ? "image/png" : "image/jpeg";
                        break;
                    } catch (IOException ignored) {}
                }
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
            int len = ((buf[offset + 1] & 0xFF) << 16)
                    | ((buf[offset + 2] & 0xFF) << 8)
                    | (buf[offset + 3] & 0xFF);
            offset += 4;
            if (offset + len > buf.length) break;

            if (type == 4) {
                // VORBIS_COMMENT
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
                // PICTURE
                int p = offset + 4; // skip picture type
                if (p + 4 <= offset + len) {
                    int mimeLen = readU32BE(buf, p);
                    p += 4;
                    if (mimeLen >= 0 && p + mimeLen + 4 <= offset + len) {
                        String mime = new String(buf, p, mimeLen, StandardCharsets.US_ASCII);
                        p += mimeLen;
                        int descLen = readU32BE(buf, p);
                        p += 4 + descLen + 16; // skip width/height/depth/colors
                        if (p + 4 <= offset + len) {
                            int dataLen = readU32BE(buf, p);
                            p += 4;
                            if (dataLen > 0 && p + dataLen <= offset + len) {
                                meta.coverBytes = Arrays.copyOfRange(buf, p, p + dataLen);
                                meta.coverMime = mime.isEmpty() ? "image/jpeg" : mime;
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
        int size = ((buf[6] & 0x7F) << 21)
                 | ((buf[7] & 0x7F) << 14)
                 | ((buf[8] & 0x7F) << 7)
                 | (buf[9] & 0x7F);
        int limit = Math.min(buf.length, 10 + size);
        int pos = 10;

        while (pos + 10 <= limit) {
            String id = new String(buf, pos, 4, StandardCharsets.US_ASCII);
            if (!id.matches("^[A-Z0-9]{4}$")) break;

            int frameSize = (version == 4)
                ? (((buf[pos + 4] & 0x7F) << 21)
                 | ((buf[pos + 5] & 0x7F) << 14)
                 | ((buf[pos + 6] & 0x7F) << 7)
                 | (buf[pos + 7] & 0x7F))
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
                    String mime = new String(buf, p, mimeEnd - p, StandardCharsets.US_ASCII);
                    p = mimeEnd + 2; // skip null + picture type
                    if (enc == 1 || enc == 2) {
                        while (p + 1 < pos + frameSize && !(buf[p] == 0 && buf[p + 1] == 0)) {
                            p += 2;
                        }
                        p += 2;
                    } else {
                        int descEnd = indexOfZero(buf, p, pos + frameSize);
                        p = descEnd >= 0 ? descEnd + 1 : p;
                    }
                    if (p < pos + frameSize) {
                        meta.coverBytes = Arrays.copyOfRange(buf, p, pos + frameSize);
                        meta.coverMime = mime.isEmpty() ? "image/jpeg" : mime;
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
            int offset = (start + 1 < end && (buf[start] & 0xFF) == 0xFF && (buf[start + 1] & 0xFF) == 0xFE)
                ? start + 2 : start;
            str = new String(buf, offset, Math.max(0, end - offset), StandardCharsets.UTF_16LE);
        } else {
            str = new String(buf, start, end - start, StandardCharsets.UTF_8);
        }
        return str.replace("\0", "").trim();
    }

    private static int indexOfZero(byte[] buf, int from, int limit) {
        for (int i = from; i < limit; i++) {
            if (buf[i] == 0) return i;
        }
        return -1;
    }

    private static boolean matchAscii(byte[] buf, int off, String s) {
        if (off + s.length() > buf.length) return false;
        for (int i = 0; i < s.length(); i++) {
            if (buf[off + i] != (byte) s.charAt(i)) return false;
        }
        return true;
    }

    private static int readU32LE(byte[] b, int o) {
        return (b[o] & 0xFF)
             | ((b[o + 1] & 0xFF) << 8)
             | ((b[o + 2] & 0xFF) << 16)
             | ((b[o + 3] & 0xFF) << 24);
    }

    private static int readU32BE(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24)
             | ((b[o + 1] & 0xFF) << 16)
             | ((b[o + 2] & 0xFF) << 8)
             | (b[o + 3] & 0xFF);
    }
}
