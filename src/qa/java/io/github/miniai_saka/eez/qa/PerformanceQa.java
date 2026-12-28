package io.github.miniai_saka.eez.qa;

import io.github.miniai_saka.eez.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import java.lang.management.ManagementFactory;
import java.util.*;

/** Local, repeatable benchmark. Never included in the distributable mod. */
public final class PerformanceQa implements ModInitializer {
    @Override public void onInitialize() {
        if (!"bench".equals(System.getProperty("eez.perf"))) return;
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            var world=server.getOverworld();
            var survey=new SeaSurvey();
            for(int run=0;run<8;run++) {
                var job=survey.new Job(run*64,0);
                List<Long> slices=new ArrayList<>();
                long start=System.nanoTime();
                var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
                long allocated=bean.getThreadAllocatedBytes(Thread.currentThread().getId());
                int calls=0;
                while(job.result==null) {
                    long before=System.nanoTime();
                    job.advance(world,JapanEez.config.samplesPerTick);
                    long elapsed=System.nanoTime()-before;
                    if(elapsed>=10000)slices.add(elapsed); calls++;
                    if(calls>1000000)throw new AssertionError("Survey did not finish");
                    if(elapsed<10000)try{Thread.sleep(1);}catch(InterruptedException e){throw new RuntimeException(e);}
                }
                long bytes=bean.getThreadAllocatedBytes(Thread.currentThread().getId())-allocated;
                Collections.sort(slices);
                JapanEez.LOG.info("EEZ_PERF run={} n={} totalMs={} calls={} p95SliceMs={} maxSliceMs={} mainAllocatedBytes={}",run,job.n,(System.nanoTime()-start)/1e6,calls,slices.get((int)(slices.size()*.95))/1e6,slices.get(slices.size()-1)/1e6,bytes);
            }
            survey.close();
            JapanEez.LOG.info("EEZ_PERF BENCH_DONE");
            server.stop(false);
        });
    }
}
