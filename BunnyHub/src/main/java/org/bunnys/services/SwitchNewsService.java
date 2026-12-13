package org.bunnys.services;

import org.bunnys.bunnynexus.nintendo.SwitchNewsSystem;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.BunnyService;

/** Switch Online, trials and demos from Nintendo Life tips, after the owner's review. Off unless NINTENDO_LIFE_ENABLED=true. */
@SuppressWarnings("unused") // Discovered reflectively by BunnyServices.
public final class SwitchNewsService implements BunnyService {
    @Override public String name() { return "switch news"; }
    @Override public void start(BunnyHub client) { SwitchNewsSystem.start(client); }
    @Override public void shutdown() { SwitchNewsSystem.shutdown(); }
}
