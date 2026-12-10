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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class GeneratorQueueTest {

    @Test
    void runsUpToMaxConcurrentAtOnce() throws Exception {
        GeneratorQueue queue = new GeneratorQueue(2, 5, 5);
        GeneratorQueue.Permit first = queue.acquire(ahead -> {});
        GeneratorQueue.Permit second = queue.acquire(ahead -> {});
        assertThat(queue.availableSlots()).isZero();

        List<Integer> waits = new ArrayList<>();
        CountDownLatch waiting = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<GeneratorQueue.Permit> third = executor.submit(() ->
                queue.acquire(ahead -> {
                    waits.add(ahead);
                    waiting.countDown();
                })
            );
            assertThat(waiting.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(waits).containsExactly(1);
            assertThat(third.isDone()).isFalse();

            first.close();
            third.get(5, TimeUnit.SECONDS).close();
        } finally {
            executor.shutdownNow();
        }
        second.close();
        assertThat(queue.availableSlots()).isEqualTo(2);
        assertThat(queue.waitingCount()).isZero();
    }

    @Test
    void refusesWhenTheQueueIsFull() throws Exception {
        GeneratorQueue queue = new GeneratorQueue(1, 0, 5);
        try (GeneratorQueue.Permit permit = queue.acquire(ahead -> {})) {
            assertThatThrownBy(() -> queue.acquire(ahead -> {}))
                .isInstanceOf(GeneratorQueue.GeneratorBusyException.class)
                .hasMessageContaining("busy");
        }
        assertThat(queue.waitingCount()).isZero();
    }

    @Test
    void givesUpAfterTheTimeout() throws Exception {
        GeneratorQueue queue = new GeneratorQueue(1, 5, 1);
        try (GeneratorQueue.Permit permit = queue.acquire(ahead -> {})) {
            assertThatThrownBy(() -> queue.acquire(ahead -> {})).isInstanceOf(GeneratorQueue.GeneratorBusyException.class);
        }
    }

    @Test
    void closingTwiceReleasesOnce() throws Exception {
        GeneratorQueue queue = new GeneratorQueue(1, 5, 1);
        GeneratorQueue.Permit permit = queue.acquire(ahead -> {});
        permit.close();
        permit.close();
        assertThat(queue.availableSlots()).isEqualTo(1);
    }
}
