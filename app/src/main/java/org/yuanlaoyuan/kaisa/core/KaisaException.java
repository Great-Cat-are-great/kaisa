package org.yuanlaoyuan.kaisa.core;

import java.io.IOException;

/** 带错误码的业务异常，便于上层给出明确的中文提示。 */
public class KaisaException extends IOException {

    public static final int ERR_NOT_KAISA = 1;      // 不是 .kaisa 包
    public static final int ERR_BAD_HEADER = 2;     // 头部字段非法/CRC 不符
    public static final int ERR_BAD_SHIFT = 3;      // 校验块无法匹配任何移位
    public static final int ERR_CHUNK = 4;          // 分片损坏（魔数/序号/长度/CRC）
    public static final int ERR_DIGEST = 5;         // 整体 SHA-256 不符
    public static final int ERR_TRUNCATED = 6;      // 数据被截断
    public static final int ERR_TRAILING = 7;       // 包尾存在多余数据
    public static final int ERR_PARAM = 8;          // 入参非法
    public static final int ERR_CANCELLED = 9;      // 用户取消
    public static final int ERR_IO = 10;            // 读写失败

    private final int code;

    public KaisaException(int code, String message) {
        super(message);
        this.code = code;
    }

    public KaisaException(int code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public int getCode() {
        return code;
    }
}
