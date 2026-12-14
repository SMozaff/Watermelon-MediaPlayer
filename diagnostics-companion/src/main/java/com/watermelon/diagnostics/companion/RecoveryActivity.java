package com.watermelon.diagnostics.companion;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.view.WindowInsets;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.zip.*;

public final class RecoveryActivity extends Activity {
    static final String AUTHORITY = "com.watermelon.mediaplayer.diagnostic-reports";
    static final Uri REPORT = Uri.parse("content://" + AUTHORITY + "/report");
    static final Uri SENSITIVE = Uri.parse("content://" + AUTHORITY + "/report-sensitive");
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private TextView status, preview;
    private Button refresh, export, share;
    private CheckBox sensitive;
    private boolean exportSensitive;
    private Uri savedUri;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            exportSensitive = state.getBoolean("exportSensitive");
            savedUri = state.getParcelable("savedUri");
        }
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = (int)(16 * getResources().getDisplayMetrics().density);
        root.setPadding(p,p,p,p);
        if (Build.VERSION.SDK_INT >= 30) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                view.setPadding(bars.left,bars.top,bars.right,bars.bottom);
                return insets;
            });
        } else scroll.setFitsSystemWindows(true);
        scroll.addView(root);
        TextView heading = new TextView(this);
        heading.setText(R.string.app_name); heading.setTextSize(25); root.addView(heading);
        TextView intro = new TextView(this);
        intro.setText(R.string.intro); root.addView(intro);
        status = new TextView(this); root.addView(status);
        refresh = new Button(this); refresh.setText(R.string.refresh); root.addView(refresh);
        sensitive = new CheckBox(this); sensitive.setText(R.string.sensitive); root.addView(sensitive);
        export = new Button(this); export.setText(R.string.export); root.addView(export);
        share = new Button(this); share.setText(R.string.share); share.setEnabled(savedUri != null); root.addView(share);
        preview = new TextView(this); preview.setTextIsSelectable(true); root.addView(preview);
        refresh.setOnClickListener(v -> refreshReport());
        export.setOnClickListener(v -> {
            exportSensitive = sensitive.isChecked();
            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            create.addCategory(Intent.CATEGORY_OPENABLE);
            create.setType("application/zip");
            create.putExtra(Intent.EXTRA_TITLE,"watermelon-diagnostics-" + System.currentTimeMillis() + ".zip");
            try { startActivityForResult(create,1); }
            catch (RuntimeException error) { status.setText(R.string.save_failed); }
        });
        share.setOnClickListener(v -> {
            if (savedUri == null) return;
            Intent send = new Intent(Intent.ACTION_SEND).setType("application/zip");
            send.putExtra(Intent.EXTRA_STREAM,savedUri);
            send.setClipData(ClipData.newRawUri("diagnostic report",savedUri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try { startActivity(Intent.createChooser(send,getString(R.string.share))); }
            catch (RuntimeException error) { status.setText(R.string.save_failed); }
        });
        setContentView(scroll);
        refreshReport();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putBoolean("exportSensitive",exportSensitive);
        out.putParcelable("savedUri",savedUri);
        super.onSaveInstanceState(out);
    }
    private void busy(boolean value) {
        refresh.setEnabled(!value); export.setEnabled(!value);
        share.setEnabled(!value && savedUri != null);
    }
    private void finishRead(int message, String text) {
        runOnUiThread(() -> {
            if (isDestroyed() || isFinishing()) return;
            status.setText(message);
            if (text != null) preview.setText(text);
            busy(false);
        });
    }
    private void refreshReport() {
        busy(true); status.setText(R.string.loading);
        worker.execute(() -> {
            if (getPackageManager().resolveContentProvider(AUTHORITY,0) == null) {
                finishRead(R.string.missing,""); return;
            }
            try (InputStream input = getContentResolver().openInputStream(REPORT)) {
                if (input == null) throw new IOException();
                String summary = "", crash = "";
                try (ZipInputStream zip = new ZipInputStream(input)) {
                    ZipEntry entry;
                    while ((entry = zip.getNextEntry()) != null) {
                        if ("summary.txt".equals(entry.getName())) summary = readLimited(zip,16000);
                        else if (crash.isEmpty() && entry.getName().startsWith("crashes/")) crash = readLimited(zip,32000);
                        zip.closeEntry();
                    }
                }
                finishRead(R.string.ready,summary + "\n\n" + (crash.isEmpty() ? getString(R.string.no_crash) : crash));
            } catch (SecurityException error) { finishRead(R.string.denied,""); }
            catch (Exception error) { finishRead(R.string.failed,""); }
        });
    }
    static String readLimited(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int n, left = max;
        while (left > 0 && (n = in.read(buffer,0,Math.min(left,buffer.length))) > 0) {
            out.write(buffer,0,n); left -= n;
        }
        return new String(out.toByteArray(),StandardCharsets.UTF_8);
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data) {
        super.onActivityResult(requestCode,resultCode,data);
        if (requestCode != 1 || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri destination = data.getData();
        boolean include = exportSensitive;
        busy(true); status.setText(R.string.loading);
        worker.execute(() -> {
            try (InputStream in = getContentResolver().openInputStream(include ? SENSITIVE : REPORT)) {
                if (in == null) throw new IOException();
                try (OutputStream out = getContentResolver().openOutputStream(destination,"w")) {
                    if (out == null) throw new IOException();
                    byte[] buffer = new byte[8192];
                    int n; while ((n = in.read(buffer)) != -1) out.write(buffer,0,n);
                }
                runOnUiThread(() -> { if (!isDestroyed() && !isFinishing()) {
                    savedUri = destination; status.setText(R.string.saved); busy(false);
                }});
            } catch (SecurityException error) { finishRead(R.string.denied,null); }
            catch (Exception error) { finishRead(R.string.save_failed,null); }
        });
    }
    @Override protected void onDestroy() { worker.shutdownNow(); super.onDestroy(); }
}
