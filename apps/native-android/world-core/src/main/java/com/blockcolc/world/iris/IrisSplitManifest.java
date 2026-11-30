package com.blockcolc.world.iris;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Reads only the root of a compiled APK manifest, before adding an offline file
 * to an inherit-existing PackageInstaller session. The system verifies APK signatures. */
public final class IrisSplitManifest {
    private static final String ANDROID = "http://schemas.android.com/apk/res/android";

    private IrisSplitManifest() {}

    public static void verify(byte[] manifest, String applicationId, int code) throws IOException {
        try {
            ByteBuffer xml = ByteBuffer.wrap(manifest).order(ByteOrder.LITTLE_ENDIAN);
            if (xml.remaining() < 8 || u16(xml, 0) != 3 || xml.getInt(4) != xml.limit())
                throw invalid();
            Pool pool = null;
            for (int pos = u16(xml, 2); pos < xml.limit();) {
                int type = u16(xml, pos);
                int header = u16(xml, pos + 2);
                int size = xml.getInt(pos + 4);
                if (header < 8 || size < header || size > xml.limit() - pos) throw invalid();
                if (type == 1) pool = new Pool(xml, pos, size);
                if (type == 0x102) {
                    if (pool == null || header != 16) throw invalid();
                    int ext = pos + header;
                    if (!"manifest".equals(pool.get(xml.getInt(ext + 4)))) throw invalid();
                    int first = ext + u16(xml, ext + 8);
                    int stride = u16(xml, ext + 10);
                    int count = u16(xml, ext + 12);
                    if (stride != 20 || first < ext + 20 || first + (long) stride * count > pos + size) throw invalid();
                    boolean correctPackage = false, correctName = false, feature = false, correctCode = false;
                    for (int i = 0; i < count; i++) {
                        int a = first + stride * i;
                        String namespace = pool.get(xml.getInt(a));
                        String name = pool.get(xml.getInt(a + 4));
                        int valueType = xml.get(a + 15) & 255;
                        int value = xml.getInt(a + 16);
                        if (namespace == null && "package".equals(name))
                            correctPackage = valueType == 3 && applicationId.equals(pool.get(value));
                        if (namespace == null && "split".equals(name))
                            correctName = valueType == 3 && "blockcolc_iris".equals(pool.get(value));
                        if (ANDROID.equals(namespace) && "isFeatureSplit".equals(name))
                            feature = valueType == 0x12 && value != 0;
                        if (ANDROID.equals(namespace) && "versionCode".equals(name))
                            correctCode = (valueType == 0x10 || valueType == 0x11) && value == code;
                        if (ANDROID.equals(namespace) && "versionCodeMajor".equals(name) && value != 0) throw invalid();
                    }
                    if (correctPackage && correctName && correctCode && feature) return;
                    throw invalid();
                }
                pos += size;
            }
        } catch (IndexOutOfBoundsException | IllegalArgumentException e) {
            throw new IOException("Malformed Android manifest", e);
        }
        throw invalid();
    }

    private static class Pool {
        final ByteBuffer xml;
        final int offset, start, end, count;
        final boolean utf8;

        Pool(ByteBuffer xml, int pos, int size) throws IOException {
            this.xml = xml;
            offset = pos + u16(xml, pos + 2);
            end = pos + size;
            count = xml.getInt(pos + 8);
            start = pos + xml.getInt(pos + 20);
            utf8 = (xml.getInt(pos + 16) & 0x100) != 0;
            if (count < 0 || offset < pos + 28 || start < offset + (long)count * 4 || start > end) throw invalid();
        }

        String get(int index) throws IOException {
            if (index == -1) return null;
            if (index < 0 || index >= count) throw invalid();
            int p = start + xml.getInt(offset + index * 4);
            if (p < start || p >= end) throw invalid();
            int bytes;
            if (utf8) {
                p += (xml.get(p) & 0x80) == 0 ? 1 : 2;
                int first = xml.get(p++) & 255;
                bytes = first < 128 ? first : ((first & 127) << 8) | (xml.get(p++) & 255);
            } else {
                int units = u16(xml, p);
                p += 2;
                if ((units & 0x8000) != 0) throw invalid(); // Root identifiers are short.
                bytes = units * 2;
            }
            if (p > end - bytes) throw invalid();
            return new String(xml.array(), p, bytes, utf8 ? StandardCharsets.UTF_8 : StandardCharsets.UTF_16LE);
        }
    }

    private static int u16(ByteBuffer xml, int p) { return xml.getShort(p) & 65535; }
    private static IOException invalid() { return new IOException("Expected the matching Blockcolc Iris feature split"); }
}
