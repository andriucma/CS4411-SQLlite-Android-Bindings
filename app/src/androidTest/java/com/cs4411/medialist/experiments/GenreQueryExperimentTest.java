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
public final class GenreQueryExperimentTest {
    private static final String TAG = "SQLiteExperiment";
    private static final int WARMUPS = 2;
    private static final int TRIALS = 5;
    private static final String SELECT =
            "SELECT movies.id, movies.title, movies.release_year, movies.overview, "
                    + "movies.has_poster FROM movies";
    private static final String ORDER = " ORDER BY movies.popularity DESC, movies.id";
    private static final String REVERSE_INDEX =
            "CREATE INDEX idx_movie_genres_reverse ON movie_genres(genre_id, movie_id)";

    private enum Form { EXISTS, JOIN, IN }
    private record Configuration(String name, String... indexes) {}
    private record Workload(String name, String[] genres, boolean year, int expectedCount) {}
    private record Query(String sql, String[] args) {}
    private record MovieRow(long id, String title, Integer year,
                            String overview, boolean hasPoster) {}
    private record OpenCatalog(Configuration configuration, File file,
                               SQLiteDatabase db) {}
    private static final Configuration[] CONFIGURATIONS = {
            new Configuration("BASELINE"),
            new Configuration("REVERSE", REVERSE_INDEX)
    };
    private static final Workload[] WORKLOADS = {
            new Workload("ACTION", new String[]{"28"}, false, 2703),
            new Workload("ACTION_THRILLER", new String[]{"28", "53"}, false, 1048),
            new Workload("ACTION_THRILLER_YEAR", new String[]{"28", "53"}, true, 295)
    };

    // Each selected genre must match. The movie_genres primary key guarantees
    // at most one match per movie for each genre, so repeated joins cannot
    // duplicate movies. No DISTINCT or GROUP BY is required.
    private Query query(Workload workload, Form form) {
        StringBuilder sql = new StringBuilder(SELECT);
        List<String> args = new ArrayList<>();
        if (form == Form.JOIN) {
            for (int i = 0; i < workload.genres.length; i++) {
                String alias = "mg" + i;
                sql.append(" JOIN movie_genres ").append(alias)
                        .append(" ON ").append(alias).append(".movie_id = movies.id")
                        .append(" AND ").append(alias).append(".genre_id = ?");
                args.add(workload.genres[i]);
            }
        }
        sql.append(" WHERE 1");
        if (form != Form.JOIN) {
            for (String genre : workload.genres) {
                if (form == Form.EXISTS) {
                    sql.append(" AND EXISTS (SELECT 1 FROM movie_genres "
                            + "WHERE movie_id = movies.id AND genre_id = ?)");
                } else {
                    sql.append(" AND movies.id IN (SELECT movie_id FROM movie_genres "
                            + "WHERE genre_id = ?)");
                }
                args.add(genre);
            }
        }
        if (workload.year) {
            sql.append(" AND movies.release_year >= ? AND movies.release_year <= ?");
            args.add("2010");
            args.add("2019");
        }
        sql.append(ORDER);
        return new Query(sql.toString(), args.toArray(new String[0]));
    }

    @Test
    public void compareGenreQueries() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        List<OpenCatalog> catalogs = new ArrayList<>();
        try {
            for (Configuration configuration : CONFIGURATIONS) {
                catalogs.add(openCatalog(context, configuration));
            }
            SQLiteDatabase baseline = catalogs.get(0).db;
            Log.i(TAG, "GENREMETA,sqlite_version," + DatabaseUtils.stringForQuery(
                    baseline, "SELECT sqlite_version()", null));
            Log.i(TAG, "GENREMETA,movies," + DatabaseUtils.longForQuery(
                    baseline, "SELECT COUNT(*) FROM movies", null));
            Log.i(TAG, "GENREMETA,movie_genres," + DatabaseUtils.longForQuery(
                    baseline, "SELECT COUNT(*) FROM movie_genres", null));
            Log.i(TAG, "GENREMETA,warmups," + WARMUPS);
            Log.i(TAG, "GENREMETA,trials," + TRIALS);

            List<List<MovieRow>> reference = new ArrayList<>();
            for (Workload workload : WORKLOADS) {
                List<MovieRow> result = read(baseline, query(workload, Form.EXISTS));
                assertEquals(workload.name, workload.expectedCount, result.size());
                reference.add(result);
            }
            Form[] forms = Form.values();
            for (OpenCatalog catalog : catalogs) {
                for (int w = 0; w < WORKLOADS.length; w++) {
                    Workload workload = WORKLOADS[w];
                    for (Form form : forms) {
                        Query q = query(workload, form);
                        String label = catalog.configuration.name + "/" + workload.name + "/" + form;
                        Log.i(TAG, "GENREPLAN," + catalog.configuration.name + ","
                                + workload.name + "," + form.name() + "," + csv(queryPlan(catalog.db, q)));
                        for (int warmup = 0; warmup < WARMUPS; warmup++) {
                            assertEquals(label, reference.get(w), read(catalog.db, q));
                        }
                    }
                }
            }
            // Rotate workload and formulation/configuration order between trials.
            // Query construction, validation and logging are outside the timed region.
            int combinations = catalogs.size() * forms.length;
            for (int trial = 1; trial <= TRIALS; trial++) {
                for (int offset = 0; offset < WORKLOADS.length; offset++) {
                    int w = (offset + trial - 1) % WORKLOADS.length;
                    Workload workload = WORKLOADS[w];
                    for (int i = 0; i < combinations; i++) {
                        int c = (i + trial - 1 + w) % combinations;
                        OpenCatalog catalog = catalogs.get(c / forms.length);
                        Form form = forms[c % forms.length];
                        Query q = query(workload, form);
                        long start = System.nanoTime();
                        List<MovieRow> result = read(catalog.db, q);
                        double elapsedMs = (System.nanoTime() - start) / 1_000_000.0;
                        assertEquals(catalog.configuration.name + "/" + workload.name + "/" + form,
                                reference.get(w), result);
                        Log.i(TAG, String.format(Locale.US, "GENRE,%s,%s,%s,%d,%.6f,%d",
                                catalog.configuration.name, workload.name, form.name(), trial,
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
                "genre-query-" + UUID.randomUUID() + ".db");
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

    private List<MovieRow> read(SQLiteDatabase db, Query query) {
        List<MovieRow> rows = new ArrayList<>();
        try (Cursor cursor = db.rawQuery(query.sql, query.args)) {
            while (cursor.moveToNext()) {
                rows.add(new MovieRow(cursor.getLong(0), cursor.getString(1),
                        cursor.isNull(2) ? null : cursor.getInt(2),
                        cursor.getString(3), cursor.getInt(4) != 0));
            }
        }
        return rows;
    }

    private String queryPlan(SQLiteDatabase db, Query query) {
        List<String> steps = new ArrayList<>();
        try (Cursor cursor = db.rawQuery("EXPLAIN QUERY PLAN " + query.sql, query.args)) {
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
