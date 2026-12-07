package com.cs4411.medialist.database;

import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.UUID;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class CatalogMigrationTest {
    @Test public void freshInstallation() {
        verifyInstallation(0);
    }

    @Test public void upgradeFromVersionOne() {
        verifyInstallation(1);
    }

    @Test public void upgradeFromVersionTwoPreservesUserData() {
        verifyInstallation(2);
    }

    private void verifyInstallation(int oldVersion) {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String name = "catalog-migration-" + UUID.randomUUID() + ".db";
        DatabaseHelper helper = null;
        try {
            // The named helper copies the actual bundled catalog, not user data.
            helper = new DatabaseHelper(context, name);
            if (oldVersion != 0) {
                // Construct the legacy database before invoking SQLiteOpenHelper.
                try (SQLiteDatabase legacy = SQLiteDatabase.openDatabase(
                        context.getDatabasePath(name).getPath(), null, SQLiteDatabase.OPEN_READWRITE)) {
                    legacy.setForeignKeyConstraintsEnabled(true);
                    if (oldVersion == 2) {
                        legacy.execSQL("CREATE TABLE accounts (id INTEGER PRIMARY KEY, "
                                + "username TEXT NOT NULL UNIQUE, password_hash TEXT NOT NULL, "
                                + "password_salt TEXT NOT NULL)");
                        legacy.execSQL("CREATE TABLE watchlist (account_id INTEGER NOT NULL, "
                                + "movie_id INTEGER NOT NULL, watched INTEGER NOT NULL DEFAULT 0 "
                                + "CHECK (watched IN (0, 1)), date_added TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, "
                                + "PRIMARY KEY (account_id, movie_id), "
                                + "FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE CASCADE, "
                                + "FOREIGN KEY (movie_id) REFERENCES movies(id) ON DELETE CASCADE) WITHOUT ROWID");
                        legacy.execSQL("CREATE INDEX idx_watchlist_movie ON watchlist(movie_id)");
                        // Two independent accounts, including a watched and an unwatched entry.
                        legacy.execSQL("INSERT INTO accounts VALUES (1,'legacy-a','hash-a','salt-a'),"
                                + "(2,'legacy-b','hash-b','salt-b')");
                        legacy.execSQL("INSERT INTO watchlist (account_id,movie_id,watched,date_added) "
                                + "SELECT 1,id,1,'2026-01-01 12:00:00' FROM movies ORDER BY id LIMIT 1");
                        legacy.execSQL("INSERT INTO watchlist (account_id,movie_id,watched,date_added) "
                                + "SELECT 2,id,0,'2026-01-02 12:00:00' FROM movies ORDER BY id LIMIT 1");
                    }
                    legacy.setVersion(oldVersion);
                    assertEquals(0L, count(legacy, "SELECT COUNT(*) FROM sqlite_master WHERE type='index' "
                            + "AND name IN ('idx_movies_poster_popularity','idx_movie_genres_reverse')"));
                }
            }
            // Actual framework-controlled onCreate/onUpgrade invocation.
            SQLiteDatabase db = helper.getWritableDatabase();
            assertEquals(3, db.getVersion());
            assertEquals(9825L, count(db, "SELECT COUNT(*) FROM movies"));
            assertEquals(26420L, count(db, "SELECT COUNT(*) FROM movie_genres"));
            assertEquals(19L, count(db, "SELECT COUNT(*) FROM genres"));
            assertEquals(2L, count(db, "SELECT COUNT(*) FROM sqlite_master WHERE type='index' "
                    + "AND name IN ('idx_movies_poster_popularity','idx_movie_genres_reverse')"));
            assertIndex(db, "idx_movies_poster_popularity", new String[]{"has_poster", "popularity", "id"},
                    new int[]{0, 1, 0});
            assertIndex(db, "idx_movie_genres_reverse", new String[]{"genre_id", "movie_id"},
                    new int[]{0, 0});
            assertEquals(oldVersion == 2 ? 2L : 0L, count(db, "SELECT COUNT(*) FROM accounts"));
            assertEquals(oldVersion == 2 ? 2L : 0L, count(db, "SELECT COUNT(*) FROM watchlist"));
            if (oldVersion == 2) {
                assertEquals(1L, count(db, "SELECT COUNT(*) FROM accounts WHERE id=1 AND username='legacy-a' "
                        + "AND password_hash='hash-a' AND password_salt='salt-a'"));
                assertEquals(1L, count(db, "SELECT COUNT(*) FROM accounts WHERE id=2 AND username='legacy-b' "
                        + "AND password_hash='hash-b' AND password_salt='salt-b'"));
                assertEquals(1L, count(db, "SELECT COUNT(*) FROM watchlist WHERE account_id=1 AND watched=1 "
                        + "AND date_added='2026-01-01 12:00:00' AND movie_id=(SELECT MIN(id) FROM movies)"));
                assertEquals(1L, count(db, "SELECT COUNT(*) FROM watchlist WHERE account_id=2 AND watched=0 "
                        + "AND date_added='2026-01-02 12:00:00' AND movie_id=(SELECT MIN(id) FROM movies)"));
            }
            assertEquals(1L, count(db, "PRAGMA foreign_keys"));
            assertEquals("ok", DatabaseUtils.stringForQuery(db, "PRAGMA integrity_check", null));
            try (Cursor c = db.rawQuery("PRAGMA foreign_key_check", null)) {
                assertFalse(c.moveToFirst());
            }
            // Reopening must retain the migrated schema and user rows.
            helper.close();
            db = helper.getWritableDatabase();
            assertEquals(3, db.getVersion());
            assertEquals(oldVersion == 2 ? 2L : 0L, count(db, "SELECT COUNT(*) FROM watchlist"));
        } finally {
            if (helper != null) helper.close();
            context.deleteDatabase(name);
        }
    }

    private static long count(SQLiteDatabase db, String sql) {
        return DatabaseUtils.longForQuery(db, sql, null);
    }

    private static void assertIndex(SQLiteDatabase db, String name, String[] columns, int[] descending) {
        try (Cursor c = db.rawQuery("PRAGMA index_xinfo(" + name + ")", null)) {
            int i = 0;
            while (c.moveToNext()) {
                if (c.getInt(c.getColumnIndexOrThrow("key")) == 0) continue;
                assertTrue(i < columns.length);
                assertEquals(columns[i], c.getString(c.getColumnIndexOrThrow("name")));
                assertEquals(descending[i], c.getInt(c.getColumnIndexOrThrow("desc")));
                i++;
            }
            assertEquals(columns.length, i);
        }
    }
}
