import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.network.play.server.S02PacketChat;
import net.minecraft.network.play.server.S23PacketBlockChange;
import net.minecraft.util.BlockPos;

/** Only normalized server signals cross the network/client thread boundary. */
final class AdninBedAlertHost {
    private static volatile AdninBedAlertHost active;
    final Object level, network;
    final AdninBedAlert script = new AdninBedAlert();
    private int pending;
    private AdninBedAlertApi.Vec3 first, second;
    private AdninBedAlertApi.S23 removed;
    private static final int START = 1, DESTROYED = 2;

    private AdninBedAlertHost(Minecraft mc) {
        level=mc.theWorld;
        network=mc.getNetHandler().getNetworkManager();
        script.mc=mc;
        script.onLoad();
        script.onEnable();
    }

    static void tick(Minecraft mc) {
        if (!AdninGui4.bedAlert || mc.thePlayer==null || mc.theWorld==null ||
                mc.getNetHandler()==null || AdninReplay.isReplay()) {
            stop();
            return;
        }
        AdninBedAlertHost host=active;
        if (host==null || host.level!=mc.theWorld || host.network!=mc.getNetHandler().getNetworkManager()) {
            stop();
            active=host=new AdninBedAlertHost(mc);
        }
        host.update();
    }

    static void stop() {
        AdninBedAlertHost host=active;
        active=null;
        if (host!=null) host.script.onDisable();
    }

    static void observe(Object level,Object network,Object packet) {
        AdninBedAlertHost host=active;
        if (host==null || host.level!=level || host.network!=network) return;
        if (packet instanceof S23PacketBlockChange) {
            S23PacketBlockChange change=(S23PacketBlockChange)packet;
            host.block(change);
        } else if (packet instanceof S02PacketChat) {
            S02PacketChat message=(S02PacketChat)packet;
            if (message.getType()!=2 && message.getChatComponent()!=null)
                host.chat(message.getChatComponent().getUnformattedText());
        }
    }

    // Keep only match-level signals and the last relevant home block update.
    private synchronized void chat(String text) {
        if (text==null) return;
        if (text.contains("Protect your bed and destroy the enemy beds")) {
            pending=START;
            first=second=null;
            removed=null;
        } else {
            String lower=text.toLowerCase(Locale.ROOT);
            if (lower.contains("your bed was destroyed") || lower.contains("your bed has been destroyed"))
                pending|=DESTROYED;
        }
    }
    private synchronized void block(S23PacketBlockChange change) {
        if (first==null || second==null) return;
        BlockPos pos=change.getBlockPosition();
        if (matches(pos,first) || matches(pos,second)) {
            AdninBedAlertApi.Block block=AdninBedAlertApi.Block.from(change.getBlockState().getBlock());
            if (block!=AdninBedAlertApi.Block.BED) removed=new AdninBedAlertApi.S23(pos,block);
        }
    }
    private static boolean matches(BlockPos pos,AdninBedAlertApi.Vec3 p) {
        return pos!=null && pos.getX()==p.x && pos.getY()==p.y && pos.getZ()==p.z;
    }
    private void update() {
        int events;
        AdninBedAlertApi.S23 block;
        synchronized (this) {
            events=pending; pending=0;
            block=removed; removed=null;
        }
        script.world.sidebar=null;
        if ((events & START)!=0) script.onChat("Protect your bed and destroy the enemy beds",0);
        if ((events & DESTROYED)!=0) script.onChat("Your bed was destroyed",0);
        if (block!=null) script.onPacketReceived(block);
        script.onPreUpdate();
        synchronized (this) {
            first=script.alertingArmed ? script.homeBedFirst : null;
            second=script.alertingArmed ? script.homeBedSecond : null;
        }
    }
}
