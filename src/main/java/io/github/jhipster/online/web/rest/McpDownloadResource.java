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

import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.domain.GenerationTask;
import io.github.jhipster.online.domain.enums.GenerationTaskStatus;
import io.github.jhipster.online.repository.GenerationTaskRepository;
import io.github.jhipster.online.service.DownloadLinkService;
import java.io.File;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Serves the zip of an application generated through MCP ({@code create_app} with a download target), through the
 * signed link the task result holds. The link is the credential: no session or token is needed, so the user can open
 * it in a browser.
 */
@RestController
@RequestMapping("/api/mcp/downloads")
public class McpDownloadResource {

    private static final Pattern TASK_ID = Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");

    private final GenerationTaskRepository generationTaskRepository;

    private final DownloadLinkService downloadLinkService;

    private final ApplicationProperties applicationProperties;

    public McpDownloadResource(
        GenerationTaskRepository generationTaskRepository,
        DownloadLinkService downloadLinkService,
        ApplicationProperties applicationProperties
    ) {
        this.generationTaskRepository = generationTaskRepository;
        this.downloadLinkService = downloadLinkService;
        this.applicationProperties = applicationProperties;
    }

    @GetMapping("/{taskId}")
    public ResponseEntity<Resource> download(
        @PathVariable String taskId,
        @RequestParam(required = false, defaultValue = "0") long expires,
        @RequestParam(required = false) String signature
    ) {
        if (!TASK_ID.matcher(taskId).matches()) {
            return ResponseEntity.notFound().build();
        }
        Optional<GenerationTask> task = generationTaskRepository.findById(taskId);
        if (
            task.isEmpty() ||
            task.get().getStatus() != GenerationTaskStatus.SUCCEEDED ||
            !downloadLinkService.verify(taskId, task.get().getUserLogin(), expires, signature)
        ) {
            // Same answer for a wrong, expired or unknown link. Links are signed over the task's owner, so a link made
            // before the owner's login changed, or before the account was deleted, no longer opens: this is
            // intended, like the revocation of the user's MCP grants in both cases.
            return ResponseEntity.notFound().build();
        }
        File zip = new File(applicationProperties.getTmpFolder(), "jhipster/applications/" + taskId + ".zip");
        if (!zip.isFile()) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=application.zip")
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .contentLength(zip.length())
            .body(new FileSystemResource(zip));
    }
}
