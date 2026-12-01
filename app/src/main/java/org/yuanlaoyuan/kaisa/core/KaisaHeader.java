package org.yuanlaoyuan.kaisa.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.zip.CRC32;

/**
 * .kaisa 文件头（128 字节 + 文件名密文块）的构造与解析。
 */
public final class KaisaHeader {

    public int version;
    public int flags;
    public int cipher;
    public int keySpace;
    public int chunkSize;
    public long plainSize;
    public long chunkCount;

    public final byte[] checkBlock = new byte[KaisaFormat.CHECK_BLOCK_SIZE];
    public final byte[] nameDigest = new byte[32];

    public int nameCipherLen;
    public byte[] nameCipher = new byte[0];

    public boolean headerCrcOk;

    /** 从校验块反推出来的移位量（1..25），0 表示尚未反推。 */
    public int shift;
    /** 反推时第几次尝试命中（1..25），0 表示尚未反推。 */
    public int shiftAttempts;
    /** 解密并校验后的原始文件名。 */
    public String originalName;

    public static byte[] build(int chunkSize, long plainSize, long chunkCount,
                               byte[] checkBlock, byte[] nameDigest) {
        byte[] h = new byte[KaisaFormat.HEADER_SIZE];
        System.arraycopy(KaisaFormat.MAGIC, 0, h, KaisaFormat.OFF_MAGIC, 4);
        h[KaisaFormat.OFF_VERSION] = (byte) KaisaFormat.VERSION;
        h[KaisaFormat.OFF_FLAGS] = (byte) KaisaFormat.FLAG_NAME_DESENSITIZED;
        h[KaisaFormat.OFF_CIPHER] = (byte) KaisaFormat.CIPHER_CAESAR_BYTE;
        h[KaisaFormat.OFF_KEYSPACE] = (byte) Caesar.KEY_SPACE;
        KaisaFormat.putU32(h, KaisaFormat.OFF_CHUNK_SIZE, chunkSize);
        KaisaFormat.putU64(h, KaisaFormat.OFF_PLAIN_SIZE, plainSize);
        KaisaFormat.putU32(h, KaisaFormat.OFF_CHUNK_COUNT, chunkCount);
        System.arraycopy(checkBlock, 0, h, KaisaFormat.OFF_CHECK_BLOCK, KaisaFormat.CHECK_BLOCK_SIZE);
        System.arraycopy(nameDigest, 0, h, KaisaFormat.OFF_NAME_DIGEST, 32);
        CRC32 crc = new CRC32();
        crc.update(h, 0, KaisaFormat.HEADER_CRC_SPAN);
        KaisaFormat.putU32(h, KaisaFormat.OFF_HEADER_CRC, crc.getValue());
        return h;
    }

    /** 读取文件头与文件名密文块。读完流指针停在第一个分片记录处。 */
    public static KaisaHeader read(InputStream in) throws IOException {
        byte[] h = new byte[KaisaFormat.HEADER_SIZE];
        int n = IoUtil.readFully(in, h, h.length);
        if (n < h.length) {
            throw new KaisaException(KaisaException.ERR_NOT_KAISA,
                    "不是有效的 .kaisa 归档：文件长度不足 " + KaisaFormat.HEADER_SIZE + " 字节");
        }
        for (int i = 0; i < 4; i++) {
            if (h[KaisaFormat.OFF_MAGIC + i] != KaisaFormat.MAGIC[i]) {
                throw new KaisaException(KaisaException.ERR_NOT_KAISA,
                        "不是有效的 .kaisa 归档：文件头魔数不匹配");
            }
        }
        KaisaHeader hd = new KaisaHeader();
        hd.version = h[KaisaFormat.OFF_VERSION] & 0xFF;
        hd.flags = h[KaisaFormat.OFF_FLAGS] & 0xFF;
        hd.cipher = h[KaisaFormat.OFF_CIPHER] & 0xFF;
        hd.keySpace = h[KaisaFormat.OFF_KEYSPACE] & 0xFF;
        hd.chunkSize = (int) KaisaFormat.getU32(h, KaisaFormat.OFF_CHUNK_SIZE);
        hd.plainSize = KaisaFormat.getU64(h, KaisaFormat.OFF_PLAIN_SIZE);
        hd.chunkCount = KaisaFormat.getU32(h, KaisaFormat.OFF_CHUNK_COUNT);
        System.arraycopy(h, KaisaFormat.OFF_CHECK_BLOCK, hd.checkBlock, 0, KaisaFormat.CHECK_BLOCK_SIZE);
        System.arraycopy(h, KaisaFormat.OFF_NAME_DIGEST, hd.nameDigest, 0, 32);

        CRC32 crc = new CRC32();
        crc.update(h, 0, KaisaFormat.HEADER_CRC_SPAN);
        long expected = KaisaFormat.getU32(h, KaisaFormat.OFF_HEADER_CRC);
        hd.headerCrcOk = (crc.getValue() == expected);
        if (!hd.headerCrcOk) {
            throw new KaisaException(KaisaException.ERR_BAD_HEADER, "文件头校验失败：头部已损坏或被修改");
        }
        if (hd.version != KaisaFormat.VERSION) {
            throw new KaisaException(KaisaException.ERR_BAD_HEADER, "不支持的格式版本：" + hd.version);
        }
        if (hd.cipher != KaisaFormat.CIPHER_CAESAR_BYTE) {
            throw new KaisaException(KaisaException.ERR_BAD_HEADER, "不支持的算法标识：" + hd.cipher);
        }
        if (hd.keySpace != Caesar.KEY_SPACE) {
            throw new KaisaException(KaisaException.ERR_BAD_HEADER, "密钥空间字段异常：" + hd.keySpace);
        }
        if (hd.chunkSize < KaisaFormat.MIN_CHUNK_SIZE || hd.chunkSize > KaisaFormat.MAX_CHUNK_SIZE) {
            throw new KaisaException(KaisaException.ERR_BAD_HEADER, "分片大小非法：" + hd.chunkSize);
        }
        if (hd.plainSize < 0L) {
            throw new KaisaException(KaisaException.ERR_BAD_HEADER, "明文长度非法：" + hd.plainSize);
        }
        long expectCount = KaisaFormat.chunkCountFor(hd.plainSize, hd.chunkSize);
        if (hd.chunkCount != expectCount) {
            throw new KaisaException(KaisaException.ERR_BAD_HEADER,
                    "分片数量与明文长度不符：" + hd.chunkCount + " != " + expectCount);
        }
        if (hd.chunkCount > 4194304L) {
            throw new KaisaException(KaisaException.ERR_BAD_HEADER, "分片数量超出上限：" + hd.chunkCount);
        }

        byte[] lenBuf = new byte[2];
        IoUtil.readExact(in, lenBuf, 2, "文件名密文长度");
        int nameLen = KaisaFormat.getU16(lenBuf, 0);
        if (nameLen <= 0 || nameLen > KaisaFormat.NAME_MAX) {
            throw new KaisaException(KaisaException.ERR_BAD_HEADER, "文件名密文长度非法：" + nameLen);
        }
        byte[] nameBuf = new byte[nameLen];
        IoUtil.readExact(in, nameBuf, nameLen, "文件名密文");
        hd.nameCipherLen = nameLen;
        hd.nameCipher = nameBuf;
        return hd;
    }

    /**
     * 教学演示的核心：用 32 字节已知明文校验块，暴力穷举 1..25 种移位，找出唯一匹配。
     */
    public int recoverShift() throws KaisaException {
        for (int candidate = Caesar.MIN_SHIFT; candidate <= Caesar.MAX_SHIFT; candidate++) {
            boolean hit = true;
            for (int i = 0; i < KaisaFormat.CHECK_BLOCK_SIZE; i++) {
                if (Caesar.decryptByte(checkBlock[i], candidate) != KaisaFormat.CHECK_BYTES[i]) {
                    hit = false;
                    break;
                }
            }
            if (hit) {
                shift = candidate;
                shiftAttempts = candidate;
                return candidate;
            }
        }
        throw new KaisaException(KaisaException.ERR_BAD_SHIFT,
                "校验块无法匹配 1..25 任何移位：文件头可能已损坏");
    }

    /** 解密文件名，并用 nameDigest 验证其完整性。 */
    public String decodeNameAndVerify() throws KaisaException {
        if (shift == 0) {
            throw new KaisaException(KaisaException.ERR_PARAM, "尚未反推移位，无法解密文件名");
        }
        byte[] plain = Caesar.decryptCopy(nameCipher, shift);
        String name = new String(plain, StandardCharsets.UTF_8);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(name.getBytes(StandardCharsets.UTF_8));
            if (!MessageDigest.isEqual(digest, nameDigest)) {
                throw new KaisaException(KaisaException.ERR_BAD_HEADER, "文件名摘要校验失败：头部被篡改");
            }
        } catch (KaisaException e) {
            throw e;
        } catch (Exception e) {
            throw new KaisaException(KaisaException.ERR_IO, "SHA-256 不可用：" + e.getMessage(), e);
        }
        originalName = KaisaFormat.sanitizeFileName(name);
        return originalName;
    }
}
