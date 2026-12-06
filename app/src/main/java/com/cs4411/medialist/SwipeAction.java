package com.cs4411.medialist;

enum SwipeAction {
    DISMISS(R.string.swipe_dismiss, R.string.swipe_dismiss_accessible, R.color.coral, R.drawable.ic_swipe_left),
    TO_WATCH(R.string.to_watch, R.string.swipe_to_watch_accessible, R.color.brand_lime, R.drawable.ic_swipe_right),
    WATCHED(R.string.watched, R.string.swipe_watched_accessible, R.color.swipe_watched, R.drawable.ic_swipe_up);

    final int title;
    final int description;
    final int color;
    final int icon;

    SwipeAction(int title, int description, int color, int icon) {
        this.title = title;
        this.description = description;
        this.color = color;
        this.icon = icon;
    }
}
