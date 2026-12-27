package org.bunnys.bunnynexus.freebies;

import okhttp3.*;
import java.io.IOException;
import java.net.*;
import java.time.*;
import java.util.List;

/** Fixed authenticated EGData endpoint, bounded body and timeouts; no redirects, proxies or private DNS answers. */
class EgDataFeed implements AutoCloseable {
    private final Clock clock;
    private final OkHttpClient client;
    private final FreebieHttp.Calls calls = new FreebieHttp.Calls();

    EgDataFeed(Clock clock) {
        this.clock = clock;
        client = FreebieHttp.client(host -> {
            if (!EgDataIntake.HOST.equals(host)) throw new UnknownHostException("Unapproved provider host");
            var addresses = Dns.SYSTEM.lookup(host).stream().filter(GamerPowerFeed::isPublic).toList();
            if (addresses.isEmpty()) throw new UnknownHostException("No public provider address");
            return addresses;
        }, Duration.ofSeconds(20));
    }

    /** The current list; any failure is a FAILED result (unknown), never an empty "no restrictions" answer. */
    EgDataIntake.Result poll() {
        String key = org.bunnys.handler.utils.TokenLoader.getEnvQuietly("EGDATA_API_KEY");
        if (key == null || key.isBlank())
            return new EgDataIntake.Result(EgDataIntake.State.FAILED, List.of(), "EGDATA_API_KEY missing");
        final Request request;
        try { request = request(key.strip()); }
        catch (IllegalArgumentException invalid) {
            return new EgDataIntake.Result(EgDataIntake.State.FAILED, List.of(), "invalid key format");
        }
        return fetch(request);
    }

    static Request request(String key) {
        return new Request.Builder().header("X-API-Key", key).url(EgDataIntake.ENDPOINT).header("Accept", "application/json")
                .header("User-Agent", "BunnyNexus-Freebies/2.0").get().build();
    }

    private EgDataIntake.Result fetch(Request request) {
        try {
            return calls.execute(client, request, response -> {
                if (response.code() != 200) return new EgDataIntake.Result(EgDataIntake.State.FAILED, List.of(), "HTTP " + response.code());
                return new EgDataIntake().decode(response.body().byteStream().readNBytes(EgDataIntake.MAX_BYTES + 1), clock.instant());
            });
        } catch (IOException failure) {
            return new EgDataIntake.Result(EgDataIntake.State.FAILED, List.of(), "network: " + failure.getClass().getSimpleName());
        }
    }

    OkHttpClient client() { return client; }

    @Override public void close() { calls.close(); }
}
