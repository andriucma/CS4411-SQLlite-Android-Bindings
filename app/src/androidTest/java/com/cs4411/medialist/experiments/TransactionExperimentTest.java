
package com.cs4411.medialist.experiments;

import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.util.Locale;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public final class TransactionExperimentTest {

    private static final String TAG = "SQLiteExperiment";

    private static final int[] DATASET_SIZES = {
            1000, 10000
    };

    private static final int TRIALS = 3;

    @Test
    public void compareTransactionPerformance() {

        for (int rows : DATASET_SIZES) {

            for (int trial = 1; trial <= TRIALS; trial++) {

                // Alternate execution order to reduce bias.
                if (trial % 2 == 1) {

                    runExperiment(rows, trial, false);
                    runExperiment(rows, trial, true);

                } else {

                    runExperiment(rows, trial, true);
                    runExperiment(rows, trial, false);
                }
            }
        }
    }

    private void runExperiment(int rows,
                               int trial,
                               boolean batched) {

        Context context = InstrumentationRegistry
                .getInstrumentation()
                .getTargetContext();

        File databaseFile = new File(
                context.getCacheDir(),
                "transaction-" + UUID.randomUUID() + ".db"
        );

        SQLiteDatabase db = SQLiteDatabase
                .openOrCreateDatabase(databaseFile, null);

        try {

            // Keep durability settings identical.
            try (Cursor cursor = db.rawQuery(
                    "PRAGMA journal_mode = DELETE", null)) {

                assertTrue(cursor.moveToFirst());

                assertEquals(
                        "delete",
                        cursor.getString(0)
                                .toLowerCase(Locale.ROOT)
                );
            }

            db.execSQL("PRAGMA synchronous = FULL");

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

            double elapsedMs;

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

                long end = System.nanoTime();

                elapsedMs = (end - start) / 1_000_000.0;
            }

            // Confirm that both strategies inserted
            // exactly the same number of records.
            long actualRows = DatabaseUtils.longForQuery(
                    db,
                    "SELECT COUNT(*) FROM benchmark_movies",
                    null
            );

            assertEquals((long) rows, actualRows);

            String mode = batched
                    ? "BATCHED"
                    : "INDIVIDUAL";

            Log.i(TAG, String.format(
                    Locale.US,
                    "TXN,%d,%d,%s,%.3f",
                    rows,
                    trial,
                    mode,
                    elapsedMs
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
}
