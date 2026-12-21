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

public class ChatAdapter extends RecyclerView.Adapter<ChatAdapter.Holder> {
    public interface OnUserEditListener {
        void onEditUserMessage(int position, String oldText);
    }

    private OnUserEditListener userEditListener;

    public void setOnUserEditListener(OnUserEditListener l) {
        this.userEditListener = l;
    }

    public void trimFrom(int position) {
        if (position < 0 || position >= messages.size()) return;
        while (messages.size() > position) {
            messages.remove(messages.size() - 1);
        }
        notifyDataSetChanged();
    }

    public interface MessageActionListener {
        void onRegenerate();
        void onSaveAiFile(String fileName);
        void onShareAiFile(String fileName);
        void onSpeak(int position, String text);
        void onOpenVoicePicker();
        default void onDeleteMessage(int position) {}
        default void onSubmitInteractive(String replyText) {}
    }

    private final ArrayList<ChatMessage> messages = new ArrayList<>();
    private final ArrayList<String> liveSteps = new ArrayList<>();
    private static final int TYPE_MESSAGE = 0;
    private static final int TYPE_TYPING = 1;
    private static final Pattern FENCE_PATTERN = Pattern.compile("```([a-zA-Z0-9_+-]*)\\n([\\s\\S]*?)```");
    private static final Pattern LINK_PATTERN = Pattern.compile("\\[([^\\]]+)\\]\\((https?://[^)\\s]+)\\)");
    private static final Pattern BARE_URL_PATTERN = Pattern.compile("(?<!\\()https?://[^\\s<>\\[\\]()\"\']+");
    private static final Pattern BOLD_PATTERN = Pattern.compile("\\*\\*(.+?)\\*\\*");
    private static final Pattern ITALIC_PATTERN = Pattern.compile("(?<!\\*)\\*([^*\\n]+)\\*(?!\\*)");
    private static final Pattern CODE_PATTERN = Pattern.compile("`([^`]+)`");
    private static final Interpolator EASE_OUT = new PathInterpolator(0.22f, 1.00f, 0.36f, 1.00f);
    private static final Pattern CODE_KW_PATTERN = Pattern.compile("\\b(public|private|protected|static|final|class|interface|extends|implements|return|void|new|if|else|for|while|switch|case|break|continue|try|catch|finally|throw|import|package|def|async|await|const|let|var|function|true|false|null|None|True|False|val|fun|object)\\b");
    private static final Pattern CODE_TYPE_PATTERN = Pattern.compile("\\b(String|Integer|Boolean|Float|Double|List|Map|Set|View|Context|Intent|Bundle|JSONObject|JSONArray|int|long|float|double|boolean|char|byte)\\b");
    private static final Pattern CODE_STR_COMMENT_PATTERN = Pattern.compile("\"([^\"\\\\]|\\\\.)*\"|'([^'\\\\]|\\\\.)*'|(?:\\u002f\\u002f[^\\n]*)|(?:\\u002f\\*[\\s\\S]*?\\*\\u002f)|(?:#[^\\n]*)");
    private static final Pattern CODE_NUM_PATTERN = Pattern.compile("\\b\\d+(\\.\\d+)?[fFlL]?\\b");
    private static final Pattern CODE_ANN_PATTERN = Pattern.compile("@[A-Za-z_][A-Za-z0-9_]*");

    private boolean typingVisible = false;
    private boolean liveExpanded = false;
    private String typingText = Lang.t("Understanding message...", "Memahami pesan...");
    private MessageActionListener actionListener;
    private int speakingPosition = -1;
    private int lastAnimatedPos = -1;
    private android.media.MediaPlayer vnPlayer = null;
    private String playingVnPath = "";
    private int playingVnPosition = -1;

    public void stopVoiceNotePlayback() {
        if (vnPlayer != null) {
            try { vnPlayer.stop(); } catch (Throwable ignored) {}
            try { vnPlayer.release(); } catch (Throwable ignored) {}
            vnPlayer = null;
        }
        playingVnPath = "";
        int oldPos = playingVnPosition;
        playingVnPosition = -1;
        if (oldPos >= 0 && oldPos < messages.size()) {
            notifyItemChanged(oldPos);
        }
    }

    public void setSpeakingPosition(int pos) {
        int old = this.speakingPosition;
        this.speakingPosition = pos;
        if (old >= 0 && old < messages.size()) notifyItemChanged(old);
        if (pos >= 0 && pos < messages.size()) notifyItemChanged(pos);
    }

    public void setMessageActionListener(MessageActionListener l) {
        this.actionListener = l;
    }

    public static class ChatMessage {
        public String text;
        public final boolean isUser;
        public String trace;
        public String fileOut;
        public String metrics;
        public boolean streaming;
        public transient String cachedSource;
        public transient List<String[]> cachedSegments;
        public transient CharSequence cachedPlainMarkdown;

        public ChatMessage(String text, boolean isUser, String trace, String fileOut) {
            this.text = text;
            this.isUser = isUser;
            this.trace = trace != null ? trace : "";
            this.fileOut = fileOut != null ? fileOut : "";
            this.metrics = "";
            this.streaming = false;
        }
    }

    @Override
    public int getItemViewType(int position) {
        if (position == messages.size() && typingVisible) return TYPE_TYPING;
        return TYPE_MESSAGE;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_chat, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position, @NonNull List<Object> payloads) {
        if (payloads != null && payloads.contains("stream") && position >= 0 && position < messages.size()) {
            ChatMessage msg = messages.get(position);
            if (!msg.isUser && holder.aiText != null) {
                Context ctx = holder.itemView.getContext();
                String cleaned = InteractiveCardRenderer.stripBlocks(stripMarkdownImages(msg.text));
                String withCursor = (msg.streaming && !cleaned.isEmpty()) ? (cleaned + " ▍") : cleaned;
                if (holder.aiCodeContainer != null) holder.aiCodeContainer.setVisibility(View.GONE);
                holder.aiText.setVisibility(withCursor.isEmpty() ? View.GONE : View.VISIBLE);
                holder.aiText.setText(formatMarkdown(ctx, withCursor));
                return;
            }
        }
        onBindViewHolder(holder, position);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        Context ctx = holder.itemView.getContext();
        holder.itemView.animate().cancel();
        holder.itemView.setAlpha(1f);
        holder.itemView.setScaleX(1f);
        holder.itemView.setScaleY(1f);
        holder.itemView.setTranslationY(0f);
        if (getItemViewType(position) == TYPE_TYPING) {
            if (holder.userRow != null) holder.userRow.setVisibility(View.GONE);
            holder.chatText.setVisibility(View.GONE);
            holder.aiRow.setVisibility(View.GONE);
            boolean wasHidden = holder.typingIndicator.getVisibility() != View.VISIBLE;
            holder.typingIndicator.setVisibility(View.VISIBLE);
            if (wasHidden && AnimationHelper.animationsEnabled()) {
                holder.typingIndicator.setAlpha(0f);
                holder.typingIndicator.setTranslationY(8f * ctx.getResources().getDisplayMetrics().density);
                holder.typingIndicator.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(200L)
                    .setInterpolator(EASE_OUT)
                    .start();
            }

            if (holder.typingLabel != null) {
                String disp = shortenStepLabel(typingText);
                CharSequence prev = holder.typingLabel.getText();
                if (prev == null || !prev.toString().equals(disp)) {
                    holder.typingLabel.setText(disp);
                    if (AnimationHelper.animationsEnabled()) {
                        if (holder.typingLabel.getTag() instanceof android.animation.ObjectAnimator) {
                            ((android.animation.ObjectAnimator) holder.typingLabel.getTag()).cancel();
                        }
                        holder.typingLabel.setAlpha(0.4f);
                        android.animation.ObjectAnimator pulse = android.animation.ObjectAnimator.ofFloat(holder.typingLabel, "alpha", 0.48f, 1f);
                        pulse.setDuration(850L);
                        pulse.setRepeatMode(android.animation.ValueAnimator.REVERSE);
                        pulse.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                        pulse.start();
                        holder.typingLabel.setTag(pulse);
                    }
                }
            }
            if (holder.typingLabel != null && (holder.typingLabel.getText() == null || holder.typingLabel.getText().length() == 0)) {
                holder.typingLabel.setText(Lang.t(holder.itemView.getContext(), "Processing", "Memproses"));
            }
            if (holder.typingStepsContainer != null) {
                if (!liveSteps.isEmpty()) {
                    List<String> visibleLive = (!liveExpanded && liveSteps.size() > 5)
                        ? liveSteps.subList(liveSteps.size() - 5, liveSteps.size())
                        : liveSteps;
                    populateTimeline(ctx, holder.typingStepsContainer, visibleLive);
                    holder.typingStepsContainer.setVisibility(View.VISIBLE);
                } else {
                    holder.typingStepsContainer.setVisibility(View.GONE);
                }
            }
            if (holder.typingChevron != null) {
                holder.typingChevron.setRotation(liveExpanded ? 90f : 0f);
            }
            if (holder.typingHeader != null) {
                holder.typingHeader.setOnClickListener(v -> {
                    liveExpanded = !liveExpanded;
                    if (holder.typingChevron != null) {
                        if (AnimationHelper.animationsEnabled()) {
                            holder.typingChevron.animate().rotation(liveExpanded ? 90f : 0f).setDuration(180L).start();
                        } else {
                            holder.typingChevron.setRotation(liveExpanded ? 90f : 0f);
                        }
                    }
                    if (holder.typingStepsContainer != null && !liveSteps.isEmpty()) {
                        List<String> shown = (!liveExpanded && liveSteps.size() > 5)
                            ? liveSteps.subList(liveSteps.size() - 5, liveSteps.size())
                            : liveSteps;
                        populateTimeline(ctx, holder.typingStepsContainer, shown);
                        holder.typingStepsContainer.setVisibility(View.VISIBLE);
                    }
                });
            }
            if (holder.typingLogoAnim != null) {
                holder.typingLogoAnim.startLoop();
            }
            return;
        }

        if (holder.typingLogoAnim != null) holder.typingLogoAnim.stopLoop();
        if (holder.typingLabel != null) {
            if (holder.typingLabel.getTag() instanceof android.animation.ObjectAnimator) {
                ((android.animation.ObjectAnimator) holder.typingLabel.getTag()).cancel();
                holder.typingLabel.setTag(null);
            }
            holder.typingLabel.setAlpha(1f);
        }
        holder.typingIndicator.setVisibility(View.GONE);
        ChatMessage msg = messages.get(position);

        if (msg.isUser) {
            holder.aiRow.setVisibility(View.GONE);
            if (holder.userRow != null) holder.userRow.setVisibility(View.VISIBLE);
            if (position > lastAnimatedPos) {
                lastAnimatedPos = position;
                if (AnimationHelper.animationsEnabled()) {
                    holder.itemView.setAlpha(0f);
                    holder.itemView.setScaleX(0.985f);
                    holder.itemView.setScaleY(0.985f);
                    holder.itemView.setTranslationY(10f * ctx.getResources().getDisplayMetrics().density);
                    holder.itemView.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationY(0f)
                        .setDuration(200L)
                        .setInterpolator(EASE_OUT)
                        .start();
                }
            }
            String cleanUserText = bindUserFileCards(ctx, holder.userFileContainer, msg.text, holder);
            if (holder.btnUserDelete != null) {
                holder.btnUserDelete.setOnClickListener(v -> {
                    int p = holder.getBindingAdapterPosition();
                    if (p >= 0 && actionListener != null) actionListener.onDeleteMessage(p);
                });
            }
            if (cleanUserText.isEmpty()) {
                holder.chatText.setVisibility(View.GONE);
                holder.chatText.setOnLongClickListener(null);
                if (holder.btnUserCopy != null) {
                    holder.btnUserCopy.setOnClickListener(null);
                    holder.btnUserCopy.setVisibility(View.GONE);
                }
                if (holder.btnUserEdit != null) {
                    holder.btnUserEdit.setOnClickListener(null);
                    holder.btnUserEdit.setVisibility(View.GONE);
                }
            } else {
                holder.chatText.setVisibility(View.VISIBLE);
                holder.chatText.setText(cleanUserText);
                holder.chatText.setOnLongClickListener(v -> {
                    if (userEditListener != null) {
                        String[] opts = {Lang.t(ctx, "Edit & Resend", "Edit & Kirim Ulang"), Lang.t(ctx, "Copy Message", "Salin Pesan")};
                        com.ilmi.termon.ui.BottomSheetHelper.showOptions(ctx, Lang.t(ctx, "Your Message", "Pesan Kamu"), "", opts, -1, idx -> {
                            if (idx == 0) {
                                int curPos = holder.getBindingAdapterPosition();
                                if (curPos >= 0) userEditListener.onEditUserMessage(curPos, cleanUserText);
                            } else {
                                copyText(ctx, cleanUserText, Lang.t(ctx, "Message copied", "Pesan disalin"));
                            }
                        });
                    } else {
                        copyText(ctx, cleanUserText, Lang.t(ctx, "Message copied", "Pesan disalin"));
                    }
                    return true;
                });
                if (holder.btnUserCopy != null) {
                    holder.btnUserCopy.setVisibility(View.VISIBLE);
                    holder.btnUserCopy.setOnClickListener(v -> copyText(ctx, cleanUserText, Lang.t(ctx, "Message copied", "Pesan disalin")));
                }
                if (holder.btnUserEdit != null) {
                    holder.btnUserEdit.setVisibility(View.VISIBLE);
                    holder.btnUserEdit.setOnClickListener(v -> {
                        int p = holder.getBindingAdapterPosition();
                        if (p >= 0 && userEditListener != null) userEditListener.onEditUserMessage(p, cleanUserText);
                    });
                }
            }
        } else {
            if (holder.userRow != null) holder.userRow.setVisibility(View.GONE);
            holder.chatText.setVisibility(View.GONE);
            holder.aiRow.setVisibility(View.VISIBLE);

            if (position > lastAnimatedPos) {
                lastAnimatedPos = position;
                if (AnimationHelper.animationsEnabled()) {
                    float dens = ctx.getResources().getDisplayMetrics().density;
                    holder.itemView.setAlpha(0f);
                    holder.itemView.setScaleX(0.992f);
                    holder.itemView.setScaleY(0.992f);
                    holder.itemView.setTranslationY(10f * dens);
                    holder.itemView.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationY(0f)
                        .setDuration(240L)
                        .setInterpolator(EASE_OUT)
                        .start();
                    if (holder.btnCopyAi != null && holder.btnCopyAi.getParent() instanceof View) {
                        View actionRow = (View) holder.btnCopyAi.getParent();
                        actionRow.animate().cancel();
                        actionRow.setAlpha(0f);
                        actionRow.setTranslationY(4f * dens);
                        actionRow.animate()
                            .alpha(1f)
                            .translationY(0f)
                            .setStartDelay(90L)
                            .setDuration(200L)
                            .setInterpolator(EASE_OUT)
                            .start();
                    }
                }
            }

            if (holder.aiTraceCard != null && holder.aiTraceTitle != null) {
                if (msg.trace != null && !msg.trace.isEmpty()) {
                    holder.aiTraceCard.setVisibility(View.VISIBLE);
                    String[] rawSteps = msg.trace.split("->");
                    List<String> stepList = new ArrayList<>();
                    for (String rs : rawSteps) {
                        String cleanStep = rs.trim();
                        if (!cleanStep.isEmpty()) stepList.add(shortenStepLabel(cleanStep));
                    }
                    holder.aiTraceTitle.setText(Lang.t(ctx, "Done", "Selesai"));
                    if (holder.aiTraceStepsContainer != null) {
                        populateTimeline(ctx, holder.aiTraceStepsContainer, stepList);
                    }
                    View bodyTarget = holder.aiTraceBody != null ? holder.aiTraceBody : holder.aiTraceStepsContainer;
                    if (bodyTarget != null) bodyTarget.setVisibility(View.GONE);
                    if (holder.aiTraceChevron != null) holder.aiTraceChevron.setRotation(0f);
                    holder.aiTraceCard.setTag(Boolean.FALSE);
                    View clickTarget = holder.aiTraceHeader != null ? holder.aiTraceHeader : holder.aiTraceCard;
                    clickTarget.setOnClickListener(v -> {
                        boolean exp = Boolean.TRUE.equals(holder.aiTraceCard.getTag());
                        holder.aiTraceCard.setTag(!exp);
                        if (holder.aiTraceChevron != null) {
                            if (AnimationHelper.animationsEnabled()) {
                                holder.aiTraceChevron.animate().rotation(!exp ? 90f : 0f).setDuration(180L).start();
                            } else {
                                holder.aiTraceChevron.setRotation(!exp ? 90f : 0f);
                            }
                        }
                        if (bodyTarget != null) {
                            if (!exp) {
                                bodyTarget.animate().cancel();
                                bodyTarget.setAlpha(1f);
                                bodyTarget.setVisibility(View.VISIBLE);
                            } else {
                                bodyTarget.animate().cancel();
                                bodyTarget.setVisibility(View.GONE);
                            }
                        }
                    });
                } else {
                    holder.aiTraceCard.setVisibility(View.GONE);
                }
            }

            String displayMsg = InteractiveCardRenderer.stripBlocks(stripMarkdownImages(msg.text));
            if (msg.streaming && !displayMsg.isEmpty()) displayMsg = displayMsg + " ▍";
            bindRichResponse(ctx, holder, msg, displayMsg);
            if (!msg.streaming && InteractiveCardRenderer.hasBlocks(msg.text)) {
                InteractiveCardRenderer.render(ctx, holder.aiCodeContainer, msg.text, replyText -> {
                    if (actionListener != null) actionListener.onSubmitInteractive(replyText);
                });
            }
            renderInlineSandboxImages(ctx, holder, msg.text);
            populateSourcePills(ctx, holder.aiSourcesScroll, holder.aiSourcesRow, msg.text);

            if (holder.aiFileCard != null) {
                if (!msg.fileOut.isEmpty()) {
                    holder.aiFileCard.setVisibility(View.VISIBLE);
                    String lowFile = msg.fileOut.toLowerCase();
                    if ((lowFile.endsWith(".png") || lowFile.endsWith(".jpg") || lowFile.endsWith(".jpeg") || lowFile.endsWith(".webp")) && holder.aiCodeContainer != null) {
                        java.io.File sbDir = new java.io.File(ctx.getFilesDir(), "ai_sandbox");
                        java.io.File imgF = new java.io.File(sbDir, msg.fileOut);
                        if (isInsideDir(sbDir, imgF) && imgF.exists()) {
                            holder.aiCodeContainer.setVisibility(View.VISIBLE);
                            ImageView iv = new ImageView(ctx);
                            iv.setAdjustViewBounds(true);
                            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                            float d = ctx.getResources().getDisplayMetrics().density;
                            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                            ilp.topMargin = Math.round(6 * d);
                            ilp.bottomMargin = Math.round(6 * d);
                            iv.setLayoutParams(ilp);
                            holder.aiCodeContainer.addView(iv);
                            loadSampledBitmapAsync(iv, imgF.getAbsolutePath(), 640, 640, null);
                        }
                    }
                    holder.aiFileName.setText(msg.fileOut);
                    if (holder.aiFileBadge != null) {
                        String fn = msg.fileOut.toUpperCase();
                        int dot = fn.lastIndexOf('.');
                        String ext = (dot >= 0 && dot + 1 < fn.length()) ? fn.substring(dot + 1) : "FILE";
                        if (ext.length() > 4) ext = ext.substring(0, 4);
                        holder.aiFileBadge.setText(ext);
                    }
                    holder.btnSaveAiFile.setOnClickListener(v -> {
                        if (actionListener != null) actionListener.onSaveAiFile(msg.fileOut);
                    });
                    holder.btnShareAiFile.setOnClickListener(v -> {
                        if (actionListener != null) actionListener.onShareAiFile(msg.fileOut);
                    });
                } else {
                    holder.aiFileCard.setVisibility(View.GONE);
                }
            }

            boolean isSpeaking = (position == speakingPosition);
            if (holder.btnSpeakAi != null) {
                holder.btnSpeakAi.setImageResource(isSpeaking ? R.drawable.ic_ai_stop_speak : R.drawable.ic_ai_speak);
                holder.btnSpeakAi.setColorFilter(ContextCompat.getColor(ctx, isSpeaking ? R.color.text : R.color.text_secondary));
                holder.btnSpeakAi.setOnClickListener(v -> {
                    int p = holder.getBindingAdapterPosition();
                    if (p >= 0 && actionListener != null) actionListener.onSpeak(p, msg.text);
                });
                holder.btnSpeakAi.setOnLongClickListener(v -> {
                    if (actionListener != null) actionListener.onOpenVoicePicker();
                    return true;
                });
            }
            holder.btnCopyAi.setOnClickListener(v -> copyText(ctx, msg.text, Lang.t(ctx, "Text copied", "Teks disalin")));
            holder.btnShareAi.setOnClickListener(v -> {
                String shareText = msg.text != null && msg.text.length() > 200_000 ? msg.text.substring(0, 200_000) : msg.text;
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("text/plain");
                share.putExtra(Intent.EXTRA_TEXT, shareText);
                try {
                    ctx.startActivity(Intent.createChooser(share, Lang.t(ctx, "Share AI response", "Bagikan jawaban AI")));
                } catch (Exception e) {
                    Toast.makeText(ctx, Lang.t(ctx, "Unable to share text", "Tidak dapat membagikan teks"), Toast.LENGTH_SHORT).show();
                }
            });
            boolean isLast = (position == messages.size() - 1);
            holder.btnRegenAi.setVisibility(isLast ? View.VISIBLE : View.GONE);
            holder.btnRegenAi.setOnClickListener(v -> {
                if (actionListener != null) actionListener.onRegenerate();
            });
            if (holder.btnDeleteAi != null) {
                holder.btnDeleteAi.setOnClickListener(v -> {
                    int p = holder.getBindingAdapterPosition();
                    if (p >= 0 && actionListener != null) actionListener.onDeleteMessage(p);
                });
            }
            if (holder.aiMetricsBadge != null) {
                if (msg.metrics != null && !msg.metrics.isEmpty() && !msg.streaming) {
                    holder.aiMetricsBadge.setText(msg.metrics);
                    holder.aiMetricsBadge.setVisibility(View.VISIBLE);
                } else {
                    holder.aiMetricsBadge.setVisibility(View.GONE);
                }
            }
        }
    }

    private static final android.util.LruCache<String, android.graphics.Bitmap> FAVICON_CACHE =
        new android.util.LruCache<>(24);
    private static final java.util.concurrent.ExecutorService FAVICON_EXEC =
        java.util.concurrent.Executors.newFixedThreadPool(3);

    private String shortenStepLabel(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        String lowS = s.toLowerCase();
        if (lowS.startsWith("cari web:")) {
            String q = s.substring(9).trim();
            if (lowS.contains("github.com") || lowS.contains("github")) {
                String cleanQ = q.replaceAll("(?i)site:github\\.com/?", "").trim();
                return "GitHub · " + (cleanQ.isEmpty() ? Lang.t("repo search", "pencarian repo") : cleanQ);
            }
            return "Google Search · " + q;
        }
        if (s.startsWith("baca ") || s.startsWith("patch ") || s.startsWith("menulis ") || s.startsWith("uji kode ")) {
            int sp = s.indexOf(' ');
            if (sp > 0) {
                String verb = s.substring(0, sp);
                if ("baca".equals(verb)) verb = Lang.t("Reading", "Membaca");
                else if ("patch".equals(verb)) verb = Lang.t("Editing", "Mengedit");
                else if ("menulis".equals(verb)) verb = Lang.t("Writing", "Menulis");
                else if ("uji".equals(verb)) verb = Lang.t("Testing", "Uji");
                String rest = s.substring(sp + 1).trim();
                String[] toks = rest.split("\\s+");
                String pathPart = toks[0];
                int slash = pathPart.lastIndexOf('/');
                if (slash >= 0 && slash + 1 < pathPart.length()) {
                    pathPart = pathPart.substring(slash + 1);
                }
                String range = (toks.length > 1 && toks[1].matches("\\d+-\\d+")) ? (" (" + toks[1] + ")") : "";
                return verb + " " + pathPart + range;
            }
        }
        return s;
    }

    private int pickStepIcon(String stepText) {
        String low = stepText != null ? stepText.toLowerCase() : "";
        if (low.contains("github")) {
            return R.drawable.ic_brand_github;
        }
        if (low.startsWith("google search") || low.startsWith("cari web") || low.contains("web_search") || low.contains("google")) {
            return R.drawable.ic_brand_google;
        }
        if (low.startsWith("membuka tautan") || low.startsWith("fetch ") || low.contains("http")) {
            return R.drawable.ic_brand_web;
        }
        if (low.startsWith("mengedit ") || low.startsWith("editing ") || low.startsWith("patch ") || low.startsWith("menulis ") || low.startsWith("writing ") || low.startsWith("uji ") || low.startsWith("testing ") || low.startsWith("membungkus ") || low.contains("write") || low.contains("zip")) {
            return R.drawable.ic_step_tool;
        }
        if (low.startsWith("membaca ") || low.startsWith("reading ") || low.startsWith("baca ") || low.startsWith("grep") || low.startsWith("find") || low.startsWith("mengekstrak") || low.contains(".py") || low.contains(".java") || low.contains(".xml") || low.contains(".md")) {
            return R.drawable.ic_step_terminal;
        }
        return R.drawable.ic_step_think;
    }

    private void populateTimeline(Context ctx, LinearLayout container, List<String> steps) {
        container.removeAllViews();
        if (steps == null || steps.isEmpty()) return;
        float d = ctx.getResources().getDisplayMetrics().density;
        int iconSize = Math.round(16 * d);
        int colW = Math.round(22 * d);
        int lineW = Math.max(1, Math.round(1 * d));
        int gapX = Math.round(10 * d);
        int padBottom = Math.round(11 * d);
        int strokeColor = ContextCompat.getColor(ctx, R.color.stroke);
        int textColor = ContextCompat.getColor(ctx, R.color.text_secondary);

        for (int i = 0; i < steps.size(); i++) {
            String step = steps.get(i);
            boolean isLast = (i == steps.size() - 1);

            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            LinearLayout leftCol = new LinearLayout(ctx);
            leftCol.setOrientation(LinearLayout.VERTICAL);
            leftCol.setGravity(Gravity.CENTER_HORIZONTAL);
            leftCol.setLayoutParams(new LinearLayout.LayoutParams(colW, LinearLayout.LayoutParams.MATCH_PARENT));

            ImageView iv = new ImageView(ctx);
            int stepIconRes = pickStepIcon(step);
            iv.setImageResource(stepIconRes);
            if (stepIconRes != R.drawable.ic_brand_google) {
                iv.setColorFilter(textColor);
            }
            LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(iconSize, iconSize);
            ivLp.topMargin = Math.round(2 * d);
            iv.setLayoutParams(ivLp);
            leftCol.addView(iv);

            if (!isLast) {
                View line = new View(ctx);
                line.setBackgroundColor(strokeColor);
                LinearLayout.LayoutParams lnLp = new LinearLayout.LayoutParams(lineW, 0, 1f);
                lnLp.topMargin = Math.round(4 * d);
                lnLp.bottomMargin = Math.round(2 * d);
                line.setLayoutParams(lnLp);
                leftCol.addView(line);
            }

            TextView tv = new TextView(ctx);
            tv.setText(step);
            tv.setTextColor(textColor);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tv.setLineSpacing(0f, 1.24f);
            tv.setPadding(gapX, 0, 0, isLast ? Math.round(4 * d) : padBottom);
            tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            row.addView(leftCol);
            row.addView(tv);
            container.addView(row);
        }
    }

    private static List<String[]> parseCodeFenceSegments(String raw) {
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

    private void bindRichResponse(Context ctx, Holder holder, ChatMessage msg, String raw) {
        if (raw == null) raw = "";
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

    private void renderProseWithTablesAndRules(Context ctx, LinearLayout container, String prose) {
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

    private void addProseView(Context ctx, LinearLayout container, String text) {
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

    private void addHorizontalRule(Context ctx, LinearLayout container) {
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

    private void addMarkdownTable(Context ctx, LinearLayout container, List<String> lines) {
        List<String[]> rows = new ArrayList<>();
        for (String l : lines) {
            if (l.replaceAll("[|\\s:-]", "").isEmpty()) continue;
            String inner = l.substring(1, l.length() - 1);
            String[] cols = inner.split("\\|", -1);
            for (int c = 0; c < cols.length; c++) cols[c] = cols[c].trim();
            rows.add(cols);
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

    private void addCodeCard(Context ctx, LinearLayout container, String lang, String code) {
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
            btnPreview.setPadding(Math.round(12 * d), Math.round(4 * d), Math.round(12 * d), Math.round(4 * d));
            GradientDrawable prevBg = new GradientDrawable();
            prevBg.setColor(ContextCompat.getColor(ctx, R.color.text));
            prevBg.setCornerRadius(10f * d);
            btnPreview.setBackground(prevBg);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            plp.setMarginEnd(Math.round(6 * d));
            btnPreview.setLayoutParams(plp);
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

    private void showHtmlPreviewSheet(Context ctx, String htmlCode) {
        try {
            com.google.android.material.bottomsheet.BottomSheetDialog sheet = new com.google.android.material.bottomsheet.BottomSheetDialog(ctx);
            float d = ctx.getResources().getDisplayMetrics().density;
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundResource(R.drawable.sheet_bg);
            root.setPadding(Math.round(16 * d), Math.round(12 * d), Math.round(16 * d), Math.round(16 * d));

            LinearLayout bar = new LinearLayout(ctx);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            TextView title = new TextView(ctx);
            title.setText(Lang.t(ctx, "Web Artifact Preview", "Preview Artifact Web"));
            title.setTextColor(ContextCompat.getColor(ctx, R.color.text));
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            title.setTypeface(null, Typeface.BOLD);
            title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            TextView close = new TextView(ctx);
            close.setText(Lang.t(ctx, "Close", "Tutup"));
            close.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
            close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            close.setPadding(Math.round(10 * d), Math.round(6 * d), Math.round(10 * d), Math.round(6 * d));
            android.util.TypedValue outTv = new android.util.TypedValue();
            ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outTv, true);
            close.setBackgroundResource(outTv.resourceId);
            close.setOnClickListener(v -> sheet.dismiss());
            bar.addView(title);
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
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(440 * d));
            wlp.topMargin = Math.round(12 * d);
            wv.setLayoutParams(wlp);
            String cspMeta = "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; font-src data:; connect-src 'none'; frame-src 'none'; object-src 'none'; base-uri 'none';\">";
            String safeHtml = htmlCode != null ? htmlCode : "";
            java.util.regex.Matcher headMatcher = java.util.regex.Pattern.compile("(?i)<head(\\s[^>]*)?>").matcher(safeHtml);
            if (headMatcher.find()) {
                safeHtml = safeHtml.substring(0, headMatcher.end()) + cspMeta + safeHtml.substring(headMatcher.end());
            } else {
                safeHtml = cspMeta + safeHtml;
            }
            wv.loadDataWithBaseURL(null, safeHtml, "text/html", "UTF-8", null);
            root.addView(wv);

            sheet.setOnDismissListener(d2 -> {
                try {
                    wv.stopLoading();
                    wv.loadUrl("about:blank");
                    wv.removeAllViews();
                    wv.destroy();
                } catch (Throwable ignored) {}
            });
            sheet.setContentView(root);
            sheet.getBehavior().setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
            sheet.getBehavior().setSkipCollapsed(true);
            sheet.show();
        } catch (Throwable ignored) {
            Toast.makeText(ctx, Lang.t(ctx, "Preview unavailable", "Preview tidak tersedia"), Toast.LENGTH_SHORT).show();
        }
    }

    private void copyText(Context ctx, String text, String toastMsg) {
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

    private CharSequence formatMarkdown(Context ctx, String input) {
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

        Matcher linkM = LINK_PATTERN.matcher(sb.toString());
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

        Matcher bareM = BARE_URL_PATTERN.matcher(sb.toString());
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

        Matcher bold = BOLD_PATTERN.matcher(sb.toString());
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

        Matcher italic = ITALIC_PATTERN.matcher(sb.toString());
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

        Matcher code = CODE_PATTERN.matcher(sb.toString());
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

    public void removeLastAssistantIfPresent() {
        if (!messages.isEmpty() && !messages.get(messages.size() - 1).isUser) {
            int idx = messages.size() - 1;
            messages.remove(idx);
            notifyItemRemoved(idx);
        }
    }

    public void clearMessages() {
        stopVoiceNotePlayback();
        typingVisible = false;
        liveExpanded = false;
        liveSteps.clear();
        messages.clear();
        lastAnimatedPos = -1;
        notifyDataSetChanged();
    }

    public int addMessage(String text, boolean isUser) {
        return addMessage(text, isUser, "", "");
    }

    public int addMessage(String text, boolean isUser, String trace) {
        return addMessage(text, isUser, trace, "");
    }

    public int addMessage(String text, boolean isUser, String trace, String fileOut) {
        messages.add(new ChatMessage(text, isUser, trace, fileOut));
        int pos = messages.size() - 1;
        notifyItemInserted(pos);
        return pos;
    }

    public void updateMessageAt(int index, String text) {
        if (index >= 0 && index < messages.size()) {
            messages.get(index).text = text != null ? text : "";
            notifyItemChanged(index, "stream");
        }
    }

    public void setMessageMetrics(int index, String metrics) {
        if (index >= 0 && index < messages.size()) {
            messages.get(index).metrics = metrics != null ? metrics : "";
            notifyItemChanged(index);
        }
    }

    public void setMessageStreaming(int index, boolean streaming) {
        if (index >= 0 && index < messages.size()) {
            messages.get(index).streaming = streaming;
            notifyItemChanged(index);
        }
    }

    public void finalizeStreamedMessage(int index, String text, String trace, String fileOut, String metrics) {
        if (index >= 0 && index < messages.size()) {
            ChatMessage m = messages.get(index);
            m.text = text != null ? text : "";
            m.trace = trace != null ? trace : "";
            m.fileOut = fileOut != null ? fileOut : "";
            m.metrics = metrics != null ? metrics : "";
            m.streaming = false;
            m.cachedSource = null;
            m.cachedSegments = null;
            m.cachedPlainMarkdown = null;
            notifyItemChanged(index);
        }
    }

    public void removeMessageAt(int index) {
        if (index >= 0 && index < messages.size()) {
            messages.remove(index);
            notifyItemRemoved(index);
            notifyItemRangeChanged(index, Math.max(0, messages.size() - index));
        }
    }

    private static CharSequence highlightCodeSyntax(Context ctx, String code) {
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
        applyCodeSpan(sb, CODE_KW_PATTERN, kwColor);
        applyCodeSpan(sb, CODE_TYPE_PATTERN, tyColor);
        applyCodeSpan(sb, CODE_NUM_PATTERN, numColor);
        applyCodeSpan(sb, CODE_ANN_PATTERN, annColor);
        Matcher sc = CODE_STR_COMMENT_PATTERN.matcher(sb);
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

    private static void applyCodeSpan(android.text.SpannableStringBuilder sb, Pattern pat, int color) {
        Matcher m = pat.matcher(sb);
        while (m.find()) {
            sb.setSpan(new android.text.style.ForegroundColorSpan(color), m.start(), m.end(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    public void setTypingStatus(String status) {
        String clean = shortenStepLabel((status != null && !status.trim().isEmpty()) ? status.trim() : Lang.t("Understanding message...", "Memahami pesan..."));
        typingText = clean;
        if (liveSteps.isEmpty() || !liveSteps.get(liveSteps.size() - 1).equals(clean)) {
            liveSteps.add(clean);
        }
        if (liveSteps.size() == 1) {
            liveExpanded = false;
        }
        if (typingVisible) notifyItemChanged(messages.size());
    }

    public void resetLiveSteps() {
        liveSteps.clear();
        liveExpanded = false;
    }

    public void showTyping() {
        if (!typingVisible) {
            typingVisible = true;
            notifyItemInserted(messages.size());
        }
    }

    public void hideTyping() {
        if (typingVisible) {
            typingVisible = false;
            notifyItemRemoved(messages.size());
        }
    }

    @Override
    public void onDetachedFromRecyclerView(@NonNull RecyclerView recyclerView) {
        stopVoiceNotePlayback();
        super.onDetachedFromRecyclerView(recyclerView);
    }

    @Override
    public int getItemCount() {
        return messages.size() + (typingVisible ? 1 : 0);
    }

    private String bindUserFileCards(Context ctx, LinearLayout container, String raw, Holder holder) {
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
            boolean isPlaying = fpath.equals(playingVnPath) && vnPlayer != null;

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
                if (fpath.equals(playingVnPath) && vnPlayer != null) {
                    stopVoiceNotePlayback();
                    return;
                }
                stopVoiceNotePlayback();
                android.media.MediaPlayer mp = null;
                try {
                    mp = new android.media.MediaPlayer();
                    mp.setDataSource(fpath);
                    int curPos = holder.getBindingAdapterPosition();
                    vnPlayer = mp;
                    playingVnPath = fpath;
                    playingVnPosition = curPos;
                    if (curPos >= 0 && curPos < messages.size()) notifyItemChanged(curPos);
                    mp.setOnPreparedListener(m2 -> {
                        if (vnPlayer == m2) {
                            try { m2.start(); } catch (Throwable ignored) { stopVoiceNotePlayback(); }
                        } else {
                            try { m2.release(); } catch (Throwable ignored) {}
                        }
                    });
                    mp.setOnCompletionListener(m2 -> {
                        if (vnPlayer == m2) {
                            stopVoiceNotePlayback();
                        } else {
                            try { m2.release(); } catch (Throwable ignored) {}
                        }
                    });
                    mp.setOnErrorListener((m2, what, extra) -> {
                        if (vnPlayer == m2) {
                            stopVoiceNotePlayback();
                            Toast.makeText(ctx, Lang.t(ctx, "Failed to play Voice Note", "Gagal memutar Voice Note"), Toast.LENGTH_SHORT).show();
                        } else {
                            try { m2.release(); } catch (Throwable ignored) {}
                        }
                        return true;
                    });
                    mp.prepareAsync();
                } catch (Throwable ex) {
                    if (mp != null && vnPlayer != mp) {
                        try { mp.release(); } catch (Throwable ignored) {}
                    }
                    stopVoiceNotePlayback();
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
                FAVICON_EXEC.execute(() -> {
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
                card.setOnClickListener(v -> copyText(ctx, fname, Lang.t(ctx, "Filename copied", "Nama file disalin")));
                fileRow.addView(card);
            }
            hsv.addView(fileRow);
            container.addView(hsv);
        }
        return rest.toString().trim();
    }

    private void populateSourcePills(Context ctx, View scroll, LinearLayout row, String raw) {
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

    static class Holder extends RecyclerView.ViewHolder {
        final TextView chatText, aiText, aiTraceTitle, aiTraceText, aiFileName, aiFileBadge, aiMetricsBadge;
        final TextView btnSaveAiFile, btnShareAiFile, typingLabel, btnUserCopy, btnUserEdit, btnUserDelete;
        final View aiTraceChevron, typingChevron;
        final ImageButton btnSpeakAi, btnCopyAi, btnShareAi, btnRegenAi, btnDeleteAi;
        final LinearLayout userRow, userFileContainer, aiRow, aiCodeContainer, typingIndicator, aiTraceStepsContainer, typingStepsContainer, aiSourcesRow;
        final View aiSourcesScroll;
        final View aiTraceCard, aiTraceHeader, aiTraceBody, aiFileCard, typingHeader;
        final MiniTermonLogoView typingLogoAnim;

        Holder(View itemView) {
            super(itemView);
            userRow = itemView.findViewById(R.id.userRow);
            userFileContainer = itemView.findViewById(R.id.userFileContainer);
            chatText = itemView.findViewById(R.id.chatText);
            aiText = itemView.findViewById(R.id.aiText);
            aiTraceCard = itemView.findViewById(R.id.aiTraceCard);
            aiTraceHeader = itemView.findViewById(R.id.aiTraceHeader);
            aiTraceBody = itemView.findViewById(R.id.aiTraceBody);
            aiTraceStepsContainer = itemView.findViewById(R.id.aiTraceStepsContainer);
            aiTraceTitle = itemView.findViewById(R.id.aiTraceTitle);
            aiTraceChevron = itemView.findViewById(R.id.aiTraceChevron);
            aiTraceText = itemView.findViewById(R.id.aiTraceText);
            aiFileBadge = itemView.findViewById(R.id.aiFileBadge);
            aiCodeContainer = itemView.findViewById(R.id.aiCodeContainer);
            aiFileCard = itemView.findViewById(R.id.aiFileCard);
            aiFileName = itemView.findViewById(R.id.aiFileName);
            btnSaveAiFile = itemView.findViewById(R.id.btnSaveAiFile);
            btnShareAiFile = itemView.findViewById(R.id.btnShareAiFile);
            btnSpeakAi = itemView.findViewById(R.id.btnSpeakAi);
            btnCopyAi = itemView.findViewById(R.id.btnCopyAi);
            btnShareAi = itemView.findViewById(R.id.btnShareAi);
            btnRegenAi = itemView.findViewById(R.id.btnRegenAi);
            btnDeleteAi = itemView.findViewById(R.id.btnDeleteAi);
            aiMetricsBadge = itemView.findViewById(R.id.aiMetricsBadge);
            btnUserCopy = itemView.findViewById(R.id.btnUserCopy);
            btnUserEdit = itemView.findViewById(R.id.btnUserEdit);
            btnUserDelete = itemView.findViewById(R.id.btnUserDelete);
            AnimationHelper.attachPressScale(btnCopyAi);
            AnimationHelper.attachPressScale(btnShareAi);
            AnimationHelper.attachPressScale(btnRegenAi);
            AnimationHelper.attachPressScale(btnSpeakAi);
            AnimationHelper.attachPressScale(btnDeleteAi);
            AnimationHelper.attachPressScale(btnSaveAiFile);
            AnimationHelper.attachPressScale(btnShareAiFile);
            aiRow = itemView.findViewById(R.id.aiRow);
            aiSourcesScroll = itemView.findViewById(R.id.aiSourcesScroll);
            aiSourcesRow = itemView.findViewById(R.id.aiSourcesRow);
            typingIndicator = itemView.findViewById(R.id.typingIndicator);
            typingHeader = itemView.findViewById(R.id.typingHeader);
            typingStepsContainer = itemView.findViewById(R.id.typingStepsContainer);
            typingChevron = itemView.findViewById(R.id.typingChevron);
            typingLogoAnim = itemView.findViewById(R.id.typingLogoAnim);
            typingLabel = itemView.findViewById(R.id.typingLabel);
        }
    }

    private String stripMarkdownImages(String raw) {
        if (raw == null || !raw.contains("![")) return raw != null ? raw : "";
        return raw.replaceAll("!\\[[^\\]]*\\]\\([^)\\s]+\\)", "").replaceAll("\\n{3,}", "\n\n").trim();
    }

    private void renderInlineSandboxImages(Context ctx, Holder holder, String raw) {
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
        FAVICON_EXEC.execute(() -> {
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


    private static final android.util.LruCache<String, android.graphics.Bitmap> INLINE_BMP_CACHE =
        new android.util.LruCache<>(6);

    private static boolean isInsideDir(java.io.File baseDir, java.io.File candidate) {
        if (baseDir == null || candidate == null) return false;
        try {
            String base = baseDir.getCanonicalPath();
            String target = candidate.getCanonicalPath();
            return target.startsWith(base + java.io.File.separator);
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public void onViewDetachedFromWindow(@NonNull Holder holder) {
        if (holder.typingLogoAnim != null) holder.typingLogoAnim.stopLoop();
        if (holder.typingLabel != null && holder.typingLabel.getTag() instanceof android.animation.ObjectAnimator) {
            ((android.animation.ObjectAnimator) holder.typingLabel.getTag()).cancel();
            holder.typingLabel.setTag(null);
            holder.typingLabel.setAlpha(1f);
        }
        super.onViewDetachedFromWindow(holder);
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        if (holder.typingLogoAnim != null) holder.typingLogoAnim.stopLoop();
        if (holder.typingLabel != null && holder.typingLabel.getTag() instanceof android.animation.ObjectAnimator) {
            ((android.animation.ObjectAnimator) holder.typingLabel.getTag()).cancel();
            holder.typingLabel.setTag(null);
            holder.typingLabel.setAlpha(1f);
        }
        super.onViewRecycled(holder);
        if (holder.userFileContainer != null) holder.userFileContainer.removeAllViews();
        if (holder.aiCodeContainer != null) { holder.aiCodeContainer.setTag(null); holder.aiCodeContainer.removeAllViews(); }
        if (holder.aiTraceStepsContainer != null) holder.aiTraceStepsContainer.removeAllViews();
        if (holder.aiSourcesRow != null) holder.aiSourcesRow.removeAllViews();
    }

    private static final class SafeLinkSpan extends ClickableSpan {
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

    private interface BitmapCallback {
        void onLoaded(android.graphics.Bitmap bmp);
    }

    private static void loadSampledBitmapAsync(ImageView iv, final String path, final int reqW, final int reqH, final BitmapCallback cb) {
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
        FAVICON_EXEC.execute(() -> {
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

    private static android.graphics.Bitmap decodeSampledBitmap(String path, int reqW, int reqH) {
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
