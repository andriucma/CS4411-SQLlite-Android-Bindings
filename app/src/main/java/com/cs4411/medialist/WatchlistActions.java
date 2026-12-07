package com.cs4411.medialist;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;

import com.cs4411.medialist.database.DatabaseHelper;
import com.cs4411.medialist.database.WatchlistRepository;

final class WatchlistActions {
    private WatchlistActions() {}

    static boolean saveAsWatched(Context context, long accountId, long movieId) {
        Context app = context.getApplicationContext();
        WatchlistRepository repository = new WatchlistRepository(app);
        SQLiteDatabase database = DatabaseHelper.getInstance(app).getWritableDatabase();
        database.beginTransaction();
        try {
            repository.addMovie(accountId, movieId);
            boolean saved = repository.setWatched(accountId, movieId, true);
            if (saved) {
                database.setTransactionSuccessful();
            }
            return saved;
        } finally {
            database.endTransaction();
        }
    }
}
