package org.bunnys.bunnynexus.timers;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.interactions.commands.build.CommandData;
import net.dv8tion.jda.api.requests.restaction.CommandListUpdateAction;
import net.dv8tion.jda.api.requests.restaction.interactions.MessageEditCallbackAction;
import net.dv8tion.jda.api.requests.restaction.interactions.ReplyCallbackAction;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import org.bunnys.bunnynexus.botapi.CommandList;
import org.bunnys.commands.Timer;
import org.bunnys.handler.BunnyHub;
import org.bunnys.handler.commands.CommandGate;
import org.bunnys.handler.commands.CommandRegistry;
import org.bunnys.handler.commands.context.AccessContext;
import org.bunnys.handler.router.buttons.ButtonRouter;
import org.bunnys.handler.router.modals.ModalRouter;
import org.junit.jupiter.api.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** The study timers: developers, in a test server, on every path. */
class TimerPrivateTest {
    static final String DEV = "400000000000000001", MEMBER = "400000000000000002", TEST = "123456789012345678", ELSEWHERE = "123456789012345679";
    final BunnyHub hub = mock(BunnyHub.class);

    CommandRegistry registry(List<String> developers, List<String> servers) {
        var registry = new CommandRegistry(hub, developers, servers);
        registry.registerCommand(new Timer(null));
        when(hub.getCommandRegistry()).thenReturn(registry);
        return registry;
    }

    @BeforeEach void load() {
        ButtonRouter.loadButtons("org.bunnys.buttons");
        ModalRouter.loadModals("org.bunnys.modals");
    }

    @AfterEach void clear() { ButtonRouter.clear(); ModalRouter.clear(); }

    boolean mayRun(CommandRegistry registry, String user, String server) {
        var u = mock(User.class);
        when(u.getId()).thenReturn(user);
        Guild guild = null;
        if (server != null) {
            guild = mock(Guild.class);
            when(guild.getId()).thenReturn(server);
        }
        var command = new Timer(null);
        var access = new AccessContext.Snapshot(u, mock(Member.class), guild, null);
        // Commands and autocomplete share this check; a mention can't reach the command at all.
        boolean all = command.getSubcommands().values().stream().allMatch(s -> CommandGate.checkAccess(access, registry, command, s) == null);
        boolean any = command.getSubcommands().values().stream().anyMatch(s -> CommandGate.checkAccess(access, registry, command, s) == null);
        assertEquals(all, any, "every subcommand alike");
        return all;
    }

    @Test void theCommandIsForDevelopersInATestServer() {
        assertFalse(new Timer(null).isMentionEnabled());
        var registry = registry(List.of(DEV), List.of(TEST));
        assertTrue(mayRun(registry, DEV, TEST));
        assertFalse(mayRun(registry, DEV, ELSEWHERE));
        assertFalse(mayRun(registry, DEV, null), "not in a DM");
        assertFalse(mayRun(registry, MEMBER, TEST));
        assertFalse(mayRun(registry, MEMBER, ELSEWHERE));
    }

    @Test void withoutIdsNobodyGetsIn() {
        assertFalse(mayRun(registry(List.of(), List.of(TEST)), DEV, TEST));
        assertFalse(mayRun(registry(List.of(DEV), List.of()), DEV, TEST));
        assertFalse(CommandGate.developerInTestServer(registry(List.of(DEV), List.of(TEST)), DEV, null));
    }

    @Test void itIsRegisteredOnlyInTheTestServerAndTheGlobalListReplacesOldOnes() {
        var registry = registry(List.of(DEV), List.of(TEST));
        JDA jda = mock(JDA.class);
        Guild guild = mock(Guild.class);
        var global = mock(CommandListUpdateAction.class, RETURNS_SELF);
        var local = mock(CommandListUpdateAction.class, RETURNS_SELF);
        when(jda.updateCommands()).thenReturn(global);
        when(jda.getGuildById(TEST)).thenReturn(guild);
        when(guild.updateCommands()).thenReturn(local);
        registry.deployCommands(jda);
        verify(global).addCommands(argThat((Collection<? extends CommandData> c) -> c.isEmpty()));
        verify(local).addCommands(argThat((Collection<? extends CommandData> c) -> c.size() == 1 && c.iterator().next().getName().equals("timer")));
    }

    @Test void thePublicCommandListDoesNotNameIt() {
        assertEquals(List.of(), CommandList.from(registry(List.of(DEV), List.of(TEST))));
    }

    static final List<String> BUTTONS = List.of("session:start:%s", "session:pause:%s", "session:resume:%s", "session:stats:%s", "session:end:%s",
            "gpa:next:menu", "session_long:keep:%s:1", "session_long:fix:%s:1:1:1", "session_long:cancel:%s:1", "semester_end_btn:confirm:%s:1",
            "semester_end_btn:cancel:%s");
    static final List<String> FORMS = List.of("semester_end_modal:%s:1:1", "session_long_time:%s:1");

    boolean clicked(String id, String user, String server) {
        clearInvocations(hub);
        var event = mock(ButtonInteractionEvent.class, RETURNS_DEEP_STUBS);
        when(event.getComponentId()).thenReturn(id.formatted(user));
        when(event.getUser().getId()).thenReturn(user);
        guild(server, g -> when(event.getGuild()).thenReturn(g));
        var refusal = mock(ReplyCallbackAction.class, RETURNS_SELF);
        when(event.reply(any(MessageCreateData.class))).thenReturn(refusal);
        var edit = mock(MessageEditCallbackAction.class);
        doAnswer(call -> {
            call.<java.util.function.Consumer<Object>>getArgument(0).accept(null);
            return null;
        }).when(edit).queue(any(), any());
        when(event.deferEdit()).thenReturn(edit);
        ButtonRouter.handle(hub, event);
        boolean ran = mockingDetails(hub).getInvocations().stream().anyMatch(i -> i.getMethod().getName().equals("executeForUser"));
        if (!ran) verify(refusal).setEphemeral(true);
        return ran;
    }

    boolean submitted(String id, String user, String server) {
        clearInvocations(hub);
        var event = mock(ModalInteractionEvent.class, RETURNS_DEEP_STUBS);
        when(event.getModalId()).thenReturn(id.formatted(user));
        when(event.getUser().getId()).thenReturn(user);
        guild(server, g -> when(event.getGuild()).thenReturn(g));
        var refusal = mock(ReplyCallbackAction.class, RETURNS_SELF);
        when(event.reply(any(MessageCreateData.class))).thenReturn(refusal);
        var edit = mock(MessageEditCallbackAction.class);
        doAnswer(call -> {
            call.<java.util.function.Consumer<Object>>getArgument(0).accept(null);
            return null;
        }).when(edit).queue(any(), any());
        when(event.deferEdit()).thenReturn(edit);
        ModalRouter.handle(hub, event);
        return mockingDetails(hub).getInvocations().stream().anyMatch(i -> i.getMethod().getName().equals("executeForUser"));
    }

    void guild(String server, java.util.function.Consumer<Guild> use) {
        if (server == null) { use.accept(null); return; }
        Guild g = mock(Guild.class);
        when(g.getId()).thenReturn(server);
        use.accept(g);
    }

    @Test void oldButtonsAndFormsAreRefusedToEveryoneElse() {
        // One developer per control, so a click cooldown can't be mistaken for the refusal.
        var developers = new ArrayList<>(List.of(DEV));
        for (int i = 0; i < BUTTONS.size(); i++) developers.add("45000000000000000" + i);
        registry(developers, List.of(TEST));
        for (String id : BUTTONS) {
            assertTrue(clicked(id, developers.get(1 + BUTTONS.indexOf(id)), TEST), id);
            assertFalse(clicked(id, MEMBER, TEST), id + ", their own session");
            assertFalse(clicked(id, MEMBER, ELSEWHERE), id);
            assertFalse(clicked(id, MEMBER, null), id + " in a DM");
            assertFalse(clicked(id, DEV, ELSEWHERE), id);
            assertFalse(clicked(id, DEV, null), id);
        }
        for (String id : FORMS) {
            assertTrue(submitted(id, DEV, TEST), id);
            for (String server : Arrays.asList(TEST, ELSEWHERE, null)) assertFalse(submitted(id, MEMBER, server), id);
            assertFalse(submitted(id, DEV, ELSEWHERE), id);
            assertFalse(submitted(id, DEV, null), id);
        }
        registry(List.of(), List.of());
        for (String id : BUTTONS) assertFalse(clicked(id, DEV, TEST), id + " without ids");
        for (String id : FORMS) assertFalse(submitted(id, DEV, TEST), id + " without ids");
    }

    @Test void everyOtherButtonStaysPublic() {
        registry(List.of(DEV), List.of(TEST));
        assertTrue(clicked("help:go:%s:o:a", MEMBER, ELSEWHERE));
    }
}
