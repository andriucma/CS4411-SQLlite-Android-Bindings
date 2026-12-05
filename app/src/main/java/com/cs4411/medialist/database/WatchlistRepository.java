
package com.cs4411.medialist.database;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

public final class WatchlistRepository {

    private final DatabaseHelper dbHelper;

    public WatchlistRepository(Context context) {
        dbHelper = DatabaseHelper.getInstance(context);
    }

    public boolean addMovie(long accountId, long movieId) {

        SQLiteDatabase db = dbHelper.getWritableDatabase();

        db.beginTransaction();

        try {
            if (containsMovie(accountId, movieId)) {
                db.setTransactionSuccessful();
                return false;
            }

            db.execSQL(
                    "INSERT INTO watchlist (account_id, movie_id) " +
                            "VALUES (?, ?)",
                    new Object[]{accountId, movieId}
            );

            db.setTransactionSuccessful();
            return true;

        } finally {
            db.endTransaction();
        }
    }

    public boolean removeMovie(long accountId, long movieId) {

        SQLiteDatabase db = dbHelper.getWritableDatabase();

        int deleted = db.delete(
                "watchlist",
                "account_id = ? AND movie_id = ?",
                new String[]{
                        String.valueOf(accountId),
                        String.valueOf(movieId)
                }
        );

        return deleted > 0;
    }

    public boolean setWatched(long accountId,
                              long movieId,
                              boolean watched) {

        SQLiteDatabase db = dbHelper.getWritableDatabase();

        ContentValues values = new ContentValues();

        values.put("watched", watched ? 1 : 0);

        int updated = db.update(
                "watchlist",
                values,
                "account_id = ? AND movie_id = ?",
                new String[]{
                        String.valueOf(accountId),
                        String.valueOf(movieId)
                }
        );

        return updated > 0;
    }

    public boolean containsMovie(long accountId, long movieId) {

        SQLiteDatabase db = dbHelper.getReadableDatabase();

        try (Cursor cursor = db.rawQuery(
                "SELECT 1 FROM watchlist " +
                        "WHERE account_id = ? AND movie_id = ?",
                new String[]{
                        String.valueOf(accountId),
                        String.valueOf(movieId)
                })) {

            return cursor.moveToFirst();
        }
    }

    public Cursor getWatchlist(long accountId) {

        SQLiteDatabase db = dbHelper.getReadableDatabase();

        return db.rawQuery(
                "SELECT m.*, w.watched, w.date_added " +
                        "FROM watchlist w " +
                        "JOIN movies m ON w.movie_id = m.id " +
                        "WHERE w.account_id = ? " +
                        "ORDER BY w.date_added DESC, m.id",
                new String[]{String.valueOf(accountId)}
        );
    }

    public int getWatchlistCount(long accountId) {

        SQLiteDatabase db = dbHelper.getReadableDatabase();

        try (Cursor cursor = db.rawQuery(
                "SELECT COUNT(*) FROM watchlist " +
                        "WHERE account_id = ?",
                new String[]{String.valueOf(accountId)})) {

            if (cursor.moveToFirst()) {
                return cursor.getInt(0);
            }

            return 0;
        }
    }
}
