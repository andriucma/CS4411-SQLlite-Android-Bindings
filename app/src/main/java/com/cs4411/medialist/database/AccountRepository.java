
package com.cs4411.medialist.database;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Base64;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

public final class AccountRepository {

    private final DatabaseHelper dbHelper;

    private static final int SALT_LENGTH = 16;
    private static final int HASH_LENGTH = 256;
    private static final int ITERATIONS = 600000;

    public AccountRepository(Context context) {
        dbHelper = DatabaseHelper.getInstance(context);
    }

    public long register(String username, String password) {

        if (username == null || username.trim().isEmpty()) {
            throw new IllegalArgumentException(
                    "Username cannot be empty");
        }

        if (password == null || password.length() < 8) {
            throw new IllegalArgumentException(
                    "Password must contain at least 8 characters");
        }

        username = username.trim();

        byte[] salt = new byte[SALT_LENGTH];
        new SecureRandom().nextBytes(salt);

        byte[] hash = hashPassword(password, salt);

        ContentValues values = new ContentValues();

        values.put("username", username);
        values.put("password_hash", encode(hash));
        values.put("password_salt", encode(salt));

        SQLiteDatabase db = dbHelper.getWritableDatabase();

        return db.insertOrThrow("accounts", null, values);
    }

    public Long login(String username, String password) {

        if (username == null || password == null) {
            return null;
        }

        SQLiteDatabase db = dbHelper.getReadableDatabase();

        try (Cursor cursor = db.rawQuery(
                "SELECT id, password_hash, password_salt " +
                        "FROM accounts WHERE username = ?",
                new String[]{username.trim()})) {

            if (!cursor.moveToFirst()) {
                return null;
            }

            long accountId = cursor.getLong(0);

            byte[] storedHash = decode(cursor.getString(1));
            byte[] salt = decode(cursor.getString(2));

            byte[] calculatedHash = hashPassword(password, salt);

            if (MessageDigest.isEqual(storedHash, calculatedHash)) {
                return accountId;
            }

            return null;
        }
    }

    public boolean usernameExists(String username) {

        if (username == null) {
            return false;
        }

        SQLiteDatabase db = dbHelper.getReadableDatabase();

        try (Cursor cursor = db.rawQuery(
                "SELECT 1 FROM accounts WHERE username = ?",
                new String[]{username.trim()})) {

            return cursor.moveToFirst();
        }
    }

    private byte[] hashPassword(String password, byte[] salt) {

        PBEKeySpec spec = new PBEKeySpec(
                password.toCharArray(),
                salt,
                ITERATIONS,
                HASH_LENGTH
        );

        try {
            SecretKeyFactory factory =
                    SecretKeyFactory.getInstance(
                            "PBKDF2WithHmacSHA256");

            return factory.generateSecret(spec).getEncoded();

        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(
                    "Password hashing failed", e);

        } finally {
            spec.clearPassword();
        }
    }

    private String encode(byte[] value) {
        return Base64.encodeToString(value, Base64.NO_WRAP);
    }

    private byte[] decode(String value) {
        return Base64.decode(value, Base64.NO_WRAP);
    }
}
