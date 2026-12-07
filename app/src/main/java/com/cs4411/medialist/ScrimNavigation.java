package com.cs4411.medialist;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;

import java.util.function.Consumer;

final class ScrimNavigation {
    private static final String EXTRA_DESTINATION = "com.cs4411.medialist.DESTINATION";
    private static final Destination[] BOTTOM_TABS = {
            Destination.HOME, Destination.BROWSE, Destination.SWIPE, Destination.DICE,
            Destination.LISTS
    };

    enum Destination {
        HOME(R.string.home, R.drawable.ic_home, R.id.nav_home),
        BROWSE(R.string.browse, R.drawable.ic_browse, R.id.nav_browse),
        LISTS(R.string.lists, R.drawable.ic_list, R.id.nav_watchlist),
        DICE(R.string.dice, R.drawable.ic_dice, R.id.nav_dice),
        SWIPE(R.string.swipe_tab, R.drawable.ic_swipe, R.id.nav_swipe),
        PROFILE(R.string.profile, R.drawable.ic_profile, View.NO_ID);

        final int labelRes;
        final int iconRes;
        final int tabId;

        Destination(int labelRes, int iconRes, int tabId) {
            this.labelRes = labelRes;
            this.iconRes = iconRes;
            this.tabId = tabId;
        }
    }

    private ScrimNavigation() {}

    static void setupBar(Activity activity, LinearLayout bar, Destination active,
                         Consumer<Destination> onSelect) {
        ColorStateList tint = activity.getColorStateList(R.color.nav_tint);
        for (Destination destination : BOTTOM_TABS) {
            Button tab = new Button(activity);
            tab.setId(destination.tabId);
            tab.setText(destination.labelRes);
            tab.setTextColor(tint);
            tab.setCompoundDrawablesWithIntrinsicBounds(0, destination.iconRes, 0, 0);
            tab.setCompoundDrawableTintList(tint);
            tab.setCompoundDrawablePadding(dp(activity, 3));
            tab.setGravity(Gravity.CENTER);
            tab.setTextSize(11);
            tab.setMaxLines(2);
            tab.setAllCaps(false);
            tab.setMinWidth(0);
            tab.setMinimumWidth(0);
            tab.setMinimumHeight(dp(activity, 48));
            tab.setPadding(dp(activity, 2), dp(activity, 7), dp(activity, 2), dp(activity, 7));
            tab.setBackgroundResource(R.drawable.nav_item);
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            layout.setMarginStart(dp(activity, 2));
            layout.setMarginEnd(dp(activity, 2));
            bar.addView(tab, layout);
            tab.setOnClickListener(view -> onSelect.accept(destination));
        }
        select(bar, active);
    }

    static void select(LinearLayout bar, Destination active) {
        for (Destination destination : BOTTOM_TABS) {
            bar.findViewById(destination.tabId).setSelected(destination == active);
        }
    }

    static boolean openStandaloneTab(Activity from, Destination destination) {
        Class<? extends Activity> activity = switch (destination) {
            case DICE -> DiceActivity.class;
            case SWIPE -> SwipeActivity.class;
            default -> null;
        };
        if (activity == null) {
            return false;
        }
        from.startActivity(new Intent(from, activity).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION));
        return true;
    }

    static void setupStandaloneTab(Activity activity, Destination current) {
        setupBar(activity, activity.findViewById(R.id.navigation), current,
                target -> switchTab(activity, current, target));
        activity.findViewById(R.id.open_profile).setOnClickListener(view ->
                switchTab(activity, current, Destination.PROFILE));
    }

    private static void switchTab(Activity from, Destination current, Destination target) {
        if (current == target) {
            return;
        }
        if (openStandaloneTab(from, target)) {
            from.finish();
            return;
        }
        Intent intent = new Intent(from, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra(EXTRA_DESTINATION, target.name());
        returnToMainTab(from, intent);
    }

    @SuppressWarnings("deprecation")
    private static void returnToMainTab(Activity from, Intent intent) {
        // CLEAR_TOP closes the current activity when it brings MainActivity back.
        if (Build.VERSION.SDK_INT >= 34) {
            from.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0);
        }
        from.startActivity(intent);
        if (Build.VERSION.SDK_INT < 34) {
            from.overridePendingTransition(0, 0);
        }
    }

    static Destination mainDestination(Intent intent) {
        String target = intent.getStringExtra(EXTRA_DESTINATION);
        if (target == null) {
            return null;
        }
        return switch (target) {
            case "HOME" -> Destination.HOME;
            case "BROWSE" -> Destination.BROWSE;
            case "LISTS" -> Destination.LISTS;
            case "PROFILE" -> Destination.PROFILE;
            default -> null;
        };
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

}
