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

final class ChatMarkdownRenderer {
    private final ChatAdapter adapter;

    ChatMarkdownRenderer(ChatAdapter adapter) {
        this.adapter = adapter;
    }

    static List<String[]> parseCodeFenceSegments(String raw) {
        List<String[]> segments = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return segments;
        String[] lines = raw.split("\\r?\\n", -1);
        StringBuilder proseBuf = new StringBuilder();
        StringBuilder codeBuf = new StringBuilder();
        boolean inCode = false;
        String curLang = "code";
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (!inCode) {
                if (trimmed.startsWith("```") && !trimmed.substring(3).contains("```")) {
                    if (proseBuf.length() > 0) {
                        segments.add(new String[]{"prose", proseBuf.toString()});
                        proseBuf.setLength(0);
                    }
                    String lang = trimmed.substring(3).trim();
                    curLang = lang.isEmpty() ? "code" : lang;
                    codeBuf.setLength(0);
                    inCode = true;
                } else {
                    if (proseBuf.length() > 0) proseBuf.append('\n');
                    proseBuf.append(line);
                }
            } else {
                if ("```".equals(trimmed)) {
                    String code = codeBuf.toString();
                    if (!code.trim().isEmpty()) {
                        segments.add(new String[]{"code", curLang, code});
                    }
                    codeBuf.setLength(0);
                    inCode = false;
                } else {
                    if (codeBuf.length() > 0) codeBuf.append('\n');
                    codeBuf.append(line);
                }
            }
        }
        if (inCode) {
            String code = codeBuf.toString();
            if (!code.trim().isEmpty()) {
                segments.add(new String[]{"code", curLang, code});
            }
        } else if (proseBuf.length() > 0) {
            segments.add(new String[]{"prose", proseBuf.toString()});
        }
        return segments;
    }

    void bindRichResponse(Context ctx, ChatAdapter.Holder holder, ChatAdapter.ChatMessage msg, String raw) {
        if (raw == null) raw = "";
        holder.aiCodeContainer.setTag(null);
        holder.aiCodeContainer.setTag(R.id.aiCodeContainer, null);
        holder.aiCodeContainer.removeAllViews();
        holder.aiText.setVisibility(View.GONE);

        List<String[]> segments;
        if (msg != null && !msg.streaming && raw.equals(msg.cachedSource) && msg.cachedSegments != null) {
            segments = msg.cachedSegments;
        } else {
            segments = parseCodeFenceSegments(raw);
            if (msg != null && !msg.streaming) {
                msg.cachedSource = raw;
                msg.cachedSegments = segments;
                msg.cachedPlainMarkdown = null;
            }
        }
        boolean hasSpecialBlocks = false;
        for (String[] seg : segments) {
            if ("code".equals(seg[0])) {
                hasSpecialBlocks = true;
                break;
            }
        }
        if (!hasSpecialBlocks && (raw.contains("\n|") || raw.startsWith("|") || raw.contains("\n---"))) {
            hasSpecialBlocks = true;
        }
        if (!hasSpecialBlocks && segments.size() == 1 && "prose".equals(segments.get(0)[0])) {
            String prose = segments.get(0)[1].trim();
            holder.aiCodeContainer.setVisibility(View.GONE);
            holder.aiText.setVisibility(prose.isEmpty() ? View.GONE : View.VISIBLE);
            CharSequence formatted;
            if (msg != null && !msg.streaming && msg.cachedPlainMarkdown != null && raw.equals(msg.cachedSource)) {
                formatted = msg.cachedPlainMarkdown;
            } else {
                formatted = formatMarkdown(ctx, prose);
                if (msg != null && !msg.streaming) {
                    msg.cachedSource = raw;
                    msg.cachedPlainMarkdown = formatted;
                }
            }
            holder.aiText.setText(formatted);
            holder.aiText.setMovementMethod(LinkMovementMethod.getInstance());
            return;
        }

        holder.aiCodeContainer.setVisibility(View.VISIBLE);
        for (String[] seg : segments) {
            if ("code".equals(seg[0])) {
                addCodeCard(ctx, holder.aiCodeContainer, seg[1], seg[2]);
            } else {
                renderProseWithTablesAndRules(ctx, holder.aiCodeContainer, seg[1]);
            }
        }
    }

    void renderProseWithTablesAndRules(Context ctx, LinearLayout container, String prose) {
        if (prose == null || prose.trim().isEmpty()) return;
        String[] lines = prose.split("\\r?\\n", -1);
        StringBuilder buf = new StringBuilder();
        List<String> tableLines = new ArrayList<>();

        for (String ln : lines) {
            String t = ln.trim();
            if (t.startsWith("|") && t.endsWith("|") && t.length() > 2) {
                if (buf.length() > 0) {
                    addProseView(ctx, container, buf.toString().trim());
                    buf.setLength(0);
                }
                tableLines.add(t);
            } else {
                if (!tableLines.isEmpty()) {
                    addMarkdownTable(ctx, container, tableLines);
                    tableLines.clear();
                }
                if (t.equals("---") || t.equals("***") || t.equals("___")) {
                    if (buf.length() > 0) {
                        addProseView(ctx, container, buf.toString().trim());
                        buf.setLength(0);
                    }
                    addHorizontalRule(ctx, container);
                } else {
                    if (buf.length() > 0) buf.append("\n");
                    buf.append(ln);
                }
            }
        }
        if (!tableLines.isEmpty()) {
            addMarkdownTable(ctx, container, tableLines);
        }
        if (buf.length() > 0) {
            addProseView(ctx, container, buf.toString().trim());
        }
    }

    void addProseView(Context ctx, LinearLayout container, String text) {
        if (text == null || text.isEmpty()) return;
        float d = ctx.getResources().getDisplayMetrics().density;
        TextView tv = new TextView(ctx);
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.text));
        tv.setLinkTextColor(ContextCompat.getColor(ctx, R.color.blue));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tv.setLineSpacing(0f, 1.32f);
        tv.setTextIsSelectable(true);
        tv.setText(formatMarkdown(ctx, text));
        tv.setMovementMethod(LinkMovementMethod.getInstance());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Math.round(6 * d);
        tv.setLayoutParams(lp);
        container.addView(tv);
    }

    void addHorizontalRule(Context ctx, LinearLayout container) {
        float d = ctx.getResources().getDisplayMetrics().density;
        View div = new View(ctx);
        div.setBackgroundColor(ContextCompat.getColor(ctx, R.color.stroke));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(1 * d)));
        lp.topMargin = Math.round(8 * d);
        lp.bottomMargin = Math.round(10 * d);
        div.setLayoutParams(lp);
        container.addView(div);
    }

    void addMarkdownTable(Context ctx, LinearLayout container, List<String> lines) {
        List<String[]> rows = new ArrayList<>();
        for (String l : lines) {
            if (rows.size() >= 80) break;
            if (l.replaceAll("[|\\s:-]", "").isEmpty()) continue;
            String inner = l.trim();
            if (inner.startsWith("|")) inner = inner.substring(1);
            if (inner.endsWith("|")) inner = inner.substring(0, inner.length() - 1);
            String[] cols = inner.split("\\|", -1);
            int maxCols = Math.min(cols.length, 12);
            String[] trimmed = new String[maxCols];
            for (int c = 0; c < maxCols; c++) trimmed[c] = cols[c].trim();
            rows.add(trimmed);
        }
        if (rows.isEmpty()) return;
        float d = ctx.getResources().getDisplayMetrics().density;

        HorizontalScrollView hsv = new HorizontalScrollView(ctx);
        hsv.setHorizontalScrollBarEnabled(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ContextCompat.getColor(ctx, R.color.card));
        bg.setCornerRadius(12f * d);
        bg.setStroke(Math.round(1f * d), ContextCompat.getColor(ctx, R.color.stroke));
        hsv.setBackground(bg);
        hsv.setClipToOutline(true);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = Math.round(4 * d);
        hlp.bottomMargin = Math.round(10 * d);
        hsv.setLayoutParams(hlp);

        TableLayout table = new TableLayout(ctx);
        int headerBg = ContextCompat.getColor(ctx, R.color.card2);
        int strokeCol = ContextCompat.getColor(ctx, R.color.stroke);
        int textCol = ContextCompat.getColor(ctx, R.color.text);
        int secCol = ContextCompat.getColor(ctx, R.color.text_secondary);

        for (int r = 0; r < rows.size(); r++) {
            boolean isHeader = (r == 0);
            TableRow tr = new TableRow(ctx);
            if (isHeader) tr.setBackgroundColor(headerBg);
            for (String cell : rows.get(r)) {
                TextView tv = new TextView(ctx);
                tv.setText(formatMarkdown(ctx, cell));
                tv.setTextColor(isHeader ? textCol : secCol);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                tv.setTypeface(null, isHeader ? Typeface.BOLD : Typeface.NORMAL);
                tv.setPadding(Math.round(12 * d), Math.round(8 * d), Math.round(12 * d), Math.round(8 * d));
                tv.setMaxWidth(Math.round(220 * d));
                tr.addView(tv);
            }
            table.addView(tr);
            if (r < rows.size() - 1) {
                View sep = new View(ctx);
                sep.setBackgroundColor(strokeCol);
                sep.setLayoutParams(new TableLayout.LayoutParams(TableLayout.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(1 * d))));
                table.addView(sep);
            }
        }
        hsv.addView(table);
        container.addView(hsv);
    }

    void addCodeCard(Context ctx, LinearLayout container, String lang, String code) {
        float d = ctx.getResources().getDisplayMetrics().density;
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(ContextCompat.getColor(ctx, R.color.card));
        cardBg.setCornerRadius(14f * d);
        cardBg.setStroke(Math.round(1f * d), ContextCompat.getColor(ctx, R.color.stroke));
        card.setBackground(cardBg);
        card.setClipToOutline(true);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        );
        clp.topMargin = Math.round(4 * d);
        clp.bottomMargin = Math.round(10 * d);
        card.setLayoutParams(clp);

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable topBg = new GradientDrawable();
        topBg.setColor(ContextCompat.getColor(ctx, R.color.card2));
        topBg.setCornerRadii(new float[]{14f * d, 14f * d, 14f * d, 14f * d, 0f, 0f, 0f, 0f});
        top.setBackground(topBg);
        top.setPadding(Math.round(14 * d), Math.round(8 * d), Math.round(10 * d), Math.round(8 * d));

        TextView lbl = new TextView(ctx);
        lbl.setText(lang.toUpperCase());
        lbl.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        lbl.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        lbl.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        ImageButton btnCopyCode = new ImageButton(ctx);
        btnCopyCode.setImageResource(R.drawable.ic_ai_copy);
        btnCopyCode.setContentDescription(Lang.t(ctx, "Copy code", "Salin kode"));
        btnCopyCode.setColorFilter(ContextCompat.getColor(ctx, R.color.text_secondary));
        btnCopyCode.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        btnCopyCode.setPadding(Math.round(12 * d), Math.round(12 * d), Math.round(12 * d), Math.round(12 * d));
        android.util.TypedValue copyRip = new android.util.TypedValue();
        ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, copyRip, true);
        btnCopyCode.setBackgroundResource(copyRip.resourceId);
        btnCopyCode.setLayoutParams(new LinearLayout.LayoutParams(Math.round(44 * d), Math.round(44 * d)));
        AnimationHelper.attachPressScale(btnCopyCode);
        btnCopyCode.setOnClickListener(v -> {
            copyText(ctx, code, Lang.t(ctx, "Code copied", "Kode disalin"));
            btnCopyCode.setImageResource(R.drawable.ic_check_small);
            btnCopyCode.setColorFilter(ContextCompat.getColor(ctx, R.color.accent));
            btnCopyCode.postDelayed(() -> {
                btnCopyCode.setImageResource(R.drawable.ic_ai_copy);
                btnCopyCode.setColorFilter(ContextCompat.getColor(ctx, R.color.text_secondary));
            }, 1400L);
        });

        top.addView(lbl);
        if (lang.equalsIgnoreCase("html") || lang.equalsIgnoreCase("htm") || code.toLowerCase().contains("<html") || code.toLowerCase().contains("<!doctype html")) {
            TextView btnPreview = new TextView(ctx);
            btnPreview.setText("Preview");
            btnPreview.setTextColor(ContextCompat.getColor(ctx, R.color.bg));
            btnPreview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            btnPreview.setTypeface(null, Typeface.BOLD);
            btnPreview.setGravity(Gravity.CENTER);
            btnPreview.setMinHeight(Math.round(44 * d));
            btnPreview.setPadding(Math.round(14 * d), Math.round(6 * d), Math.round(14 * d), Math.round(6 * d));
            GradientDrawable prevBg = new GradientDrawable();
            prevBg.setColor(ContextCompat.getColor(ctx, R.color.text));
            prevBg.setCornerRadius(10f * d);
            btnPreview.setBackground(prevBg);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            plp.setMarginEnd(Math.round(6 * d));
            btnPreview.setLayoutParams(plp);
            AnimationHelper.attachPressScale(btnPreview);
            btnPreview.setOnClickListener(v -> showHtmlPreviewSheet(ctx, code));
            top.addView(btnPreview);
        }
        top.addView(btnCopyCode);
        card.addView(top);

        HorizontalScrollView hsv = new HorizontalScrollView(ctx);
        hsv.setHorizontalScrollBarEnabled(true);
        hsv.setPadding(Math.round(14 * d), Math.round(12 * d), Math.round(14 * d), Math.round(14 * d));
        hsv.setClipToPadding(false);
        TextView tvCode = new TextView(ctx);
        tvCode.setText(highlightCodeSyntax(ctx, code));
        tvCode.setTextColor(ContextCompat.getColor(ctx, R.color.text));
        tvCode.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvCode.setTypeface(Typeface.MONOSPACE);
        tvCode.setLineSpacing(Math.round(3 * d), 1.0f);
        tvCode.setTextIsSelectable(true);
        hsv.addView(tvCode);
        card.addView(hsv);

        container.addView(card);
    }

    private static String injectPreviewCsp(String html, String cspMeta) {
        String safe = html != null ? html : "";
        char[] maskChars = safe.toCharArray();
        int len = maskChars.length;
        int idx = 0;
        while ((idx = safe.indexOf("<!--", idx)) >= 0) {
            int stop;
            if (idx + 4 < len && safe.charAt(idx + 4) == '>') {
                stop = idx + 5;
            } else if (idx + 5 < len && safe.charAt(idx + 4) == '-' && safe.charAt(idx + 5) == '>') {
                stop = idx + 6;
            } else {
                int end1 = safe.indexOf("-->", idx + 4);
                int end2 = safe.indexOf("--!>", idx + 4);
                if (end1 >= 0 && (end2 < 0 || end1 < end2)) {
                    stop = end1 + 3;
                } else if (end2 >= 0) {
                    stop = end2 + 4;
                } else {
                    stop = len;
                }
            }
            java.util.Arrays.fill(maskChars, idx, Math.min(stop, len), ' ');
            idx = stop;
        }
        String masked = new String(maskChars);
        String lowMasked = masked.toLowerCase(java.util.Locale.ROOT);
        int baseIdx = lowMasked.indexOf("<base");
        int headEnd = -1;
        int searchFrom = 0;
        while (searchFrom < len) {
            int hPos = lowMasked.indexOf("<head", searchFrom);
            if (hPos < 0) break;
            int afterName = hPos + 5;
            if (afterName >= len) break;
            char chAfter = lowMasked.charAt(afterName);
            if (chAfter == '>' || Character.isWhitespace(chAfter) || chAfter == '/') {
                char quote = 0;
                int p = afterName;
                while (p < len) {
                    char c = masked.charAt(p);
                    if (quote != 0) {
                        if (c == quote) quote = 0;
                    } else if (c == '"' || c == '\'') {
                        quote = c;
                    } else if (c == '>') {
                        headEnd = p + 1;
                        break;
                    }
                    p++;
                }
                if (headEnd >= 0 && (baseIdx < 0 || hPos < baseIdx)) {
                    return safe.substring(0, headEnd) + cspMeta + safe.substring(headEnd);
                }
                break;
            }
            searchFrom = afterName;
        }
        java.util.regex.Matcher dtMatcher = java.util.regex.Pattern.compile("(?is)^\\s*<!doctype[^>]*>").matcher(masked);
        if (dtMatcher.find()) {
            return safe.substring(0, dtMatcher.end()) + cspMeta + safe.substring(dtMatcher.end());
        }
        return cspMeta + safe;
    }

    void showHtmlPreviewSheet(Context ctx, String htmlCode) {
        Context baseCtx = ctx;
        while (baseCtx instanceof android.content.ContextWrapper && !(baseCtx instanceof android.app.Activity)) {
            baseCtx = ((android.content.ContextWrapper) baseCtx).getBaseContext();
        }
        if (baseCtx instanceof android.app.Activity) {
            android.app.Activity act = (android.app.Activity) baseCtx;
            if (act.isFinishing() || act.isDestroyed()) return;
        }
        try {
            com.google.android.material.bottomsheet.BottomSheetDialog sheet = new com.google.android.material.bottomsheet.BottomSheetDialog(ctx);
            float d = ctx.getResources().getDisplayMetrics().density;
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(ContextCompat.getColor(ctx, R.color.card));
            root.setPadding(0, 0, 0, 0);

            LinearLayout bar = new LinearLayout(ctx);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setPadding(Math.round(16 * d), Math.round(6 * d), Math.round(8 * d), Math.round(6 * d));
            TextView title = new TextView(ctx);
            title.setText(Lang.t(ctx, "Web Preview", "Preview Web"));
            title.setTextColor(ContextCompat.getColor(ctx, R.color.text));
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            title.setTypeface(null, Typeface.BOLD);
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            android.util.TypedValue outTv = new android.util.TypedValue();
            ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outTv, true);

            TextView btnFs = new TextView(ctx);
            btnFs.setText(Lang.t(ctx, "Browser", "Browser"));
            btnFs.setSingleLine(true);
            btnFs.setTextColor(ContextCompat.getColor(ctx, R.color.text));
            btnFs.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            btnFs.setTypeface(null, Typeface.BOLD);
            btnFs.setMinHeight(Math.round(44 * d));
            btnFs.setGravity(Gravity.CENTER);
            btnFs.setPadding(Math.round(12 * d), Math.round(6 * d), Math.round(12 * d), Math.round(6 * d));
            btnFs.setBackgroundResource(outTv.resourceId);
            AnimationHelper.attachPressScale(btnFs);

            TextView close = new TextView(ctx);
            close.setText(Lang.t(ctx, "Close", "Tutup"));
            close.setSingleLine(true);
            close.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
            close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            close.setMinHeight(Math.round(44 * d));
            close.setGravity(Gravity.CENTER);
            close.setPadding(Math.round(10 * d), Math.round(6 * d), Math.round(10 * d), Math.round(6 * d));
            close.setBackgroundResource(outTv.resourceId);
            close.setOnClickListener(v -> sheet.dismiss());
            bar.addView(title);
            bar.addView(btnFs);
            bar.addView(close);
            root.addView(bar);

            android.webkit.WebView wv = new android.webkit.WebView(ctx);
            wv.getSettings().setJavaScriptEnabled(true);
            wv.getSettings().setAllowFileAccess(false);
            wv.getSettings().setAllowContentAccess(false);
            wv.getSettings().setAllowFileAccessFromFileURLs(false);
            wv.getSettings().setAllowUniversalAccessFromFileURLs(false);
            wv.getSettings().setDatabaseEnabled(false);
            wv.getSettings().setGeolocationEnabled(false);
            wv.getSettings().setDomStorageEnabled(false);
            wv.getSettings().setCacheMode(android.webkit.WebSettings.LOAD_NO_CACHE);
            wv.getSettings().setBlockNetworkLoads(true);
            wv.getSettings().setBlockNetworkImage(true);
            wv.setWebViewClient(new android.webkit.WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(android.webkit.WebView view, android.webkit.WebResourceRequest request) {
                    return true;
                }
                @Override
                public android.webkit.WebResourceResponse shouldInterceptRequest(android.webkit.WebView view, android.webkit.WebResourceRequest request) {
                    android.net.Uri u = request != null ? request.getUrl() : null;
                    String scheme = u != null && u.getScheme() != null ? u.getScheme().toLowerCase(java.util.Locale.ROOT) : "";
                    if (!"data".equals(scheme) && !"about".equals(scheme)) {
                        return new android.webkit.WebResourceResponse("text/plain", "UTF-8", new java.io.ByteArrayInputStream(new byte[0]));
                    }
                    return super.shouldInterceptRequest(view, request);
                }
            });
            btnFs.setVisibility(View.VISIBLE);
            btnFs.setOnClickListener(v -> {
                try {
                    java.io.File shareDir = new java.io.File(ctx.getCacheDir(), "share");
                    if (!shareDir.exists()) shareDir.mkdirs();
                    java.io.File outFile = new java.io.File(shareDir, "preview.html");
                    try (java.io.FileOutputStream fos = new java.io.FileOutputStream(outFile)) {
                        fos.write((htmlCode != null ? htmlCode : "").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                    android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(
                        ctx, ctx.getPackageName() + ".provider", outFile);
                    android.content.Intent viewIntent = new android.content.Intent(android.content.Intent.ACTION_VIEW);
                    viewIntent.setDataAndType(uri, "text/html");
                    viewIntent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION | android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(viewIntent);
                } catch (Throwable openErr) {
                    Toast.makeText(ctx, Lang.t(ctx, "No browser found for HTML file", "Tidak ada browser untuk membuka file HTML"), Toast.LENGTH_SHORT).show();
                }
            });
            View topDiv = new View(ctx);
            topDiv.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(0.75f * d))));
            topDiv.setBackgroundColor(ContextCompat.getColor(ctx, R.color.stroke));
            topDiv.setAlpha(0.6f);
            root.addView(topDiv);

            String htmlLow = htmlCode != null ? htmlCode.toLowerCase(java.util.Locale.ROOT) : "";
            if (htmlLow.contains("https://") || htmlLow.contains("http://")) {
                TextView offlineNote = new TextView(ctx);
                offlineNote.setText(Lang.t(ctx, "External assets blocked in offline preview — tap Browser to load them.", "Aset eksternal diblokir di preview offline — ketuk Browser untuk memuatnya."));
                offlineNote.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
                offlineNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                offlineNote.setPadding(Math.round(16 * d), Math.round(7 * d), Math.round(16 * d), Math.round(7 * d));
                offlineNote.setBackgroundColor(ContextCompat.getColor(ctx, R.color.card2));
                root.addView(offlineNote);
            }
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
            wv.setLayoutParams(wlp);
            wv.setNestedScrollingEnabled(true);
            wv.setOnTouchListener((v, ev) -> {
                if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                return false;
            });
            wv.setWebChromeClient(new android.webkit.WebChromeClient() {
                @Override
                public boolean onJsAlert(android.webkit.WebView view, String url, String message, android.webkit.JsResult result) {
                    if (result != null) result.cancel();
                    return true;
                }
                @Override
                public boolean onJsConfirm(android.webkit.WebView view, String url, String message, android.webkit.JsResult result) {
                    if (result != null) result.cancel();
                    return true;
                }
                @Override
                public boolean onJsPrompt(android.webkit.WebView view, String url, String message, String defaultValue, android.webkit.JsPromptResult result) {
                    if (result != null) result.cancel();
                    return true;
                }
                @Override
                public boolean onCreateWindow(android.webkit.WebView view, boolean isDialog, boolean isUserGesture, android.os.Message resultMsg) {
                    return false;
                }
            });
            String cspMeta = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; font-src data:; connect-src 'none'; frame-src 'none'; object-src 'none'; base-uri 'none';\">";
            String safeHtml = injectPreviewCsp(htmlCode, cspMeta);
            wv.loadDataWithBaseURL(null, safeHtml, "text/html", "UTF-8", null);
            root.addView(wv);

            sheet.setOnDismissListener(d2 -> {
                try {
                    wv.onPause();
                    wv.stopLoading();
                    wv.loadUrl("about:blank");
                    if (wv.getParent() instanceof android.view.ViewGroup) {
                        ((android.view.ViewGroup) wv.getParent()).removeView(wv);
                    }
                    wv.removeAllViews();
                    wv.destroy();
                } catch (Throwable ignored) {}
            });
            sheet.setContentView(root);
            com.ilmi.termon.ui.BottomSheetHelper.applyFullScreenSheet(sheet, root);
            sheet.getBehavior().setDraggable(false);
            sheet.show();
        } catch (Throwable ignored) {
            Toast.makeText(ctx, Lang.t(ctx, "Preview unavailable", "Preview tidak tersedia"), Toast.LENGTH_SHORT).show();
        }
    }

    void copyText(Context ctx, String text, String toastMsg) {
        String safe = text != null ? text : "";
        if (safe.length() > 450000) {
            Toast.makeText(ctx, Lang.t(ctx, "Text is too long for clipboard (" + safe.length() + " chars). Use Share/Save.", "Teks terlalu panjang untuk clipboard (" + safe.length() + " kar). Gunakan Bagikan/Simpan."), Toast.LENGTH_LONG).show();
            return;
        }
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Termon", safe));
                Toast.makeText(ctx, toastMsg + " (" + safe.length() + Lang.t(ctx, " chars)", " kar)"), Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable ex) {
            Toast.makeText(ctx, Lang.t(ctx, "Failed to copy to clipboard (text too large).", "Gagal menyalin ke clipboard (teks terlalu besar)."), Toast.LENGTH_LONG).show();
        }
    }

    CharSequence formatMarkdown(Context ctx, String input) {
        if (input == null || input.isEmpty()) return "";
        String[] lines = input.split("\\r?\\n", -1);
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (int i = 0; i < lines.length; i++) {
            String ln = lines[i];
            int lineStart = sb.length();
            int headingLevel = 0;
            boolean isQuote = false;
            boolean isBulletLine = false;
            if (ln.startsWith("### ")) {
                ln = ln.substring(4);
                headingLevel = 3;
            } else if (ln.startsWith("## ")) {
                ln = ln.substring(3);
                headingLevel = 2;
            } else if (ln.startsWith("# ")) {
                ln = ln.substring(2);
                headingLevel = 1;
            } else if (ln.startsWith("> ")) {
                ln = "│ " + ln.substring(2);
                isQuote = true;
            } else if (ln.startsWith("- ") || ln.startsWith("* ")) {
                ln = "•  " + ln.substring(2);
                isBulletLine = true;
            }
            sb.append(ln);
            int lineEnd = sb.length();
            if (headingLevel > 0 && lineEnd > lineStart) {
                float hScale = headingLevel == 1 ? 1.22f : (headingLevel == 2 ? 1.12f : 1.05f);
                sb.setSpan(new StyleSpan(Typeface.BOLD), lineStart, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new RelativeSizeSpan(hScale), lineStart, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (isQuote && lineEnd > lineStart) {
                sb.setSpan(new StyleSpan(Typeface.ITALIC), lineStart, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (isBulletLine && lineEnd > lineStart) {
                float dd = ctx.getResources().getDisplayMetrics().density;
                sb.setSpan(new LeadingMarginSpan.Standard(Math.round(4 * dd), Math.round(18 * dd)), lineStart, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (i < lines.length - 1) sb.append("\n");
        }

        Matcher linkM = ChatAdapter.LINK_PATTERN.matcher(sb.toString());
        int offset = 0;
        while (linkM.find()) {
            int start = linkM.start() - offset;
            int end = linkM.end() - offset;
            String label = linkM.group(1);
            final String url = linkM.group(2);
            if (label == null || url == null) continue;
            int rawLen = end - start;
            String displayLabel = label + " ↗";
            sb.replace(start, end, displayLabel);
            final int linkColor = ContextCompat.getColor(ctx, R.color.blue);
            sb.setSpan(new SafeLinkSpan(url, linkColor), start, start + displayLabel.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            offset += (rawLen - displayLabel.length());
        }

        Matcher bareM = ChatAdapter.BARE_URL_PATTERN.matcher(sb.toString());
        offset = 0;
        while (bareM.find()) {
            int start = bareM.start() - offset;
            int end = bareM.end() - offset;
            String rawUrl = bareM.group();
            if (rawUrl == null || rawUrl.isEmpty()) continue;
            while (rawUrl.length() > 10 && (rawUrl.endsWith(".") || rawUrl.endsWith(",") || rawUrl.endsWith(";") || rawUrl.endsWith(")"))) {
                rawUrl = rawUrl.substring(0, rawUrl.length() - 1);
                end--;
            }
            final String targetUrl = rawUrl;
            String shortDisp = rawUrl.replaceFirst("^https?://(www\\.)?", "");
            if (shortDisp.length() > 42) shortDisp = shortDisp.substring(0, 39) + "...";
            String disp = shortDisp + " ↗";
            int rawLen = end - start;
            sb.replace(start, end, disp);
            final int linkColor = ContextCompat.getColor(ctx, R.color.blue);
            sb.setSpan(new SafeLinkSpan(targetUrl, linkColor), start, start + disp.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            offset += (rawLen - disp.length());
        }

        Matcher bold = ChatAdapter.BOLD_PATTERN.matcher(sb.toString());
        offset = 0;
        while (bold.find()) {
            int start = bold.start() - offset;
            int end = bold.end() - offset;
            String inner = bold.group(1);
            if (inner == null) continue;
            sb.replace(start, end, inner);
            sb.setSpan(new StyleSpan(Typeface.BOLD), start, start + inner.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            offset += 4;
        }

        Matcher italic = ChatAdapter.ITALIC_PATTERN.matcher(sb.toString());
        offset = 0;
        while (italic.find()) {
            int start = italic.start() - offset;
            int end = italic.end() - offset;
            String inner = italic.group(1);
            if (inner == null) continue;
            sb.replace(start, end, inner);
            sb.setSpan(new StyleSpan(Typeface.ITALIC), start, start + inner.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            offset += 2;
        }

        Matcher code = ChatAdapter.CODE_PATTERN.matcher(sb.toString());
        offset = 0;
        while (code.find()) {
            int start = code.start() - offset;
            int end = code.end() - offset;
            String inner = code.group(1);
            if (inner == null) continue;
            sb.replace(start, end, inner);
            sb.setSpan(new TypefaceSpan("monospace"), start, start + inner.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            offset += 2;
        }
        return sb;
    }


    static CharSequence highlightCodeSyntax(Context ctx, String code) {
        if (code == null || code.isEmpty()) return "";
        if (code.length() > 8000) return code;
        int bgColor = ContextCompat.getColor(ctx, R.color.bg);
        boolean isLight = android.graphics.Color.red(bgColor) > 128;
        int kwColor = isLight ? 0xFF1D4ED8 : 0xFF60A5FA;
        int tyColor = isLight ? 0xFF0E7490 : 0xFF22D3EE;
        int strColor = isLight ? 0xFF047857 : 0xFF34D399;
        int commentColor = isLight ? 0xFF64748B : 0xFF94A3B8;
        int numColor = isLight ? 0xFFB45309 : 0xFFFBBF24;
        int annColor = isLight ? 0xFF7E22CE : 0xFFC084FC;
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(code);
        applyCodeSpan(sb, ChatAdapter.CODE_KW_PATTERN, kwColor);
        applyCodeSpan(sb, ChatAdapter.CODE_TYPE_PATTERN, tyColor);
        applyCodeSpan(sb, ChatAdapter.CODE_NUM_PATTERN, numColor);
        applyCodeSpan(sb, ChatAdapter.CODE_ANN_PATTERN, annColor);
        Matcher sc = ChatAdapter.CODE_STR_COMMENT_PATTERN.matcher(sb);
        while (sc.find()) {
            int s = sc.start();
            int e = sc.end();
            android.text.style.ForegroundColorSpan[] existing = sb.getSpans(s, e, android.text.style.ForegroundColorSpan.class);
            for (android.text.style.ForegroundColorSpan sp : existing) {
                int spStart = sb.getSpanStart(sp);
                int spEnd = sb.getSpanEnd(sp);
                if (spStart >= s && spEnd <= e) {
                    sb.removeSpan(sp);
                }
            }
            char first = sb.charAt(s);
            int color = (first == '"' || first == '\'') ? strColor : commentColor;
            sb.setSpan(new android.text.style.ForegroundColorSpan(color), s, e, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sb;
    }

    static void applyCodeSpan(android.text.SpannableStringBuilder sb, Pattern pat, int color) {
        Matcher m = pat.matcher(sb);
        while (m.find()) {
            sb.setSpan(new android.text.style.ForegroundColorSpan(color), m.start(), m.end(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }


    void populateSourcePills(Context ctx, View scroll, LinearLayout row, String raw) {
        if (scroll == null || row == null) return;
        row.removeAllViews();
        if (raw == null || raw.isEmpty()) {
            scroll.setVisibility(View.GONE);
            return;
        }
        Pattern linkPat = Pattern.compile("\\[([^\\]\\n]{1,60})\\]\\((https?://[^\\s)]+)\\)");
        Matcher m = linkPat.matcher(raw);
        java.util.LinkedHashMap<String, String> links = new java.util.LinkedHashMap<>();
        while (m.find() && links.size() < 6) {
            String title = m.group(1) != null ? m.group(1).trim() : "";
            String url = m.group(2) != null ? m.group(2).trim() : "";
            if (!url.isEmpty() && !links.containsKey(url)) {
                links.put(url, title.isEmpty() ? url : title);
            }
        }
        if (links.isEmpty()) {
            scroll.setVisibility(View.GONE);
            return;
        }
        scroll.setVisibility(View.VISIBLE);
        float d = ctx.getResources().getDisplayMetrics().density;
        int colCard = ContextCompat.getColor(ctx, R.color.card);
        int colStroke = ContextCompat.getColor(ctx, R.color.stroke);
        int colText = ContextCompat.getColor(ctx, R.color.text);
        int colSec = ContextCompat.getColor(ctx, R.color.text_secondary);

        for (java.util.Map.Entry<String, String> entry : links.entrySet()) {
            final String url = entry.getKey();
            final String label = entry.getValue();
            String host = "";
            try {
                host = android.net.Uri.parse(url).getHost();
                if (host != null && host.startsWith("www.")) host = host.substring(4);
            } catch (Throwable ignored) {}
            if (host == null) host = "";
            final String cleanHost = host;

            LinearLayout chip = new LinearLayout(ctx);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(colCard);
            bg.setCornerRadius(14f * d);
            bg.setStroke(Math.round(1f * d), colStroke);
            chip.setBackground(bg);
            chip.setPadding(Math.round(9 * d), Math.round(5 * d), Math.round(10 * d), Math.round(5 * d));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            clp.setMarginEnd(Math.round(6 * d));
            chip.setLayoutParams(clp);
            AnimationHelper.attachPressScale(chip);

            ImageView icon = new ImageView(ctx);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Math.round(14 * d), Math.round(14 * d));
            ilp.setMarginEnd(Math.round(6 * d));
            icon.setLayoutParams(ilp);
            String lowHost = cleanHost.toLowerCase();
            if (lowHost.contains("github.com")) {
                icon.setImageResource(R.drawable.ic_brand_github);
                icon.setColorFilter(colText);
            } else if (lowHost.contains("google.com")) {
                icon.setImageResource(R.drawable.ic_brand_google);
            } else {
                icon.setImageResource(R.drawable.ic_brand_web);
                icon.setColorFilter(colSec);
            }
            chip.addView(icon);

            TextView tv = new TextView(ctx);
            String shortTitle = label.length() > 24 ? (label.substring(0, 22) + "…") : label;
            tv.setText(shortTitle);
            tv.setTextColor(colText);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tv.setMaxLines(1);
            chip.addView(tv);

            chip.setOnClickListener(v -> {
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
                    ctx.startActivity(i);
                } catch (Throwable ignored) {}
            });
            row.addView(chip);
        }
    }


    static final class SafeLinkSpan extends ClickableSpan {
        private final String url;
        private final int linkColor;

        SafeLinkSpan(String url, int linkColor) {
            this.url = url;
            this.linkColor = linkColor;
        }

        @Override
        public void onClick(@NonNull View widget) {
            try {
                widget.getContext().startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception ignored) {}
        }

        @Override
        public void updateDrawState(@NonNull android.text.TextPaint ds) {
            ds.setColor(linkColor);
            ds.setUnderlineText(false);
            ds.setFakeBoldText(true);
        }
    }

}
