package io.github.miniai_saka.eez.qa;

import io.github.miniai_saka.eez.*;
import io.github.miniai_saka.eez.client.BoundaryClient;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.*;
import java.lang.management.ManagementFactory;
import java.lang.reflect.*;
import java.util.*;

/** Identical rendering probe for the original and optimized jars. */
public final class PerformanceClientQa implements ClientModInitializer {
    private int ticks,phase,frames;
    private Method render;
    private Field dirty;
    private List<JapanEez.Span> fixture,original;
    private final List<Long> times=new ArrayList<>();
    private long allocated;
    private boolean saw192,saw320,stableChecked;
    private List<JapanEez.Span> stable;
    private int stableTicks;
    @Override public void onInitializeClient() {
        if(!"client".equals(System.getProperty("eez.perf")))return;
        try {
            render=BoundaryClient.class.getDeclaredMethod("render",WorldRenderContext.class);render.setAccessible(true);
            try{dirty=BoundaryClient.class.getDeclaredField("meshDirty");dirty.setAccessible(true);}catch(NoSuchFieldException baseline){}
        }catch(Exception e){throw new RuntimeException(e);}
        ClientTickEvents.END_CLIENT_TICK.register(client->{
            if(client.player==null||client.world==null)return;ticks++;
            if(BoundaryClient.airTop==192&&!saw192){if(BoundaryClient.extendedShelf)throw new AssertionError("Config sync");saw192=true;JapanEez.LOG.info("EEZ_CLIENT PASS config sync 192 / extended off");}
            if(saw192&&BoundaryClient.airTop==320&&!saw320){if(!BoundaryClient.extendedShelf)throw new AssertionError("Config restore");saw320=true;JapanEez.LOG.info("EEZ_CLIENT PASS config restore 320 / extended on");}
            if(dirty!=null&&fixture==null&&!stableChecked&&BoundaryClient.progress==100&&!BoundaryClient.spans.isEmpty()){
                if(stable==BoundaryClient.spans)stableTicks++;else{stable=BoundaryClient.spans;stableTicks=0;}
                if(stableTicks==100){stableChecked=true;JapanEez.LOG.info("EEZ_CLIENT PASS unchanged snapshots retain geometry for 100 ticks");}
            }
        });
        WorldRenderEvents.LAST.register(context->{
            if(ticks<800||phase>=2||!BoundaryClient.holding()||BoundaryClient.spans.isEmpty())return;
            try {
                if(fixture==null) {
                    original=BoundaryClient.spans;
                    List<JapanEez.Span> list=new ArrayList<>();
                    int count=phase==0?512:8192;
                    var player=net.minecraft.client.MinecraftClient.getInstance().player;
                    for(int i=0;i<count;i++){
                        double x=player.getX()-64+(i%128),z=player.getZ()-64+(i/128);
                        list.add(new JapanEez.Span(i<128?Layer.MARKERS:Layer.EEZ,x,z,x+.5,z+.5,-64,320,i<128));
                    }
                    fixture=List.copyOf(list);
                }
                if(BoundaryClient.spans!=fixture){BoundaryClient.spans=fixture;if(dirty!=null)dirty.setBoolean(null,true);}
                var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
                long thread=Thread.currentThread().getId(),beforeBytes=bean.getThreadAllocatedBytes(thread),before=System.nanoTime();
                render.invoke(null,context);
                long elapsed=System.nanoTime()-before,bytes=bean.getThreadAllocatedBytes(thread)-beforeBytes;
                if(frames++>=30){times.add(elapsed);allocated+=bytes;}
                if(times.size()>=240) {
                    Collections.sort(times);
                    JapanEez.LOG.info("EEZ_RENDER_PERF spans={} samples={} p50Ms={} p95Ms={} maxMs={} allocatedBytesPerCall={}",fixture.size(),times.size(),times.get(120)/1e6,times.get(228)/1e6,times.get(239)/1e6,allocated/240);
                    BoundaryClient.spans=original;if(dirty!=null)dirty.setBoolean(null,true);
                    phase++;frames=0;fixture=null;times.clear();allocated=0;
                    if(phase==2)JapanEez.LOG.info("EEZ_RENDER_PERF DONE");
                }
            } catch(Exception e) { throw new RuntimeException(e); }
        });
    }
}
