package org.bunnys.bunnynexus.settings;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 3, step 1: every Discord entry point that changes settings goes through the shared services. Each class's
 * compiled code must call the shared method, and must no longer carry its own copy of the check (no direct
 * {@code MANAGE_SERVER} test, no call to the removed validators).
 */
class EntryPointsTest {
    static String classFile(String className) throws IOException {
        try (InputStream in = EntryPointsTest.class.getResourceAsStream("/" + className.replace('.', '/') + ".class")) {
            assertNotNull(in, className + " not found");
            return new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
    }

    @ParameterizedTest(name = "{0} → {1}.{2}")
    @CsvSource({
            "org.bunnys.modals.FreebieSectionModal,            GuildFreebieSettings, saveSection",
            "org.bunnys.modals.FreebieQuickModal,              GuildFreebieSettings, saveSection",
            "org.bunnys.bunnynexus.commands.freebies.FreebieConnectCommand, GuildFreebieSettings, saveSection",
            "org.bunnys.modals.FreebiePingModal,               GuildFreebieSettings, setLauncherPing",
            "org.bunnys.modals.DealBoardModal,                 DealBoardSettings,    save",
            "org.bunnys.modals.DealBoardModal,                 DealBoardSettings,    turnOff",
            "org.bunnys.buttons.FreebieDashboardActions,       GuildFreebieSettings, autoSetup",
            "org.bunnys.buttons.FreebieDashboardActions,       GuildFreebieSettings, setUpEverything",
            "org.bunnys.buttons.FreebieDashboardActions,       GuildFreebieSettings, postRolePicker",
            "org.bunnys.buttons.FreebieDashboardActions,       DealBoardSettings,    autoSetup",
            "org.bunnys.buttons.FreebieDashboardActions,       GuildFreebieSettings, canManage",
            "org.bunnys.buttons.FreebieDashboardButtons,       GuildFreebieSettings, canManage",
            "org.bunnys.buttons.FreebieCatchUpButtons,         GuildFreebieSettings, canManage",
            "org.bunnys.selects.FreebiePingSelect,             GuildFreebieSettings, canManage",
            "org.bunnys.selects.FreebieAutoSetupSelect,        GuildFreebieSettings, canManage",
            "org.bunnys.buttons.FreebieDmConfirmButtons,       DmSettings,           subscribe",
            "org.bunnys.buttons.FreebieDmToggle,               DmSettings,           offText",
            "org.bunnys.buttons.FreebieDmToggle,               DmSettings,           subscribe",
            "org.bunnys.bunnynexus.commands.freebies.FreebieAutoSetup, GuildFreebieSettings, destinationProblem",
            "org.bunnys.bunnynexus.freebies.FreebieDeliveryAdmin, GuildFreebieSettings, destinationProblem"
    })
    void goesThroughTheSharedService(String entryPoint, String service, String method) throws IOException {
        String code = classFile(entryPoint);
        assertTrue(code.contains("org/bunnys/bunnynexus/settings/" + service), entryPoint + " does not use " + service);
        assertTrue(code.contains(method), entryPoint + " does not call " + service + "." + method);
    }

    @ParameterizedTest(name = "{0} has no copy of its own")
    @CsvSource({"org.bunnys.modals.FreebieSectionModal", "org.bunnys.modals.FreebieQuickModal", "org.bunnys.modals.FreebiePingModal",
            "org.bunnys.modals.DealBoardModal", "org.bunnys.buttons.FreebieDashboardActions", "org.bunnys.buttons.FreebieCatchUpButtons",
            "org.bunnys.bunnynexus.commands.freebies.FreebieConnectCommand"})
    void keepsNoCopyOfTheRules(String entryPoint) throws IOException {
        String code = classFile(entryPoint);
        for (String old : List.of("MANAGE_SERVER", "MESSAGE_MENTION_EVERYONE", "setStoreRole", "setBoard", "clearSection"))
            assertFalse(code.contains(old), entryPoint + " still does " + old + " itself");
    }
}
