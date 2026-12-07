
package com.cs4411.medialist.database;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;

public final class DatabaseHelper extends SQLiteOpenHelper {

    private static final String DATABASE_NAME = "medialist.db";
    private static final int DATABASE_VERSION = 3;
    private static DatabaseHelper instance;

    private DatabaseHelper(Context context) {
        this(context, DATABASE_NAME);
    }

    // Package-private so migration tests can open an isolated named database.
    DatabaseHelper(Context context, String databaseName) {
        super(context, databaseName, null, DATABASE_VERSION);
        copyDatabaseIfNeeded(context, databaseName);
    }

    public static synchronized DatabaseHelper getInstance(Context context) {
        if (instance == null) {
            instance = new DatabaseHelper(
                    context.getApplicationContext());
        }

        return instance;
    }

    private void copyDatabaseIfNeeded(Context context, String databaseName) {
        File databaseFile = context.getDatabasePath(databaseName);

        if (databaseFile.exists()) {
            return;
        }

        File directory = databaseFile.getParentFile();

        if (!directory.exists() && !directory.mkdirs()) {
            throw new IllegalStateException(
                    "Could not create database directory");
        }

        File temporaryFile = new File(directory, databaseName + ".tmp");

        try {
            try (InputStream input = context.getAssets().open(DATABASE_NAME);
                 FileOutputStream output = new FileOutputStream(temporaryFile)) {

                byte[] buffer = new byte[8192];
                int length;

                while ((length = input.read(buffer)) != -1) {
                    output.write(buffer, 0, length);
                }

                output.getFD().sync();
            }

            if (!temporaryFile.renameTo(databaseFile)) {
                throw new IOException("Could not install database");
            }

        } catch (IOException e) {
            temporaryFile.delete();

            throw new IllegalStateException(
                    "Could not copy database", e);
        }
    }

    private void createUserTables(SQLiteDatabase db) {

        db.execSQL(
                "CREATE TABLE IF NOT EXISTS accounts (" +
                        "id INTEGER PRIMARY KEY, " +
                        "username TEXT NOT NULL UNIQUE, " +
                        "password_hash TEXT NOT NULL, " +
                        "password_salt TEXT NOT NULL" +
                        ")"
        );

        db.execSQL(
                "CREATE TABLE IF NOT EXISTS watchlist (" +
                        "account_id INTEGER NOT NULL, " +
                        "movie_id INTEGER NOT NULL, " +
                        "watched INTEGER NOT NULL DEFAULT 0 " +
                        "CHECK (watched IN (0, 1)), " +
                        "date_added TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
                        "PRIMARY KEY (account_id, movie_id), " +
                        "FOREIGN KEY (account_id) REFERENCES accounts(id) " +
                        "ON DELETE CASCADE, " +
                        "FOREIGN KEY (movie_id) REFERENCES movies(id) " +
                        "ON DELETE CASCADE" +
                        ") WITHOUT ROWID"
        );

        db.execSQL(
                "CREATE INDEX IF NOT EXISTS idx_watchlist_movie " +
                        "ON watchlist(movie_id)"
        );
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        db.setForeignKeyConstraintsEnabled(true);
    }

    private void createCatalogIndexes(SQLiteDatabase db) {
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_movies_poster_popularity "
                + "ON movies(has_poster, popularity DESC, id)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_movie_genres_reverse "
                + "ON movie_genres(genre_id, movie_id)");
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        createUserTables(db);
        createCatalogIndexes(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db,
                          int oldVersion, int newVersion) {

        if (oldVersion < 1 || oldVersion >= newVersion
                || newVersion != DATABASE_VERSION) {
            throw new IllegalStateException(
                    "Unsupported database upgrade: " +
                            oldVersion + " to " + newVersion);
        }
        if (oldVersion < 2) {
            createUserTables(db);
        }
        if (oldVersion < 3) {
            createCatalogIndexes(db);
        }
    }
}
