package org.yuanlaoyuan.kaisa;

import java.util.Locale;

/** 展示层的数字格式化工具。 */
public final class Fmt {

    private Fmt() {
    }

    public static String bytes(long v) {
        if (v < 1024L) {
            return v + " B";
        }
        double kb = v / 1024.0;
        if (kb < 1024.0) {
            return String.format(Locale.US, "%.1f KiB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024.0) {
            return String.format(Locale.US, "%.2f MiB", mb);
        }
        return String.format(Locale.US, "%.2f GiB", mb / 1024.0);
    }

    public static String count(long v) {
        return String.format(Locale.US, "%,d", v);
    }

    public static String duration(long ms) {
        if (ms < 1000L) {
            return ms + " ms";
        }
        double s = ms / 1000.0;
        if (s < 60.0) {
            return String.format(Locale.US, "%.1f s", s);
        }
        long min = (long) (s / 60.0);
        double rest = s - min * 60.0;
        return String.format(Locale.US, "%d 分 %.0f 秒", min, rest);
    }

    public static String speed(long bytes, long ms) {
        if (ms <= 0L) {
            ms = 1L;
        }
        double mbPerSec = (bytes / 1048576.0) / (ms / 1000.0);
        return String.format(Locale.US, "%.1f MB/s", mbPerSec);
    }

    public static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            sb.append(String.format(Locale.US, "%02x", b));
        }
        return sb.toString();
    }

    public static String perMille(double ratio) {
        return String.format(Locale.US, "%.4f%%", ratio * 100.0);
    }
}
