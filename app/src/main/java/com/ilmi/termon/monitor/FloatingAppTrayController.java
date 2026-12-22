package com.ilmi.termon.monitor;

import android.animation.ArgbEvaluator;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.LinearGradient;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.widget.EditText;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.OverScroller;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;
import com.ilmi.termon.NativeBridge;
import com.ilmi.termon.R;
import com.ilmi.termon.utils.Lang;
import com.ilmi.termon.config.ProfileState;
import com.ilmi.termon.core.BatteryDrainTracker;
import com.ilmi.termon.core.RootHandler;
import com.ilmi.termon.core.TermonModuleManager;
import com.ilmi.termon.core.AntiFpsDropEngine;
import com.ilmi.termon.core.ChargingManager;
import com.ilmi.termon.core.NodeCapability;
import com.ilmi.termon.core.GovernorEngine;
import com.ilmi.termon.core.ThermalMap;
import com.ilmi.termon.tile.GamingTile;
import com.ilmi.termon.security.SecurityToolkit;
import com.ilmi.termon.service.TermonAccessibilityService;
import com.ilmi.termon.ui.widget.MiniTermonLogoView;
import com.ilmi.termon.utils.HapticFeedback;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

final class FloatingAppTrayController {
    private final FloatingMonitorService svc;

    FloatingAppTrayController(FloatingMonitorService svc) {
        this.svc = svc;
    }

    List<String> loadPinnedApps() {
        SharedPreferences sp = svc.getSharedPreferences(FloatingMonitorService.SIDEBAR_PREFS, Context.MODE_PRIVATE);
        PackageManager pm = svc.getPackageManager();
        String saved = sp.getString(FloatingMonitorService.KEY_PINNED_APPS, null);
        List<String> list = new ArrayList<>();
        if(saved != null) {
            for(String p : saved.split(",")) {
                String t = p.trim();
                if(!t.isEmpty() && pm.getLaunchIntentForPackage(t) != null && !list.contains(t)) {
                    list.add(t);
                }
            }
            return list;
        }
        String[] defaults = {
            "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger",
            "com.discord", "com.instagram.android", "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill", "com.android.chrome", "com.google.android.youtube"
        };
        for(String p : defaults) {
            if(list.size() >= 6) break;
            if(pm.getLaunchIntentForPackage(p) != null) list.add(p);
        }
        if(!list.isEmpty()) savePinnedApps(list);
        return list;
    }

    void savePinnedApps(List<String> pkgs) {
        StringBuilder sb = new StringBuilder();
        for(int i = 0; i < pkgs.size(); i++) {
            if(i > 0) sb.append(",");
            sb.append(pkgs.get(i));
        }
        svc.getSharedPreferences(FloatingMonitorService.SIDEBAR_PREFS, Context.MODE_PRIVATE).edit().putString(FloatingMonitorService.KEY_PINNED_APPS, sb.toString()).apply();
    }


    void attachScrollDepthMotion(final ScrollView sv, final LinearLayout container) {
        if(sv == null || container == null) return;
        final Runnable updateFx = () -> {
            int vh = sv.getHeight();
            if(vh <= 0) return;
            int sy = sv.getScrollY();
            float edgeZone = Math.min(vh * 0.24f, svc.dp(42));
            int count = container.getChildCount();
            for(int i = 0; i < count; i++) {
                View ch = container.getChildAt(i);
                float cy = (ch.getTop() + ch.getBottom()) * 0.5f - sy;
                float distEdge = Math.min(cy, vh - cy);
                float f = Math.max(0f, Math.min(1f, distEdge / Math.max(1f, edgeZone)));
                float smooth = f * f * (3f - 2f * f);
                float sc = 0.85f + 0.15f * smooth;
                float al = 0.38f + 0.62f * smooth;
                ch.setScaleX(sc);
                ch.setScaleY(sc);
                ch.setAlpha(al);
            }
        };
        sv.getViewTreeObserver().addOnScrollChangedListener(updateFx::run);
        sv.post(updateFx);
    }

    void renderFloatingAppRail() {
        if(svc.floatingAppRail == null) return;
        View rvObj = svc.floatingAppRail.findViewWithTag("rail_rv");
        if(!(rvObj instanceof androidx.recyclerview.widget.RecyclerView)) return;
        final androidx.recyclerview.widget.RecyclerView rv = (androidx.recyclerview.widget.RecyclerView) rvObj;
        final List<String> pinned = loadPinnedApps();
        final PackageManager pm = svc.getPackageManager();

        int maxScrollH = (svc.floatingAppRail.getTag() instanceof Integer) ? (Integer) svc.floatingAppRail.getTag() : svc.dp(220);
        int itemH = svc.dp(42);
        int contentH = Math.max(itemH, pinned.size() * itemH);
        ViewGroup.LayoutParams rlp = rv.getLayoutParams();
        int targetH = Math.min(contentH, maxScrollH);
        if(rlp.height != targetH) {
            rlp.height = targetH;
            rv.setLayoutParams(rlp);
        }

        if(pinned.isEmpty()) {
            rv.setAdapter(null);
            return;
        }
        int visibleSlots = Math.max(1, targetH / itemH);
        final boolean infiniteLoop = pinned.size() > visibleSlots;
        rv.setAdapter(new androidx.recyclerview.widget.RecyclerView.Adapter<androidx.recyclerview.widget.RecyclerView.ViewHolder>() {
            @Override
            public androidx.recyclerview.widget.RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
                FrameLayout slot = new FrameLayout(svc);
                slot.setBackground(svc.roundedBox(FloatingMonitorService.COL_SURFACE, 0x24FFFFFF, 8f));
                androidx.recyclerview.widget.RecyclerView.LayoutParams slp = new androidx.recyclerview.widget.RecyclerView.LayoutParams(svc.dp(36), svc.dp(36));
                slp.bottomMargin = svc.dp(6);
                slp.leftMargin = svc.dp(1);
                slot.setLayoutParams(slp);
                ImageView iv = new ImageView(svc);
                FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(svc.dp(24), svc.dp(24));
                ilp.gravity = Gravity.CENTER;
                iv.setLayoutParams(ilp);
                iv.setTag("ic");
                slot.addView(iv);
                svc.attachBounce(slot);
                return new androidx.recyclerview.widget.RecyclerView.ViewHolder(slot) {};
            }

            @Override
            public void onBindViewHolder(androidx.recyclerview.widget.RecyclerView.ViewHolder holder, int position) {
                final String pkg = pinned.get(position % pinned.size());
                String label = pkg;
                try {
                    CharSequence l = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
                    if(l != null) label = l.toString();
                } catch (Throwable ignored) {}
                final String finalLabel = label;
                View icObj = (holder.itemView instanceof ViewGroup && ((ViewGroup) holder.itemView).getChildCount() > 0)
                    ? ((ViewGroup) holder.itemView).getChildAt(0) : null;
                if(icObj instanceof ImageView) {
                    ImageView iv = (ImageView) icObj;
                    iv.setImageDrawable(null);
                    svc.loadIconAsync(pkg, iv, 28);
                }
                holder.itemView.setOnClickListener(v -> {
                    HapticFeedback.tap(v);
                    GameSpaceAudio.playUiClick(svc, true);
                    svc.closeGameSidebarPanel();
                    final Rect b = AntiFpsDropEngine.computeFreeformBounds(svc);
                    svc.handler.postDelayed(() -> VirtualPopupWindow.open(
                        svc, svc.windowManager, pkg, finalLabel, b, svc.overlayType()
                    ), 140L);
                });
                holder.itemView.setOnLongClickListener(v -> {
                    HapticFeedback.tap(v);
                    List<String> cur = loadPinnedApps();
                    cur.remove(pkg);
                    savePinnedApps(cur);
                    renderFloatingAppRail();
                    if(svc.appTrayOpen) renderAppTray();
                    return true;
                });
            }

            @Override
            public int getItemCount() {
                return infiniteLoop ? Integer.MAX_VALUE : pinned.size();
            }
        });
        if(infiniteLoop) {
            int mid = (Integer.MAX_VALUE / 2);
            int startPos = mid - (mid % pinned.size());
            rv.scrollToPosition(startPos);
        }
    }

    void renderAppTray() {
        if(svc.appTrayPopup == null) return;
        View gridHost = svc.appTrayPopup.findViewWithTag("app_grid_host");
        if(!(gridHost instanceof LinearLayout)) return;
        LinearLayout host = (LinearLayout) gridHost;
        host.removeAllViews();

        PackageManager pm = svc.getPackageManager();
        List<String> pinned = loadPinnedApps();

        if(svc.appTrayTitle != null) {
            svc.appTrayTitle.setText(svc.appPickerMode ? Lang.t(svc, "Select Apps", "Pilih Aplikasi") : (Lang.t(svc, "Floating Apps (", "Aplikasi Ngambang (") + pinned.size() + ")"));
        }
        if(svc.appTrayAddBtn != null) {
            svc.appTrayAddBtn.setText(svc.appPickerMode ? Lang.t(svc, "Done", "Selesai") : Lang.t(svc, "+ Add", "+ Tambah"));
        }
        if(svc.appSearchBar != null) {
            svc.appSearchBar.setVisibility(svc.appPickerMode ? View.VISIBLE : View.GONE);
        }
        if(svc.appSearchInput != null) {
            svc.appSearchInput.setVisibility(svc.appPickerMode ? View.VISIBLE : View.GONE);
            if(!svc.appPickerMode && !svc.appSearchQuery.isEmpty()) {
                svc.appSearchQuery = "";
                svc.appSearchInput.setText("");
            }
        }

        if(!svc.appPickerMode) {
            if(pinned.isEmpty()) {
                TextView empty = new TextView(svc);
                empty.setText(Lang.t(svc, "No floating apps pinned yet.\nTap + Add to pick WhatsApp, Discord, or other apps.", "Belum ada aplikasi terpasang.\nKetuk + Tambah untuk memilih WhatsApp, Discord, atau aplikasi lain."));
                empty.setTextColor(FloatingMonitorService.COL_TEXT_SEC);
                empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(svc.dp(8), svc.dp(22), svc.dp(8), svc.dp(22));
                host.addView(empty);
                return;
            }
            int cols = 3;
            LinearLayout row = null;
            for(int i = 0; i < pinned.size(); i++) {
                if(i % cols == 0) {
                    row = new LinearLayout(svc);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rlp.bottomMargin = svc.dp(8);
                    row.setLayoutParams(rlp);
                    host.addView(row);
                }
                final String pkg = pinned.get(i);
                String label = pkg;
                Drawable icon = null;
                try {
                    label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
                    icon = pm.getApplicationIcon(pkg);
                } catch (Throwable ignored) {}

                LinearLayout cell = new LinearLayout(svc);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(svc.dp(6), svc.dp(9), svc.dp(6), svc.dp(8));
                cell.setBackground(svc.roundedBox(FloatingMonitorService.COL_SURFACE, 0x22FFFFFF, 14f));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if(i % cols > 0) clp.leftMargin = svc.dp(7);
                cell.setLayoutParams(clp);

                ImageView iv = new ImageView(svc);
                if(icon != null) iv.setImageDrawable(icon);
                iv.setLayoutParams(new LinearLayout.LayoutParams(svc.dp(34), svc.dp(34)));
                cell.addView(iv);

                TextView tv = new TextView(svc);
                tv.setText(label);
                tv.setTextColor(FloatingMonitorService.COL_TEXT_PRI);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.8f);
                tv.setTypeface(null, Typeface.BOLD);
                tv.setMaxLines(1);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                tlp.topMargin = svc.dp(5);
                tv.setLayoutParams(tlp);
                cell.addView(tv);

                svc.attachBounce(cell);
                final String finalLabel = label;
                cell.setOnClickListener(v -> {
                    HapticFeedback.tap(v);
                    GameSpaceAudio.playUiClick(svc, true);
                    svc.closeGameSidebarPanel();
                    final Rect b = AntiFpsDropEngine.computeFreeformBounds(svc);
                    svc.handler.postDelayed(() -> VirtualPopupWindow.open(
                        svc, svc.windowManager, pkg, finalLabel, b, svc.overlayType()
                    ), 140L);
                });
                cell.setOnLongClickListener(v -> {
                    HapticFeedback.tap(v);
                    List<String> cur = loadPinnedApps();
                    cur.remove(pkg);
                    savePinnedApps(cur);
                    
                    renderAppTray();
                    renderFloatingAppRail();
                    return true;
                });
                if(row != null) row.addView(cell);
            }
            int rem = pinned.size() % cols;
            if(rem != 0 && row != null) {
                for(int k = rem; k < cols; k++) {
                    View sp = new View(svc);
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, 1, 1f);
                    slp.leftMargin = svc.dp(7);
                    sp.setLayoutParams(slp);
                    row.addView(sp);
                }
            }
            TextView hint = new TextView(svc);
            hint.setText(Lang.t(svc, "Tap to open · Long-press icon to remove", "Ketuk untuk buka · Tekan lama ikon untuk hapus"));
            hint.setTextColor(FloatingMonitorService.COL_TEXT_DIM);
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.2f);
            hint.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = svc.dp(2);
            hint.setLayoutParams(hlp);
            host.addView(hint);
            return;
        }

        if(svc.cachedAllApps == null) {
            TextView loading = new TextView(svc);
            loading.setText(Lang.t(svc, "Loading app list...", "Memuat daftar aplikasi..."));
            loading.setTextColor(FloatingMonitorService.COL_TEXT_SEC);
            loading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            loading.setGravity(Gravity.CENTER);
            loading.setPadding(svc.dp(8), svc.dp(22), svc.dp(8), svc.dp(22));
            host.addView(loading);
            if(!svc.appsLoading && svc.bgHandler != null) {
                svc.appsLoading = true;
                svc.postBg(() -> {
                    List<FloatingMonitorService.AppEntry> loaded = new ArrayList<>();
                    try {
                        Intent main = new Intent(Intent.ACTION_MAIN, null);
                        main.addCategory(Intent.CATEGORY_LAUNCHER);
                        List<ResolveInfo> resolved = svc.getPackageManager().queryIntentActivities(main, 0);
                        Set<String> seen = new LinkedHashSet<>();
                        seen.add(svc.getPackageName());
                        for(ResolveInfo ri : resolved) {
                            if(ri.activityInfo == null) continue;
                            String pkg = ri.activityInfo.packageName;
                            if(pkg == null || seen.contains(pkg)) continue;
                            seen.add(pkg);
                            CharSequence cs = ri.loadLabel(svc.getPackageManager());
                            String lbl = cs != null ? cs.toString() : pkg;
                            loaded.add(new FloatingMonitorService.AppEntry(pkg, lbl));
                        }
                    } catch (Throwable ignored) {}
                    svc.cachedAllApps = loaded;
                    svc.appsLoading = false;
                    svc.handler.post(() -> {
                        if(svc.appTrayOpen && svc.appPickerMode) renderAppTray();
                    });
                });
            }
            return;
        }

        List<FloatingMonitorService.AppEntry> allApps = new ArrayList<>();
        String q = svc.appSearchQuery != null ? svc.appSearchQuery.trim().toLowerCase(Locale.US) : "";
        for(FloatingMonitorService.AppEntry entry : svc.cachedAllApps) {
            if(!q.isEmpty() && !entry.label.toLowerCase(Locale.US).contains(q) && !entry.pkg.toLowerCase(Locale.US).contains(q)) {
                continue;
            }
            allApps.add(entry);
        }
        Collections.sort(allApps, (a, b) -> {
            boolean pa = pinned.contains(a.pkg);
            boolean pb = pinned.contains(b.pkg);
            if(pa != pb) return pa ? -1 : 1;
            return a.label.compareToIgnoreCase(b.label);
        });

        if(allApps.isEmpty()) {
            TextView none = new TextView(svc);
            none.setText(Lang.t(svc, "No apps found.", "Aplikasi tidak ditemukan."));
            none.setTextColor(FloatingMonitorService.COL_TEXT_SEC);
            none.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            none.setGravity(Gravity.CENTER);
            none.setPadding(svc.dp(8), svc.dp(18), svc.dp(8), svc.dp(18));
            host.addView(none);
            return;
        }

        int rowIdx = 0;
        for(FloatingMonitorService.AppEntry entry : allApps) {
            boolean isPinned = pinned.contains(entry.pkg);
            LinearLayout row = new LinearLayout(svc);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(svc.dp(10), svc.dp(7), svc.dp(10), svc.dp(7));
            row.setBackground(isPinned
                ? svc.roundedBox(svc.withAlpha(svc.currentAccentColor, 34), svc.withAlpha(svc.currentAccentColor, 130), 8f)
                : svc.roundedBox(FloatingMonitorService.COL_SURFACE, 0x18FFFFFF, 8f));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = svc.dp(6);
            row.setLayoutParams(rlp);
            if(rowIdx < 8) {
                row.setAlpha(0f);
                row.setTranslationY(svc.dp(8));
                row.animate().alpha(1f).translationY(0f).setStartDelay(rowIdx * 18L).setDuration(180L).setInterpolator(FloatingMonitorService.MAC_SPRING).start();
            }
            rowIdx++;

            ImageView iv = new ImageView(svc);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(svc.dp(26), svc.dp(26));
            ilp.rightMargin = svc.dp(9);
            iv.setLayoutParams(ilp);
            svc.loadIconAsync(entry.pkg, iv, 28);
            row.addView(iv);

            TextView tv = new TextView(svc);
            tv.setText(entry.label);
            tv.setTextColor(FloatingMonitorService.COL_TEXT_PRI);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tv.setTypeface(null, isPinned ? Typeface.BOLD : Typeface.NORMAL);
            tv.setMaxLines(1);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(tv);

            TextView badge = new TextView(svc);
            badge.setText(isPinned ? "✓" : "+");
            badge.setGravity(Gravity.CENTER);
            badge.setTextColor(isPinned ? 0xFF0A0E15 : FloatingMonitorService.COL_TEXT_SEC);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            badge.setTypeface(null, Typeface.BOLD);
            badge.setLayoutParams(new LinearLayout.LayoutParams(svc.dp(22), svc.dp(22)));
            GradientDrawable bbg = new GradientDrawable();
            bbg.setShape(GradientDrawable.OVAL);
            if(isPinned) {
                bbg.setColor(svc.currentAccentColor);
            } else {
                bbg.setColor(Color.TRANSPARENT);
                bbg.setStroke(svc.dp(1.2f), 0x44FFFFFF);
            }
            badge.setBackground(bbg);
            row.addView(badge);

            svc.attachBounce(row);
            row.setOnClickListener(v -> {
                HapticFeedback.tap(v);
                List<String> cur = loadPinnedApps();
                if(cur.contains(entry.pkg)) {
                    cur.remove(entry.pkg);
                } else {
                    cur.add(entry.pkg);
                }
                savePinnedApps(cur);
                renderAppTray();
                renderFloatingAppRail();
            });
            host.addView(row);
        }
    }

}
