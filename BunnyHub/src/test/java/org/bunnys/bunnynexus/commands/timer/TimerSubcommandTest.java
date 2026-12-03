package org.bunnys.bunnynexus.commands.timer;

import net.dv8tion.jda.api.entities.User;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.requests.restaction.WebhookMessageEditAction;
import org.bunnys.handler.commands.context.SlashContext;
import org.bunnys.handler.utils.InteractionErrors;
import org.bunnys.utils.AppDesign;
import org.junit.jupiter.api.Test;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TimerSubcommandTest {
    static final class Probe extends TimerSubcommand {
        final Supplier<RuntimeException> failure;
        Probe(Supplier<RuntimeException> failure) { this.failure = failure; setName("probe"); setDescription("probe"); }
        @Override void run(SlashCommandInteractionEvent event, String userId) { throw failure.get(); }
    }

    final SlashCommandInteractionEvent event = mock(SlashCommandInteractionEvent.class);
    final org.bunnys.handler.BunnyHub hub = mock(org.bunnys.handler.BunnyHub.class);
    final InteractionHook hook = mock(InteractionHook.class);

    TimerSubcommandTest() {
        var user = mock(User.class);
        when(user.getId()).thenReturn("123");
        var guild = mock(net.dv8tion.jda.api.entities.Guild.class);
        when(guild.getId()).thenReturn("123456789012345678");
        when(event.getGuild()).thenReturn(guild);
        when(hub.getCommandRegistry()).thenReturn(new org.bunnys.handler.commands.CommandRegistry(hub, java.util.List.of("123"), java.util.List.of("123456789012345678")));
        when(event.getUser()).thenReturn(user);
        when(event.getHook()).thenReturn(hook);
        doReturn(mock(WebhookMessageEditAction.class)).when(hook).editOriginal(anyString());
    }

    @Test void authoredFailuresAreShownPrivatelyAsErrorEmbeds() {
        var context = spy(new SlashContext(event));
        doNothing().when(context).replyTransient(any());
        new Probe(() -> new InteractionErrors.StateFailure("No active semester found.")).execute(hub, context);
        verify(context).replyTransient(argThat(embed -> AppDesign.ColorCodes.ERROR_RED.equals(embed.getColor())
                && embed.getDescription().contains("No active semester found.")));
        verify(hook, never()).editOriginal(anyString());
    }

    @Test void nobodyElseGetsPastTheSubcommandItself() {
        when(hub.getCommandRegistry()).thenReturn(new org.bunnys.handler.commands.CommandRegistry(hub, java.util.List.of(), java.util.List.of("123456789012345678")));
        var context = spy(new SlashContext(event));
        doNothing().when(context).replyTransient(any());
        new Probe(() -> new IllegalStateException("ran")).execute(hub, context);
        verify(context).replyTransient(any());
    }

    @Test void unexpectedFailuresReachTheHandlerToBeLoggedInsteadOfBeingSwallowed() {
        var probe = new Probe(() -> new IllegalStateException("state should be: open"));
        assertThrows(IllegalStateException.class, () -> probe.execute(hub, new SlashContext(event)));
        verify(hook, never()).editOriginal(anyString());
    }
}
