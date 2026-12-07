package com.cs4411.medialist.experiments;

import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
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
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.junit.Assert.assertEquals;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 28)
public final class SearchIndexExperimentTest {
    private static final String TAG = "SQLiteExperiment";
    private static final int WARMUPS = 2;
    private static final int TRIALS = 5;
    private static final String SELECT =
            "SELECT id, title, release_year, overview, has_poster FROM movies ";
    private static final String ORDER = " ORDER BY popularity DESC, id";
    private static final String GENRE = " AND EXISTS (SELECT 1 FROM movie_genres "
            + "WHERE movie_id = movies.id AND genre_id = ?)";
    private static final String YEAR = " AND release_year >= ? AND release_year <= ?";

    private static final String TITLE_INDEX =
            "CREATE INDEX idx_movies_title ON movies(title COLLATE NOCASE)";
    private static final String YEAR_INDEX =
            "CREATE INDEX idx_movies_year ON movies(release_year)";
    private static final String POPULARITY_INDEX =
            "CREATE INDEX idx_movies_popularity ON movies(popularity DESC, id)";
    private static final String POSTER_INDEX =
            "CREATE INDEX idx_movies_poster_popularity "
                    + "ON movies(has_poster, popularity DESC, id)";

    private record Configuration(String name, String... indexes) {}
    private record Workload(String name, String sql, String[] args,
                            int expectedCount, boolean idOnly) {}
    private record MovieRow(long id, String title, Integer year,
                            String overview, boolean hasPoster) {}
    private record OpenCatalog(Configuration configuration, File file,
                               SQLiteDatabase db) {}

    private static final Configuration[] CONFIGURATIONS = {
            new Configuration("BASELINE"),
            new Configuration("TITLE", TITLE_INDEX),
            new Configuration("YEAR", YEAR_INDEX),
            new Configuration("POPULARITY", POPULARITY_INDEX),
            new Configuration("POSTER_POPULARITY", POSTER_INDEX),
            new Configuration("ALL_FOUR", TITLE_INDEX, YEAR_INDEX,
                    POPULARITY_INDEX, POSTER_INDEX)
    };

    // Same projection, predicates, bound parameters and ordering as MovieCatalog.
    // TOP_80 is its deterministic inner popularity query, not the random selection.
    private static final Workload[] WORKLOADS = {
            new Workload("BROWSE", SELECT + ORDER, new String[0], 9825, false),
            new Workload("TITLE_STAR", SELECT + "WHERE 1 AND title LIKE ? ESCAPE '\\'"
                    + " ORDER BY title LIKE ? ESCAPE '\\' DESC, popularity DESC, id",
                    new String[]{"%Star%", "Star%"}, 75, false),
            new Workload("YEAR_2010_2019", SELECT + "WHERE 1" + YEAR + ORDER,
                    new String[]{"2010", "2019"}, 2573, false),
            new Workload("GENRE_ACTION", SELECT + "WHERE 1" + GENRE + ORDER,
                    new String[]{"28"}, 2703, false),
            new Workload("COMBINED", SELECT + "WHERE 1" + GENRE + GENRE + YEAR + ORDER,
                    new String[]{"28", "53", "2010", "2019"}, 295, false),
            new Workload("TOP_80", "SELECT id FROM movies WHERE has_poster = 1"
                    + ORDER + " LIMIT 80", new String[0], 80, true)
    };

    @Test
    public void compareSearchIndexes() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        List<OpenCatalog> catalogs = new ArrayList<>();
        try {
            for (Configuration configuration : CONFIGURATIONS) {
                catalogs.add(openCatalog(context, configuration));
            }
            SQLiteDatabase baseline = catalogs.get(0).db;
            Log.i(TAG, "SEARCHMETA,sqlite_version," + DatabaseUtils.stringForQuery(
                    baseline, "SELECT sqlite_version()", null));
            Log.i(TAG, "SEARCHMETA,movies," + DatabaseUtils.longForQuery(
                    baseline, "SELECT COUNT(*) FROM movies", null));
            Log.i(TAG, "SEARCHMETA,warmups," + WARMUPS);
            Log.i(TAG, "SEARCHMETA,trials," + TRIALS);

            // Exact ordered reference results, captured outside timed executions.
            List<List<MovieRow>> reference = new ArrayList<>();
            for (Workload workload : WORKLOADS) {
                List<MovieRow> result = read(baseline, workload);
                assertEquals(workload.name, workload.expectedCount, result.size());
                reference.add(result);
            }

            // Capture the actual Android plans and warm every configuration.
            for (OpenCatalog catalog : catalogs) {
                for (int w = 0; w < WORKLOADS.length; w++) {
                    Workload workload = WORKLOADS[w];
                    Log.i(TAG, "SEARCHPLAN," + catalog.configuration.name + ","
                            + workload.name + "," + csv(queryPlan(catalog.db, workload)));
                    for (int warmup = 0; warmup < WARMUPS; warmup++) {
                        assertEquals(catalog.configuration.name + "/" + workload.name,
                                reference.get(w), read(catalog.db, workload));
                    }
                }
            }

            // Rotate both index and workload order to reduce fixed-order bias.
            // Each timed execution includes cursor creation, all selected column
            // reads, materialization and cursor close. Validation/logging are untimed.
            for (int trial = 1; trial <= TRIALS; trial++) {
                for (int offset = 0; offset < WORKLOADS.length; offset++) {
                    int w = (offset + trial - 1) % WORKLOADS.length;
                    Workload workload = WORKLOADS[w];
                    for (int c = 0; c < catalogs.size(); c++) {
                        OpenCatalog catalog = catalogs.get((c + trial - 1 + w)
                                % catalogs.size());
                        long start = System.nanoTime();
                        List<MovieRow> result = read(catalog.db, workload);
                        double elapsedMs = (System.nanoTime() - start) / 1_000_000.0;
                        assertEquals(catalog.configuration.name + "/" + workload.name,
                                reference.get(w), result);
                        Log.i(TAG, String.format(Locale.US, "SEARCH,%s,%s,%d,%.6f,%d",
                                catalog.configuration.name, workload.name, trial,
                                elapsedMs, result.size()));
                    }
                }
            }
        } finally {
            for (OpenCatalog catalog : catalogs) {
                try {
                    catalog.db.close();
                } finally {
                    SQLiteDatabase.deleteDatabase(catalog.file);
                }
            }
        }
    }

    private OpenCatalog openCatalog(Context context, Configuration configuration)
            throws Exception {
        File file = new File(context.getCacheDir(),
                "search-index-" + UUID.randomUUID() + ".db");
        SQLiteDatabase db = null;
        boolean success = false;
        try {
            // Copy the packaged database, never the user's live database.
            try (InputStream input = context.getAssets().open("medialist.db");
                 FileOutputStream output = new FileOutputStream(file)) {
                byte[] buffer = new byte[8192];
                int length;
                while ((length = input.read(buffer)) != -1) {
                    output.write(buffer, 0, length);
                }
            }
            SQLiteDatabase.OpenParams params = new SQLiteDatabase.OpenParams.Builder()
                    .addOpenFlags(SQLiteDatabase.NO_LOCALIZED_COLLATORS)
                    .setJournalMode("DELETE")
                    .setSynchronousMode("FULL")
                    .build();
            db = SQLiteDatabase.openDatabase(file, params);
            assertEquals(9825L, DatabaseUtils.longForQuery(db,
                    "SELECT COUNT(*) FROM movies", null));
            assertEquals("Expected original catalog without secondary indexes", 0L,
                    DatabaseUtils.longForQuery(db, "SELECT COUNT(*) FROM sqlite_master "
                            + "WHERE type = 'index' AND sql IS NOT NULL "
                            + "AND tbl_name IN ('movies', 'genres', 'movie_genres')", null));
            assertEquals("delete", DatabaseUtils.stringForQuery(db,
                    "PRAGMA journal_mode", null).toLowerCase(Locale.ROOT));
            assertEquals(2L, DatabaseUtils.longForQuery(db, "PRAGMA synchronous", null));
            for (String ddl : configuration.indexes) {
                db.execSQL(ddl);
            }
            // No ANALYZE: isolate the addition of indexes under the same settings.
            success = true;
            return new OpenCatalog(configuration, file, db);
        } finally {
            if (!success) {
                try {
                    if (db != null) db.close();
                } finally {
                    SQLiteDatabase.deleteDatabase(file);
                }
            }
        }
    }

    private List<MovieRow> read(SQLiteDatabase db, Workload workload) {
        List<MovieRow> rows = new ArrayList<>();
        try (Cursor cursor = db.rawQuery(workload.sql, workload.args)) {
            while (cursor.moveToNext()) {
                if (workload.idOnly) {
                    rows.add(new MovieRow(cursor.getLong(0), null, null, null, false));
                } else {
                    rows.add(new MovieRow(cursor.getLong(0), cursor.getString(1),
                            cursor.isNull(2) ? null : cursor.getInt(2),
                            cursor.getString(3), cursor.getInt(4) != 0));
                }
            }
        }
        return rows;
    }

    private String queryPlan(SQLiteDatabase db, Workload workload) {
        List<String> steps = new ArrayList<>();
        try (Cursor cursor = db.rawQuery("EXPLAIN QUERY PLAN " + workload.sql,
                workload.args)) {
            while (cursor.moveToNext()) {
                steps.add(cursor.getString(3));
            }
        }
        return String.join(" | ", steps);
    }

    private String csv(String text) {
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }
}
