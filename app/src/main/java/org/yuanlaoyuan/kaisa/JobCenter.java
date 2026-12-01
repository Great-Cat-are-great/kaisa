package org.yuanlaoyuan.kaisa;

/**
 * 单任务状态中枢：Service 写、Activity 读。
 * 只保存轻量状态，不缓存任何文件内容，3 GiB 任务也不会占用额外内存。
 */
public final class JobCenter {

    public static final int STATE_IDLE = 0;
    public static final int STATE_RUNNING = 1;
    public static final int STATE_DONE = 2;
    public static final int STATE_FAILED = 3;
    public static final int STATE_CANCELLED = 4;

    /** 可取消对象。 */
    public interface Cancellable {
        void cancel();
    }

    private static volatile int state = STATE_IDLE;
    private static volatile long doneBytes;
    private static volatile long totalBytes;
    private static volatile int chunkIndex;
    private static volatile long startedAt;
    private static volatile long finishedAt;
    private static volatile String headline = "";
    private static volatile String resultTitle = "";
    private static volatile String resultBody = "";
    private static volatile String errorMessage = "";
    private static volatile Cancellable cancelTarget;

    private JobCenter() {
    }

    public static synchronized void begin(String head, long total) {
        state = STATE_RUNNING;
        headline = head == null ? "" : head;
        doneBytes = 0L;
        totalBytes = Math.max(0L, total);
        chunkIndex = 0;
        startedAt = System.currentTimeMillis();
        finishedAt = 0L;
        resultTitle = "";
        resultBody = "";
        errorMessage = "";
        cancelTarget = null;
    }

    public static void setCancelTarget(Cancellable c) {
        cancelTarget = c;
    }

    public static void progress(long done, int chunk) {
        doneBytes = done;
        chunkIndex = chunk;
    }

    public static synchronized void progress(long done, long total, int chunk) {
        doneBytes = done;
        chunkIndex = chunk;
        if (total > 0L) {
            totalBytes = total;
        }
    }

    public static synchronized void done(String title, String body) {
        state = STATE_DONE;
        finishedAt = System.currentTimeMillis();
        resultTitle = title == null ? "完成" : title;
        resultBody = body == null ? "" : body;
        cancelTarget = null;
    }

    public static synchronized void failed(String message) {
        state = STATE_FAILED;
        finishedAt = System.currentTimeMillis();
        errorMessage = message == null ? "未知错误" : message;
        resultTitle = "任务失败";
        cancelTarget = null;
    }

    public static synchronized void cancelled() {
        state = STATE_CANCELLED;
        finishedAt = System.currentTimeMillis();
        resultTitle = "已取消";
        resultBody = "任务已被手动终止，输出文件已清理。";
        cancelTarget = null;
    }

    public static void requestCancel() {
        Cancellable c = cancelTarget;
        if (c != null) {
            c.cancel();
        }
    }

    public static int getState() {
        return state;
    }

    public static long getDoneBytes() {
        return doneBytes;
    }

    public static long getTotalBytes() {
        return totalBytes;
    }

    public static int getChunkIndex() {
        return chunkIndex;
    }

    public static long getStartedAt() {
        return startedAt;
    }

    public static long getFinishedAt() {
        return finishedAt;
    }

    public static String getHeadline() {
        return headline;
    }

    public static String getResultTitle() {
        return resultTitle;
    }

    public static String getResultBody() {
        return resultBody;
    }

    public static String getErrorMessage() {
        return errorMessage;
    }

    public static boolean isRunning() {
        return state == STATE_RUNNING;
    }
}
