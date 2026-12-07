import java.io.BufferedWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Downloads the most popular movies from TMDB into the database folder:
 * movies.csv, genres.csv, movie_genres.csv and posters/ID.jpg.
 * database/build.sql then turns the CSV files into database/medialist.db.
 *
 * Run from the repository root (JDK 17 or newer), with the TMDB API key
 * in a file named tmdb_key.txt:
 *
 *   java tools/FetchMovies.java
 *
 * Posters already on disk are skipped, so it can be run again after a failure.
 *
 * This product uses the TMDB API but is not endorsed or certified by TMDB.
 */
public class FetchMovies {

    static final String API = "https://api.themoviedb.org/3";
    static final String IMAGES = "https://image.tmdb.org/t/p/w185";
    static final int PAGES = 500; // TMDB serves at most 500 pages of 20
    static final HttpClient HTTP = HttpClient.newHttpClient();

    public static void main(String[] args) throws Exception {
        String key = "&api_key=" + Files.readString(Path.of("tmdb_key.txt")).trim();
        Path database = Path.of("database");
        Path posters = database.resolve("posters");
        Files.createDirectories(posters);

        Map<Long, String> genres = new LinkedHashMap<>();
        for (Object item : list(get("/genre/movie/list?language=en" + key).get("genres"))) {
            Map<String, Object> genre = object(item);
            genres.put(id(genre), text(genre, "name"));
        }

        // The list shifts while we page through it, so the same movie can
        // show up on two pages. Keying by id keeps the first occurrence.
        Map<Long, Map<String, Object>> movies = new LinkedHashMap<>();
        for (int page = 1; page <= PAGES; page++) {
            String path = "/discover/movie?include_adult=false&include_video=false"
                    + "&language=en-US&sort_by=popularity.desc&page=" + page + key;
            for (Object item : list(get(path).get("results"))) {
                Map<String, Object> movie = object(item);
                if (!text(movie, "title").isBlank()) {
                    movies.putIfAbsent(id(movie), movie);
                }
            }
            System.out.println("page " + page + ", " + movies.size() + " movies");
        }

        for (Map.Entry<Long, Map<String, Object>> entry : movies.entrySet()) {
            Path file = posters.resolve(entry.getKey() + ".jpg");
            String posterPath = text(entry.getValue(), "poster_path");
            if (!posterPath.isEmpty() && !Files.exists(file)) {
                HttpResponse<byte[]> response = HTTP.send(
                        HttpRequest.newBuilder(URI.create(IMAGES + posterPath)).build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                if (response.statusCode() == 200) {
                    Files.write(file, response.body());
                }
            }
        }

        try (BufferedWriter out = Files.newBufferedWriter(database.resolve("genres.csv"))) {
            out.write("id,name\n");
            for (Map.Entry<Long, String> genre : genres.entrySet()) {
                out.write(genre.getKey() + "," + csv(genre.getValue()) + "\n");
            }
        }

        try (BufferedWriter out = Files.newBufferedWriter(database.resolve("movies.csv"));
             BufferedWriter links = Files.newBufferedWriter(database.resolve("movie_genres.csv"))) {
            out.write("id,title,overview,release_year,original_language,popularity,has_poster\n");
            links.write("movie_id,genre_id\n");
            for (Map.Entry<Long, Map<String, Object>> entry : movies.entrySet()) {
                long id = entry.getKey();
                Map<String, Object> movie = entry.getValue();
                String date = text(movie, "release_date"); // empty when TMDB has no release date
                String year = date.length() >= 4 ? date.substring(0, 4) : "";
                boolean hasPoster = Files.exists(posters.resolve(id + ".jpg"));
                out.write(id + "," + csv(text(movie, "title")) + "," + csv(text(movie, "overview")) + ","
                        + year + "," + csv(text(movie, "original_language")) + ","
                        + String.format(Locale.ROOT, "%.3f", (Double) movie.get("popularity")) + ","
                        + (hasPoster ? 1 : 0) + "\n");
                for (Object genreId : list(movie.get("genre_ids"))) {
                    long genre = ((Double) genreId).longValue();
                    if (genres.containsKey(genre)) {
                        links.write(id + "," + genre + "\n");
                    }
                }
            }
        }
        System.out.println("Done: " + movies.size() + " movies, " + genres.size() + " genres");
    }

    static Map<String, Object> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(API + path)).build();
        return object(new Json(HTTP.send(request, HttpResponse.BodyHandlers.ofString()).body()).value());
    }

    /** Quotes a text field. Line breaks and tabs become spaces so every record is one line. */
    static String csv(String text) {
        String flat = text.replaceAll("[\\r\\n\\t]+", " ").trim();
        return "\"" + flat.replace("\"", "\"\"") + "\"";
    }

    static long id(Map<String, Object> object) {
        return ((Double) object.get("id")).longValue();
    }

    /** The text of a field, or an empty string when TMDB sends null. */
    static String text(Map<String, Object> object, String name) {
        return object.get(name) instanceof String value ? value : "";
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> object(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    static List<Object> list(Object value) {
        return (List<Object>) value;
    }

    /** A small JSON reader: objects are Maps, arrays are Lists, numbers are Doubles. */
    static final class Json {
        private final String s;
        private int i;

        Json(String s) {
            this.s = s;
        }

        Object value() {
            skipSpace();
            char c = s.charAt(i);
            if (c == '{') {
                Map<String, Object> map = new LinkedHashMap<>();
                i++;
                skipSpace();
                while (s.charAt(i) != '}') {
                    String name = string();
                    skipSpace();
                    i++; // :
                    map.put(name, value());
                    skipComma();
                }
                i++;
                return map;
            }
            if (c == '[') {
                List<Object> list = new ArrayList<>();
                i++;
                skipSpace();
                while (s.charAt(i) != ']') {
                    list.add(value());
                    skipComma();
                }
                i++;
                return list;
            }
            if (c == '"') {
                return string();
            }
            if (s.startsWith("true", i)) {
                i += 4;
                return true;
            }
            if (s.startsWith("false", i)) {
                i += 5;
                return false;
            }
            if (s.startsWith("null", i)) {
                i += 4;
                return null;
            }
            int start = i;
            while ("+-0123456789.eE".indexOf(s.charAt(i)) >= 0) {
                i++;
            }
            return Double.parseDouble(s.substring(start, i));
        }

        private String string() {
            StringBuilder out = new StringBuilder();
            i++; // opening quote
            while (s.charAt(i) != '"') {
                char c = s.charAt(i++);
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                char e = s.charAt(i++);
                switch (e) {
                    case 'n': out.append('\n'); break;
                    case 't': out.append('\t'); break;
                    case 'r': out.append('\r'); break;
                    case 'b': out.append('\b'); break;
                    case 'f': out.append('\f'); break;
                    case 'u':
                        out.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                        break;
                    default: out.append(e); // \" \\ \/
                }
            }
            i++; // closing quote
            return out.toString();
        }

        private void skipSpace() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
                i++;
            }
        }

        private void skipComma() {
            skipSpace();
            if (s.charAt(i) == ',') {
                i++;
                skipSpace();
            }
        }
    }
}
