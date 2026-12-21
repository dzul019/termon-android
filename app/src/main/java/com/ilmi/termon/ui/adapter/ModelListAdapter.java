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
        String[] tokens = core.split("[-_]+");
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

        holder.root.setBackgroundResource(isSel ? R.drawable.active_pill_bg : R.drawable.input_field_bg);
        holder.iconWrap.setBackground(null);
        holder.iconWrap.setAlpha(1.0f);
        if (isSel) {
            int bgCol = ContextCompat.getColor(ctx, R.color.bg);
            int subtleTint = Color.argb(46, Color.red(bgCol), Color.green(bgCol), Color.blue(bgCol));
            ViewCompat.setBackgroundTintList(holder.iconWrap, ColorStateList.valueOf(subtleTint));
        } else {
            ViewCompat.setBackgroundTintList(holder.iconWrap, null);
        }
        ImageViewCompat.setImageTintList(
            holder.ivIcon,
            ColorStateList.valueOf(ContextCompat.getColor(ctx, isSel ? R.color.bg : R.color.text_secondary))
        );

        holder.ivCheck.setVisibility(isSel ? View.VISIBLE : View.GONE);
        ImageViewCompat.setImageTintList(
            holder.ivCheck,
            ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.bg))
        );

        if (isFree) {
            holder.tvFreeTag.setVisibility(View.VISIBLE);
            holder.tvFreeTag.setTextColor(ContextCompat.getColor(ctx, isSel ? R.color.text : R.color.text_secondary));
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
