package io.github.miniai_saka.eez.qa;

import io.github.miniai_saka.eez.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.Vec3d;
import java.util.*;

public final class OptimizationQa implements ModInitializer {
    private int ticks;
    private Vec3d origin;
    private boolean landFound;
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError("EEZ_OPT FAIL "+label);JapanEez.LOG.info("EEZ_OPT PASS {}",label);}
    @Override public void onInitialize() {
        if(!Boolean.getBoolean("eez.optimized"))return;
        ServerLifecycleEvents.SERVER_STARTED.register(server->{
            var world=server.getOverworld();
            try(SeaSurvey survey=new SeaSurvey()){
                var a=survey.request(0,0,128);
                check(a==survey.request(16,20,128),"nearby players share survey");
                check(a.covers(79.9,16,128)&&!a.covers(80.1,16,128),"reuse margin and refresh limit");
                a.advance(world,2048,0);check(a.lastSamples==0&&a.result==null,"expired time budget does no biome work");
            }
            long revision=JapanEez.surveyRevision;
            Config next=Config.GSON.fromJson(Config.GSON.toJson(JapanEez.config),Config.class);next.airspaceTopY=321;
            JapanEez.configure(next);check(revision==JapanEez.surveyRevision,"display settings retain marine survey");
            next=Config.GSON.fromJson(Config.GSON.toJson(next),Config.class);next.airspaceTopY=320;JapanEez.configure(next);
        });
        ServerTickEvents.END_SERVER_TICK.register(server->{
            if(server.getPlayerManager().getPlayerList().isEmpty())return;
            var p=server.getPlayerManager().getPlayerList().get(0);ticks++;
            if(ticks==30){
                var s=new JapanEez.Session();s.world=p.getServerWorld();
                var a=JapanEez.spans(p,s);check(a==JapanEez.spans(p,s),"stationary geometry cache");
                BoundaryState.get(p.getServerWorld()).changed();check(a!=JapanEez.spans(p,s),"marker and region edits invalidate geometry");
                List<Geometry.Edge> edges=new ArrayList<>();for(int i=0;i<8500;i++)edges.add(new Geometry.Edge(p.getX(),p.getZ(),p.getX()+1,p.getZ()));
                SeaGrid g=new SeaGrid(3,4,0,0,new byte[9]);g.contours=Map.of(Layer.BASELINE,edges,Layer.EEZ,edges);s.grid=g;
                check(JapanEez.spans(p,s).size()<=8192,"packet geometry cap across layers");
                s.layerMask=1<<Layer.MARKERS.ordinal();check(JapanEez.spans(p,s).stream().allMatch(t->t.layer()==Layer.MARKERS),"hidden layers omitted on server");
            }
            if(ticks==40){
                origin=p.getPos();
                try(SeaSurvey survey=new SeaSurvey()){
                    outer:for(int x=-64;x<=64;x+=16)for(int z=-64;z<=64;z+=16)if(survey.sample(p.getServerWorld(),p.getBlockX()+x,p.getBlockZ()+z)==0){
                        p.getInventory().setStack(0,ItemStack.EMPTY);p.getAbilities().flying=true;p.sendAbilitiesUpdate();
                        p.teleport(p.getServerWorld(),p.getX()+x,p.getWorld().getSeaLevel()+15,p.getZ()+z,0,0);landFound=true;break outer;
                    }
                }
            }
            if(ticks==65){
                check(landFound&&JapanEez.session(p).onLand&&JapanEez.session(p).job==null,"land travel without tool skips marine raster");
                p.teleport(p.getServerWorld(),origin.x,origin.y,origin.z,180,30);
                p.getInventory().setStack(0,new ItemStack(JapanEez.TOOL));p.getAbilities().flying=false;p.sendAbilitiesUpdate();
                JapanEez.LOG.info("EEZ_OPT SERVER_CHECKS_DONE");
            }
        });
    }
}
