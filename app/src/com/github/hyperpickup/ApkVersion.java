package com.github.hyperpickup;

import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 无 Context 读取 APK 版本号：直接解析二进制 AndroidManifest.xml（AXML）。
 *
 * <p><b>为什么需要</b>：{@code ModernXposedEntry.onPackageReady} 触发时 PA 进程的
 * Application 还没创建，{@code ActivityThread.currentApplication()} 与
 * {@code currentActivityThread().getApplication()} 都是 null，拿不到 PackageManager，
 * 版本探测只能打出 {@code v=null (code=0)}，基线判定失效。
 *
 * <p><b>为什么不用 Resources</b>：实测 PA 的 {@code resources.arsc} 里没有
 * {@code versionName}/{@code versionCode} 这两个资源名（occurrences = 0），
 * 走 {@code getIdentifier("versionName","string",pkg)} 必然拿不到。
 * 版本号只存在于 {@code AndroidManifest.xml} 的 {@code <manifest>} 属性里。
 *
 * <p><b>做法</b>：读 APK 内的 AndroidManifest.xml，按 AXML 结构解析字符串池 +
 * 起始标签的属性表，取 {@code package}、{@code versionName}、{@code versionCode}
 * 三个属性。纯读，不写临时文件，不需要 root，不依赖任何 Context。
 */
final class ApkVersion {

    private static final String TAG = "PICKUPDEBUG";
    private static final String ENTRY = "AndroidManifest.xml";

    private ApkVersion() { }

    /** 解析结果；失败时 versionName 为 null、versionCode 为 0。 */
    static final class Info {
        final String versionName;
        final long versionCode;

        Info(String versionName, long versionCode) {
            this.versionName = versionName;
            this.versionCode = versionCode;
        }

        boolean ok() { return versionName != null && !versionName.isEmpty(); }

        @Override public String toString() { return versionName + " (" + versionCode + ")"; }
    }

    /**
     * 从 APK 路径解析版本号。
     *
     * @param sourceDir base.apk 绝对路径（{@code ApplicationInfo.sourceDir}）
     */
    static Info parse(String sourceDir) {
        if (sourceDir == null || sourceDir.isEmpty()) return new Info(null, 0L);
        byte[] data = readEntry(sourceDir, ENTRY);
        if (data == null) return new Info(null, 0L);
        try {
            Info info = parseAxml(data);
            log("ApkVersion: " + new File(sourceDir).getName() + " -> " + info);
            return info;
        } catch (Throwable t) {
            log("ApkVersion: parse failed " + t + " (" + sourceDir + ")");
            return new Info(null, 0L);
        }
    }

    private static byte[] readEntry(String apkPath, String name) {
        try (ZipFile zf = new ZipFile(apkPath)) {
            ZipEntry e = zf.getEntry(name);
            if (e == null) return null;
            long len = e.getSize();
            if (len <= 0 || len > 8L * 1024 * 1024) return null;
            byte[] buf = new byte[(int) len];
            try (java.io.InputStream in = zf.getInputStream(e)) {
                int off = 0;
                while (off < buf.length) {
                    int n = in.read(buf, off, buf.length - off);
                    if (n <= 0) break;
                    off += n;
                }
                if (off != buf.length) return null;
            }
            return buf;
        } catch (Throwable t) {
            // ZipFile 打不开时退回裸流读取（APK 被占用/特殊挂载的情况）
            try (RandomAccessFile raf = new RandomAccessFile(apkPath, "r")) {
                byte[] raw = new byte[(int) Math.min(raf.length(), 16L * 1024 * 1024)];
                raf.readFully(raw);
                return extractStoredEntry(raw, name);
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    /** 极简本地文件头扫描（仅支持 STORED，作为 ZipFile 失败时的兜底）。 */
    private static byte[] extractStoredEntry(byte[] raw, String name) {
        byte[] needle = name.getBytes(Charset.forName("UTF-8"));
        for (int i = 0; i + 30 + needle.length < raw.length; i++) {
            if (raw[i] != 0x50 || raw[i + 1] != 0x4b || raw[i + 2] != 0x03 || raw[i + 3] != 0x04) continue;
            int nameLen = le16(raw, i + 26);
            if (nameLen != needle.length) continue;
            boolean match = true;
            for (int k = 0; k < nameLen; k++) {
                if (raw[i + 30 + k] != needle[k]) { match = false; break; }
            }
            if (!match) continue;
            int compMethod = le16(raw, i + 8);
            if (compMethod != 0) return null;
            int compSize = le32(raw, i + 18);
            int start = i + 30 + nameLen + le16(raw, i + 28);
            if (compSize <= 0 || start + compSize > raw.length) return null;
            byte[] out = new byte[compSize];
            System.arraycopy(raw, start, out, 0, compSize);
            return out;
        }
        return null;
    }

    // ---------------- AXML ----------------

    private static final int RES_STRING_POOL = 0x0001;
    private static final int RES_XML = 0x0003;
    private static final int RES_XML_START_ELEMENT = 0x0102;
    private static final int TYPE_STRING = 0x03;
    private static final int TYPE_INT_DEC = 0x10;

    private static Info parseAxml(byte[] d) {
        if (d.length < 8) return new Info(null, 0L);
        int type = le16(d, 0);
        if (type != RES_XML) return new Info(null, 0L);
        int headerSize = le16(d, 2);
        int fileSize = Math.min(le32(d, 4), d.length);

        String[] pool = null;
        int p = headerSize;
        while (p + 8 <= fileSize) {
            int chunkType = le16(d, p);
            int chunkHeader = le16(d, p + 2);
            int chunkSize = le32(d, p + 4);
            if (chunkSize <= 0 || p + chunkSize > fileSize) break;
            if (chunkType == RES_STRING_POOL) {
                pool = readStringPool(d, p);
            } else if (chunkType == RES_XML_START_ELEMENT) {
                Info info = readManifestTag(d, p, chunkHeader, pool);
                if (info != null) return info;
            }
            p += chunkSize;
        }
        return new Info(null, 0L);
    }

    private static String[] readStringPool(byte[] d, int base) {
        int headerSize = le16(d, base + 2);
        int count = le32(d, base + 8);
        int flags = le32(d, base + 16);
        int stringsStart = le32(d, base + 20);
        boolean utf8 = (flags & 0x100) != 0;
        if (count <= 0 || count > 200000) return null;
        String[] out = new String[count];
        int idxBase = base + headerSize;
        int dataBase = base + stringsStart;
        for (int i = 0; i < count; i++) {
            int off = le32(d, idxBase + 4 * i);
            int q = dataBase + off;
            try {
                if (utf8) {
                    int l = d[q] & 0xff; q++;
                    if ((l & 0x80) != 0) q++;
                    int l2 = d[q] & 0xff; q++;
                    if ((l2 & 0x80) != 0) { l2 = ((l2 & 0x7f) << 8) | (d[q] & 0xff); q++; }
                    out[i] = new String(d, q, l2, Charset.forName("UTF-8"));
                } else {
                    int l = le16(d, q); q += 2;
                    if ((l & 0x8000) != 0) {
                        int l2 = le16(d, q); q += 2;
                        l = ((l & 0x7fff) << 16) | l2;
                    }
                    out[i] = new String(d, q, l * 2, Charset.forName("UTF-16LE"));
                }
            } catch (Throwable t) {
                out[i] = null;
            }
        }
        return out;
    }

    /** 读第一个 start element（<manifest>）的属性表。 */
    private static Info readManifestTag(byte[] d, int base, int headerSize, String[] pool) {
        if (pool == null) return null;
        int ext = base + headerSize;                 // ResXMLTree_attrExt
        int attrStart = le16(d, ext + 8);            // attributeStart（相对 attrExt）
        int attrSize = le16(d, ext + 10);            // 单个属性大小
        int attrCount = le16(d, ext + 12);           // 属性个数
        if (attrSize <= 0) attrSize = 20;
        String name = null;
        String versionName = null;
        long versionCode = 0L;
        int a = ext + attrStart;
        for (int i = 0; i < attrCount; i++, a += attrSize) {
            int nameIdx = le32(d, a + 4);
            int rawIdx = le32(d, a + 8);
            int dataType = d[a + 15] & 0xff;
            int data = le32(d, a + 16);
            String key = (nameIdx >= 0 && nameIdx < pool.length) ? pool[nameIdx] : null;
            if (key == null) continue;
            if ("package".equals(key) && rawIdx >= 0 && rawIdx < pool.length) {
                name = pool[rawIdx];
            } else if ("versionName".equals(key)) {
                if (dataType == TYPE_STRING && data >= 0 && data < pool.length) {
                    versionName = pool[data];
                } else if (rawIdx >= 0 && rawIdx < pool.length) {
                    versionName = pool[rawIdx];
                }
            } else if ("versionCode".equals(key)) {
                if (dataType == TYPE_INT_DEC) versionCode = data & 0xffffffffL;
            }
        }
        if (versionName == null) return null;
        return new Info(versionName, versionCode);
    }

    private static int le16(byte[] d, int o) {
        return (d[o] & 0xff) | ((d[o + 1] & 0xff) << 8);
    }

    private static int le32(byte[] d, int o) {
        return (d[o] & 0xff) | ((d[o + 1] & 0xff) << 8)
                | ((d[o + 2] & 0xff) << 16) | ((d[o + 3] & 0xff) << 24);
    }

    private static void log(String msg) {
        try { Log.i(TAG, msg); } catch (Throwable ignored) { }
    }
}