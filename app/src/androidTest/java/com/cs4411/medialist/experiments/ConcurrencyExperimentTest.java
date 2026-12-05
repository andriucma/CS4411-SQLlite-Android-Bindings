
package com.cs4411.medialist.experiments;

import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteDatabaseLockedException;
import android.database.sqlite.SQLiteTableLockedException;
import android.os.SystemClock;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 28)
public final class ConcurrencyExperimentTest {

    private static final String TAG = "SQLiteExperiment";

    private static final int TRIALS = 3;

    private static final long HOLD_MS = 750;

    private static final String[] JOURNAL_MODES = {
            "DELETE", "WAL"
    };

    private enum Scenario {
        EXCLUSIVE_READER,
        NON_EXCLUSIVE_READER,
        COMPETING_WRITER
    }

    @Test
    public void compareConcurrency() throws Exception {

        for (int trial = 1; trial <= TRIALS; trial++) {

            for (Scenario scenario : Scenario.values()) {

                for (int offset = 0; offset < 2; offset++) {

                    String journalMode = JOURNAL_MODES[
                            (offset + trial - 1) % 2
                            ];

                    runExperiment(
                            journalMode,
                            scenario,
                            trial
                    );
                }
            }
        }
    }

    private void runExperiment(
            String journalMode,
            Scenario scenario,
            int trial) throws Exception {

        Context context = InstrumentationRegistry
                .getInstrumentation()
                .getTargetContext();

        File databaseFile = new File(
                context.getCacheDir(),
                "concurrency-" + UUID.randomUUID() + ".db"
        );

        SQLiteDatabase writer = null;
        SQLiteDatabase second = null;

        ExecutorService executor =
                Executors.newSingleThreadExecutor();

        try {

            writer = openDatabase(
                    databaseFile, journalMode);

            verifyConfiguration(writer, journalMode);

            writer.execSQL(
                    "CREATE TABLE benchmark (" +
                            "id INTEGER PRIMARY KEY, " +
                            "value INTEGER NOT NULL" +
                            ")"
            );

            writer.execSQL(
                    "INSERT INTO benchmark VALUES (1, 0)"
            );

            second = openDatabase(
                    databaseFile, journalMode);

            verifyConfiguration(second, journalMode);

            final SQLiteDatabase secondConnection = second;

            // Warm up the second connection.
            assertEquals(
                    0L,
                    executor.submit(
                            () -> readValue(secondConnection)
                    ).get(10, TimeUnit.SECONDS).longValue()
            );

            CountDownLatch started = new CountDownLatch(1);

            Future<ProbeResult> future;

            long releaseTime;

            if (scenario == Scenario.EXCLUSIVE_READER) {
                writer.beginTransaction();
            } else {
                writer.beginTransactionNonExclusive();
            }

            try {

                // Change the value without committing.
                writer.execSQL(
                        "UPDATE benchmark SET value = 1 " +
                                "WHERE id = 1"
                );

                assertEquals(1L, readValue(writer));

                // Attempt concurrent access.
                future = executor.submit(
                        () -> runProbe(
                                secondConnection,
                                scenario,
                                started
                        )
                );

                assertTrue(
                        started.await(5, TimeUnit.SECONDS)
                );

                // Keep the first write transaction open.
                SystemClock.sleep(HOLD_MS);

                writer.setTransactionSuccessful();

                releaseTime = System.nanoTime();

            } finally {

                writer.endTransaction();
            }

            ProbeResult result =
                    future.get(15, TimeUnit.SECONDS);

            boolean completedBeforeCommit =
                    result.finishedAt < releaseTime;

            long finalValue = readValue(writer);

            if (scenario == Scenario.COMPETING_WRITER) {

                if (result.success) {

                    // The second writer cannot succeed
                    // before the first writer releases its lock.
                    assertFalse(completedBeforeCommit);

                    assertEquals(2L, finalValue);

                } else {

                    assertEquals(1L, finalValue);
                }

            } else {

                if (result.success) {

                    assertTrue(
                            result.observedValue == 0 ||
                                    result.observedValue == 1
                    );

                    // A successful read completed before
                    // commit must see the original value.
                    if (completedBeforeCommit) {
                        assertEquals(
                                0L, result.observedValue);
                    }
                }

                assertEquals(1L, finalValue);
            }

            Log.i(TAG, String.format(
                    Locale.US,
                    "CONCURRENCY,%d,%s,%s,%d,%s,%s,%.3f,%s,%d",
                    trial,
                    journalMode,
                    scenario.name(),
                    HOLD_MS,
                    result.success ? "SUCCESS" : "LOCKED",
                    completedBeforeCommit,
                    result.elapsedMs,
                    result.success
                            ? String.valueOf(result.observedValue)
                            : "",
                    finalValue
            ));

        } finally {

            executor.shutdownNow();

            executor.awaitTermination(
                    20, TimeUnit.SECONDS);

            if (second != null) {
                second.close();
            }

            if (writer != null) {
                writer.close();
            }

            SQLiteDatabase.deleteDatabase(databaseFile);
        }
    }

    private ProbeResult runProbe(
            SQLiteDatabase db,
            Scenario scenario,
            CountDownLatch started) {

        long start = System.nanoTime();

        started.countDown();

        try {

            long observedValue;

            if (scenario == Scenario.COMPETING_WRITER) {

                db.execSQL(
                        "UPDATE benchmark " +
                                "SET value = value + 1 " +
                                "WHERE id = 1"
                );

                observedValue = readValue(db);

            } else {

                observedValue = readValue(db);
            }

            return new ProbeResult(
                    true,
                    observedValue,
                    start,
                    System.nanoTime()
            );

        } catch (SQLiteDatabaseLockedException |
                 SQLiteTableLockedException e) {

            return new ProbeResult(
                    false,
                    -1,
                    start,
                    System.nanoTime()
            );
        }
    }

    private SQLiteDatabase openDatabase(
            File file,
            String journalMode) {

        SQLiteDatabase.OpenParams.Builder builder =
                new SQLiteDatabase.OpenParams.Builder()
                        .addOpenFlags(
                                SQLiteDatabase.CREATE_IF_NECESSARY)
                        .setJournalMode(journalMode)
                        .setSynchronousMode("FULL");

        if ("WAL".equals(journalMode)) {

            builder.addOpenFlags(
                    SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING
            );
        }

        return SQLiteDatabase.openDatabase(
                file, builder.build());
    }

    private void verifyConfiguration(
            SQLiteDatabase db,
            String journalMode) {

        try (Cursor cursor = db.rawQuery(
                "PRAGMA journal_mode", null)) {

            assertTrue(cursor.moveToFirst());

            assertEquals(
                    journalMode,
                    cursor.getString(0)
                            .toUpperCase(Locale.ROOT)
            );
        }

        assertEquals(
                2L,
                DatabaseUtils.longForQuery(
                        db, "PRAGMA synchronous", null)
        );
    }

    private long readValue(SQLiteDatabase db) {

        return DatabaseUtils.longForQuery(
                db,
                "SELECT value FROM benchmark WHERE id = 1",
                null
        );
    }

    private static final class ProbeResult {

        final boolean success;

        final long observedValue;

        final long finishedAt;

        final double elapsedMs;

        ProbeResult(
                boolean success,
                long observedValue,
                long startedAt,
                long finishedAt) {

            this.success = success;

            this.observedValue = observedValue;

            this.finishedAt = finishedAt;

            this.elapsedMs =
                    (finishedAt - startedAt) / 1_000_000.0;
        }
    }
}
