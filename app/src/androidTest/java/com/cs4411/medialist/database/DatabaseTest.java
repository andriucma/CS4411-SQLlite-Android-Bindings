
package com.cs4411.medialist.database;

import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteConstraintException;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Before;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.UUID;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class DatabaseTest {

    private DatabaseHelper helper;
    private SQLiteDatabase db;
    private AccountRepository accounts;
    private WatchlistRepository watchlist;

    private String testPrefix;
    private long movieId;

    private static final String PASSWORD = "TestPassword123";

    @Before
    public void setUp() {

        Context context = InstrumentationRegistry
                .getInstrumentation()
                .getTargetContext();

        helper = DatabaseHelper.getInstance(context);
        db = helper.getWritableDatabase();

        accounts = new AccountRepository(context);
        watchlist = new WatchlistRepository(context);

        testPrefix = "test-" + UUID.randomUUID();

        movieId = DatabaseUtils.longForQuery(
                db,
                "SELECT id FROM movies ORDER BY id LIMIT 1",
                null
        );
    }

    @After
    public void tearDown() {

        if (helper != null && testPrefix != null) {

            helper.getWritableDatabase().delete(
                    "accounts",
                    "username LIKE ?",
                    new String[]{testPrefix + "%"}
            );
        }
    }

    private long createAccount(String suffix) {
        return accounts.register(
                testPrefix + suffix,
                PASSWORD
        );
    }

    @Test
    public void testAuthentication() {

        String username = testPrefix + "-auth";

        long accountId = accounts.register(
                username, PASSWORD);

        assertTrue(accounts.usernameExists(username));

        assertEquals(
                Long.valueOf(accountId),
                accounts.login(username, PASSWORD)
        );

        assertNull(accounts.login(
                username, "incorrect-password"));

        assertNull(accounts.login(
                testPrefix + "-unknown", PASSWORD));
    }

    @Test
    public void testDuplicateUsername() {

        createAccount("-duplicate");

        assertThrows(
                SQLiteConstraintException.class,
                () -> createAccount("-duplicate")
        );
    }

    @Test
    public void testWatchlistCRUD() {

        long accountId = createAccount("-crud");

        assertEquals(
                0, watchlist.getWatchlistCount(accountId));

        assertTrue(
                watchlist.addMovie(accountId, movieId));

        assertFalse(
                watchlist.addMovie(accountId, movieId));

        assertTrue(
                watchlist.containsMovie(accountId, movieId));

        assertEquals(
                1, watchlist.getWatchlistCount(accountId));

        assertTrue(
                watchlist.setWatched(accountId, movieId, true));

        try (Cursor cursor =
                     watchlist.getWatchlist(accountId)) {

            assertTrue(cursor.moveToFirst());

            assertEquals(
                    movieId,
                    cursor.getLong(
                            cursor.getColumnIndexOrThrow("id"))
            );

            assertEquals(
                    1,
                    cursor.getInt(
                            cursor.getColumnIndexOrThrow("watched"))
            );

            assertFalse(cursor.moveToNext());
        }

        assertTrue(
                watchlist.setWatched(accountId, movieId, false));

        try (Cursor cursor =
                     watchlist.getWatchlist(accountId)) {

            assertTrue(cursor.moveToFirst());

            assertEquals(
                    0,
                    cursor.getInt(
                            cursor.getColumnIndexOrThrow("watched"))
            );
        }

        assertTrue(
                watchlist.removeMovie(accountId, movieId));

        assertFalse(
                watchlist.containsMovie(accountId, movieId));

        assertEquals(
                0, watchlist.getWatchlistCount(accountId));
    }

    @Test
    public void testAccountIsolation() {

        long accountA = createAccount("-a");
        long accountB = createAccount("-b");

        assertTrue(
                watchlist.addMovie(accountA, movieId));

        assertFalse(
                watchlist.containsMovie(accountB, movieId));

        assertTrue(
                watchlist.addMovie(accountB, movieId));

        assertTrue(
                watchlist.removeMovie(accountA, movieId));

        assertFalse(
                watchlist.containsMovie(accountA, movieId));

        assertTrue(
                watchlist.containsMovie(accountB, movieId));
    }

    @Test
    public void testForeignKeyConstraints() {

        long accountId = createAccount("-fk");

        assertThrows(
                SQLiteConstraintException.class,
                () -> watchlist.addMovie(accountId, -1)
        );

        assertThrows(
                SQLiteConstraintException.class,
                () -> watchlist.addMovie(-1, movieId)
        );

        assertEquals(
                0, watchlist.getWatchlistCount(accountId));
    }

    @Test
    public void testWatchedCheckConstraint() {

        long accountId = createAccount("-check");

        watchlist.addMovie(accountId, movieId);

        assertThrows(
                SQLiteConstraintException.class,
                () -> db.execSQL(
                        "UPDATE watchlist SET watched = 2 " +
                                "WHERE account_id = ? AND movie_id = ?",
                        new Object[]{accountId, movieId}
                )
        );

        try (Cursor cursor =
                     watchlist.getWatchlist(accountId)) {

            assertTrue(cursor.moveToFirst());

            assertEquals(
                    0,
                    cursor.getInt(
                            cursor.getColumnIndexOrThrow("watched"))
            );
        }
    }

    @Test
    public void testCascadeDelete() {

        long accountId = createAccount("-cascade");

        watchlist.addMovie(accountId, movieId);

        assertEquals(
                1, watchlist.getWatchlistCount(accountId));

        int deleted = db.delete(
                "accounts",
                "id = ?",
                new String[]{String.valueOf(accountId)}
        );

        assertEquals(1, deleted);

        assertEquals(
                0, watchlist.getWatchlistCount(accountId));

        long movieCount = DatabaseUtils.longForQuery(
                db,
                "SELECT COUNT(*) FROM movies WHERE id = ?",
                new String[]{String.valueOf(movieId)}
        );

        assertEquals(1L, movieCount);
    }

    @Test
    public void testTransactionRollback() {

        long accountId = createAccount("-rollback");

        db.beginTransaction();

        try {

            db.execSQL(
                    "INSERT INTO watchlist " +
                            "(account_id, movie_id) VALUES (?, ?)",
                    new Object[]{accountId, movieId}
            );

            assertTrue(
                    watchlist.containsMovie(accountId, movieId));

            // Deliberately do not call
            // db.setTransactionSuccessful().

        } finally {
            db.endTransaction();
        }

        assertFalse(
                watchlist.containsMovie(accountId, movieId));
    }

    @Test
    public void testPersistence() {

        long accountId = createAccount("-persistence");

        watchlist.addMovie(accountId, movieId);
        watchlist.setWatched(accountId, movieId, true);

        helper.close();

        db = helper.getWritableDatabase();

        assertEquals(
                Long.valueOf(accountId),
                accounts.login(
                        testPrefix + "-persistence",
                        PASSWORD)
        );

        assertTrue(
                watchlist.containsMovie(accountId, movieId));

        try (Cursor cursor =
                     watchlist.getWatchlist(accountId)) {

            assertTrue(cursor.moveToFirst());

            assertEquals(
                    1,
                    cursor.getInt(
                            cursor.getColumnIndexOrThrow("watched"))
            );
        }
    }

    @Test
    public void testDatabaseIntegrity() {

        try (Cursor cursor =
                     db.rawQuery("PRAGMA integrity_check", null)) {

            assertTrue(cursor.moveToFirst());
            assertEquals("ok", cursor.getString(0));
            assertFalse(cursor.moveToNext());
        }

        try (Cursor cursor =
                     db.rawQuery("PRAGMA foreign_key_check", null)) {

            assertFalse(cursor.moveToFirst());
        }

        assertEquals(
                1L,
                DatabaseUtils.longForQuery(
                        db, "PRAGMA foreign_keys", null)
        );

        assertEquals(
                3L,
                DatabaseUtils.longForQuery(
                        db, "PRAGMA user_version", null)
        );

        assertEquals(
                9825L,
                DatabaseUtils.longForQuery(
                        db, "SELECT COUNT(*) FROM movies", null)
        );
    }
}
