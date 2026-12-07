package com.cs4411.medialist;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteConstraintException;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import com.cs4411.medialist.MovieCatalog.Genre;
import com.cs4411.medialist.MovieCatalog.HomeSelection;
import com.cs4411.medialist.MovieCatalog.Movie;
import com.cs4411.medialist.ScrimNavigation.Destination;
import com.cs4411.medialist.database.AccountRepository;
import com.cs4411.medialist.database.WatchlistRepository;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledThreadPoolExecutor;

public final class MainActivity extends Activity {
    static final String SIGN_IN_FOR_MEDIA = "com.cs4411.medialist.SIGN_IN_FOR_MEDIA";
    private static final long GUEST = -1;

    private enum Auth { LOGIN, REGISTER }

    private record BrowseData(List<Movie> movies, List<Genre> genres) {}
    private record Details(List<String> genres, Movie savedMovie) {}
    private record AuthResult(long accountId, int error) {}
    private record PosterRequest(long movieId, Future<?> task) {}

    private final ScreenTasks screenTasks = new ScreenTasks(this);
    private final ScheduledThreadPoolExecutor posterWorker = new ScheduledThreadPoolExecutor(2);
    private final LruCache<Long, Bitmap> posters = new LruCache<>(12 * 1024 * 1024) {
        @Override
        protected int sizeOf(Long id, Bitmap bitmap) {
            return bitmap.getAllocationByteCount();
        }
    };
    private LinearLayout content;
    private LinearLayout navigation;
    private ScrollView scroll;
    private LinearLayout browseScreen;
    private GridView browseGrid;
    private TextView browseCount;
    private TextView browseNoResults;
    private EditText browseSearch;
    private View browseSearchClear;
    private LinearLayout browseGenreRow;
    private EditText browseFromYear;
    private EditText browseToYear;
    private View watchlistScreen;
    private ListView watchlistFilms;
    private LinearLayout watchlistStatus;
    private final Set<Long> pendingWatchlistMoves = new HashSet<>();
    private int watchlistPosition;
    private int watchlistOffset;
    private View back;
    private View brandLockup;
    private ImageButton profileShortcut;
    private TextView toolbarTitle;
    private MovieCatalog catalog;
    private SharedPreferences session;
    private HomeSelection homeSelection;
    private List<Movie> browseMovies;
    private List<Movie> searchResults;
    private List<Movie> shownBrowseMovies;
    private List<Genre> browseGenres;
    private String browseQuery = "";
    private final Set<Long> selectedGenres = new HashSet<>();
    private Integer fromYear;
    private Integer toYear;
    private int searchGeneration;
    private HorizontalScrollView popularRail;
    private HorizontalScrollView genreRail;
    private int homeGeneration;
    private boolean homeLoading;
    private int featuredPage;
    private int homeScrollPosition;
    private int homeRailOffset;
    private int genreRailOffset;
    private int browsePosition;
    private int browseOffset;
    private Destination selectedTab = Destination.HOME;
    private Movie selectedMovie;
    private Auth auth;
    private boolean authPending;
    private boolean signInForMedia;
    private boolean showingWatched;
    private long accountId;
    private int screenVersion;
    private OnBackInvokedCallback backCallback;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);

        posterWorker.setRemoveOnCancelPolicy(true);
        catalog = new MovieCatalog(this);
        session = getSharedPreferences("filmvault_session", MODE_PRIVATE);
        accountId = session.getLong("account_id", GUEST);
        signInForMedia = getIntent().getBooleanExtra(SIGN_IN_FOR_MEDIA, false);
        if (getLastNonConfigurationInstance() instanceof HomeSelection retainedHome) {
            homeSelection = retainedHome;
        }

        content = findViewById(R.id.content);
        navigation = findViewById(R.id.navigation);
        scroll = findViewById(R.id.scroll);
        browseScreen = findViewById(R.id.browse_screen);
        browseGrid = findViewById(R.id.browse_grid);
        browseCount = findViewById(R.id.browse_count);
        watchlistScreen = findViewById(R.id.watchlist_screen);
        watchlistFilms = findViewById(R.id.watchlist_films);
        watchlistFilms.setItemsCanFocus(true);
        watchlistStatus = findViewById(R.id.watchlist_status);
        browseNoResults = findViewById(R.id.browse_no_results);
        browseSearch = findViewById(R.id.browse_search);
        browseSearchClear = findViewById(R.id.browse_search_clear);
        browseGenreRow = findViewById(R.id.browse_genres);
        browseFromYear = findViewById(R.id.browse_from_year);
        browseToYear = findViewById(R.id.browse_to_year);
        browseGrid.setOnItemClickListener((parent, view, position, id) -> {
            hideKeyboard();
            openMovie((Movie) parent.getItemAtPosition(position));
        });
        back = findViewById(R.id.back);
        brandLockup = findViewById(R.id.brand_lockup);
        profileShortcut = findViewById(R.id.open_profile);
        profileShortcut.setOnClickListener(view -> showTab(Destination.PROFILE));
        toolbarTitle = findViewById(R.id.toolbar_title);
        if (Build.VERSION.SDK_INT >= 28) {
            toolbarTitle.setAccessibilityHeading(true);
            brandLockup.setAccessibilityHeading(true);
        }
        back.setOnClickListener(view -> closeScreen());

        applyWindowInsets();
        ScrimNavigation.setupBar(this, navigation, selectedTab, this::navigate);
        if (state != null) {
            selectedTab = Destination.valueOf(state.getString("tab", Destination.HOME.name()));
            browsePosition = state.getInt("browse_position");
            browseOffset = state.getInt("browse_offset");
            browseQuery = state.getString("browse_query", "");
            fromYear = parseYear(state.getString("browse_from_year", ""));
            toYear = parseYear(state.getString("browse_to_year", ""));
            long[] savedGenres = state.getLongArray("browse_genres");
            if (savedGenres != null) {
                for (long genreId : savedGenres) {
                    selectedGenres.add(genreId);
                }
            }
            if (homeSelection != null) {
                featuredPage = state.getInt("featured_page");
                homeScrollPosition = state.getInt("home_scroll");
                homeRailOffset = state.getInt("home_rail");
                genreRailOffset = state.getInt("genre_rail");
            }
            showingWatched = state.getBoolean("showing_watched");
            watchlistPosition = state.getInt("watchlist_position");
            watchlistOffset = state.getInt("watchlist_offset");
            String authMode = state.getString("auth_mode");
            auth = authMode == null || accountId != GUEST ? null : Auth.valueOf(authMode);
        }
        setupBrowseSearch();
        Destination requested = ScrimNavigation.mainDestination(getIntent());
        if (state == null && requested != null && !signInForMedia) {
            selectedTab = requested;
        }
        if (signInForMedia) {
            if (accountId != GUEST) {
                setResult(RESULT_OK);
                finish();
                return;
            }
            if (auth == null) {
                auth = Auth.LOGIN;
            }
        }
        render();
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        long resumedAccount = session.getLong("account_id", GUEST);
        boolean accountChanged = resumedAccount != accountId;
        if (accountChanged) {
            accountId = resumedAccount;
            showingWatched = false;
            watchlistPosition = 0;
            watchlistOffset = 0;
        }
        homeGeneration++;
        homeLoading = false;
        homeSelection = null;
        featuredPage = 0;
        homeScrollPosition = 0;
        homeRailOffset = 0;
        genreRailOffset = 0;
        popularRail = null;
        genreRail = null;
        if (isHomeVisible() || accountChanged || watchlistScreen.isShown()) {
            render();
        }
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return homeSelection;
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        rememberBrowsePosition();
        rememberHomePosition();
        rememberWatchlistPosition();
        outState.putString("tab", selectedTab.name());
        outState.putInt("browse_position", browsePosition);
        outState.putInt("browse_offset", browseOffset);
        outState.putString("browse_query", browseQuery);
        outState.putString("browse_from_year", fromYear == null ? "" : fromYear.toString());
        outState.putString("browse_to_year", toYear == null ? "" : toYear.toString());
        long[] savedGenres = new long[selectedGenres.size()];
        int next = 0;
        for (long genreId : selectedGenres) {
            savedGenres[next++] = genreId;
        }
        outState.putLongArray("browse_genres", savedGenres);
        outState.putInt("featured_page", featuredPage);
        outState.putInt("home_scroll", homeScrollPosition);
        outState.putInt("home_rail", homeRailOffset);
        outState.putInt("genre_rail", genreRailOffset);
        outState.putBoolean("showing_watched", showingWatched);
        outState.putInt("watchlist_position", watchlistPosition);
        outState.putInt("watchlist_offset", watchlistOffset);
        if (auth != null) {
            outState.putString("auth_mode", auth.name());
        }
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onDestroy() {
        screenTasks.shutdown();
        posterWorker.shutdownNow();
        super.onDestroy();
    }

    private void applyWindowInsets() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            View layout = findViewById(R.id.screen_root);
            layout.setOnApplyWindowInsetsListener((view, insets) -> {
                var safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                var keyboard = insets.getInsets(WindowInsets.Type.ime());
                view.setPadding(safe.left, safe.top, safe.right,
                        Math.max(safe.bottom, keyboard.bottom));
                return insets;
            });
            layout.requestApplyInsets();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        Destination destination = ScrimNavigation.mainDestination(intent);
        if (!signInForMedia && destination != null) {
            showTab(destination);
        }
    }

    private void navigate(Destination destination) {
        if (!ScrimNavigation.openStandaloneTab(this, destination)) {
            showTab(destination);
        }
    }

    private void showTab(Destination tab) {
        hideKeyboard();
        selectedTab = tab;
        selectedMovie = null;
        auth = null;
        render();
    }

    private void openMovie(Movie movie) {
        selectedMovie = movie;
        render();
    }

    private void openAuth(Auth mode) {
        hideKeyboard();
        auth = mode;
        render();
    }

    private boolean canGoBack() {
        return auth != null || selectedMovie != null;
    }

    private void closeScreen() {
        hideKeyboard();
        if (signInForMedia) {
            finish();
            return;
        }
        if (auth != null) {
            auth = null;
        } else {
            selectedMovie = null;
        }
        render();
    }

    // Android 13+ uses the system gesture callback registered in updateBackNavigation.
    @SuppressLint("GestureBackNavigation")
    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (canGoBack()) {
            closeScreen();
        } else {
            super.onBackPressed();
        }
    }

    private void updateBackNavigation(boolean showBack) {
        back.setVisibility(showBack ? View.VISIBLE : View.GONE);
        if (Build.VERSION.SDK_INT >= 33) {
            if (showBack && backCallback == null) {
                backCallback = this::closeScreen;
                getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
            } else if (!showBack && backCallback != null) {
                getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
                backCallback = null;
            }
        }
    }

    private void render() {
        screenVersion++;
        rememberBrowsePosition();
        rememberHomePosition();
        rememberWatchlistPosition();
        pendingWatchlistMoves.clear();
        watchlistScreen.setVisibility(View.GONE);
        watchlistFilms.setAdapter(null);
        popularRail = null;
        genreRail = null;
        browseScreen.setVisibility(View.GONE);
        scroll.setVisibility(View.VISIBLE);
        content.removeAllViews();
        scroll.scrollTo(0, 0);
        boolean subpage = canGoBack();
        updateBackNavigation(subpage);
        boolean home = !subpage && selectedTab == Destination.HOME;
        brandLockup.setVisibility(home ? View.VISIBLE : View.GONE);
        findViewById(R.id.brand_header_spacer).setVisibility(home ? View.VISIBLE : View.GONE);
        profileShortcut.setVisibility(subpage ? View.GONE : View.VISIBLE);
        toolbarTitle.setVisibility(home ? View.GONE : View.VISIBLE);
        navigation.setVisibility(auth == null ? View.VISIBLE : View.GONE);
        ScrimNavigation.select(navigation, selectedTab);

        if (auth != null) {
            toolbarTitle.setText(auth == Auth.LOGIN ? R.string.sign_in : R.string.create_account);
            showAuthForm();
        } else if (selectedMovie != null) {
            toolbarTitle.setText(R.string.film_details);
            showDetails(selectedMovie);
        } else {
            toolbarTitle.setText(selectedTab == Destination.HOME ? R.string.app_name : selectedTab.labelRes);
            switch (selectedTab) {
                case HOME -> showHome();
                case BROWSE -> showBrowse();
                case LISTS -> showWatchlist();
                case PROFILE -> showProfile();
            }
        }
    }

    private void showHome() {
        if (homeSelection == null) {
            showLoading();
            loadHome();
            return;
        }

        if (homeSelection.featured().isEmpty()) {
            showPanel(R.drawable.ic_film, R.string.browse_films, R.string.catalog_empty,
                    R.string.browse_all, () -> showTab(Destination.BROWSE));
        } else {
            FeaturedCarousel carousel = (FeaturedCarousel) getLayoutInflater()
                    .inflate(R.layout.home_featured, content, false);
            for (Movie movie : homeSelection.featured()) {
                addHero(carousel, movie);
            }
            carousel.startAt(featuredPage, position -> featuredPage = position);
            content.addView(carousel);
        }
        addHomeWatchlist();
        popularRail = addHomeCollection(getString(R.string.popular_picks),
                homeSelection.popular(), true, homeRailOffset);
        genreRail = addHomeCollection(getString(R.string.genre_spotlight, homeSelection.genre()),
                homeSelection.spotlight(), false, genreRailOffset);

        int version = screenVersion;
        scroll.post(() -> {
            if (isCurrent(version)) {
                scroll.scrollTo(0, homeScrollPosition);
            }
        });
    }

    private void loadHome() {
        if (homeLoading) {
            return;
        }
        homeLoading = true;
        int generation = homeGeneration;
        screenTasks.run(catalog::homeSelection, selection -> {
            if (generation != homeGeneration) {
                return;
            }
            homeLoading = false;
            homeSelection = selection;
            if (isHomeVisible()) {
                render();
            }
        }, () -> {
            if (generation != homeGeneration) {
                return;
            }
            homeLoading = false;
            if (isHomeVisible()) {
                showLoadError(screenVersion);
            }
        });
    }

    private boolean isHomeVisible() {
        return selectedTab == Destination.HOME && !canGoBack();
    }

    private void rememberHomePosition() {
        if (popularRail != null || genreRail != null) {
            homeScrollPosition = scroll.getScrollY();
            if (popularRail != null) {
                homeRailOffset = popularRail.getScrollX();
            }
            if (genreRail != null) {
                genreRailOffset = genreRail.getScrollX();
            }
        }
    }

    private void showBrowse() {
        if (browseMovies == null) {
            int version = screenVersion;
            showLoading();
            screenTasks.run(() -> new BrowseData(catalog.allMovies(), catalog.allGenres()), data -> {
                browseMovies = data.movies();
                browseGenres = data.genres();
                if (isCurrent(version)) {
                    render();
                }
            }, () -> showLoadError(version));
            return;
        }
        if (browseMovies.isEmpty()) {
            showPanel(R.drawable.ic_film, R.string.browse_films, R.string.browse_empty, 0, null);
            return;
        }
        scroll.setVisibility(View.GONE);
        browseScreen.setVisibility(View.VISIBLE);
        if (browseGenreRow.getChildCount() == 0) {
            addGenreChips();
        }
        if (filtering() && searchResults == null) {
            runSearch();
        }
        showBrowseMovies();
    }

    private boolean filtering() {
        return !browseQuery.isEmpty() || !selectedGenres.isEmpty() || fromYear != null || toYear != null;
    }

    private static final long ALL_GENRES = -1;

    /**
     * Adds one chip per genre, after an "All genres" chip. Tapping a genre adds it to
     * the filter or takes it out again; "All genres" clears the filter.
     */
    private void addGenreChips() {
        addGenreChip(ALL_GENRES, getString(R.string.all_genres));
        for (Genre genre : browseGenres) {
            addGenreChip(genre.id(), genre.name());
        }
    }

    private void addGenreChip(long genreId, String name) {
        TextView chip = new TextView(this);
        chip.setText(name);
        chip.setTag(genreId);
        chip.setTextColor(getColorStateList(R.color.watchlist_segment_text));
        chip.setTextSize(14);
        chip.setGravity(Gravity.CENTER);
        chip.setBackgroundResource(R.drawable.filter_chip);
        chip.setPadding(dp(14), 0, dp(14), 0);
        chip.setMinHeight(dp(40));
        chip.setFocusable(true);
        chip.setSelected(isGenreChipSelected(genreId));
        chip.setOnClickListener(view -> toggleGenre(genreId));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.setMarginEnd(dp(8));
        browseGenreRow.addView(chip, params);
    }

    private boolean isGenreChipSelected(long genreId) {
        return genreId == ALL_GENRES ? selectedGenres.isEmpty() : selectedGenres.contains(genreId);
    }

    private void toggleGenre(long genreId) {
        if (genreId == ALL_GENRES) {
            if (selectedGenres.isEmpty()) {
                return;
            }
            selectedGenres.clear();
        } else if (!selectedGenres.remove(genreId)) {
            selectedGenres.add(genreId);
        }
        for (int i = 0; i < browseGenreRow.getChildCount(); i++) {
            View chip = browseGenreRow.getChildAt(i);
            chip.setSelected(isGenreChipSelected((long) chip.getTag()));
        }
        applyBrowseFilter();
    }

    /** Reloads the grid from the top for the current search text and genre. */
    private void applyBrowseFilter() {
        browsePosition = 0;
        browseOffset = 0;
        searchResults = null;
        if (filtering()) {
            runSearch();
        } else {
            searchGeneration++;
            showBrowseMovies();
        }
    }

    private String noResultsMessage() {
        if (browseQuery.isEmpty()) {
            return getString(R.string.filter_empty);
        }
        boolean onlyText = selectedGenres.isEmpty() && fromYear == null && toYear == null;
        return getString(onlyText ? R.string.search_empty : R.string.search_empty_filtered, browseQuery);
    }

    /** A year counts once all four digits are typed; anything else means no limit. */
    private static Integer parseYear(String text) {
        return text.length() == 4 ? Integer.valueOf(text) : null;
    }

    private void setupYearField(EditText field, Integer year, boolean isFromYear) {
        field.setText(year == null ? "" : year.toString());
        field.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable text) {
                Integer typed = parseYear(text.toString());
                if (java.util.Objects.equals(typed, isFromYear ? fromYear : toYear)) {
                    return;
                }
                if (isFromYear) {
                    fromYear = typed;
                } else {
                    toYear = typed;
                }
                applyBrowseFilter();
            }
        });
    }

    private void setupBrowseSearch() {
        setupYearField(browseFromYear, fromYear, true);
        setupYearField(browseToYear, toYear, false);
        browseSearch.setText(browseQuery);
        browseSearchClear.setVisibility(browseQuery.isEmpty() ? View.GONE : View.VISIBLE);
        browseSearchClear.setOnClickListener(view -> browseSearch.setText(""));
        browseSearch.setOnEditorActionListener((view, action, event) -> {
            hideKeyboard();
            return true;
        });
        browseSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable text) {
                browseSearchClear.setVisibility(text.length() == 0 ? View.GONE : View.VISIBLE);
                String query = text.toString().trim();
                if (query.equals(browseQuery)) {
                    return;
                }
                browseQuery = query;
                applyBrowseFilter();
            }
        });
    }

    /** Runs the current search text and genre in the background; only the latest search is shown. */
    private void runSearch() {
        int generation = ++searchGeneration;
        String query = browseQuery;
        List<Long> genres = new ArrayList<>(selectedGenres);
        // If the years were typed the wrong way round, search the range between them anyway.
        boolean swapped = fromYear != null && toYear != null && fromYear > toYear;
        Integer from = swapped ? toYear : fromYear;
        Integer to = swapped ? fromYear : toYear;
        screenTasks.run(() -> catalog.search(query, genres, from, to), movies -> showSearchResults(generation, movies),
                () -> showSearchResults(generation, new ArrayList<>()));
    }

    private void showSearchResults(int generation, List<Movie> movies) {
        if (generation != searchGeneration) {
            return;
        }
        searchResults = movies;
        if (browseScreen.getVisibility() == View.VISIBLE) {
            showBrowseMovies();
        }
    }

    /** Fills the grid with the search results, or the whole catalog when nothing is being filtered. */
    private void showBrowseMovies() {
        List<Movie> movies = filtering() ? searchResults : browseMovies;
        if (movies == null) {
            return; // A search is running; keep the current films until it finishes.
        }
        if (movies != shownBrowseMovies) {
            shownBrowseMovies = movies;
            browseGrid.setAdapter(new MovieAdapter(movies, R.layout.movie_card, this::bindMovieCard));
        }
        int count = movies.size();
        browseCount.setText(getResources().getQuantityString(R.plurals.film_count, count, count));
        browseNoResults.setText(noResultsMessage());
        browseNoResults.setVisibility(count == 0 ? View.VISIBLE : View.GONE);
        browseGrid.setVisibility(count == 0 ? View.GONE : View.VISIBLE);
        if (count > 0) {
            browseGrid.setSelectionFromTop(Math.min(browsePosition, count - 1), browseOffset);
        }
    }

    private void rememberBrowsePosition() {
        if (browseScreen.getVisibility() == View.VISIBLE && browseGrid.getChildCount() > 0) {
            browsePosition = browseGrid.getFirstVisiblePosition();
            browseOffset = browseGrid.getChildAt(0).getTop() - browseGrid.getPaddingTop();
        }
    }

    private void showDetails(Movie movie) {
        View detail = getLayoutInflater().inflate(R.layout.movie_detail, content, false);
        content.addView(detail);
        detail.findViewById(R.id.detail_art_frame).setClipToOutline(true);
        bindPoster(detail.findViewById(R.id.detail_art), movie);
        TextView title = detail.findViewById(R.id.detail_title);
        title.setText(movie.title());
        if (Build.VERSION.SDK_INT >= 28) {
            title.setAccessibilityHeading(true);
        }
        ((TextView) detail.findViewById(R.id.detail_year)).setText(MoviePresentation.releaseYear(this, movie));
        ((TextView) detail.findViewById(R.id.detail_overview)).setText(
                MoviePresentation.synopsis(this, movie));

        LinearLayout actions = detail.findViewById(R.id.detail_actions);
        showLoading(actions);
        loadDetailInfo(detail, actions, movie);
    }

    private void loadDetailInfo(View detail, LinearLayout actions, Movie movie) {
        int version = screenVersion;
        long currentAccount = accountId;
        screenTasks.run(() -> new Details(catalog.genres(movie.id()),
                currentAccount == GUEST ? null : savedMovie(currentAccount, movie.id())), details -> {
            if (!isCurrent(version)) {
                return;
            }
            bindGenres(detail, details.genres());
            if (currentAccount == GUEST) {
                actions.removeAllViews();
                addButton(actions, R.string.sign_in_to_save, true, 0, () -> openAuth(Auth.LOGIN));
            } else {
                bindWatchlistActions(actions, movie, details.savedMovie(), currentAccount);
            }
        }, () -> {
            if (isCurrent(version)) {
                actions.removeAllViews();
                actions.addView(text(getString(R.string.load_error),
                        android.R.style.TextAppearance_Material_Body1));
                addButton(actions, R.string.retry, false, 10, () -> {
                    actions.removeAllViews();
                    showLoading(actions);
                    loadDetailInfo(detail, actions, movie);
                });
            }
        });
    }

    private void bindGenres(View detail, List<String> names) {
        LinearLayout row = detail.findViewById(R.id.detail_genres);
        row.removeAllViews();
        detail.findViewById(R.id.detail_genre_scroll).setVisibility(
                names.isEmpty() ? View.GONE : View.VISIBLE);
        for (String name : names) {
            TextView chip = new TextView(this);
            chip.setText(name);
            chip.setTextColor(getColor(R.color.cream));
            chip.setTextSize(13);
            chip.setBackgroundResource(R.drawable.genre_chip);
            chip.setPadding(dp(12), dp(6), dp(12), dp(6));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.setMarginEnd(dp(8));
            row.addView(chip, params);
        }
    }

    private void bindWatchlistActions(LinearLayout actions, Movie movie, Movie saved, long currentAccount) {
        actions.removeAllViews();
        if (saved == null) {
            addButton(actions, R.string.add_to_watchlist, true, 0, () -> editDetailWatchlist(
                    actions, movie, currentAccount,
                    () -> watchlist().addMovie(currentAccount, movie.id())));
            addButton(actions, R.string.already_watched, false, 8, () -> editDetailWatchlist(
                    actions, movie, currentAccount,
                    () -> WatchlistActions.saveAsWatched(this, currentAccount, movie.id())));
            return;
        }

        TextView status = new TextView(this);
        status.setText(getString(R.string.saved_status, getString(R.string.in_watchlist),
                getString(saved.watched() ? R.string.watched : R.string.to_watch)));
        status.setTextColor(getColor(R.color.brand_lime));
        status.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_check, 0, 0, 0);
        status.setCompoundDrawableTintList(ColorStateList.valueOf(getColor(R.color.brand_lime)));
        status.setCompoundDrawablePadding(dp(8));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        actions.addView(status, verticalParams(0));

        boolean markWatched = !saved.watched();
        addButton(actions, markWatched ? R.string.mark_watched : R.string.mark_unwatched,
                true, 10, () -> editDetailWatchlist(actions, movie, currentAccount,
                        () -> watchlist().setWatched(currentAccount, movie.id(), markWatched)));
        addButton(actions, R.string.remove_from_watchlist, R.style.Scrim_Button_Quiet, 4,
                () -> editDetailWatchlist(actions, movie, currentAccount,
                        () -> watchlist().removeMovie(currentAccount, movie.id())));
    }

    private void editDetailWatchlist(LinearLayout actions, Movie movie, long currentAccount,
                                     Callable<Boolean> update) {
        for (int index = 0; index < actions.getChildCount(); index++) {
            if (actions.getChildAt(index) instanceof Button button) {
                button.setEnabled(false);
            }
        }
        int version = screenVersion;
        updateWatchlist(update, () -> screenTasks.run(
                () -> savedMovie(currentAccount, movie.id()), saved -> {
                    if (isCurrent(version)) {
                        bindWatchlistActions(actions, movie, saved, currentAccount);
                    }
                }, () -> {
                    if (isCurrent(version)) {
                        actions.removeAllViews();
                        addButton(actions, R.string.retry, false, 0, this::render);
                    }
                }));
    }

    private void updateWatchlist(Callable<Boolean> update, Runnable refresh) {
        int version = screenVersion;
        screenTasks.run(update, success -> {
            if (isCurrent(version)) {
                if (!success) {
                    Toast.makeText(this, R.string.watchlist_error, Toast.LENGTH_SHORT).show();
                }
                refresh.run();
            }
        }, () -> {
            if (isCurrent(version)) {
                Toast.makeText(this, R.string.watchlist_error, Toast.LENGTH_SHORT).show();
                refresh.run();
            }
        });
    }

    private void showWatchlist() {
        scroll.setVisibility(View.GONE);
        watchlistScreen.setVisibility(View.VISIBLE);
        findViewById(R.id.watchlist_overview).setVisibility(View.GONE);
        findViewById(R.id.watchlist_filter).setVisibility(View.GONE);
        resetWatchlistStatus();
        if (accountId == GUEST) {
            showPanel(watchlistStatus, R.drawable.ic_list, R.string.watchlist_guest_title,
                    R.string.watchlist_sign_in_body, R.string.sign_in, () -> openAuth(Auth.LOGIN));
            return;
        }

        showLoading(watchlistStatus);
        loadWatchlist();
    }

    private void loadWatchlist() {
        int version = screenVersion;
        long currentAccount = accountId;
        screenTasks.run(() -> savedMovies(currentAccount), movies -> {
            if (isCurrent(version)) {
                renderWatchlist(movies, currentAccount, false);
            }
        }, () -> {
            if (isCurrent(version)) {
                resetWatchlistStatus();
                showPanel(watchlistStatus, R.drawable.ic_list, R.string.load_error, 0,
                        R.string.retry, this::showWatchlist);
            }
        });
    }

    private void resetWatchlistStatus() {
        watchlistFilms.setVisibility(View.GONE);
        watchlistStatus.removeAllViews();
        ScrollView statusScroll = findViewById(R.id.watchlist_status_scroll);
        statusScroll.setVisibility(View.VISIBLE);
        statusScroll.scrollTo(0, 0);
    }

    private void rememberWatchlistPosition() {
        View firstFilm = watchlistFilms.getChildAt(0);
        if (watchlistFilms.isShown() && firstFilm != null) {
            watchlistPosition = watchlistFilms.getFirstVisiblePosition();
            watchlistOffset = firstFilm.getTop() - watchlistFilms.getPaddingTop();
        }
    }

    private void renderWatchlist(List<Movie> movies, long currentAccount, boolean animate) {
        List<Movie> visible = new ArrayList<>();
        int watched = 0;
        for (Movie movie : movies) {
            if (movie.watched()) {
                watched++;
            }
            if (movie.watched() == showingWatched) {
                visible.add(movie);
            }
        }

        findViewById(R.id.watchlist_overview).setVisibility(movies.isEmpty() ? View.GONE : View.VISIBLE);
        TextView progressLabel = findViewById(R.id.watchlist_progress_label);
        progressLabel.setText(getString(R.string.watchlist_progress, watched, movies.size()));
        ProgressBar progress = findViewById(R.id.watchlist_progress_bar);
        progress.setMax(Math.max(1, movies.size()));
        progress.setProgress(watched, ValueAnimator.areAnimatorsEnabled());

        View segments = findViewById(R.id.watchlist_filter);
        segments.setVisibility(View.VISIBLE);
        bindWatchlistSegment(segments.findViewById(R.id.show_to_watch), R.string.to_watch,
                movies.size() - watched, !showingWatched,
                () -> switchWatchlistSegment(false, movies, currentAccount));
        bindWatchlistSegment(segments.findViewById(R.id.show_watched), R.string.watched,
                watched, showingWatched, () -> switchWatchlistSegment(true, movies, currentAccount));

        watchlistFilms.animate().cancel();
        watchlistFilms.setAlpha(1f);
        watchlistFilms.setTranslationY(0);
        if (visible.isEmpty()) {
            watchlistFilms.setAdapter(null);
            resetWatchlistStatus();
            showEmptyWatchlist(movies.isEmpty());
            return;
        }

        findViewById(R.id.watchlist_status_scroll).setVisibility(View.GONE);
        watchlistFilms.setVisibility(View.VISIBLE);
        watchlistFilms.setAdapter(new MovieAdapter(visible, R.layout.watchlist_row,
                (row, movie) -> bindWatchlistRow(row, movie, currentAccount)));
        watchlistFilms.setSelectionFromTop(Math.min(watchlistPosition, visible.size() - 1), watchlistOffset);
        if (animate && ValueAnimator.areAnimatorsEnabled()) {
            watchlistFilms.setAlpha(0.65f);
            watchlistFilms.setTranslationY(dp(6));
            watchlistFilms.animate().alpha(1f).translationY(0).setDuration(180).start();
        }
    }

    private void showEmptyWatchlist(boolean noSavedMovies) {
        if (showingWatched) {
            showPanel(watchlistStatus, R.drawable.ic_check, R.string.watched_empty,
                    R.string.watched_empty_body, 0, null);
            return;
        }
        int heading = noSavedMovies ? R.string.empty_list : R.string.to_watch_empty;
        int message = noSavedMovies ? R.string.empty_list_body : R.string.to_watch_empty_body;
        showPanel(watchlistStatus, R.drawable.ic_list, heading, message, R.string.browse_films,
                () -> showTab(Destination.BROWSE));
    }

    private void switchWatchlistSegment(boolean watched, List<Movie> movies, long account) {
        showingWatched = watched;
        watchlistPosition = 0;
        watchlistOffset = 0;
        renderWatchlist(movies, account, true);
    }

    private void bindWatchlistSegment(Button button, int label, int count, boolean selected,
                                      Runnable onClick) {
        button.setText(getString(R.string.watchlist_segment_count, getString(label), count));
        button.setSelected(selected);
        button.setOnClickListener(view -> {
            if (!button.isSelected()) {
                onClick.run();
            }
        });
    }

    private Movie savedMovie(long currentAccount, long movieId) {
        try (Cursor cursor = watchlist().getWatchlist(currentAccount)) {
            int idColumn = cursor.getColumnIndexOrThrow("id");
            while (cursor.moveToNext()) {
                if (cursor.getLong(idColumn) == movieId) {
                    return Movie.from(cursor, true);
                }
            }
        }
        return null;
    }

    private List<Movie> savedMovies(long currentAccount) {
        List<Movie> movies = new ArrayList<>();
        try (Cursor cursor = watchlist().getWatchlist(currentAccount)) {
            while (cursor.moveToNext()) {
                movies.add(Movie.from(cursor, true));
            }
        }
        return movies;
    }

    private WatchlistRepository watchlist() {
        return new WatchlistRepository(getApplicationContext());
    }

    private void showProfile() {
        if (accountId == GUEST) {
            LinearLayout panel = showPanel(R.drawable.ic_profile, R.string.account_heading, R.string.profile_intro,
                    R.string.sign_in, () -> openAuth(Auth.LOGIN));
            addButton(panel, R.string.create_account, false, 8, () -> openAuth(Auth.REGISTER));
            return;
        }

        LinearLayout panel = showPanel(R.drawable.ic_profile, R.string.account_heading, 0, 0, null);
        panel.addView(text(getString(R.string.signed_in_as, session.getString("username", "")),
                android.R.style.TextAppearance_Material_Body1), verticalParams(8));
        addButton(panel, R.string.sign_out, false, 20, () -> {
            session.edit().clear().apply();
            accountId = GUEST;
            showingWatched = false;
            render();
        });
    }

    private void showAuthForm() {
        boolean register = auth == Auth.REGISTER;
        addText(register ? R.string.register_intro : R.string.login_intro,
                android.R.style.TextAppearance_Material_Body1, 0);
        View form = getLayoutInflater().inflate(R.layout.auth_form, content, false);
        content.addView(form, verticalParams(16));

        EditText username = form.findViewById(R.id.username);
        EditText password = form.findViewById(R.id.password);
        TextView error = form.findViewById(R.id.auth_error);
        Button submit = form.findViewById(R.id.auth_submit);
        Button switchMode = form.findViewById(R.id.auth_switch);
        int idleLabel = register ? R.string.create_account : R.string.sign_in;
        int busyLabel = register ? R.string.creating_account : R.string.signing_in;
        submit.setText(authPending ? busyLabel : idleLabel);
        switchMode.setText(register ? R.string.sign_in : R.string.create_account);
        submit.setEnabled(!authPending);
        switchMode.setEnabled(!authPending);
        switchMode.setOnClickListener(view -> openAuth(register ? Auth.LOGIN : Auth.REGISTER));
        password.setOnEditorActionListener((view, action, event) -> {
            if (action == EditorInfo.IME_ACTION_DONE && submit.isEnabled()) {
                submit.performClick();
                return true;
            }
            return false;
        });
        submit.setOnClickListener(view -> {
            String name = username.getText().toString().trim();
            String secret = password.getText().toString();
            if (name.isEmpty()) {
                username.setError(getString(R.string.enter_username));
                username.requestFocus();
                return;
            }
            if (secret.isEmpty() || (register && secret.length() < 8)) {
                password.setError(getString(secret.isEmpty() ? R.string.enter_password
                        : R.string.short_password));
                password.requestFocus();
                return;
            }

            hideKeyboard();
            error.setVisibility(View.GONE);
            authPending = true;
            submit.setEnabled(false);
            submit.setText(busyLabel);
            switchMode.setEnabled(false);
            int version = screenVersion;
            screenTasks.run(() -> authenticate(register, name, secret), result -> {
                authPending = false;
                if (result.error() != 0) {
                    if (isCurrent(version)) {
                        submit.setText(idleLabel);
                        showAuthError(error, submit, switchMode, result.error());
                    } else if (auth != null) {
                        render();
                    }
                    return;
                }
                accountId = result.accountId();
                session.edit().putLong("account_id", accountId).putString("username", name).apply();
                if (signInForMedia) {
                    setResult(RESULT_OK);
                    finish();
                    return;
                }
                auth = null;
                render();
            }, () -> {
                authPending = false;
                if (isCurrent(version)) {
                    submit.setText(idleLabel);
                    showAuthError(error, submit, switchMode, R.string.auth_error);
                } else if (auth != null) {
                    render();
                }
            });
        });
    }

    private AuthResult authenticate(boolean register, String name, String password) {
        AccountRepository accounts = new AccountRepository(getApplicationContext());
        if (register) {
            try {
                return new AuthResult(accounts.register(name, password), 0);
            } catch (SQLiteConstraintException e) {
                return new AuthResult(GUEST, R.string.username_taken);
            }
        }
        Long id = accounts.login(name, password);
        return id == null ? new AuthResult(GUEST, R.string.bad_credentials) : new AuthResult(id, 0);
    }

    private void showAuthError(TextView error, Button submit, Button switchMode, int message) {
        error.setText(message);
        error.setVisibility(View.VISIBLE);
        submit.setEnabled(true);
        switchMode.setEnabled(true);
    }

    private void addHero(FeaturedCarousel carousel, Movie movie) {
        View hero = getLayoutInflater().inflate(R.layout.movie_hero, carousel, false);
        hero.setClipToOutline(true);
        carousel.addView(hero);
        ((TextView) hero.findViewById(R.id.hero_title)).setText(movie.title());
        ((TextView) hero.findViewById(R.id.hero_meta)).setText(MoviePresentation.releaseYear(this, movie));
        bindPoster(hero.findViewById(R.id.hero_art), movie);
        hero.findViewById(R.id.hero_action).setOnClickListener(view -> openMovie(movie));
    }

    private void addHomeWatchlist() {
        View shortcut = getLayoutInflater().inflate(R.layout.home_watchlist, content, false);
        shortcut.setOnClickListener(view -> showTab(Destination.LISTS));
        content.addView(shortcut, verticalParams(14));
        if (accountId == GUEST) {
            return;
        }
        int version = screenVersion;
        long currentAccount = accountId;
        TextView summary = shortcut.findViewById(R.id.home_watchlist_summary);
        screenTasks.run(() -> watchlist().getWatchlistCount(currentAccount), count -> {
            if (isCurrent(version) && count > 0) {
                summary.setText(getResources().getQuantityString(R.plurals.saved_film_count, count, count));
            }
        }, () -> {});
    }

    private HorizontalScrollView addHomeCollection(String title, List<Movie> movies,
                                                    boolean showBrowseAll, int offset) {
        if (movies.isEmpty()) {
            return null;
        }
        View collection = getLayoutInflater().inflate(R.layout.home_collection, content, false);
        View browseAll = collection.findViewById(R.id.home_browse_all);
        browseAll.setVisibility(showBrowseAll ? View.VISIBLE : View.GONE);
        browseAll.setOnClickListener(view -> showTab(Destination.BROWSE));
        TextView heading = collection.findViewById(R.id.home_collection_title);
        heading.setText(title);
        HorizontalScrollView rail = collection.findViewById(R.id.home_collection_scroll);
        if (Build.VERSION.SDK_INT >= 28) {
            heading.setAccessibilityHeading(true);
        }
        LinearLayout cards = collection.findViewById(R.id.home_collection_cards);
        for (Movie movie : movies) {
            View card = getLayoutInflater().inflate(R.layout.movie_card, cards, false);
            card.setClipToOutline(true);
            View artwork = card.findViewById(R.id.poster_art);
            artwork.getLayoutParams().height = dp(showBrowseAll ? 172 : 108);
            bindMovieCard(card, movie);
            card.setOnClickListener(view -> openMovie(movie));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    dp(showBrowseAll ? 120 : 164), LinearLayout.LayoutParams.WRAP_CONTENT);
            params.setMarginEnd(dp(10));
            cards.addView(card, params);
        }
        content.addView(collection, verticalParams(showBrowseAll ? 13 : 22));
        if (offset != 0) {
            rail.post(() -> rail.scrollTo(offset, 0));
        }
        return rail;
    }

    private void bindMovieCard(View card, Movie movie) {
        ((TextView) card.findViewById(R.id.movie_title)).setText(movie.title());
        ((TextView) card.findViewById(R.id.movie_meta)).setText(MoviePresentation.releaseYear(this, movie));
        bindPoster(card.findViewById(R.id.poster_art), movie);
    }

    private void bindWatchlistRow(View row, Movie movie, long currentAccount) {
        row.findViewById(R.id.open_saved_film).setOnClickListener(view -> openMovie(movie));
        ImageView art = row.findViewById(R.id.saved_poster);
        art.setClipToOutline(true);
        bindPoster(art, movie);
        ((TextView) row.findViewById(R.id.saved_title)).setText(movie.title());
        ((TextView) row.findViewById(R.id.saved_year)).setText(MoviePresentation.releaseYear(this, movie));

        boolean markWatched = !movie.watched();
        ImageButton toggle = row.findViewById(R.id.toggle_watched);
        toggle.setSelected(true);
        toggle.setEnabled(!pendingWatchlistMoves.contains(movie.id()));
        toggle.setImageTintList(ColorStateList.valueOf(getColor(markWatched
                ? R.color.brand_lime : R.color.swipe_watched)));
        toggle.setImageResource(markWatched ? R.drawable.ic_check : R.drawable.ic_undo);
        toggle.setContentDescription(getString(markWatched
                ? R.string.mark_title_watched : R.string.mark_title_unwatched, movie.title()));
        toggle.setOnClickListener(view -> {
            if (!pendingWatchlistMoves.add(movie.id())) {
                return;
            }
            toggle.setEnabled(false);
            updateWatchlist(() -> watchlist().setWatched(currentAccount, movie.id(), markWatched),
                    () -> {
                        pendingWatchlistMoves.remove(movie.id());
                        rememberWatchlistPosition();
                        loadWatchlist();
                    });
        });
    }

    private void bindPoster(ImageView image, Movie movie) {
        if (image.getTag() instanceof PosterRequest previous) {
            if (previous.movieId() == movie.id()) {
                return;
            }
            if (previous.task() != null) {
                previous.task().cancel(false);
            }
        }
        image.animate().cancel();
        image.setAlpha(1f);
        Bitmap poster = posters.get(movie.id());
        if (poster != null) {
            image.setColorFilter(null);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setImageBitmap(poster);
            image.setTag(new PosterRequest(movie.id(), null));
            return;
        }
        showPosterPlaceholder(image);
        if (!movie.hasPoster()) {
            image.setTag(new PosterRequest(movie.id(), null));
            return;
        }

        Future<?> task = posterWorker.submit(() -> {
            Bitmap bitmap = catalog.poster(movie.id());
            if (bitmap != null) {
                posters.put(movie.id(), bitmap);
            }
            runOnUiThread(() -> {
                if (isDestroyed() || !(image.getTag() instanceof PosterRequest current)
                        || current.movieId() != movie.id()) {
                    return;
                }
                if (bitmap != null) {
                    image.setColorFilter(null);
                    image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    image.setImageBitmap(bitmap);
                    if (ValueAnimator.areAnimatorsEnabled() && image.isShown()) {
                        image.setAlpha(0.5f);
                        image.animate().alpha(1f).setDuration(130).start();
                    }
                }
                image.setTag(new PosterRequest(movie.id(), null));
            });
        });
        image.setTag(new PosterRequest(movie.id(), task));
    }

    private void showPosterPlaceholder(ImageView image) {
        image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        image.setImageResource(R.drawable.ic_film);
        image.setColorFilter(getColor(R.color.muted));
    }

    private LinearLayout showPanel(int icon, int heading, int message, int action, Runnable onClick) {
        return showPanel(content, icon, heading, message, action, onClick);
    }

    private LinearLayout showPanel(LinearLayout parent, int icon, int heading, int message,
                                   int action, Runnable onClick) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundResource(R.drawable.panel);
        panel.setPadding(dp(20), dp(22), dp(20), dp(22));
        parent.addView(panel, verticalParams(8));

        ImageView image = new ImageView(this);
        image.setImageResource(icon);
        image.setImageTintList(ColorStateList.valueOf(getColor(R.color.brand_lime)));
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        panel.addView(image, new LinearLayout.LayoutParams(dp(30), dp(30)));
        panel.addView(text(getString(heading), R.style.Scrim_Section), verticalParams(14));
        if (message != 0) {
            panel.addView(text(getString(message), android.R.style.TextAppearance_Material_Body1),
                    verticalParams(8));
        }
        if (action != 0) {
            addButton(panel, action, true, 18, onClick);
        }
        return panel;
    }

    private void showLoadError(int version) {
        if (isCurrent(version)) {
            content.removeAllViews();
            addText(R.string.load_error, android.R.style.TextAppearance_Material_Body1, 8);
            addButton(content, R.string.retry, false, 12, this::render);
        }
    }

    private void showLoading() {
        showLoading(content);
    }

    private void showLoading(LinearLayout parent) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row, verticalParams(8));
        ProgressBar spinner = new ProgressBar(this);
        spinner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(spinner, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView loading = text(getString(R.string.loading), android.R.style.TextAppearance_Material_Body1);
        loading.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout.LayoutParams label = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        label.setMarginStart(dp(10));
        row.addView(loading, label);
    }

    private TextView addText(int label, int style, int margin) {
        return addText(getString(label), style, margin);
    }

    private TextView addText(String label, int style, int margin) {
        TextView view = text(label, style);
        content.addView(view, verticalParams(margin));
        return view;
    }

    private TextView text(String label, int style) {
        TextView view = new TextView(this);
        view.setTextAppearance(style);
        view.setText(label);
        if (style == R.style.Scrim_Section) {
            if (Build.VERSION.SDK_INT >= 28) {
                view.setAccessibilityHeading(true);
            }
        } else {
            view.setTextColor(getColor(R.color.muted));
            view.setLineSpacing(dp(3), 1f);
        }
        return view;
    }

    private void addButton(LinearLayout parent, int label, boolean primary, int margin, Runnable onClick) {
        addButton(parent, label, primary ? R.style.Scrim_Button : R.style.Scrim_Button_Secondary,
                margin, onClick);
    }

    private void addButton(LinearLayout parent, int label, int style, int margin, Runnable onClick) {
        Button button = new Button(new ContextThemeWrapper(this, style), null, 0);
        button.setText(label);
        button.setOnClickListener(view -> onClick.run());
        parent.addView(button, verticalParams(margin));
    }

    private LinearLayout.LayoutParams verticalParams(int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(margin);
        return params;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void hideKeyboard() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(scroll.getWindowToken(), 0);
    }

    private boolean isCurrent(int version) {
        return screenVersion == version;
    }
}
