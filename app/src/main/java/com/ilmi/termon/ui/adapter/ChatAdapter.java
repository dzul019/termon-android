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
    private final ChatMarkdownRenderer markdownRenderer = new ChatMarkdownRenderer(this);
    private final ChatMediaBinder mediaBinder = new ChatMediaBinder(this);
    public interface OnUserEditListener {
        void onEditUserMessage(int position, String oldText);
    }

    OnUserEditListener userEditListener;

    public void setOnUserEditListener(OnUserEditListener l) {
        this.userEditListener = l;
    }

    public void trimFrom(int position) {
        if (position < 0 || position >= messages.size()) return;
        if (speakingPosition >= position) speakingPosition = -1;
        if (playingVnPosition >= position) stopVoiceNotePlayback();
        while (messages.size() > position) {
            messages.remove(messages.size() - 1);
        }
        if (lastAnimatedPos >= position) lastAnimatedPos = position - 1;
        notifyDataSetChanged();
    }

    public interface MessageActionListener {
        void onRegenerate();
        void onSaveAiFile(String fileName);
        void onShareAiFile(String fileName);
        void onSpeak(int position, String text);
        void onOpenVoicePicker();
        default void onDeleteMessage(int position) {}
        default boolean onSubmitInteractive(String replyText) { return false; }
    }

    final ArrayList<ChatMessage> messages = new ArrayList<>();
    final ArrayList<String> liveSteps = new ArrayList<>();
    final ArrayList<String> liveThoughts = new ArrayList<>();
    String liveStreamingThought = "";
    static final int TYPE_MESSAGE = 0;
    static final int TYPE_TYPING = 1;
    static final Pattern FENCE_PATTERN = Pattern.compile("```([a-zA-Z0-9_+-]*)\\n([\\s\\S]*?)```");
    static final Pattern LINK_PATTERN = Pattern.compile("\\[([^\\]]+)\\]\\((https?://[^)\\s]+)\\)");
    static final Pattern BARE_URL_PATTERN = Pattern.compile("(?<!\\()https?://[^\\s<>\\[\\]()\"\']+");
    static final Pattern BOLD_PATTERN = Pattern.compile("\\*\\*(.+?)\\*\\*");
    static final Pattern ITALIC_PATTERN = Pattern.compile("(?<!\\*)\\*([^*\\n]+)\\*(?!\\*)");
    static final Pattern CODE_PATTERN = Pattern.compile("`([^`]+)`");
    static final Interpolator EASE_OUT = new PathInterpolator(0.22f, 1.00f, 0.36f, 1.00f);
    static final Pattern CODE_KW_PATTERN = Pattern.compile("\\b(public|private|protected|static|final|class|interface|extends|implements|return|void|new|if|else|for|while|switch|case|break|continue|try|catch|finally|throw|import|package|def|async|await|const|let|var|function|true|false|null|None|True|False|val|fun|object)\\b");
    static final Pattern CODE_TYPE_PATTERN = Pattern.compile("\\b(String|Integer|Boolean|Float|Double|List|Map|Set|View|Context|Intent|Bundle|JSONObject|JSONArray|int|long|float|double|boolean|char|byte)\\b");
    static final Pattern CODE_STR_COMMENT_PATTERN = Pattern.compile("\"([^\"\\\\]|\\\\.)*\"|'([^'\\\\]|\\\\.)*'|(?:\\u002f\\u002f[^\\n]*)|(?:\\u002f\\*[\\s\\S]*?\\*\\u002f)|(?:#[^\\n]*)");
    static final Pattern CODE_NUM_PATTERN = Pattern.compile("\\b\\d+(\\.\\d+)?[fFlL]?\\b");
    static final Pattern CODE_ANN_PATTERN = Pattern.compile("@[A-Za-z_][A-Za-z0-9_]*");

    boolean typingVisible = false;
    boolean liveExpanded = false;
    String typingText = Lang.t("Understanding message...", "Memahami pesan...");
    MessageActionListener actionListener;
    int speakingPosition = -1;
    private int liveStepsVersion = 0;
    int lastAnimatedPos = -1;
    android.media.MediaPlayer vnPlayer = null;
    String playingVnPath = "";
    int playingVnPosition = -1;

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
        if (payloads != null && payloads.contains("typing") && getItemViewType(position) == TYPE_TYPING) {
            Context ctx = holder.itemView.getContext();
            if (holder.typingLabel != null) {
                String disp = shortenStepLabel(typingText);
                CharSequence prev = holder.typingLabel.getText();
                if (prev == null || !prev.toString().equals(disp)) {
                    holder.typingLabel.setText(disp);
                }
            }
            bindLiveTypingBody(ctx, holder);
            if (holder.typingChevron != null) {
                holder.typingChevron.animate().cancel();
                holder.typingChevron.setRotation(liveExpanded ? 90f : 0f);
            }
            return;
        }
        if (payloads != null && payloads.contains("stream") && position >= 0 && position < messages.size()) {
            ChatMessage msg = messages.get(position);
            if (!msg.isUser && holder.aiText != null) {
                Context ctx = holder.itemView.getContext();
                String cleaned = InteractiveCardRenderer.stripBlocks(stripMarkdownImages(msg.text), msg.streaming);
                String withCursor = (msg.streaming && !cleaned.isEmpty()) ? (cleaned + " ▍") : cleaned;
                if (holder.aiCodeContainer != null) {
                    holder.aiCodeContainer.setTag(null);
                    holder.aiCodeContainer.setTag(R.id.aiCodeContainer, null);
                    holder.aiCodeContainer.removeAllViews();
                    holder.aiCodeContainer.setVisibility(View.GONE);
                }
                holder.aiText.setVisibility(withCursor.isEmpty() ? View.GONE : View.VISIBLE);
                holder.aiText.setText(formatMarkdown(ctx, withCursor));
                holder.aiText.setMovementMethod(LinkMovementMethod.getInstance());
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
        if (holder.typingIndicator != null) {
            holder.typingIndicator.animate().cancel();
            holder.typingIndicator.setAlpha(1f);
            holder.typingIndicator.setTranslationY(0f);
        }
        if (holder.btnCopyAi != null && holder.btnCopyAi.getParent() instanceof View) {
            View actionRow = (View) holder.btnCopyAi.getParent();
            actionRow.animate().cancel();
            actionRow.setAlpha(1f);
            actionRow.setTranslationY(0f);
        }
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
            bindLiveTypingBody(ctx, holder);
            if (holder.typingChevron != null) {
                holder.typingChevron.setRotation(liveExpanded ? 90f : 0f);
            }
            if (holder.typingHeader != null) {
                holder.typingHeader.setOnClickListener(v -> toggleLiveExpand(ctx, holder));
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
                    final List<String> thoughtList = new ArrayList<>();
                    final List<String> toolList = new ArrayList<>();
                    for (String rs : rawSteps) {
                        String cleanStep = rs.trim();
                        if (cleanStep.isEmpty()) continue;
                        if (cleanStep.startsWith("Berpikir:")) {
                            String body = cleanStep.substring(9).trim();
                            if (!body.isEmpty()) thoughtList.add(body);
                        } else {
                            toolList.add(shortenStepLabel(cleanStep));
                        }
                    }
                    String baseTitle = msg.streaming ? Lang.t(ctx, "Thinking", "Berpikir") : Lang.t(ctx, "Done", "Selesai");
                    if (!toolList.isEmpty()) {
                        holder.aiTraceTitle.setText(baseTitle + " · " + toolList.size() + " " + Lang.t(ctx, "tools", "tool"));
                    } else {
                        holder.aiTraceTitle.setText(baseTitle);
                    }
                    if (holder.aiTraceStepsContainer != null) {
                        populateSeparatedTrace(ctx, holder.aiTraceStepsContainer, thoughtList, toolList);
                    }
                    View bodyTarget = holder.aiTraceBody != null ? holder.aiTraceBody : holder.aiTraceStepsContainer;
                    if (bodyTarget != null) bodyTarget.setVisibility(View.GONE);
                    TextView tracePreview = null;
                    if (holder.aiTraceCard instanceof ViewGroup) {
                        ViewGroup cardVg = (ViewGroup) holder.aiTraceCard;
                        View existingPrev = cardVg.findViewWithTag("termon_trace_preview");
                        if (existingPrev instanceof TextView) {
                            tracePreview = (TextView) existingPrev;
                        } else {
                            float dPrev = ctx.getResources().getDisplayMetrics().density;
                            tracePreview = new TextView(ctx);
                            tracePreview.setTag("termon_trace_preview");
                            tracePreview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                            tracePreview.setMaxLines(6);
                            tracePreview.setEllipsize(android.text.TextUtils.TruncateAt.END);
                            tracePreview.setLineSpacing(0f, 1.32f);
                            tracePreview.setTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
                            tracePreview.setPadding(Math.round(4 * dPrev), Math.round(4 * dPrev), Math.round(6 * dPrev), Math.round(2 * dPrev));
                            int insertIdx = holder.aiTraceHeader != null ? (cardVg.indexOfChild(holder.aiTraceHeader) + 1) : 1;
                            if (insertIdx < 0 || insertIdx > cardVg.getChildCount()) insertIdx = cardVg.getChildCount();
                            cardVg.addView(tracePreview, insertIdx);
                        }
                        tracePreview.setText("");
                        tracePreview.setVisibility(View.GONE);
                    }
                    final TextView finalPreview = tracePreview;
                    if (holder.aiTraceChevron != null) holder.aiTraceChevron.setRotation(0f);
                    holder.aiTraceCard.setTag(Boolean.FALSE);
                    View clickTarget = holder.aiTraceHeader != null ? holder.aiTraceHeader : holder.aiTraceCard;
                    View.OnClickListener toggleTraceClick = v -> {
                        boolean exp = Boolean.TRUE.equals(holder.aiTraceCard.getTag());
                        holder.aiTraceCard.setTag(!exp);
                        if (holder.aiTraceChevron != null) {
                            if (AnimationHelper.animationsEnabled()) {
                                holder.aiTraceChevron.animate().rotation(!exp ? 90f : 0f).setDuration(180L).start();
                            } else {
                                holder.aiTraceChevron.setRotation(!exp ? 90f : 0f);
                            }
                        }
                        if (finalPreview != null) {
                            finalPreview.setVisibility(View.GONE);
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
                    };
                    clickTarget.setOnClickListener(toggleTraceClick);
                    if (finalPreview != null) finalPreview.setOnClickListener(toggleTraceClick);
                } else {
                    holder.aiTraceCard.setVisibility(View.GONE);
                }
            }

            String displayMsg = InteractiveCardRenderer.stripBlocks(stripMarkdownImages(msg.text), msg.streaming);
            if (msg.streaming && !displayMsg.isEmpty()) displayMsg = displayMsg + " ▍";
            bindRichResponse(ctx, holder, msg, displayMsg);
            if (!msg.streaming && InteractiveCardRenderer.hasBlocks(msg.text)) {
                InteractiveCardRenderer.render(ctx, holder.aiCodeContainer, msg.text, replyText -> {
                    return actionListener != null && actionListener.onSubmitInteractive(replyText);
                });
            }
            renderInlineSandboxImages(ctx, holder, msg.text);
            populateSourcePills(ctx, holder.aiSourcesScroll, holder.aiSourcesRow, msg.text);

            if (holder.aiCodeContainer != null) {
                holder.aiCodeContainer.setTag(R.id.aiCodeContainer, null);
            }
            if (holder.aiFileCard != null) {
                if (!msg.fileOut.isEmpty()) {
                    holder.aiFileCard.setVisibility(View.VISIBLE);
                    String lowFile = msg.fileOut.toLowerCase(java.util.Locale.ROOT);
                    if ((lowFile.endsWith(".png") || lowFile.endsWith(".jpg") || lowFile.endsWith(".jpeg") || lowFile.endsWith(".webp")) && holder.aiCodeContainer != null) {
                        final Context appCtx = ctx.getApplicationContext();
                        final String fileOutName = msg.fileOut;
                        final Object fileBindToken = new Object();
                        holder.aiCodeContainer.setTag(R.id.aiCodeContainer, fileBindToken);
                        final java.lang.ref.WeakReference<LinearLayout> containerRef = new java.lang.ref.WeakReference<>(holder.aiCodeContainer);
                        FAVICON_EXEC.execute(() -> {
                            java.io.File imgF = new com.ilmi.termon.agent.AISandboxTerminal(appCtx).findSessionFile(fileOutName);
                            if (imgF == null || !imgF.exists()) return;
                            final android.graphics.Bitmap bmp = ChatMediaBinder.decodeSampledBitmap(imgF.getAbsolutePath(), 640, 640);
                            if (bmp == null || bmp.isRecycled()) return;
                            LinearLayout container = containerRef.get();
                            if (container == null) return;
                            container.post(() -> {
                                LinearLayout targetContainer = containerRef.get();
                                if (targetContainer == null || targetContainer.getTag(R.id.aiCodeContainer) != fileBindToken || bmp.isRecycled()) return;
                                Context uiCtx = targetContainer.getContext();
                                float d = uiCtx.getResources().getDisplayMetrics().density;
                                targetContainer.setVisibility(View.VISIBLE);
                                ImageView iv = new ImageView(uiCtx);
                                iv.setAdjustViewBounds(true);
                                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                                ilp.topMargin = Math.round(6 * d);
                                ilp.bottomMargin = Math.round(6 * d);
                                iv.setLayoutParams(ilp);
                                iv.setImageBitmap(bmp);
                                targetContainer.addView(iv);
                            });
                        });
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
                    if (p < 0 || p >= messages.size() || actionListener == null) return;
                    ChatMessage cur = messages.get(p);
                    String latestClean = InteractiveCardRenderer.stripBlocks(cur.text, cur.streaming);
                    if (!latestClean.isEmpty()) actionListener.onSpeak(p, latestClean);
                });
                holder.btnSpeakAi.setOnLongClickListener(v -> {
                    if (actionListener != null) actionListener.onOpenVoicePicker();
                    return true;
                });
            }
            holder.btnCopyAi.setOnClickListener(v -> {
                int p = holder.getBindingAdapterPosition();
                ChatMessage cur = (p >= 0 && p < messages.size()) ? messages.get(p) : msg;
                String latestClean = InteractiveCardRenderer.stripBlocks(cur.text, cur.streaming);
                if (latestClean.isEmpty()) {
                    Toast.makeText(ctx, Lang.t(ctx, "No text to copy", "Tidak ada teks untuk disalin"), Toast.LENGTH_SHORT).show();
                    return;
                }
                copyText(ctx, latestClean, Lang.t(ctx, "Text copied", "Teks disalin"));
            });
            holder.btnShareAi.setOnClickListener(v -> {
                int p = holder.getBindingAdapterPosition();
                ChatMessage cur = (p >= 0 && p < messages.size()) ? messages.get(p) : msg;
                String latestClean = InteractiveCardRenderer.stripBlocks(cur.text, cur.streaming);
                if (latestClean.isEmpty()) {
                    Toast.makeText(ctx, Lang.t(ctx, "No text to share", "Tidak ada teks untuk dibagikan"), Toast.LENGTH_SHORT).show();
                    return;
                }
                String shareText = latestClean.length() > 200_000 ? latestClean.substring(0, 200_000) : latestClean;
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

    static final android.util.LruCache<String, android.graphics.Bitmap> FAVICON_CACHE =
        new android.util.LruCache<>(24);
    static final java.util.concurrent.ExecutorService FAVICON_EXEC =
        java.util.concurrent.Executors.newFixedThreadPool(3);

    String shortenStepLabel(String raw) {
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

    int pickStepIcon(String stepText) {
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

    void populateSeparatedTrace(Context ctx, LinearLayout container, List<String> thoughts, List<String> tools) {
        populateSeparatedTrace(ctx, container, thoughts, tools, false);
    }

    void populateSeparatedTrace(Context ctx, LinearLayout container, List<String> thoughts, List<String> tools, boolean isLive) {
        container.removeAllViews();
        float d = ctx.getResources().getDisplayMetrics().density;
        if (thoughts != null && !thoughts.isEmpty()) {
            TextView thLabel = new TextView(ctx);
            thLabel.setText(Lang.t(ctx, "THOUGHTS", "PIKIRAN"));
            thLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            thLabel.setTypeface(null, Typeface.BOLD);
            thLabel.setLetterSpacing(0.08f);
            thLabel.setTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
            thLabel.setPadding(0, Math.round(4 * d), 0, Math.round(6 * d));
            container.addView(thLabel);

            LinearLayout thWrap = new LinearLayout(ctx);
            thWrap.setOrientation(LinearLayout.VERTICAL);
            android.graphics.drawable.GradientDrawable thBg = new android.graphics.drawable.GradientDrawable();
            thBg.setCornerRadius(10f * d);
            thBg.setColor(ContextCompat.getColor(ctx, R.color.card2));
            thWrap.setBackground(thBg);
            thWrap.setPadding(Math.round(12 * d), Math.round(10 * d), Math.round(12 * d), Math.round(10 * d));
            StringBuilder fullTh = new StringBuilder();
            for (int i = 0; i < thoughts.size(); i++) {
                if (i > 0) fullTh.append("\n\n");
                fullTh.append(thoughts.get(i));
            }
            TextView thBody = new TextView(ctx);
            thBody.setTag("termon_live_thought_body");
            thBody.setText(fullTh.toString());
            thBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            thBody.setLineSpacing(0f, 1.35f);
            thBody.setTextIsSelectable(!isLive);
            thBody.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary));
            thWrap.addView(thBody);
            container.addView(thWrap);
        }
        if (tools != null && !tools.isEmpty()) {
            if (thoughts != null && !thoughts.isEmpty()) {
                View div = new View(ctx);
                div.setBackgroundColor(ContextCompat.getColor(ctx, R.color.stroke));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(1 * d)));
                dlp.topMargin = Math.round(10 * d);
                dlp.bottomMargin = Math.round(8 * d);
                div.setLayoutParams(dlp);
                container.addView(div);
            }
            TextView tlLabel = new TextView(ctx);
            tlLabel.setText(Lang.t(ctx, "TOOLS USED (" + tools.size() + ")", "TOOL DIGUNAKAN (" + tools.size() + ")"));
            tlLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            tlLabel.setTypeface(null, Typeface.BOLD);
            tlLabel.setLetterSpacing(0.08f);
            tlLabel.setTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
            tlLabel.setPadding(0, Math.round(2 * d), 0, Math.round(8 * d));
            container.addView(tlLabel);

            LinearLayout tlContainer = new LinearLayout(ctx);
            tlContainer.setOrientation(LinearLayout.VERTICAL);
            populateTimeline(ctx, tlContainer, tools);
            container.addView(tlContainer);
        }
    }

    void populateTimeline(Context ctx, LinearLayout container, List<String> steps) {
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
            iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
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

    static List<String[]> parseCodeFenceSegments(String raw) { return ChatMarkdownRenderer.parseCodeFenceSegments(raw); }
    void bindRichResponse(Context ctx, Holder holder, ChatMessage msg, String raw) { markdownRenderer.bindRichResponse(ctx, holder, msg, raw); }
    void copyText(Context ctx, String text, String toastMsg) { markdownRenderer.copyText(ctx, text, toastMsg); }
    CharSequence formatMarkdown(Context ctx, String input) { return markdownRenderer.formatMarkdown(ctx, input); }
    void populateSourcePills(Context ctx, View scroll, LinearLayout row, String raw) { markdownRenderer.populateSourcePills(ctx, scroll, row, raw); }
    public void removeLastAssistantIfPresent() {
        if (!messages.isEmpty() && !messages.get(messages.size() - 1).isUser) {
            int idx = messages.size() - 1;
            if (speakingPosition == idx) speakingPosition = -1;
            if (playingVnPosition == idx) stopVoiceNotePlayback();
            messages.remove(idx);
            if (lastAnimatedPos >= idx) lastAnimatedPos = idx - 1;
            notifyItemRemoved(idx);
            if (idx - 1 >= 0) notifyItemChanged(idx - 1);
        }
    }

    public void clearMessages() {
        stopVoiceNotePlayback();
        speakingPosition = -1;
        typingVisible = false;
        liveExpanded = false;
        liveSteps.clear();
        liveStepsVersion++;
        liveThoughts.clear();
        liveStreamingThought = "";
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
        if (pos - 1 >= 0) notifyItemChanged(pos - 1);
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
            if (speakingPosition == index) speakingPosition = -1;
            else if (speakingPosition > index) speakingPosition--;
            if (playingVnPosition == index) stopVoiceNotePlayback();
            else if (playingVnPosition > index) playingVnPosition--;
            messages.remove(index);
            if (lastAnimatedPos >= messages.size()) lastAnimatedPos = messages.size() - 1;
            notifyItemRemoved(index);
            notifyItemRangeChanged(index, Math.max(0, messages.size() - index));
        }
    }

    public void setTypingHeaderOnly(String status) {
        String clean = shortenStepLabel((status != null && !status.trim().isEmpty()) ? status.trim() : Lang.t("Processing...", "Memproses..."));
        typingText = clean;
        if (typingVisible) notifyItemChanged(messages.size(), "typing");
    }

    static boolean isGenericStatusOnly(String text) {
        if (text == null) return true;
        String low = text.trim().toLowerCase();
        return low.isEmpty()
            || low.startsWith("memahami pesan")
            || low.startsWith("understanding message")
            || low.startsWith("menyusun langkah")
            || low.startsWith("menyusun rencana")
            || low.startsWith("menyusun jawaban")
            || low.startsWith("menulis kode & perintah")
            || low.startsWith("berpikir")
            || low.startsWith("thinking");
    }

    public void setTypingStatus(String status) {
        String clean = shortenStepLabel((status != null && !status.trim().isEmpty()) ? status.trim() : Lang.t("Understanding message...", "Memahami pesan..."));
        typingText = clean;
        if (!isGenericStatusOnly(clean) && (liveSteps.isEmpty() || !liveSteps.get(liveSteps.size() - 1).equals(clean))) {
            while (liveSteps.size() >= 60) liveSteps.remove(0);
            liveSteps.add(clean);
            liveStepsVersion++;
        }
        if (typingVisible) notifyItemChanged(messages.size(), "typing");
    }

    public void setLiveThought(String thought) {
        if (thought == null) return;
        String clean = thought.trim();
        if (clean.isEmpty()) return;
        liveStreamingThought = clean;
        typingText = Lang.t("Thinking...", "Berpikir...");
        if (typingVisible) notifyItemChanged(messages.size(), "typing");
    }

    public void commitLiveThought(String thought) {
        String clean = thought != null ? thought.trim() : "";
        if (!clean.isEmpty()) {
            if (liveThoughts.isEmpty() || !liveThoughts.get(liveThoughts.size() - 1).equals(clean)) {
                while (liveThoughts.size() >= 60) liveThoughts.remove(0);
                liveThoughts.add(clean);
            }
        }
        liveStreamingThought = "";
        if (typingVisible) notifyItemChanged(messages.size(), "typing");
    }

    public boolean isLiveExpanded() {
        return liveExpanded;
    }

    void toggleLiveExpand(Context ctx, Holder holder) {
        liveExpanded = !liveExpanded;
        if (holder.typingChevron != null) {
            holder.typingChevron.animate().cancel();
            if (AnimationHelper.animationsEnabled()) {
                holder.typingChevron.animate().rotation(liveExpanded ? 90f : 0f).setDuration(180L).start();
            } else {
                holder.typingChevron.setRotation(liveExpanded ? 90f : 0f);
            }
        }
        bindLiveTypingBody(ctx, holder);
    }

    void bindLiveTypingBody(Context ctx, Holder holder) {
        List<String> combinedThoughts = new ArrayList<>(liveThoughts);
        if (liveStreamingThought != null && !liveStreamingThought.isEmpty()) {
            if (combinedThoughts.isEmpty() || !combinedThoughts.get(combinedThoughts.size() - 1).equals(liveStreamingThought)) {
                combinedThoughts.add(liveStreamingThought);
            }
        }
        TextView previewTv = null;
        if (holder.typingIndicator instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) holder.typingIndicator;
            View existing = vg.findViewWithTag("termon_typing_preview");
            if (existing instanceof TextView) {
                previewTv = (TextView) existing;
            } else {
                float d = ctx.getResources().getDisplayMetrics().density;
                previewTv = new TextView(ctx);
                previewTv.setTag("termon_typing_preview");
                previewTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                previewTv.setMaxLines(6);
                previewTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                previewTv.setLineSpacing(0f, 1.32f);
                previewTv.setTextColor(ContextCompat.getColor(ctx, R.color.text_tertiary));
                previewTv.setPadding(Math.round(2 * d), Math.round(2 * d), Math.round(6 * d), Math.round(4 * d));
                int idx = holder.typingHeader != null ? (vg.indexOfChild(holder.typingHeader) + 1) : 1;
                if (idx < 0 || idx > vg.getChildCount()) idx = vg.getChildCount();
                vg.addView(previewTv, idx);
            }
            previewTv.setContentDescription(Lang.t(ctx, "Tap to expand process details", "Ketuk untuk membuka detail proses"));
            previewTv.setOnClickListener(v -> toggleLiveExpand(ctx, holder));
        }
        boolean hasAny = !combinedThoughts.isEmpty() || !liveSteps.isEmpty();
        if (holder.typingChevron != null) {
            holder.typingChevron.setVisibility(hasAny ? View.VISIBLE : View.INVISIBLE);
        }
        if (liveExpanded && hasAny) {
            if (previewTv != null) previewTv.setVisibility(View.GONE);
            if (holder.typingStepsContainer != null) {
                View existingTh = holder.typingStepsContainer.findViewWithTag("termon_live_thought_body");
                boolean sameVersion = holder.typingStepsContainer.getTag() instanceof Integer
                    && ((Integer) holder.typingStepsContainer.getTag()).intValue() == liveStepsVersion;
                if (existingTh instanceof TextView && sameVersion && !combinedThoughts.isEmpty()) {
                    StringBuilder fullTh = new StringBuilder();
                    for (int i = 0; i < combinedThoughts.size(); i++) {
                        if (i > 0) fullTh.append("\n\n");
                        fullTh.append(combinedThoughts.get(i));
                    }
                    ((TextView) existingTh).setText(fullTh.toString());
                } else {
                    populateSeparatedTrace(ctx, holder.typingStepsContainer, combinedThoughts, liveSteps, true);
                    holder.typingStepsContainer.setTag(liveStepsVersion);
                }
                holder.typingStepsContainer.setVisibility(View.VISIBLE);
            }
        } else {
            if (holder.typingStepsContainer != null) {
                holder.typingStepsContainer.setVisibility(View.GONE);
            }
            if (previewTv != null) {
                if (!combinedThoughts.isEmpty()) {
                    String latest = combinedThoughts.get(combinedThoughts.size() - 1).replaceAll("\\n{3,}", "\n\n").trim();
                    previewTv.setText(latest);
                    previewTv.setVisibility(View.VISIBLE);
                } else if (!liveSteps.isEmpty()) {
                    previewTv.setText(liveSteps.get(liveSteps.size() - 1));
                    previewTv.setVisibility(View.VISIBLE);
                } else {
                    previewTv.setVisibility(View.GONE);
                }
            }
        }
    }

    public void resetLiveSteps() {
        liveSteps.clear();
        liveStepsVersion++;
        liveThoughts.clear();
        liveStreamingThought = "";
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

    String bindUserFileCards(Context ctx, LinearLayout container, String raw, Holder holder) { return mediaBinder.bindUserFileCards(ctx, container, raw, holder); }
    String stripMarkdownImages(String raw) { return mediaBinder.stripMarkdownImages(raw); }
    void renderInlineSandboxImages(Context ctx, Holder holder, String raw) { mediaBinder.renderInlineSandboxImages(ctx, holder, raw); }
    static boolean isInsideDir(java.io.File baseDir, java.io.File candidate) { return ChatMediaBinder.isInsideDir(baseDir, candidate); }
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
        if (holder.aiCodeContainer != null) { holder.aiCodeContainer.setTag(null); holder.aiCodeContainer.setTag(R.id.aiCodeContainer, null); holder.aiCodeContainer.removeAllViews(); }
        if (holder.aiTraceStepsContainer != null) holder.aiTraceStepsContainer.removeAllViews();
        if (holder.typingStepsContainer != null) { holder.typingStepsContainer.setTag(null); holder.typingStepsContainer.removeAllViews(); }
        if (holder.typingIndicator != null) { holder.typingIndicator.animate().cancel(); holder.typingIndicator.setAlpha(1f); holder.typingIndicator.setTranslationY(0f); }
        if (holder.btnCopyAi != null && holder.btnCopyAi.getParent() instanceof View) {
            View actionRow = (View) holder.btnCopyAi.getParent();
            actionRow.animate().cancel();
            actionRow.setAlpha(1f);
            actionRow.setTranslationY(0f);
        }
        if (holder.aiSourcesRow != null) holder.aiSourcesRow.removeAllViews();
    }

}
