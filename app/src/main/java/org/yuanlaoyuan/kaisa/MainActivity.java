package org.yuanlaoyuan.kaisa;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.yuanlaoyuan.kaisa.core.KaisaException;
import org.yuanlaoyuan.kaisa.core.KaisaFormat;
import org.yuanlaoyuan.kaisa.core.KaisaUnpacker;

import java.io.InputStream;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * 主界面。全程使用系统 SAF 文件选择器，不申请存储权限，也不使用任何浏览器/WebView 实现。
 */
public class MainActivity extends Activity {

    private static final int REQ_PICK_PLAIN = 2001;
    private static final int REQ_CREATE_KAISA = 2002;
    private static final int REQ_PICK_KAISA = 2003;
    private static final int REQ_CREATE_PLAIN = 2004;
    private static final int REQ_NOTIFICATION = 2005;

    private static final int C_BG = 0xFF080B10;
    private static final int C_CARD = 0xFF121821;
    private static final int C_CARD_ALT = 0xFF1A2330;
    private static final int C_STROKE = 0xFF243040;
    private static final int C_GOLD = 0xFFD9B571;
    private static final int C_GOLD_DEEP = 0xFF8E6C36;
    private static final int C_TEXT = 0xFFE9EEF6;
    private static final int C_MUTED = 0xFF8E9BAE;
    private static final int C_OK = 0xFF63C08A;
    private static final int C_WARN = 0xFFE08A62;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final SecureRandom random = new SecureRandom();

    private TextView tvHeadline;
    private TextView tvPercent;
    private TextView tvSpeed;
    private TextView tvResultTitle;
    private TextView tvResultBody;
    private TextView btnCancel;
    private ProgressBar progressBar;
    private View progressCard;
    private View resultCard;
    private Button btnEncrypt;
    private Button btnDecrypt;

    private Uri pendingPlainUri;
    private long pendingPlainSize;
    private String pendingPlainName;
    private Uri pendingKaisaUri;
    private KaisaUnpacker.Info pendingKaisaInfo;

    private boolean polling;

    private final Runnable poller = new Runnable() {
        @Override
        public void run() {
            polling = true;
            renderProgress();
            if (JobCenter.getState() == JobCenter.STATE_RUNNING) {
                ui.postDelayed(this, 500L);
            } else {
                polling = false;
                renderResult();
                setButtonsEnabled(true);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        if (JobCenter.isRunning()) {
            showProgressCard();
            setButtonsEnabled(false);
            ui.post(poller);
        } else {
            // 清掉上次任务或旧版本可能残留的常驻通知，避免状态栏出现无法清除的任务图标
            KaisaService.cancelStale(this);
            if (JobCenter.getState() != JobCenter.STATE_IDLE) {
                renderResult();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (JobCenter.isRunning() && !polling) {
            showProgressCard();
            setButtonsEnabled(false);
            ui.post(poller);
        }
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(poller);
        super.onDestroy();
    }

    // ================================================================ 界面搭建

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(C_BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(26));
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);

        root.addView(buildHeader());
        root.addView(buildEncryptCard());
        root.addView(buildDecryptCard());

        progressCard = buildProgressCard();
        root.addView(progressCard);
        resultCard = buildResultCard();
        root.addView(resultCard);
    }

    private View buildHeader() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(18));

        ImageView icon = new ImageView(this);
        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        try {
            icon.setImageBitmap(BitmapFactory.decodeResource(getResources(), R.mipmap.ic_brand));
        } catch (Throwable ignored) {
        }
        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setColor(C_CARD_ALT);
        iconBg.setCornerRadius(dp(12));
        iconBg.setStroke(dp(1), C_GOLD_DEEP);
        icon.setBackground(iconBg);
        icon.setClipToOutline(true);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(54), dp(54));
        iconLp.rightMargin = dp(12);
        row.addView(icon, iconLp);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView title = text("凯撒加密", 23, C_GOLD, true, true);
        title.setLetterSpacing(0.08f);
        texts.addView(title);
        TextView sub = text("发行方：元老院", 11.5f, C_MUTED, false, false);
        sub.setPadding(0, dp(3), 0, 0);
        texts.addView(sub);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private View buildEncryptCard() {
        LinearLayout card = card();
        card.addView(sectionTitle("①  加密", "任意文件 → .kaisa 归档"));

        btnEncrypt = (Button) primaryAction("选择文件并加密");
        btnEncrypt.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ensureNotificationPermission();
                pickPlainFile();
            }
        });
        card.addView(btnEncrypt);
        return card;
    }

    private View buildDecryptCard() {
        LinearLayout card = card();
        card.addView(sectionTitle("②  解密", ".kaisa 归档 → 原始文件"));

        btnDecrypt = (Button) secondaryAction("选择 .kaisa 并解密");
        btnDecrypt.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ensureNotificationPermission();
                pickKaisaFile();
            }
        });
        card.addView(btnDecrypt);
        return card;
    }

    private View buildProgressCard() {
        LinearLayout card = card();
        card.setVisibility(View.GONE);

        tvHeadline = text("——", 11.5f, C_TEXT, false, false);
        tvHeadline.setSingleLine(true);
        tvHeadline.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        card.addView(tvHeadline);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(1000);
        progressBar.setProgress(0);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            progressBar.setProgressTintList(ColorStateList.valueOf(C_GOLD));
            progressBar.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF1B2430));
        }
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
        barLp.topMargin = dp(10);
        card.addView(progressBar, barLp);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        infoLp.topMargin = dp(8);
        info.setLayoutParams(infoLp);

        tvPercent = text("0%", 13f, C_GOLD, true, false);
        info.addView(tvPercent, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        tvSpeed = text("", 10.5f, C_MUTED, false, false);
        tvSpeed.setGravity(Gravity.RIGHT);
        info.addView(tvSpeed, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(info);

        btnCancel = text("终止任务", 12f, 0xFFD98A6E, false, false);
        btnCancel.setGravity(Gravity.CENTER);
        btnCancel.setPadding(dp(10), dp(8), dp(10), dp(8));
        btnCancel.setBackground(rounded(0xFF1F1A16, 8, 0xFF5C3A2A, 1));
        btnCancel.setClickable(true);
        btnCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                JobCenter.requestCancel();
                btnCancel.setText("正在终止…");
                btnCancel.setEnabled(false);
            }
        });
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cancelLp.topMargin = dp(10);
        btnCancel.setLayoutParams(cancelLp);
        card.addView(btnCancel);
        return card;
    }

    private View buildResultCard() {
        LinearLayout card = card();
        card.setVisibility(View.GONE);
        tvResultTitle = text("结果", 13f, C_OK, true, false);
        card.addView(tvResultTitle);
        tvResultBody = text("", 10.5f, 0xFFC9D4E2, false, false);
        tvResultBody.setTypeface(Typeface.MONOSPACE);
        tvResultBody.setLineSpacing(dp(4), 1f);
        tvResultBody.setTextIsSelectable(true);
        tvResultBody.setPadding(0, dp(8), 0, 0);
        card.addView(tvResultBody);
        return card;
    }

    // ================================================================ 交互

    private void pickPlainFile() {
        if (JobCenter.isRunning()) {
            toast("当前已有任务在运行，请先等待完成或终止");
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQ_PICK_PLAIN);
        } catch (Throwable t) {
            alert("无法打开文件选择器", String.valueOf(t.getMessage()));
        }
    }

    private void pickKaisaFile() {
        if (JobCenter.isRunning()) {
            toast("当前已有任务在运行，请先等待完成或终止");
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQ_PICK_KAISA);
        } catch (Throwable t) {
            alert("无法打开文件选择器", String.valueOf(t.getMessage()));
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        switch (requestCode) {
            case REQ_PICK_PLAIN:
                handlePlainPicked(uri);
                break;
            case REQ_CREATE_KAISA:
                handleKaisaTargetPicked(uri);
                break;
            case REQ_PICK_KAISA:
                handleKaisaPicked(uri);
                break;
            case REQ_CREATE_PLAIN:
                handlePlainTargetPicked(uri);
                break;
            default:
                break;
        }
    }

    private void takePersistable(Uri uri) {
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Throwable ignored) {
        }
    }

    private void handlePlainPicked(final Uri uri) {
        takePersistable(uri);
        new Thread(new Runnable() {
            @Override
            public void run() {
                String name = null;
                long size = -1L;
                ContentResolver cr = getContentResolver();
                Cursor c = null;
                try {
                    c = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                            null, null, null);
                    if (c != null && c.moveToFirst()) {
                        int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                        int si = c.getColumnIndex(OpenableColumns.SIZE);
                        if (ni >= 0) {
                            name = c.getString(ni);
                        }
                        if (si >= 0 && !c.isNull(si)) {
                            size = c.getLong(si);
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (c != null) {
                        c.close();
                    }
                }
                final String fName = name;
                final long fSize = size;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (fSize < 0L) {
                            alert("无法获取文件大小", "所选文件提供方没有返回 SIZE 信息，无法预写归档头。\n"
                                    + "请先把文件复制到本机存储（如「下载」目录）再选择一次。");
                            return;
                        }
                        pendingPlainUri = uri;
                        pendingPlainSize = fSize;
                        pendingPlainName = fName == null ? "unnamed.bin" : fName;
                        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        create.addCategory(Intent.CATEGORY_OPENABLE);
                        create.setType("application/octet-stream");
                        create.putExtra(Intent.EXTRA_TITLE, buildDesensitizedName());
                        startActivityForResult(create, REQ_CREATE_KAISA);
                    }
                });
            }
        }, "kaisa-query").start();
    }

    private void handleKaisaTargetPicked(Uri outUri) {
        startJob(KaisaService.MODE_ENCRYPT, pendingPlainUri, outUri, pendingPlainSize, pendingPlainName);
    }

    private void handleKaisaPicked(final Uri uri) {
        takePersistable(uri);
        toast("正在解析归档头…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                KaisaUnpacker.Info info;
                String error;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) {
                        throw new KaisaException(KaisaException.ERR_IO, "无法读取所选文件");
                    }
                    info = KaisaUnpacker.probe(in);
                    error = null;
                } catch (Throwable t) {
                    info = null;
                    error = t.getMessage() == null ? t.toString() : t.getMessage();
                }
                final KaisaUnpacker.Info fInfo = info;
                final String fError = error;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (fInfo == null) {
                            alert("归档解析失败", fError);
                            return;
                        }
                        pendingKaisaUri = uri;
                        pendingKaisaInfo = fInfo;
                        showProbeDialog(fInfo);
                    }
                });
            }
        }, "kaisa-probe").start();
    }

    private void showProbeDialog(final KaisaUnpacker.Info info) {
        StringBuilder sb = new StringBuilder();
        sb.append("原始文件名：").append(info.originalName).append("\n");
        sb.append("明文大小：").append(Fmt.bytes(info.plainSize))
                .append("（").append(Fmt.count(info.plainSize)).append(" 字节）\n");
        sb.append("分片：").append(info.chunkCount).append(" × ").append(Fmt.bytes(info.chunkSize)).append("\n");
        sb.append("格式开销：").append(Fmt.count(info.overheadBytes)).append(" 字节");

        new AlertDialog.Builder(this)
                .setTitle("归档已识别")
                .setMessage(sb.toString())
                .setNegativeButton("取消", null)
                .setPositiveButton("选择保存位置", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        create.addCategory(Intent.CATEGORY_OPENABLE);
                        create.setType("application/octet-stream");
                        create.putExtra(Intent.EXTRA_TITLE, info.originalName);
                        startActivityForResult(create, REQ_CREATE_PLAIN);
                    }
                })
                .show();
    }

    private void handlePlainTargetPicked(Uri outUri) {
        long plainSize = pendingKaisaInfo == null ? -1L : pendingKaisaInfo.plainSize;
        startJob(KaisaService.MODE_DECRYPT, pendingKaisaUri, outUri, plainSize,
                pendingKaisaInfo == null ? "kaisa" : pendingKaisaInfo.originalName);
    }

    private void startJob(String mode, Uri in, Uri out, long size, String name) {
        if (in == null || out == null) {
            alert("启动失败", "输入或输出位置为空");
            return;
        }
        Intent service = new Intent(this, KaisaService.class);
        service.setAction(KaisaService.ACTION_START);
        service.putExtra(KaisaService.EXTRA_MODE, mode);
        service.putExtra(KaisaService.EXTRA_IN, in.toString());
        service.putExtra(KaisaService.EXTRA_OUT, out.toString());
        service.putExtra(KaisaService.EXTRA_SIZE, size);
        service.putExtra(KaisaService.EXTRA_NAME, name);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(service);
            } else {
                startService(service);
            }
        } catch (Throwable t) {
            alert("无法启动后台任务", String.valueOf(t.getMessage()));
            return;
        }
        showProgressCard();
        renderProgress();
        setButtonsEnabled(false);
        ui.removeCallbacks(poller);
        ui.postDelayed(poller, 200L);
    }

    private void showProgressCard() {
        progressCard.setVisibility(View.VISIBLE);
        resultCard.setVisibility(View.GONE);
    }

    private void setButtonsEnabled(boolean enabled) {
        btnEncrypt.setEnabled(enabled);
        btnDecrypt.setEnabled(enabled);
        btnEncrypt.setAlpha(enabled ? 1f : 0.5f);
        btnDecrypt.setAlpha(enabled ? 1f : 0.5f);
    }

    private void renderProgress() {
        long done = JobCenter.getDoneBytes();
        long total = JobCenter.getTotalBytes();
        int pct = total > 0L ? (int) Math.min(100L, done * 100L / total) : 0;
        progressBar.setProgress(pct * 10);
        tvPercent.setText(String.format(Locale.US, "%d%%", pct));
        long started = JobCenter.getStartedAt();
        long elapsed = Math.max(1L, System.currentTimeMillis() - started);
        String text;
        if (total > 0L) {
            text = Fmt.bytes(done) + " / " + Fmt.bytes(total) + " · " + Fmt.speed(done, elapsed);
        } else {
            text = Fmt.bytes(done) + " · " + Fmt.speed(done, elapsed);
        }
        tvSpeed.setText(text);
        tvHeadline.setText(JobCenter.getHeadline());
        if (JobCenter.getState() == JobCenter.STATE_RUNNING) {
            btnCancel.setVisibility(View.VISIBLE);
            btnCancel.setEnabled(true);
            btnCancel.setText("终止任务");
        } else {
            btnCancel.setVisibility(View.GONE);
        }
    }

    private void renderResult() {
        int state = JobCenter.getState();
        if (state == JobCenter.STATE_IDLE) {
            return;
        }
        resultCard.setVisibility(View.VISIBLE);
        progressCard.setVisibility(state == JobCenter.STATE_RUNNING ? View.VISIBLE : View.GONE);
        if (state == JobCenter.STATE_DONE) {
            tvResultTitle.setTextColor(C_OK);
            tvResultTitle.setText("✓ " + JobCenter.getResultTitle());
            tvResultBody.setText(JobCenter.getResultBody());
        } else if (state == JobCenter.STATE_FAILED) {
            tvResultTitle.setTextColor(C_WARN);
            tvResultTitle.setText("✕ 任务失败");
            tvResultBody.setText(JobCenter.getErrorMessage());
        } else if (state == JobCenter.STATE_CANCELLED) {
            tvResultTitle.setTextColor(C_WARN);
            tvResultTitle.setText("任务已取消");
            tvResultBody.setText(JobCenter.getResultBody());
        }
    }

    // ================================================================ 权限

    private void ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) {
            return;
        }
        String perm = "android.permission.POST_NOTIFICATIONS";
        if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{perm}, REQ_NOTIFICATION);
        }
    }

    // ================================================================ 小工具

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(13), dp(14), dp(14));
        card.setBackground(rounded(C_CARD, 12, C_STROKE, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(11);
        card.setLayoutParams(lp);
        return card;
    }

    private View sectionTitle(String title, String hint) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = text(title, 14.5f, C_GOLD, true, true);
        row.addView(t);
        TextView h = text(hint, 10.5f, C_MUTED, false, false);
        h.setPadding(dp(8), 0, 0, 0);
        row.addView(h);
        return row;
    }

    private Button primaryAction(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTextColor(0xFF22190B);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable shape = rounded(C_GOLD, 10, 0, 0);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x66FFFFFF), shape, null));
        b.setStateListAnimator(null);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return b;
    }

    private Button secondaryAction(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTextColor(C_GOLD);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable shape = rounded(0x00000000, 10, C_GOLD_DEEP, 1);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33D9B571), shape, null));
        b.setStateListAnimator(null);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return b;
    }

    private TextView text(String content, float sizeSp, int color, boolean bold, boolean serif) {
        TextView tv = new TextView(this);
        tv.setText(content);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        tv.setTextColor(color);
        if (serif) {
            tv.setTypeface(Typeface.create("serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        } else if (bold) {
            tv.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return tv;
    }

    private GradientDrawable rounded(int fill, int radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) {
            g.setStroke(dp(strokeDp), strokeColor);
        }
        return g;
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private String buildDesensitizedName() {
        byte[] r = new byte[6];
        random.nextBytes(r);
        StringBuilder sb = new StringBuilder("KSA-");
        for (byte b : r) {
            sb.append(String.format(Locale.US, "%02X", b));
        }
        sb.append(".kaisa");
        return sb.toString();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void alert(String title, String message) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message == null ? "" : message)
                .setPositiveButton("知道了", null)
                .show();
    }

    @Override
    public void onBackPressed() {
        if (JobCenter.isRunning()) {
            new AlertDialog.Builder(this)
                    .setTitle("任务正在运行")
                    .setMessage("离开界面不会中断任务（前台服务会继续处理）。返回将停留在此页。")
                    .setPositiveButton("留在界面", null)
                    .setNegativeButton("仍然返回", new android.content.DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(android.content.DialogInterface dialog, int which) {
                            moveTaskToBack(true);
                        }
                    })
                    .show();
            return;
        }
        super.onBackPressed();
    }
}
