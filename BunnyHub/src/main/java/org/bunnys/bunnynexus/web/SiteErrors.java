package org.bunnys.bunnynexus.web;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.bunnys.bunnynexus.web.Html.*;

/**
 * Error bodies (section 8.7): a short message and the request id, never a stack trace. API errors are JSON
 * ({@code {"error":"not_found"}}); the 429 page is rendered once at startup.
 */
final class SiteErrors implements Pipeline.Errors {
    private final Layout layout;
    private final byte[] limitedPage;

    SiteErrors(Layout layout) {
        this.layout = layout;
        this.limitedPage = layout.page(new Layout.Meta("Slow down", "Too many requests.", "/", Optional.empty(), ""),
                el("h1").text("Too many requests"),
                el("p").text("You're going a little fast. Wait a few seconds and try again.")).getBytes(StandardCharsets.UTF_8);
    }

    @Override public WebResponse page(int status, String message, String requestId) {
        String title = switch (status) {
            case 404 -> "Page not found";
            case 405 -> "Not allowed";
            case 500 -> "Something went wrong";
            case 503 -> "Busy right now";
            default -> "Request refused";
        };
        return WebResponse.html(status, layout.page(new Layout.Meta(title, message, "/", Optional.empty(), ""),
                el("h1").text(title),
                el("p").text(message),
                el("p").add(Layout.link("/", "Go to the home page")),
                el("p").cls("muted small").text("Request " + requestId)));
    }

    @Override public WebResponse api(int status, String error, String requestId) {
        return WebResponse.json(status, Json.bytes(new Json.Error(error)));
    }

    @Override public WebResponse limited(boolean api, long retryAfter) {
        return api ? WebResponse.json(429, Json.bytes(new Json.Limited("rate_limited", retryAfter)))
                : WebResponse.of(429, WebResponse.HTML, limitedPage);
    }
}
