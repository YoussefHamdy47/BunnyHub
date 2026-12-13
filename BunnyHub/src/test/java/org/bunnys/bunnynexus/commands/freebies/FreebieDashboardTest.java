package org.bunnys.bunnynexus.commands.freebies;

import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.components.selections.SelectOption;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.PermissionOverride;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.entities.channel.middleman.GuildChannel;
import org.bunnys.bunnynexus.freebies.FreebieSection;
import org.bunnys.bunnynexus.freebies.FreebieStore;
import org.bunnys.bunnynexus.freebies.FreebieSubscriptions.Subscription;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FreebieDashboardTest {
    static final String GUILD = "9223372036854775801", CHANNEL = "9223372036854775802", ROLE = "9223372036854775803";

    static Guild guild() {
        var guild = mock(Guild.class);
        when(guild.getId()).thenReturn(GUILD);
        when(guild.getGuildChannelById(CHANNEL)).thenReturn(mock(GuildChannel.class));
        when(guild.getRoleById(ROLE)).thenReturn(mock(Role.class));
        return guild;
    }

    @Test void statesGroupLaunchersBySectionAndChannel() {
        var states = FreebieDashboard.states(List.of(
                new Subscription(GUILD, CHANNEL, FreebieStore.EPIC, Optional.of(ROLE)),
                new Subscription(GUILD, CHANNEL, FreebieStore.STEAM, Optional.of(ROLE)),
                new Subscription(GUILD, "9223372036854775804", FreebieStore.GOG, Optional.empty()),
                new Subscription(GUILD, CHANNEL, FreebieStore.ANDROID, Optional.of(ROLE))));
        var major = states.get(FreebieSection.MAJOR_PC);
        assertTrue(major.on());
        assertEquals(EnumSet.of(FreebieStore.EPIC, FreebieStore.STEAM, FreebieStore.GOG), major.enabled());
        assertEquals(Optional.of(CHANNEL), major.mainChannel());
        assertEquals(Optional.empty(), major.role(), "mixed roles have no single default");
        assertEquals(Optional.of(ROLE), states.get(FreebieSection.MOBILE).role());
        assertFalse(states.get(FreebieSection.PLAYSTATION).on());
    }

    @Test void sectionButtonCarriesItsStateIntoTheForm() {
        var state = FreebieDashboard.states(List.of(new Subscription(GUILD, CHANNEL, FreebieStore.STEAM, Optional.of(ROLE)),
                new Subscription(GUILD, CHANNEL, FreebieStore.BATTLENET, Optional.of(ROLE)))).get(FreebieSection.MAJOR_PC);
        var button = FreebieDashboard.sectionButton(guild(), state);
        String id = button.getCustomId();
        assertTrue(id.length() <= 100, id.length() + " chars");
        String[] args = id.split(":", -1);
        assertEquals(List.of(FreebieDashboard.NAV_PREFIX, FreebieDashboard.OPEN_SECTION, GUILD, "m", CHANNEL, ROLE), List.of(args).subList(0, 6));

        var form = FreebieDashboardForms.sectionForm(args).orElseThrow();
        assertEquals(FreebieDashboard.SECTION_MODAL_PREFIX + ":" + GUILD + ":m", form.getId());
        var labels = form.getComponents().stream().map(c -> (Label) c).toList();
        assertEquals(5, labels.size(), "Discord's limit is five");
        var reminder = labels.get(3).getChild().asStringSelectMenu();
        assertEquals(FreebieDashboard.REMINDER_FIELD, reminder.getCustomId());
        assertEquals(Set.of("0"), ticked(reminder.getOptions()), "existing settings without a value mean off");
        var channel = labels.get(0).getChild().asEntitySelectMenu();
        assertEquals(CHANNEL, channel.getDefaultValues().getFirst().getId());
        assertEquals(ROLE, labels.get(1).getChild().asEntitySelectMenu().getDefaultValues().getFirst().getId());
        var launchers = labels.get(2).getChild().asStringSelectMenu();
        assertEquals(0, launchers.getMinValues());
        assertEquals(Set.of("steam", "battlenet"), ticked(launchers.getOptions()));
    }

    @Test void anOffSectionOpensWithEveryLauncherTickedAndNoDefaults() {
        var state = FreebieDashboard.states(List.of()).get(FreebieSection.PLAYSTATION);
        String[] args = FreebieDashboard.sectionButton(guild(), state).getCustomId().split(":", -1);
        assertEquals("-", args[4]);
        assertEquals("-", args[5]);
        var labels = FreebieDashboardForms.sectionForm(args).orElseThrow().getComponents().stream().map(c -> (Label) c).toList();
        assertTrue(labels.get(0).getChild().asEntitySelectMenu().getDefaultValues().isEmpty());
        assertEquals(Set.of("playstation"), ticked(labels.get(2).getChild().asStringSelectMenu().getOptions()));
    }

    @Test void malformedSectionIdsAreRefused() {
        assertTrue(FreebieDashboardForms.sectionForm(new String[]{"freebie_dash", "s", GUILD, "z", "-", "-", "0"}).isEmpty());
        assertTrue(FreebieDashboardForms.sectionForm(new String[]{"freebie_dash", "s", GUILD, "m", "-", "-", "zz"}).isEmpty());
        assertTrue(FreebieDashboardForms.sectionForm(new String[]{"freebie_dash", "s", GUILD}).isEmpty());
        assertTrue(FreebieDashboardForms.sectionForm(new String[]{"freebie_dash", "s", GUILD, "m", "99999999999999999999", "-", "1"}).isEmpty());
    }

    @Test void theSectionReminderRidesInTheButtonAndDefaultsTheForm() {
        var state = FreebieDashboard.states(List.of(new Subscription(GUILD, CHANNEL, FreebieStore.STEAM, Optional.of(ROLE), 24),
                new Subscription(GUILD, CHANNEL, FreebieStore.EPIC, Optional.of(ROLE), 24))).get(FreebieSection.MAJOR_PC);
        assertEquals(24, state.reminder());
        String id = FreebieDashboard.sectionButton(guild(), state).getCustomId();
        assertTrue(id.length() <= 100, id.length() + " chars");
        String[] args = id.split(":", -1);
        assertEquals("24", args[7]);
        var labels = FreebieDashboardForms.sectionForm(args).orElseThrow().getComponents().stream().map(c -> (Label) c).toList();
        assertEquals(Set.of("24"), ticked(labels.get(3).getChild().asStringSelectMenu().getOptions()));
        assertEquals(List.of("0", "24", "6", "24p", "6p"), labels.get(3).getChild().asStringSelectMenu().getOptions().stream()
                .map(o -> o.getValue()).toList());

        var pinging = FreebieDashboard.states(List.of(new Subscription(GUILD, CHANNEL, FreebieStore.STEAM, Optional.of(ROLE), 6, true),
                new Subscription(GUILD, CHANNEL, FreebieStore.EPIC, Optional.of(ROLE), 6, true))).get(FreebieSection.MAJOR_PC);
        String[] pingArgs = FreebieDashboard.sectionButton(guild(), pinging).getCustomId().split(":", -1);
        assertEquals("6p", pingArgs[7]);
        var pingLabels = FreebieDashboardForms.sectionForm(pingArgs).orElseThrow().getComponents().stream().map(c -> (Label) c).toList();
        assertEquals(Set.of("6p"), ticked(pingLabels.get(3).getChild().asStringSelectMenu().getOptions()));
        var partly = FreebieDashboard.states(List.of(new Subscription(GUILD, CHANNEL, FreebieStore.STEAM, Optional.of(ROLE), 6, true),
                new Subscription(GUILD, CHANNEL, FreebieStore.EPIC, Optional.of(ROLE), 6, false))).get(FreebieSection.MAJOR_PC);
        assertEquals("6", partly.reminderChoice(), "the reminder pings only when the whole section asks for it");

        var mixed = FreebieDashboard.states(List.of(new Subscription(GUILD, CHANNEL, FreebieStore.STEAM, Optional.empty(), 24),
                new Subscription(GUILD, CHANNEL, FreebieStore.EPIC, Optional.empty(), 6))).get(FreebieSection.MAJOR_PC);
        assertEquals(0, mixed.reminder(), "a section that disagrees opens as off");
    }

    @Test void olderDashboardButtonsStillOpenAndUnknownRemindersAreRefused() {
        var legacy = FreebieDashboardForms.sectionForm(new String[]{"freebie_dash", "s", GUILD, "m", "-", "-", "1"}).orElseThrow();
        var labels = legacy.getComponents().stream().map(c -> (Label) c).toList();
        assertEquals(Set.of("0"), ticked(labels.get(3).getChild().asStringSelectMenu().getOptions()));
        assertTrue(FreebieDashboardForms.sectionForm(new String[]{"freebie_dash", "s", GUILD, "m", "-", "-", "1", "12"}).isEmpty());
        assertTrue(FreebieDashboardForms.sectionForm(new String[]{"freebie_dash", "s", GUILD, "m", "-", "-", "1", "x"}).isEmpty());
        assertTrue(FreebieDashboardForms.sectionForm(new String[]{"freebie_dash", "s", GUILD, "m", "-", "-", "1", "12p"}).isEmpty());
        assertEquals(24, FreebieDashboardForms.reminderHours("24p"));
        assertTrue(FreebieDashboardForms.reminderPing("24p"));
        assertFalse(FreebieDashboardForms.reminderPing("0p"), "no ping without a reminder");
        assertFalse(FreebieDashboardForms.reminderPing("24"));
    }

    @Test void launcherPingsKeepTheirOwnRolesThroughTheSectionForm() {
        String epicRole = "9223372036854775805";
        var saved = List.of(new Subscription(GUILD, CHANNEL, FreebieStore.EPIC, Optional.of(epicRole)),
                new Subscription(GUILD, CHANNEL, FreebieStore.STEAM, Optional.of(ROLE)));
        var state = FreebieDashboard.states(saved).get(FreebieSection.MAJOR_PC);
        assertTrue(state.mixedPings());
        String[] args = FreebieDashboard.sectionButton(guild(), state).getCustomId().split(":", -1);
        assertEquals(FreebieDashboard.MIXED, args[5]);
        var form = FreebieDashboardForms.sectionForm(args).orElseThrow();
        assertEquals(FreebieDashboard.SECTION_MODAL_PREFIX + ":" + GUILD + ":m:k", form.getId(), "empty role = keep the pings");
        assertTrue(((Label) form.getComponents().get(1)).getChild().asEntitySelectMenu().getDefaultValues().isEmpty());
        assertEquals(Map.of(FreebieStore.EPIC, Set.of(Optional.of(epicRole)), FreebieStore.STEAM, Set.of(Optional.of(ROLE))),
                FreebieDashboard.launcherPings(saved));
    }

    @Test void pingsViewOffersEveryEnabledLauncherAndOpensItsForm() {
        var guild = guild();
        var view = FreebieLauncherPings.view(guild, List.of(new Subscription(GUILD, CHANNEL, FreebieStore.EPIC, Optional.of(ROLE)),
                new Subscription(GUILD, CHANNEL, FreebieStore.STEAM, Optional.empty())), null);
        assertTrue(view.embed().getDescription().contains("**Epic Games Store** · <@&" + ROLE + ">"), view.embed().getDescription());
        assertTrue(view.embed().getDescription().contains("**Steam** · nobody"));
        var menu = view.rows().getFirst().getComponents().getFirst().asStringSelectMenu();
        assertEquals(FreebieDashboard.PING_SELECT_PREFIX + ":" + GUILD, menu.getCustomId());
        assertEquals(List.of("epic:" + ROLE, "steam:-"), menu.getOptions().stream().map(SelectOption::getValue).toList());

        var form = FreebieLauncherPings.form(GUILD, "epic:" + ROLE).orElseThrow();
        assertEquals(FreebieDashboard.PING_MODAL_PREFIX + ":" + GUILD + ":epic", form.getId());
        assertEquals(ROLE, ((Label) form.getComponents().getFirst()).getChild().asEntitySelectMenu().getDefaultValues().getFirst().getId());
        assertTrue(FreebieLauncherPings.form(GUILD, "nope:-").isEmpty());
        assertTrue(FreebieLauncherPings.form(GUILD, "epic").isEmpty());
        assertEquals(1, FreebieLauncherPings.view(guild, List.of(), null).rows().size(), "nothing on: just Back");
    }

    @Test void quickSetupAsksForEverythingInOneForm() {
        var form = FreebieDashboardForms.quickForm(GUILD);
        assertEquals(FreebieDashboard.QUICK_MODAL_PREFIX + ":" + GUILD, form.getId());
        var labels = form.getComponents().stream().map(c -> (Label) c).toList();
        assertEquals(4, labels.size());
        assertEquals(Set.of("m", "i"), ticked(labels.get(1).getChild().asStringSelectMenu().getOptions()), "every PC game by default");
        assertEquals(Set.of("y"), ticked(labels.get(3).getChild().asStringSelectMenu().getOptions()));
    }

    @Test void aNewServerSeesThreeChoicesWithOneClickFirst() {
        var guild = guild();
        var self = mock(net.dv8tion.jda.api.entities.SelfMember.class);
        when(guild.getSelfMember()).thenReturn(self);
        when(self.hasPermission(net.dv8tion.jda.api.Permission.MANAGE_ROLES, net.dv8tion.jda.api.Permission.MANAGE_CHANNEL)).thenReturn(true);
        var welcome = FreebieDashboard.dashboard(guild, List.of(), null);
        assertEquals(1, welcome.rows().size());
        var row = welcome.rows().getFirst().getButtons();
        assertEquals(List.of("Set Up Everything", "Use My Own Channel", "Choose Myself", "Help"), row.stream().map(b -> b.getLabel()).toList());
        assertEquals(FreebieDashboard.RUN_PREFIX + ":all:" + GUILD, row.getFirst().getCustomId());
        assertEquals(net.dv8tion.jda.api.components.buttons.ButtonStyle.SUCCESS, row.getFirst().getStyle());
        assertFalse(row.getFirst().isDisabled());
        assertTrue(welcome.embed().getDescription().contains("`#free-games`"));

        when(self.hasPermission(net.dv8tion.jda.api.Permission.MANAGE_ROLES, net.dv8tion.jda.api.Permission.MANAGE_CHANNEL)).thenReturn(false);
        var limited = FreebieDashboard.dashboard(guild, List.of(), null);
        assertTrue(limited.rows().getFirst().getButtons().getFirst().isDisabled(), "without Manage Roles and Channels it can't create anything");
        assertTrue(limited.embed().getDescription().contains("**Manage Roles** and **Manage Channels**"));
    }

    @Test void chooseMyselfLeadsWithUseMyOwnChannelAndHelp() {
        var guild = guild();
        when(guild.getSelfMember()).thenReturn(mock(net.dv8tion.jda.api.entities.SelfMember.class));
        var empty = FreebieDashboard.advanced(guild, List.of(), null);
        assertEquals(List.of(5, 1), empty.rows().subList(0, 2).stream().map(r -> r.getButtons().size()).toList(), "six sections: five buttons a row at most");
        var row = empty.rows().get(2).getButtons();
        assertEquals(List.of("Use My Own Channel", "Create Channels for Me", "Launcher Pings", "Post Role Picker", "Help"),
                row.stream().map(b -> b.getLabel()).toList());
        assertEquals(net.dv8tion.jda.api.components.buttons.ButtonStyle.PRIMARY, row.getFirst().getStyle());
        assertTrue(row.get(2).isDisabled(), "no launchers to ping yet");
        var guide = FreebieGuide.embed(Set.of(FreebieStore.EPIC)).getFields().stream().map(f -> f.getValue()).toList();
        assertTrue(String.join("\n", guide).contains("**Epic Games Store** games are posted as soon as they are found"), guide.toString());
    }

    @Test void masksRoundTripEverySubset() {
        for (FreebieSection section : FreebieSection.values())
            for (int mask = 0; mask < 1 << section.stores().size(); mask++)
                assertEquals(mask, FreebieDashboard.mask(section, FreebieDashboard.unmask(section, mask)));
    }

    @Test void autoSetupControlsCarryTheChosenSections() {
        var view = FreebieDashboard.autoSetup(GUILD, EnumSet.of(FreebieSection.MAJOR_PC, FreebieSection.PLAYSTATION));
        var buttons = view.rows().get(1).getComponents().stream().map(c -> c.asButton().getCustomId()).toList();
        assertEquals(FreebieDashboard.RUN_PREFIX + ":one:" + GUILD + ":ms", buttons.get(0));
        assertEquals(FreebieDashboard.RUN_PREFIX + ":split:" + GUILD + ":ms", buttons.get(1));
        var picker = view.rows().getFirst().getComponents().getFirst().asStringSelectMenu();
        assertEquals(Set.of("m", "s"), ticked(picker.getOptions()));
        for (var row : view.rows()) for (var c : row.getComponents())
            if (c instanceof net.dv8tion.jda.api.components.attribute.ICustomId custom) assertTrue(custom.getCustomId().length() <= 100);
    }

    @Test void onlyRolesThatGrantNothingCanBeSelfAssigned() {
        long everyonePerms = Permission.getRaw(Permission.VIEW_CHANNEL, Permission.MESSAGE_SEND);
        var guild = mock(Guild.class);
        var publicRole = mock(Role.class);
        when(publicRole.getPermissionsRaw()).thenReturn(everyonePerms);
        when(guild.getPublicRole()).thenReturn(publicRole);
        var gatedChannel = mock(TextChannel.class);
        when(guild.getChannels(true)).thenReturn(List.of(gatedChannel));
        var self = mock(Member.class);

        var safe = role(guild, self, 0L);
        var likeEveryone = role(guild, self, everyonePerms); // roles made in Discord's UI carry the defaults
        var moderator = role(guild, self, Permission.MESSAGE_MANAGE.getRawValue());
        // No permissions of its own, but it opens a private channel: a verification gate must never be self-service.
        var gate = role(guild, self, 0L);
        var override = mock(PermissionOverride.class);
        when(override.getAllowedRaw()).thenReturn(Permission.VIEW_CHANNEL.getRawValue());
        when(gatedChannel.getPermissionOverride(gate)).thenReturn(override);
        var aboveBot = role(guild, self, 0L);
        when(self.canInteract(aboveBot)).thenReturn(false);
        var everyone = role(guild, self, 0L);
        when(everyone.isPublicRole()).thenReturn(true);

        assertTrue(FreebieServerSetup.selfAssignable(safe, self));
        assertTrue(FreebieServerSetup.selfAssignable(likeEveryone, self));
        assertFalse(FreebieServerSetup.selfAssignable(moderator, self));
        assertFalse(FreebieServerSetup.selfAssignable(gate, self));
        assertFalse(FreebieServerSetup.selfAssignable(aboveBot, self));
        assertFalse(FreebieServerSetup.selfAssignable(everyone, self));
    }

    private static Role role(Guild guild, Member self, long permissions) {
        var role = mock(Role.class);
        when(role.getGuild()).thenReturn(guild);
        when(role.getPermissionsRaw()).thenReturn(permissions);
        when(self.canInteract(role)).thenReturn(true);
        return role;
    }

    @Test void autoSetupCountsChannelsBeforeCreatingAnything() {
        var saved = List.of(new Subscription(GUILD, "9223372036854775804", FreebieStore.EPIC, Optional.empty()),
                new Subscription(GUILD, "9223372036854775805", FreebieStore.PLAYSTATION, Optional.empty()),
                new Subscription(GUILD, "9223372036854775806", FreebieStore.ANDROID, Optional.empty()));
        var pcAndConsole = EnumSet.of(FreebieSection.MAJOR_PC, FreebieSection.PLAYSTATION);
        // Their current channels are replaced; mobile's is kept.
        assertEquals(3, FreebieAutoSetup.channelsAfterAutoSetup(saved, pcAndConsole, true));
        assertEquals(2, FreebieAutoSetup.channelsAfterAutoSetup(saved, pcAndConsole, false));
        assertEquals(6, FreebieAutoSetup.channelsAfterAutoSetup(List.of(), EnumSet.allOf(FreebieSection.class), true));
    }

    @Test void rolePickerNeverPingsAndMergesSharedRoles() {
        var shared = mock(Role.class);
        when(shared.getId()).thenReturn(ROLE);
        var roles = new EnumMap<FreebieSection, Role>(FreebieSection.class);
        for (FreebieSection section : FreebieSection.values()) roles.put(section, shared);
        try (var panel = FreebieServerSetup.sectionRolePanel(roles)) {
            assertTrue(panel.getMentionedRoles().isEmpty());
            assertFalse(panel.getAllowedMentions().contains(Message.MentionType.ROLE));
            // The panel is a card: each role's button sits beside it.
            var buttons = net.dv8tion.jda.api.components.tree.MessageComponentTree.of(panel.getComponents())
                    .findAll(net.dv8tion.jda.api.components.buttons.Button.class);
            assertEquals(1, buttons.size());
            assertEquals(FreebieServerSetup.ROLE_PREFIX + ":" + ROLE, buttons.getFirst().getCustomId());
            assertEquals("All free games", buttons.getFirst().getLabel());
        }
        assertTrue(FreebieServerSetup.isPingRole(ROLE, List.of(new Subscription(GUILD, CHANNEL, FreebieStore.EPIC, Optional.of(ROLE)))));
        assertFalse(FreebieServerSetup.isPingRole(ROLE, List.of(new Subscription(GUILD, CHANNEL, FreebieStore.EPIC, Optional.empty()))));
    }

    private static Set<String> ticked(List<SelectOption> options) {
        Set<String> values = new HashSet<>();
        for (var option : options) if (option.isDefault()) values.add(option.getValue());
        return values;
    }
}
