import com.mojang.authlib.GameProfile;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatStyle;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;

/** Offline presentation/queue checks. Never calls tick, sends chat, or opens settings. */
public final class AdninFeaturePresentationTest {
    private static int checks;
    private static final String NAME = "UnitPlayer";
    private static final String UUID4 = "12345678-1234-4234-8234-123456789abc";
    private static final long NOW = 1000000L;

    public static void main(String[] args) throws Exception {
        check(!field("initialized").getBoolean(null), "Fixture starts without integration initialization");
        check(field("settingsPath").get(null) == null, "Fixture has no settings path");
        playerColors();
        teamPriority();
        urchinMessages();
        skinMessages();
        urchinErrorThrottle();
        tabTagTypes();
        overlayNamesAndLabels();
        check(!field("initialized").getBoolean(null), "Presentation never starts feature integration");
        check(field("settingsPath").get(null) == null, "Presentation never reads or writes personal settings");
        check(field("world").get(null) == null, "Presentation never initializes a game world");
        check(field("apiCompleted").getLong(null) == 0, "Presentation performs no API work");
        System.out.println("AdninFeaturePresentationTest: " + checks
                + " checks passed; roster colors, team priority, tag and Skin Denicker presentation; no game, network, settings or sends");
    }

    private static void skinMessages() {
        String message = AdninFeatures.formattedSkinMessage("UnitNick", "\u00a76[VIP] \u00a7bUnitNick", "RealPlayer");
        eq("Skin Denicker UnitNick → RealPlayer", plain(message), "Skin denick keeps both verified identities");
        wordColor(message, "Skin Denicker", '6', "Skin label is gold");
        wordColor(message, "UnitNick", 'b', "Skin nick follows its actual nametag color");
        wordColor(message, "RealPlayer", 'b', "Resolved Skin name inherits the visible nick color");
        neutralSeparators(message, '→');
        check(message.endsWith("\u00a7r"), "Skin success resets its trailing name color");
        String numeric = AdninFeatures.formattedSkinMessage("12345", "\u00a7c[VIP]\u00a7r 12345", "RealPlayer");
        wordColor(numeric, "12345", 'f', "Numeric Skin nickname obeys its explicit reset color");
        wordColor(numeric, "RealPlayer", 'f', "Reset-white nickname passes white to Skin owner");
        check(numeric.endsWith("\u00a7r"), "Numeric Skin nickname cannot leak formatting");
        eq("/pc Skin Denicker UnitNick → RealPlayer", AdninFeatures.partyCommands(message).get(0),
                "Skin output uses the same plain party formatting");
        eq("", AdninFeatures.formattedSkinMessage("Bad Name", null, "RealPlayer"), "Invalid Skin nick cannot inject text");
        eq("", AdninFeatures.formattedSkinMessage("UnitNick", null, "Bad Name"), "Invalid resolved Skin name cannot inject text");
        AdninFeatures.setGameActive(false);
        check(!AdninFeatures.skinResolved("UnitNick", "RealPlayer"), "Out-of-game Skin result cannot consume later presentation");
    }

    @SuppressWarnings("unchecked")
    private static void overlayNamesAndLabels() throws Exception {
        Method player = AdninFeatures.class.getDeclaredMethod("overlayPlayer", String.class);
        player.setAccessible(true);
        Set<String> present = (Set<String>) field("present").get(null);
        Map<String, String> labels = (Map<String, String>) field("tagLabels").get(null);
        AdninUrchinCache cache = (AdninUrchinCache) field("urchinCache").get(null);
        Method apply = AdninFeatures.class.getDeclaredMethod("applyUrchinContent"); apply.setAccessible(true);
        try {
            present.add("xiaoshu_sky2026"); present.add("12345"); present.add("unitplayer");
            eq("xiaoshu_sky2026", (String) player.invoke(null, "\u00a7b[MVP+] \u00a7aXiaoShu_SKY2026"),
                    "Overlay matches the complete colored Replay name");
            eq("12345", (String) player.invoke(null, "\u00a7e12345"), "Numeric roster names remain supported");
            check(player.invoke(null, "XUnitPlayerX") == null, "Larger name tokens cannot become another player's row");
            check(player.invoke(null, "XiaoShu_SKY202") == null, "Truncated names cannot become the full player's row");
            eq("unitplayer", (String) player.invoke(null, "[12345] UnitPlayer"), "Last complete roster token remains the displayed name");
            present.clear();
            cache.beginMatch(100L, java.util.Collections.singletonMap("UnitPlayer", NAME), NOW);
            cache.complete(100L, NAME, Arrays.asList("confirmed_cheater: reason", "legit_sniper", "legit_sniper"), true, NOW);
            apply.invoke(null);
            eq("Confirmed, LS", plain(labels.get("unitplayer")), "Urchin abbreviations are prepared when content changes");
            cache.clearMatch(); apply.invoke(null);
            check(labels.isEmpty(), "An empty visible snapshot releases prior Urchin labels");
        } finally {
            present.clear(); cache.clear(); labels.clear();
            ((Map<?, ?>) field("tags").get(null)).clear();
        }
    }

    private static void playerColors() {
        nameColor(NAME, "\u00a76[MVP++] \u00a7b" + NAME + "\u00a7c [TEAM]", repeat('b', 10), "Name color excludes rank and suffix");
        nameColor(NAME, "\u00a7cU\u00a79ni\u00a7atPlayer", "c99aaaaaaa", "Individual name color changes are preserved");
        nameColor(NAME, "\u00a76[RANK]\u00a7r Unit\u00a7aPlayer", "ffffaaaaaa", "Reset before name restores white");
        nameColor(NAME, "\u00a7C\u00a7lU\u00a7mn\u00a7oit\u00a7kPlayer", repeat('c', 10), "Styles are discarded without changing color");
        nameColor(NAME, "\u00a7aunitplayer", repeat('a', 10), "Case-insensitive lookup preserves original roster spelling");
        nameColor(NAME, "\u00a7c[UnitPlayer] \u00a7bUnitPlayer", repeat('b', 10), "Last exact token is the actual name");
        for (String formatted : new String[]{null, "", NAME, "\u00a7aOtherPlayer", "\u00a7aXUnitPlayerX", "\u00a7aUnitPlayer_", "\u00a7a_UnitPlayer"}) {
            eq("\u00a7f" + NAME + "\u00a7r", AdninFeatures.coloredPlayerName(NAME, formatted), "Missing exact colored token falls back to white");
        }
        nameColor("a_9", "\u00a72a_9", "222", "Valid short underscore name");
        nameColor("AbCdEfGhIjKlMn_9", "\u00a7eAbCdEfGhIjKlMn_9", repeat('e', 16), "Sixteen-character name is valid");
        for (String invalid : new String[]{null, "", "ABCDEFGHIJKLMNOPQ", "Bad Name", "Bad-Name", "/command", "\u00a7cName", "\u73a9\u5bb6"}) {
            eq("", AdninFeatures.coloredPlayerName(invalid, "\u00a7cUnitPlayer"), "Invalid names cannot inject formatted text");
        }
    }

    private static void teamPriority() throws Exception {
        Method method = AdninFeatures.class.getDeclaredMethod("playerNametag", NetworkPlayerInfo.class, String.class);
        method.setAccessible(true);
        Scoreboard scoreboard = new Scoreboard();
        ScorePlayerTeam team = new ScorePlayerTeam(scoreboard, "fixture");
        IChatComponent tab = new ChatComponentText(NAME).setChatStyle(new ChatStyle().setColor(EnumChatFormatting.BLUE));
        team.setNamePrefix("\u00a7c[RED] ");
        team.setNameSuffix("\u00a7e [TAIL]");
        String actual = (String) method.invoke(null, new FixturePlayer(team, tab), NAME);
        renderedName(NAME, actual, repeat('c', 10), "Explicit world-team color takes priority over alternate Tab color");
        team.setNamePrefix("\u00a7r");
        renderedName(NAME, (String) method.invoke(null, new FixturePlayer(team, tab), NAME), repeat('f', 10), "Explicit team reset takes priority");
        team.setNamePrefix("[TEAM] ");
        team.setNameSuffix("");
        renderedName(NAME, (String) method.invoke(null, new FixturePlayer(team, tab), NAME), repeat('9', 10), "Unspecified team color falls back to Tab style");
        renderedName(NAME, (String) method.invoke(null, new FixturePlayer(null, tab), NAME), repeat('9', 10), "Missing team uses formatted component");
        renderedName(NAME, (String) method.invoke(null, new FixturePlayer(null, null), NAME), repeat('f', 10), "Missing team and Tab use neutral roster name");
        IChatComponent ranked = new ChatComponentText("[VIP] ").setChatStyle(new ChatStyle().setColor(EnumChatFormatting.GOLD));
        ranked.appendSibling(new ChatComponentText(NAME).setChatStyle(new ChatStyle().setColor(EnumChatFormatting.AQUA)));
        renderedName(NAME, (String) method.invoke(null, new FixturePlayer(null, ranked), NAME), repeat('b', 10), "Nested component applies name color rather than rank color");
    }

    private static void urchinMessages() {
        List<String> values = new ArrayList<String>(Arrays.asList("confirmed_cheater: First reason", "legit_sniper: Second reason", "possible_sniper: Third reason", "sniper: Fourth reason", "blatant_cheater: Fifth reason", "closet_cheater: Sixth reason", "information: Final reason"));
        List<String> original = new ArrayList<String>(values);
        String message = AdninFeatures.formattedUrchinMessage(NAME, "\u00a76[RANK] \u00a7b" + NAME, values);
        check(message.startsWith("[Urchin] "), "Prefix stays plain for local() to color once");
        eq("[Urchin] UnitPlayer: Confirmed: First reason | LS: Second reason | PS: Third reason | sniper: Fourth reason | blatant_cheater: Fifth reason | closet_cheater: Sixth reason | information: Final reason",
                plain(message), "Full reasons survive type-label presentation");
        wordColor(message, NAME, 'b', "Roster name retains its actual nametag color");
        tagLabelAndReason(message, "Confirmed", "First reason", '5');
        tagLabelAndReason(message, "LS", "Second reason", 'c');
        tagLabelAndReason(message, "PS", "Third reason", 'c');
        tagLabelAndReason(message, "sniper", "Fourth reason", 'c');
        tagLabelAndReason(message, "blatant_cheater", "Fifth reason", '6');
        tagLabelAndReason(message, "closet_cheater", "Sixth reason", '6');
        tagLabelAndReason(message, "information", "Final reason", '7');
        for (String value : values) check(message.contains(AdninMetrics.coloredTagText(value)), "Every complete colored tag segment is included");
        neutralSeparators(message, '|');
        check(message.endsWith("\u00a7r"), "Final tag resets color");
        check(values.equals(original), "Presentation never rewrites cached tag data");
        List<String> defaultCommands = AdninFeatures.partyCommands(message);
        check(defaultCommands.size() == 1, "The complete Urchin announcement fits one 256-unit party command");
        eq("/pc " + plain(message), defaultCommands.get(0), "Urchin provider prefix and every reason survive default output");
        for (int limit : new int[]{100,256}) {
            StringBuilder sent = new StringBuilder();
            for (String command : AdninFeatures.partyCommands(message,limit)) {
                check(command.startsWith("/pc ") && command.length() <= limit && command.indexOf('\u00a7') < 0,
                        "Party commands stay plain and bounded by the selected transport");
                sent.append(command.substring(4));
            }
            eq(plain(message), sent.toString(), "Party splitting retains every visible Urchin reason at either cap");
        }
        eq("", AdninFeatures.formattedUrchinMessage("Bad Name", "\u00a7cBad Name", values), "Invalid name cannot produce an Urchin announcement");
    }

    private static void urchinErrorThrottle() throws Exception {
        Method method = AdninFeatures.class.getDeclaredMethod("urchinErrorForChat", String.class, long.class);
        method.setAccessible(true);
        Field throttle = field("nextError");
        long previous = throttle.getLong(null);
        try {
            throttle.setLong(null, 0);
            for (String code : new String[]{null, "", "player-not-found"}) {
                eq("", (String) method.invoke(null, code, NOW), "Missing and 404 errors are silent");
                check(throttle.getLong(null) == 0, "Silent error cannot consume visible-error throttle");
            }
            String auth = (String) method.invoke(null, "authentication-failed", NOW);
            check(!auth.isEmpty() && plain(auth).contains("401"), "Authentication error remains visible immediately after 404");
            wordColor(auth, plain(auth).substring("[Urchin] ".length()), 'c', "Entire authentication error body and retry advice are red");
            check(auth.endsWith("\u00a7r"), "Urchin error body ends with reset");
            check(throttle.getLong(null) == NOW + 60000, "Only a visible error starts the sixty-second throttle");
            eq("", (String) method.invoke(null, "authentication-failed", NOW + 59999), "Repeated visible errors are throttled");
            eq("", (String) method.invoke(null, "player-not-found", NOW + 100000), "A later 404 remains silent");
            check(throttle.getLong(null) == NOW + 60000, "A later 404 does not extend throttle");
            check(!((String) method.invoke(null, "authentication-failed", NOW + 60000)).isEmpty(), "Visible error is allowed at the exact sixty-second boundary");
            Method local = AdninFeatures.class.getDeclaredMethod("local", String.class, Minecraft.class);
            local.setAccessible(true);
            local.invoke(null, (Object) null, null);
            local.invoke(null, "", null);
            check(true, "Empty and null local messages are safely ignored");
        } finally {
            throttle.setLong(null, previous);
        }
    }

    private static void tabTagTypes() throws Exception {
        Method method = AdninFeatures.class.getDeclaredMethod("tagTypes", List.class);
        method.setAccessible(true);
        List<String> tags = Arrays.asList("confirmed_cheater: First", "confirmed_cheater: Second", "legit_sniper: Third", "possible_sniper: Fourth", "legit_sniper: Fifth");
        String actual = (String) method.invoke(null, tags);
        eq("Confirmed, LS, PS", plain(actual), "Tab tags deduplicate types independently of their reasons");
        wordColor(actual, "Confirmed", '5', "Confirmed label keeps its own color");
        wordColor(actual, "LS", 'c', "LS label keeps its own color");
        wordColor(actual, "PS", 'c', "PS label keeps its own color");
        for (String type : new String[]{"confirmed_cheater", "legit_sniper", "possible_sniper"}) {
            String expected = AdninMetrics.coloredTagAbbreviation(type);
            check(actual.contains(expected) && actual.indexOf(expected) == actual.lastIndexOf(expected), "Every abbreviation has one color and reset");
        }
        neutralSeparators(actual, ',');
        check(!actual.contains("First") && !actual.contains("Second"), "Tab excludes full tag reasons");
    }

    private static final class FixturePlayer extends NetworkPlayerInfo {
        private final ScorePlayerTeam team;
        private final IChatComponent display;
        FixturePlayer(ScorePlayerTeam team, IChatComponent display) {
            super(new GameProfile(UUID.fromString(UUID4), NAME));
            this.team = team; this.display = display;
        }
        @Override public ScorePlayerTeam getPlayerTeam() { return team; }
        @Override public IChatComponent getDisplayName() { return display; }
    }

    private static Field field(String name) throws Exception { Field value = AdninFeatures.class.getDeclaredField(name); value.setAccessible(true); return value; }
    private static void nameColor(String name, String formatted, String colors, String why) { renderedName(name, AdninFeatures.coloredPlayerName(name, formatted), colors, why); }
    private static void renderedName(String name, String text, String colors, String why) {
        eq(name, plain(text), why + ": only the roster name is visible");
        eq(colors, colorSequence(text), why + ": character colors match");
        check(text.endsWith("\u00a7r") && !text.matches("(?s).*[\\u00a7][k-oK-O].*"), why + ": reset and no unrelated styles");
    }
    private static void wordColor(String text, String word, char color, String why) {
        int start = plain(text).indexOf(word);
        check(start >= 0, why + ": visible text exists");
        eq(repeat(color, word.length()), colorSequence(text).substring(start, start + word.length()), why);
    }
    private static void tagLabelAndReason(String text, String label, String reason, char color) {
        wordColor(text, label, color, "Tag label has its assigned color");
        wordColor(text, ": " + reason, 'f', "Tag colon and entire reason are white without preceding-label color bleed");
    }
    private static void neutralSeparators(String text, char separator) {
        String visible = plain(text), colors = colorSequence(text);
        for (int i = 0; i < visible.length(); i++) if (visible.charAt(i) == separator)
            check(colors.charAt(i) == '7' || colors.charAt(i) == 'f', "Separators stay neutral instead of inheriting tag/name colors");
    }
    private static String colorSequence(String text) {
        StringBuilder result = new StringBuilder(); char color = 'f';
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\u00a7' && i + 1 < text.length()) {
                char code = Character.toLowerCase(text.charAt(++i));
                if ("0123456789abcdef".indexOf(code) >= 0) color = code;
                else if (code == 'r') color = 'f';
            } else result.append(color);
        }
        return result.toString();
    }
    private static String plain(String text) { return text.replaceAll("(?i)\\u00a7[0-9a-fk-or]", ""); }
    private static String repeat(char value, int count) { char[] text = new char[count]; Arrays.fill(text, value); return new String(text); }
    private static void eq(String expected, String actual, String why) { check(expected.equals(actual), why); }
    private static void check(boolean condition, String why) { checks++; if (!condition) throw new AssertionError(why); }
}
