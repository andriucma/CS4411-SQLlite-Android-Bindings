package com.cs4411.medialist;

import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.cs4411.medialist.database.DatabaseHelper;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class CatalogOptimizationTest {
    private static final String TAG = "SQLiteExperiment";
    private static final String SELECT = "SELECT id, title, release_year, overview, has_poster FROM movies ";
    private static final String TOP = "SELECT id FROM movies WHERE has_poster = 1 ORDER BY popularity DESC, id LIMIT 80";
    private record Workload(String name, String text, List<Long> genres, Integer from, Integer to) {}
    private record Query(String sql, String[] args) {}
    private static final Workload[] WORKLOADS = {
            new Workload("BROWSE", "", List.of(), null, null),
            new Workload("TITLE_STAR", "Star", List.of(), null, null),
            new Workload("YEAR", "", List.of(), 2010, 2019),
            new Workload("ACTION", "", List.of(28L), null, null),
            new Workload("ACTION_THRILLER", "", List.of(28L,53L), null, null),
            new Workload("COMBINED", "", List.of(28L,53L), 2010, 2019),
            new Workload("TITLE_GENRE_YEAR", "Star", List.of(28L), 1980, 2020)
    };

    @Test public void searchMatchesOriginalOnInstalledCatalog() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SQLiteDatabase db = DatabaseHelper.getInstance(context).getReadableDatabase();
        MovieCatalog catalog = new MovieCatalog(context);
        List<Workload> cases = new ArrayList<>(List.of(WORKLOADS));
        cases.add(new Workload("MULTI_WORD", "Star Wars", List.of(28L,12L), null, null));
        cases.add(new Workload("REVERSED_WORDS", "Wars Star", List.of(), null, null));
        cases.add(new Workload("TRIM", "  Star   Wars  ", List.of(28L), null, null));
        cases.add(new Workload("DUPLICATE_GENRE", "", List.of(28L,28L,53L), null, null));
        cases.add(new Workload("NO_MATCH", "", List.of(-1L), null, null));
        cases.add(new Workload("PERCENT", "%", List.of(), null, null));
        cases.add(new Workload("UNDERSCORE", "_", List.of(), null, null));
        cases.add(new Workload("BACKSLASH", "\\", List.of(), null, null));
        cases.add(new Workload("LOWER_BOUND", "", List.of(28L), 2020, null));
        cases.add(new Workload("UPPER_BOUND", "", List.of(28L), null, 1950));
        cases.add(new Workload("EMPTY_RANGE", "", List.of(28L), 2020, 2010));
        List<Long> many = new ArrayList<>();
        for (long i=1; i<=64; i++) many.add(-i);
        cases.add(new Workload("MANY_GENRES", "", many, null, null));
        for (Workload w : cases) {
            assertEquals(w.name, readMovies(db, original(w)),
                    catalog.search(w.text, w.genres, w.from, w.to));
        }
        assertEquals(3, db.getVersion());
    }

    @Test public void benchmarkBeforeAfter() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File beforeFile = new File(context.getCacheDir(), "before-" + UUID.randomUUID() + ".db");
        File afterFile = new File(context.getCacheDir(), "after-" + UUID.randomUUID() + ".db");
        try {
            copyAsset(context, beforeFile);
            copyAsset(context, afterFile);
            try (SQLiteDatabase before = SQLiteDatabase.openDatabase(beforeFile.getPath(), null, SQLiteDatabase.OPEN_READWRITE);
                 SQLiteDatabase after = SQLiteDatabase.openDatabase(afterFile.getPath(), null, SQLiteDatabase.OPEN_READWRITE)) {
                // Recreate the exact production catalog indexes on an isolated copy.
                after.execSQL("CREATE INDEX idx_movies_poster_popularity ON movies(has_poster, popularity DESC, id)");
                after.execSQL("CREATE INDEX idx_movie_genres_reverse ON movie_genres(genre_id, movie_id)");
                assertEquals(9825L, DatabaseUtils.longForQuery(before, "SELECT COUNT(*) FROM movies", null));
                assertEquals(0L, DatabaseUtils.longForQuery(before, "SELECT COUNT(*) FROM sqlite_master WHERE type='index' AND sql IS NOT NULL", null));
                Log.i(TAG, "PRODMETA,sqlite_version," + DatabaseUtils.stringForQuery(before, "SELECT sqlite_version()", null));
                Log.i(TAG, "PRODMETA,movies,9825");
                Log.i(TAG, "PRODMETA,warmups,3");
                Log.i(TAG, "PRODMETA,trials,10");
                Log.i(TAG, "PRODMETA,baseline_bytes," + beforeFile.length());
                Log.i(TAG, "PRODMETA,indexed_bytes," + afterFile.length());
                for (Workload w : WORKLOADS) {
                    Query qBefore = original(w);
                    MovieCatalog.SearchQuery built = MovieCatalog.buildSearchQuery(w.text, w.genres, w.from, w.to);
                    Query qAfter = new Query(SELECT + built.suffix(), built.args());
                    benchmark(w.name, before, after, qBefore, qAfter, false);
                }
                Query top = new Query(TOP, new String[0]);
                benchmark("TOP_80", before, after, top, top, true);
            }
        } finally {
            SQLiteDatabase.deleteDatabase(beforeFile);
            SQLiteDatabase.deleteDatabase(afterFile);
        }
    }

    private static void benchmark(String name, SQLiteDatabase before, SQLiteDatabase after,
                                  Query qBefore, Query qAfter, boolean idsOnly) {
        List<?> expected = read(before, qBefore, idsOnly);
        assertEquals(name, expected, read(after, qAfter, idsOnly));
        Log.i(TAG, "PRODPLAN,BEFORE," + name + "," + csv(plan(before, qBefore)));
        Log.i(TAG, "PRODPLAN,AFTER," + name + "," + csv(plan(after, qAfter)));
        for (int i=0; i<3; i++) {
            assertEquals(expected, read(before, qBefore, idsOnly));
            assertEquals(expected, read(after, qAfter, idsOnly));
        }
        for (int trial=1; trial<=10; trial++) {
            for (int offset=0; offset<2; offset++) {
                boolean optimized = (trial + offset) % 2 == 0;
                long start = System.nanoTime();
                List<?> result = read(optimized ? after : before, optimized ? qAfter : qBefore, idsOnly);
                double ms = (System.nanoTime() - start) / 1_000_000.0;
                assertEquals(name, expected, result);
                Log.i(TAG, String.format(Locale.US, "PROD,%s,%s,%d,%.6f,%d",
                        optimized ? "AFTER" : "BEFORE", name, trial, ms, result.size()));
            }
        }
    }

    private static List<?> read(SQLiteDatabase db, Query q, boolean idsOnly) {
        if (!idsOnly) return readMovies(db, q);
        List<Long> ids = new ArrayList<>();
        try (Cursor c = db.rawQuery(q.sql, q.args)) {
            while (c.moveToNext()) ids.add(c.getLong(0));
        }
        return ids;
    }

    private static List<MovieCatalog.Movie> readMovies(SQLiteDatabase db, Query q) {
        List<MovieCatalog.Movie> movies = new ArrayList<>();
        try (Cursor c = db.rawQuery(q.sql, q.args)) {
            while (c.moveToNext()) movies.add(MovieCatalog.Movie.from(c, false));
        }
        return movies;
    }

    // Reference SQL is kept independent of the optimized query builder.
    private static Query original(Workload w) {
        String trimmed = w.text.trim();
        StringBuilder sql = new StringBuilder(SELECT + "WHERE 1");
        List<String> args = new ArrayList<>();
        if (!trimmed.isEmpty()) {
            for (String word : trimmed.split("\\s+")) {
                sql.append(" AND title LIKE ? ESCAPE '\\'");
                args.add("%" + escape(word) + "%");
            }
        }
        for (long genre : w.genres) {
            sql.append(" AND EXISTS (SELECT 1 FROM movie_genres WHERE movie_id = movies.id AND genre_id = ?)");
            args.add(Long.toString(genre));
        }
        if (w.from != null) { sql.append(" AND release_year >= ?"); args.add(w.from.toString()); }
        if (w.to != null) { sql.append(" AND release_year <= ?"); args.add(w.to.toString()); }
        sql.append(" ORDER BY ");
        if (!trimmed.isEmpty()) {
            sql.append("title LIKE ? ESCAPE '\\' DESC, ");
            args.add(escape(trimmed) + "%");
        }
        sql.append("popularity DESC, id");
        return new Query(sql.toString(), args.toArray(new String[0]));
    }

    private static String escape(String s) { return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_"); }
    private static String plan(SQLiteDatabase db, Query q) {
        List<String> steps = new ArrayList<>();
        try (Cursor c = db.rawQuery("EXPLAIN QUERY PLAN " + q.sql, q.args)) {
            while (c.moveToNext()) steps.add(c.getString(3));
        }
        return String.join(" | ", steps);
    }
    private static String csv(String s) { return "\"" + s.replace("\"", "\"\"") + "\""; }
    private static void copyAsset(Context context, File file) throws Exception {
        try (InputStream in = context.getAssets().open("medialist.db"); FileOutputStream out = new FileOutputStream(file)) {
            byte[] buffer = new byte[8192]; int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
        }
    }
}
