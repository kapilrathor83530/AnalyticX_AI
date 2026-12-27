package com.analyticx.ai.infra;

import java.time.Instant;
import java.util.Comparator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import com.analyticx.ai.config.AnalyticxProperties;
import com.analyticx.ai.exception.CapacityExceededException;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

@Service
@ConditionalOnProperty(name = "analyticx.infra.rabbit.enabled", havingValue = "false", matchIfMissing = true)
public class LocalPriorityJobDispatcher implements JobDispatcher {

    private static final Logger log = LoggerFactory.getLogger(LocalPriorityJobDispatcher.class);

    private record QueuedItem(String jobId, int priority, long seq, Instant enqueuedAt) {}

    private final AnalyticxProperties properties;
    private final JobExecutionHandler executionHandler;
    private final PriorityBlockingQueue<QueuedItem> queue;
    private final AtomicLong sequence = new AtomicLong(0);
    private final AtomicBoolean running = new AtomicBoolean(true);
    private ExecutorService workers;

    public LocalPriorityJobDispatcher(AnalyticxProperties properties, JobExecutionHandler executionHandler) {
        this.properties = properties;
        this.executionHandler = executionHandler;
        this.queue = new PriorityBlockingQueue<>(
            Math.max(16, properties.getConcurrency().getJobQueueCapacity()),
            Comparator.comparingInt(QueuedItem::priority).reversed().thenComparingLong(QueuedItem::seq)
        );
    }

    @PostConstruct
    public void startWorkers() {
        int threads = Math.max(1, properties.getConcurrency().getMaxConcurrentJobs());
        workers = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r);
            t.setName("analyticx-job-worker-" + t.threadId());
            t.setDaemon(true);
            return t;
        });
        for (int i = 0; i < threads; i++) {
            workers.submit(this::workerLoop);
        }
        log.info("Started LocalPriorityJobDispatcher with {} workers and capacity {}",
            threads, properties.getConcurrency().getJobQueueCapacity());
    }

    @Override
    public synchronized void dispatch(String jobId, int priority) {
        int capacity = properties.getConcurrency().getJobQueueCapacity();
        if (queue.size() >= capacity) {
            throw new CapacityExceededException(
                "Background analysis queue is currently at capacity (" + capacity + " queued jobs). Please retry shortly.");
        }
        queue.offer(new QueuedItem(jobId, priority, sequence.incrementAndGet(), Instant.now()));
    }

    @Override
    public long currentQueueDepth() {
        return queue.size();
    }

    private void workerLoop() {
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            try {
                QueuedItem item = queue.take();
                try {
                    executionHandler.processJob(item.jobId());
                } catch (Exception ex) {
                    log.error("Unhandled worker exception processing jobId={}: {}", item.jobId(), ex.getMessage());
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        running.set(false);
        if (workers != null) {
            workers.shutdownNow();
        }
    }
}
