package com.cs4411.medialist;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.cs4411.medialist.MovieCatalog.Movie;
import com.cs4411.medialist.ScrimNavigation.Destination;
import com.cs4411.medialist.database.WatchlistRepository;

import java.time.LocalDate;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class SwipeActivity extends Activity {
    private static final int REQUEST_SIGN_IN = 1;
    private static final long GUEST = -1;
    private static final long NO_FILM = -1;

    private record Film(Movie movie, Bitmap poster, List<String> genres) {}

    private final ScreenTasks screenTasks = new ScreenTasks(this);
    private final Button[] actions = new Button[SwipeAction.values().length];
    private MovieCatalog catalog;
    private SwipeCardView card;
    private ImageView poster;
    private ImageView nextPoster;
    private View nextCard;
    private View nextShade;
    private View stackBase;
    private TextView title;
    private TextView movieMetadata;
    private TextView synopsis;
    private View messagePanel;
    private TextView message;
    private Button retry;
    private long accountId;
    private Film currentFilm;
    private Film queuedFilm;
    private int previewRequestId;
    private boolean busy;
    private boolean exitAnimationFinished;
    private boolean saveFinished;
    private boolean saveSucceeded;
    private SwipeAction pendingAction;
    private SwipeAction highlightedAction;
    private long pendingMovieId = NO_FILM;
    private boolean resumeActionWhenLoaded;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_swipe);
        catalog = new MovieCatalog(this);
        accountId = currentAccount();
        card = findViewById(R.id.swipe_card);
        poster = findViewById(R.id.swipe_poster);
        nextPoster = findViewById(R.id.swipe_next_poster);
        nextCard = findViewById(R.id.swipe_next_card);
        nextShade = findViewById(R.id.swipe_next_shade);
        stackBase = findViewById(R.id.swipe_stack_base);
        title = findViewById(R.id.swipe_movie_title);
        movieMetadata = findViewById(R.id.swipe_movie_meta);
        synopsis = findViewById(R.id.swipe_movie_synopsis);
        messagePanel = findViewById(R.id.swipe_message_panel);
        message = findViewById(R.id.swipe_message);
        retry = findViewById(R.id.swipe_retry);

        card.setActionListener(this::performAction);
        card.setMotionListener(this::updateDeckMotion);
        nextCard.setClipToOutline(true);
        nextPoster.setScaleX(1.045f);
        nextPoster.setScaleY(1.045f);
        retry.setOnClickListener(view -> loadFilm(NO_FILM));
        if (Build.VERSION.SDK_INT >= 28) {
            findViewById(R.id.swipe_heading).setAccessibilityHeading(true);
            title.setAccessibilityHeading(true);
        }
        setupActions();
        ScrimNavigation.setupStandaloneTab(this, Destination.SWIPE);
        applyWindowInsets();

        if (state != null) {
            String pending = state.getString("pending_action");
            pendingAction = pending == null ? null : SwipeAction.valueOf(pending);
            pendingMovieId = state.getLong("pending_film", NO_FILM);
        }
        loadFilm(state == null ? NO_FILM : state.getLong("current_film", NO_FILM));
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putLong("current_film", currentFilm == null ? NO_FILM : currentFilm.movie().id());
        outState.putLong("pending_film", pendingMovieId);
        if (pendingAction != null) {
            outState.putString("pending_action", pendingAction.name());
        }
    }

    @Override
    protected void onDestroy() {
        screenTasks.shutdown();
        super.onDestroy();
    }

    private void applyWindowInsets() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            View root = findViewById(R.id.swipe_screen_root);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                var safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
            root.requestApplyInsets();
        }
    }

    private void setupActions() {
        LinearLayout bar = findViewById(R.id.swipe_actions);
        addAction(bar, SwipeAction.DISMISS, R.id.swipe_dismiss_button);
        addAction(bar, SwipeAction.WATCHED, R.id.swipe_watched_button);
        addAction(bar, SwipeAction.TO_WATCH, R.id.swipe_to_watch_button);
    }

    private void addAction(LinearLayout bar, SwipeAction action, int id) {
        int color = getColor(action.color);
        Button button = new Button(this);
        button.setId(id);
        button.setText(action.title);
        button.setTextColor(ColorStateList.valueOf(color));
        button.setContentDescription(getString(action.description));
        button.setAllCaps(false);
        button.setTextSize(12);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinimumHeight(dp(62));
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(4), dp(8), dp(4), dp(8));
        button.setCompoundDrawablePadding(dp(5));
        button.setCompoundDrawablesWithIntrinsicBounds(0, action.icon, 0, 0);
        button.setCompoundDrawableTintList(ColorStateList.valueOf(color));

        GradientDrawable highlighted = buttonShape(color, 62, 216);
        GradientDrawable enabled = buttonShape(color, 23, 106);
        GradientDrawable disabled = buttonShape(color, 10, 39);
        StateListDrawable surfaces = new StateListDrawable();
        surfaces.addState(new int[]{android.R.attr.state_activated}, highlighted);
        surfaces.addState(new int[]{-android.R.attr.state_enabled}, disabled);
        surfaces.addState(new int[0], enabled);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(withAlpha(color, 70)), surfaces, null));

        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        layout.setMarginStart(dp(4));
        layout.setMarginEnd(dp(4));
        bar.addView(button, layout);
        button.setOnClickListener(view -> performAction(action));
        actions[action.ordinal()] = button;
    }

    private GradientDrawable buttonShape(int color, int fillAlpha, int strokeAlpha) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(withAlpha(color, fillAlpha));
        shape.setCornerRadius(dp(20));
        shape.setStroke(dp(1), withAlpha(color, strokeAlpha));
        return shape;
    }

    private int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private void loadFilm(long restoreId) {
        busy = true;
        showMessage(R.string.loading, false);
        updateActions();

        long account = accountId;
        Set<String> dismissed = dismissedFor(account);
        int year = LocalDate.now().getYear();
        screenTasks.run(() -> {
            Movie movie = restoreId == NO_FILM || dismissed.contains(Long.toString(restoreId))
                    || (account != GUEST && watchlist().containsMovie(account, restoreId))
                    ? null : catalog.movie(restoreId);
            if (movie == null) {
                movie = catalog.nextSwipeMovie(account, year, dismissed, NO_FILM);
            }
            return makeFilm(movie);
        }, film -> {
            busy = false;
            if (film == null) {
                showMessage(R.string.swipe_empty, false);
                updateActions();
            } else {
                showFilm(film, restoreId != film.movie().id(), false);
            }
        }, () -> {
            busy = false;
            showMessage(R.string.swipe_load_error, true);
            updateActions();
        });
    }

    private Film makeFilm(Movie movie) {
        return movie == null ? null : new Film(movie, catalog.poster(movie.id()), catalog.genres(movie.id()));
    }

    private void showFilm(Film film, boolean animate, boolean promoted) {
        currentFilm = film;
        queuedFilm = null;
        messagePanel.setVisibility(View.GONE);
        stackBase.setVisibility(View.VISIBLE);
        nextCard.setVisibility(View.INVISIBLE);
        card.setVisibility(View.VISIBLE);
        MoviePresentation.showPoster(poster, film.poster());
        title.setText(film.movie().title());
        movieMetadata.setText(MoviePresentation.yearAndGenres(this, film.movie(), film.genres()));
        synopsis.setText(MoviePresentation.synopsis(this, film.movie()));
        card.showIncoming(animate, promoted);
        updateActions();

        if (resumeActionWhenLoaded) {
            resumeActionWhenLoaded = false;
            applyPendingAction();
        } else {
            queueNext();
        }
    }

    private void queueNext() {
        long currentId = currentFilm.movie().id();
        long account = accountId;
        int generation = ++previewRequestId;
        Set<String> dismissed = dismissedFor(account);
        int year = LocalDate.now().getYear();
        screenTasks.run(() -> makeFilm(catalog.nextSwipeMovie(account, year, dismissed, currentId)), next -> {
            if (generation == previewRequestId && next != null) {
                queuedFilm = next;
                MoviePresentation.showPoster(nextPoster, next.poster());
                nextCard.setVisibility(View.VISIBLE);
            }
        }, () -> {});
    }

    private void updateDeckMotion(SwipeAction cue, float lift) {
        float lifted = lift * (2f - lift);
        float scale = 0.94f + 0.06f * lifted;
        nextCard.setTranslationY(dp(13) * (1f - lifted));
        nextCard.setScaleX(scale);
        nextCard.setScaleY(scale);
        nextShade.setAlpha(0.56f * (1f - lifted));
        stackBase.setAlpha(1f - 0.52f * lifted);
        if (highlightedAction != cue) {
            highlightedAction = cue;
            for (SwipeAction action : SwipeAction.values()) {
                Button button = actions[action.ordinal()];
                boolean highlighted = action == cue;
                button.setActivated(highlighted);
                button.setAlpha(button.isEnabled() || highlighted ? 1f : 0.58f);
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void performAction(SwipeAction action) {
        if (busy || currentFilm == null || pendingAction != null) {
            return;
        }
        long id = currentFilm.movie().id();
        if (accountId == GUEST && action != SwipeAction.DISMISS) {
            pendingAction = action;
            pendingMovieId = id;
            card.settleBack();
            updateActions();
            Intent intent = new Intent(this, MainActivity.class).putExtra(MainActivity.SIGN_IN_FOR_MEDIA, true);
            startActivityForResult(intent, REQUEST_SIGN_IN);
            return;
        }

        busy = true;
        exitAnimationFinished = false;
        saveFinished = false;
        saveSucceeded = false;
        updateActions();
        card.flyOut(action, () -> {
            exitAnimationFinished = true;
            finishAction();
        });
        long account = accountId;
        screenTasks.run(() -> commit(action, id, account), success -> {
            saveSucceeded = success;
            saveFinished = true;
            finishAction();
        }, () -> {
            saveFinished = true;
            finishAction();
        });
    }

    private boolean commit(SwipeAction action, long movieId, long account) {
        return switch (action) {
            case DISMISS -> {
                Set<String> dismissed = dismissedFor(account);
                dismissed.add(Long.toString(movieId));
                swipePreferences().edit().putStringSet(dismissedKey(account), dismissed).apply();
                yield true;
            }
            case TO_WATCH -> {
                watchlist().addMovie(account, movieId);
                yield true;
            }
            case WATCHED -> WatchlistActions.saveAsWatched(this, account, movieId);
        };
    }

    private void finishAction() {
        // Keep the next card in place until the animation and the save both finish.
        if (!exitAnimationFinished || !saveFinished) {
            return;
        }
        busy = false;
        if (!saveSucceeded) {
            card.settleBack();
            updateActions();
            Toast.makeText(this, R.string.watchlist_error, Toast.LENGTH_SHORT).show();
            return;
        }

        currentFilm = null;
        previewRequestId++;
        Film next = queuedFilm;
        queuedFilm = null;
        if (next == null) {
            loadFilm(NO_FILM);
        } else {
            showFilm(next, true, nextCard.getVisibility() == View.VISIBLE);
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int request, int resultCode, Intent data) {
        super.onActivityResult(request, resultCode, data);
        if (request != REQUEST_SIGN_IN) {
            return;
        }
        if (resultCode != RESULT_OK || currentAccount() == GUEST) {
            pendingAction = null;
            pendingMovieId = NO_FILM;
            updateActions();
            return;
        }

        accountId = currentAccount();
        queuedFilm = null;
        previewRequestId++;
        nextCard.setVisibility(View.INVISIBLE);
        if (currentFilm == null) {
            resumeActionWhenLoaded = true;
        } else {
            applyPendingAction();
        }
    }

    private void applyPendingAction() {
        SwipeAction action = pendingAction;
        long id = pendingMovieId;
        pendingAction = null;
        pendingMovieId = NO_FILM;
        if (action != null && currentFilm != null && currentFilm.movie().id() == id) {
            performAction(action);
        } else {
            updateActions();
            if (currentFilm != null) {
                queueNext();
            }
        }
    }

    private long currentAccount() {
        return getSharedPreferences("filmvault_session", MODE_PRIVATE).getLong("account_id", GUEST);
    }

    private Set<String> dismissedFor(long account) {
        return new HashSet<>(swipePreferences().getStringSet(dismissedKey(account), Collections.emptySet()));
    }

    private String dismissedKey(long account) {
        return "dismissed_" + account;
    }

    private SharedPreferences swipePreferences() {
        return getSharedPreferences("scrim_swipe", MODE_PRIVATE);
    }

    private WatchlistRepository watchlist() {
        return new WatchlistRepository(getApplicationContext());
    }

    private void showMessage(int label, boolean canRetry) {
        card.setVisibility(View.INVISIBLE);
        nextCard.setVisibility(View.INVISIBLE);
        stackBase.setVisibility(View.INVISIBLE);
        messagePanel.setVisibility(View.VISIBLE);
        message.setText(label);
        retry.setVisibility(canRetry ? View.VISIBLE : View.GONE);
    }

    private void updateActions() {
        boolean enabled = !busy && currentFilm != null && pendingAction == null;
        card.setInputEnabled(enabled);
        for (Button action : actions) {
            action.setEnabled(enabled);
            action.setAlpha(enabled || action.isActivated() ? 1f : 0.58f);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
