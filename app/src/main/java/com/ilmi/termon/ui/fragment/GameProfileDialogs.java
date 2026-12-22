package com.ilmi.termon.ui.fragment;

import android.app.Activity;
import android.app.AppOpsManager;
import android.app.NotificationManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Process;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.content.ContextCompat;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.ilmi.termon.R;
import com.ilmi.termon.core.GameDetector;
import com.ilmi.termon.core.RootHandler;
import com.ilmi.termon.core.ShizukuBridge;
import com.ilmi.termon.service.TermonAccessibilityService;
import com.ilmi.termon.ui.AnimationHelper;
import com.ilmi.termon.ui.BottomSheetHelper;
import com.ilmi.termon.utils.HapticFeedback;
import com.ilmi.termon.utils.Lang;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class GameProfileDialogs {

    private static boolean isContextAlive(Context ctx) {
        if (ctx == null) return false;
        Context cur = ctx;
        while (cur instanceof ContextWrapper) {
            if (cur instanceof Activity) {
                Activity act = (Activity) cur;
                return !act.isFinishing() && !act.isDestroyed();
            }
            cur = ((ContextWrapper) cur).getBaseContext();
        }
        return true;
    }

    public static boolean hasUsageStatsPerm(Context ctx) {
        try {
            AppOpsManager aom = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
            if (aom == null) return false;
            int mode = aom.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void openPermCheckDialog(Context ctx, int panelMaxHz, Handler handler, Runnable onUpdated) {
        if (!isContextAlive(ctx)) return;
        boolean rooted = RootHandler.isRooted();
        boolean shz = ShizukuBridge.isReady();
        boolean ovl = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(ctx);
        boolean usage = hasUsageStatsPerm(ctx);
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        boolean dnd = Build.VERSION.SDK_INT < Build.VERSION_CODES.M
            || (nm != null && nm.isNotificationPolicyAccessGranted());
        boolean writeSettings = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.System.canWrite(ctx);
        boolean a11y = TermonAccessibilityService.isReady();
        String msg = Lang.t(ctx, "• System Access: ", "• Akses Sistem: ") + (rooted ? Lang.t(ctx, "Root Active (Full)", "Root Aktif (Penuh)") : (shz ? Lang.t(ctx, "Shizuku Active (Partial)", "Shizuku Aktif (Parsial)") : Lang.t(ctx, "Non-Root (Basic)", "Non-Root (Dasar)")))
            + Lang.t(ctx, "\n• Sidebar Overlay: ", "\n• Overlay Sidebar: ") + (ovl ? Lang.t(ctx, "Allowed", "Diizinkan") : Lang.t(ctx, "Not Allowed", "Belum Diizinkan"))
            + Lang.t(ctx, "\n• Usage Access (Game Detection): ", "\n• Usage Access (Deteksi Game): ") + (usage ? Lang.t(ctx, "Allowed", "Diizinkan") : Lang.t(ctx, "Not Allowed", "Belum Diizinkan"))
            + Lang.t(ctx, "\n• Do Not Disturb (DND): ", "\n• Jangan Ganggu (DND): ") + (dnd ? Lang.t(ctx, "Allowed", "Diizinkan") : Lang.t(ctx, "Not Allowed", "Belum Diizinkan"))
            + Lang.t(ctx, "\n• Modify System Settings: ", "\n• Ubah Pengaturan Sistem: ") + (writeSettings ? Lang.t(ctx, "Allowed", "Diizinkan") : Lang.t(ctx, "Not Allowed", "Belum Diizinkan"))
            + Lang.t(ctx, "\n• Accessibility (Anti-Kill): ", "\n• Accessibility (Anti-Kill): ") + (a11y ? Lang.t(ctx, "Active", "Aktif") : Lang.t(ctx, "Off", "Mati"))
            + Lang.t(ctx, "\n• Max Screen Refresh Rate: ", "\n• Maks Refresh Rate Layar: ") + panelMaxHz + " Hz";
        boolean needFix = !ovl || !usage || !dnd || !writeSettings;
        BottomSheetHelper.showConfirm(
            ctx,
            Lang.t(ctx, "Permissions & Device Capabilities", "Status Izin & Kemampuan HP"),
            msg,
            needFix ? Lang.t(ctx, "Fix Permissions", "Perbaiki Izin") : Lang.t(ctx, "Close", "Tutup"),
            false,
            needFix ? () -> {
                if (rooted || shz) {
                    new Thread(() -> {
                        ShizukuBridge.whitelistBatteryAndBackground(ctx);
                        if (handler != null && onUpdated != null) handler.post(onUpdated);
                    }).start();
                }
                if (!ovl && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    try {
                        ctx.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.getPackageName())));
                    } catch (Throwable ignored) {}
                } else if (!usage) {
                    try {
                        ctx.startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                    } catch (Throwable ignored) {}
                } else if (!dnd && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    try {
                        ctx.startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
                    } catch (Throwable ignored) {}
                } else if (!writeSettings && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    try {
                        ctx.startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + ctx.getPackageName())));
                    } catch (Throwable ignored) {}
                }
            } : null
        );
    }

    private static List<ApplicationInfo> listInstalledGames(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        List<ApplicationInfo> games = new ArrayList<>();
        for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
            if (ai == null || ai.packageName == null) continue;
            if (pm.getLaunchIntentForPackage(ai.packageName) == null) continue;
            if (GameDetector.isGamePackage(ctx, ai.packageName)) games.add(ai);
        }
        Collections.sort(games, (a, b) -> String.valueOf(pm.getApplicationLabel(a)).compareToIgnoreCase(String.valueOf(pm.getApplicationLabel(b))));
        return games;
    }

    private static LinearLayout buildEmptyGamesState(Context ctx, String title, String subtitle, float d) {
        int colCard2 = ContextCompat.getColor(ctx, R.color.card2);
        int colStroke = ContextCompat.getColor(ctx, R.color.stroke);
        int colText = ContextCompat.getColor(ctx, R.color.text);
        int colSec = ContextCompat.getColor(ctx, R.color.text_secondary);

        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(Math.round(16 * d), Math.round(24 * d), Math.round(16 * d), Math.round(24 * d));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(colCard2);
        bg.setCornerRadius(14 * d);
        bg.setStroke(Math.round(1 * d), colStroke);
        box.setBackground(bg);

        ImageView iv = new ImageView(ctx);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Math.round(28 * d), Math.round(28 * d));
        ilp.bottomMargin = Math.round(10 * d);
        iv.setLayoutParams(ilp);
        iv.setImageResource(R.drawable.ic_game_deck);
        iv.setColorFilter(colSec);
        box.addView(iv);

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(title);
        tvTitle.setTextColor(colText);
        tvTitle.setTextSize(14f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setGravity(Gravity.CENTER);
        box.addView(tvTitle);

        TextView tvSub = new TextView(ctx);
        tvSub.setText(subtitle);
        tvSub.setTextColor(colSec);
        tvSub.setTextSize(12f);
        tvSub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Math.round(4 * d);
        tvSub.setLayoutParams(slp);
        box.addView(tvSub);

        return box;
    }

    private static RippleDrawable buildPillRipple(int fillColor, boolean outlined, int strokeColor, int rippleColor, float d) {
        GradientDrawable content = new GradientDrawable();
        content.setColor(fillColor);
        content.setCornerRadius(8 * d);
        if (outlined) content.setStroke(Math.round(1 * d), strokeColor);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(8 * d);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    private static BottomSheetDialog createThemedSheet(Context ctx, String title, String subtitle, LinearLayout outListBox) {
        float d = ctx.getResources().getDisplayMetrics().density;
        int colCard = ContextCompat.getColor(ctx, R.color.card);
        int colText = ContextCompat.getColor(ctx, R.color.text);
        int colSec = ContextCompat.getColor(ctx, R.color.text_secondary);
        int colStroke = ContextCompat.getColor(ctx, R.color.stroke);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Math.round(18 * d), Math.round(10 * d), Math.round(18 * d), Math.round(22 * d));
        GradientDrawable sheetBg = new GradientDrawable();
        sheetBg.setColor(colCard);
        float r = 22 * d;
        sheetBg.setCornerRadii(new float[]{r, r, r, r, 0f, 0f, 0f, 0f});
        root.setBackground(sheetBg);

        View handle = new View(ctx);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(Math.round(38 * d), Math.round(4 * d));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = Math.round(14 * d);
        handle.setLayoutParams(hlp);
        GradientDrawable hbg = new GradientDrawable();
        hbg.setColor(colStroke);
        hbg.setCornerRadius(4 * d);
        handle.setBackground(hbg);
        root.addView(handle);

        TextView hdr = new TextView(ctx);
        hdr.setText(title);
        hdr.setTextColor(colText);
        hdr.setTextSize(16.5f);
        hdr.setTypeface(null, Typeface.BOLD);
        root.addView(hdr);

        TextView sub = new TextView(ctx);
        sub.setText(subtitle);
        sub.setTextColor(colSec);
        sub.setTextSize(12f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Math.round(3 * d);
        slp.bottomMargin = Math.round(14 * d);
        sub.setLayoutParams(slp);
        root.addView(sub);

        androidx.core.widget.NestedScrollView sv = new androidx.core.widget.NestedScrollView(ctx);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.addView(outListBox);
        int maxH = Math.round(360 * d);
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sv.setLayoutParams(svlp);
        root.addView(sv);

        BottomSheetDialog dlg = new BottomSheetDialog(ctx);
        dlg.setContentView(root);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }
        dlg.setOnShowListener(di -> {
            View sheet = dlg.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (sheet != null) sheet.setBackgroundColor(Color.TRANSPARENT);
            if (sv.getHeight() > maxH) {
                ViewGroup.LayoutParams lp = sv.getLayoutParams();
                lp.height = maxH;
                sv.setLayoutParams(lp);
            }
        });
        return dlg;
    }

    public static void openGameDeckDialog(Context ctx, int panelMaxHz, Runnable onUpdated) {
        if (!isContextAlive(ctx)) return;
        final Context appCtx = ctx.getApplicationContext();
        final Handler mainHandler = new Handler(android.os.Looper.getMainLooper());
        new Thread(() -> {
            PackageManager pm = appCtx.getPackageManager();
            List<ApplicationInfo> games = listInstalledGames(appCtx);
            List<String> labels = new ArrayList<>(games.size());
            List<android.graphics.drawable.Drawable> icons = new ArrayList<>(games.size());
            for (ApplicationInfo ai : games) {
                labels.add(String.valueOf(pm.getApplicationLabel(ai)));
                android.graphics.drawable.Drawable ic = null;
                try { ic = pm.getApplicationIcon(ai); } catch (Throwable ignored) {}
                icons.add(ic);
            }
            mainHandler.post(() -> {
                if (!isContextAlive(ctx)) return;
                float d = ctx.getResources().getDisplayMetrics().density;
                LinearLayout listBox = new LinearLayout(ctx);
                listBox.setOrientation(LinearLayout.VERTICAL);
                boolean hasUsage = hasUsageStatsPerm(ctx);
                String sheetSub = hasUsage
                    ? Lang.t(ctx, "Target Hz is applied automatically when the game launches.", "Target Hz otomatis diterapkan saat game dibuka.")
                    : Lang.t(ctx, "Enable Usage Access so target Hz applies automatically when a game launches.", "Aktifkan Usage Access agar target Hz otomatis aktif saat game dibuka.");
                BottomSheetDialog dlg = createThemedSheet(
                    ctx,
                    Lang.t(ctx, "Game Deck · Auto Profiles", "Game Deck · Profil Otomatis"),
                    sheetSub,
                    listBox
                );

                if (games.isEmpty()) {
                    listBox.addView(buildEmptyGamesState(
                        ctx,
                        Lang.t(ctx, "No games detected yet", "Belum ada game terdeteksi"),
                        Lang.t(ctx, "Install a game first to configure automatic per-game Refresh Rate targets.", "Pasang game terlebih dahulu untuk mengatur target Refresh Rate otomatis per game."),
                        d
                    ));
                    if (isContextAlive(ctx)) { try { dlg.show(); } catch (Throwable ignored) {} }
                    return;
                }

                int colCard = ContextCompat.getColor(ctx, R.color.card);
                int colCard2 = ContextCompat.getColor(ctx, R.color.card2);
                int colStroke = ContextCompat.getColor(ctx, R.color.stroke);
                int colText = ContextCompat.getColor(ctx, R.color.text);
                int colSec = ContextCompat.getColor(ctx, R.color.text_secondary);
                int colAccent = ContextCompat.getColor(ctx, R.color.accent);
                int colOnAccent = ContextCompat.getColor(ctx, R.color.on_accent);
                int colRipple = (colText & 0x00FFFFFF) | 0x26000000;

                for (int gi = 0; gi < games.size(); gi++) {
                    ApplicationInfo ai = games.get(gi);
                    String pkg = ai.packageName;
                    String label = labels.get(gi);
                    android.graphics.drawable.Drawable icon = icons.get(gi);

                    LinearLayout cardRow = new LinearLayout(ctx);
                    cardRow.setOrientation(LinearLayout.VERTICAL);
                    cardRow.setPadding(Math.round(12 * d), Math.round(11 * d), Math.round(12 * d), Math.round(11 * d));
                    GradientDrawable rbg = new GradientDrawable();
                    rbg.setColor(colCard2);
                    rbg.setCornerRadius(14 * d);
                    rbg.setStroke(Math.round(1 * d), colStroke);
                    cardRow.setBackground(rbg);
                    LinearLayout.LayoutParams crlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    crlp.bottomMargin = Math.round(8 * d);
                    cardRow.setLayoutParams(crlp);

                    LinearLayout top = new LinearLayout(ctx);
                    top.setOrientation(LinearLayout.HORIZONTAL);
                    top.setGravity(Gravity.CENTER_VERTICAL);
                    ImageView iv = new ImageView(ctx);
                    LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Math.round(30 * d), Math.round(30 * d));
                    ilp.rightMargin = Math.round(10 * d);
                    iv.setLayoutParams(ilp);
                    if (icon != null) iv.setImageDrawable(icon);
                    top.addView(iv);

                    TextView nameTv = new TextView(ctx);
                    nameTv.setText(label);
                    nameTv.setTextColor(colText);
                    nameTv.setTextSize(13.5f);
                    nameTv.setTypeface(null, Typeface.BOLD);
                    nameTv.setSingleLine(true);
                    nameTv.setEllipsize(TextUtils.TruncateAt.END);
                    top.addView(nameTv);
                    cardRow.addView(top);

                    LinearLayout pillsRow = new LinearLayout(ctx);
                    pillsRow.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams prl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    prl.topMargin = Math.round(9 * d);
                    pillsRow.setLayoutParams(prl);

                    List<Integer> hzVals = new ArrayList<>();
                    hzVals.add(0);
                    hzVals.add(60);
                    if (panelMaxHz >= 85) hzVals.add(90);
                    if (panelMaxHz >= 115) hzVals.add(120);
                    final TextView[] pillViews = new TextView[hzVals.size()];
                    final Runnable[] refreshPills = new Runnable[1];
                    refreshPills[0] = () -> {
                        int curHz = ShizukuBridge.getSavedGameTargetHz(ctx, pkg);
                        for (int idx = 0; idx < hzVals.size(); idx++) {
                            boolean act = (curHz == hzVals.get(idx));
                            TextView pv = pillViews[idx];
                            pv.setTextColor(act ? colOnAccent : colSec);
                            pv.setBackground(buildPillRipple(act ? colAccent : colCard, !act, colStroke, colRipple, d));
                        }
                    };
                    for (int idx = 0; idx < hzVals.size(); idx++) {
                        final int hzVal = hzVals.get(idx);
                        TextView pv = new TextView(ctx);
                        pv.setText(hzVal == 0 ? "Auto" : (hzVal + " Hz"));
                        pv.setTextSize(11f);
                        pv.setTypeface(null, Typeface.BOLD);
                        pv.setGravity(Gravity.CENTER);
                        pv.setClickable(true);
                        pv.setFocusable(true);
                        pv.setPadding(Math.round(6 * d), Math.round(8 * d), Math.round(6 * d), Math.round(8 * d));
                        LinearLayout.LayoutParams pvl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                        if (idx < hzVals.size() - 1) pvl.rightMargin = Math.round(6 * d);
                        pv.setLayoutParams(pvl);
                        AnimationHelper.attachPressScale(pv);
                        pv.setOnClickListener(v -> {
                            HapticFeedback.tap(v);
                            if (hzVal > 0 && !RootHandler.isRooted() && !ShizukuBridge.isReady()) {
                                Toast.makeText(ctx, Lang.t(ctx, "Enable Shizuku or Root to lock Refresh Rate", "Aktifkan Shizuku atau Root untuk kunci Refresh Rate"), Toast.LENGTH_SHORT).show();
                                return;
                            }
                            ShizukuBridge.setSavedGameTargetHz(ctx, pkg, hzVal);
                            com.ilmi.termon.config.ProfileState.syncAllSurfaces(ctx);
                            refreshPills[0].run();
                            if (hzVal > 0 && !hasUsageStatsPerm(ctx)) {
                                Toast.makeText(ctx, Lang.t(ctx, "Target " + hzVal + " Hz saved. Enable Usage Access to apply automatically on launch", "Target " + hzVal + " Hz disimpan. Aktifkan Usage Access agar otomatis jalan saat game dibuka"), Toast.LENGTH_LONG).show();
                            }
                            if (onUpdated != null) onUpdated.run();
                        });
                        pillViews[idx] = pv;
                        pillsRow.addView(pv);
                    }
                    refreshPills[0].run();
                    cardRow.addView(pillsRow);
                    listBox.addView(cardRow);
                }
                if (isContextAlive(ctx)) { try { dlg.show(); } catch (Throwable ignored) {} }
            });
        }).start();
    }

    private static void openGameDeckHzChoice(Context ctx, String pkg, String label, int panelMaxHz, Runnable onUpdated) {
        List<String> opts = new ArrayList<>();
        List<Integer> vals = new ArrayList<>();
        opts.add(Lang.t(ctx, "Follow System (Auto)", "Ikuti Sistem (Auto)")); vals.add(0);
        opts.add(Lang.t(ctx, "Lock 60 Hz (Stable · Cool)", "Kunci 60 Hz (Stabil · Adem)")); vals.add(60);
        if (panelMaxHz >= 85) { opts.add("Target 90 Hz"); vals.add(90); }
        if (panelMaxHz >= 115) { opts.add("Target 120 Hz"); vals.add(120); }
        int curHz = ShizukuBridge.getSavedGameTargetHz(ctx, pkg);
        int selIdx = Math.max(0, vals.indexOf(curHz));
        BottomSheetHelper.showOptions(
            ctx,
            "Target Hz · " + label,
            Lang.t(ctx, "Automatically applied when this game launches.", "Otomatis diterapkan saat game ini dibuka."),
            opts.toArray(new String[0]),
            selIdx,
            which -> {
                if (which < 0 || which >= vals.size()) return;
                ShizukuBridge.setSavedGameTargetHz(ctx, pkg, vals.get(which));
                if (onUpdated != null) onUpdated.run();
            }
        );
    }

    public static void openGameResolutionDialog(Context ctx, Handler handler, Runnable onUpdated) {
        if (!isContextAlive(ctx)) return;
        final Context appCtx = ctx.getApplicationContext();
        final Handler postHandler = handler != null ? handler : new Handler(android.os.Looper.getMainLooper());
        new Thread(() -> {
            PackageManager pm = appCtx.getPackageManager();
            List<ApplicationInfo> games = listInstalledGames(appCtx);
            List<String> labels = new ArrayList<>(games.size());
            List<android.graphics.drawable.Drawable> icons = new ArrayList<>(games.size());
            for (ApplicationInfo ai : games) {
                labels.add(String.valueOf(pm.getApplicationLabel(ai)));
                android.graphics.drawable.Drawable ic = null;
                try { ic = pm.getApplicationIcon(ai); } catch (Throwable ignored) {}
                icons.add(ic);
            }
            postHandler.post(() -> {
                if (!isContextAlive(ctx)) return;
                float d = ctx.getResources().getDisplayMetrics().density;
                LinearLayout listBox = new LinearLayout(ctx);
                listBox.setOrientation(LinearLayout.VERTICAL);
                BottomSheetDialog dlg = createThemedSheet(
                    ctx,
                    Lang.t(ctx, "Game Resolution", "Resolusi Game"),
                    Lang.t(ctx, "Select a game and set its render scale. Changes apply immediately without restarting the game.", "Pilih game lalu tentukan skala render. Perubahan langsung diterapkan tanpa restart game."),
                    listBox
                );

                if (games.isEmpty()) {
                    listBox.addView(buildEmptyGamesState(
                        ctx,
                        Lang.t(ctx, "No games detected yet", "Belum ada game terdeteksi"),
                        Lang.t(ctx, "Install games on this device to configure per-game resolution scaling.", "Pasang game di perangkat ini untuk mengatur skala resolusi per game."),
                        d
                    ));
                    if (isContextAlive(ctx)) { try { dlg.show(); } catch (Throwable ignored) {} }
                    return;
                }

                for (int gi = 0; gi < games.size(); gi++) {
                    ApplicationInfo ai = games.get(gi);
                    String pkg = ai.packageName;
                    String label = labels.get(gi);
                    android.graphics.drawable.Drawable icon = icons.get(gi);
                    float curScale = ShizukuBridge.getSavedGameResolution(ctx, pkg);
                    String curTxt = curScale < 0.99f ? String.format(Locale.US, "%.2fx", curScale) : Lang.t(ctx, "Default", "Bawaan");

                    LinearLayout row = buildGameRow(ctx, icon, label, curTxt, curScale < 0.99f, d);
                    row.setOnClickListener(rv -> {
                        HapticFeedback.tap(rv);
                        dlg.dismiss();
                        openScaleChoiceForGame(ctx, pkg, label, postHandler, onUpdated);
                    });
                    listBox.addView(row);
                }
                if (isContextAlive(ctx)) { try { dlg.show(); } catch (Throwable ignored) {} }
            });
        }).start();
    }

    private static void openScaleChoiceForGame(Context ctx, String pkg, String label, Handler handler, Runnable onUpdated) {
        String[] labels = {Lang.t(ctx, "Default (100%)", "Bawaan (100%)"), Lang.t(ctx, "0.75x (Sharp · Light)", "0.75x (Tajam · Ringan)"), Lang.t(ctx, "0.65x (Balanced · Anti Lag)", "0.65x (Balanced · Anti Lag)"), Lang.t(ctx, "0.50x (Maximum Light)", "0.50x (Maksimal Ringan)")};
        float[] vals = {1.0f, 0.75f, 0.65f, 0.50f};
        float cur = ShizukuBridge.getSavedGameResolution(ctx, pkg);
        int selIdx = 0;
        for (int i = 1; i < vals.length; i++) {
            if (Math.abs(cur - vals[i]) < 0.04f) selIdx = i;
        }
        BottomSheetHelper.showOptions(
            ctx,
            Lang.t(ctx, "Resolution · ", "Resolusi · ") + label,
            Lang.t(ctx, "Lower scale reduces GPU load in heavy scenes.", "Skala lebih rendah meringankan beban GPU di area berat."),
            labels,
            selIdx,
            which -> {
                if (which < 0 || which >= vals.length) return;
                float chosen = vals[which];
                new Thread(() -> {
                    String err = ShizukuBridge.setPerGameResolutionWithVerify(ctx, pkg, chosen);
                    if (handler != null) {
                        handler.post(() -> {
                            if (!isContextAlive(ctx)) return;
                            if (onUpdated != null) onUpdated.run();
                            if (err != null && !err.isEmpty()) {
                                Toast.makeText(ctx, err, Toast.LENGTH_SHORT).show();
                                return;
                            }
                            if (isContextAlive(ctx)) {
                                String msg = chosen < 0.99f
                                    ? Lang.t(ctx, "Resolution " + String.format(Locale.US, "%.2fx", chosen) + " ready for " + label, "Resolusi " + String.format(Locale.US, "%.2fx", chosen) + " siap untuk " + label)
                                    : Lang.t(ctx, "Resolution for " + label + " reset to 100%", "Resolusi " + label + " dikembalikan ke 100%");
                                Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                }).start();
            }
        );
    }

    private static LinearLayout buildGameRow(Context ctx, android.graphics.drawable.Drawable icon, String label, String pillTxt, boolean active, float d) {
        int colCard2 = ContextCompat.getColor(ctx, R.color.card2);
        int colStroke = ContextCompat.getColor(ctx, R.color.stroke);
        int colText = ContextCompat.getColor(ctx, R.color.text);
        int colSec = ContextCompat.getColor(ctx, R.color.text_secondary);
        int colAccent = ContextCompat.getColor(ctx, R.color.accent);
        int colOnAccent = ContextCompat.getColor(ctx, R.color.on_accent);

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Math.round(12 * d), Math.round(11 * d), Math.round(12 * d), Math.round(11 * d));
        GradientDrawable rowBg = new GradientDrawable();
        rowBg.setColor(colCard2);
        rowBg.setCornerRadius(14 * d);
        rowBg.setStroke(Math.round(1 * d), active ? colAccent : colStroke);
        row.setBackground(rowBg);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = Math.round(8 * d);
        row.setLayoutParams(rlp);

        ImageView iv = new ImageView(ctx);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Math.round(34 * d), Math.round(34 * d));
        ilp.rightMargin = Math.round(11 * d);
        iv.setLayoutParams(ilp);
        if (icon != null) iv.setImageDrawable(icon);
        row.addView(iv);

        TextView nameTv = new TextView(ctx);
        nameTv.setText(label);
        nameTv.setTextColor(colText);
        nameTv.setTextSize(13.5f);
        nameTv.setTypeface(null, Typeface.BOLD);
        nameTv.setSingleLine(true);
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        nameTv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(nameTv);

        TextView pill = new TextView(ctx);
        pill.setText(pillTxt);
        pill.setTextColor(active ? colOnAccent : colSec);
        pill.setTextSize(11f);
        pill.setTypeface(null, Typeface.BOLD);
        pill.setPadding(Math.round(10 * d), Math.round(4 * d), Math.round(10 * d), Math.round(4 * d));
        GradientDrawable pbg = new GradientDrawable();
        pbg.setColor(active ? colAccent : ContextCompat.getColor(ctx, R.color.card));
        pbg.setCornerRadius(8 * d);
        if (!active) pbg.setStroke(Math.round(1 * d), colStroke);
        pill.setBackground(pbg);
        row.addView(pill);

        AnimationHelper.attachPressScale(row);
        return row;
    }
}
