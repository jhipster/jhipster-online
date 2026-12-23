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
package io.github.jhipster.online.repository;

import io.github.jhipster.online.domain.GenerationTask;
import io.github.jhipster.online.domain.enums.GenerationTaskStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface GenerationTaskRepository extends JpaRepository<GenerationTask, String> {
    Optional<GenerationTask> findOneByIdAndUserLogin(String id, String userLogin);

    /**
     * The user's queued or running tasks whose heartbeat, or creation when there is none yet, is after {@code after}:
     * a task its worker still runs keeps counting however long ago it started; one left behind stops counting.
     */
    @Query(
        "select count(t) from GenerationTask t where t.userLogin = :login and t.status in :statuses " +
            "and coalesce(t.heartbeatDate, t.createdDate) > :after"
    )
    long countLive(
        @Param("login") String userLogin,
        @Param("statuses") Collection<GenerationTaskStatus> statuses,
        @Param("after") Instant after
    );

    @Modifying
    @Query(
        "update GenerationTask t set t.status = :failed, t.finishedDate = :now, t.version = t.version + 1 " +
            "where t.status in :statuses and coalesce(t.heartbeatDate, t.createdDate) < :before"
    )
    int failStale(
        @Param("statuses") Collection<GenerationTaskStatus> statuses,
        @Param("failed") GenerationTaskStatus failed,
        @Param("now") Instant now,
        @Param("before") Instant before
    );

    long countByUserLoginAndCreatedDateAfter(String userLogin, Instant after);

    /**
     * Records that live workers still run these tasks. The version is left alone: a heartbeat must not make a
     * worker's own save of the task fail, and a save that writes an older heartbeat back is corrected a minute later.
     */
    @Modifying
    @Query("update GenerationTask t set t.heartbeatDate = :now where t.id in :ids and t.status in :statuses")
    int heartbeat(
        @Param("ids") Collection<String> ids,
        @Param("statuses") Collection<GenerationTaskStatus> statuses,
        @Param("now") Instant now
    );

    @Modifying
    @Query("update GenerationTask t set t.userLogin = :newLogin, t.version = t.version + 1 where t.userLogin = :oldLogin")
    int renameUserLogin(@Param("oldLogin") String oldLogin, @Param("newLogin") String newLogin);

    /** Detaches the tasks of a deleted user: they keep running, but no user owns them or counts them any more. */
    @Modifying
    @Query("update GenerationTask t set t.userLogin = null, t.version = t.version + 1 where t.userLogin = :login")
    int detachUserLogin(@Param("login") String login);

    @Modifying
    @Query("delete from GenerationTask t where t.createdDate < :before")
    int deleteCreatedBefore(@Param("before") Instant before);
}
