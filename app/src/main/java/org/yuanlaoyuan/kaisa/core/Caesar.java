package org.yuanlaoyuan.kaisa.core;

/**
 * 凯撒移位（字节域推广版）。
 *
 * 经典凯撒密码只在 26 个字母上循环移位，密钥空间为 25（移位 1..25，移位 0 为明文）。
 * 本工程需要处理任意二进制文件，因此把移位推广到字节域：每个字节在 0..255 上循环移位。
 * 为了保持"凯撒"的密钥空间特征，密钥仍然只允许 1..25 这 25 种取值（不使用 26..255）。
 *
 * 这是一个教学演示算法：密钥空间恒为 25，且同一移位作用于整份文件，
 * 拿到任何一段已知明文就能反推移位，因此不具备实际保密能力。
 */
public final class Caesar {

    /** 最小移位（0 视为不加密，不纳入密钥空间）。 */
    public static final int MIN_SHIFT = 1;
    /** 最大移位。 */
    public static final int MAX_SHIFT = 25;
    /** 密钥空间大小：25 种移位。 */
    public static final int KEY_SPACE = 25;

    private Caesar() {
    }

    public static boolean isValidShift(int shift) {
        return shift >= MIN_SHIFT && shift <= MAX_SHIFT;
    }

    /** 校验并归一化移位值。 */
    public static int requireValidShift(int shift) {
        if (!isValidShift(shift)) {
            throw new IllegalArgumentException("移位量必须落在 1..25 之间：" + shift);
        }
        return shift;
    }

    public static byte encryptByte(byte b, int shift) {
        return (byte) (((b & 0xFF) + shift) & 0xFF);
    }

    public static byte decryptByte(byte b, int shift) {
        return (byte) (((b & 0xFF) - shift) & 0xFF);
    }

    /** 原地加密前 len 个字节。 */
    public static void encryptInPlace(byte[] buf, int len, int shift) {
        int s = shift;
        for (int i = 0; i < len; i++) {
            buf[i] = (byte) (((buf[i] & 0xFF) + s) & 0xFF);
        }
    }

    /** 原地解密前 len 个字节。 */
    public static void decryptInPlace(byte[] buf, int len, int shift) {
        int s = shift;
        for (int i = 0; i < len; i++) {
            buf[i] = (byte) (((buf[i] & 0xFF) - s) & 0xFF);
        }
    }

    public static byte[] encryptCopy(byte[] src, int shift) {
        byte[] out = new byte[src.length];
        System.arraycopy(src, 0, out, 0, src.length);
        encryptInPlace(out, out.length, shift);
        return out;
    }

    public static byte[] decryptCopy(byte[] src, int shift) {
        byte[] out = new byte[src.length];
        System.arraycopy(src, 0, out, 0, src.length);
        decryptInPlace(out, out.length, shift);
        return out;
    }
}
