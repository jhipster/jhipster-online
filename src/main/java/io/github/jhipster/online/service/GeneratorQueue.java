/**
 * Copyright 2017-2024 the original author or authors from the JHipster project.
 *
 * This file is part of the JHipster Online project, see https://github.com/jhipster/jhipster-online
 * for more information.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.jhipster.online.service;

import io.github.jhipster.online.config.ApplicationProperties;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Limits the generator processes running at once on this instance, with a bounded first-in first-out wait.
 *
 * <p>One small instance serves both the website and the MCP endpoint: without a limit, a burst of generations would
 * take all its CPU and memory.
 */
public class GeneratorQueue {

    private static final Logger LOG = LoggerFactory.getLogger(GeneratorQueue.class);

    private final Semaphore slots;

    private final AtomicInteger waiting = new AtomicInteger();

    private final int maxQueue;

    private final long timeoutSeconds;

    public GeneratorQueue(ApplicationProperties.JhipsterCmd properties) {
        this(properties.getMaxConcurrent(), properties.getMaxQueue(), properties.getQueueTimeout());
    }

    public GeneratorQueue(int maxConcurrent, int maxQueue, long timeoutSeconds) {
        this.slots = new Semaphore(Math.max(1, maxConcurrent), true);
        this.maxQueue = Math.max(0, maxQueue);
        this.timeoutSeconds = timeoutSeconds;
    }

    /**
     * Waits for a free generator slot. The returned permit must be closed when the process ends.
     *
     * @param onWait called with the number of generations ahead, when the caller has to wait.
     * @throws GeneratorBusyException when the queue is full or the wait times out.
     */
    public Permit acquire(java.util.function.IntConsumer onWait) throws GeneratorBusyException {
        return acquire(onWait, timeoutSeconds);
    }

    /**
     * Same as {@link #acquire(java.util.function.IntConsumer)}, with its own wait limit, for callers
     * that answer synchronously and cannot wait for the whole queue.
     */
    public Permit acquire(java.util.function.IntConsumer onWait, long waitSeconds) throws GeneratorBusyException {
        try {
            // The timed form respects fairness: it does not overtake the generations already waiting.
            if (slots.tryAcquire(0, TimeUnit.SECONDS)) {
                return new Permit();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GeneratorBusyException("Interrupted while waiting for a free generator");
        }
        int ahead = waiting.incrementAndGet();
        try {
            if (ahead > maxQueue) {
                throw new GeneratorBusyException("The generator is busy, please retry later");
            }
            onWait.accept(ahead);
            if (!slots.tryAcquire(Math.min(waitSeconds, timeoutSeconds), TimeUnit.SECONDS)) {
                throw new GeneratorBusyException("Timed out waiting for a free generator, please retry later");
            }
            return new Permit();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GeneratorBusyException("Interrupted while waiting for a free generator");
        } finally {
            waiting.decrementAndGet();
        }
    }

    public int waitingCount() {
        return waiting.get();
    }

    public int availableSlots() {
        return slots.availablePermits();
    }

    /** A generator slot, released when closed. */
    public final class Permit implements AutoCloseable {

        private boolean released;

        private Permit() {}

        @Override
        public synchronized void close() {
            if (!released) {
                released = true;
                slots.release();
                LOG.debug("Generator slot released");
            }
        }
    }

    /** No generator slot could be obtained. */
    public static class GeneratorBusyException extends java.io.IOException {

        private static final long serialVersionUID = 1L;

        public GeneratorBusyException(String message) {
            super(message);
        }
    }
}
