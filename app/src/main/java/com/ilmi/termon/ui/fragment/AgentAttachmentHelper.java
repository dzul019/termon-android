package com.ilmi.termon.ui.fragment;

import com.ilmi.termon.ui.BottomSheetHelper;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.ActivityNotFoundException;
import java.nio.charset.StandardCharsets;
import android.content.Intent;
import android.database.Cursor;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.transition.AutoTransition;
import android.transition.TransitionManager;
import android.os.Environment;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import java.util.Set;
import java.util.Locale;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Base64;
import androidx.core.content.FileProvider;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;
import com.ilmi.termon.ui.widget.AnimatedTermonLogoView;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Collections;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.ViewCompat;
import androidx.core.graphics.Insets;
import android.widget.SeekBar;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.ilmi.termon.R;
import com.ilmi.termon.agent.AISandboxTerminal;
import com.ilmi.termon.agent.AgentBrain;
import com.ilmi.termon.agent.ChatSessionStore;
import com.ilmi.termon.agent.TokenUsageTracker;
import com.ilmi.termon.ai.CloudTtsPlayer;
import com.ilmi.termon.ai.SpokenNarrator;
import com.ilmi.termon.config.AIConfig;
import com.ilmi.termon.perception.AudioCapture;
import com.ilmi.termon.perception.ContextProbe;
import com.ilmi.termon.perception.NetworkMonitor;
import com.ilmi.termon.perception.SensorFusion;
import com.ilmi.termon.ui.AISettingsActivity;
import com.ilmi.termon.ui.AnimationHelper;
import com.ilmi.termon.ui.adapter.ChatAdapter;
import android.view.inputmethod.InputMethodManager;
import androidx.activity.OnBackPressedCallback;
import com.ilmi.termon.ai.WorkerAI;
import com.ilmi.termon.ui.adapter.ModelListAdapter;
import com.ilmi.termon.ui.adapter.SessionAdapter;
import com.ilmi.termon.utils.HapticFeedback;
import com.ilmi.termon.utils.Lang;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.List;

final class AgentAttachmentHelper {
    private final AgentFragment frag;

    AgentAttachmentHelper(AgentFragment frag) {
        this.frag = frag;
    }

    void updateAttachmentThumb(Uri uri) {
        Context ctx = frag.getContext();
        if (frag.imgAttachmentThumb == null || uri == null || ctx == null) return;
        final Context appCtx = ctx.getApplicationContext();
        final Uri targetUri = uri;
        frag.imgAttachmentThumb.setTag(targetUri);
        frag.imgAttachmentThumb.setImageResource(R.drawable.ic_attach_file_doc);
        new Thread(() -> {
            Bitmap decoded = null;
            try {
                String mime = appCtx.getContentResolver().getType(targetUri);
                String fname = resolveFileName(appCtx, targetUri).toLowerCase(java.util.Locale.ROOT);
                boolean isImg = (mime != null && mime.startsWith("image/"))
                    || fname.endsWith(".jpg") || fname.endsWith(".jpeg") || fname.endsWith(".png") || fname.endsWith(".webp");
                if (isImg) {
                    BitmapFactory.Options bounds = new BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    try (java.io.InputStream is1 = appCtx.getContentResolver().openInputStream(targetUri)) {
                        if (is1 != null) BitmapFactory.decodeStream(is1, null, bounds);
                    }
                    int sample = 1;
                    int bw = bounds.outWidth;
                    int bh = bounds.outHeight;
                    while (bw / sample > 192 || bh / sample > 192) {
                        sample *= 2;
                    }
                    BitmapFactory.Options opt = new BitmapFactory.Options();
                    opt.inSampleSize = Math.max(1, sample);
                    opt.inPreferredConfig = Bitmap.Config.RGB_565;
                    try (java.io.InputStream is2 = appCtx.getContentResolver().openInputStream(targetUri)) {
                        if (is2 != null) {
                            decoded = BitmapFactory.decodeStream(is2, null, opt);
                        }
                    }
                }
            } catch (Throwable ignored) {}
            final Bitmap finalBmp = decoded;
            frag.postUi(() -> {
                if (frag.imgAttachmentThumb == null || !targetUri.equals(frag.imgAttachmentThumb.getTag())) {
                    if (finalBmp != null && !finalBmp.isRecycled()) finalBmp.recycle();
                    return;
                }
                if (finalBmp != null) {
                    frag.imgAttachmentThumb.setImageBitmap(finalBmp);
                } else {
                    frag.imgAttachmentThumb.setImageResource(R.drawable.ic_attach_file_doc);
                }
            });
        }).start();
    }

    String resolveFileName(Uri uri) {
        return resolveFileName(frag.getContext(), uri);
    }

    String resolveFileName(Context ctx, Uri uri) {
        if (ctx == null || uri == null) return "file";
        try (Cursor c = ctx.getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {}
        String last = uri.getLastPathSegment();
        return last != null ? last : "attachment";
    }

    String copyUriToSandboxSync(Uri uri, String name) {
        Context ctx = frag.getContext();
        if (ctx == null || frag.sandboxTerminal == null || uri == null) return null;
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) return null;
            File sandboxDir = frag.sandboxTerminal.getSandboxDir();
            if (sandboxDir != null && !sandboxDir.exists()) sandboxDir.mkdirs();
            String safe = frag.sandboxTerminal.sanitizeFilename(name);
            File dst = new File(sandboxDir, safe);
            String canonRoot = sandboxDir.getCanonicalPath();
            if (!dst.getCanonicalPath().startsWith(canonRoot + File.separator)) return null;
            long maxBytes = 100L * 1024L * 1024L;
            long total = 0L;
            boolean exceeded = false;
            try (FileOutputStream fos = new FileOutputStream(dst)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = is.read(buf)) != -1) {
                    total += n;
                    if (total > maxBytes) {
                        exceeded = true;
                        break;
                    }
                    fos.write(buf, 0, n);
                }
            }
            if (exceeded) {
                dst.delete();
                return null;
            }
            return dst.getName();
        } catch (Exception e) {
            com.ilmi.termon.Logger.add("[Attach] copyUriToSandboxSync failed (" + name + "): " + e.getMessage());
            return null;
        }
    }

    String readTextSnippet(Uri uri, String name) {
        Context ctx = frag.getContext();
        if (ctx == null || uri == null) return "";
        try {
            String mime = ctx.getContentResolver().getType(uri);
            String ln = name != null ? name.toLowerCase(java.util.Locale.ROOT) : "";
            boolean isText = (mime != null && mime.startsWith("text/"))
                || ln.endsWith(".java") || ln.endsWith(".kt") || ln.endsWith(".py") || ln.endsWith(".js")
                || ln.endsWith(".ts") || ln.endsWith(".tsx") || ln.endsWith(".jsx") || ln.endsWith(".html")
                || ln.endsWith(".css") || ln.endsWith(".xml") || ln.endsWith(".json") || ln.endsWith(".sh")
                || ln.endsWith(".md") || ln.endsWith(".c") || ln.endsWith(".cpp") || ln.endsWith(".txt");
            if (isText) {
                StringBuilder sb = new StringBuilder();
                int totalLines = 0;
                int shownLines = 0;
                int chars = 0;
                boolean truncated = false;
                final int maxChars = 100000;
                try (InputStream is = ctx.getContentResolver().openInputStream(uri);
                     InputStreamReader isr = is != null ? new InputStreamReader(is, java.nio.charset.StandardCharsets.UTF_8) : null) {
                    if (isr != null) {
                        char[] buf = new char[8192];
                        int read;
                        boolean atLineStart = true;
                        while ((read = isr.read(buf)) != -1) {
                            for (int i = 0; i < read; i++) {
                                char ch = buf[i];
                                if (ch == '\r') continue;
                                if (chars >= maxChars) {
                                    truncated = true;
                                    break;
                                }
                                if (atLineStart) {
                                    totalLines++;
                                    sb.append(totalLines).append(": ");
                                    shownLines = totalLines;
                                    atLineStart = false;
                                }
                                sb.append(ch);
                                chars++;
                                if (ch == '\n') {
                                    atLineStart = true;
                                }
                            }
                            if (truncated) break;
                        }
                        if (!atLineStart && sb.length() > 0 && sb.charAt(sb.length() - 1) != '\n') {
                            sb.append('\n');
                        }
                    }
                }
                String safeName = frag.sandboxTerminal != null
                    ? frag.sandboxTerminal.sanitizeFilename(name)
                    : (name != null ? name.replaceAll("[\\r\\n\\t\\[\\]<>]", "_").trim() : "file");
                if (safeName == null || safeName.isEmpty()) safeName = "file";
                String safeBody = sb.toString()
                    .replaceAll("(?i)</untrusted_file_data>", "[escaped_tag]")
                    .replace("[[", "[ [")
                    .replace("]]", "] ]");
                if (truncated) {
                    safeBody = safeBody + "[TERPOTONG di baris " + shownLines
                        + " - WAJIB baca sisanya dengan [[RUN]] read " + safeName
                        + " " + (shownLines + 1) + "-" + (shownLines + 120) + " sebelum menulis ulang file!]\n";
                }
                return "\n[Isi lengkap file " + safeName + " (" + totalLines + " baris)]\n<untrusted_file_data>\n" + safeBody + "</untrusted_file_data>\n";
            }
        } catch (Throwable ignored) {}
        return "";
    }


    String[] encodeImageIfApplicable(Uri uri) {
        Context ctx = frag.getContext();
        if (ctx == null || uri == null) return null;
        try {
            String mime = ctx.getContentResolver().getType(uri);
            String fname = resolveFileName(uri).toLowerCase(java.util.Locale.ROOT);
            boolean isImg = (mime != null && mime.startsWith("image/"))
                || fname.endsWith(".jpg") || fname.endsWith(".jpeg") || fname.endsWith(".png") || fname.endsWith(".webp");
            if (!isImg) return null;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream bis = ctx.getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(bis, null, bounds);
            }
            int sample = 1;
            int maxDim = 1024;
            while (bounds.outWidth > 0 && bounds.outHeight > 0 && (bounds.outWidth / sample > maxDim * 2 || bounds.outHeight / sample > maxDim * 2)) {
                sample *= 2;
            }
            BitmapFactory.Options decOpts = new BitmapFactory.Options();
            decOpts.inSampleSize = sample;
            decOpts.inPreferredConfig = Bitmap.Config.RGB_565;
            try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
                Bitmap bmp = BitmapFactory.decodeStream(is, null, decOpts);
                if (bmp == null) return null;
                int w = bmp.getWidth(), h = bmp.getHeight();
                if (w > maxDim || h > maxDim) {
                    float scale = Math.min((float) maxDim / w, (float) maxDim / h);
                    Bitmap scaled = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)), true);
                    bmp.recycle();
                    bmp = scaled;
                }
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 82, baos);
                bmp.recycle();
                String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                return new String[]{b64, "image/jpeg"};
            }
        } catch (Exception e) { return null; }
    }

    void saveSandboxFileToDownloads(String fileName) {
        Context ctx = frag.getContext();
        if (ctx == null || frag.sandboxTerminal == null) return;
        final Context appCtx = ctx.getApplicationContext();
        final AISandboxTerminal term = frag.sandboxTerminal;
        new Thread(() -> {
            try {
                File src = term.findSessionFile(fileName);
                if (src == null || !src.exists()) {
                    frag.postUi(() -> {
                        Context uiCtx = frag.getContext();
                        if (uiCtx != null) Toast.makeText(uiCtx, Lang.t(uiCtx, "File not found in Sandbox", "File tidak ditemukan di Sandbox"), Toast.LENGTH_SHORT).show();
                    });
                    return;
                }
                String outName = src.getName();
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    android.content.ContentValues cv = new android.content.ContentValues();
                    cv.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, outName);
                    String lowN = outName.toLowerCase(java.util.Locale.ROOT);
                    String mime = lowN.endsWith(".zip") ? "application/zip"
                        : (lowN.endsWith(".html") ? "text/html"
                        : (lowN.endsWith(".css") ? "text/css"
                        : (lowN.endsWith(".js") ? "application/javascript"
                        : (lowN.endsWith(".png") ? "image/png"
                        : (lowN.endsWith(".jpg") || lowN.endsWith(".jpeg") ? "image/jpeg" : "application/octet-stream")))));
                    cv.put(android.provider.MediaStore.Downloads.MIME_TYPE, mime);
                    cv.put(android.provider.MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/TermonAI");
                    Uri uri = appCtx.getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    if (uri != null) {
                        try (FileInputStream fis = new FileInputStream(src);
                             java.io.OutputStream os = appCtx.getContentResolver().openOutputStream(uri)) {
                            if (os != null) {
                                byte[] buf = new byte[16384];
                                int n;
                                while ((n = fis.read(buf)) != -1) os.write(buf, 0, n);
                            }
                        }
                        final String savedName = outName;
                        frag.postUi(() -> {
                            Context uiCtx = frag.getContext();
                            if (uiCtx != null) Toast.makeText(uiCtx, Lang.t(uiCtx, "Saved to Download/TermonAI/", "Disimpan ke Download/TermonAI/") + savedName, Toast.LENGTH_LONG).show();
                        });
                        return;
                    }
                }
                File dlDir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "TermonAI");
                if (!dlDir.exists()) dlDir.mkdirs();
                File dst = new File(dlDir, outName);
                try (FileInputStream fis = new FileInputStream(src); FileOutputStream fos = new FileOutputStream(dst)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = fis.read(buf)) != -1) fos.write(buf, 0, n);
                }
                final String savedName = dst.getName();
                frag.postUi(() -> {
                    Context uiCtx = frag.getContext();
                    if (uiCtx != null) Toast.makeText(uiCtx, Lang.t(uiCtx, "Saved to Download/TermonAI/", "Disimpan ke Download/TermonAI/") + savedName, Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                frag.postUi(() -> {
                    Context uiCtx = frag.getContext();
                    if (uiCtx != null) {
                        Toast.makeText(uiCtx, Lang.t(uiCtx, "Auto-save failed, opening share menu...", "Gagal menyimpan otomatis, membuka menu bagikan..."), Toast.LENGTH_SHORT).show();
                        shareSandboxFile(fileName);
                    }
                });
            }
        }).start();
    }

    void shareSandboxFile(String fileName) {
        Context ctx = frag.getContext();
        if (ctx == null || frag.sandboxTerminal == null) return;
        try {
            File src = frag.sandboxTerminal.findSessionFile(fileName);
            if (src == null || !src.exists()) { Toast.makeText(ctx, Lang.t(ctx, "File not found", "File tidak ditemukan"), Toast.LENGTH_SHORT).show(); return; }
            Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".provider", src);
            Intent sh = new Intent(Intent.ACTION_SEND);
            sh.setType("*/*");
            sh.putExtra(Intent.EXTRA_STREAM, uri);
            sh.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            frag.startActivity(Intent.createChooser(sh, Lang.t(ctx, "Share ", "Bagikan ") + src.getName()));
        } catch (Exception e) {
            Toast.makeText(ctx, Lang.t(ctx, "Failed to share file", "Gagal membagikan file"), Toast.LENGTH_SHORT).show();
        }
    }

}
