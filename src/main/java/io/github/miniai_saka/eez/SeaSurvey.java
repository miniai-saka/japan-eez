package io.github.miniai_saka.eez;

import it.unimi.dsi.fastutil.longs.Long2ByteLinkedOpenHashMap;
import net.minecraft.registry.tag.BiomeTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import java.util.*;
import java.util.concurrent.*;

/** World access stays on the server thread; only immutable raster data leaves it. */
public final class SeaSurvey implements AutoCloseable {
    private static final int CACHE_LIMIT=262144;
    private final Long2ByteLinkedOpenHashMap cache=new Long2ByteLinkedOpenHashMap(CACHE_LIMIT);
    private final Map<Key,Job> jobs=new LinkedHashMap<>(8,.75f,true);
    private final ThreadPoolExecutor worker=new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(2),r->{Thread t=new Thread(r,"japan-eez-survey");t.setDaemon(true);return t;});
    private record Key(int x,int z,int radius,long revision) {}
    public SeaSurvey() { cache.defaultReturnValue((byte)-1);worker.allowCoreThreadTimeOut(true); }
    public Job request(int x,int z,int radius) {
        Key key=new Key(Math.floorDiv(x,32),Math.floorDiv(z,32),radius,JapanEez.surveyRevision);
        Job job=jobs.get(key);
        if(job==null) {
            job=new Job(x,z,radius);jobs.put(key,job);
            while(jobs.size()>4)jobs.remove(jobs.keySet().iterator().next());
        }
        return job;
    }
    public final class Job {
        public final int cx,cz,n,step,x0,z0,margin,viewRadius;
        public final long revision;
        private final byte[] cells;
        private final Config settings;
        private int cursor;
        public int lastSamples;
        public SeaGrid result;
        private Future<SeaGrid> calculation;
        public Job(int x,int z) { this(x,z,JapanEez.config.renderRadius); }
        public Job(int x,int z,int radius) {
            settings=JapanEez.config;step=settings.surveyStep;viewRadius=radius;
            cx=Math.floorDiv(x,32)*32+16;cz=Math.floorDiv(z,32)*32+16;
            int reach=settings.extendedShelf?settings.extendedDistance:settings.eezDistance;
            margin=(int)Math.ceil((reach+step*2)/(double)step);
            n=2*((radius+64+step-1)/step+margin)+1;
            x0=cx-(n/2)*step;z0=cz-(n/2)*step;
            cells=new byte[Math.multiplyExact(n,n)];revision=JapanEez.surveyRevision;
        }
        public boolean covers(double x,double z,int radius) {
            return revision==JapanEez.surveyRevision && viewRadius>=radius
                && Math.abs(x-cx)<=64 && Math.abs(z-cz)<=64;
        }
        public boolean advance(ServerWorld world,int budget) {
            return advance(world,budget,System.nanoTime()+JapanEez.config.surveyBudgetMicros*1000L);
        }
        public boolean advance(ServerWorld world,int budget,long deadline) {
            lastSamples=0;
            int end=Math.min(cells.length,cursor+budget);
            while(cursor<end && System.nanoTime()<deadline) {
                int x=x0+(cursor%n)*step+step/2,z=z0+(cursor/n)*step+step/2;
                cells[cursor++]=sample(world,x,z);lastSamples++;
            }
            if(cursor==cells.length && result==null) {
                if(calculation==null) {
                    try {
                        calculation=worker.submit(()->{
                            SeaGrid grid=new SeaGrid(n,step,x0,z0,cells);
                            grid.prepareContours(settings,viewRadius+64);
                            return grid;
                        });
                    } catch(RejectedExecutionException busy) { /* Retry next tick; never run on caller. */ }
                } else if(calculation.isDone()) {
                    try { result=calculation.get(); }
                    catch(InterruptedException e) { Thread.currentThread().interrupt(); }
                    catch(ExecutionException e) { throw new IllegalStateException("Sea raster calculation failed",e.getCause()); }
                }
            }
            return result!=null;
        }
        public int progress() { return result!=null?100:(int)Math.min(99,100L*cursor/cells.length); }
    }
    public byte sample(ServerWorld world,int x,int z) {
        long key=BlockPos.asLong(Math.floorDiv(x,4),0,Math.floorDiv(z,4));
        byte cached=cache.getAndMoveToLast(key);if(cached>=0)return cached;
        var entry=world.getChunkManager().getChunkGenerator().getBiomeSource().getBiome(
            Math.floorDiv(x,4),Math.floorDiv(world.getSeaLevel(),4),Math.floorDiv(z,4),
            world.getChunkManager().getNoiseConfig().getMultiNoiseSampler());
        Config c=JapanEez.config;
        String id=c.extraDeepBiomes.isEmpty()&&c.extraShallowBiomes.isEmpty()?"":entry.getKey().map(k->k.getValue().toString()).orElse("");
        byte kind=(byte)(entry.isIn(BiomeTags.IS_DEEP_OCEAN)||c.extraDeepBiomes.contains(id)?2:
            entry.isIn(BiomeTags.IS_OCEAN)||c.extraShallowBiomes.contains(id)?1:0);
        cache.putAndMoveToLast(key,kind);if(cache.size()>CACHE_LIMIT)cache.removeFirstByte();return kind;
    }
    public void discardJobs() {
        for(Job job:jobs.values())if(job.calculation!=null)job.calculation.cancel(true);
        jobs.clear();worker.purge();
    }
    public void clear() { cache.clear();discardJobs(); }
    @Override public void close() { worker.shutdownNow();clear(); }
}
