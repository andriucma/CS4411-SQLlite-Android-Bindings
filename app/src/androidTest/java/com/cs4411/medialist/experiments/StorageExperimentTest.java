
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

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 28)
public final class StorageExperimentTest {

    private static final String TAG = "SQLiteExperiment";

    private static final int[] DATASET_SIZES = {
            1000, 10000, 100000
    };

    private static final int[] PAGE_SIZES = {
            1024, 4096, 16384
    };

    private static final int TRIALS = 3;

    @Test
    public void comparePhysicalStorage() {

        for (int rows : DATASET_SIZES) {

            for (int trial = 1; trial <= TRIALS; trial++) {

                for (int offset = 0;
                     offset < PAGE_SIZES.length;
                     offset++) {

                    int pageSize = PAGE_SIZES[
                            (offset + trial - 1)
                                    % PAGE_SIZES.length
                            ];

                    runExperiment(rows, pageSize, trial);
                }
            }
        }
    }

    private void runExperiment(int rows,
                               int pageSize,
                               int trial) {

        Context context = InstrumentationRegistry
                .getInstrumentation()
                .getTargetContext();

        File databaseFile = new File(
                context.getCacheDir(),
                "storage-" + UUID.randomUUID() + ".db"
        );

        SQLiteDatabase.OpenParams params =
                new SQLiteDatabase.OpenParams.Builder()
                        .addOpenFlags(
                                SQLiteDatabase.CREATE_IF_NECESSARY |
                                        SQLiteDatabase.NO_LOCALIZED_COLLATORS
                        )
                        .setJournalMode("DELETE")
                        .setSynchronousMode("FULL")
                        .build();

        SQLiteDatabase db = SQLiteDatabase.openDatabase(
                databaseFile, params);

        try {

            // Configure the database before inserting data.
            db.execSQL("PRAGMA auto_vacuum = NONE");
            db.execSQL("PRAGMA page_size = " + pageSize);

            // Ensure the requested storage settings
            // are applied to the database file.
            db.execSQL("VACUUM");

            verifyConfiguration(db, pageSize);

            db.execSQL(
                    "CREATE TABLE benchmark_movies (" +
                            "id INTEGER PRIMARY KEY, " +
                            "title TEXT NOT NULL, " +
                            "release_year INTEGER NOT NULL" +
                            ")"
            );

            // Phase 1: Populate the database.
            populateDatabase(db, rows);

            StorageSnapshot populated =
                    measureStorage(db, databaseFile);

            assertEquals(
                    (long) rows, populated.rows);

            assertEquals(
                    (long) pageSize, populated.pageSize);

            // Phase 2: Delete half of the records.
            db.execSQL(
                    "DELETE FROM benchmark_movies " +
                            "WHERE id > ?",
                    new Object[]{rows / 2}
            );

            StorageSnapshot deleted =
                    measureStorage(db, databaseFile);

            assertEquals(
                    (long) rows / 2, deleted.rows);

            // Phase 3: Reclaim unused storage.
            long start = System.nanoTime();

            db.execSQL("VACUUM");

            double vacuumMs =
                    (System.nanoTime() - start)
                            / 1_000_000.0;

            StorageSnapshot vacuumed =
                    measureStorage(db, databaseFile);

            assertEquals(
                    (long) rows / 2, vacuumed.rows);

            assertEquals(
                    (long) pageSize, vacuumed.pageSize);

            assertEquals(0L, vacuumed.freelistCount);

            assertTrue(
                    vacuumed.fileBytes <= deleted.fileBytes);

            // Verify structural integrity.
            try (Cursor cursor = db.rawQuery(
                    "PRAGMA integrity_check", null)) {

                assertTrue(cursor.moveToFirst());

                assertEquals("ok", cursor.getString(0));

                assertFalse(cursor.moveToNext());
            }

            long reclaimedBytes =
                    deleted.fileBytes - vacuumed.fileBytes;

            double bytesPerRow =
                    (double) populated.fileBytes / rows;

            Log.i(TAG, String.format(
                    Locale.US,
                    "STORAGE,%d,%d,%d," +
                            "%d,%d,%d," +
                            "%d,%d,%d," +
                            "%d,%d,%d," +
                            "%d,%.3f,%.3f",
                    rows,
                    trial,
                    pageSize,

                    populated.fileBytes,
                    populated.pageCount,
                    populated.freelistCount,

                    deleted.fileBytes,
                    deleted.pageCount,
                    deleted.freelistCount,

                    vacuumed.fileBytes,
                    vacuumed.pageCount,
                    vacuumed.freelistCount,

                    reclaimedBytes,
                    bytesPerRow,
                    vacuumMs
            ));

        } finally {

            db.close();

            SQLiteDatabase.deleteDatabase(databaseFile);
        }
    }

    private void populateDatabase(SQLiteDatabase db,
                                  int rows) {

        try (SQLiteStatement statement =
                     db.compileStatement(
                             "INSERT INTO benchmark_movies " +
                                     "(id, title, release_year) " +
                                     "VALUES (?, ?, ?)")) {

            db.beginTransaction();

            try {

                for (int i = 1; i <= rows; i++) {

                    statement.bindLong(1, i);

                    statement.bindString(
                            2, "Movie " + i);

                    statement.bindLong(
                            3, 1980 + (i % 45));

                    statement.executeInsert();
                }

                db.setTransactionSuccessful();

            } finally {

                db.endTransaction();
            }
        }
    }

    private void verifyConfiguration(
            SQLiteDatabase db, int expectedPageSize) {

        assertEquals(
                (long) expectedPageSize,
                readPragma(db, "page_size")
        );

        assertEquals(
                0L,
                readPragma(db, "auto_vacuum")
        );

        assertEquals(
                2L,
                readPragma(db, "synchronous")
        );

        try (Cursor cursor = db.rawQuery(
                "PRAGMA journal_mode", null)) {

            assertTrue(cursor.moveToFirst());

            assertEquals(
                    "delete",
                    cursor.getString(0)
                            .toLowerCase(Locale.ROOT)
            );
        }
    }

    private StorageSnapshot measureStorage(
            SQLiteDatabase db, File databaseFile) {

        long rows = DatabaseUtils.longForQuery(
                db,
                "SELECT COUNT(*) FROM benchmark_movies",
                null
        );

        long pageSize = readPragma(db, "page_size");

        long pageCount = readPragma(db, "page_count");

        long freelistCount =
                readPragma(db, "freelist_count");

        long fileBytes = databaseFile.length();

        // The database file consists of fixed-size pages.
        assertEquals(
                pageSize * pageCount, fileBytes);

        assertTrue(freelistCount <= pageCount);

        return new StorageSnapshot(
                rows,
                pageSize,
                pageCount,
                freelistCount,
                fileBytes
        );
    }

    private long readPragma(SQLiteDatabase db,
                            String pragma) {

        return DatabaseUtils.longForQuery(
                db,
                "PRAGMA " + pragma,
                null
        );
    }

    private static final class StorageSnapshot {

        final long rows;
        final long pageSize;
        final long pageCount;
        final long freelistCount;
        final long fileBytes;

        StorageSnapshot(
                long rows,
                long pageSize,
                long pageCount,
                long freelistCount,
                long fileBytes) {

            this.rows = rows;
            this.pageSize = pageSize;
            this.pageCount = pageCount;
            this.freelistCount = freelistCount;
            this.fileBytes = fileBytes;
        }
    }
}
