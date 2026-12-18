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

package io.github.jhipster.online.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.jhipster.online.service.JdlValidationService.EntityModel;
import io.github.jhipster.online.service.JdlValidationService.Field;
import io.github.jhipster.online.service.JdlValidationService.Relationship;
import java.util.List;
import org.junit.jupiter.api.Test;

class McpDiagramToolsTest {

    @Test
    void mermaidListsEntitiesThenEachRelationshipOnce() {
        List<EntityModel> models = List.of(
            new EntityModel(
                "Author",
                List.of(new Field("name", "String", true)),
                List.of(new Relationship("books", "one-to-many", "Book", "author", false, false, true))
            ),
            new EntityModel(
                "Book",
                List.of(new Field("title", "String", false), new Field("status", "Status", false)),
                List.of(
                    new Relationship("owner", "many-to-one", "User", null, false, true),
                    new Relationship("tags", "many-to-many", "Tag", "books", false, false),
                    new Relationship("cover", "one-to-one", "Cover", null, false, false),
                    new Relationship("publisher", "many-to-one", "Publisher", null, true, false),
                    new Relationship("isbn", "one-to-one", "Isbn", null, true, false)
                )
            ),
            new EntityModel("Tag", List.of(), List.of()),
            new EntityModel("Cover", List.of(), List.of())
        );
        assertThat(McpDiagramTools.mermaid(models)).isEqualTo(
            """
            erDiagram
              Author {
                String name "required"
              }
              Book {
                String title
                Status status
              }
              Tag
              Cover
              Author ||--o{ Book : "books / author"
              Book }o--o| User : "owner"
              Book }o--o{ Tag : "tags / books"
              Book |o--o| Cover : "cover"
              Book }o--|| Publisher : "publisher"
              Book |o--|| Isbn : "isbn"
            """
        );
    }

    @Test
    void appIsServedFromTheClasspath() {
        McpApps.App app = McpApps.find(McpApps.JDL_DIAGRAM_URI).orElseThrow();
        assertThat(app.html()).contains("ui/initialize").doesNotContain("<script src");
        assertThat(app.size()).isPositive();
        assertThat(McpApps.toolMeta(app.uri())).containsEntry("ui/resourceUri", app.uri());
    }

    @Test
    void theDeclaringEndIsOptionalUnlessTheInverseSideIsRequired() {
        assertThat(McpDiagramTools.cardinality("one-to-many", false, false)).isEqualTo("|o--o{");
        assertThat(McpDiagramTools.cardinality("one-to-many", false, true)).isEqualTo("||--o{");
        assertThat(McpDiagramTools.cardinality("one-to-one", true, true)).isEqualTo("||--||");
        assertThat(McpDiagramTools.cardinality("many-to-one", false, false)).isEqualTo("}o--o|");
        assertThat(McpDiagramTools.cardinality("one-to-many", true, false)).isEqualTo("|o--o{");
        assertThat(McpDiagramTools.cardinality("many-to-one", false, true)).isEqualTo("}o--o|");
        assertThat(McpDiagramTools.cardinality("many-to-many", true, true)).isEqualTo("}o--o{");
    }
}
