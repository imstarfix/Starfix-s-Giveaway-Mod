package com.starfix.giveaway.mc;

import com.starfix.giveaway.chat.ChatSource;
import com.starfix.giveaway.chat.TwitchChat;
import com.starfix.giveaway.chat.YouTubeChat;
import com.starfix.giveaway.core.Entries;
import com.starfix.giveaway.core.Game;
import com.starfix.giveaway.core.Games;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.Random;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Identifier;

public class GiveawayMod implements ClientModInitializer {
    static final Entries ENTRIES = new Entries();
    static final Properties SETTINGS = new Properties();
    static long deadline;
    static boolean open;
    static ChatSource twitch, youtube;
    private static boolean openMenu;

    @Override
    public void onInitializeClient() {
        load();
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
            dispatcher.register(ClientCommandManager.literal("gw").executes(c -> {
                openMenu = true; // opened on the next tick, after the chat screen has closed
                return 1;
            })));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (openMenu) {
                openMenu = false;
                client.setScreen(new MenuScreen());
            }
            if (open && System.currentTimeMillis() >= deadline) draw(client);
        });
        HudElementRegistry.addLast(Identifier.of("starfix_giveaway", "panel"), (context, tick) -> panel(context));
    }

    static String setting(String key, String fallback) {
        return SETTINGS.getProperty(key, fallback);
    }

    static int number(String key, int fallback) {
        try {
            return Integer.parseInt(setting(key, "").trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("starfix-giveaway.properties");
    }

    private static void load() {
        try (Reader r = Files.newBufferedReader(file())) {
            SETTINGS.load(r);
        } catch (IOException ignored) {
            // first launch
        }
    }

    static void save() {
        try (Writer w = Files.newBufferedWriter(file())) {
            SETTINGS.store(w, "Starfix's Giveaway Mod");
        } catch (IOException e) {
            System.err.println("Could not save giveaway settings: " + e.getMessage());
        }
    }

    static void openEntries() {
        stopChats();
        ENTRIES.clear();
        open = true;
        deadline = System.currentTimeMillis() + Math.max(10, number("seconds", 60)) * 1000L;
        MinecraftClient client = MinecraftClient.getInstance();
        ChatSource.Listener listener = (viewer, name, text) -> client.execute(() -> {
            if (open) ENTRIES.chat(viewer, name, text, System.currentTimeMillis());
        });
        if (!setting("twitch", "").isBlank()) {
            twitch = new TwitchChat(setting("twitch", ""), listener);
            twitch.start();
        }
        if (!setting("youtube", "").isBlank()) {
            youtube = new YouTubeChat(setting("youtube", ""), listener);
            youtube.start();
        }
    }

    static void stopChats() {
        if (twitch != null) twitch.stop();
        if (youtube != null) youtube.stop();
        twitch = youtube = null;
    }

    static void cancel() {
        open = false;
        stopChats();
        ENTRIES.clear();
    }

    /** Closes entries and plays the game. Running it again with the same players is a reroll. */
    static void draw(MinecraftClient client) {
        open = false;
        stopChats();
        List<String> names = ENTRIES.names();
        if (names.isEmpty()) {
            if (client.player != null) {
                client.player.sendMessage(net.minecraft.text.Text.literal("[Giveaway] Nobody joined."), false);
            }
            return;
        }
        Game game = Games.create(number("game", 0), names, new Random());
        client.setScreen(new GameScreen(game, setting("prize", "")));
    }

    private static void panel(DrawContext g) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!open || client.currentScreen instanceof GameScreen) return;
        var font = client.textRenderer;
        long now = System.currentTimeMillis();
        long left = Math.max(0, (deadline - now + 999) / 1000);
        List<Entries.Entry> list = ENTRIES.list();
        int shown = Math.min(6, list.size());

        g.fill(4, 4, 174, 76 + shown * 10, 0xC0101018);
        g.drawTextWithShadow(font, "GIVEAWAY", 8, 8, 0xFF55DDFF);
        String count = String.valueOf(list.size());
        g.drawTextWithShadow(font, count, 170 - font.getWidth(count), 8, 0xFFAAAAAA);
        g.getMatrices().pushMatrix();
        g.getMatrices().translate(8, 20);
        g.getMatrices().scale(2, 2);
        g.drawTextWithShadow(font, left / 60 + ":" + String.format("%02d", left % 60), 0, 0, 0xFFFFFFFF);
        g.getMatrices().popMatrix();
        g.drawTextWithShadow(font, "Type in chat", 68, 20, 0xFFCCCCCC);
        g.drawTextWithShadow(font, "!join <username>", 68, 30, 0xFF55DDFF);
        g.drawTextWithShadow(font, "Prize: " + setting("prize", ""), 8, 42, 0xFFFFDD55);
        g.drawTextWithShadow(font, "Game: " + Games.NAMES[gameId()], 8, 52, 0xFFFFFFFF);
        double total = Math.max(10, number("seconds", 60)) * 1000.0;
        g.fill(8, 63, 170, 65, 0xFF333344);
        g.fill(8, 63, 8 + (int) (162 * Math.max(0, deadline - now) / total), 65, 0xFF55DDFF);
        for (int i = 0; i < shown; i++) {
            Entries.Entry e = list.get(list.size() - 1 - i);
            long ago = (now - e.at()) / 1000;
            String age = ago < 3 ? "now" : ago < 60 ? ago + "s" : ago / 60 + "m";
            g.drawTextWithShadow(font, e.name(), 8, 70 + i * 10, 0xFFFFFFFF);
            g.drawTextWithShadow(font, age, 170 - font.getWidth(age), 70 + i * 10, 0xFF888888);
        }
        if (list.size() > shown) {
            String more = "+" + (list.size() - shown) + " more";
            g.drawTextWithShadow(font, more, 170 - font.getWidth(more), 70 + shown * 10, 0xFF888888);
        }
    }

    static int gameId() {
        int id = number("game", 0);
        return id >= 0 && id < Games.NAMES.length ? id : 0;
    }
}
