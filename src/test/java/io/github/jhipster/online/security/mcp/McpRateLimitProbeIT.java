package io.github.jhipster.online.security.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import io.github.jhipster.online.IntegrationTest;
import io.github.jhipster.online.service.GenerationTaskService;
import io.github.jhipster.online.service.RateLimitService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Reviewer probes for rate limits, with production-like settings (forwarded headers, limits on). */
@AutoConfigureMockMvc
@IntegrationTest
@TestPropertySource(
    properties = {
        "application.mcp.rate-limits.enabled=true",
        "application.mcp.rate-limits.authorization-requests-per-minute=3",
        "server.forward-headers-strategy=framework",
    }
)
class McpRateLimitProbeIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RateLimitService rateLimitService;

    @Autowired
    private GenerationTaskService generationTaskService;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @org.junit.jupiter.api.AfterEach
    void deleteProbeTasks() {
        jdbcTemplate.update("delete from generation_task where tool = 'probe'");
    }

    @Test
    void tokenEndpointIsLimitedPerAddress() throws Exception {
        MvcResult last = null;
        for (int i = 0; i < 4; i++) {
            last = mockMvc
                .perform(
                    post("/oauth2/token")
                        .with(r -> {
                            r.setRemoteAddr("10.9.9.9");
                            return r;
                        })
                        .param("grant_type", "refresh_token")
                )
                .andReturn();
        }
        assertThat(last.getResponse().getStatus()).isEqualTo(429);
        assertThat(last.getResponse().getHeader("Retry-After")).isNotBlank();
    }

    @Test
    void controlWithoutForwardedForIsLimited() throws Exception {
        int last = 0;
        for (int i = 0; i < 5; i++) {
            last = mockMvc
                .perform(
                    post("/login")
                        .with(r -> {
                            r.setRemoteAddr("10.1.1.2");
                            return r;
                        })
                        .param("username", "user")
                        .param("password", "wrong")
                )
                .andReturn()
                .getResponse()
                .getStatus();
        }
        System.out.println("PROBE control without XFF, 5th request -> " + last);
        assertThat(last).isEqualTo(429);
    }

    /** checkNewTask then create is not atomic: two parallel starts both pass the "1 running" check. */
    @Test
    void runningTaskQuotaUnderConcurrency() throws Exception {
        String login = "user";
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger started = new AtomicInteger();
        List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(
                pool.submit(() -> {
                    start.await();
                    try {
                        rateLimitService.reserveTask(login, UUID.randomUUID().toString(), "probe");
                        started.incrementAndGet();
                    } catch (RateLimitService.RateLimitExceededException e) {
                        // refused
                    }
                    return null;
                })
            );
        }
        start.countDown();
        for (var f : futures) {
            f.get();
        }
        pool.shutdown();
        System.out.println("PROBE tasks started concurrently with running-tasks=1: " + started.get());
        assertThat(started.get()).isEqualTo(1);
    }

    @Test
    void mcpPreflightIsNotCounted() throws Exception {
        int status = mockMvc.perform(get("/.well-known/oauth-protected-resource/mcp")).andReturn().getResponse().getStatus();
        assertThat(status).isEqualTo(200);
    }
}
