package com.cs4411.medialist;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.cs4411.medialist.database.DatabaseHelper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class MovieCatalog {
    private static final String MOVIE_COLUMNS = "id, title, release_year, overview, has_poster";
    private static final int HOME_RAIL_SIZE = 6;
    private final Context context;

    MovieCatalog(Context context) {
        this.context = context.getApplicationContext();
    }

    record Movie(long id, String title, Integer year, String overview,
                 boolean hasPoster, boolean watched) {
        static Movie from(Cursor cursor, boolean saved) {
            int yearColumn = cursor.getColumnIndexOrThrow("release_year");
            return new Movie(
                    cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                    cursor.getString(cursor.getColumnIndexOrThrow("title")),
                    cursor.isNull(yearColumn) ? null : cursor.getInt(yearColumn),
                    cursor.getString(cursor.getColumnIndexOrThrow("overview")),
                    cursor.getInt(cursor.getColumnIndexOrThrow("has_poster")) != 0,
                    saved && cursor.getInt(cursor.getColumnIndexOrThrow("watched")) != 0
            );
        }
    }

    record Genre(long id, String name) {}

    record HomeSelection(List<Movie> featured, List<Movie> popular, String genre, List<Movie> spotlight) {}

    HomeSelection homeSelection() {
        List<Movie> featured = readMovies("WHERE has_poster = 1 ORDER BY RANDOM() LIMIT 4", null);
        Set<Long> shown = new HashSet<>();
        for (Movie movie : featured) {
            shown.add(movie.id());
        }

        List<Movie> popular = takeUnseen(readMovies(
                "WHERE id IN (SELECT id FROM movies WHERE has_poster = 1 "
                        + "ORDER BY popularity DESC, id LIMIT 80) ORDER BY RANDOM() LIMIT 16", null), shown);
        String genreName = "";
        String genreId = null;
        try (Cursor cursor = database().rawQuery(
                "SELECT id, name FROM genres WHERE id IN (12, 16, 27, 35, 53, 878) "
                        + "ORDER BY RANDOM() LIMIT 1", null)) {
            if (cursor.moveToFirst()) {
                genreId = cursor.getString(0);
                genreName = cursor.getString(1);
            }
        }
        List<Movie> spotlight = genreId == null ? Collections.emptyList() : takeUnseen(
                readMovies("WHERE has_poster = 1 AND id IN "
                                + "(SELECT movie_id FROM movie_genres WHERE genre_id = ?) "
                                + "ORDER BY popularity DESC, id LIMIT 16",
                        new String[]{genreId}), shown);
        return new HomeSelection(featured, popular, genreName, spotlight);
    }

    private List<Movie> takeUnseen(List<Movie> candidates, Set<Long> shown) {
        List<Movie> picked = new ArrayList<>();
        for (Movie movie : candidates) {
            if (shown.add(movie.id())) {
                picked.add(movie);
                if (picked.size() == HOME_RAIL_SIZE) {
                    break;
                }
            }
        }
        return picked;
    }

    List<Movie> allMovies() {
        return readMovies("ORDER BY popularity DESC, id", null);
    }

    /** The genres that have at least one movie, in alphabetical order. */
    List<Genre> allGenres() {
        List<Genre> genres = new ArrayList<>();
        try (Cursor cursor = database().rawQuery(
                "SELECT id, name FROM genres WHERE EXISTS "
                        + "(SELECT 1 FROM movie_genres WHERE genre_id = genres.id) ORDER BY name", null)) {
            while (cursor.moveToNext()) {
                genres.add(new Genre(cursor.getLong(0), cursor.getString(1)));
            }
        }
        return genres;
    }

    /**
     * Finds movies whose title contains every word of the text, in any order,
     * that belong to every one of the genres (pass an empty collection for any genre),
     * and that were released from fromYear to toYear inclusive (pass null for no limit).
     * A year limit leaves out movies whose release year is unknown.
     * Titles that start with the text come first, then the most popular.
     */
    List<Movie> search(String text, Collection<Long> genreIds, Integer fromYear, Integer toYear) {
        SearchQuery searchQuery = buildSearchQuery(text, genreIds, fromYear, toYear);
        return readMovies(searchQuery.suffix(), searchQuery.args());
    }

    record SearchQuery(String suffix, String[] args) {}

    // Keep query construction reusable by instrumentation benchmarks.
    static SearchQuery buildSearchQuery(String text, Collection<Long> genreIds,
                                        Integer fromYear, Integer toYear) {
        String trimmed = text.trim();
        StringBuilder query = new StringBuilder();
        List<String> args = new ArrayList<>();
        Set<Long> distinctGenres = new LinkedHashSet<>(genreIds);
        // One join per distinct genre preserves AND semantics. The PK on
        // (movie_id, genre_id) prevents duplicate rows for each join.
        // SQLite permits at most 64 tables per join; normal UI has 19 genres.
        boolean useJoins = distinctGenres.size() <= 63;
        if (useJoins) {
            int alias = 0;
            for (long genreId : distinctGenres) {
                String name = "mg" + alias++;
                query.append(" JOIN movie_genres ").append(name)
                        .append(" ON ").append(name).append(".movie_id = movies.id")
                        .append(" AND ").append(name).append(".genre_id = ?");
                args.add(Long.toString(genreId));
            }
        }
        query.append(" WHERE 1");
        if (!trimmed.isEmpty()) {
            for (String word : trimmed.split("\\s+")) {
                query.append(" AND title LIKE ? ESCAPE '\\'");
                args.add("%" + escapeLike(word) + "%");
            }
        }
        if (!useJoins) {
            for (long genreId : distinctGenres) {
                query.append(" AND EXISTS (SELECT 1 FROM movie_genres "
                        + "WHERE movie_id = movies.id AND genre_id = ?)");
                args.add(Long.toString(genreId));
            }
        }
        if (fromYear != null) {
            query.append(" AND release_year >= ?");
            args.add(fromYear.toString());
        }
        if (toYear != null) {
            query.append(" AND release_year <= ?");
            args.add(toYear.toString());
        }
        query.append(" ORDER BY ");
        if (!trimmed.isEmpty()) {
            query.append("title LIKE ? ESCAPE '\\' DESC, ");
            args.add(escapeLike(trimmed) + "%");
        }
        query.append("popularity DESC, id");
        return new SearchQuery(query.toString(), args.toArray(new String[0]));
    }

    /** Makes %, _ and \ match themselves in a LIKE pattern that uses ESCAPE '\'. */
    private static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    Movie rollMovie(long accountId, int currentYear, List<Long> recentIds) {
        String query = "WHERE has_poster = 1 AND (release_year IS NULL OR release_year <= ?) "
                + "AND NOT EXISTS (SELECT 1 FROM watchlist WHERE account_id = ? "
                + "AND movie_id = movies.id AND watched = 1)";
        List<String> args = new ArrayList<>();
        args.add(Integer.toString(currentYear));
        args.add(Long.toString(accountId));
        if (!recentIds.isEmpty()) {
            query += " AND id NOT IN (" + String.join(",", Collections.nCopies(recentIds.size(), "?")) + ")";
            for (long id : recentIds) {
                args.add(Long.toString(id));
            }
        }
        return firstMovie(query + " ORDER BY RANDOM() LIMIT 1", args.toArray(new String[0]));
    }

    Movie movie(long id) {
        return firstMovie("WHERE id = ?", new String[]{Long.toString(id)});
    }

    Movie nextSwipeMovie(long accountId, int year, Set<String> dismissed, long currentId) {
        try (Cursor cursor = database().rawQuery(
                "SELECT " + MOVIE_COLUMNS + " FROM movies WHERE has_poster = 1 "
                        + "AND (release_year IS NULL OR release_year <= ?) AND id != ? "
                        + "AND NOT EXISTS (SELECT 1 FROM watchlist WHERE account_id = ? AND movie_id = movies.id) "
                        + "ORDER BY RANDOM()",
                new String[]{Integer.toString(year), Long.toString(currentId), Long.toString(accountId)})) {
            int idColumn = cursor.getColumnIndexOrThrow("id");
            while (cursor.moveToNext()) {
                if (!dismissed.contains(cursor.getString(idColumn))) {
                    return Movie.from(cursor, false);
                }
            }
        }
        return null;
    }

    List<Bitmap> reelPosters() {
        List<Bitmap> posters = new ArrayList<>();
        try (Cursor cursor = database().rawQuery(
                "SELECT id FROM (SELECT id FROM movies WHERE has_poster = 1 "
                        + "ORDER BY popularity DESC, id LIMIT 140) ORDER BY RANDOM() LIMIT 16",
                null)) {
            while (cursor.moveToNext()) {
                Bitmap poster = poster(cursor.getLong(0));
                if (poster != null) {
                    posters.add(poster);
                }
            }
        }
        return posters;
    }

    boolean isWatched(long accountId, long movieId) {
        try (Cursor cursor = database().rawQuery(
                "SELECT 1 FROM watchlist WHERE account_id = ? AND movie_id = ? AND watched = 1",
                new String[]{Long.toString(accountId), Long.toString(movieId)})) {
            return cursor.moveToFirst();
        }
    }

    private Movie firstMovie(String query, String[] args) {
        try (Cursor cursor = database().rawQuery("SELECT " + MOVIE_COLUMNS + " FROM movies " + query, args)) {
            return cursor.moveToFirst() ? Movie.from(cursor, false) : null;
        }
    }

    private List<Movie> readMovies(String querySuffix, String[] args) {
        List<Movie> movies = new ArrayList<>();
        try (Cursor cursor = database().rawQuery(
                "SELECT " + MOVIE_COLUMNS + " FROM movies " + querySuffix, args)) {
            while (cursor.moveToNext()) {
                movies.add(Movie.from(cursor, false));
            }
        }
        return movies;
    }

    List<String> genres(long movieId) {
        List<String> genres = new ArrayList<>();
        try (Cursor cursor = database().rawQuery(
                "SELECT genres.name FROM genres JOIN movie_genres "
                        + "ON genres.id = movie_genres.genre_id "
                        + "WHERE movie_genres.movie_id = ? ORDER BY genres.name",
                new String[]{Long.toString(movieId)})) {
            while (cursor.moveToNext()) {
                genres.add(cursor.getString(0));
            }
        }
        return genres;
    }

    Bitmap poster(long movieId) {
        try (InputStream input = context.getAssets().open("posters/" + movieId + ".jpg")) {
            return BitmapFactory.decodeStream(input);
        } catch (IOException e) {
            return null;
        }
    }

    private SQLiteDatabase database() {
        return DatabaseHelper.getInstance(context).getReadableDatabase();
    }
}
