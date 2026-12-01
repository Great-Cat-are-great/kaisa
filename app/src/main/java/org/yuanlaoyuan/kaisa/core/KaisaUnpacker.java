package org.yuanlaoyuan.kaisa.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.zip.CRC32;

/**
 * 解包器：读 .kaisa 归档，反推移位，再逐片解密、逐片校验、逐片写回明文。
 *
 * 不持有任何密钥：移位量完全由文件头的 32 字节已知明文校验块穷举得到（1..25）。
 * 这也是本项目的教学结论——凯撒移位在已知明文面前等价于没有密钥。
 */
public final class KaisaUnpacker {

    public interface Listener {
        void onProgress(long doneBytes, long totalBytes, int chunkIndex);
    }

    public static final class Control {
        private volatile boolean cancelled;

        public void cancel() {
            cancelled = true;
        }

        public boolean isCancelled() {
            return cancelled;
        }

        public void throwIfCancelled() throws KaisaException {
            if (cancelled) {
                throw new KaisaException(KaisaException.ERR_CANCELLED, "任务已取消");
            }
        }
    }

    /** 包信息（probe 与 unpack 共用）。 */
    public static final class Info {
        public int version;
        public int flags;
        public int shift;
        public int shiftAttempts;
        public String originalName;
        public long plainSize;
        public int chunkSize;
        public long chunkCount;
        public long overheadBytes;
        public byte[] nameDigest;
        public byte[] plainSha256;
        public long millis;
        public long bytesWritten;
    }

    private KaisaUnpacker() {
    }

    /** 只读文件头：拿到移位量、原始文件名与结构参数，不解密正文。 */
    public static Info probe(InputStream in) throws IOException {
        KaisaHeader h = KaisaHeader.read(in);
        Info info = new Info();
        info.version = h.version;
        info.flags = h.flags;
        info.plainSize = h.plainSize;
        info.chunkSize = h.chunkSize;
        info.chunkCount = h.chunkCount;
        info.nameDigest = h.nameDigest;
        info.shift = h.recoverShift();
        info.shiftAttempts = h.shiftAttempts;
        info.originalName = h.decodeNameAndVerify();
        info.overheadBytes = (long) KaisaFormat.HEADER_SIZE + 2L + h.nameCipherLen
                + h.chunkCount * (long) KaisaFormat.CHUNK_HEADER_SIZE + KaisaFormat.FOOTER_SIZE;
        return info;
    }

    /** 解包并写回明文。 */
    public static Info unpack(InputStream in, OutputStream out,
                              Listener listener, Control control) throws IOException {
        long startMs = System.currentTimeMillis();
        KaisaHeader h = KaisaHeader.read(in);

        Info info = new Info();
        info.version = h.version;
        info.flags = h.flags;
        info.plainSize = h.plainSize;
        info.chunkSize = h.chunkSize;
        info.chunkCount = h.chunkCount;
        info.nameDigest = h.nameDigest;
        info.shift = h.recoverShift();
        info.shiftAttempts = h.shiftAttempts;
        info.originalName = h.decodeNameAndVerify();
        info.overheadBytes = (long) KaisaFormat.HEADER_SIZE + 2L + h.nameCipherLen
                + h.chunkCount * (long) KaisaFormat.CHUNK_HEADER_SIZE + KaisaFormat.FOOTER_SIZE;

        byte[] buf = new byte[h.chunkSize];
        byte[] recordHeader = new byte[KaisaFormat.CHUNK_HEADER_SIZE];
        CRC32 crc = new CRC32();
        MessageDigest digest = KaisaPacker.newSha256();
        long produced = 0L;
        long lastLen = KaisaFormat.lastChunkLength(h.plainSize, h.chunkSize);

        for (long i = 0L; i < h.chunkCount; i++) {
            if (control != null) {
                control.throwIfCancelled();
            }
            IoUtil.readExact(in, recordHeader, KaisaFormat.CHUNK_HEADER_SIZE, "第 " + i + " 片记录头");
            for (int k = 0; k < 4; k++) {
                if (recordHeader[k] != KaisaFormat.CHUNK_MAGIC[k]) {
                    throw new KaisaException(KaisaException.ERR_CHUNK,
                            "第 " + i + " 片记录魔数不符：归档结构已损坏");
                }
            }
            long index = KaisaFormat.getU32(recordHeader, 4);
            if (index != i) {
                throw new KaisaException(KaisaException.ERR_CHUNK,
                        "分片顺序错乱：期望第 " + i + " 片，实际是第 " + index + " 片");
            }
            int len = (int) KaisaFormat.getU32(recordHeader, 8);
            long expectLen = (i == h.chunkCount - 1L) ? lastLen : h.chunkSize;
            if (len <= 0 || len > h.chunkSize || len != expectLen) {
                throw new KaisaException(KaisaException.ERR_CHUNK,
                        "第 " + i + " 片长度非法：" + len + "（应为 " + expectLen + "）");
            }
            long expectCrc = KaisaFormat.getU32(recordHeader, 12);

            IoUtil.readExact(in, buf, len, "第 " + i + " 片密文");
            Caesar.decryptInPlace(buf, len, info.shift);

            crc.reset();
            crc.update(buf, 0, len);
            if (crc.getValue() != expectCrc) {
                throw new KaisaException(KaisaException.ERR_CHUNK,
                        "第 " + i + " 片校验失败：CRC32 不匹配，该分片已损坏或被篡改");
            }
            digest.update(buf, 0, len);
            out.write(buf, 0, len);
            produced += len;
            if (listener != null) {
                listener.onProgress(produced, h.plainSize, (int) i);
            }
        }

        if (produced != h.plainSize) {
            throw new KaisaException(KaisaException.ERR_TRUNCATED,
                    "解出的明文字节数与文件头声明不一致：" + produced + " != " + h.plainSize);
        }

        byte[] footer = new byte[KaisaFormat.FOOTER_SIZE];
        IoUtil.readExact(in, footer, KaisaFormat.FOOTER_SIZE, "包尾记录");
        for (int k = 0; k < 4; k++) {
            if (footer[k] != KaisaFormat.FOOTER_MAGIC[k]) {
                throw new KaisaException(KaisaException.ERR_TRUNCATED,
                        "包尾记录缺失：归档可能被截断");
            }
        }
        long footerSize = KaisaFormat.getU64(footer, 4);
        long footerChunks = KaisaFormat.getU32(footer, 12);
        if (footerSize != h.plainSize || footerChunks != h.chunkCount) {
            throw new KaisaException(KaisaException.ERR_BAD_HEADER,
                    "包尾与文件头不一致：归档结构已损坏");
        }
        byte[] expectSha = new byte[32];
        System.arraycopy(footer, 16, expectSha, 0, 32);
        byte[] actualSha = digest.digest();
        if (!MessageDigest.isEqual(expectSha, actualSha)) {
            throw new KaisaException(KaisaException.ERR_DIGEST,
                    "整体 SHA-256 校验失败：内容与包尾记录不一致");
        }
        if (in.read() >= 0) {
            throw new KaisaException(KaisaException.ERR_TRAILING,
                    "包尾之后存在多余数据：归档结构异常");
        }
        out.flush();

        info.plainSha256 = actualSha;
        info.bytesWritten = produced;
        info.millis = Math.max(1L, System.currentTimeMillis() - startMs);
        return info;
    }
}
