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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Logs of the long-running flows, read by the website while it polls a flow.
 *
 * <p>Backed by {@link GenerationTaskService}: each log id is a persisted task. The flows end their log with
 * "Generation finished" or "Generation failed", which also set the task status.
 */
@Service
public class LogsService {

    public static final String GENERATION_FINISHED = "Generation finished";

    public static final String GENERATION_FAILED = "Generation failed";

    private final Logger log = LoggerFactory.getLogger(LogsService.class);

    private final GenerationTaskService generationTaskService;

    public LogsService(GenerationTaskService generationTaskService) {
        this.generationTaskService = generationTaskService;
    }

    public void addLog(String logID, String logMessage) {
        log.info("log `{}` : {}", logID, logMessage);
        // Writing the log or the status must not turn a run into a failure: the caller reports the run itself
        try {
            generationTaskService.appendLog(logID, logMessage);
            if (GENERATION_FINISHED.equals(logMessage)) {
                generationTaskService.markSucceeded(logID, null);
            } else if (GENERATION_FAILED.equals(logMessage)) {
                generationTaskService.markFailed(logID, null);
            }
        } catch (RuntimeException e) {
            log.warn("Could not store log `{}`: {}", logID, e.getMessage());
        }
    }

    /**
     * Returns the log lines written since the previous call for this id, or {@code null} when there are none.
     */
    public String getLogs(String logId) {
        return generationTaskService.readNewLogs(logId);
    }
}
