-- Builds database/medialist.db from the CSV files in this folder.
-- Run from the repository root with the sqlite3 shell (3.32 or newer):
--
--   sqlite3 database/medialist.db < database/build.sql
--
-- It drops and recreates the three movie tables, so it is safe to run again.

PRAGMA foreign_keys = OFF;
DROP TABLE IF EXISTS movie_genres;
DROP TABLE IF EXISTS genres;
DROP TABLE IF EXISTS movies;

-- id is the TMDB id. As an INTEGER PRIMARY KEY it is also the table's rowid.
CREATE TABLE movies (
    id                INTEGER PRIMARY KEY,
    title             TEXT    NOT NULL,
    overview          TEXT    NOT NULL DEFAULT '',
    release_year      INTEGER,                      -- NULL when unknown
    original_language TEXT    NOT NULL DEFAULT '',
    popularity        REAL    NOT NULL DEFAULT 0,
    has_poster        INTEGER NOT NULL DEFAULT 0    -- 1 when posters/<id>.jpg exists
);

CREATE TABLE genres (
    id   INTEGER PRIMARY KEY,
    name TEXT NOT NULL
);

CREATE TABLE movie_genres (
    movie_id INTEGER NOT NULL REFERENCES movies(id) ON DELETE CASCADE,
    genre_id INTEGER NOT NULL REFERENCES genres(id),
    PRIMARY KEY (movie_id, genre_id)
) WITHOUT ROWID;

.import --csv --skip 1 database/genres.csv genres
.import --csv --skip 1 database/movies.csv movies
.import --csv --skip 1 database/movie_genres.csv movie_genres

-- The CSV has an empty field where TMDB has no release date.
UPDATE movies SET release_year = NULL WHERE release_year = '';

VACUUM;
