package com.cs4411.medialist.experiments;

import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 28)
public final class IndexScalabilityExperimentTest {
    private static final String TAG = "SQLiteExperiment";
    private static final int[] SIZES = {1000, 9825, 100000};
    private static final int BUILDS = 3, WARMUPS = 2, TRIALS = 3;
    private static final long SEED = 4411L;
    private static final String TITLE = "CREATE INDEX idx_movies_title ON movies(title COLLATE NOCASE)";
    private static final String YEAR = "CREATE INDEX idx_movies_year ON movies(release_year)";
    private static final String POPULARITY = "CREATE INDEX idx_movies_popularity ON movies(popularity DESC, id)";
    private static final String POSTER = "CREATE INDEX idx_movies_poster_popularity ON movies(has_poster, popularity DESC, id)";
    private static final String REVERSE = "CREATE INDEX idx_movie_genres_reverse ON movie_genres(genre_id, movie_id)";
    private static final String SELECT = "SELECT movies.id, movies.title, movies.release_year, movies.overview, movies.has_poster FROM movies";
    private static final String ORDER = " ORDER BY movies.popularity DESC, movies.id";
    private static final String JOIN_ACTION = " JOIN movie_genres mg0 ON mg0.movie_id=movies.id AND mg0.genre_id=?";
    private static final String JOIN_THRILLER = " JOIN movie_genres mg1 ON mg1.movie_id=movies.id AND mg1.genre_id=?";
    private static final String YEAR_FILTER = " WHERE movies.release_year >= ? AND movies.release_year <= ?";

    private record Configuration(String name, String... indexes) {}
    private record Workload(String name, String sql, String[] args, boolean idOnly) {}
    private record Genre(long id, String name) {}
    private record SourceMovie(long id, String title, String overview, Integer year,
                               String language, double popularity, long hasPoster,
                               List<Long> genres) {}
    private record Source(List<Genre> genres, List<SourceMovie> movies, String version) {}
    private record MovieRow(long id, String title, Integer year, String overview, boolean hasPoster) {}
    private record InsertResult(double elapsedMs, long associations) {}
    private static final Configuration[] CONFIGS = {
            new Configuration("BASELINE"),
            new Configuration("TARGETED", YEAR, POSTER, REVERSE),
            new Configuration("ALL_FIVE", TITLE, YEAR, POPULARITY, POSTER, REVERSE)
    };
    private static final Workload[] WORKLOADS = {
            new Workload("TITLE_STAR", SELECT + " WHERE movies.title LIKE ? ESCAPE '\\'"
                    + " ORDER BY movies.title LIKE ? ESCAPE '\\' DESC, movies.popularity DESC, movies.id",
                    new String[]{"%Star%", "Star%"}, false),
            new Workload("YEAR_2010_2019", SELECT + YEAR_FILTER + ORDER,
                    new String[]{"2010", "2019"}, false),
            new Workload("GENRE_ACTION", SELECT + JOIN_ACTION + ORDER,
                    new String[]{"28"}, false),
            new Workload("COMBINED", SELECT + JOIN_ACTION + JOIN_THRILLER + YEAR_FILTER + ORDER,
                    new String[]{"28", "53", "2010", "2019"}, false),
            new Workload("TOP_80", "SELECT id FROM movies WHERE has_poster=1 ORDER BY popularity DESC,id LIMIT 80",
                    new String[0], true)
    };

    @Test
    public void compareIndexScalability() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Source source = loadSource(context);
        Log.i(TAG, "SCALEMETA,sqlite_version," + source.version);
        Log.i(TAG, "SCALEMETA,source_movies," + source.movies.size());
        Log.i(TAG, "SCALEMETA,shuffle_seed," + SEED);
        Log.i(TAG, "SCALEMETA,builds," + BUILDS);
        Log.i(TAG, "SCALEMETA,warmups," + WARMUPS);
        Log.i(TAG, "SCALEMETA,trials_per_build," + TRIALS);
        Log.i(TAG, "SCALEMETA,id_policy,sequential_ids_from_shuffled_source_repeated_cyclically");
        for (int rows : SIZES) {
            // The first build is the baseline. Its exact ordered results are
            // retained for equivalence checking throughout this dataset size.
            List<List<MovieRow>> reference = new ArrayList<>();
            for (int build = 1; build <= BUILDS; build++) {
                for (int offset = 0; offset < CONFIGS.length; offset++) {
                    Configuration config = CONFIGS[(offset + build - 1) % CONFIGS.length];
                    runBuild(context, source, rows, build, config, reference);
                }
            }
        }
    }

    private Source loadSource(Context context) throws Exception {
        File file = new File(context.getCacheDir(), "scale-source-" + UUID.randomUUID() + ".db");
        SQLiteDatabase db = null;
        try {
            try (InputStream input = context.getAssets().open("medialist.db");
                 FileOutputStream output = new FileOutputStream(file)) {
                byte[] buffer = new byte[8192];
                int n;
                while ((n = input.read(buffer)) != -1) output.write(buffer, 0, n);
            }
            db = SQLiteDatabase.openDatabase(file.getPath(), null,
                    SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
            List<Genre> genres = new ArrayList<>();
            try (Cursor c = db.rawQuery("SELECT id,name FROM genres ORDER BY id", null)) {
                while (c.moveToNext()) genres.add(new Genre(c.getLong(0), c.getString(1)));
            }
            Map<Long, List<Long>> links = new HashMap<>();
            long associations = 0;
            try (Cursor c = db.rawQuery("SELECT movie_id,genre_id FROM movie_genres ORDER BY movie_id,genre_id", null)) {
                while (c.moveToNext()) {
                    links.computeIfAbsent(c.getLong(0), k -> new ArrayList<>()).add(c.getLong(1));
                    associations++;
                }
            }
            List<SourceMovie> movies = new ArrayList<>();
            try (Cursor c = db.rawQuery("SELECT id,title,overview,release_year,original_language,popularity,has_poster FROM movies ORDER BY id", null)) {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    movies.add(new SourceMovie(id, c.getString(1), c.getString(2),
                            c.isNull(3) ? null : c.getInt(3), c.getString(4), c.getDouble(5),
                            c.getLong(6), links.getOrDefault(id, Collections.emptyList())));
                }
            }
            assertEquals(9825, movies.size());
            assertEquals(19, genres.size());
            assertEquals(26420L, associations);
            Collections.shuffle(movies, new Random(SEED));
            return new Source(genres, movies, DatabaseUtils.stringForQuery(db, "SELECT sqlite_version()", null));
        } finally {
            if (db != null) db.close();
            SQLiteDatabase.deleteDatabase(file);
        }
    }

    private void runBuild(Context context, Source source, int rows, int build,
                          Configuration config, List<List<MovieRow>> reference) {
        File file = new File(context.getCacheDir(), "scale-" + UUID.randomUUID() + ".db");
        SQLiteDatabase db = null;
        try {
            SQLiteDatabase.OpenParams params = new SQLiteDatabase.OpenParams.Builder()
                    .addOpenFlags(SQLiteDatabase.CREATE_IF_NECESSARY | SQLiteDatabase.NO_LOCALIZED_COLLATORS)
                    .setJournalMode("DELETE").setSynchronousMode("FULL").build();
            db = SQLiteDatabase.openDatabase(file, params);
            db.execSQL("PRAGMA page_size=4096");
            db.execSQL("PRAGMA auto_vacuum=NONE");
            db.execSQL("VACUUM");
            db.setForeignKeyConstraintsEnabled(true);
            assertEquals(4096L, pragma(db, "page_size"));
            assertEquals(0L, pragma(db, "auto_vacuum"));
            assertEquals(2L, pragma(db, "synchronous"));
            assertEquals(1L, pragma(db, "foreign_keys"));
            assertEquals("delete", DatabaseUtils.stringForQuery(db, "PRAGMA journal_mode", null).toLowerCase(Locale.ROOT));
            createSchema(db, source);
            InsertResult initial = insertRange(db, source, 1, rows);
            verifyCounts(db, rows, initial.associations);
            long before = size(db, file);
            double indexMs = buildIndexes(db, config);
            long indexed = size(db, file);
            assertTrue(indexed >= before);
            assertEquals((long) config.indexes.length, DatabaseUtils.longForQuery(db,
                    "SELECT COUNT(*) FROM sqlite_master WHERE type='index' AND sql IS NOT NULL", null));

            // Queries are measured BEFORE the additional insertion workload.
            // Identical JOIN SQL is used for every index configuration.
            for (int w = 0; w < WORKLOADS.length; w++) {
                Workload q = WORKLOADS[w];
                if (reference.size() == w) {
                    assertEquals("BASELINE", config.name);
                    assertEquals(1, build);
                    reference.add(read(db, q));
                }
                Log.i(TAG, "SCALEPLAN," + rows + "," + config.name + "," + build + "," + q.name + "," + csv(plan(db, q)));
                for (int i = 0; i < WARMUPS; i++) verify(reference.get(w), read(db, q), config.name + "/" + q.name);
            }
            for (int trial = 1; trial <= TRIALS; trial++) {
                for (int i = 0; i < WORKLOADS.length; i++) {
                    int w = (i + build + trial - 2) % WORKLOADS.length;
                    Workload q = WORKLOADS[w];
                    long start = System.nanoTime();
                    List<MovieRow> result = read(db, q);
                    double ms = (System.nanoTime() - start) / 1_000_000.0;
                    verify(reference.get(w), result, config.name + "/" + q.name);
                    Log.i(TAG, String.format(Locale.US, "SCALEQUERY,%d,%s,%d,%s,%d,%.6f,%d",
                            rows, config.name, build, q.name, trial, ms, result.size()));
                }
            }
            int extra = rows / 10;
            InsertResult added = insertRange(db, source, rows + 1, extra);
            verifyCounts(db, rows + extra, initial.associations + added.associations);
            long after = size(db, file);
            try (Cursor c = db.rawQuery("PRAGMA foreign_key_check", null)) { assertFalse(c.moveToFirst()); }
            try (Cursor c = db.rawQuery("PRAGMA integrity_check", null)) {
                assertTrue(c.moveToFirst()); assertEquals("ok", c.getString(0)); assertFalse(c.moveToNext());
            }
            Log.i(TAG, String.format(Locale.US,
                    "SCALECOST,%d,%s,%d,%d,%d,%d,%d,%d,%.6f,%d,%d,%.6f,%d",
                    rows, config.name, build, config.indexes.length, initial.associations,
                    before, indexed, indexed - before, indexMs, extra, added.associations, added.elapsedMs, after));
        } finally {
            try { if (db != null) db.close(); } finally { SQLiteDatabase.deleteDatabase(file); }
        }
    }

    private void createSchema(SQLiteDatabase db, Source source) {
        // Same catalog columns, keys and foreign keys as the bundled schema.
        db.execSQL("CREATE TABLE movies(id INTEGER PRIMARY KEY,title TEXT NOT NULL,overview TEXT NOT NULL DEFAULT '',release_year INTEGER,original_language TEXT NOT NULL DEFAULT '',popularity REAL NOT NULL DEFAULT 0,has_poster INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE genres(id INTEGER PRIMARY KEY,name TEXT NOT NULL)");
        db.execSQL("CREATE TABLE movie_genres(movie_id INTEGER NOT NULL REFERENCES movies(id) ON DELETE CASCADE,genre_id INTEGER NOT NULL REFERENCES genres(id),PRIMARY KEY(movie_id,genre_id)) WITHOUT ROWID");
        db.beginTransaction();
        try {
            try (SQLiteStatement s = db.compileStatement("INSERT INTO genres(id,name) VALUES(?,?)")) {
                for (Genre g : source.genres) { s.bindLong(1,g.id); s.bindString(2,g.name); s.executeInsert(); }
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }

    private InsertResult insertRange(SQLiteDatabase db, Source source, int first, int count) {
        long associations = 0;
        double ms;
        // Prepared statements are reused. Timings include all bindings,
        // movie and association writes, and the transaction commit.
        try (SQLiteStatement movie = db.compileStatement("INSERT INTO movies(id,title,overview,release_year,original_language,popularity,has_poster) VALUES(?,?,?,?,?,?,?)");
             SQLiteStatement link = db.compileStatement("INSERT INTO movie_genres(movie_id,genre_id) VALUES(?,?)")) {
            long start = System.nanoTime();
            db.beginTransaction();
            try {
                for (int id = first; id < first + count; id++) {
                    SourceMovie m = source.movies.get((id - 1) % source.movies.size());
                    movie.bindLong(1,id); movie.bindString(2,m.title); movie.bindString(3,m.overview);
                    if (m.year == null) movie.bindNull(4); else movie.bindLong(4,m.year);
                    movie.bindString(5,m.language); movie.bindDouble(6,m.popularity); movie.bindLong(7,m.hasPoster);
                    movie.executeInsert();
                    for (long g : m.genres) {
                        link.bindLong(1,id); link.bindLong(2,g); link.executeInsert(); associations++;
                    }
                }
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
            ms = (System.nanoTime() - start) / 1_000_000.0;
        }
        return new InsertResult(ms, associations);
    }

    private double buildIndexes(SQLiteDatabase db, Configuration config) {
        if (config.indexes.length == 0) return 0.0;
        long start = System.nanoTime();
        db.beginTransaction();
        try {
            for (String ddl : config.indexes) db.execSQL(ddl);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        return (System.nanoTime() - start) / 1_000_000.0;
    }
    private void verifyCounts(SQLiteDatabase db, long movies, long links) {
        assertEquals(movies, DatabaseUtils.longForQuery(db,"SELECT COUNT(*) FROM movies",null));
        assertEquals(links, DatabaseUtils.longForQuery(db,"SELECT COUNT(*) FROM movie_genres",null));
        assertEquals(19L, DatabaseUtils.longForQuery(db,"SELECT COUNT(*) FROM genres",null));
    }
    private long pragma(SQLiteDatabase db, String name) { return DatabaseUtils.longForQuery(db,"PRAGMA " + name,null); }
    private long size(SQLiteDatabase db, File file) {
        long bytes = file.length();
        assertEquals(pragma(db,"page_size") * pragma(db,"page_count"), bytes);
        return bytes;
    }
    private List<MovieRow> read(SQLiteDatabase db, Workload q) {
        List<MovieRow> result = new ArrayList<>();
        try (Cursor c = db.rawQuery(q.sql,q.args)) {
            while (c.moveToNext()) {
                if (q.idOnly) result.add(new MovieRow(c.getLong(0),null,null,null,false));
                else result.add(new MovieRow(c.getLong(0),c.getString(1),c.isNull(2) ? null : c.getInt(2),c.getString(3),c.getLong(4)!=0));
            }
        }
        return result;
    }
    private void verify(List<MovieRow> expected, List<MovieRow> actual, String label) {
        assertEquals(label + " result count",expected.size(),actual.size());
        // Avoid rendering a massive list in an assertion failure.
        for (int i=0;i<expected.size();i++) {
            if (!expected.get(i).equals(actual.get(i))) fail(label + " mismatch at row " + i);
        }
    }
    private String plan(SQLiteDatabase db, Workload q) {
        List<String> steps = new ArrayList<>();
        try (Cursor c=db.rawQuery("EXPLAIN QUERY PLAN " + q.sql,q.args)) {
            while(c.moveToNext()) steps.add(c.getString(3));
        }
        return String.join(" | ",steps);
    }
    private String csv(String value) { return "\"" + value.replace("\"","\"\"") + "\""; }
}
