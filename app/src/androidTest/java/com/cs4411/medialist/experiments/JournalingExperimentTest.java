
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
import java.util.Locale;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 28)
public final class JournalingExperimentTest {

    private static final String TAG = "SQLiteExperiment";

    private static final int[] DATASET_SIZES = {
            1000, 10000
    };

    private static final int TRIALS = 3;

    @Test
    public void compareJournalingPerformance() {

        for (int rows : DATASET_SIZES) {

            for (int trial = 1; trial <= TRIALS; trial++) {

                // Rotate configuration order between trials.
                for (int offset = 0; offset < 4; offset++) {

                    int configuration =
                            (offset + trial - 1) % 4;

                    boolean wal = configuration >= 2;

                    boolean batched =
                            configuration % 2 == 1;

                    runExperiment(
                            rows, trial, wal, batched);
                }
            }
        }
    }

    private void runExperiment(int rows,
                               int trial,
                               boolean wal,
                               boolean batched) {

        Context context = InstrumentationRegistry
                .getInstrumentation()
                .getTargetContext();

        File databaseFile = new File(
                context.getCacheDir(),
                "journaling-" + UUID.randomUUID() + ".db"
        );

        String journalMode = wal ? "WAL" : "DELETE";

        SQLiteDatabase.OpenParams.Builder builder =
                new SQLiteDatabase.OpenParams.Builder()
                        .addOpenFlags(
                                SQLiteDatabase.CREATE_IF_NECESSARY)
                        .setJournalMode(journalMode)
                        .setSynchronousMode("FULL");

        if (wal) {

            builder.addOpenFlags(
                    SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING);
        }

        SQLiteDatabase db = SQLiteDatabase.openDatabase(
                databaseFile,
                builder.build()
        );

        try {

            // Verify the actual journal mode.
            try (Cursor cursor = db.rawQuery(
                    "PRAGMA journal_mode", null)) {

                assertTrue(cursor.moveToFirst());

                assertEquals(
                        journalMode,
                        cursor.getString(0)
                                .toUpperCase(Locale.ROOT)
                );
            }

            // Verify FULL synchronization.
            assertEquals(
                    2L,
                    DatabaseUtils.longForQuery(
                            db, "PRAGMA synchronous", null)
            );

            db.execSQL(
                    "CREATE TABLE benchmark_movies (" +
                            "id INTEGER PRIMARY KEY, " +
                            "title TEXT NOT NULL, " +
                            "release_year INTEGER NOT NULL" +
                            ")"
            );

            // Remove setup-related WAL contents.
            if (wal) {
                checkpoint(db);
            }

            double insertMs;

            try (SQLiteStatement statement =
                         db.compileStatement(
                                 "INSERT INTO benchmark_movies " +
                                         "(id, title, release_year) " +
                                         "VALUES (?, ?, ?)")) {

                long start = System.nanoTime();

                if (batched) {

                    db.beginTransaction();

                    try {

                        insertRows(statement, rows);

                        db.setTransactionSuccessful();

                    } finally {

                        db.endTransaction();
                    }

                } else {

                    insertRows(statement, rows);
                }

                insertMs =
                        (System.nanoTime() - start)
                                / 1_000_000.0;
            }

            // Measure database and WAL sizes before
            // performing the final explicit checkpoint.
            long databaseBytes = databaseFile.length();

            File walFile = new File(
                    databaseFile.getPath() + "-wal"
            );

            long walBytes = walFile.exists()
                    ? walFile.length()
                    : 0;

            double checkpointMs = 0;

            if (wal) {

                long start = System.nanoTime();

                checkpoint(db);

                checkpointMs =
                        (System.nanoTime() - start)
                                / 1_000_000.0;
            }

            // Verify that all records were inserted.
            assertEquals(
                    (long) rows,
                    DatabaseUtils.longForQuery(
                            db,
                            "SELECT COUNT(*) FROM benchmark_movies",
                            null
                    )
            );

            // Verify structural integrity.
            try (Cursor cursor = db.rawQuery(
                    "PRAGMA integrity_check", null)) {

                assertTrue(cursor.moveToFirst());

                assertEquals("ok", cursor.getString(0));
            }

            String strategy = batched
                    ? "BATCHED"
                    : "INDIVIDUAL";

            Log.i(TAG, String.format(
                    Locale.US,
                    "JOURNAL,%d,%d,%s,%s,%.3f,%.3f,%.3f,%d,%d",
                    rows,
                    trial,
                    journalMode,
                    strategy,
                    insertMs,
                    checkpointMs,
                    insertMs + checkpointMs,
                    databaseBytes,
                    walBytes
            ));

        } finally {

            db.close();

            SQLiteDatabase.deleteDatabase(databaseFile);
        }
    }

    private void insertRows(SQLiteStatement statement,
                            int rows) {

        for (int i = 1; i <= rows; i++) {

            statement.bindLong(1, i);

            statement.bindString(2, "Movie " + i);

            statement.bindLong(3, 1980 + (i % 45));

            statement.executeInsert();
        }
    }

    private void checkpoint(SQLiteDatabase db) {

        try (Cursor cursor = db.rawQuery(
                "PRAGMA wal_checkpoint(TRUNCATE)", null)) {

            assertTrue(cursor.moveToFirst());

            // Zero indicates that the checkpoint
            // was not blocked by another connection.
            assertEquals(0, cursor.getInt(0));
        }
    }
}
