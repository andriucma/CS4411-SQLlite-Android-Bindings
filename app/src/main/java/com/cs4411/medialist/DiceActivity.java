package com.cs4411.medialist;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;

import com.cs4411.medialist.MovieCatalog.Movie;
import com.cs4411.medialist.ScrimNavigation.Destination;
import com.cs4411.medialist.database.WatchlistRepository;

import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

public final class DiceActivity extends Activity {
    private static final int RECENT_LIMIT = 64;
    private static final int REQUEST_SIGN_IN = 1;
    private static final long NO_ACCOUNT = -1;
    private static final long NO_PICK = -1;

    private record Pick(Movie movie, Bitmap poster, List<String> genres, boolean saved, boolean watched) {}

    private final ScreenTasks screenTasks = new ScreenTasks(this);
    private final ArrayDeque<Long> recentIds = new ArrayDeque<>();
    private MovieCatalog catalog;
    private MovieReelView reel;
    private View reelSpace;
    private ScrollView resultScroll;
    private Button rollButton;
    private Button addButton;
    private Button watchedButton;
    private TextView status;
    private ImageView poster;
    private TextView title;
    private TextView movieMetadata;
    private TextView synopsis;
    private long accountId;
    private long pendingSaveId = NO_PICK;
    private boolean saveAfterRestore;
    private Pick activePick;
    private boolean saved;
    private boolean watched;
    private boolean busy;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_dice);
        accountId = currentAccount();
        catalog = new MovieCatalog(this);

        reel = findViewById(R.id.dice_reel);
        reelSpace = findViewById(R.id.dice_reel_space);
        resultScroll = findViewById(R.id.dice_result_scroll);
        rollButton = findViewById(R.id.dice_roll_button);
        addButton = findViewById(R.id.dice_add_watchlist);
        watchedButton = findViewById(R.id.dice_mark_watched);
        status = findViewById(R.id.dice_status);
        poster = findViewById(R.id.dice_poster);
        title = findViewById(R.id.dice_movie_title);
        movieMetadata = findViewById(R.id.dice_movie_meta);
        synopsis = findViewById(R.id.dice_synopsis);

        poster.setClipToOutline(true);
        if (Build.VERSION.SDK_INT >= 28) {
            findViewById(R.id.dice_heading).setAccessibilityHeading(true);
            title.setAccessibilityHeading(true);
        }
        ScrimNavigation.setupStandaloneTab(this, Destination.DICE);
        rollButton.setOnClickListener(view -> rollMovie());
        addButton.setOnClickListener(view -> addToWatchlist());
        watchedButton.setOnClickListener(view -> markWatched());
        applyWindowInsets();

        screenTasks.run(catalog::reelPosters, reel::setPosters, () -> {});
        if (state != null) {
            restoreState(state);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putLong("pick", activePick == null ? NO_PICK : activePick.movie().id());
        outState.putLong("pending_save", pendingSaveId);
        outState.putBoolean("watched", watched);
        long[] ids = new long[recentIds.size()];
        int index = 0;
        for (long id : recentIds) {
            ids[index++] = id;
        }
        outState.putLongArray("recent", ids);
    }

    @Override
    protected void onDestroy() {
        reel.cancelRoll();
        screenTasks.shutdown();
        super.onDestroy();
    }

    private void applyWindowInsets() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            View root = findViewById(R.id.dice_screen_root);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                var safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
            root.requestApplyInsets();
        }
    }

    private void restoreState(Bundle state) {
        long[] ids = state.getLongArray("recent");
        if (ids != null) {
            for (long id : ids) {
                rememberRoll(id);
            }
        }
        pendingSaveId = state.getLong("pending_save", NO_PICK);
        long id = state.getLong("pick", NO_PICK);
        if (id == NO_PICK) {
            return;
        }
        busy = true;
        updateButtons();
        long account = accountId;
        boolean guestWatched = state.getBoolean("watched");
        screenTasks.run(() -> makePick(catalog.movie(id), account, guestWatched),
                restored -> {
                    busy = false;
                    if (restored != null) {
                        reel.restorePoster(restored.poster());
                        showPick(restored, false);
                        if (saveAfterRestore) {
                            saveAfterRestore = false;
                            finishPendingSave();
                        }
                    }
                    updateButtons();
                }, this::showLoadError);
    }

    private void rollMovie() {
        if (busy) {
            return;
        }
        busy = true;
        status.setVisibility(View.GONE);
        rollButton.setText(R.string.dice_rolling);
        resultScroll.animate().cancel();
        resultScroll.setAlpha(1f);
        resultScroll.setVisibility(View.GONE);
        reelSpace.setVisibility(View.VISIBLE);
        reel.showResult(false, true);
        updateButtons();

        List<Long> recentMovieIds = new ArrayList<>(recentIds);
        int year = LocalDate.now().getYear();
        long account = accountId;
        screenTasks.run(() -> makePick(catalog.rollMovie(account, year, recentMovieIds), account, false),
                pick -> {
                    if (pick == null) {
                        finishUnsuccessfulRoll(R.string.dice_no_eligible_movies);
                        return;
                    }
                    reel.playRoll(pick.poster(), () -> {
                        busy = false;
                        rememberRoll(pick.movie().id());
                        showPick(pick, true);
                        reel.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    });
                }, () -> finishUnsuccessfulRoll(R.string.dice_load_error));
    }

    private Pick makePick(Movie movie, long account, boolean guestWatched) {
        if (movie == null) {
            return null;
        }
        boolean hasSaved = account != NO_ACCOUNT && watchlist().containsMovie(account, movie.id());
        boolean hasWatched = account == NO_ACCOUNT ? guestWatched
                : hasSaved && catalog.isWatched(account, movie.id());
        return new Pick(movie, catalog.poster(movie.id()), catalog.genres(movie.id()), hasSaved, hasWatched);
    }

    private void finishUnsuccessfulRoll(int message) {
        busy = false;
        if (activePick != null) {
            reelSpace.setVisibility(View.GONE);
            resultScroll.setVisibility(View.VISIBLE);
            reel.showResult(true, true);
        }
        rollButton.setText(activePick == null ? R.string.dice_roll : R.string.dice_reroll);
        showStatus(message);
        updateButtons();
    }

    private void rememberRoll(long id) {
        if (recentIds.size() == RECENT_LIMIT) {
            recentIds.removeFirst();
        }
        recentIds.addLast(id);
    }

    private void showPick(Pick pick, boolean animate) {
        activePick = pick;
        saved = pick.saved();
        watched = pick.watched();
        Movie movie = pick.movie();
        title.setText(movie.title());
        movieMetadata.setText(MoviePresentation.yearAndGenres(this, movie, pick.genres()));
        synopsis.setText(MoviePresentation.synopsis(this, movie));
        MoviePresentation.showPoster(poster, pick.poster());

        reelSpace.setVisibility(View.GONE);
        resultScroll.setVisibility(View.VISIBLE);
        resultScroll.scrollTo(0, 0);
        reel.showResult(true, animate);
        if (animate && ValueAnimator.areAnimatorsEnabled()) {
            resultScroll.setAlpha(0f);
            resultScroll.animate().alpha(1f).setDuration(220).start();
        } else {
            resultScroll.setAlpha(1f);
        }
        rollButton.setText(R.string.dice_reroll);
        updateButtons();
    }

    @SuppressWarnings("deprecation")
    private void addToWatchlist() {
        if (busy || saved || activePick == null || pendingSaveId != NO_PICK) {
            return;
        }
        if (accountId == NO_ACCOUNT) {
            pendingSaveId = activePick.movie().id();
            updateButtons();
            Intent intent = new Intent(this, MainActivity.class).putExtra(MainActivity.SIGN_IN_FOR_MEDIA, true);
            startActivityForResult(intent, REQUEST_SIGN_IN);
            return;
        }
        saveCurrentPick();
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int request, int resultCode, Intent data) {
        super.onActivityResult(request, resultCode, data);
        if (request != REQUEST_SIGN_IN) {
            return;
        }
        if (resultCode != RESULT_OK || currentAccount() == NO_ACCOUNT) {
            pendingSaveId = NO_PICK;
            updateButtons();
            return;
        }
        accountId = currentAccount();
        if (activePick == null) {
            saveAfterRestore = true;
        } else {
            finishPendingSave();
        }
    }

    private void finishPendingSave() {
        long movieId = pendingSaveId;
        pendingSaveId = NO_PICK;
        if (activePick != null && activePick.movie().id() == movieId) {
            saveCurrentPick();
        }
    }

    private void saveCurrentPick() {
        long movieId = activePick.movie().id();
        long account = accountId;
        status.setVisibility(View.GONE);
        busy = true;
        updateButtons();
        screenTasks.run(() -> {
            watchlist().addMovie(account, movieId);
            return catalog.isWatched(account, movieId);
        }, alreadyWatched -> {
            busy = false;
            saved = true;
            watched = alreadyWatched;
            updateButtons();
        }, this::showWatchlistError);
    }

    private void markWatched() {
        if (busy || watched || activePick == null) {
            return;
        }
        if (accountId == NO_ACCOUNT) {
            watched = true;
            updateButtons();
            return;
        }
        long movieId = activePick.movie().id();
        long account = accountId;
        status.setVisibility(View.GONE);
        busy = true;
        updateButtons();
        screenTasks.run(() -> WatchlistActions.saveAsWatched(this, account, movieId), success -> {
            busy = false;
            watched = success;
            saved = saved || success;
            if (!success) {
                showStatus(R.string.watchlist_error);
            }
            updateButtons();
        }, this::showWatchlistError);
    }

    private long currentAccount() {
        return getSharedPreferences("filmvault_session", MODE_PRIVATE).getLong("account_id", NO_ACCOUNT);
    }

    private WatchlistRepository watchlist() {
        return new WatchlistRepository(getApplicationContext());
    }

    private void updateButtons() {
        rollButton.setEnabled(!busy);
        addButton.setEnabled(!busy && !saved && pendingSaveId == NO_PICK);
        addButton.setText(saved ? R.string.in_watchlist : R.string.add_to_watchlist);
        watchedButton.setEnabled(!busy && !watched);
        watchedButton.setText(watched ? R.string.watched : R.string.already_watched);
    }

    private void showLoadError() {
        busy = false;
        showStatus(R.string.dice_load_error);
        updateButtons();
    }

    private void showWatchlistError() {
        busy = false;
        showStatus(R.string.watchlist_error);
        updateButtons();
    }

    private void showStatus(int message) {
        status.setText(message);
        status.setVisibility(View.VISIBLE);
    }
}
