package com.ilmi.termon.ui.adapter;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.LruCache;
import android.util.TypedValue;
import android.os.Build;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import com.ilmi.termon.R;
import com.ilmi.termon.ui.AnimationHelper;
import com.ilmi.termon.utils.HapticFeedback;
import com.ilmi.termon.utils.Lang;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class InteractiveCardRenderer {
    private static final Pattern BLOCK_PATTERN = Pattern.compile(
        "\\[\\[(UI_FORM|UI_QUIZ|UI_CHECKLIST)\\]\\]([\\s\\S]*?)\\[\\[/\\1\\]\\]"
    );

    private static final Object STATE_LOCK = new Object();
    private static final LruCache<String, CardState> STATE_CACHE = new LruCache<>(64);

    private static final class CardState {
        String[] selectedValues;
        boolean submitted;
        boolean answered;
        int chosenOrigIdx = -1;
        boolean[] checked;
    }

    private static CardState getOrCreateState(String key) {
        synchronized (STATE_LOCK) {
            CardState st = STATE_CACHE.get(key);
            if (st == null) {
                st = new CardState();
                STATE_CACHE.put(key, st);
            }
            return st;
        }
    }

    public static void clearStateCache() {
        synchronized (STATE_LOCK) {
            STATE_CACHE.evictAll();
        }
    }

    public static String stripBlocks(String raw) {
        return stripBlocks(raw, false);
    }

    public static String stripBlocks(String raw, boolean streaming) {
        if (raw == null || raw.isEmpty()) return "";
        String cleaned = raw.contains("[[UI_")
            ? BLOCK_PATTERN.matcher(raw).replaceAll("")
            : raw;
        if (streaming) {
            int openIdx = cleaned.indexOf("[[UI_");
            if (openIdx >= 0) {
                cleaned = cleaned.substring(0, openIdx);
            } else if (cleaned.endsWith("[[UI") || cleaned.endsWith("[[U") || cleaned.endsWith("[[")) {
                int tailIdx = cleaned.lastIndexOf("[[");
                if (tailIdx >= 0) cleaned = cleaned.substring(0, tailIdx);
            }
        }
        return cleaned.replaceAll("\\n{3,}", "\n\n").trim();
    }

    private static String sanitizeFormField(String raw, int maxLen) {
        if (raw == null) return "";
        String norm = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFKC);
        String s = norm.replaceAll("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u206F\\uFEFF]", "")
            .replaceAll("(?i)\\[\\[/?(?:RUN|UI_(?:FORM|QUIZ|CHECKLIST))\\]\\]|TOOL_CALL:|<<<(?:END|SEARCH|REPLACE)>>>", " ")
            .replaceAll("[\\x00-\\x1F\\x7F]+", " ")
            .replaceAll("\\s{2,}", " ")
            .trim();
        if (s.length() > maxLen) s = s.substring(0, maxLen).trim();
        return s;
    }

    public static boolean hasBlocks(String raw) {
        return raw != null && raw.contains("[[UI_");
    }

    public static void render(Context ctx, LinearLayout container, String rawText, java.util.function.Predicate<String> onSubmit) {
        if (ctx == null || container == null || rawText == null || !rawText.contains("[[UI_")) return;
        Matcher m = BLOCK_PATTERN.matcher(rawText);
        while (m.find()) {
            String type = m.group(1);
            String jsonBody = m.group(2) != null ? m.group(2).trim() : "";
            if (jsonBody.startsWith("```")) {
                jsonBody = jsonBody.replaceFirst("^```[a-zA-Z0-9_-]*\\s*", "").replaceFirst("\\s*```$", "").trim();
            }
            try {
                JSONObject obj = new JSONObject(jsonBody);
                String stateKey = type + ":" + jsonBody.hashCode() + ":" + jsonBody.length();
                View card = null;
                if ("UI_FORM".equals(type)) {
                    card = buildFormCard(ctx, obj, onSubmit, stateKey);
                } else if ("UI_QUIZ".equals(type)) {
                    card = buildQuizCard(ctx, obj, stateKey);
                } else if ("UI_CHECKLIST".equals(type)) {
                    card = buildChecklistCard(ctx, obj, onSubmit, stateKey);
                }
                if (card != null) {
                    container.setVisibility(View.VISIBLE);
                    container.addView(card);
                }
            } catch (Throwable ignored) {}
        }
    }

    private static LinearLayout createCardShell(Context ctx) {
        float d = ctx.getResources().getDisplayMetrics().density;
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ContextCompat.getColor(ctx, R.color.card));
        bg.setCornerRadius(16f * d);
        bg.setStroke(Math.max(1, Math.round(1f * d)), ContextCompat.getColor(ctx, R.color.stroke));
        card.setBackground(bg);
        int pad = Math.round(16 * d);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(8 * d);
        lp.bottomMargin = Math.round(6 * d);
        card.setLayoutParams(lp);
        return card;
    }

    private static void applySelectableRowStyle(Context ctx, View row, float d) {
        row.setMinimumHeight(Math.round(48 * d));
        TypedValue outVal = new TypedValue();
        ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outVal, true);
        row.setBackgroundResource(outVal.resourceId);
        row.setClickable(true);
        row.setFocusable(true);
    }

    private static View buildFormCard(Context ctx, JSONObject obj, java.util.function.Predicate<String> onSubmit, String stateKey) {
        JSONArray questions = obj.optJSONArray("questions");
        if (questions == null || questions.length() == 0) return null;
        float d = ctx.getResources().getDisplayMetrics().density;
        int colText = ContextCompat.getColor(ctx, R.color.text);
        int colSec = ContextCompat.getColor(ctx, R.color.text_secondary);
        int colStroke = ContextCompat.getColor(ctx, R.color.stroke);
        int colBg = ContextCompat.getColor(ctx, R.color.bg);

        LinearLayout card = createCardShell(ctx);

        String title = obj.optString("title", "").trim();
        if (!title.isEmpty()) {
            TextView tvTitle = new TextView(ctx);
            tvTitle.setText(title);
            tvTitle.setTextColor(colText);
            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
            tvTitle.setTypeface(null, Typeface.BOLD);
            tvTitle.setPadding(0, 0, 0, Math.round(4 * d));
            card.addView(tvTitle);
        }

        String subtitle = obj.optString("subtitle", "").trim();
        if (!subtitle.isEmpty()) {
            TextView tvSub = new TextView(ctx);
            tvSub.setText(subtitle);
            tvSub.setTextColor(colSec);
            tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tvSub.setPadding(0, 0, 0, Math.round(10 * d));
            card.addView(tvSub);
        }

        final int qCount = questions.length();
        final String[] qTitles = new String[qCount];
        final CardState state = getOrCreateState(stateKey);
        if (state.selectedValues == null || state.selectedValues.length != qCount) {
            state.selectedValues = new String[qCount];
        }
        final String[] selectedValues = state.selectedValues;
        final List<View> optionRows = new ArrayList<>();
        int renderedQuestions = 0;

        for (int qi = 0; qi < qCount; qi++) {
            JSONObject qObj = questions.optJSONObject(qi);
            if (qObj == null) continue;
            String qText = qObj.optString("q", qObj.optString("question", "")).trim();
            JSONArray opts = qObj.optJSONArray("options");
            if (qText.isEmpty() || opts == null || opts.length() == 0) continue;
            int validOptCount = 0;
            for (int oi = 0; oi < opts.length(); oi++) {
                if (!opts.optString(oi, "").trim().isEmpty()) validOptCount++;
            }
            if (validOptCount == 0) continue;
            qTitles[qi] = qText;

            if (renderedQuestions > 0) {
                View divider = new View(ctx);
                divider.setBackgroundColor(colStroke);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(1f * d)));
                dlp.topMargin = Math.round(10 * d);
                dlp.bottomMargin = Math.round(12 * d);
                divider.setLayoutParams(dlp);
                card.addView(divider);
            }

            TextView tvQ = new TextView(ctx);
            tvQ.setText(qText);
            tvQ.setTextColor(colText);
            tvQ.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            tvQ.setTypeface(null, Typeface.BOLD);
            tvQ.setPadding(0, 0, 0, Math.round(8 * d));
            card.addView(tvQ);

            final List<View> radioDots = new ArrayList<>();
            final int qIndex = qi;
            for (int oi = 0; oi < opts.length(); oi++) {
                final String optText = opts.optString(oi, "").trim();
                if (optText.isEmpty()) continue;
                if (selectedValues[qIndex] == null) {
                    selectedValues[qIndex] = optText;
                }
                final boolean initSelected = optText.equals(selectedValues[qIndex]);

                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Math.round(4 * d), Math.round(8 * d), Math.round(4 * d), Math.round(8 * d));
                applySelectableRowStyle(ctx, row, d);

                View radio = new View(ctx);
                int rSize = Math.round(20 * d);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(rSize, rSize);
                rlp.setMarginEnd(Math.round(12 * d));
                radio.setLayoutParams(rlp);
                applyRadioStyle(radio, initSelected, colText, colStroke, colBg, d);
                radioDots.add(radio);

                TextView tvOpt = new TextView(ctx);
                tvOpt.setText(optText);
                tvOpt.setTextColor(colText);
                tvOpt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                tvOpt.setLineSpacing(0f, 1.25f);
                tvOpt.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                row.addView(radio);
                row.addView(tvOpt);
                final int myIdx = radioDots.size() - 1;
                row.setOnClickListener(v -> {
                    if (state.submitted) return;
                    HapticFeedback.tap(v);
                    selectedValues[qIndex] = optText;
                    for (int k = 0; k < radioDots.size(); k++) {
                        applyRadioStyle(radioDots.get(k), k == myIdx, colText, colStroke, colBg, d);
                    }
                    AnimationHelper.popView(radio);
                });
                if (state.submitted) {
                    row.setAlpha(0.60f);
                    row.setEnabled(false);
                    row.setClickable(false);
                }
                optionRows.add(row);
                card.addView(row);
            }
            renderedQuestions++;
        }
        if (renderedQuestions == 0) return null;

        String defSubmit = Lang.t(ctx, "Submit selection", "Kirim pilihan");
        String submitLabel = obj.optString("submit", defSubmit).trim();
        if (submitLabel.isEmpty()) submitLabel = defSubmit;
        TextView btnSubmit = new TextView(ctx);
        btnSubmit.setText(submitLabel);
        btnSubmit.setGravity(Gravity.CENTER);
        btnSubmit.setTextColor(colBg);
        btnSubmit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        btnSubmit.setTypeface(null, Typeface.BOLD);
        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setColor(colText);
        btnBg.setCornerRadius(24f * d);
        btnSubmit.setBackground(btnBg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Math.round(48 * d));
        blp.topMargin = Math.round(14 * d);
        btnSubmit.setLayoutParams(blp);
        AnimationHelper.attachPressScale(btnSubmit);

        if (state.submitted) {
            btnSubmit.setText(Lang.t(ctx, "Selection submitted", "Pilihan terkirim"));
            btnSubmit.setAlpha(0.55f);
            btnSubmit.setEnabled(false);
            btnSubmit.setClickable(false);
        }
        btnSubmit.setOnClickListener(v -> {
            if (state.submitted) return;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < qCount; i++) {
                if (qTitles[i] != null && selectedValues[i] != null) {
                    String safeQ = sanitizeFormField(qTitles[i], 160);
                    String safeV = sanitizeFormField(selectedValues[i], 160);
                    if (safeQ.isEmpty() || safeV.isEmpty()) continue;
                    if (sb.length() > 0) sb.append("\n");
                    sb.append(safeQ).append(": ").append(safeV);
                }
            }
            if (sb.length() == 0) return;
            String payload = sb.length() > 600 ? sb.substring(0, 600).trim() : sb.toString();
            boolean accepted = onSubmit == null || onSubmit.test(payload);
            if (!accepted) return;
            state.submitted = true;
            HapticFeedback.success(v);
            btnSubmit.animate().cancel();
            btnSubmit.setText(Lang.t(ctx, "Selection submitted", "Pilihan terkirim"));
            btnSubmit.setAlpha(0.55f);
            btnSubmit.setEnabled(false);
            btnSubmit.setClickable(false);
            for (View optRow : optionRows) {
                optRow.setAlpha(0.60f);
                optRow.setEnabled(false);
                optRow.setClickable(false);
            }
        });
        card.addView(btnSubmit);
        return card;
    }

    private static void applyRadioStyle(View radio, boolean selected, int colText, int colStroke, int colBg, float d) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        if (selected) {
            gd.setColor(colBg);
            gd.setStroke(Math.round(6f * d), colText);
        } else {
            gd.setColor(0x00000000);
            gd.setStroke(Math.max(1, Math.round(1.6f * d)), colStroke);
        }
        radio.setBackground(gd);
    }

    private static View buildQuizCard(Context ctx, JSONObject obj, String stateKey) {
        String question = obj.optString("question", "").trim();
        JSONArray opts = obj.optJSONArray("options");
        if (question.isEmpty() || opts == null || opts.length() == 0) return null;
        int parsedAns = 0;
        Object rawAnsObj = obj.opt("answer");
        if (rawAnsObj instanceof Number) {
            parsedAns = ((Number) rawAnsObj).intValue();
        } else if (rawAnsObj instanceof String) {
            String ansStr = ((String) rawAnsObj).trim();
            Matcher lm = Pattern.compile("^([A-Za-z])(?:[\\.)\\s:]|$)").matcher(ansStr);
            if (lm.find()) {
                parsedAns = Character.toUpperCase(lm.group(1).charAt(0)) - 'A';
            } else {
                try { parsedAns = Integer.parseInt(ansStr); } catch (Exception ignored) {}
            }
        }
        final int rawAnswerIdx = parsedAns;
        final String explanation = obj.optString("explanation", "").trim();
        float d = ctx.getResources().getDisplayMetrics().density;
        int colText = ContextCompat.getColor(ctx, R.color.text);
        int colSec = ContextCompat.getColor(ctx, R.color.text_secondary);
        int colStroke = ContextCompat.getColor(ctx, R.color.stroke);
        int colCard2 = ContextCompat.getColor(ctx, R.color.card2);

        final List<String> validOpts = new ArrayList<>();
        final List<Integer> origIndices = new ArrayList<>();
        for (int i = 0; i < opts.length(); i++) {
            String optText = opts.optString(i, "").trim();
            if (!optText.isEmpty()) {
                validOpts.add(optText);
                origIndices.add(i);
            }
        }
        if (validOpts.isEmpty()) return null;

        int resolvedAnsPos = origIndices.indexOf(rawAnswerIdx);
        if (resolvedAnsPos < 0) {
            resolvedAnsPos = Math.max(0, Math.min(rawAnswerIdx, validOpts.size() - 1));
        }
        final int correctPos = resolvedAnsPos;
        final CardState state = getOrCreateState(stateKey);

        LinearLayout card = createCardShell(ctx);

        TextView badge = new TextView(ctx);
        String defQuiz = Lang.t(ctx, "Practice quiz", "Latihan soal");
        String rawBadge = obj.optString("title", defQuiz).trim();
        badge.setText(rawBadge.isEmpty() ? defQuiz : rawBadge);
        badge.setTextColor(colSec);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setPadding(0, 0, 0, Math.round(6 * d));
        card.addView(badge);

        TextView tvQ = new TextView(ctx);
        tvQ.setText(question);
        tvQ.setTextColor(colText);
        tvQ.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tvQ.setTypeface(null, Typeface.BOLD);
        tvQ.setLineSpacing(0f, 1.28f);
        tvQ.setPadding(0, 0, 0, Math.round(10 * d));
        card.addView(tvQ);

        final TextView tvExplain = new TextView(ctx);
        tvExplain.setTextColor(colText);
        tvExplain.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvExplain.setLineSpacing(0f, 1.3f);
        tvExplain.setVisibility(View.GONE);
        GradientDrawable expBg = new GradientDrawable();
        expBg.setColor(colCard2);
        expBg.setCornerRadius(12f * d);
        tvExplain.setBackground(expBg);
        int ep = Math.round(12 * d);
        tvExplain.setPadding(ep, ep, ep, ep);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        elp.topMargin = Math.round(10 * d);
        tvExplain.setLayoutParams(elp);

        final List<TextView> optViews = new ArrayList<>();

        Runnable applyQuizState = () -> {
            int chosenPos = state.chosenOrigIdx;
            if (chosenPos < 0 || chosenPos >= optViews.size()) return;
            boolean correct = (chosenPos == correctPos);
            for (int k = 0; k < optViews.size(); k++) {
                TextView ov = optViews.get(k);
                ov.animate().cancel();
                GradientDrawable gd = new GradientDrawable();
                gd.setCornerRadius(12f * d);
                if (k == correctPos) {
                    gd.setColor(0x2222C55E);
                    gd.setStroke(Math.round(1.5f * d), 0xFF22C55E);
                    ov.setAlpha(1f);
                } else if (k == chosenPos && !correct) {
                    gd.setColor(0x22EF4444);
                    gd.setStroke(Math.round(1.5f * d), 0xFFEF4444);
                    ov.setAlpha(1f);
                } else {
                    gd.setColor(colCard2);
                    gd.setStroke(Math.max(1, Math.round(1f * d)), colStroke);
                    ov.setAlpha(0.55f);
                }
                ov.setBackground(gd);
                ov.setEnabled(false);
                ov.setClickable(false);
            }
            String prefix = correct ? Lang.t(ctx, "Correct. ", "Benar. ") : Lang.t(ctx, "Not quite. ", "Kurang tepat. ");
            char correctLetter = (char) ('A' + Math.min(correctPos, 25));
            tvExplain.setText(prefix + (explanation.isEmpty() ? Lang.t(ctx, "The correct answer is option " + correctLetter + ".", "Jawaban yang tepat adalah opsi " + correctLetter + ".") : explanation));
            tvExplain.setVisibility(View.VISIBLE);
        };

        for (int i = 0; i < validOpts.size(); i++) {
            final int pos = i;
            String optText = validOpts.get(i);

            TextView tvOpt = new TextView(ctx);
            char letter = (char) ('A' + Math.min(pos, 25));
            String cleanOpt = optText.replaceFirst("^(?i)[A-Z][\\.)]\\s+", "");
            if (cleanOpt.isEmpty()) cleanOpt = optText;
            tvOpt.setText(letter + ".  " + cleanOpt);
            tvOpt.setTextColor(colText);
            tvOpt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tvOpt.setLineSpacing(0f, 1.24f);
            GradientDrawable optBg = new GradientDrawable();
            optBg.setColor(colCard2);
            optBg.setCornerRadius(12f * d);
            optBg.setStroke(Math.max(1, Math.round(1f * d)), colStroke);
            tvOpt.setBackground(optBg);
            tvOpt.setMinHeight(Math.round(48 * d));
            tvOpt.setGravity(Gravity.CENTER_VERTICAL);
            tvOpt.setPadding(Math.round(12 * d), Math.round(10 * d), Math.round(12 * d), Math.round(10 * d));
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            olp.bottomMargin = Math.round(7 * d);
            tvOpt.setLayoutParams(olp);
            AnimationHelper.attachPressScale(tvOpt);
            optViews.add(tvOpt);

            tvOpt.setOnClickListener(v -> {
                if (state.answered) return;
                state.answered = true;
                state.chosenOrigIdx = pos;
                boolean correct = (pos == correctPos);
                if (correct) {
                    HapticFeedback.success(v);
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    v.performHapticFeedback(HapticFeedbackConstants.REJECT);
                } else {
                    HapticFeedback.error();
                }
                applyQuizState.run();
                AnimationHelper.popView(tvExplain);
            });
            card.addView(tvOpt);
        }

        if (state.answered && state.chosenOrigIdx >= 0) {
            applyQuizState.run();
        }

        card.addView(tvExplain);
        return card;
    }

    private static View buildChecklistCard(Context ctx, JSONObject obj, java.util.function.Predicate<String> onSubmit, String stateKey) {
        JSONArray items = obj.optJSONArray("items");
        if (items == null || items.length() == 0) return null;
        final List<String> validItems = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            String itemText = items.optString(i, "").trim();
            if (!itemText.isEmpty()) validItems.add(itemText);
        }
        if (validItems.isEmpty()) return null;

        float d = ctx.getResources().getDisplayMetrics().density;
        int colText = ContextCompat.getColor(ctx, R.color.text);
        int colSec = ContextCompat.getColor(ctx, R.color.text_secondary);
        int colStroke = ContextCompat.getColor(ctx, R.color.stroke);
        int colBg = ContextCompat.getColor(ctx, R.color.bg);

        final int total = validItems.size();
        final CardState state = getOrCreateState(stateKey);
        if (state.checked == null || state.checked.length != total) {
            state.checked = new boolean[total];
        }
        final boolean[] checked = state.checked;

        int initialDone = 0;
        for (boolean b : checked) if (b) initialDone++;

        LinearLayout card = createCardShell(ctx);

        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(0, 0, 0, Math.round(8 * d));

        TextView tvTitle = new TextView(ctx);
        String defChecklistTitle = Lang.t(ctx, "Step Checklist", "Checklist Langkah");
        String rawChecklistTitle = obj.optString("title", defChecklistTitle).trim();
        tvTitle.setText(rawChecklistTitle.isEmpty() ? defChecklistTitle : rawChecklistTitle);
        tvTitle.setTextColor(colText);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final TextView tvCount = new TextView(ctx);
        tvCount.setText(initialDone + "/" + total);
        tvCount.setTextColor(colSec);
        tvCount.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvCount.setTypeface(null, Typeface.BOLD);
        hdr.addView(tvTitle);
        hdr.addView(tvCount);
        card.addView(hdr);

        final ProgressBar pb = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setProgress(Math.round((initialDone * 100f) / total));
        pb.setProgressTintList(android.content.res.ColorStateList.valueOf(colText));
        pb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(colStroke));
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Math.round(5 * d));
        pblp.bottomMargin = Math.round(10 * d);
        pb.setLayoutParams(pblp);
        card.addView(pb);

        for (int i = 0; i < total; i++) {
            final int idx = i;
            String itemText = validItems.get(i);

            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Math.round(2 * d), Math.round(7 * d), Math.round(2 * d), Math.round(7 * d));
            applySelectableRowStyle(ctx, row, d);

            TextView box = new TextView(ctx);
            int bSize = Math.round(20 * d);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(bSize, bSize);
            blp.setMarginEnd(Math.round(11 * d));
            box.setLayoutParams(blp);
            box.setGravity(Gravity.CENTER);
            box.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            box.setTypeface(null, Typeface.BOLD);
            applyCheckStyle(box, checked[idx], colText, colStroke, colBg, d);

            TextView tvItem = new TextView(ctx);
            tvItem.setText(itemText);
            tvItem.setTextColor(colText);
            tvItem.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tvItem.setLineSpacing(0f, 1.24f);
            tvItem.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            if (checked[idx]) {
                tvItem.setPaintFlags(tvItem.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
                tvItem.setAlpha(0.55f);
            }

            row.addView(box);
            row.addView(tvItem);

            row.setOnClickListener(v -> {
                checked[idx] = !checked[idx];
                if (checked[idx]) HapticFeedback.success(v);
                else HapticFeedback.tap(v);
                applyCheckStyle(box, checked[idx], colText, colStroke, colBg, d);
                if (checked[idx]) {
                    tvItem.setPaintFlags(tvItem.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
                    tvItem.setAlpha(0.55f);
                } else {
                    tvItem.setPaintFlags(tvItem.getPaintFlags() & (~Paint.STRIKE_THRU_TEXT_FLAG));
                    tvItem.setAlpha(1f);
                }
                int done = 0;
                for (boolean b : checked) if (b) done++;
                tvCount.setText(done + "/" + total);
                AnimationHelper.animateProgress(pb, Math.round((done * 100f) / total));
                AnimationHelper.popView(box);
            });
            card.addView(row);
        }
        if (onSubmit != null) {
            TextView btnSend = new TextView(ctx);
            btnSend.setText(Lang.t(ctx, "Send progress to AI", "Kirim progres ke AI"));
            btnSend.setTextColor(colText);
            btnSend.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            btnSend.setTypeface(null, Typeface.BOLD);
            btnSend.setGravity(Gravity.CENTER);
            btnSend.setPadding(Math.round(12 * d), Math.round(10 * d), Math.round(12 * d), Math.round(10 * d));
            GradientDrawable sbg = new GradientDrawable();
            sbg.setCornerRadius(10f * d);
            sbg.setColor(0x00000000);
            sbg.setStroke(Math.max(1, Math.round(1f * d)), colStroke);
            btnSend.setBackground(sbg);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            slp.topMargin = Math.round(10 * d);
            btnSend.setLayoutParams(slp);
            AnimationHelper.attachPressScale(btnSend);
            btnSend.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                StringBuilder sb = new StringBuilder();
                String cardTitle = sanitizeFormField(obj.optString("title", "Checklist"), 80);
                sb.append("Progres ").append(cardTitle.isEmpty() ? "Checklist" : cardTitle).append(":\n");
                for (int i = 0; i < total; i++) {
                    String itemTxt = sanitizeFormField(items.optString(i, ""), 160);
                    if (itemTxt.isEmpty()) continue;
                    sb.append(checked[i] ? "[x] " : "[ ] ").append(itemTxt).append("\n");
                }
                onSubmit.test(sb.toString().trim());
            });
            card.addView(btnSend);
        }
        return card;
    }

    private static void applyCheckStyle(TextView box, boolean done, int colText, int colStroke, int colBg, float d) {
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(6f * d);
        if (done) {
            gd.setColor(colText);
            box.setText("✓");
            box.setTextColor(colBg);
        } else {
            gd.setColor(0x00000000);
            gd.setStroke(Math.max(1, Math.round(1.5f * d)), colStroke);
            box.setText("");
        }
        box.setBackground(gd);
    }
}
