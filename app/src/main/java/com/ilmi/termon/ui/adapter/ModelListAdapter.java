package com.ilmi.termon.ui.adapter;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.recyclerview.widget.RecyclerView;
import com.ilmi.termon.R;
import com.ilmi.termon.ui.AnimationHelper;
import com.ilmi.termon.utils.HapticFeedback;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public class ModelListAdapter extends RecyclerView.Adapter<ModelListAdapter.Holder> {
    public interface OnModelSelectedListener {
        void onModelSelected(String modelId);
    }

    private final List<String> items = new ArrayList<>();
    private String selectedModel = "";
    private boolean providerIsFree = false;
    private OnModelSelectedListener listener;

    public void setOnModelSelectedListener(OnModelSelectedListener l) {
        this.listener = l;
    }

    public void submitList(List<String> models, String currentSelected) {
        submitList(models, currentSelected, false);
    }

    public void submitList(List<String> models, String currentSelected, boolean providerIsFree) {
        items.clear();
        if (models != null) items.addAll(models);
        this.selectedModel = currentSelected != null ? currentSelected : "";
        this.providerIsFree = providerIsFree;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_model_row, parent, false);
        Holder holder = new Holder(v);
        AnimationHelper.attachPressScale(holder.root);
        return holder;
    }

    private static String formatDisplayName(String modelId) {
        if (modelId == null || modelId.isEmpty()) return "";
        String core = modelId;
        int slash = core.lastIndexOf('/');
        if (slash >= 0 && slash < core.length() - 1) {
            core = core.substring(slash + 1);
        }
        int colon = core.indexOf(':');
        if (colon > 0) {
            core = core.substring(0, colon);
        }
        String[] tokens = TOKEN_SPLIT_PAT.split(core);
        StringBuilder sb = new StringBuilder();
        for (String tok : tokens) {
            if (tok.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            String low = tok.toLowerCase(Locale.US);
            if ("gpt".equals(low) || "oss".equals(low) || "ai".equals(low) || "vl".equals(low) || "pro".equals(low)) {
                sb.append(low.equals("pro") ? "Pro" : tok.toUpperCase(Locale.US));
            } else if (tok.length() > 1 && Character.isLetter(tok.charAt(0))) {
                sb.append(Character.toUpperCase(tok.charAt(0))).append(tok.substring(1));
            } else {
                sb.append(tok);
            }
        }
        String res = sb.toString().trim();
        return res.isEmpty() ? modelId : res;
    }

    private static String formatSubtitle(String modelId) {
        if (modelId == null) return "";
        int slash = modelId.indexOf('/');
        if (slash > 0 && slash < modelId.length() - 1) {
            String provider = modelId.substring(0, slash);
            String slug = modelId.substring(slash + 1);
            if (slug.endsWith(":free")) slug = slug.substring(0, slug.length() - 5);
            return provider + " · " + slug;
        }
        return modelId;
    }

    private static final Pattern TOKEN_SPLIT_PAT = Pattern.compile("[-_]+");
    private static final Pattern O_SERIES_PAT = Pattern.compile("^o[134]($|[-_.:].*)");
    private static final Pattern XAI_SLUG_PAT = Pattern.compile("(^|[-_.])x-?ai($|[-_.:].*)");
    private static final Pattern UDIO_SLUG_PAT = Pattern.compile("(^|[-_.])udio($|[-_.:].*)");

    private static int pickProviderIcon(String modelId) {
        if (modelId == null) return R.drawable.ic_nav_ai;
        String m = modelId.toLowerCase(Locale.US).trim();
        int slash = m.indexOf('/');
        String org = slash > 0 ? m.substring(0, slash) : "";
        String slug = slash > 0 ? m.substring(slash + 1) : m;
        if ("anthropic".equals(org)) return R.drawable.ic_provider_claude;
        if ("openai".equals(org)) return R.drawable.ic_provider_openai;
        if ("google".equals(org)) return R.drawable.ic_provider_gemini;
        if ("deepseek".equals(org)) return R.drawable.ic_provider_deepseek;
        if ("qwen".equals(org) || "alibaba".equals(org) || "alibabacloud".equals(org)) return R.drawable.ic_provider_qwen;
        if ("meta-llama".equals(org) || "meta".equals(org)) return R.drawable.ic_provider_meta;
        if ("x-ai".equals(org) || "xai".equals(org)) return R.drawable.ic_provider_xai;
        if ("mistralai".equals(org) || "mistral".equals(org)) return R.drawable.ic_provider_mistral;
        if ("moonshotai".equals(org) || "moonshot".equals(org)) return R.drawable.ic_provider_moonshot;
        if ("z-ai".equals(org) || "zhipu".equals(org) || "zhipuai".equals(org) || "thudm".equals(org)) return R.drawable.ic_provider_glm;
        if ("amazon".equals(org) || "aws".equals(org)) return R.drawable.ic_provider_amazon;
        if ("cohere".equals(org)) return R.drawable.ic_provider_cohere;
        if ("perplexity".equals(org)) return R.drawable.ic_provider_perplexity;
        if ("nvidia".equals(org)) return R.drawable.ic_provider_nvidia;
        if ("microsoft".equals(org)) return R.drawable.ic_provider_microsoft;
        if ("minimax".equals(org)) return R.drawable.ic_provider_minimax;
        if ("bytedance".equals(org) || "bytedance-seed".equals(org) || "doubao".equals(org)) return R.drawable.ic_provider_bytedance;
        if ("xiaomi".equals(org)) return R.drawable.ic_provider_xiaomi;
        if ("baidu".equals(org)) return R.drawable.ic_provider_baidu;
        if ("tencent".equals(org)) return R.drawable.ic_provider_tencent;
        if ("stepfun".equals(org) || "stepfun-ai".equals(org)) return R.drawable.ic_provider_stepfun;
        if ("groq".equals(org)) return R.drawable.ic_provider_groq;
        if ("huggingface".equals(org) || "huggingfaceh4".equals(org)) return R.drawable.ic_provider_huggingface;
        if ("openrouter".equals(org)) return R.drawable.ic_provider_openrouter;
        if ("ibm".equals(org) || "ibm-granite".equals(org)) return R.drawable.ic_provider_ibm;
        if ("nousresearch".equals(org) || "nous".equals(org)) return R.drawable.ic_provider_nous;
        if ("ai21".equals(org)) return R.drawable.ic_provider_ai21;
        if ("elevenlabs".equals(org) || "eleven-labs".equals(org)) return R.drawable.ic_provider_elevenlabs;
        if ("heygen".equals(org)) return R.drawable.ic_provider_heygen;
        if ("inclusional".equals(org)) return R.drawable.ic_provider_inclusional;
        if ("inception".equals(org) || "inceptionlabs".equals(org)) return R.drawable.ic_provider_inception;
        if ("runway".equals(org) || "runwayml".equals(org)) return R.drawable.ic_provider_runway;
        if ("luma".equals(org) || "lumalabs".equals(org)) return R.drawable.ic_provider_luma;
        if ("kling".equals(org) || "klingai".equals(org) || "kuaishou".equals(org)) return R.drawable.ic_provider_kling;
        if ("suno".equals(org) || "udio".equals(org)) return R.drawable.ic_provider_suno;
        if ("ideogram".equals(org) || "ideogram-ai".equals(org)) return R.drawable.ic_provider_ideogram;
        if ("black-forest-labs".equals(org) || "bfl".equals(org) || "flux".equals(org)) return R.drawable.ic_provider_flux;
        if ("stability".equals(org) || "stabilityai".equals(org) || "stability-ai".equals(org)) return R.drawable.ic_provider_stability;
        if ("recraft".equals(org) || "recraft-ai".equals(org)) return R.drawable.ic_provider_recraft;
        if ("midjourney".equals(org)) return R.drawable.ic_provider_midjourney;
        if ("deepgram".equals(org) || "cartesia".equals(org)) return R.drawable.ic_provider_deepgram;
        if ("allenai".equals(org)) return R.drawable.ic_provider_allenai;
        if ("arcee".equals(org) || "arcee-ai".equals(org)) return R.drawable.ic_provider_arcee;
        if ("liquid".equals(org) || "liquidai".equals(org)) return R.drawable.ic_provider_liquid;
        if ("together".equals(org) || "togethercomputer".equals(org) || "together-ai".equals(org)) return R.drawable.ic_provider_together;
        if ("fireworks".equals(org) || "fireworks-ai".equals(org)) return R.drawable.ic_provider_fireworks;
        if ("cerebras".equals(org) || "sambanova".equals(org)) return R.drawable.ic_provider_cerebras;
        if ("cloudflare".equals(org) || "@cf".equals(org)) return R.drawable.ic_provider_cloudflare;
        if ("databricks".equals(org)) return R.drawable.ic_provider_databricks;
        if ("snowflake".equals(org)) return R.drawable.ic_provider_snowflake;
        if ("01-ai".equals(org) || "01ai".equals(org)) return R.drawable.ic_provider_yi;
        if (slug.contains("claude")) return R.drawable.ic_provider_claude;
        if (slug.contains("deepseek")) return R.drawable.ic_provider_deepseek;
        if (slug.contains("gemini") || slug.contains("gemma")) return R.drawable.ic_provider_gemini;
        if (slug.contains("gpt") || slug.contains("chatgpt") || slug.contains("codex") || O_SERIES_PAT.matcher(slug).find()) return R.drawable.ic_provider_openai;
        if (slug.contains("qwen") || slug.startsWith("wan-") || slug.startsWith("wan2") || slug.startsWith("wan3")) return R.drawable.ic_provider_qwen;
        if (slug.contains("llama")) return R.drawable.ic_provider_meta;
        if (slug.contains("grok") || XAI_SLUG_PAT.matcher(slug).find()) return R.drawable.ic_provider_xai;
        if (slug.contains("mistral") || slug.contains("mixtral") || slug.contains("codestral") || slug.contains("pixtral") || slug.contains("devstral") || slug.contains("ministral") || slug.contains("magistral") || slug.contains("voxtral")) return R.drawable.ic_provider_mistral;
        if (slug.contains("kimi") || slug.contains("moonshot")) return R.drawable.ic_provider_moonshot;
        if (slug.contains("glm") || slug.contains("zhipu")) return R.drawable.ic_provider_glm;
        if (slug.startsWith("nova-2") || slug.startsWith("nova-3")) return R.drawable.ic_provider_deepgram;
        if (slug.contains("nova-") || slug.startsWith("nova") || slug.contains("titan") || slug.startsWith("ergo")) return R.drawable.ic_provider_amazon;
        if (slug.contains("command-") || slug.startsWith("aya")) return R.drawable.ic_provider_cohere;
        if (slug.contains("sonar") || slug.contains("perplexity")) return R.drawable.ic_provider_perplexity;
        if (slug.contains("nemotron")) return R.drawable.ic_provider_nvidia;
        if (slug.startsWith("phi-") || slug.contains("phi3") || slug.contains("phi4") || slug.startsWith("mai-") || slug.contains("wizardlm")) return R.drawable.ic_provider_microsoft;
        if (slug.contains("minimax") || slug.startsWith("abab")) return R.drawable.ic_provider_minimax;
        if (slug.contains("doubao") || slug.startsWith("seed-")) return R.drawable.ic_provider_bytedance;
        if (slug.contains("mimo")) return R.drawable.ic_provider_xiaomi;
        if (slug.contains("ernie")) return R.drawable.ic_provider_baidu;
        if (slug.contains("hunyuan")) return R.drawable.ic_provider_tencent;
        if (slug.startsWith("step-") || slug.contains("stepfun")) return R.drawable.ic_provider_stepfun;
        if (slug.contains("granite")) return R.drawable.ic_provider_ibm;
        if (slug.contains("hermes")) return R.drawable.ic_provider_nous;
        if (slug.contains("jamba")) return R.drawable.ic_provider_ai21;
        if (slug.contains("elevenlabs") || slug.startsWith("eleven_") || slug.startsWith("eleven-")) return R.drawable.ic_provider_elevenlabs;
        if (slug.contains("heygen")) return R.drawable.ic_provider_heygen;
        if (slug.contains("inclusional")) return R.drawable.ic_provider_inclusional;
        if (slug.contains("inception") || slug.startsWith("mercury-") || slug.equals("mercury")) return R.drawable.ic_provider_inception;
        if (slug.contains("runway") || slug.startsWith("gen-3") || slug.startsWith("gen-4")) return R.drawable.ic_provider_runway;
        if (slug.contains("luma") || slug.contains("dream-machine") || slug.startsWith("ray-2")) return R.drawable.ic_provider_luma;
        if (slug.contains("kling")) return R.drawable.ic_provider_kling;
        if (slug.contains("suno") || UDIO_SLUG_PAT.matcher(slug).find()) return R.drawable.ic_provider_suno;
        if (slug.contains("ideogram")) return R.drawable.ic_provider_ideogram;
        if (slug.contains("flux")) return R.drawable.ic_provider_flux;
        if (slug.contains("stable-diffusion") || slug.contains("sdxl") || slug.startsWith("sd3")) return R.drawable.ic_provider_stability;
        if (slug.contains("recraft")) return R.drawable.ic_provider_recraft;
        if (slug.contains("midjourney")) return R.drawable.ic_provider_midjourney;
        if (slug.contains("deepgram") || slug.contains("cartesia") || slug.startsWith("aura-")) return R.drawable.ic_provider_deepgram;
        if (slug.contains("olmo") || slug.contains("tulu") || slug.contains("molmo")) return R.drawable.ic_provider_allenai;
        if (slug.contains("arcee") || slug.contains("virtuoso") || slug.contains("trinity")) return R.drawable.ic_provider_arcee;
        if (slug.startsWith("lfm-") || slug.startsWith("lfm2") || slug.contains("liquid")) return R.drawable.ic_provider_liquid;
        if (slug.contains("together")) return R.drawable.ic_provider_together;
        if (slug.contains("fireworks")) return R.drawable.ic_provider_fireworks;
        if (slug.contains("cerebras") || slug.contains("sambanova")) return R.drawable.ic_provider_cerebras;
        if (slug.contains("cloudflare") || slug.startsWith("@cf/")) return R.drawable.ic_provider_cloudflare;
        if (slug.contains("dbrx") || slug.contains("databricks")) return R.drawable.ic_provider_databricks;
        if (slug.contains("arctic") || slug.contains("snowflake")) return R.drawable.ic_provider_snowflake;
        if (slug.startsWith("yi-") || slug.contains("01-ai")) return R.drawable.ic_provider_yi;
        return R.drawable.ic_nav_ai;
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        String modelId = items.get(position);
        Context ctx = holder.itemView.getContext();
        boolean isSel = modelId.equals(selectedModel);
        String low = modelId.toLowerCase(Locale.US);
        boolean isFree = providerIsFree || low.endsWith(":free") || low.equals("openrouter/free");

        holder.tvName.setText(formatDisplayName(modelId));
        holder.tvName.setTypeface(null, isSel ? Typeface.BOLD : Typeface.NORMAL);
        holder.tvName.setTextColor(ContextCompat.getColor(ctx, isSel ? R.color.bg : R.color.text));

        holder.tvSubtitle.setText(formatSubtitle(modelId));
        holder.tvSubtitle.setTextColor(ContextCompat.getColor(ctx, isSel ? R.color.bg : R.color.text_tertiary));
        holder.tvSubtitle.setAlpha(isSel ? 0.78f : 1.0f);

        holder.root.setSelected(isSel);
        holder.root.setBackgroundResource(isSel ? R.drawable.active_pill_bg : R.drawable.input_field_bg);
        holder.iconWrap.setAlpha(1.0f);
        ViewCompat.setBackgroundTintList(holder.iconWrap, null);
        if (isSel) {
            int bgCol = ContextCompat.getColor(ctx, R.color.bg);
            int subtleTint = Color.argb(46, Color.red(bgCol), Color.green(bgCol), Color.blue(bgCol));
            android.graphics.drawable.GradientDrawable wrapBg = new android.graphics.drawable.GradientDrawable();
            wrapBg.setCornerRadius(10f * ctx.getResources().getDisplayMetrics().density);
            wrapBg.setColor(subtleTint);
            holder.iconWrap.setBackground(wrapBg);
        } else {
            holder.iconWrap.setBackground(null);
        }
        holder.ivIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        holder.ivIcon.setImageResource(pickProviderIcon(modelId));
        ImageViewCompat.setImageTintList(
            holder.ivIcon,
            ColorStateList.valueOf(ContextCompat.getColor(ctx, isSel ? R.color.bg : R.color.text_secondary))
        );

        holder.ivCheck.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        holder.ivCheck.setVisibility(isSel ? View.VISIBLE : View.GONE);
        ImageViewCompat.setImageTintList(
            holder.ivCheck,
            ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.bg))
        );

        if (isFree) {
            holder.tvFreeTag.setVisibility(View.VISIBLE);
            holder.tvFreeTag.setTextColor(ContextCompat.getColor(ctx, isSel ? R.color.bg : R.color.text_secondary));
            android.graphics.drawable.GradientDrawable freeBg = new android.graphics.drawable.GradientDrawable();
            float fd = ctx.getResources().getDisplayMetrics().density;
            freeBg.setCornerRadius(999f * fd);
            if (isSel) {
                int bgCol = ContextCompat.getColor(ctx, R.color.bg);
                freeBg.setColor(Color.argb(42, Color.red(bgCol), Color.green(bgCol), Color.blue(bgCol)));
            } else {
                freeBg.setColor(ContextCompat.getColor(ctx, R.color.card2));
                freeBg.setStroke(Math.max(1, Math.round(1 * fd)), ContextCompat.getColor(ctx, R.color.stroke));
            }
            holder.tvFreeTag.setBackground(freeBg);
        } else {
            holder.tvFreeTag.setVisibility(View.GONE);
        }

        holder.root.setOnClickListener(v -> {
            int nextPos = holder.getBindingAdapterPosition();
            if (nextPos == RecyclerView.NO_POSITION || nextPos >= items.size()) return;
            String clicked = items.get(nextPos);
            HapticFeedback.tap(v);
            int prevPos = items.indexOf(selectedModel);
            selectedModel = clicked;
            if (prevPos >= 0 && prevPos != nextPos) {
                notifyItemChanged(prevPos);
            }
            notifyItemChanged(nextPos);
            if (listener != null) listener.onModelSelected(clicked);
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final View root, iconWrap;
        final ImageView ivIcon, ivCheck;
        final TextView tvName, tvSubtitle, tvFreeTag;

        Holder(@NonNull View itemView) {
            super(itemView);
            root = itemView.findViewById(R.id.modelRowRoot);
            iconWrap = itemView.findViewById(R.id.modelIconWrap);
            ivIcon = itemView.findViewById(R.id.ivModelIcon);
            ivCheck = itemView.findViewById(R.id.ivModelCheck);
            tvName = itemView.findViewById(R.id.tvModelName);
            tvSubtitle = itemView.findViewById(R.id.tvModelSubtitle);
            tvFreeTag = itemView.findViewById(R.id.tvModelFreeTag);
        }
    }
}
