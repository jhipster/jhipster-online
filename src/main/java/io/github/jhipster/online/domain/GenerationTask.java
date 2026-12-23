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
package io.github.jhipster.online.domain;

import io.github.jhipster.online.domain.enums.GenerationTaskStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import org.hibernate.Length;

/**
 * A long-running piece of work (generation, JDL applied to a repository, CI/CD), with its status, the tail of its
 * log and its result. Replaces the former in-memory log cache, so that status survives a read, a restart and, later,
 * a second instance.
 */
@Entity
@Table(name = "generation_task")
public class GenerationTask implements Serializable {

    private static final long serialVersionUID = 1L;

    /** The log keeps its last 64 KB; the full output is never needed by a client. */
    public static final int LOG_MAX_LENGTH = 64 * 1024;

    @Id
    @NotNull
    @Size(max = 255)
    @Column(name = "id", length = 255)
    private String id;

    /** Owner of the task; {@code null} for the website's anonymous flows. */
    @Size(max = 50)
    @Column(name = "user_login", length = 50)
    private String userLogin;

    @NotNull
    @Size(max = 40)
    @Column(name = "tool", length = 40, nullable = false)
    private String tool;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private GenerationTaskStatus status = GenerationTaskStatus.QUEUED;

    @NotNull
    @Column(name = "created_date", nullable = false)
    private Instant createdDate = Instant.now();

    @Column(name = "finished_date")
    private Instant finishedDate;

    /** The last {@link #LOG_MAX_LENGTH} characters of the log. */
    @Column(name = "log", length = Length.LONG32)
    private String log = "";

    /** Number of characters ever appended to the log, including those dropped from its head. */
    @Column(name = "log_length", nullable = false)
    private long logLength;

    /** Position, in {@link #logLength} units, up to which the website already read the log. */
    @Column(name = "read_offset", nullable = false)
    private long readOffset;

    /** Result as a JSON object: repository URL, pull request URL, download URL... */
    @Column(name = "result", length = 4000)
    private String result;

    /** The scopes reading this task needs, separated by spaces; null for a website task. */
    @Column(name = "required_scopes", length = 255)
    private String requiredScopes;

    /** The last time a live worker said this task still runs; null before its first heartbeat. */
    @Column(name = "heartbeat_date")
    private Instant heartbeatDate;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    public String getRequiredScopes() {
        return requiredScopes;
    }

    public void setRequiredScopes(String requiredScopes) {
        this.requiredScopes = requiredScopes;
    }

    public Instant getHeartbeatDate() {
        return heartbeatDate;
    }

    public void setHeartbeatDate(Instant heartbeatDate) {
        this.heartbeatDate = heartbeatDate;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getUserLogin() {
        return userLogin;
    }

    public void setUserLogin(String userLogin) {
        this.userLogin = userLogin;
    }

    public String getTool() {
        return tool;
    }

    public void setTool(String tool) {
        this.tool = tool;
    }

    public GenerationTaskStatus getStatus() {
        return status;
    }

    public void setStatus(GenerationTaskStatus status) {
        this.status = status;
    }

    public Instant getCreatedDate() {
        return createdDate;
    }

    public void setCreatedDate(Instant createdDate) {
        this.createdDate = createdDate;
    }

    public Instant getFinishedDate() {
        return finishedDate;
    }

    public void setFinishedDate(Instant finishedDate) {
        this.finishedDate = finishedDate;
    }

    public String getLog() {
        return log;
    }

    public void setLog(String log) {
        this.log = log;
    }

    public long getLogLength() {
        return logLength;
    }

    public void setLogLength(long logLength) {
        this.logLength = logLength;
    }

    public long getReadOffset() {
        return readOffset;
    }

    public void setReadOffset(long readOffset) {
        this.readOffset = readOffset;
    }

    public String getResult() {
        return result;
    }

    public void setResult(String result) {
        this.result = result;
    }

    public long getVersion() {
        return version;
    }

    /**
     * Appends text to the log, keeping only its last {@link #LOG_MAX_LENGTH} characters.
     */
    public void appendLog(String text) {
        String current = log == null ? "" : log;
        String appended = current + text;
        if (appended.length() > LOG_MAX_LENGTH) {
            appended = appended.substring(appended.length() - LOG_MAX_LENGTH);
        }
        log = appended;
        logLength += text.length();
    }

    /**
     * Returns the log text appended since {@code offset} that is still kept, or an empty string.
     */
    public String logSince(long offset) {
        String current = log == null ? "" : log;
        long firstKept = logLength - current.length();
        long from = Math.max(offset, firstKept);
        if (from >= logLength) {
            return "";
        }
        return current.substring((int) (from - firstKept));
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof GenerationTask other)) {
            return false;
        }
        return id != null && Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }

    @Override
    public String toString() {
        return "GenerationTask{id=" + id + ", tool='" + tool + "', status=" + status + ", userLogin='" + userLogin + "'}";
    }
}
