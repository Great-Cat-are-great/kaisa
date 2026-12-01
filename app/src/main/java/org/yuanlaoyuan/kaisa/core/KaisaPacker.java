package org.yuanlaoyuan.kaisa.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Random;
import java.util.zip.CRC32;

/**
 * 打包器：把任意文件按固定分片逐块移位加密，再逐块写入 .kaisa 归档。
 *
 * 全程流式：内存占用只与分片大小有关（默认 1 MiB），与文件大小无关，
 * 因此 3 GiB 甚至更大的文件也不需要一次性载入内存。
 */
public final class KaisaPacker {

    /** 进度回调，每写完一个分片回调一次。 */
    public interface Listener {
        void onProgress(long doneBytes, long totalBytes, int chunkIndex);
    }

    /** 取消信号。 */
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

    /** 打包结果摘要。 */
    public static final class Result {
        public int shift;
        public long plainSize;
        public int chunkSize;
        public long chunkCount;
        public long millis;
        public long bytesWritten;
        public byte[] plainSha256;
        public String originalName;
    }

    private static final Random SHIFT_RANDOM = new SecureRandom();

    private KaisaPacker() {
    }

    /** 随机生成 1..25 的移位量。 */
    public static int randomShift() {
        return SHIFT_RANDOM.nextInt(Caesar.KEY_SPACE) + 1;
    }

    /**
     * 打包。
     *
     * @param in            输入明文流（调用方负责关闭）
     * @param plainSize     明文字节数（必须准确，头部需要预先写入）
     * @param originalName  原始文件名（会以密文形式写入包内）
     * @param out           输出 .kaisa 流
     * @param chunkSize     分片大小
     * @param forcedShift   指定移位量（1..25）；传 0 表示随机生成
     */
    public static Result pack(InputStream in, long plainSize, String originalName, OutputStream out,
                              int chunkSize, int forcedShift,
                              Listener listener, Control control) throws IOException {
        if (plainSize < 0L) {
            throw new KaisaException(KaisaException.ERR_PARAM, "明文长度非法：" + plainSize);
        }
        if (chunkSize < KaisaFormat.MIN_CHUNK_SIZE || chunkSize > KaisaFormat.MAX_CHUNK_SIZE) {
            throw new KaisaException(KaisaException.ERR_PARAM, "分片大小超出允许范围：" + chunkSize);
        }
        if (originalName == null || originalName.isEmpty()) {
            originalName = "unnamed.bin";
        }
        byte[] nameBytes = originalName.getBytes(StandardCharsets.UTF_8);
        if (nameBytes.length > KaisaFormat.NAME_MAX) {
            throw new KaisaException(KaisaException.ERR_PARAM,
                    "文件名过长（UTF-8 " + nameBytes.length + " 字节，上限 " + KaisaFormat.NAME_MAX + "）");
        }
        int shift = forcedShift == 0 ? randomShift() : Caesar.requireValidShift(forcedShift);

        long chunkCount = KaisaFormat.chunkCountFor(plainSize, chunkSize);
        long lastLen = KaisaFormat.lastChunkLength(plainSize, chunkSize);

        byte[] checkBlock = Caesar.encryptCopy(KaisaFormat.CHECK_BYTES, shift);
        byte[] nameDigest = sha256(nameBytes);
        byte[] nameCipher = Caesar.encryptCopy(nameBytes, shift);

        byte[] header = KaisaHeader.build(chunkSize, plainSize, chunkCount, checkBlock, nameDigest);

        long startMs = System.currentTimeMillis();
        long bytesWritten = 0L;

        out.write(header);
        byte[] nameLenBuf = new byte[2];
        KaisaFormat.putU16(nameLenBuf, 0, nameCipher.length);
        out.write(nameLenBuf);
        out.write(nameCipher);
        bytesWritten += header.length + 2 + nameCipher.length;

        byte[] buf = new byte[chunkSize];
        byte[] recordHeader = new byte[KaisaFormat.CHUNK_HEADER_SIZE];
        CRC32 crc = new CRC32();
        MessageDigest digest = newSha256();
        long consumed = 0L;

        for (long i = 0L; i < chunkCount; i++) {
            if (control != null) {
                control.throwIfCancelled();
            }
            int len = (i == chunkCount - 1L) ? (int) lastLen : chunkSize;
            int got = IoUtil.readFully(in, buf, len);
            if (got < len) {
                throw new KaisaException(KaisaException.ERR_IO,
                        "读取明文失败：声明长度 " + plainSize + " 字节，实际在第 " + i + " 片只读到 " + got + " 字节");
            }
            crc.reset();
            crc.update(buf, 0, len);
            digest.update(buf, 0, len);

            Caesar.encryptInPlace(buf, len, shift);

            System.arraycopy(KaisaFormat.CHUNK_MAGIC, 0, recordHeader, 0, 4);
            KaisaFormat.putU32(recordHeader, 4, i);
            KaisaFormat.putU32(recordHeader, 8, len);
            KaisaFormat.putU32(recordHeader, 12, crc.getValue());
            out.write(recordHeader);
            out.write(buf, 0, len);

            bytesWritten += KaisaFormat.CHUNK_HEADER_SIZE + len;
            consumed += len;
            if (listener != null) {
                listener.onProgress(consumed, plainSize, (int) i);
            }
        }

        if (control != null) {
            control.throwIfCancelled();
        }

        byte[] plainSha = digest.digest();
        byte[] footer = new byte[KaisaFormat.FOOTER_SIZE];
        System.arraycopy(KaisaFormat.FOOTER_MAGIC, 0, footer, 0, 4);
        KaisaFormat.putU64(footer, 4, plainSize);
        KaisaFormat.putU32(footer, 12, chunkCount);
        System.arraycopy(plainSha, 0, footer, 16, 32);
        out.write(footer);
        bytesWritten += footer.length;

        int extra = in.read();
        if (extra >= 0) {
            // 输入流比声明长度更长：说明内容与头部不符，直接失败，避免生成半截包。
            throw new KaisaException(KaisaException.ERR_PARAM,
                    "输入流实际长度大于声明长度 " + plainSize + " 字节，无法生成一致的归档");
        }

        out.flush();

        Result r = new Result();
        r.shift = shift;
        r.plainSize = plainSize;
        r.chunkSize = chunkSize;
        r.chunkCount = chunkCount;
        r.bytesWritten = bytesWritten;
        r.plainSha256 = plainSha;
        r.originalName = originalName;
        r.millis = Math.max(1L, System.currentTimeMillis() - startMs);
        return r;
    }

    public static MessageDigest newSha256() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (Exception e) {
            throw new KaisaException(KaisaException.ERR_IO, "SHA-256 不可用：" + e.getMessage(), e);
        }
    }

    public static byte[] sha256(byte[] data) throws KaisaException {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (Exception e) {
            throw new KaisaException(KaisaException.ERR_IO, "SHA-256 不可用：" + e.getMessage(), e);
        }
    }
}
