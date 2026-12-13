package org.bunnys.bunnynexus.nintendo;

import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.components.textinput.TextInput;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.modals.Modal;
import net.dv8tion.jda.api.utils.MarkdownSanitizer;
import org.bunnys.bunnynexus.freebies.FreebieInvite;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions;
import org.bunnys.handler.cards.Card;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Switch news cards. The owner's review card is the only place Nintendo Life's headline appears, labelled as not
 * posted. Everything posted (servers, DMs, the Console page) shows only our title, our label, the dates and a
 * "Source: Nintendo Life" link.
 */
public final class SwitchNewsCards {
    private SwitchNewsCards() {}

    public static final String BUTTON = "switch_news", MODAL = "switch_news_form";
    public static final String TITLE_FIELD = "title", LABEL_FIELD = "label", DATE_FIELD = "until";
    static final String SOURCE_LABEL = "Source: Nintendo Life";

    /** The owner's card for a new item: their headline (not posted), our proposal, Approve / Reject. */
    static Card review(SwitchNewsStore.Item item, String headline) {
        var card = Card.builder().text("**Switch news to review** · " + item.type().name
                + "\n-# Nintendo Life headline (not posted): " + plain(headline, 200)
                + "\n**Proposed title:** " + plain(item.proposedTitle(), 150)
                + "\n**Label:** " + plain(item.proposedLabel(), 60)
                + item.until().map(d -> "\n**Until:** " + day(d)).orElse("")
                + "\n**Offered until:** <t:" + item.expiresAt().getEpochSecond() + ":f> (then it expires unreviewed)"
                + (SwitchNewsRules.hasBlank(item.proposedTitle()) || SwitchNewsRules.hasBlank(item.proposedLabel())
                        ? "\n-# Fill in the blanks in braces when you approve: no names or date were found in the headline." : "")
                + "\n-# Only our title, label, dates and a source link are posted.");
        return card.buttons(Button.success(BUTTON + ":approve:" + item.id(), "Approve"), Button.danger(BUTTON + ":reject:" + item.id(), "Reject"),
                Button.link(item.link().toString(), "Read on Nintendo Life")).build();
    }

    /** The owner's card for an automatic post: what goes out and when, with Undo while it can still be stopped. */
    static Card autoPosted(SwitchNewsStore.Item item) {
        return Card.builder().text("**Switch news posted automatically** · " + item.type().name
                + "\n**Title:** " + plain(item.shownTitle(), 150) + "\n**Label:** " + plain(item.shownLabel(), 60)
                + item.holdUntil().map(h -> "\n-# Sends <t:" + h.getEpochSecond() + ":R>. Undo stops it; after that, Undo deletes the server posts.").orElse(""))
                .buttons(Button.danger(BUTTON + ":undo:" + item.id(), "Undo"), Button.link(item.link().toString(), "Read on Nintendo Life")).build();
    }

    /** The review card once decided: who decided and what was posted. No headline. */
    static Card decided(SwitchNewsStore.Item item, String outcome, String actorId) {
        return Card.builder().text("**Switch news** · " + outcome + " (<@" + actorId + ">)\n" + plain(item.shownTitle(), 150)
                + " · " + plain(item.shownLabel(), 60)).buttons(Button.link(item.link().toString(), "Read on Nintendo Life")).build();
    }

    /** What servers and DMs get: our title and label, the dates, a source link, and the role button. */
    public static Card post(SwitchNewsStore.Item item, Optional<String> role) {
        var card = Card.builder();
        role.ifPresent(r -> card.above("<@&" + r + ">").mentionRoles(r));
        String dates = item.until().map(d -> " · until " + day(d)).orElse("")
                + " · <t:" + item.published().getEpochSecond() + ":d>";
        card.text("### " + FreebieStore.SWITCH_NEWS.badge() + " " + plain(item.shownTitle(), 150) + "\n-# " + plain(item.shownLabel(), 60) + dates);
        List<Button> buttons = new ArrayList<>(List.of(Button.link(item.link().toString(), SOURCE_LABEL)));
        role.ifPresent(r -> buttons.add(Button.secondary(FreebieSubscriptions.ROLE_BUTTON + ":" + r, FreebieSubscriptions.ROLE_BUTTON_LABEL)));
        String footer = item.type() == SwitchNewsRules.Type.NSO || item.type() == SwitchNewsRules.Type.TRIAL
                ? "-# Needs a Nintendo Switch Online membership." : item.type() == SwitchNewsRules.Type.SALE ? "-# Prices vary by region." : "";
        String links = FreebieInvite.subtext().orElse("");
        String below = footer.isEmpty() ? links : links.isEmpty() ? footer : footer + "\n" + links;
        if (!below.isEmpty()) card.divider().text(below);
        return card.buttons(buttons).build();
    }

    /** The Approve form: our proposed title and label to confirm or edit, and the end date where the type has one. */
    static Modal approveForm(SwitchNewsStore.Item item) {
        var title = TextInput.create(TITLE_FIELD, TextInputStyle.SHORT).setRequired(true).setMaxLength(120).setValue(item.proposedTitle()).build();
        var label = TextInput.create(LABEL_FIELD, TextInputStyle.SHORT).setRequired(true).setMaxLength(40).setValue(item.proposedLabel()).build();
        var date = TextInput.create(DATE_FIELD, TextInputStyle.SHORT).setRequired(item.type().needsDate).setMaxLength(10).setPlaceholder("2026-12-19");
        item.until().ifPresent(d -> date.setValue(d.toString()));
        return Modal.create(MODAL + ":" + item.id(), "Approve Switch news")
                .addComponents(Label.of("Title", "Ours, built from facts. Fill in any {blank}.", title),
                        Label.of("Label", item.type().neverFree() ? "Never \"free\" for this type" : "A short label", label),
                        Label.of("Until (UTC date)", item.type().needsDate ? "Required: the day it ends" : "Optional", date.build()))
                .build();
    }

    static String day(LocalDate date) { return "<t:" + date.atTime(12, 0).toEpochSecond(ZoneOffset.UTC) + ":D>"; }

    private static String plain(String raw, int max) {
        String t = raw == null ? "" : raw.strip().replaceAll("\\s+", " ");
        if (t.length() > max) t = t.substring(0, max - 1) + "…";
        return MarkdownSanitizer.escape(t);
    }
}
