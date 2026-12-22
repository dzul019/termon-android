package com.ilmi.termon.ui.adapter;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;
import androidx.recyclerview.widget.RecyclerView;
import com.ilmi.termon.R;
import com.ilmi.termon.utils.Lang;
import com.ilmi.termon.ui.AnimationHelper;
import com.ilmi.termon.ui.widget.MiniTermonLogoView;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ChatMediaBinder {
    private final ChatAdapter adapter;

    ChatMediaBinder(ChatAdapter adapter) {
        this.adapter = adapter;
    }

    String bindUserFileCards(Context ctx, LinearLayout container, String raw, ChatAdapter.Holder holder) {
        if (container == null) return raw != null ? raw : "";
        container.removeAllViews();
        if (raw == null || raw.isEmpty()) {
            container.setVisibility(View.GONE);
            return "";
        }
        ArrayList<String> files = new ArrayList<>();
        StringBuilder rest = new StringBuilder();
        String[] lines = raw.split("\\r?\\n");
        java.util.regex.Pattern fp = java.util.regex.Pattern.compile("^\\[(?:File|Gambar|Image|Lampiran):\\s*([^\\]]+)\\]$", java.util.regex.Pattern.CASE_INSENSITIVE);
        java.util.regex.Pattern vnp = java.util.regex.Pattern.compile("^\\[VN:\\s*([^|\\]]+)(?:\\|\\s*([^\\]]+))?\\]$", java.util.regex.Pattern.CASE_INSENSITIVE);
        ArrayList<String[]> vns = new ArrayList<>();
        for (String ln : lines) {
            String tr = ln.trim();
            java.util.regex.Matcher vm = vnp.matcher(tr);
            java.util.regex.Matcher m = fp.matcher(tr);
            if (vm.matches()) {
                String vfile = vm.group(1).trim();
                String vdur = vm.group(2) != null ? vm.group(2).trim() : "0:00";
                vns.add(new String[]{vfile, vdur});
            } else if (m.matches()) {
                files.add(m.group(1).trim());
            } else {
                if (rest.length() > 0) rest.append("\n");
                rest.append(ln);
            }
        }
        if (files.isEmpty() && vns.isEmpty()) {
            container.setVisibility(View.GONE);
            return raw;
        }
        float d = ctx.getResources().getDisplayMetrics().density;
        container.setVisibility(View.VISIBLE);
        for (int vi = 0; vi < vns.size(); vi++) {
            final String vfile = vns.get(vi)[0];
            final String vdur = vns.get(vi)[1];
            java.io.File vnDir = new java.io.File(ctx.getFilesDir(), "voice_notes");
            java.io.File audioFile = new java.io.File(vnDir, vfile);
            if (!isInsideDir(vnDir, audioFile)) continue;
            final String fpath = audioFile.getAbsolutePath();
            boolean isPlaying = fpath.equals(adapter.playingVnPath) && adapter.vnPlayer != null;

            LinearLayout vcard = new LinearLayout(ctx);
            vcard.setOrientation(LinearLayout.HORIZONTAL);
            vcard.setGravity(android.view.Gravity.CENTER_VERTICAL);
            vcard.setBackgroundResource(R.drawable.chat_bubble_user);
            vcard.setPadding(Math.round(10 * d), Math.round(8 * d), Math.round(14 * d), Math.round(8 * d));
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            vlp.gravity = android.view.Gravity.END;
            if (vi < vns.size() - 1 || !files.isEmpty()) vlp.bottomMargin = Math.round(6 * d);
            vcard.setLayoutParams(vlp);

            ImageButton btnPlay = new ImageButton(ctx);
            btnPlay.setImageResource(isPlaying ? R.drawable.ic_vn_stop : R.drawable.ic_vn_play);
            btnPlay.setColorFilter(ContextCompat.getColor(ctx, R.color.bg));
            btnPlay.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            btnPlay.setPadding(Math.round(7 * d), Math.round(7 * d), Math.round(7 * d), Math.round(7 * d));
            GradientDrawable playBg = new GradientDrawable();
            playBg.setShape(GradientDrawable.OVAL);
            playBg.setColor(ContextCompat.getColor(ctx, R.color.accent));
            btnPlay.setBackground(playBg);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Math.round(32 * d), Math.round(32 * d));
            plp.setMarginEnd(Math.round(10 * d));
            btnPlay.setLayoutParams(plp);
            vcard.addView(btnPlay);

            LinearLayout vcol = new LinearLayout(ctx);
            vcol.setOrientation(LinearLayout.VERTICAL);
            TextView tvVnTitle = new TextView(ctx);
            tvVnTitle.setText(isPlaying ? Lang.t(ctx, "Playing Voice Note...", "Memutar Voice Note...") : Lang.t(ctx, "Voice Note", "Voice Note"));
            tvVnTitle.setTextColor(ContextCompat.getColor(ctx, R.color.text));
            tvVnTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tvVnTitle.setTypeface(null, Typeface.BOLD);
            vcol.addView(tvVnTitle);

            TextView tvVnDur = new TextView(ctx);
            tvVnDur.setText(vdur + " · VN");
            tvVnDur.setTextColor(ContextCompat.getColor(ctx, R.color.text));
            tvVnDur.setAlpha(0.72f);
            tvVnDur.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            vcol.addView(tvVnDur);
            vcard.addView(vcol);

            AnimationHelper.attachPressScale(vcard);
            View.OnClickListener togglePlay = v -> {
                if (!audioFile.exists()) {
                    Toast.makeText(ctx, Lang.t(ctx, "Voice Note file not found", "File Voice Note tidak ditemukan"), Toast.LENGTH_SHORT).show();
                    return;
                }
                if (fpath.equals(adapter.playingVnPath) && adapter.vnPlayer != null) {
                    adapter.stopVoiceNotePlayback();
                    return;
                }
                adapter.stopVoiceNotePlayback();
                android.media.MediaPlayer mp = null;
                try {
                    mp = new android.media.MediaPlayer();
                    mp.setDataSource(fpath);
                    int curPos = holder.getBindingAdapterPosition();
                    adapter.vnPlayer = mp;
                    adapter.playingVnPath = fpath;
                    adapter.playingVnPosition = curPos;
                    if (curPos >= 0 && curPos < adapter.messages.size()) adapter.notifyItemChanged(curPos);
                    mp.setOnPreparedListener(m2 -> {
                        if (adapter.vnPlayer == m2) {
                            try { m2.start(); } catch (Throwable ignored) { adapter.stopVoiceNotePlayback(); }
                        } else {
                            try { m2.release(); } catch (Throwable ignored) {}
                        }
                    });
                    mp.setOnCompletionListener(m2 -> {
                        if (adapter.vnPlayer == m2) {
                            adapter.stopVoiceNotePlayback();
                        } else {
                            try { m2.release(); } catch (Throwable ignored) {}
                        }
                    });
                    mp.setOnErrorListener((m2, what, extra) -> {
                        if (adapter.vnPlayer == m2) {
                            adapter.stopVoiceNotePlayback();
                            Toast.makeText(ctx, Lang.t(ctx, "Failed to play Voice Note", "Gagal memutar Voice Note"), Toast.LENGTH_SHORT).show();
                        } else {
                            try { m2.release(); } catch (Throwable ignored) {}
                        }
                        return true;
                    });
                    mp.prepareAsync();
                } catch (Throwable ex) {
                    if (mp != null && adapter.vnPlayer != mp) {
                        try { mp.release(); } catch (Throwable ignored) {}
                    }
                    adapter.stopVoiceNotePlayback();
                    Toast.makeText(ctx, Lang.t(ctx, "Failed to play Voice Note", "Gagal memutar Voice Note"), Toast.LENGTH_SHORT).show();
                }
            };
            vcard.setOnClickListener(togglePlay);
            btnPlay.setOnClickListener(togglePlay);
            container.addView(vcard);
        }
        final Context appCtx = ctx.getApplicationContext();
        java.util.ArrayList<String> docFiles = new java.util.ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            final String fname = files.get(i);
            String lowFn = fname.toLowerCase(java.util.Locale.ROOT);
            boolean isPhoto = lowFn.endsWith(".jpg") || lowFn.endsWith(".jpeg") || lowFn.endsWith(".png") || lowFn.endsWith(".webp");
            if (isPhoto) {
                final android.widget.ImageView photoIv = new android.widget.ImageView(ctx);
                photoIv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                photoIv.setAdjustViewBounds(true);
                android.graphics.drawable.GradientDrawable pbg = new android.graphics.drawable.GradientDrawable();
                pbg.setCornerRadius(14f * d);
                photoIv.setBackground(pbg);
                photoIv.setClipToOutline(true);
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    Math.round(210 * d), LinearLayout.LayoutParams.WRAP_CONTENT);
                plp.gravity = android.view.Gravity.END;
                if (i < files.size() - 1) plp.bottomMargin = Math.round(6 * d);
                photoIv.setLayoutParams(plp);
                photoIv.setMaxHeight(Math.round(240 * d));
                photoIv.setVisibility(View.GONE);
                final Object bindToken = new Object();
                photoIv.setTag(bindToken);
                container.addView(photoIv);
                final java.lang.ref.WeakReference<android.widget.ImageView> ivRef = new java.lang.ref.WeakReference<>(photoIv);
                ChatAdapter.FAVICON_EXEC.execute(() -> {
                    try {
                        com.ilmi.termon.agent.AISandboxTerminal bgTerm = new com.ilmi.termon.agent.AISandboxTerminal(appCtx);
                        java.io.File imgF = bgTerm.findSessionFile(fname);
                        if (imgF == null || !imgF.exists()) return;
                        final android.graphics.Bitmap bmp = decodeSampledBitmap(imgF.getAbsolutePath(), 540, 540);
                        if (bmp == null || bmp.isRecycled()) return;
                        android.widget.ImageView cur = ivRef.get();
                        if (cur == null) return;
                        cur.post(() -> {
                            android.widget.ImageView target = ivRef.get();
                            if (target != null && target.getTag() == bindToken) {
                                target.setImageBitmap(bmp);
                                target.setVisibility(View.VISIBLE);
                            }
                        });
                    } catch (Throwable ignored) {}
                });
            } else {
                docFiles.add(fname);
            }
        }
        if (!docFiles.isEmpty()) {
            android.widget.HorizontalScrollView hsv = new android.widget.HorizontalScrollView(ctx);
            hsv.setHorizontalScrollBarEnabled(false);
            hsv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            hsv.setClipToPadding(false);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            hlp.gravity = android.view.Gravity.END;
            hsv.setLayoutParams(hlp);

            LinearLayout fileRow = new LinearLayout(ctx);
            fileRow.setOrientation(LinearLayout.HORIZONTAL);
            fileRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
            fileRow.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            int cardW = Math.round(98 * d);
            int cardH = Math.round(96 * d);
            int tileSize = Math.round(26 * d);
            int cardPad = Math.round(10 * d);
            int cardGap = Math.round(8 * d);

            for (int i = 0; i < docFiles.size(); i++) {
                String fname = docFiles.get(i);
                String ext = "FILE";
                int dot = fname.lastIndexOf('.');
                if (dot >= 0 && dot < fname.length() - 1) {
                    ext = fname.substring(dot + 1).toUpperCase(java.util.Locale.US);
                    if (ext.length() > 6) ext = ext.substring(0, 6);
                }

                LinearLayout card = new LinearLayout(ctx);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackgroundResource(R.drawable.user_file_card_bg);
                card.setPadding(cardPad, cardPad, cardPad, cardPad);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(cardW, cardH);
                if (i < docFiles.size() - 1) clp.setMarginEnd(cardGap);
                card.setLayoutParams(clp);

                int tileColor = 0xFF64748B;
                String glyph = ext.length() > 3 ? ext.substring(0, 3) : ext;
                if ("HTML".equals(ext) || "HTM".equals(ext) || "MD".equals(ext)) { tileColor = 0xFFB91C1C; glyph = "</>"; }
                else if ("CSS".equals(ext)) { tileColor = 0xFF0284C7; glyph = "#"; }
                else if ("JS".equals(ext) || "TS".equals(ext) || "JSX".equals(ext) || "TSX".equals(ext)) { tileColor = 0xFFCA8A04; glyph = ext; }
                else if ("ZIP".equals(ext) || "RAR".equals(ext) || "APK".equals(ext)) { tileColor = 0xFF7C3AED; glyph = ext; }
                else if ("JAVA".equals(ext) || "KT".equals(ext) || "C".equals(ext) || "CPP".equals(ext)) { tileColor = 0xFFDC2626; glyph = "</>"; }
                else if ("PY".equals(ext)) { tileColor = 0xFF059669; glyph = "PY"; }
                else if ("JSON".equals(ext) || "XML".equals(ext)) { tileColor = 0xFF0891B2; glyph = "{}"; }
                else if ("TXT".equals(ext)) { tileColor = 0xFF475569; glyph = "TXT"; }
                else if ("PDF".equals(ext)) { tileColor = 0xFFB91C1C; glyph = "PDF"; }

                TextView iconTile = new TextView(ctx);
                iconTile.setText(glyph);
                iconTile.setTextColor(0xFFFFFFFF);
                iconTile.setTextSize(TypedValue.COMPLEX_UNIT_SP, glyph.length() > 2 ? 9.5f : 10.5f);
                iconTile.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
                iconTile.setGravity(android.view.Gravity.CENTER);
                android.graphics.drawable.GradientDrawable tileBg = new android.graphics.drawable.GradientDrawable();
                tileBg.setColor(tileColor);
                tileBg.setCornerRadius(7 * d);
                iconTile.setBackground(tileBg);
                iconTile.setLayoutParams(new LinearLayout.LayoutParams(tileSize, tileSize));
                card.addView(iconTile);

                View spacer = new View(ctx);
                spacer.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
                card.addView(spacer);

                TextView tvName = new TextView(ctx);
                tvName.setText(fname);
                tvName.setTextColor(ContextCompat.getColor(ctx, R.color.text));
                tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                tvName.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
                tvName.setMaxLines(2);
                tvName.setEllipsize(android.text.TextUtils.TruncateAt.END);
                tvName.setLineSpacing(0f, 1.15f);
                card.addView(tvName);

                AnimationHelper.attachPressScale(card);
                card.setOnClickListener(v -> adapter.copyText(ctx, fname, Lang.t(ctx, "Filename copied", "Nama file disalin")));
                fileRow.addView(card);
            }
            hsv.addView(fileRow);
            container.addView(hsv);
        }
        return rest.toString().trim();
    }


    String stripMarkdownImages(String raw) {
        if (raw == null || !raw.contains("![")) return raw != null ? raw : "";
        return raw.replaceAll("!\\[[^\\]]*\\]\\([^)\\s]+\\)", "").replaceAll("\\n{3,}", "\n\n").trim();
    }

    void renderInlineSandboxImages(Context ctx, ChatAdapter.Holder holder, String raw) {
        if (raw == null || !raw.contains("![") || holder.aiCodeContainer == null) return;
        java.util.regex.Pattern p = java.util.regex.Pattern.compile("!\\[([^\\]]*)\\]\\(([^)\\s]+)\\)");
        java.util.regex.Matcher m = p.matcher(raw);
        final List<String[]> candidates = new ArrayList<>();
        while (m.find() && candidates.size() < 3) {
            String caption = m.group(1) != null ? m.group(1).trim() : "";
            String target = m.group(2) != null ? m.group(2).trim() : "";
            if (target.isEmpty() || target.contains("..")) continue;
            candidates.add(new String[]{caption, target});
        }
        if (candidates.isEmpty()) return;
        final Context appCtx = ctx.getApplicationContext();
        final Object bindToken = new Object();
        holder.aiCodeContainer.setTag(bindToken);
        final java.lang.ref.WeakReference<LinearLayout> containerRef = new java.lang.ref.WeakReference<>(holder.aiCodeContainer);
        ChatAdapter.FAVICON_EXEC.execute(() -> {
            com.ilmi.termon.agent.AISandboxTerminal imgTerm = new com.ilmi.termon.agent.AISandboxTerminal(appCtx);
            final List<Object[]> resolved = new ArrayList<>();
            for (String[] pair : candidates) {
                java.io.File imgF = imgTerm.findSessionFile(pair[1]);
                if (imgF == null || !imgF.exists()) continue;
                android.graphics.Bitmap decoded = decodeSampledBitmap(imgF.getAbsolutePath(), 640, 640);
                if (decoded == null || decoded.isRecycled()) continue;
                resolved.add(new Object[]{pair[0], decoded});
            }
            if (resolved.isEmpty()) return;
            LinearLayout container = containerRef.get();
            if (container == null) return;
            container.post(() -> {
                LinearLayout targetContainer = containerRef.get();
                if (targetContainer == null || targetContainer.getTag() != bindToken) return;
                Context uiCtx = targetContainer.getContext();
                float d = uiCtx.getResources().getDisplayMetrics().density;
                targetContainer.setVisibility(View.VISIBLE);
                for (Object[] item : resolved) {
                    String caption = (String) item[0];
                    final android.graphics.Bitmap bmp = (android.graphics.Bitmap) item[1];
                    if (bmp == null || bmp.isRecycled()) continue;
                    LinearLayout card = new LinearLayout(uiCtx);
                    card.setOrientation(LinearLayout.VERTICAL);
                    android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                    bg.setCornerRadius(14 * d);
                    bg.setColor(ContextCompat.getColor(uiCtx, R.color.card2));
                    bg.setStroke(Math.round(1 * d), ContextCompat.getColor(uiCtx, R.color.stroke));
                    card.setBackground(bg);
                    card.setClipToOutline(true);
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    clp.topMargin = Math.round(6 * d);
                    clp.bottomMargin = Math.round(4 * d);
                    card.setLayoutParams(clp);

                    ImageView iv = new ImageView(uiCtx);
                    iv.setAdjustViewBounds(true);
                    iv.setMaxHeight(Math.round(220 * d));
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    iv.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                    iv.setImageBitmap(bmp);
                    card.addView(iv);

                    if (!caption.isEmpty()) {
                        TextView capTv = new TextView(uiCtx);
                        capTv.setText(caption);
                        capTv.setTextColor(ContextCompat.getColor(uiCtx, R.color.text_secondary));
                        capTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                        capTv.setPadding(Math.round(12 * d), Math.round(7 * d), Math.round(12 * d), Math.round(8 * d));
                        card.addView(capTv);
                    }

                    card.setOnClickListener(v -> {
                        if (bmp.isRecycled()) return;
                        Context unwrapped = uiCtx;
                        while (unwrapped instanceof android.content.ContextWrapper && !(unwrapped instanceof android.app.Activity)) {
                            unwrapped = ((android.content.ContextWrapper) unwrapped).getBaseContext();
                        }
                        if (!(unwrapped instanceof android.app.Activity)) return;
                        android.app.Activity act = (android.app.Activity) unwrapped;
                        if (act.isFinishing() || act.isDestroyed()) return;
                        try {
                            android.app.Dialog dlg = new android.app.Dialog(uiCtx, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
                            ImageView fullIv = new ImageView(uiCtx);
                            fullIv.setImageBitmap(bmp);
                            fullIv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                            fullIv.setBackgroundColor(0xEE000000);
                            fullIv.setOnClickListener(fv -> dlg.dismiss());
                            dlg.setContentView(fullIv);
                            dlg.show();
                        } catch (Throwable ignored) {
                        }
                    });
                    targetContainer.addView(card);
                }
            });
        });
    }


    static final android.util.LruCache<String, android.graphics.Bitmap> INLINE_BMP_CACHE =
        new android.util.LruCache<>(6);

    static boolean isInsideDir(java.io.File baseDir, java.io.File candidate) {
        if (baseDir == null || candidate == null) return false;
        try {
            String base = baseDir.getCanonicalPath();
            String target = candidate.getCanonicalPath();
            return target.startsWith(base + java.io.File.separator);
        } catch (Throwable ignored) {
            return false;
        }
    }


    interface BitmapCallback {
        void onLoaded(android.graphics.Bitmap bmp);
    }

    static void loadSampledBitmapAsync(ImageView iv, final String path, final int reqW, final int reqH, final BitmapCallback cb) {
        if (iv == null || path == null) return;
        String key = path + "|" + reqW + "x" + reqH;
        iv.setTag(key);
        android.graphics.Bitmap cached = INLINE_BMP_CACHE.get(key);
        if (cached != null && !cached.isRecycled()) {
            iv.setImageBitmap(cached);
            if (cb != null) cb.onLoaded(cached);
            return;
        }
        final java.lang.ref.WeakReference<ImageView> ref = new java.lang.ref.WeakReference<>(iv);
        ChatAdapter.FAVICON_EXEC.execute(() -> {
            android.graphics.Bitmap decoded = decodeSampledBitmap(path, reqW, reqH);
            if (decoded != null) {
                ImageView cur = ref.get();
                if (cur != null) {
                    cur.post(() -> {
                        ImageView target = ref.get();
                        if (target != null && key.equals(target.getTag())) {
                            target.setImageBitmap(decoded);
                            if (cb != null) cb.onLoaded(decoded);
                        }
                    });
                }
            }
        });
    }

    static android.graphics.Bitmap decodeSampledBitmap(String path, int reqW, int reqH) {
        if (path == null) return null;
        String key = path + "|" + reqW + "x" + reqH;
        android.graphics.Bitmap cached = INLINE_BMP_CACHE.get(key);
        if (cached != null && !cached.isRecycled()) return cached;
        try {
            android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(path, opts);
            int sample = 1;
            int h = opts.outHeight;
            int w = opts.outWidth;
            if (h > reqH || w > reqW) {
                int halfH = h / 2;
                int halfW = w / 2;
                while ((halfH / sample) >= reqH && (halfW / sample) >= reqW) {
                    sample *= 2;
                }
            }
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = Math.max(1, sample);
            opts.inPreferredConfig = android.graphics.Bitmap.Config.RGB_565;
            android.graphics.Bitmap decoded = android.graphics.BitmapFactory.decodeFile(path, opts);
            if (decoded != null) INLINE_BMP_CACHE.put(key, decoded);
            return decoded;
        } catch (OutOfMemoryError oom) {
            System.gc();
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
