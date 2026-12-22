package com.ilmi.termon.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.ilmi.termon.R;
import com.ilmi.termon.ui.fragment.DashboardFragment;
import com.ilmi.termon.ui.fragment.GamingFragment;
import com.ilmi.termon.utils.HapticFeedback;
import com.ilmi.termon.utils.Lang;
import com.ilmi.termon.utils.PermissionHelper;

public class DashboardActivity extends AppCompatActivity {
    private static final String STATE_CURRENT_TAB_ID = "current_tab_id";
    private static final int[] TAB_NAV_IDS = {R.id.nav_dashboard, R.id.nav_gaming};
    private static final PathInterpolator TITLE_EASE_OUT = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    private MaterialToolbar toolbar;
    private ViewPager2 viewPager;
    private BottomNavigationView bottomNav;
    private int currentTab = 0;
    private int currentTabId = R.id.nav_dashboard;
    private boolean syncingNav = false;

    private String getTabTitle(int position) {
        return position == 1
            ? Lang.t(this, "Performance", "Performa")
            : Lang.t(this, "Home", "Beranda");
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_dashboard);

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        View root = findViewById(R.id.dashboard_root);
        if (root != null) {
            ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return WindowInsetsCompat.CONSUMED;
            });
        }

        if (savedInstanceState == null) {
            PermissionHelper.requestNotifications(this);
        }
        com.ilmi.termon.config.ProfileState.syncBootResetIfNeeded(this);
        com.ilmi.termon.utils.BootAnimationManager.ensureAutoInstalled(this);

        toolbar = findViewById(R.id.toolbar);
        viewPager = findViewById(R.id.view_pager);
        bottomNav = findViewById(R.id.bottom_nav);

        if (savedInstanceState != null) {
            currentTabId = savedInstanceState.getInt(STATE_CURRENT_TAB_ID, R.id.nav_dashboard);
        }
        currentTab = currentTabId == R.id.nav_gaming ? 1 : 0;
        if (toolbar != null) toolbar.setTitle(getTabTitle(currentTab));

        viewPager.setAdapter(new FragmentStateAdapter(this) {
            @NonNull
            @Override
            public Fragment createFragment(int position) {
                if (position == 1) return new GamingFragment();
                return new DashboardFragment();
            }

            @Override
            public int getItemCount() {
                return 2;
            }
        });
        viewPager.setOffscreenPageLimit(1);
        if (viewPager.getChildCount() > 0 && viewPager.getChildAt(0) instanceof androidx.recyclerview.widget.RecyclerView) {
            viewPager.getChildAt(0).setOverScrollMode(View.OVER_SCROLL_NEVER);
        }
        viewPager.setPageTransformer((page, position) -> {
            float absPos = Math.min(1f, Math.abs(position));
            page.setAlpha(1f - (absPos * 0.12f));
            float sc = 1f - (absPos * 0.015f);
            page.setScaleX(sc);
            page.setScaleY(sc);
            page.setTranslationX(absPos >= 1f ? 0f : -position * page.getWidth() * 0.04f);
        });

        viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {

            @Override
            public void onPageSelected(int position) {
                if (position < 0 || position > 1) return;
                currentTab = position;
                currentTabId = TAB_NAV_IDS[position];
                animateToolbarTitle(getTabTitle(position));
                if (bottomNav != null && bottomNav.getSelectedItemId() != TAB_NAV_IDS[position]) {
                    syncingNav = true;
                    bottomNav.setSelectedItemId(TAB_NAV_IDS[position]);
                    syncingNav = false;
                    View navItemView = findViewById(TAB_NAV_IDS[position]);
                    if (navItemView != null) AnimationHelper.popView(navItemView);
                }
            }
        });

        bottomNav.setOnItemSelectedListener(this::onNavItemSelected);
        syncingNav = true;
        viewPager.setCurrentItem(currentTab, false);
        bottomNav.setSelectedItemId(currentTabId);
        syncingNav = false;
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_CURRENT_TAB_ID, currentTabId);
    }

    private TextView findToolbarTitleView() {
        if (toolbar == null) return null;
        CharSequence title = toolbar.getTitle();
        TextView fallback = null;
        for (int i = 0; i < toolbar.getChildCount(); i++) {
            View child = toolbar.getChildAt(i);
            if (child instanceof TextView) {
                TextView tv = (TextView) child;
                if (title != null && title.equals(tv.getText())) return tv;
                if (fallback == null) fallback = tv;
            }
        }
        return fallback;
    }

    private void animateToolbarTitle(String newTitle) {
        if (toolbar == null) return;
        CharSequence cur = toolbar.getTitle();
        if (cur != null && cur.toString().equals(newTitle)) return;
        toolbar.setTitle(newTitle);
        if (!AnimationHelper.animationsEnabled()) return;
        TextView titleView = findToolbarTitleView();
        if (titleView == null) return;
        float dy = 4f * getResources().getDisplayMetrics().density;
        titleView.animate().cancel();
        titleView.setAlpha(0.35f);
        titleView.setTranslationY(dy);
        titleView.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(160L)
            .setInterpolator(TITLE_EASE_OUT)
            .start();
    }

    private boolean onNavItemSelected(@NonNull MenuItem item) {
        if (syncingNav) return true;
        int id = item.getItemId();
        View navItemView = findViewById(id);
        if (navItemView != null) {
            HapticFeedback.tap(navItemView);
            AnimationHelper.popView(navItemView);
        }
        if (id == R.id.nav_dashboard) {
            currentTab = 0;
            currentTabId = R.id.nav_dashboard;
            viewPager.setCurrentItem(0, true);
            return true;
        } else if (id == R.id.nav_gaming) {
            currentTab = 1;
            currentTabId = R.id.nav_gaming;
            viewPager.setCurrentItem(1, true);
            return true;
        } else if (id == R.id.nav_security) {
            startActivity(new Intent(this, SecurityNetworkActivity.class));
            applyOpenTabTransition();
            return false;
        } else if (id == R.id.nav_ai) {
            startActivity(new Intent(this, AgentActivity.class));
            applyOpenTabTransition();
            return false;
        } else if (id == R.id.nav_settings) {
            startActivity(new Intent(this, SettingsActivity.class));
            applyOpenTabTransition();
            return false;
        }
        return false;
    }

    private void applyOpenTabTransition() {
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.tab_enter_right, R.anim.tab_exit_left);
        } else {
            overridePendingTransition(R.anim.tab_enter_right, R.anim.tab_exit_left);
        }
    }
}
