package org.yuanlaoyuan.kaisa;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

import org.yuanlaoyuan.kaisa.core.KaisaException;
import org.yuanlaoyuan.kaisa.core.KaisaFormat;
import org.yuanlaoyuan.kaisa.core.KaisaPacker;
import org.yuanlaoyuan.kaisa.core.KaisaUnpacker;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 前台服务：承载 3 GiB 级长任务的流式加解密。
 * 任务跑在独立线程，进度写入 JobCenter 供界面轮询，同时更新常驻通知，
 * 这样即使界面被切到后台，任务也不会被系统回收。
 */
public class KaisaService extends Service {

    public static final String ACTION_START = "org.yuanlaoyuan.kaisa.action.START";
    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_IN = "in_uri";
    public static final String EXTRA_OUT = "out_uri";
    public static final String EXTRA_SIZE = "plain_size";
    public static final String EXTRA_NAME = "plain_name";

    public static final String MODE_ENCRYPT = "encrypt";
    public static final String MODE_DECRYPT = "decrypt";

    private static final String CHANNEL_ID = "kaisa_job_channel";
    private static final int NOTIF_ID = 0x4B53;

    private NotificationManager notificationManager;
    private PowerManager.WakeLock wakeLock;
    private volatile boolean jobActive;
    private long lastNotifAt;
    private long startElapsedMs;

    @Override
    public void onCreate() {
        super.onCreate();
        notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "加密任务进度", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("凯撒加密的分片流式任务进度");
            channel.setShowBadge(false);
            notificationManager.createNotificationChannel(channel);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || !ACTION_START.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (jobActive) {
            // 同一时刻只允许一个任务
            return START_NOT_STICKY;
        }
        final String mode = intent.getStringExtra(EXTRA_MODE);
        final String inStr = intent.getStringExtra(EXTRA_IN);
        final String outStr = intent.getStringExtra(EXTRA_OUT);
        final long size = intent.getLongExtra(EXTRA_SIZE, -1L);
        final String name = intent.getStringExtra(EXTRA_NAME);

        if (mode == null || inStr == null || outStr == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        jobActive = true;
        startElapsedMs = SystemClock.elapsedRealtime();
        lastNotifAt = 0L;
        boolean encrypt = MODE_ENCRYPT.equals(mode);
        JobCenter.begin((encrypt ? "加密：" : "解密：") + (name == null ? "文件" : name), size);
        startInForeground(encrypt ? "加密任务启动中" : "解密任务启动中", -1L);
        acquireWakeLock();

        final Uri inUri = Uri.parse(inStr);
        final Uri outUri = Uri.parse(outStr);
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (encrypt) {
                        doEncrypt(inUri, outUri, size, name);
                    } else {
                        doDecrypt(inUri, outUri);
                    }
                } catch (Throwable t) {
                    handleFailure(t, outUri);
                } finally {
                    jobActive = false;
                    releaseWakeLock();
                    stopSelf();
                }
            }
        }, "kaisa-worker");
        worker.setPriority(Thread.NORM_PRIORITY - 1);
        worker.start();
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ------------------------------------------------------------------ 加密

    private void doEncrypt(Uri inUri, Uri outUri, long size, String name) throws IOException {
        ContentResolver cr = getContentResolver();
        InputStream rawIn = null;
        OutputStream rawOut = null;
        KaisaPacker.Control control = new KaisaPacker.Control();
        JobCenter.setCancelTarget(new JobCenter.Cancellable() {
            @Override
            public void cancel() {
                control.cancel();
            }
        });
        long startMs = SystemClock.elapsedRealtime();
        try {
            rawIn = cr.openInputStream(inUri);
            if (rawIn == null) {
                throw new IOException("无法读取所选文件");
            }
            rawOut = cr.openOutputStream(outUri, "w");
            if (rawOut == null) {
                throw new IOException("无法写入目标位置");
            }
            BufferedInputStream in = new BufferedInputStream(rawIn, 256 * 1024);
            BufferedOutputStream out = new BufferedOutputStream(rawOut, 256 * 1024);

            KaisaPacker.Result r = KaisaPacker.pack(in, size, name, out,
                    KaisaFormat.DEFAULT_CHUNK_SIZE, 0, new Sink(), control);
            out.flush();

            long ms = SystemClock.elapsedRealtime() - startMs;
            long overhead = r.bytesWritten - r.plainSize;
            StringBuilder sb = new StringBuilder();
            sb.append("明文大小  = ").append(Fmt.bytes(r.plainSize))
                    .append("（").append(Fmt.count(r.plainSize)).append(" 字节）\n");
            sb.append("分片      = ").append(r.chunkCount).append(" × ").append(Fmt.bytes(r.chunkSize)).append("\n");
            sb.append("包体大小  = ").append(Fmt.bytes(r.bytesWritten)).append("\n");
            sb.append("格式开销  = ").append(Fmt.count(overhead)).append(" 字节\n");
            sb.append("压缩率    = 0%\n");
            sb.append("耗时      = ").append(Fmt.duration(ms)).append(" · ").append(Fmt.speed(r.plainSize, ms)).append("\n");
            sb.append("SHA-256   = ").append(Fmt.hex(r.plainSha256)).append("\n");
            sb.append("输出      = 已写入所选位置");

            JobCenter.done("加密完成", sb.toString());
            finishNotification("加密完成", "已生成 .kaisa 归档");
        } catch (IOException e) {
            throw e;
        } finally {
            closeQuietly(rawIn);
            closeQuietly(rawOut);
        }
    }

    // ------------------------------------------------------------------ 解密

    private void doDecrypt(Uri inUri, Uri outUri) throws IOException {
        ContentResolver cr = getContentResolver();
        InputStream rawIn = null;
        OutputStream rawOut = null;
        KaisaUnpacker.Control control = new KaisaUnpacker.Control();
        JobCenter.setCancelTarget(new JobCenter.Cancellable() {
            @Override
            public void cancel() {
                control.cancel();
            }
        });
        long startMs = SystemClock.elapsedRealtime();
        try {
            rawIn = cr.openInputStream(inUri);
            if (rawIn == null) {
                throw new IOException("无法读取所选 .kaisa 文件");
            }
            rawOut = cr.openOutputStream(outUri, "w");
            if (rawOut == null) {
                throw new IOException("无法写入目标位置");
            }
            BufferedInputStream in = new BufferedInputStream(rawIn, 256 * 1024);
            BufferedOutputStream out = new BufferedOutputStream(rawOut, 256 * 1024);

            KaisaUnpacker.Info info = KaisaUnpacker.unpack(in, out, new Sink(), control);
            out.flush();

            long ms = SystemClock.elapsedRealtime() - startMs;
            StringBuilder sb = new StringBuilder();
            sb.append("原始文件名 = ").append(info.originalName).append("\n");
            sb.append("明文大小  = ").append(Fmt.bytes(info.plainSize))
                    .append("（").append(Fmt.count(info.plainSize)).append(" 字节）\n");
            sb.append("分片      = ").append(info.chunkCount).append(" × ").append(Fmt.bytes(info.chunkSize)).append("\n");
            sb.append("完整性    = 逐片 CRC32 通过 · 整体 SHA-256 通过\n");
            sb.append("SHA-256   = ").append(Fmt.hex(info.plainSha256)).append("\n");
            sb.append("耗时      = ").append(Fmt.duration(ms)).append(" · ").append(Fmt.speed(info.plainSize, ms)).append("\n");
            sb.append("输出      = 已写入所选位置");

            JobCenter.done("解密完成", sb.toString());
            finishNotification("解密完成", "原始文件已还原");
        } finally {
            closeQuietly(rawIn);
            closeQuietly(rawOut);
        }
    }

    // ------------------------------------------------------------------ 失败处理

    private void handleFailure(Throwable t, Uri outUri) {
        boolean cancelled = t instanceof KaisaException
                && ((KaisaException) t).getCode() == KaisaException.ERR_CANCELLED;
        deleteQuietly(outUri);
        if (cancelled) {
            JobCenter.cancelled();
            finishNotification("已取消", "任务被终止");
            return;
        }
        String msg;
        if (t instanceof KaisaException) {
            msg = t.getMessage();
        } else if (t instanceof IOException) {
            msg = "读写失败：" + t.getMessage();
        } else {
            msg = "任务异常：" + t.getClass().getSimpleName() + " " + t.getMessage();
        }
        JobCenter.failed(msg);
        finishNotification("任务失败", msg == null ? "" : msg);
    }

    private void deleteQuietly(Uri uri) {
        if (uri == null) {
            return;
        }
        try {
            getContentResolver().delete(uri, null, null);
        } catch (Throwable ignored) {
            // 部分 DocumentsProvider 不支持删除，保留原状
        }
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c == null) {
            return;
        }
        try {
            c.close();
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ 进度与通知

    /** 同时实现打包/解包两个回调接口（方法签名一致）。 */
    private final class Sink implements KaisaPacker.Listener, KaisaUnpacker.Listener {
        @Override
        public void onProgress(long doneBytes, long totalBytes, int chunkIndex) {
            JobCenter.progress(doneBytes, totalBytes, chunkIndex);
            onProgressTick(doneBytes, totalBytes);
        }
    }

    private void onProgressTick(long done, long total) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastNotifAt < 800L && done < total) {
            return;
        }
        lastNotifAt = now;
        int pct = total <= 0L ? 0 : (int) Math.min(100L, done * 100L / total);
        long elapsed = Math.max(1L, now - startElapsedMs);
        String text = pct + "% · " + Fmt.bytes(done) + " / " + Fmt.bytes(total)
                + " · " + Fmt.speed(done, elapsed);
        notificationManager.notify(NOTIF_ID, buildNotification("凯撒加密 · 流式处理中", text, pct, false));
    }

    private void startInForeground(String text, long total) {
        Notification n = buildNotification("凯撒加密 · 任务准备中", text,
                total > 0L ? 0 : -1, true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void finishNotification(String title, String text) {
        // 只 detach 会把前台服务期间由系统打上的 ongoing 标记一起留下，形成无法划掉的常驻通知。
        // 这里改为彻底移除：前台态结束、通知删除，结果本身由界面结果卡片呈现。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        if (notificationManager != null) {
            notificationManager.cancel(NOTIF_ID);
        }
    }

    /** 清理可能残留的任务通知（升级、异常退出或旧版本遗留时调用）。 */
    public static void cancelStale(android.content.Context ctx) {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(NOTIF_ID);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    nm.deleteNotificationChannel(CHANNEL_ID);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private Notification buildNotification(String title, String text, int pct, boolean indeterminate) {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.setSmallIcon(R.drawable.ic_stat_kaisa)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(indeterminate)
                .setOnlyAlertOnce(true)
                .setShowWhen(false);
        if (pct >= 0) {
            b.setProgress(100, pct, false);
        } else if (indeterminate) {
            b.setProgress(0, 0, true);
        }
        return b.build();
    }

    // ------------------------------------------------------------------ WakeLock

    private void acquireWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kaisa:job");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire(4L * 60L * 60L * 1000L);
        } catch (Throwable ignored) {
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Throwable ignored) {
        }
        wakeLock = null;
    }

    @Override
    public void onDestroy() {
        releaseWakeLock();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        if (notificationManager != null) {
            notificationManager.cancel(NOTIF_ID);
        }
        super.onDestroy();
    }
}
