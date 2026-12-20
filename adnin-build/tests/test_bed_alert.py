"""Exercise the compiled BedAlert script and Minecraft adapters with offline entities and local chat counters."""
import argparse
import os
import tempfile
from pathlib import Path

import test_anticheat_adapter as entities
import test_party_queue_adapter as sidebar

DRIVER = """
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.entity.player.EntityPlayer;
final class BedAlertCheck {
    static int checks;
    static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        AdninBedAlert script=new AdninBedAlert();
        script.onLoad();
        check(script.modules.sliders.size()==2, "B4 registered two sliders");
        check(script.modules.sliders.get(1).step==0.5, "half-second cooldown survives registration");
        script.mc=new Minecraft();
        script.mc.thePlayer=new EntityPlayerSP(UUID.randomUUID(),null,"Self");
        script.mc.thePlayer.display="§cSelf";
        script.mc.theWorld=new net.minecraft.client.multiplayer.WorldClient();
        script.mc.connection=new net.minecraft.client.network.NetHandlerPlayClient();
        AdninBedAlertApi.Entity local=script.client.getPlayer();
        EntityPlayer other=new EntityPlayer(UUID.randomUUID(),null,"Other");
        other.display="§9Other";
        script.mc.theWorld.playerEntities.add(script.mc.thePlayer);
        script.mc.theWorld.playerEntities.add(other);
        script.onEnable();
        script.gameDetected=true;
        script.homeBedCenter=new AdninBedAlertApi.Vec3(0,0,0);
        other.posX=20;
        long now=4000L;
        script.updateThreatAlerts(local,script.world.getPlayerEntities(),now);
        check(script.mc.thePlayer.messages==1 && script.mc.thePlayer.reports==0,"private alert by default");
        check(script.mc.thePlayer.lastMessage.contains("§9Blue §8· §e20 m"),"team and distance colors");
        script.updateThreatAlerts(local,script.world.getPlayerEntities(),now+2999);
        check(script.mc.thePlayer.messages==1,"per-player cooldown");
        AdninGui4.bedAlertPartyOutput=true;
        script.updateThreatAlerts(local,script.world.getPlayerEntities(),now+3000);
        check(script.mc.thePlayer.messages==2 && script.mc.thePlayer.reports==1 &&
              "/pc >>Bed INC! (20m) Blue".equals(script.mc.thePlayer.lastReport),"opt-in plain party alert");
        other.posX=31;
        script.updateThreatAlerts(local,script.world.getPlayerEntities(),now+3001);
        script.updateThreatAlerts(local,script.world.getPlayerEntities(),now+3100);
        check(script.mc.thePlayer.messages==3 && script.mc.thePlayer.reports==2 &&
              "/pc Bed Saved".equals(script.mc.thePlayer.lastReport) &&
              script.mc.thePlayer.lastMessage.contains("§aBed is safe"),"wave exit once");
        AdninGui4.bedAlertPartyOutput=false;
        other.posX=10;
        other.display="§cOther";
        script.updateThreatAlerts(local,script.world.getPlayerEntities(),now+7000);
        check(script.mc.thePlayer.messages==3,"own color excluded");
        other.display="§7Other";
        script.updateThreatAlerts(local,script.world.getPlayerEntities(),now+8000);
        check(script.mc.thePlayer.messages==3,"gray spectator excluded");
        script.mc.thePlayer.display="Self";
        for (char code : "012345689abcdef".toCharArray()) {
            String color = script.minecraftColorName(String.valueOf(code));
            other.display="§a[VIP] §"+code+"Other";
            script.lastAlertTimes.clear();
            script.updateThreatAlerts(local,script.world.getPlayerEntities(),now+9000);
            check(script.mc.thePlayer.lastMessage.contains("§"+code+color+" §8· §e10 m"),"rank does not mask team "+code);
        }
        check(script.mc.thePlayer.reports==2,"turning party output off affects future messages instantly");
        AdninLanguage.setLanguage("zh_CN");
        other.display="§bOther";
        script.lastAlertTimes.clear();
        script.updateThreatAlerts(local,script.world.getPlayerEntities(),now+10000);
        check(script.mc.thePlayer.lastMessage.contains("§b青队 §8· §e10 m"),"translated local team name retains color");
        AdninLanguage.setLanguage("en");
        script.alertingArmed=true;
        script.homeBedFirst=new AdninBedAlertApi.Vec3(-1,50,9);
        script.homeBedSecond=new AdninBedAlertApi.Vec3(-1,50,10);
        script.onPacketReceived(new AdninBedAlertApi.S23(new net.minecraft.util.BlockPos(-1,50,9),AdninBedAlertApi.Block.OTHER));
        check(script.stoppedForDestroyedBed && !script.alertingArmed,"home block removal disarms");
        script.onDisable();
        check(!script.gameDetected && script.homeBedCenter==null && script.lastAlertTimes.isEmpty(),"disable clears state");
        net.minecraft.scoreboard.Scoreboard board=script.mc.theWorld.getScoreboard();
        board.set("Starting in 5","Players: 4/8");
        script.onPreUpdate();
        check(!script.gameDetected,"waiting room does not arm");
        board.set("R Red: 1","B Blue: 1","Diamond II");
        script.world.sidebar=null;
        script.onPreUpdate();
        check(script.gameDetected && script.bedCandidateCenters.size()==1 && !script.alertingArmed,
              "start signal and bounded scan find a paired bed before arming");
        check(script.mc.theWorld.terrainReads<600,"first tick limits block reads");
        script.gameStartedAt-=4000;
        script.onPreUpdate();
        check(script.alertingArmed && script.homeBedCenter!=null,"arm after grace period");
        script.mc.theWorld.loaded=false;
        script.onPreUpdate();
        check(!script.stoppedForDestroyedBed,"unloaded chunk does not destroy the home bed");
        script.onChat("Your bed has been destroyed",0);
        check(script.stoppedForDestroyedBed,"destroy chat disarms");
        script.onWorldJoin(local);
        check(!script.gameDetected && script.ignoredPlayerKeys.isEmpty(),"world switch clears match state");
        System.out.println(checks+" BedAlert checks passed; chat was captured by the local fixture.");
    }
}
"""

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jdk',required=True,type=Path)
    parser.add_argument('--classes',required=True,type=Path)
    args=parser.parse_args()
    classes=args.classes.resolve()
    fixtures={k:v for k,v in entities.FIXTURES.items() if k.startswith(('net/', 'com/'))}
    pos='net/minecraft/util/BlockPos.java'
    fixtures[pos]=fixtures[pos].replace('public int getY()', 'public int getX(){return (int)x;} public int getZ(){return (int)z;} public int getY()')
    fixtures[pos]=fixtures[pos].replace('private final double x,y,z;',
        'private final double x,y,z; public BlockPos(int x,int y,int z){this((double)x,y,z);}')
    fixtures.update({k:v for k,v in sidebar.FIXTURES.items() if '/scoreboard/' in k})
    fixtures['AdninReplay.java']=sidebar.FIXTURES['AdninReplay.java']
    mc='net/minecraft/client/Minecraft.java'
    fixtures[mc]=fixtures[mc].replace('public boolean clientThread',
        'public net.minecraft.client.gui.GuiIngame ingameGUI; public boolean clientThread')
    fixtures['net/minecraft/client/gui/GuiIngame.java']='package net.minecraft.client.gui; public class GuiIngame {}'
    world='net/minecraft/client/multiplayer/WorldClient.java'
    start=fixtures[world].index('    public boolean isBlockLoaded')
    fixtures[world]=fixtures[world][:start]+'''
        public boolean loaded=true;
        public final java.util.List<net.minecraft.tileentity.TileEntity> loadedTileEntityList=new java.util.ArrayList<>();
        final net.minecraft.scoreboard.Scoreboard board=new net.minecraft.scoreboard.Scoreboard();
        public net.minecraft.scoreboard.Scoreboard getScoreboard(){return board;}
        public boolean isBlockLoaded(net.minecraft.util.BlockPos pos){return loaded;}
        public net.minecraft.block.state.IBlockState getBlockState(net.minecraft.util.BlockPos pos){
            terrainReads++;
            int x=pos.getX(),y=pos.getY(),z=pos.getZ();
            boolean bed=(x==-20 || x==-19) && z==-20 && y==0;
            return () -> bed ? new net.minecraft.block.Block() : new net.minecraft.block.BlockAir();
        }
    }'''
    block='net/minecraft/block/Block.java'
    fixtures[block]=fixtures[block].replace('public class Block {','public class Block { public static int getIdFromBlock(Block b){return b instanceof BlockAir ? 0 : 26;}')
    fixtures['AdninGui4.java']='class AdninGui4 { static boolean bedAlert=true,bedAlertPartyOutput; static int bedAlertRange=30,bedAlertCooldownHalfSeconds=6; }'
    fixtures['AdninGameModules.java']='class AdninGameModules { static boolean isStopped(){return false;} }'
    fixtures['BedAlertCheck.java']=DRIVER
    cp=os.pathsep.join([str(classes),(classes/'runtime-classpath.txt').read_text(encoding='utf8').strip()])
    with tempfile.TemporaryDirectory(prefix='adnin-bedalert-') as temp:
        work=Path(temp)
        sources=[]
        for name, source in fixtures.items():
            path=work/name
            path.parent.mkdir(parents=True,exist_ok=True)
            path.write_text(source,encoding='utf8')
            sources.append(path)
        output=work/'classes'
        common=entities.common
        common.compile_sources(common.find_java(args.jdk,'javac'),sources,cp,output,work/'args.txt')
        print(common.run([common.find_java(args.jdk,'java'),'-Xverify:all','-cp',str(output)+os.pathsep+cp,
                          'BedAlertCheck'],'BedAlert offline test'))

if __name__=='__main__':
    main()
