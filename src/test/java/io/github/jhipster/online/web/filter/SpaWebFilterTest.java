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
package io.github.jhipster.online.web.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

class SpaWebFilterTest {

    private MockMvc restMockMvc;

    @BeforeEach
    void setup() {
        this.restMockMvc = MockMvcBuilders.standaloneSetup(new TestController()).addFilters(new SpaWebFilter()).build();
    }

    @Test
    void getBackendEndpoint() throws Exception {
        restMockMvc
            .perform(get("/api/test"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_PLAIN_VALUE))
            .andExpect(content().string("test"));
    }

    @Test
    void getClientEndpoint() throws Exception {
        restMockMvc.perform(get("/non-existant-mapping")).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
    }

    @Test
    void getNestedClientEndpoint() throws Exception {
        restMockMvc.perform(get("/admin/user-management")).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
    }

    @Test
    void doesNotForwardFilesOrServerPaths() {
        assertThat(SpaWebFilter.isClientRoute("/app/main.js")).isFalse();
        assertThat(SpaWebFilter.isClientRoute("/jdl-studio/")).isFalse();
        assertThat(SpaWebFilter.isClientRoute("/management/health")).isFalse();
        assertThat(SpaWebFilter.isClientRoute("/mcp")).isFalse();
        assertThat(SpaWebFilter.isClientRoute("/")).isFalse();
        assertThat(SpaWebFilter.isClientRoute("/generate-application")).isTrue();
        assertThat(SpaWebFilter.isClientRoute("/apiary")).isTrue();
        assertThat(SpaWebFilter.isClientRoute("/admin/user-management/john.doe/view")).isTrue();
        assertThat(SpaWebFilter.isClientRoute("/content/images/logo.svg")).isFalse();
    }

    @RestController
    static class TestController {

        @RequestMapping(value = "/api/test")
        public String test() {
            return "test";
        }
    }
}
