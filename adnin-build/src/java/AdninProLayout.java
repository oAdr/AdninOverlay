import java.util.ArrayList;
import java.util.List;
import java.lang.reflect.Field;

/** Native layout corresponding to Pro's ConfigPanel sections; no browser dependency. */
final class AdninProLayout {
    static final int TOGGLE=0, INPUT=1, SLIDER=2, CHOICE=3, ACTION=4, CAPTION=5, GROUP=6, COLUMN=7;
    static final class Item {
        final int kind;
        final String key,label;
        int x,y,w,h,min,max,inputId,index=-1;
        String gate="",unit="";
        boolean inverse,secret;
        String[] values,labels;
        Field field;
        final AdninGui4.GlassSpring motion=new AdninGui4.GlassSpring();
        final AdninGlassTabs tabs;
        String formatSlider(int position) {
            if ("bedAlertCooldownHalfSeconds".equals(key))
                return (position / 2) + (position % 2 == 0 ? "" : ".5") + unit;
            return position + unit;
        }
        Item(int kind,String key,String label,int x,int y,int w,int h) {
            this.kind=kind;this.key=key;this.label=label;this.x=x;this.y=y;this.w=w;this.h=h;
            tabs=kind==CHOICE?new AdninGlassTabs(false):null;
            if (!key.isEmpty() && !key.startsWith("ui.") && !key.startsWith("column.") && kind!=ACTION) {
                try { field=(key.startsWith("anticheat.")?AdninAnticheat.class:AdninGui4.class)
                    .getField(key.startsWith("anticheat.")?key.substring(10):key); }
                catch (ReflectiveOperationException invalid) { throw new IllegalArgumentException(key,invalid); }
            }
        }
    }
    static final class Card {
        final String title; final int y; int h;
        Card(String title,int y){this.title=title;this.y=y;}
    }
    final List<Item> items=new ArrayList<Item>();
    final List<Card> cards=new ArrayList<Card>();
    final int width;
    final String mode;
    int cursor=0,height;
    Card current;
    AdninProLayout(int page,int width,String mode) {
        this.width=width;this.mode=mode;
        switch(page) {
        case 0:
            card("API Keys");
            input("api_hypixel","Hypixel API Key",1,true); input("api_seraph","Seraph API Key",2,true);
            input("api_aurora","Vega API Key",3,true); input("api_urchin","Urchin API Key",8,true);
            toggle("vegaProxy","Vega Proxy","");caption("Use proxy statistics without a Hypixel key");
            add(CAPTION,"ui.statsProvider","",18,cursor,width-36,24);cursor+=30;
            card("Interface");slider("ui.scalePercent","UI Scale",10,140,"%","");
            slider("ui.glassBlurPercent","Background Blur",0,100,"%","");
            slider("ui.glassTransparencyPercent","Glass Transparency",0,100,"%","");
            choice("ui.language","Language",new String[]{"en","zh_CN","zh_TW"},new String[]{"English","简体中文","繁體中文"},"");
            card("Load out");caption("Stops AdOverlay. Minecraft stays open.");action("unload","Load out","");break;
        case 1:
            card("Anticheat");toggle("anticheat.enabled","Enabled","");toggle("anticheat.flagSound","Flag Sound","anticheat.enabled");
            card("Checks");grid("anticheat.enabled",3,"anticheat.autoBlock","Autoblock","anticheat.noFall","NoFall",
                "anticheat.noSlow","NoSlow","anticheat.scaffold","Scaffold","anticheat.legitScaffold","Legit Scaffold");
            card("Alerts");grid("anticheat.enabled",3,"anticheat.ignoreTeammates","Ignore teammates",
                "anticheat.atlasOnly","Only Atlas suspect","anticheat.autoReport","Auto report");
            slider("anticheat.intervalSeconds","Flag interval",0,60,"s","anticheat.enabled");
            input("anticheat.ignoredPlayers","Ignored players (comma separated)",10,false);break;
        case 2:
            card("Utils");grid("",3,"autoWho","AutoWho","partyDetector","Party Detector","numberDenicker","Number Denicker",
                "autoGL","Auto GL","fastBuy","Fast Buy","coloredHitboxes","Colored Hitboxes","dragonHitboxes","Dragon Hitbox",
                "arrowDistance","Shot Distance","bedDisconnectTimer","Bed DC Timer","tradeIndicator","Trade Indicator");
            slider("hitboxThickness","Thickness",1,10,"px","coloredHitboxes");input("gl_message","GL Message",4,false);
            card("Resource Timer");toggle("overlayResourceHeader","Enabled","");
            grid("overlayResourceHeader",3,"overlayResourceDiamonds","Diamonds","overlayResourceEmeralds","Emeralds");
            choice("overlayResourceLocation","Display",new String[]{"tab","scoreboard"},new String[]{"Tab","Scoreboard"},"overlayResourceHeader");
            card("Sounds");toggle("clientSideSounds","Client Side Sounds","");
            card("Bed Wars Shop Layout");toggle("quickbuyProfileCopier","Shop Layout Copier","");
            input("quickbuyProfilePlayer","Target player",11,false);action("loadShop","Load Layout","quickbuyProfileCopier");break;
        case 3:
            card("Overlay");toggle("tabOverlay","Enabled","");
            slider("overlayOpacity","Glass Transparency",0,100,"%","").inverse=true;
            slider("overlayTabScale","Tab Scale",65,135,"%","");slider("overlayTabBlur","Tab Blur",0,100,"%","");
            choice("overlayGamemodeEdit","Columns",new String[]{"bedwars","skywars","duel","bedwarsduels"},
                new String[]{"Bedwars","SkyWars","Duel","BW Duels"},"");
            card("Columns");
            String[] ids=AdninGui4.proColumnIds(mode), labels=AdninGui4.proColumnLabels(mode);
            for(int i=0;i<ids.length;i++) {
                Item item=add(COLUMN,"column."+ids[i],labels[i],12,cursor,width-24,28);item.index=i;cursor+=34;
            }break;
        case 4:
            card("Chat Overlay");toggle("chatOverlay","In Chat","");
            grid("",3,"compactBlacklist","Compact Bl","ignoreTeammates","Show teammates");
            items.get(items.size()-1).inverse=true;
            card("Party Chat Output");grid("",3,"chatOutput","Output: Player Data","chatOutputDenick","Output: Nick / Denick",
                "chatOutputAnticheat","Output: Anticheat");
            add(GROUP,"","",12,cursor,width-24,1);cursor+=12;
            toggle("chatOutputTags","Output: Seraph / Urchin Tags","");
            add(GROUP,"","Tag Output Filters",24,cursor,width-36,56);cursor+=18;
            int cell=(width-68)/2;
            add(TOGGLE,"chatOutputTagsSelf","Include Self",36,cursor,cell,30).gate="chatOutputTags";
            add(TOGGLE,"chatOutputTagsTeammates","Include Teammates",44+cell,cursor,cell,30).gate="chatOutputTags";cursor+=38;
            card("Thresholds");input("chatOverlayMinStars","Bedwars Min Stars",5,false);
            input("chatOverlayMinFkdr","Bedwars Min FKDR",6,false);input("chatOverlayMinSwKdr","SkyWars Min KDR",7,false);break;
        case 5:
            card("Session");toggle("sessionStats","Enabled","");
            grid("sessionStats",3,"sessionStatsGame","Game Stats","sessionStatsFinalKills","Final Kills","sessionStatsBeds","Beds",
                "sessionStatsKills","Kills","sessionStatsWins","Wins","sessionStatsWinstreak","Winstreak",
                "sessionStatsSlumberTickets","Slumber Tickets","sessionStatsSessionGames","Session Games");
            card("Display");grid("sessionStats",3,"sessionStatsGameTime","Game Time","sessionStatsAvgTime","Avg Time",
                "sessionStatsSessionTime","Session Time","sessionStatsTextShadow","Text Shadow");
            slider("sessionStatsBgOpacity","BG Opacity",0,255,"","sessionStats");
            slider("sessionStatsScale","Scale",50,150,"%","sessionStats");action("resetSession","Reset Session","");break;
        case 6:
            card("Experimental");toggle("partyQueueDetector","Party Detector IDs","");caption("Queue party size via spawn entity IDs");
            card("BedAlert");toggle("bedAlert","Bed alerts","");
            toggle("bedAlertPartyOutput","Also send to party chat","bedAlert");
            slider("bedAlertRange","Alert range",5,100," m","bedAlert");
            slider("bedAlertCooldownHalfSeconds","Alert cooldown",1,60," s","bedAlert");break;
        default: throw new IllegalArgumentException("page");
        }
        finish();height=cursor;
    }
    void finish(){if(current!=null){current.h=cursor-current.y+8;cursor+=18;current=null;}}
    void card(String title){finish();current=new Card(title,cursor);cards.add(current);cursor+=32;}
    Item add(int kind,String key,String label,int x,int y,int w,int h){Item i=new Item(kind,key,label,x,y,w,h);items.add(i);return i;}
    void toggle(String key,String label,String gate){add(TOGGLE,key,label,18,cursor,width-36,28).gate=gate;cursor+=34;}
    void grid(String gate,int columns,String... pairs){
        int cell=(width-36-(columns-1)*10)/columns;
        for(int i=0;i<pairs.length/2;i++)add(TOGGLE,pairs[i*2],pairs[i*2+1],18+(i%columns)*(cell+10),cursor+(i/columns)*40,cell,34).gate=gate;
        cursor+=((pairs.length/2+columns-1)/columns)*40;
    }
    void input(String key,String label,int id,boolean secret){Item i=add(INPUT,key,label,12,cursor,width-24,34);i.inputId=id;i.secret=secret;cursor+=46;}
    Item slider(String key,String label,int min,int max,String unit,String gate){
        Item i=add(SLIDER,key,label,18,cursor,Math.min(width-36,300),42);i.min=min;i.max=max;i.unit=unit;i.gate=gate;cursor+=54;return i;
    }
    void choice(String key,String label,String[] values,String[] labels,String gate){
        Item i=add(CHOICE,key,label,18,cursor,width-36,42);i.values=values;i.labels=labels;i.gate=gate;cursor+=54;
    }
    void caption(String label){add(CAPTION,"",label,18,cursor,width-36,24);cursor+=30;}
    void action(String key,String label,String gate){add(ACTION,key,label,18,cursor,132,26).gate=gate;cursor+=36;}
}
