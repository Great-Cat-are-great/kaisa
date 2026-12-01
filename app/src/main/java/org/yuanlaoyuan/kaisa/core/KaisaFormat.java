package org.yuanlaoyuan.kaisa.core;

import java.nio.charset.StandardCharsets;

/**
 * .kaisa 归档容器的字节布局常量与工具方法。
 *
 * 设计定位：STORE 模式归档包（只做格式与分片封装，不做任何压缩，压缩率恒为 0%）。
 * 全部整数为小端序（little-endian）。
 *
 * 文件整体结构：
 * <pre>
 *   [128 字节文件头]
 *   [2 字节 名字密文长度 n][n 字节 名字密文]
 *   [分片记录 0][分片记录 1]...[分片记录 chunkCount-1]
 *   [48 字节包尾记录]
 * </pre>
 *
 * 128 字节文件头布局：
 * <pre>
 *   偏移 长度 字段
 *   0     4   MAGIC = "KSA1"
 *   4     1   version = 1
 *   5     1   flags   bit0 = 文件名已脱敏
 *   6     1   cipher  = 1（字节域凯撒 mod 256）
 *   7     1   keySpace = 25
 *   8     4   chunkSize（分片大小，字节）
 *   12    8   plainSize（明文字节数）
 *   20    4   chunkCount（分片数量）
 *   24   32   checkBlock（固定校验文字经移位后的密文，用于反推移位）
 *   56   32   nameDigest = SHA-256(原始文件名 UTF-8)
 *   88   32   保留
 *   120   4   headerCrc32（对偏移 0..119 计算）
 *   124   4   保留
 * </pre>
 *
 * 分片记录（每片 16 字节记录头 + 密文）：
 * <pre>
 *   0  4  MAGIC = "KSC1"
 *   4  4  分片序号 index
 *   8  4  本片明文长度 len
 *   12 4  本片明文 CRC32
 *   16 len 密文
 * </pre>
 *
 * 包尾记录（48 字节）：
 * <pre>
 *   0  4  MAGIC = "KSE1"
 *   4  8  plainSize
 *   12 4  chunkCount
 *   16 32 SHA-256(完整明文)
 * </pre>
 */
public final class KaisaFormat {

    /** 文件头魔数。 */
    public static final byte[] MAGIC = new byte[]{'K', 'S', 'A', '1'};

    public static final int VERSION = 1;

    /** 文件头固定长度。 */
    public static final int HEADER_SIZE = 128;

    /** 默认分片大小：1 MiB（3 GiB 文件约 3072 片）。 */
    public static final int DEFAULT_CHUNK_SIZE = 1 << 20;

    /** 允许的分片大小范围。 */
    public static final int MIN_CHUNK_SIZE = 1 << 12;   // 4 KiB
    public static final int MAX_CHUNK_SIZE = 1 << 24;   // 16 MiB

    /** 校验块长度：与固定明文等长。 */
    public static final int CHECK_BLOCK_SIZE = 32;

    /**
     * 固定校验明文（教学演示的关键弱点）：
     * 每一份 .kaisa 都用它移位后生成的 32 字节密文放在文件头。
     * 任何拿到包的人只要拿这 32 字节与 25 种移位逐一比对，就能确定整份文件的移位量。
     */
    public static final String CHECK_PLAINTEXT = "YUANLAOYUAN-KAISA-DEMO-VERIFY123";
    public static final byte[] CHECK_BYTES = CHECK_PLAINTEXT.getBytes(StandardCharsets.US_ASCII);

    /** 文件名密文长度上限。 */
    public static final int NAME_MAX = 1024;

    /** 分片记录魔数。 */
    public static final byte[] CHUNK_MAGIC = new byte[]{'K', 'S', 'C', '1'};
    /** 分片记录头长度。 */
    public static final int CHUNK_HEADER_SIZE = 16;

    /** 包尾记录魔数。 */
    public static final byte[] FOOTER_MAGIC = new byte[]{'K', 'S', 'E', '1'};
    /** 包尾记录长度。 */
    public static final int FOOTER_SIZE = 48;

    /** 文件扩展名。 */
    public static final String EXTENSION = ".kaisa";

    /** 发行方。 */
    public static final String PUBLISHER = "元老院";

    /** flags：文件名已脱敏。 */
    public static final int FLAG_NAME_DESENSITIZED = 0x01;

    /** cipher id：字节域凯撒。 */
    public static final int CIPHER_CAESAR_BYTE = 1;

    // ---- 头部偏移 ----
    public static final int OFF_MAGIC = 0;
    public static final int OFF_VERSION = 4;
    public static final int OFF_FLAGS = 5;
    public static final int OFF_CIPHER = 6;
    public static final int OFF_KEYSPACE = 7;
    public static final int OFF_CHUNK_SIZE = 8;
    public static final int OFF_PLAIN_SIZE = 12;
    public static final int OFF_CHUNK_COUNT = 20;
    public static final int OFF_CHECK_BLOCK = 24;
    public static final int OFF_NAME_DIGEST = 56;
    public static final int OFF_RESERVED = 88;
    public static final int OFF_HEADER_CRC = 120;
    public static final int OFF_RESERVED2 = 124;
    /** 头部 CRC 覆盖范围长度。 */
    public static final int HEADER_CRC_SPAN = 120;

    private KaisaFormat() {
    }

    public static long chunkCountFor(long plainSize, int chunkSize) {
        if (plainSize <= 0) {
            return 0L;
        }
        return (plainSize + chunkSize - 1L) / chunkSize;
    }

    public static long lastChunkLength(long plainSize, int chunkSize) {
        long count = chunkCountFor(plainSize, chunkSize);
        if (count == 0L) {
            return 0L;
        }
        return plainSize - (count - 1L) * (long) chunkSize;
    }

    // ---- 小端序读写 ----
    public static void putU16(byte[] a, int off, int v) {
        a[off] = (byte) (v & 0xFF);
        a[off + 1] = (byte) ((v >>> 8) & 0xFF);
    }

    public static void putU32(byte[] a, int off, long v) {
        a[off] = (byte) (v & 0xFF);
        a[off + 1] = (byte) ((v >>> 8) & 0xFF);
        a[off + 2] = (byte) ((v >>> 16) & 0xFF);
        a[off + 3] = (byte) ((v >>> 24) & 0xFF);
    }

    public static void putU64(byte[] a, int off, long v) {
        for (int i = 0; i < 8; i++) {
            a[off + i] = (byte) ((v >>> (8 * i)) & 0xFF);
        }
    }

    public static int getU16(byte[] a, int off) {
        return (a[off] & 0xFF) | ((a[off + 1] & 0xFF) << 8);
    }

    public static long getU32(byte[] a, int off) {
        return ((long) (a[off] & 0xFF))
                | ((long) (a[off + 1] & 0xFF) << 8)
                | ((long) (a[off + 2] & 0xFF) << 16)
                | ((long) (a[off + 3] & 0xFF) << 24);
    }

    public static long getU64(byte[] a, int off) {
        long v = 0L;
        for (int i = 7; i >= 0; i--) {
            v = (v << 8) | (long) (a[off + i] & 0xFF);
        }
        return v;
    }

    /** 文件名脱敏：去掉路径分隔符与控制字符，限制长度。 */
    public static String sanitizeFileName(String name) {
        if (name == null) {
            return "restored.bin";
        }
        String n = name.replace('\\', '_').replace('/', '_').trim();
        StringBuilder sb = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                continue;
            }
            sb.append(c);
        }
        String cleaned = sb.toString();
        if (cleaned.isEmpty()) {
            cleaned = "restored.bin";
        }
        if (cleaned.length() > 200) {
            cleaned = cleaned.substring(0, 200);
        }
        // 不允许 . 与 .. 作为文件名
        if (cleaned.equals(".") || cleaned.equals("..")) {
            cleaned = "restored.bin";
        }
        return cleaned;
    }
}
