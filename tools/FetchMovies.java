import java.io.BufferedWriter;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Downloads the most popular movies from TMDB into the database folder:
 *
 *   database/movies.csv        id,title,overview,release_year,original_language,popularity,has_poster
 *   database/genres.csv        id,name
 *   database/movie_genres.csv  movie_id,genre_id
 *   database/posters/ID.jpg    185 px wide poster for each movie that has one
 *
 * database/build.sql then turns the CSV files into database/medialist.db.
 *
 * Run from the repository root (JDK 17 or newer, no dependencies):
 *
 *   java tools/FetchMovies.java          all movies (500 pages of 20)
 *   java tools/FetchMovies.java 100      a quick trial with 100 movies
 *
 * The TMDB key is read from the TMDB_API_KEY environment variable, or from a
 * file named tmdb_key.txt in the repository root (ignored by git). Either the
 * short "API Key" or the long "API Read Access Token" works.
 *
 * This product uses the TMDB API but is not endorsed or certified by TMDB.
 */
public class FetchMovies {

    private static final String API = "https://api.themoviedb.org/3";
    private static final String IMAGES = "https://image.tmdb.org/t/p/w185";
    private static final int MAX_PAGES = 500; // TMDB serves at most 500 pages of 20
    private static final int POSTER_THREADS = 8;
    private static final int ATTEMPTS = 5;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static String key;

    private static final class Movie {
        long id;
        String title;
        String overview;
        String releaseYear; // empty when TMDB has no release date
        String language;
        double popularity;
        String posterPath; // null when TMDB has no poster
        List<Long> genreIds = new ArrayList<>();
    }

    public static void main(String[] args) throws Exception {
        int target = MAX_PAGES * 20;
        if (args.length > 0) {
            target = Math.min(target, Integer.parseInt(args[0]));
        }

        Path root = findRepoRoot();
        key = loadKey(root);
        Path output = root.resolve("database");
        Path posters = output.resolve("posters");
        Files.createDirectories(posters);

        Map<Long, String> genres = fetchGenres();
        System.out.println("Genres: " + genres.size());

        Map<Long, Movie> movies = fetchMovies(target);
        System.out.println("Movies: " + movies.size());

        downloadPosters(movies, posters);
        int removed = removeStalePosters(movies, posters);

        int withPoster = 0;
        long posterBytes = 0;
        for (Movie m : movies.values()) {
            Path file = posters.resolve(m.id + ".jpg");
            if (Files.exists(file)) {
                withPoster++;
                posterBytes += Files.size(file);
            }
        }

        writeGenres(genres, output.resolve("genres.csv"));
        writeMovies(movies, posters, output.resolve("movies.csv"));
        int links = writeMovieGenres(movies, genres, output.resolve("movie_genres.csv"));

        System.out.println();
        System.out.println("Done. Wrote to " + output);
        System.out.println("  movies.csv        " + movies.size() + " rows");
        System.out.println("  genres.csv        " + genres.size() + " rows");
        System.out.println("  movie_genres.csv  " + links + " rows");
        System.out.printf(Locale.ROOT, "  posters/          %d files, %.1f MB (average %.1f KB)%n",
                withPoster, posterBytes / 1e6, withPoster == 0 ? 0 : posterBytes / 1e3 / withPoster);
        System.out.println("  movies with no poster: " + (movies.size() - withPoster));
        if (removed > 0) {
            System.out.println("  removed " + removed + " old posters for movies no longer in the list");
        }
    }

    // ---- TMDB requests ----

    private static Map<Long, String> fetchGenres() throws Exception {
        Map<String, Object> body = asObject(Json.parse(apiGet("/genre/movie/list?language=en")));
        Map<Long, String> genres = new LinkedHashMap<>();
        for (Object item : asList(body.get("genres"))) {
            Map<String, Object> g = asObject(item);
            genres.put(asLong(g.get("id")), (String) g.get("name"));
        }
        return genres;
    }

    private static Map<Long, Movie> fetchMovies(int target) throws Exception {
        // The list shifts while we page through it, so the same movie can
        // show up on two pages. Keying by id keeps the first occurrence.
        Map<Long, Movie> movies = new LinkedHashMap<>();
        for (int page = 1; page <= MAX_PAGES && movies.size() < target; page++) {
            String path = "/discover/movie?include_adult=false&include_video=false"
                    + "&language=en-US&sort_by=popularity.desc&page=" + page;
            Map<String, Object> body = asObject(Json.parse(apiGet(path)));
            List<Object> results = asList(body.get("results"));
            if (results.isEmpty()) {
                break;
            }
            for (Object item : results) {
                if (movies.size() >= target) {
                    break;
                }
                Movie m = toMovie(asObject(item));
                if (m != null) {
                    movies.putIfAbsent(m.id, m);
                }
            }
            if (page % 25 == 0) {
                System.out.println("  page " + page + "/" + MAX_PAGES + ", " + movies.size() + " movies");
            }
        }
        return movies;
    }

    private static Movie toMovie(Map<String, Object> o) {
        Object title = o.get("title");
        if (o.get("id") == null || !(title instanceof String) || ((String) title).isBlank()) {
            return null;
        }
        Movie m = new Movie();
        m.id = asLong(o.get("id"));
        m.title = (String) title;
        m.overview = o.get("overview") instanceof String ? (String) o.get("overview") : "";
        String date = o.get("release_date") instanceof String ? (String) o.get("release_date") : "";
        m.releaseYear = date.matches("\\d{4}-.*") ? date.substring(0, 4) : "";
        m.language = o.get("original_language") instanceof String ? (String) o.get("original_language") : "";
        m.popularity = o.get("popularity") instanceof Double ? (Double) o.get("popularity") : 0;
        m.posterPath = o.get("poster_path") instanceof String ? (String) o.get("poster_path") : null;
        if (o.get("genre_ids") instanceof List) {
            for (Object g : asList(o.get("genre_ids"))) {
                m.genreIds.add(asLong(g));
            }
        }
        return m;
    }

    private static String apiGet(String path) throws Exception {
        boolean bearer = key.startsWith("eyJ"); // the long Read Access Token is a JWT
        String url = API + path + (bearer ? "" : "&api_key=" + key);
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json");
        if (bearer) {
            request.header("Authorization", "Bearer " + key);
        }
        byte[] body = send(request.build(), path);
        if (body == null) {
            throw new IOException("TMDB returned 404 for " + path);
        }
        return new String(body, StandardCharsets.UTF_8);
    }

    /** Returns the response body, or null on 404. Retries rate limits and server errors. */
    private static byte[] send(HttpRequest request, String label) throws Exception {
        IOException last = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            long waitMillis = 1000L * attempt;
            try {
                HttpResponse<byte[]> response = HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray());
                int status = response.statusCode();
                if (status == 200) {
                    return response.body();
                }
                if (status == 404) {
                    return null;
                }
                if (status == 401) {
                    throw new IllegalStateException(
                            "TMDB rejected the API key (HTTP 401). Check TMDB_API_KEY or tmdb_key.txt.");
                }
                if (status != 429 && status < 500) {
                    throw new IOException("HTTP " + status + " for " + label);
                }
                last = new IOException("HTTP " + status + " for " + label);
                String retryAfter = response.headers().firstValue("Retry-After").orElse("");
                if (retryAfter.matches("\\d+")) {
                    waitMillis = Math.max(waitMillis, 1000L * Long.parseLong(retryAfter));
                }
            } catch (IOException e) {
                if (e.getMessage() != null && e.getMessage().startsWith("HTTP ")) {
                    throw e;
                }
                last = e;
            }
            Thread.sleep(waitMillis);
        }
        throw new IOException("Gave up after " + ATTEMPTS + " attempts: " + label, last);
    }

    // ---- posters ----

    private static void downloadPosters(Map<Long, Movie> movies, Path posters) throws Exception {
        List<Movie> todo = new ArrayList<>();
        for (Movie m : movies.values()) {
            Path file = posters.resolve(m.id + ".jpg");
            boolean have = Files.exists(file) && Files.size(file) > 0;
            if (m.posterPath != null && !have) {
                todo.add(m);
            }
        }
        System.out.println("Posters to download: " + todo.size()
                + " (already on disk or not available: " + (movies.size() - todo.size()) + ")");
        if (todo.isEmpty()) {
            return;
        }

        AtomicInteger done = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        AtomicLong bytes = new AtomicLong();
        ExecutorService pool = Executors.newFixedThreadPool(POSTER_THREADS);
        for (Movie m : todo) {
            pool.submit(() -> {
                try {
                    HttpRequest request = HttpRequest.newBuilder(URI.create(IMAGES + m.posterPath))
                            .timeout(Duration.ofSeconds(30))
                            .build();
                    byte[] image = send(request, "poster " + m.id);
                    if (image != null && image.length > 0) {
                        Path temp = posters.resolve(m.id + ".part");
                        Files.write(temp, image);
                        Files.move(temp, posters.resolve(m.id + ".jpg"), StandardCopyOption.REPLACE_EXISTING);
                        bytes.addAndGet(image.length);
                    }
                } catch (Exception e) {
                    failed.incrementAndGet();
                    System.out.println("  poster " + m.id + " failed: " + e.getMessage());
                }
                int n = done.incrementAndGet();
                if (n == 100 || n % 1000 == 0 || n == todo.size()) {
                    double average = bytes.get() / (double) n;
                    System.out.printf(Locale.ROOT,
                            "  posters %d/%d, average %.1f KB, projected total for this run %.0f MB%n",
                            n, todo.size(), average / 1e3, average * todo.size() / 1e6);
                }
            });
        }
        pool.shutdown();
        pool.awaitTermination(2, TimeUnit.HOURS);
        if (failed.get() > 0) {
            System.out.println(failed.get() + " posters failed. Run the program again to retry only those.");
        }
    }

    private static int removeStalePosters(Map<Long, Movie> movies, Path posters) throws IOException {
        int removed = 0;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(posters)) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                boolean stale;
                if (name.endsWith(".part")) {
                    stale = true;
                } else if (name.matches("\\d+\\.jpg")) {
                    long id = Long.parseLong(name.substring(0, name.length() - 4));
                    stale = !movies.containsKey(id);
                } else {
                    stale = false; // not ours, leave it alone
                }
                if (stale) {
                    Files.delete(file);
                    removed++;
                }
            }
        }
        return removed;
    }

    // ---- CSV output ----

    private static void writeGenres(Map<Long, String> genres, Path file) throws IOException {
        try (BufferedWriter out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            out.write("id,name\n");
            for (Map.Entry<Long, String> g : genres.entrySet()) {
                out.write(g.getKey() + "," + csv(g.getValue()) + "\n");
            }
        }
    }

    private static void writeMovies(Map<Long, Movie> movies, Path posters, Path file) throws IOException {
        try (BufferedWriter out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            out.write("id,title,overview,release_year,original_language,popularity,has_poster\n");
            for (Movie m : movies.values()) {
                boolean hasPoster = Files.exists(posters.resolve(m.id + ".jpg"));
                out.write(m.id + "," + csv(m.title) + "," + csv(m.overview) + "," + m.releaseYear + ","
                        + csv(m.language) + "," + String.format(Locale.ROOT, "%.3f", m.popularity) + ","
                        + (hasPoster ? 1 : 0) + "\n");
            }
        }
    }

    private static int writeMovieGenres(Map<Long, Movie> movies, Map<Long, String> genres, Path file)
            throws IOException {
        int links = 0;
        try (BufferedWriter out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            out.write("movie_id,genre_id\n");
            for (Movie m : movies.values()) {
                List<Long> seen = new ArrayList<>();
                for (Long genreId : m.genreIds) {
                    if (genres.containsKey(genreId) && !seen.contains(genreId)) {
                        seen.add(genreId);
                        out.write(m.id + "," + genreId + "\n");
                        links++;
                    }
                }
            }
        }
        return links;
    }

    /**
     * Quotes a text field. Line breaks and tabs become spaces so that every
     * record is exactly one line.
     */
    static String csv(String text) {
        String flat = text.replaceAll("[\\r\\n\\t]+", " ").trim();
        return "\"" + flat.replace("\"", "\"\"") + "\"";
    }

    // ---- setup ----

    private static Path findRepoRoot() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            if (Files.exists(dir.resolve("settings.gradle"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("Run this from inside the repository (settings.gradle not found).");
    }

    private static String loadKey(Path root) throws IOException {
        String value = System.getenv("TMDB_API_KEY");
        Path file = root.resolve("tmdb_key.txt");
        if ((value == null || value.isBlank()) && Files.exists(file)) {
            value = Files.readString(file, StandardCharsets.UTF_8);
        }
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("No TMDB key found. Put it in a file named tmdb_key.txt in the "
                    + "repository root, or set the TMDB_API_KEY environment variable.");
        }
        return value.replace("﻿", "").trim();
    }

    // ---- JSON ----

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asObject(Object value) {
        if (!(value instanceof Map)) {
            throw new IllegalStateException("Expected a JSON object but got: " + value);
        }
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object value) {
        if (!(value instanceof List)) {
            throw new IllegalStateException("Expected a JSON array but got: " + value);
        }
        return (List<Object>) value;
    }

    private static long asLong(Object value) {
        return ((Double) value).longValue();
    }

    /** A small JSON reader: objects are Maps, arrays are Lists, numbers are Doubles. */
    static final class Json {
        private final String s;
        private int i;

        private Json(String s) {
            this.s = s;
        }

        static Object parse(String text) {
            Json json = new Json(text);
            Object value = json.value();
            json.skipSpace();
            if (json.i != json.s.length()) {
                throw json.error("unexpected text after the value");
            }
            return value;
        }

        private Object value() {
            skipSpace();
            if (i >= s.length()) {
                throw error("unexpected end");
            }
            char c = s.charAt(i);
            if (c == '{') {
                return object();
            }
            if (c == '[') {
                return array();
            }
            if (c == '"') {
                return string();
            }
            if (s.startsWith("true", i)) {
                i += 4;
                return Boolean.TRUE;
            }
            if (s.startsWith("false", i)) {
                i += 5;
                return Boolean.FALSE;
            }
            if (s.startsWith("null", i)) {
                i += 4;
                return null;
            }
            return number();
        }

        private Map<String, Object> object() {
            Map<String, Object> map = new LinkedHashMap<>();
            i++; // {
            skipSpace();
            if (peek() == '}') {
                i++;
                return map;
            }
            while (true) {
                skipSpace();
                if (peek() != '"') {
                    throw error("expected a key");
                }
                String name = string();
                skipSpace();
                if (peek() != ':') {
                    throw error("expected ':'");
                }
                i++;
                map.put(name, value());
                skipSpace();
                char c = peek();
                i++;
                if (c == '}') {
                    return map;
                }
                if (c != ',') {
                    throw error("expected ',' or '}'");
                }
            }
        }

        private List<Object> array() {
            List<Object> list = new ArrayList<>();
            i++; // [
            skipSpace();
            if (peek() == ']') {
                i++;
                return list;
            }
            while (true) {
                list.add(value());
                skipSpace();
                char c = peek();
                i++;
                if (c == ']') {
                    return list;
                }
                if (c != ',') {
                    throw error("expected ',' or ']'");
                }
            }
        }

        private String string() {
            StringBuilder out = new StringBuilder();
            i++; // opening quote
            while (true) {
                if (i >= s.length()) {
                    throw error("unterminated string");
                }
                char c = s.charAt(i++);
                if (c == '"') {
                    return out.toString();
                }
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                if (i >= s.length()) {
                    throw error("unterminated escape");
                }
                char e = s.charAt(i++);
                switch (e) {
                    case 'n': out.append('\n'); break;
                    case 't': out.append('\t'); break;
                    case 'r': out.append('\r'); break;
                    case 'b': out.append('\b'); break;
                    case 'f': out.append('\f'); break;
                    case 'u':
                        if (i + 4 > s.length()) {
                            throw error("bad \\u escape");
                        }
                        out.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                        break;
                    default: out.append(e); // \" \\ \/
                }
            }
        }

        private Double number() {
            int start = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) {
                i++;
            }
            if (start == i) {
                throw error("unexpected character '" + s.charAt(i) + "'");
            }
            return Double.parseDouble(s.substring(start, i));
        }

        private char peek() {
            if (i >= s.length()) {
                throw error("unexpected end");
            }
            return s.charAt(i);
        }

        private void skipSpace() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
                i++;
            }
        }

        private IllegalStateException error(String message) {
            return new IllegalStateException("Bad JSON at position " + i + ": " + message);
        }
    }
}
