package mm.api;

import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.web.bind.annotation.*;

@RestController
public class MatchWorker {
    private static final Logger log=LoggerFactory.getLogger(MatchWorker.class);
    private final MatchApi api;
    private final boolean enabled;
    private final int batchSize;
    private final long delay;
    @Value("${mm.worker.parallelism:1}") private int parallelism=1;
    @Value("${mm.queue.lanes:1}") private int lanes=1;
    @Value("${mm.worker.offset:0}") private int offset;
    private long[] passes=new long[1], laneScans=new long[0];
    private long globalScans;
    private ScheduledExecutorService pool;
    private volatile boolean stopping;
    private long[] counts=new long[1];
    private long ticks,created,failed;
    private Instant last;

    public record Status(boolean enabled,long delayMs,int batchSize,Instant lastAttempt,
                         long ticks,long matchesCreated,long failedTicks,List<Long> workerCounts,
                         int lanes,List<Long> laneFirstAttempts,long globalFirstAttempts) {}

    MatchWorker(MatchApi api,@Value("${mm.worker.enabled}") boolean enabled,
                @Value("${mm.worker.delay-ms}") long delayMs,
                @Value("${mm.worker.batch-size}") int batchSize) {
        if (delayMs<1 || batchSize<1) throw new IllegalArgumentException("Worker settings must be positive");
        this.api=api;
        this.enabled=enabled;
        this.batchSize=batchSize;
        this.delay=delayMs;
    }

    @EventListener(ApplicationReadyEvent.class)
    synchronized void start() {
        if (!enabled || pool!=null || stopping) return;
        if (parallelism<1 || parallelism>32) throw new IllegalArgumentException("Invalid worker count");
        counts=new long[parallelism];
        passes=new long[parallelism];
        laneScans=new long[lanes==1?0:lanes];
        pool=Executors.newScheduledThreadPool(parallelism,Thread.ofPlatform().name("match-worker-",0).factory());
        for (int i=0;i<parallelism;i++) {
            int slot=i;
            pool.scheduleWithFixedDelay(()->run(slot),delay*i/parallelism,delay,TimeUnit.MILLISECONDS);
        }
    }

    @GetMapping("/api/worker")
    public synchronized Status status() {
        return new Status(enabled,delay,batchSize,last,ticks,created,failed,Arrays.stream(counts).boxed().toList(),
                lanes,Arrays.stream(laneScans).boxed().toList(),globalScans);
    }

    public void tick() { run(0); }

    private void run(int slot) {
        if (!enabled || stopping) return;
        synchronized(this) {last=Instant.now();ticks++;}
        try {
            for(int pass=0;pass<4 && !stopping;pass++) {
                // Each worker claims whole parties in its own skip-locked transaction.
                int lane;
                synchronized(this) {
                    lane=QueueLanes.choose(lanes,offset+slot,passes[slot]++);
                    if(lane<0)globalScans++;else laneScans[lane]++;
                }
                int count=api.runWorkerBatch(batchSize,lane);
                if(count>0) {
                    synchronized(this) {counts[slot]+=count;created+=count;}
                    log.debug("Created {} automatic matches",count);
                }
                if(count<10) break;
            }
        } catch(RuntimeException problem) {
            synchronized(this) {failed++;}
            log.warn("Matchmaking tick failed, retrying on next tick",problem);
        }
    }

    @PreDestroy void stop() {
        stopping=true;
        if(pool==null) return;
        pool.shutdown();
        try {
            if(pool.awaitTermination(20,TimeUnit.SECONDS)) return;
        } catch(InterruptedException ex) {Thread.currentThread().interrupt();}
        pool.shutdownNow();
    }
}
