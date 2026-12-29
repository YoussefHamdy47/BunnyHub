package org.bunnys.bunnynexus.freebies;

import net.dv8tion.jda.api.components.MessageTopLevelComponent;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.mediagallery.MediaGallery;
import net.dv8tion.jda.api.components.section.Section;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.components.tree.MessageComponentTree;
import net.dv8tion.jda.api.entities.Message;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.bunnys.bunnynexus.freebies.FreebieAnnouncementCards.Status.*;
import static org.bunnys.bunnynexus.freebies.FreebieAnnouncementCardsTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Free-game pages as Components V2 cards: layout, ping line, buttons, Discord's limits and history recovery. */
class FreebieComponentCardsTest {
    final Instant now = Instant.parse("2026-10-23T12:00:00Z");

    static List<MessageTopLevelComponent> top(net.dv8tion.jda.api.utils.messages.MessageCreateData data) {
        return new ArrayList<>(data.getComponents());
    }

    static Container card(List<MessageTopLevelComponent> top) {
        return (Container) top.stream().filter(c -> c instanceof Container).findFirst().orElseThrow();
    }

    static <T> List<T> children(Container card, Class<T> type) {
        return card.getComponents().stream().filter(type::isInstance).map(type::cast).toList();
    }

    static List<String> texts(Container card) {
        List<String> texts = new ArrayList<>();
        for (var child : card.getComponents()) {
            if (child instanceof TextDisplay t) texts.add(t.getContent());
            if (child instanceof Section s) s.getContentComponents().forEach(c -> texts.add(((TextDisplay) c).getContent()));
        }
        return texts;
    }

    /** History recovery reads a posted V2 message the way Discord returns it. */
    static Message posted(net.dv8tion.jda.api.utils.messages.MessageCreateData data) {
        var message = mock(Message.class);
        when(message.getEmbeds()).thenReturn(List.of());
        when(message.isUsingComponentsV2()).thenReturn(true);
        when(message.getComponentTree()).thenReturn(MessageComponentTree.of(data.getComponents()));
        return message;
    }

    @Test void oneGameIsAPlainCardWithArtHeadingDealButtonsAndItsReference() {
        var m = member("a", LIVE);
        var data = FreebieComponentCards.create(List.of(m), List.of(ROLE), true, now);
        assertTrue(data.isUsingComponentsV2());
        assertTrue(data.getEmbeds().isEmpty());
        var top = top(data);
        assertEquals("<@&" + ROLE + ">", ((TextDisplay) top.getFirst()).getContent());
        assertEquals(Set.of(ROLE), data.getMentionedRoles());
        assertTrue(data.getAllowedMentions().stream().noneMatch(t -> t == Message.MentionType.EVERYONE || t == Message.MentionType.HERE));
        var card = card(top);
        assertNull(card.getAccentColorRaw(), "no accent colour");
        assertEquals("https://cdn1.epicgames.com/a.jpg", children(card, MediaGallery.class).getFirst().getItems().getFirst().getUrl());
        var texts = texts(card);
        assertTrue(texts.getFirst().startsWith("## [Game a](https://store.epicgames.com/en-US/p/a)"), texts.getFirst());
        var fields = texts.stream().filter(t -> t.startsWith("**Price:**")).findFirst().orElseThrow();
        assertTrue(fields.contains("**Price:** " + FreebieCards.emoji(FreebieStore.EPIC) + " **Free on Epic Games Store**"), fields);
        assertTrue(fields.contains("\n**Claim Window:** Ends <t:") && fields.contains(":R> · <t:"), fields);
        assertTrue(fields.contains("\n**Platforms:** PC, Epic Games Store"), fields);
        assertFalse(fields.contains("**Region**"), "no region line without a known restriction");
        assertEquals("-# " + m.footer(), texts.getLast());
        var labels = children(card, ActionRow.class).stream().flatMap(r -> r.getComponents().stream()).map(c -> ((Button) c).getLabel()).toList();
        assertEquals(List.of("Claim on Epic Games Store", "Instant Checkout"), labels, "the same button policy as embed pages");
        assertTrue(FreebieMessages.carriesReference(posted(data), m.reference()));
        assertFalse(FreebieMessages.carriesReference(posted(data), member("b", LIVE).reference()));
    }

    @Test void severalGamesShareOneCardWithAClaimButtonEach() {
        var members = List.of(member("a", LIVE), member("b", LIVE));
        var data = FreebieComponentCards.create(members, List.of(ROLE), true, now);
        assertEquals("<@&" + ROLE + ">", ((TextDisplay) top(data).getFirst()).getContent());
        var card = card(top(data));
        assertEquals(1, top(data).stream().filter(c -> c instanceof Container).count(), "one card");
        assertEquals(2, children(card, MediaGallery.class).getFirst().getItems().size());
        assertTrue(texts(card).contains("## 2 free games on Epic Games Store"));
        var sections = children(card, Section.class);
        assertEquals(2, sections.size());
        for (int i = 0; i < 2; i++) {
            var button = (Button) sections.get(i).getAccessory();
            assertEquals("Claim on Epic Games Store", button.getLabel());
            assertEquals(members.get(i).offer().claimUrl().toString(), button.getUrl());
        }
        var rows = children(card, ActionRow.class);
        assertEquals("Claim All PC Games (2)", ((Button) rows.getFirst().getComponents().getFirst()).getLabel());
        assertTrue(FreebieMessages.carriesReference(posted(data), members.getFirst().reference()));
    }

    @Test void endedGamesLoseTheirButtonAndAFullyEndedPageLosesItsPingLine() {
        var members = List.of(member("a", LIVE), member("b", ENDED));
        String posted = "<@&" + ROLE + "> 2 new free games";
        var edit = FreebieComponentCards.edit(members, false, now, Optional.of(posted));
        assertTrue(edit.isUsingComponentsV2());
        var top = new ArrayList<MessageTopLevelComponent>(edit.getComponents());
        assertEquals("<@&" + ROLE + "> 1 new free game", ((TextDisplay) top.getFirst()).getContent(), "recounted, mentions kept");
        assertTrue(edit.getAllowedMentions().isEmpty(), "edits never ping");
        var card = card(top);
        assertEquals(1, children(card, Section.class).size());
        assertTrue(texts(card).stream().anyMatch(t -> t.startsWith("### Game b") && t.contains("**Giveaway Ended**") && t.contains("DDD")));

        var ended = FreebieComponentCards.edit(List.of(member("a", ENDED), member("b", WITHDRAWN)), true, now, Optional.of(posted));
        var endedTop = new ArrayList<MessageTopLevelComponent>(ended.getComponents());
        assertTrue(endedTop.stream().noneMatch(c -> c instanceof TextDisplay), "no ping line once nothing is claimable");
        var endedCard = card(endedTop);
        assertTrue(children(endedCard, Section.class).isEmpty());
        assertTrue(children(endedCard, ActionRow.class).isEmpty(), "no checkout either");
        assertTrue(texts(endedCard).contains("## Ended: Free games on Epic Games Store"));
        assertEquals(1, children(endedCard, MediaGallery.class).getFirst().getItems().size(), "keep ended art but omit withdrawn games");
    }

    @Test void horrorGameArtIsHiddenBehindASpoiler() {
        var plain = epic("a", "Game a");
        var scary = new FreebieOffer(plain.id(), plain.sourceId(), plain.store(), plain.platforms(), "Dread Hollow",
                "A psychological Horror adventure in a cursed village.", plain.instructions(), plain.worth(), plain.image(),
                plain.claimUrl(), plain.pageUrl(), plain.endsAt(), plain.discoveredAt(), plain.state(), plain.reviewMessageId(),
                plain.reviewChannelId(), plain.decidedBy(), plain.fanoutDone(), plain.gone(), plain.revision());
        assertTrue(FreebieComponentCards.horror(scary));
        assertFalse(FreebieComponentCards.horror(plain));
        assertFalse(FreebieComponentCards.horror(epic("b", "Horrorscope Tycoon")), "the word, not part of one");
        assertTrue(FreebieComponentCards.art(scary, scary.image().orElseThrow()).isSpoiler());
        assertFalse(FreebieComponentCards.art(plain, plain.image().orElseThrow()).isSpoiler());
        var member = new FreebieAnnouncementCards.Member(scary, FreebieFacts.NONE, "epic:a|" + CHANNEL, LIVE);
        var top = new ArrayList<MessageTopLevelComponent>(FreebieComponentCards.create(List.of(member), List.of(), false, now).getComponents());
        var gallery = (MediaGallery) ((Container) top.getFirst()).getComponents().getFirst();
        assertTrue(gallery.getItems().getFirst().isSpoiler(), "a single horror game's card");
    }

    @Test void aSteamRatingShowsUnderTheDealWhenOneWasFound() {
        var rated = new FreebieFacts(Optional.empty(), Optional.empty(), Optional.empty(), List.of(), Optional.empty(), true,
                Optional.of(new org.bunnys.bunnynexus.ratings.GameRating(1607680, 78, 4265, "Mostly Positive", "Climb together.", "$14.99")));
        var base = epic("a", "Game a");
        var placeholder = new FreebieOffer(base.id(), base.sourceId(), base.store(), base.platforms(), base.title(),
                base.title(), "", Optional.empty(), base.image(), base.claimUrl(), base.pageUrl(), base.endsAt(),
                base.discoveredAt(), base.state(), Optional.empty(), Optional.empty(), Optional.empty(), true, false, 2);
        var one = new FreebieAnnouncementCards.Member(placeholder, rated, "epic:a|" + CHANNEL, LIVE);
        assertEquals("", FreebieComponentCards.description(new FreebieAnnouncementCards.Member(
                placeholder, FreebieFacts.NONE, "epic:a|" + CHANNEL, LIVE)));
        String single = String.join("\n", texts(card(new ArrayList<MessageTopLevelComponent>(
                FreebieComponentCards.create(List.of(one), List.of(), false, now).getComponents()))));
        var expired = new FreebieAnnouncementCards.Member(placeholder, rated, one.deliveryId(), ENDED);
        var finished = card(new ArrayList<>(FreebieComponentCards.edit(List.of(expired), true, now, Optional.empty()).getComponents()));
        String saved = String.join("\n", texts(finished));
        assertTrue(saved.contains("Climb together.") && saved.contains("Was free on Epic Games Store") && saved.contains("Mostly Positive"), saved);
        assertTrue(saved.contains("**Giveaway Ended**") && saved.contains("**Platforms:**"), saved);
        assertFalse(saved.contains("Claim Window") || saved.contains(placeholder.claimUrl().toString()), saved);
        assertFalse(children(finished, MediaGallery.class).isEmpty());
        assertTrue(children(finished, ActionRow.class).isEmpty());
        assertTrue(single.contains("Climb together."), single);
        assertTrue(single.contains("**Price:** ~~$14.99~~ → " + FreebieCards.emoji(FreebieStore.EPIC) + " **Free on Epic Games Store**\n**Ratings:**"), single);
        assertTrue(single.contains("-# Reference price from Steam US\n-# Powered by"), single);
        assertEquals(single.indexOf("$14.99"), single.lastIndexOf("$14.99"));
        assertTrue(single.contains("**Ratings:** **Mostly Positive** · 78% of 4.2K Steam reviews"), single);
        var data = FreebieComponentCards.create(List.of(one, member("b", LIVE)), List.of(), false, now);
        assertTrue(data.toData().toString().contains(FreebieCards.emoji(FreebieStore.EPIC) + " **Free on Epic Games Store**"));
        assertTrue(data.toData().toString().contains("~~$14.99~~ → "));
        assertTrue(data.toData().toString().contains("Mostly Positive"), "each game of a several-game card has its line");
        assertFalse(String.join("\n", texts(card(new ArrayList<MessageTopLevelComponent>(FreebieComponentCards.create(List.of(member("b", LIVE)),
                List.of(), false, now).getComponents())))).contains("Steam reviews"), "no rating found: no line");
    }

    @Test void aGameFreeBeforeSaysRepeatedFreeGameWithWhenAndWhere() {
        Instant ended = Instant.parse("2025-03-13T15:00:00Z");
        var again = new FreebieFacts(Optional.empty(), Optional.empty(), Optional.empty(), List.of(), Optional.empty(), true, Optional.empty(),
                Optional.of(new FreebieRepeat(FreebieStore.STEAM, Optional.of(ended), Optional.empty())));
        var one = new FreebieAnnouncementCards.Member(epic("a", "Game a"), again, "epic:a|" + CHANNEL, LIVE);
        String single = String.join("\n", texts(card(new ArrayList<MessageTopLevelComponent>(
                FreebieComponentCards.create(List.of(one), List.of(), false, now).getComponents()))));
        assertTrue(single.contains("**Repeated Free Game** Last free on " + FreebieStore.STEAM.label() + ", ended <t:" + ended.getEpochSecond() + ":D>"), single);
        assertEquals("Last free on " + FreebieStore.EPIC.label(), FreebieComponentCards.repeatLine(new FreebieRepeat(FreebieStore.EPIC, Optional.empty(), Optional.empty())),
                "no end date: no date, and never a count");
        assertFalse(single.contains("times before"), "no count: the history may not reach back far enough");
        var data = FreebieComponentCards.create(List.of(one, member("b", LIVE)), List.of(), false, now);
        assertTrue(data.toData().toString().contains("Repeated Free Game · Last free on"), "each game of a several-game card has its line");
        assertFalse(String.join("\n", texts(card(new ArrayList<MessageTopLevelComponent>(FreebieComponentCards.create(List.of(member("b", LIVE)),
                List.of(), false, now).getComponents())))).contains("Repeated"), "first time free: no line");
    }

    @Test void aGetPingedButtonOffersTheChannelsRoleAndSurvivesEdits() {
        var ad = Container.of(TextDisplay.of("### Deals Board\nBig discounts.\n-# From BunnyNexus"));
        var data = FreebieComponentCards.create(List.of(member("a", LIVE)), List.of(ROLE), false, now, Optional.of(ad), Optional.of(ROLE));
        var top = new ArrayList<MessageTopLevelComponent>(data.getComponents());
        assertEquals("<@&" + ROLE + ">", ((TextDisplay) top.getFirst()).getContent(), "the ping alone, no \"1 new free game\"");
        var row = FreebieComponentCards.roleRow(top).orElseThrow();
        var button = (Button) row.getComponents().getFirst();
        assertEquals(FreebieSubscriptions.ROLE_BUTTON + ":" + ROLE, button.getCustomId());
        assertEquals("Toggle Free Game Alerts", button.getLabel());
        assertTrue(top.stream().noneMatch(c -> c instanceof net.dv8tion.jda.api.components.actionrow.ActionRow), "the button is inside the card");
        var claimRow = ((Container) top.get(1)).getComponents().stream()
                .filter(c -> c instanceof net.dv8tion.jda.api.components.actionrow.ActionRow).findFirst().orElseThrow();
        assertTrue(claimRow.toString().contains(FreebieSubscriptions.ROLE_BUTTON + ":" + ROLE), "beside the Claim button");
        // An older post with the button under the card and the earlier label: the edit moves it in and relabels it.
        var old = FreebieComponentCards.roleRow(List.of(net.dv8tion.jda.api.components.actionrow.ActionRow.of(
                Button.secondary(FreebieSubscriptions.ROLE_BUTTON + ":" + ROLE, "Get pinged")))).orElseThrow();
        var moved = new ArrayList<MessageTopLevelComponent>(FreebieComponentCards.edit(List.of(member("a", LIVE)), false, now,
                Optional.empty(), Optional.empty(), Optional.of(old)).getComponents());
        assertTrue(moved.stream().noneMatch(c -> c instanceof net.dv8tion.jda.api.components.actionrow.ActionRow));
        assertEquals("Toggle Free Game Alerts", ((Button) FreebieComponentCards.roleRow(moved).orElseThrow().getComponents().getFirst()).getLabel());
        assertSame(ad, top.getLast(), "the ad stays last");
        assertEquals(Optional.of(ad), FreebieComponentCards.adCard(top));

        var edit = FreebieComponentCards.edit(List.of(member("a", LIVE), member("b", ENDED)), false, now,
                FreebieComponentCards.topText(top, true), Optional.of(ad), Optional.of(row));
        assertTrue(FreebieComponentCards.roleRow(new ArrayList<MessageTopLevelComponent>(edit.getComponents())).isPresent());
        // A full ten-game page with an ad still fits Discord's 40 components: the button gives way first.
        List<FreebieAnnouncementCards.Member> ten = new ArrayList<>();
        for (int i = 0; i < 10; i++) ten.add(member("g" + i, LIVE));
        var full = new ArrayList<MessageTopLevelComponent>(FreebieComponentCards.create(ten, List.of(ROLE), true, now, Optional.of(ad), Optional.of(ROLE)).getComponents());
        assertTrue(FreebieComponentCards.componentCount(full) <= FreebieComponentCards.MAX_COMPONENTS, String.valueOf(FreebieComponentCards.componentCount(full)));
        assertTrue(FreebieComponentCards.roleRow(full).isEmpty() && FreebieComponentCards.adCard(full).isEmpty(), "ten games leave no room for either");
        var nine = new ArrayList<MessageTopLevelComponent>(FreebieComponentCards.create(ten.subList(0, 9), List.of(ROLE), true, now, Optional.of(ad), Optional.of(ROLE)).getComponents());
        assertTrue(FreebieComponentCards.roleRow(nine).isPresent() && FreebieComponentCards.adCard(nine).isPresent(), "nine games keep both");
        // Without a role there is no button.
        assertTrue(FreebieComponentCards.roleRow(new ArrayList<MessageTopLevelComponent>(
                FreebieComponentCards.create(List.of(member("a", LIVE)), List.of(), false, now, Optional.empty(), Optional.empty()).getComponents())).isEmpty());
    }

    @Test void anAdCardSitsUnderTheGameCardSurvivesEditsAndGoesWhenNothingIsClaimable() {
        var ad = Container.of(TextDisplay.of("### Deals board\nBig discounts.\n-# From BunnyNexus"));
        var data = FreebieComponentCards.create(List.of(member("a", LIVE)), List.of(), false, now, Optional.of(ad));
        var top = new ArrayList<MessageTopLevelComponent>(data.getComponents());
        assertEquals(2, top.stream().filter(c -> c instanceof Container).count(), "the game card, then the ad card");
        assertSame(ad, top.getLast());
        assertEquals(Optional.empty(), FreebieComponentCards.topText(top, true), "an ad is never read as the ping line");
        assertEquals(Optional.of(ad), FreebieComponentCards.adCard(top));
        assertTrue(FreebieMessages.carriesReference(posted(data), member("a", LIVE).reference()), "history recovery still finds the alert");

        var pinged = new ArrayList<MessageTopLevelComponent>(FreebieComponentCards.create(List.of(member("a", LIVE)), List.of(ROLE), false, now,
                Optional.of(ad)).getComponents());
        assertEquals(Optional.of("<@&" + ROLE + ">"), FreebieComponentCards.topText(pinged, true));
        assertEquals(Optional.of(ad), FreebieComponentCards.adCard(pinged));

        var kept = FreebieComponentCards.edit(List.of(member("a", LIVE), member("b", ENDED)), false, now, Optional.empty(), Optional.of(ad));
        assertEquals(Optional.of(ad), FreebieComponentCards.adCard(new ArrayList<MessageTopLevelComponent>(kept.getComponents())));
        var gone = FreebieComponentCards.edit(List.of(member("a", ENDED)), false, now, Optional.empty(), Optional.of(ad));
        assertEquals(1, gone.getComponents().stream().filter(c -> c instanceof Container).count(), "no ad once nothing is claimable");
        assertEquals(Optional.empty(), FreebieComponentCards.adCard(top.subList(0, 1)));
    }

    @Test void aSingleEndedGameKeepsItsReferenceAndHasNoButtons() {
        var m = member("a", WITHDRAWN);
        var edit = FreebieComponentCards.edit(List.of(m), true, now, Optional.empty());
        var card = card(new ArrayList<>(edit.getComponents()));
        assertTrue(texts(card).getFirst().startsWith("## Ended: Game a"));
        assertTrue(texts(card).getFirst().contains(FreebieLifecycleMessages.WITHDRAWN_TEXT));
        assertTrue(children(card, ActionRow.class).isEmpty());
        assertEquals("-# " + m.footer(), texts(card).getLast());
    }

    @Test void catchUpPagesHaveNoPingLine() {
        var data = FreebieComponentCards.create(List.of(member("a", LIVE), member("b", LIVE)), List.of(), false, now);
        assertTrue(top(data).getFirst() instanceof Container);
        assertTrue(data.getMentionedRoles().isEmpty());
    }

    /** Ten games with long titles, links and descriptions stay inside 40 components and 4000 characters. */
    @Test void tenLongGamesStayInsideDiscordsLimits() {
        List<FreebieAnnouncementCards.Member> members = new ArrayList<>();
        for (int i = 0; i < FreebieAnnouncementStore.DROP_PAGE_SIZE; i++) {
            var offer = epic("p".repeat(400) + i, "Title ".repeat(45) + i);
            members.add(new FreebieAnnouncementCards.Member(offer, facts("o" + i, List.of(), Optional.empty()),
                    offer.id() + "|" + CHANNEL, LIVE));
        }
        var data = FreebieComponentCards.create(members, List.of(ROLE), true, now);
        var top = top(data);
        assertTrue(FreebieComponentCards.componentCount(top) <= FreebieComponentCards.MAX_COMPONENTS, "components " + FreebieComponentCards.componentCount(top));
        assertTrue(FreebieComponentCards.textLength(top) <= FreebieComponentCards.MAX_TEXT, "text " + FreebieComponentCards.textLength(top));
        var card = card(top);
        assertEquals(10, children(card, Section.class).size(), "every game keeps its Claim button");
        assertTrue(children(card, MediaGallery.class).getFirst().getItems().size() <= FreebieComponentCards.MAX_ART);
        assertTrue(FreebieMessages.carriesReference(posted(data), members.getFirst().reference()));
    }

    @Test void aMixedPageNamesEachGamesStore() {
        var data = FreebieComponentCards.create(List.of(member("a", LIVE), steamMember("s")), List.of(), false, now);
        var texts = texts(card(top(data)));
        assertTrue(texts.contains("## 2 free games"));
        assertTrue(texts.stream().anyMatch(t -> t.contains("Steam s") && t.contains("Steam")));
        assertTrue(texts.stream().anyMatch(t -> t.contains("Game a") && t.contains("Epic Games Store")));
    }

    static FreebieAnnouncementCards.Member restricted(String id, List<String> blocked) {
        var evidence = new FreebieRegions.Evidence("egdata", Instant.parse("2026-10-23T11:00:00Z"), Optional.of(blocked), Optional.empty(), false);
        return new FreebieAnnouncementCards.Member(epic(id, "Game " + id), facts(id + "0", List.of(), Optional.of(evidence)),
                "epic:" + id + "|" + CHANNEL, LIVE);
    }

    static final String ID = "🇮🇩", SA = "🇸🇦", TW = "🇹🇼";

    @Test void restrictionsShowAsFlagsOnTheCardAndInAList() {
        var single = texts(card(top(FreebieComponentCards.create(List.of(restricted("a", List.of("TW", "ID", "SA"))), List.of(), false, now))));
        assertTrue(single.stream().anyMatch(t -> t.contains("\n🚫 Not available in: " + ID + " " + SA + " " + TW)),
                String.join("|", single));
        var list = texts(card(top(FreebieComponentCards.create(List.of(restricted("a", List.of("TW", "ID")), member("b", LIVE)), List.of(), false, now))));
        assertTrue(list.stream().anyMatch(t -> t.startsWith("### [Game a]") && t.endsWith("\n-# 🚫 Not available in: " + ID + " " + TW)),
                String.join("|", list));
        assertTrue(list.stream().filter(t -> t.startsWith("### [Game b]")).noneMatch(t -> t.contains("available in:") || t.contains("claimable") || t.contains("may differ")),
                "no generic region text");
    }

    /** Mobile versions: one short line, their own end or restriction only when it differs from the PC game's. */
    @Test void mobileVersionsAreOneShortLine() {
        var regions = new FreebieRegions.Evidence("egdata", Instant.parse("2026-10-23T11:00:00Z"), Optional.of(List.of("SA", "TW")), Optional.empty(), false);
        var end = Instant.parse("2026-10-29T15:00:00Z");
        var android = new FreebieFacts.Variant(EgDataIntake.Platform.ANDROID, new EpicLinks.Offer("ns", "and"), "game-android", now.minusSeconds(60), end,
                Optional.of(regions), true);
        var other = new FreebieRegions.Evidence("egdata", Instant.parse("2026-10-23T11:00:00Z"), Optional.of(List.of("ID")), Optional.empty(), false);
        var ios = new FreebieFacts.Variant(EgDataIntake.Platform.IOS, new EpicLinks.Offer("ns", "ios"), "game-ios", now.minusSeconds(60),
                end.minusSeconds(3600), Optional.of(other), true);
        var m = new FreebieAnnouncementCards.Member(epic("a", "Game a"), facts("a0", List.of(android, ios), Optional.of(regions)),
                "epic:a|" + CHANNEL, LIVE);
        var fields = texts(card(top(FreebieComponentCards.create(List.of(m), List.of(), false, now)))).stream()
                .filter(t -> t.startsWith("**Price:**")).findFirst().orElseThrow();
        String mobile = fields.lines().filter(l -> l.startsWith("**Mobile** ")).findFirst().orElseThrow();
        assertTrue(mobile.startsWith("**Mobile** [Android](https://store.epicgames.com/en-US/p/game-android) · [iOS]("), mobile);
        assertFalse(mobile.substring(0, mobile.indexOf("[iOS]")).contains("until") || mobile.substring(0, mobile.indexOf("[iOS]")).contains("🚫"),
                "Android shares the PC end and restriction: nothing repeated");
        assertTrue(mobile.contains("until <t:" + end.minusSeconds(3600).getEpochSecond() + ":f> 🚫 Not available in: " + ID), mobile);
        assertTrue(fields.endsWith("\n-# 📱 A separate claim from PC"));
        assertFalse(fields.contains("Indonesia") || fields.contains("Saudi Arabia"), "flags only, no country names");
    }

    @Test void flagsComeFromCountryCodes() {
        assertEquals("🇺🇸", FreebieRegions.flag("US"));
        assertEquals("", FreebieRegions.flag("XX"));
        assertEquals("", FreebieRegions.flag("USA"));
        List<String> many = new ArrayList<>(List.of("AR", "AU", "BR", "CA", "DE", "EG", "FR", "GB", "IN", "IT", "JP", "MX", "NL", "US"));
        String flags = FreebieRegions.flags(many);
        assertEquals(13, flags.split(" ").length, flags);
        assertTrue(flags.endsWith(" +2"), flags);
    }

    @Test void descriptionsAreCutAtASentenceOrWordNeverMidWord() {
        String text = "Recruit units, place them strategically, and find the synergies in this Roguelike AutoBattler!\n"
                + "Knightica lets you guide a warband through challenges to free the Kingdoms.";
        assertEquals("Recruit units, place them strategically, and find the synergies in this Roguelike AutoBattler!",
                FreebieComponentCards.excerpt(text, 110));
        String word = FreebieComponentCards.excerpt("Lead your army through dangerous lands and weave powerful enchants", 40);
        assertTrue(word.endsWith("…") && !word.contains("enchan…") && word.length() <= 41, word);
        assertEquals("Short and sweet.", FreebieComponentCards.excerpt("Short and sweet.", 110));
    }

    @Test void theSwitchDefaultsToComponentsV2AndCanRollBack() {
        assertTrue(FreebieFeatures.load(key -> null, warning -> {}).componentsV2());
        assertFalse(FreebieFeatures.load(key -> key.equals("FREEBIE_COMPONENTS_V2") ? "false" : null, warning -> {}).componentsV2());
        assertTrue(FreebieFeatures.DEFAULT.componentsV2());
    }

    @Test void liveCardsInviteToTheBotAndKeepTheirReference() {
        String url = "https://discord.com/oauth2/authorize?client_id=1&scope=bot";
        FreebieInvite.set(url);
        try {
            var m = member("a", LIVE);
            var one = FreebieComponentCards.create(List.of(m), List.of(), false, now);
            assertTrue(one.toData().toString().contains(url), "one game");
            assertTrue(FreebieMessages.carriesReference(posted(one), m.reference()), "the reference line is untouched");
            var two = FreebieComponentCards.create(List.of(member("a", LIVE), member("b", LIVE)), List.of(), false, now);
            assertTrue(two.toData().toString().contains(FreebieInvite.LABEL), "several games");
            var ended = FreebieComponentCards.create(List.of(member("a", ENDED), member("b", ENDED)), List.of(), false, now);
            assertFalse(ended.toData().toString().contains(url), "an ended page no longer advertises");
            var dm = FreebieDm.card(FreebieLifecycleTest.live(), FreebieDm.jobId("gamerpower:1", "400000000000000000"));
            assertTrue(dm.toData().toString().contains(url), "DM alerts too");
        } finally { FreebieInvite.set(null); }
        assertEquals("", FreebieInvite.line(), "nothing before the bot is ready");
    }

    /** Website phase 1, step 6: a text link (no component) to the site's free-games page, only while the site runs. */
    @Test void liveCardsLinkToTheWebsiteOnlyWhileItRuns() {
        FreebieInvite.set("https://discord.com/oauth2/authorize?client_id=1&scope=bot");
        try {
            assertFalse(FreebieInvite.line().contains("All free games"), "no website, no link");
            FreebieInvite.website("https://bunnynexus.example.com/free-games?ref=discord");
            assertTrue(FreebieInvite.line().endsWith(" · [All free games](https://bunnynexus.example.com/free-games?ref=discord)"));
            assertFalse(FreebieInvite.links().contains("All free games"), "deal and console cards keep their own line");
            FreebieInvite.website("http://127.0.0.1:8080/free-games?ref=discord");
            assertFalse(FreebieInvite.line().contains("All free games"), "only https");
        } finally {
            FreebieInvite.website(null);
            FreebieInvite.set(null);
        }
    }
}
