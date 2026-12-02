package org.bunnys.bunnynexus.details;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One game's details page (docs/WEBSITE_DESIGN.md section 6.6), already cleaned: every string is plain text within its
 * limit, every media URL is https on the {@link MediaHosts} allowlist. Built by {@link SteamDetails} for Steam games and
 * by {@link GameDetailsSystem} from a store feed's own data for the others.
 *
 * @param source   {@code steam}, {@code epic}, {@code gog}, ... where the details came from
 * @param genres   at most {@link #MAX_GENRES}
 * @param tags     Steam's top user tags, at most {@link #MAX_TAGS}
 * @param art      the store's own art: the card-size picture first, then the widest ones
 * @param about    plain-text paragraphs, at most {@link #MAX_ABOUT} characters in total
 */
public record GameDetails(String id, String title, String source, Instant updatedAt, String shortDescription, List<String> about,
                          List<String> genres, List<String> tags, List<String> developers, List<String> publishers,
                          String releaseDate, String releaseText, List<String> platforms, List<Screenshot> screenshots,
                          Trailer trailer, Reviews reviews, Mature mature, Languages languages, String controller, Links links,
                          List<String> art) {

    /** Without art. */
    public GameDetails(String id, String title, String source, Instant updatedAt, String shortDescription, List<String> about,
                       List<String> genres, List<String> tags, List<String> developers, List<String> publishers,
                       String releaseDate, String releaseText, List<String> platforms, List<Screenshot> screenshots,
                       Trailer trailer, Reviews reviews, Mature mature, Languages languages, String controller, Links links) {
        this(id, title, source, updatedAt, shortDescription, about, genres, tags, developers, publishers, releaseDate, releaseText, platforms,
                screenshots, trailer, reviews, mature, languages, controller, links, List.of());
    }

    /** Section 6.6. */
    public static final Pattern ID = Pattern.compile("^(steam|epic|gog|fanatical|playstation|xbox|nintendo|other):[A-Za-z0-9._:-]{1,80}$");
    public static final int MAX_SHORT = 300, MAX_ABOUT = 4_000, MAX_GENRES = 6, MAX_TAGS = 10, MAX_SCREENSHOTS = 8, MAX_LANGUAGES_SHOWN = 10;
    /** Not in section 6.6 before phase 2; added with it: a title, and the developer and publisher lists. */
    public static final int MAX_TITLE = 200, MAX_COMPANIES = 5;
    /** Genres on the free-game and deal list items. */
    public static final int LIST_GENRES = 3;

    public GameDetails {
        Objects.requireNonNull(id); Objects.requireNonNull(title); Objects.requireNonNull(source); Objects.requireNonNull(updatedAt);
        about = List.copyOf(about); genres = List.copyOf(genres); tags = List.copyOf(tags); developers = List.copyOf(developers);
        publishers = List.copyOf(publishers);
        art = art == null ? List.of() : List.copyOf(art); platforms = List.copyOf(platforms); screenshots = List.copyOf(screenshots);
        Objects.requireNonNull(mature); Objects.requireNonNull(languages); Objects.requireNonNull(links);
        if (!ID.matcher(id).matches()) throw new IllegalArgumentException("Bad details id");
    }

    public record Screenshot(String thumb, String full) {}
    /** A short preview clip (mp4 and webm) and, for Steam, the full trailer as HLS. Any part may be null. */
    public record Trailer(String poster, String mp4, String webm, String hls) {}
    public record Reviews(int percent, long count, String summary) {}
    public record Mature(boolean violence, boolean sexual, boolean horror) {}
    public record Languages(List<String> shown, int more) {
        public Languages { shown = List.copyOf(shown); }
    }
    public record Links(String store) {}

    /** The first {@link #LIST_GENRES} genres, for list items. */
    public List<String> listGenres() { return genres.size() <= LIST_GENRES ? genres : genres.subList(0, LIST_GENRES); }
}
