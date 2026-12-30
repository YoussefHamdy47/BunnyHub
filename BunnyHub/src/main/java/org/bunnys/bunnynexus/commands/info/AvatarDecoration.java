package org.bunnys.bunnynexus.commands.info;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.util.concurrent.Executors;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.requests.Route;
import net.dv8tion.jda.api.utils.data.DataObject;
import net.dv8tion.jda.internal.requests.RestActionImpl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.bunnys.utils.BunnyLog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Only Discord CDN files reach the renderer. The child receives no bot credentials. */
final class AvatarDecoration {
    private AvatarDecoration() {}
    private static final Semaphore SLOT = new Semaphore(1);
    private static final int LIMIT = 8 * 1024 * 1024;
    private static final Cache<String, Preview> CACHE = Caffeine.newBuilder()
            .maximumWeight(16 * 1024 * 1024)
            .weigher((String key, Preview value) -> value.bytes().length)
            .expireAfterWrite(Duration.ofMinutes(10)).build();
    private static final OkHttpClient CDN = new OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false).callTimeout(Duration.ofSeconds(4)).build();

    record Preview(String decorationUrl, byte[] bytes, String name) {}

    // JDA 6.6 doesn't expose avatar_decoration_data on User or Member. Use its rate-limited routes.
    private static DataObject fetch(User user, Route.CompiledRoute route) throws Exception {
        return new RestActionImpl<DataObject>(user.getJDA(), route, (response, request) -> response.getObject())
                .timeout(5, TimeUnit.SECONDS).submit().get(6, TimeUnit.SECONDS);
    }

    static String asset(DataObject data) {
        return data.optObject("avatar_decoration_data").map(d -> d.getString("asset", ""))
                .filter(s -> s.matches("[a-zA-Z0-9_-]{1,128}")).orElse(null);
    }

    static String decorationUrl(String asset) {
        // The transformed CDN path defaults to a 128px still. Keep the native PNG/APNG.
        return "https://cdn.discordapp.com/avatar-decoration-presets/" + asset + ".png";
    }

    static Preview resolve(User user, Member member, boolean serverFirst, int size) {
        String stage = "profile";
        long start = System.nanoTime();
        try {
            boolean server = serverFirst && member != null && member.getAvatarId() != null;
            String asset = null;
            if (serverFirst && member != null) {
                var data = fetch(user, Route.Guilds.GET_MEMBER.compile(member.getGuild().getId(), user.getId()));
                asset = asset(data);
                if (asset == null) asset = data.optObject("user").map(AvatarDecoration::asset).orElse(null);
            }
            if (asset == null) asset = asset(fetch(user, Route.Users.GET_USER.compile(user.getId())));
            if (asset == null) return null;
            String decoration = decorationUrl(asset);
            String original = server ? AvatarCommand.serverDownload(member.getGuild().getId(), user.getId(), member.getAvatarId())
                    : AvatarCommand.globalDownload(user);
            int pixels = Math.min(2048, size);
            String key = original + "|" + asset + "|" + pixels;
            Preview cached = CACHE.getIfPresent(key);
            if (cached != null) return cached;
            if (!SLOT.tryAcquire(2, TimeUnit.SECONDS)) {
                BunnyLog.warning("[Avatar] Renderer busy; showing original");
                return null;
            }
            try {
                cached = CACHE.getIfPresent(key);
                if (cached != null) return cached;
                String source = original.replace("?size=4096", "?size=" + Math.min(pixels, original.contains(".gif?") ? 512 : 2048));
                byte[] base, layer;
                try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                    var background = pool.submit(() -> download(source));
                    var foreground = pool.submit(() -> download(decoration));
                    stage = "avatar CDN";
                    base = background.get();
                    stage = "decoration CDN";
                    layer = foreground.get();
                }
                stage = "render";
                Preview result = render(base, layer, decoration, pixels);
                CACHE.put(key, result);
                BunnyLog.success("[Avatar] " + result.name() + " in " + (System.nanoTime() - start) / 1_000_000 + " ms");
                return result;
            } finally { SLOT.release(); }
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            BunnyLog.warning("[Avatar] Showing original after " + stage + " failure: " + failure.getClass().getSimpleName());
            return null;
        }
    }

    private static byte[] download(String url) throws IOException {
        var request = new Request.Builder().url(url).build();
        if (!request.url().host().equals("cdn.discordapp.com")) throw new IOException("Invalid CDN");
        try (var response = CDN.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                BunnyLog.warning("[Avatar] CDN HTTP " + response.code());
                throw new IOException("CDN unavailable");
            }
            byte[] bytes = response.body().byteStream().readNBytes(LIMIT + 1);
            if (bytes.length > LIMIT) throw new IOException("Oversize avatar");
            return bytes;
        }
    }

    static Preview render(byte[] avatar, byte[] layer, String url, int pixels) throws Exception {
        String script;
        try (var resource = AvatarDecoration.class.getResourceAsStream("/avatar_overlay.py")) {
            script = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
        }
        Path dir = Files.createTempDirectory("bunny-avatar-");
        Path base = dir.resolve("base"), overlay = dir.resolve("overlay"), output = dir.resolve("preview");
        Path program = dir.resolve("render.py");
        try {
            Files.writeString(program, script);
            Files.write(base, avatar);
            Files.write(overlay, layer);
            boolean windows = System.getProperty("os.name").startsWith("Windows");
            var local = Path.of(".tools", "avatar-python", windows ? "Scripts/python.exe" : "bin/python").toAbsolutePath();
            String python = Files.isRegularFile(local) ? local.toString() : (windows ? "python" : "python3");
            var builder = new ProcessBuilder(python, "-I", "render.py", Integer.toString(pixels))
                    .directory(dir.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
            builder.environment().keySet().removeIf(k -> !k.equalsIgnoreCase("PATH") && !k.equalsIgnoreCase("SystemRoot"));
            Process process = builder.start();
            try {
                if (!process.waitFor(5, TimeUnit.SECONDS))
                    BunnyLog.warning("[Avatar] Render exceeded 5s; using decorated still if available");
                else if (process.exitValue() != 0)
                    BunnyLog.warning("[Avatar] Renderer exited " + process.exitValue() + "; using decorated still if available");
            } finally {
                if (process.isAlive()) process.destroyForcibly().waitFor();
            }
            if (Files.size(output) > LIMIT) throw new IOException("Oversize preview");
            byte[] bytes = Files.readAllBytes(output);
            return new Preview(url, bytes, bytes[0] == 'G' ? "decorated.gif" : "decorated.png");
        } finally {
            for (var file : new Path[]{dir.resolve("animation"), dir.resolve("still"), output, overlay, base, program, dir}) Files.deleteIfExists(file);
        }
    }
}
