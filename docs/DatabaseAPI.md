\# Database API



\## Overview



The application uses a shared SQLite database containing five tables:



\- `movies`

\- `genres`

\- `movie\_genres`

\- `accounts`

\- `watchlist`



The original database is located at `database/medialist.db` and is automatically packaged into the APK by Gradle.



On first access, DatabaseHelper copies the bundled database into Android's internal storage and initializes the additional tables.



\## DatabaseHelper



Package: `com.cs4411.medialist.database`



All database operations should use the shared DatabaseHelper instance.



```java

SQLiteDatabase db = DatabaseHelper.getInstance(context)

&#x20;       .getReadableDatabase();

```



For write operations:



```java

SQLiteDatabase db = DatabaseHelper.getInstance(context)

&#x20;       .getWritableDatabase();

```



Foreign key enforcement is automatically enabled.



Do not close the shared database connection after individual queries. Close cursors after use.



\## AccountRepository



```java

AccountRepository accounts = new AccountRepository(context);

```



| Method | Return type | Description |

|---|---|---|

| register(String username, String password) | long | Creates an account and returns its ID. |

| login(String username, String password) | Long | Returns the account ID or null if authentication fails. |

| usernameExists(String username) | boolean | Checks whether a username already exists. |



Usernames are case-sensitive and unique. Passwords must contain at least eight characters.



Passwords are stored using salted PBKDF2-HMAC-SHA256 hashes.



Duplicate usernames raise SQLiteConstraintException. Invalid registration inputs raise IllegalArgumentException.



Registration and authentication should run on a background thread.



\## WatchlistRepository



```java

WatchlistRepository watchlist = new WatchlistRepository(context);

```



| Method | Return type |

|---|---|

| addMovie(long accountId, long movieId) | boolean |

| removeMovie(long accountId, long movieId) | boolean |

| setWatched(long accountId, long movieId, boolean watched) | boolean |

| containsMovie(long accountId, long movieId) | boolean |

| getWatchlist(long accountId) | Cursor |

| getWatchlistCount(long accountId) | int |



The getWatchlist method returns all movie columns together with watched and date\_added.



Callers must close the returned cursor.



Duplicate watchlist additions return false. Invalid foreign key references raise SQLiteConstraintException.



The UI must use the authenticated account ID when performing watchlist operations. Session management is the responsibility of the application layer.



Database operations should run off the UI thread.



\## Testing



Run the automated database tests with an Android emulator connected:



```powershell

.\\gradlew.bat :app:connectedDebugAndroidTest

```



The test suite covers authentication, uniqueness, watchlist CRUD operations, account isolation, referential integrity, CHECK constraints, cascading deletion, transaction rollback, persistence and database integrity.



All ten tests passed against both an existing database and a freshly initialized database.



\## Known limitations



\- Authentication is local to the device.

\- Existing installations do not automatically receive updated movie catalogs.

\- UI integration and session management must be implemented separately.

\- The current integrity test expects the original dataset of 9,825 movies and schema version 2. Update the expected values when intentionally changing the catalog or schema.



