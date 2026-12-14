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
package io.github.jhipster.online.web.rest;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.domain.JdlMetadata;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.domain.enums.GitProvider;
import io.github.jhipster.online.repository.JdlRepository;
import io.github.jhipster.online.service.CiCdService;
import io.github.jhipster.online.service.GithubService;
import io.github.jhipster.online.service.GitlabService;
import io.github.jhipster.online.service.JdlMetadataService;
import io.github.jhipster.online.service.JdlService;
import io.github.jhipster.online.service.LogsService;
import io.github.jhipster.online.service.UserService;
import io.github.jhipster.online.service.enums.CiCdTool;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * The website's Git flows take the organization as a query parameter, so a GitLab subgroup ({@code parent/child})
 * reaches the services whole, as it does from the picker.
 */
class GitSubgroupRoutesTest {

    private static final String SUBGROUP = "parent/child";

    private UserService userService;
    private CiCdService ciCdService;
    private JdlService jdlService;
    private JdlMetadataService jdlMetadataService;
    private MockMvc mvc;
    private final User user = new User();

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        ciCdService = mock(CiCdService.class);
        jdlService = mock(JdlService.class);
        jdlMetadataService = mock(JdlMetadataService.class);
        LogsService logsService = mock(LogsService.class);
        when(userService.getUser()).thenReturn(user);
        mvc = MockMvcBuilders.standaloneSetup(
            new GitResource(new ApplicationProperties(), userService, mock(GithubService.class), mock(GitlabService.class)),
            new CiCdResource(userService, ciCdService, logsService),
            new JdlResource(userService, jdlMetadataService, mock(JdlRepository.class), logsService, jdlService)
        ).build();
    }

    @Test
    void theProjectsOfASubgroupAreListed() throws Exception {
        when(userService.getProjects(SUBGROUP, GitProvider.GITLAB)).thenReturn(List.of("shop"));

        mvc.perform(get("/api/gitlab/projects").param("company", SUBGROUP))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0]").value("shop"));
    }

    @Test
    void ciCdIsConfiguredInASubgroup() throws Exception {
        mvc.perform(post("/api/ci-cd/gitlab/github").param("organization", SUBGROUP).param("project", "shop")).andExpect(
            status().isCreated()
        );

        verify(ciCdService).configureCiCd(eq(user), eq(SUBGROUP), eq("shop"), eq(CiCdTool.GITHUB), anyString(), eq(GitProvider.GITLAB));
    }

    @Test
    void aJdlIsAppliedInASubgroup() throws Exception {
        JdlMetadata metadata = new JdlMetadata();
        metadata.setName("shop model");
        when(jdlMetadataService.findOne("jdl-id")).thenReturn(Optional.of(metadata));
        when(jdlService.kebabCaseJdlName(any())).thenReturn("shop-model");

        mvc.perform(post("/api/apply-jdl/gitlab/jdl-id").param("organization", SUBGROUP).param("project", "shop")).andExpect(
            status().isCreated()
        );

        verify(jdlService).applyJdl(eq(user), eq(SUBGROUP), eq("shop"), eq(metadata), anyString(), eq(GitProvider.GITLAB));
    }
}
