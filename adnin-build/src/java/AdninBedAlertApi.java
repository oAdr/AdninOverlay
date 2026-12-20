import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.logging.Logger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngame;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.scoreboard.Score;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.util.BlockPos;
import net.minecraft.util.ChatComponentText;

/** BedAlert's bound subset of OpenB4 ScriptDefaults and Hypixel.sidebar, revision 6f27edc.
 * The host calls the compiled script on the Minecraft thread. There is no runtime compiler. */
abstract class AdninBedAlertApi {
    static final Logger LOG = Logger.getLogger("AdOverlay.BedAlert");
    Minecraft mc;
    final Client client = new Client();
    final World world = new World();
    final Modules modules = new Modules();
    final Util util = new Util();
    String getScriptName() { return "BedAlert"; }

    final class Client {
        Entity getPlayer() { return mc.thePlayer == null ? null : new Entity(mc.thePlayer); }
        long time() { return System.currentTimeMillis(); }
        void log(String message) { LOG.fine(message); }
        void report(String localText, String partyText) {
            if (mc.thePlayer == null || !AdninGui4.bedAlert || AdninGameModules.isStopped()) return;
            mc.thePlayer.addChatMessage(new ChatComponentText("§8[§bBedAlert§8] §r" + localText + "§r"));
            if (AdninGui4.bedAlertPartyOutput) mc.thePlayer.sendChatMessage("/pc " + partyText);
        }
    }
    static final class Slider {
        final String name;
        final double initial, min, max, step;
        Slider(String name, double initial, double min, double max, double step) {
            this.name=name; this.initial=initial; this.min=min; this.max=max; this.step=step;
        }
    }
    static final class Modules {
        final List<Slider> sliders = new ArrayList<Slider>(2);
        void registerSlider(String name, String unit, double initial, double min, double max, double step) {
            sliders.add(new Slider(name, initial, min, max, step));
        }
        String description;
        void registerDescription(String value) { description=value; }
        double getSlider(String script, String name) {
            if ("Alert range".equals(name)) return AdninGui4.bedAlertRange;
            if ("Alert cooldown".equals(name)) return AdninGui4.bedAlertCooldownHalfSeconds * 0.5;
            throw new IllegalArgumentException(name);
        }
        // OpenB4 returns null until BedAura / BedWars has supplied a position.
        // Those optional modules are absent here. The script scans loaded beds itself.
        Vec3 getBedAuraPosition() { return null; }
        Vec3 getWhitelistedBedPos() { return null; }
    }
    static final class Util {
        double round(double value, int places) {
            double scale = Math.pow(10, places);
            return Math.round(value * scale) / scale;
        }
        String strip(String text) {
            return net.minecraft.util.EnumChatFormatting.getTextWithoutFormattingCodes(text);
        }
    }
    static final class Vec3 {
        final double x, y, z;
        Vec3(double x, double y, double z) { this.x=x; this.y=y; this.z=z; }
        Vec3(BlockPos pos) { this(pos.getX(), pos.getY(), pos.getZ()); }
        Vec3 floor() { return new Vec3(Math.floor(x), Math.floor(y), Math.floor(z)); }
        Vec3 offset(double dx, double dy, double dz) { return new Vec3(x+dx, y+dy, z+dz); }
        double distanceToSq(Vec3 p) {
            double dx=x-p.x, dy=y-p.y, dz=z-p.z;
            return dx*dx + dy*dy + dz*dz;
        }
        @Override public boolean equals(Object o) {
            if (!(o instanceof Vec3)) return false;
            Vec3 p=(Vec3)o;
            return x==p.x && y==p.y && z==p.z;
        }
        @Override public int hashCode() { return Objects.hash(x+0.0, y+0.0, z+0.0); }
    }
    final class Entity {
        final EntityPlayer player;
        final boolean isUser;
        Entity(EntityPlayer player) { this.player=player; isUser=player==mc.thePlayer; }
        String getName() { return player.getName(); }
        String getUUID() { return player.getUniqueID().toString(); }
        String getDisplayName() { return player.getDisplayName().getFormattedText(); }
        Vec3 getPosition() { return new Vec3(player.posX,player.posY,player.posZ); }
        boolean isDead() { return player.isDead || !player.isEntityAlive(); }
        NetworkPlayer getNetworkPlayer() {
            NetworkPlayerInfo info = mc.getNetHandler().getPlayerInfo(player.getUniqueID());
            return info==null ? null : new NetworkPlayer(info);
        }
    }
    static final class NetworkPlayer {
        final NetworkPlayerInfo info;
        NetworkPlayer(NetworkPlayerInfo info) { this.info=info; }
        String getName() { return info.getGameProfile().getName(); }
        String getDisplayName() { return ScorePlayerTeam.formatPlayerName(info.getPlayerTeam(),getName()); }
    }
    // BedAlert only needs bed identity. Avoid constructing a string and wrapper for each scanned block.
    static final class Block {
        static final Block BED=new Block("bed"), OTHER=new Block("");
        final String name, type;
        private Block(String name) { this.name=name; this.type=name; }
        static Block from(net.minecraft.block.Block value) {
            return net.minecraft.block.Block.getIdFromBlock(value)==26 ? BED : OTHER;
        }
    }
    static final class TileEntity {
        final net.minecraft.tileentity.TileEntity tile;
        TileEntity(net.minecraft.tileentity.TileEntity tile) { this.tile=tile; }
        Vec3 getPosition() { return new Vec3(tile.getPos()); }
    }
    static class SPacket { }
    static final class S23 extends SPacket {
        final Vec3 position;
        final Block block;
        S23(BlockPos pos, Block block) { position=new Vec3(pos); this.block=block; }
    }
    final class World {
        List<String> sidebar;
        boolean exists() { return mc.theWorld!=null; }
        List<Entity> getPlayerEntities() {
            List<Entity> players=new ArrayList<Entity>(mc.theWorld.playerEntities.size());
            for (EntityPlayer p : mc.theWorld.playerEntities) if (p!=null) players.add(new Entity(p));
            return players;
        }
        List<TileEntity> getTileEntities() {
            List<TileEntity> result=new ArrayList<TileEntity>(mc.theWorld.loadedTileEntityList.size());
            for (net.minecraft.tileentity.TileEntity tile : mc.theWorld.loadedTileEntityList)
                if (tile!=null) result.add(new TileEntity(tile));
            return result;
        }
        Block getBlockAt(Vec3 p) { return getBlockAt((int)Math.floor(p.x),(int)Math.floor(p.y),(int)Math.floor(p.z)); }
        Block getBlockAt(int x, int y, int z) {
            BlockPos pos=new BlockPos(x,y,z);
            return mc.theWorld.isBlockLoaded(pos) ? Block.from(mc.theWorld.getBlockState(pos).getBlock()) : null;
        }
        String getMode() {
            // BedAlert uses the visible scoreboard for every other B4 mode, including BEDWARS_GAME_BED.
            List<String> lines=getScoreboard();
            return lines.size()>8 && "BED WARS".equals(util.strip(lines.get(0))) &&
                util.strip(lines.get(8)).startsWith("Mode") ? "BEDWARS_PREGAME" : "UNKNOWN";
        }
        String getTitleText() { return Title.read(mc.ingameGUI); }
        List<String> getScoreboard() {
            if (sidebar!=null) return sidebar;
            Scoreboard board=mc.theWorld.getScoreboard();
            ScoreObjective obj=AdninReplay.sidebar(board,mc.thePlayer.getName());
            if (obj==null) return sidebar=Collections.emptyList();
            ArrayList<Score> scores=new ArrayList<Score>(board.getSortedScores(obj));
            List<String> lines=new ArrayList<String>(16);
            lines.add(obj.getDisplayName());
            for (int i=scores.size()-1; i>=0 && lines.size()<16; i--) {
                Score score=scores.get(i);
                if (score==null) continue;
                String name=score.getPlayerName();
                if (name!=null && !name.startsWith("#"))
                    lines.add(ScorePlayerTeam.formatPlayerName(board.getPlayersTeam(name),name));
            }
            return sidebar=lines;
        }
    }
    private static final class Title {
        static final Field TIMER=field(int.class,"titlesTimer","field_175195_w","w");
        static final Field TEXT=field(String.class,"displayedTitle","field_175201_x","x");
        static Field field(Class<?> type,String... names) {
            for (String name:names) {
                try {
                    Field field=GuiIngame.class.getDeclaredField(name);
                    if (field.getType()==type) { field.setAccessible(true); return field; }
                } catch (ReflectiveOperationException | SecurityException unavailable) { }
            }
            return null;
        }
        static String read(GuiIngame gui) {
            if (gui!=null && TIMER!=null && TEXT!=null) {
                try { if (TIMER.getInt(gui)>0) return (String)TEXT.get(gui); }
                catch (IllegalAccessException unavailable) { }
            }
            return "";
        }
    }
}
