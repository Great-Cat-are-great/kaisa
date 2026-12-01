package org.yuanlaoyuan.kaisa.core;

import java.io.IOException;
import java.io.InputStream;

/** 流式读写小工具：全部操作都不缓存整份文件，只按块搬运。 */
public final class IoUtil {

    private IoUtil() {
    }

    /** 尽量读满 len 字节，返回实际读到的字节数（可能小于 len，表示流已结束）。 */
    public static int readFully(InputStream in, byte[] buf, int len) throws IOException {
        int total = 0;
        while (total < len) {
            int n = in.read(buf, total, len - total);
            if (n < 0) {
                break;
            }
            if (n == 0) {
                continue;
            }
            total += n;
        }
        return total;
    }

    /** 必须读满 len 字节，否则抛出"数据被截断"。 */
    public static void readExact(InputStream in, byte[] buf, int len, String what) throws IOException {
        int n = readFully(in, buf, len);
        if (n < len) {
            throw new KaisaException(KaisaException.ERR_TRUNCATED,
                    "数据被截断：读取" + what + "需要 " + len + " 字节，实际只有 " + n + " 字节");
        }
    }
}
