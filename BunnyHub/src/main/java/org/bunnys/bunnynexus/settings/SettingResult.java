package org.bunnys.bunnynexus.settings;

/**
 * The outcome of a settings change, the same for every way of making it: a slash command, the Discord dashboard, and
 * later the Bot API (docs/WEBSITE_DESIGN.md section 7.4). Texts are written for people: the dashboard shows them as
 * they are, the website shows {@code reason} next to the field.
 */
public sealed interface SettingResult {
    /** @param changed false when nothing needed changing (for example a section that was already off) */
    record Saved(String summary, boolean changed) implements SettingResult {}
    record Refused(String reason) implements SettingResult {}

    /** The text alone. */
    default String text() {
        return switch (this) {
            case Saved s -> s.summary();
            case Refused r -> r.reason();
        };
    }

    /** As the dashboard has always shown it: ✅ saved, ℹ️ nothing to change, ⚠️ refused. */
    default String notice() {
        return switch (this) {
            case Saved s -> (s.changed() ? "✅ " : "ℹ️ ") + s.summary();
            case Refused r -> "⚠️ " + r.reason();
        };
    }

    /** Reads a notice written with those markers back into a result (composite actions that build their own text). */
    static SettingResult fromNotice(String notice) {
        if (notice.startsWith("⚠️ ")) return new Refused(notice.substring(3));
        if (notice.startsWith("ℹ️ ")) return new Saved(notice.substring(3), false);
        return new Saved(notice.startsWith("✅ ") ? notice.substring(2) : notice, true);
    }
}
