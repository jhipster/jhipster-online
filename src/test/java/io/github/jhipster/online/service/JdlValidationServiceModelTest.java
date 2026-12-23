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

import io.github.jhipster.online.service.JdlValidationService.EntityModel;
import io.github.jhipster.online.service.JdlValidationService.Field;
import io.github.jhipster.online.service.JdlValidationService.Relationship;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Reads entities as JHipster 9.5 writes them to .jhipster/*.json with --json-only. */
class JdlValidationServiceModelTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void keepsTheDeclaringSideAndResolvesEntityNames() {
        String book = """
        {"name":"Book","fields":[
          {"fieldName":"title","fieldType":"String","fieldValidateRules":["required"]},
          {"fieldName":"status","fieldType":"Status","fieldValues":"DRAFT,PUBLISHED"}],
         "relationships":[
          {"otherEntityField":"login","otherEntityName":"user","relationshipName":"owner","relationshipSide":"left",
           "relationshipType":"many-to-one","relationshipWithBuiltInEntity":true},
          {"otherEntityName":"orderLine","otherEntityRelationshipName":"books","relationshipName":"lines",
           "relationshipSide":"left","relationshipType":"many-to-many"},
          {"otherEntityName":"author","otherEntityRelationshipName":"books","relationshipName":"author",
           "relationshipSide":"right","relationshipType":"many-to-one","relationshipValidateRules":"required"}]}
        """;
        String author = """
        {"name":"Author","fields":[],"relationships":[
          {"otherEntityName":"book","otherEntityRelationshipName":"author","relationshipName":"books",
           "relationshipSide":"left","relationshipType":"one-to-many","relationshipValidateRules":["required"]}]}
        """;
        Map<String, EntityModel> models = new TreeMap<>();
        models.put("Book", JdlValidationService.readModel(JSON.readTree(book), "Book"));
        models.put("Author", JdlValidationService.readModel(JSON.readTree(author), "Author"));
        models.put("OrderLine", new EntityModel("OrderLine", List.of(), List.of()));

        List<EntityModel> resolved = JdlValidationService.resolveNames(models);

        assertThat(resolved).extracting(EntityModel::name).containsExactly("Author", "Book", "OrderLine");
        EntityModel bookModel = resolved.get(1);
        assertThat(bookModel.fields()).containsExactly(new Field("title", "String", true), new Field("status", "Status", false));
        assertThat(bookModel.relationships()).containsExactly(
            new Relationship("owner", "many-to-one", "User", null, false, true),
            new Relationship("lines", "many-to-many", "OrderLine", "books", false, false)
        );
        assertThat(resolved.get(0).relationships()).containsExactly(
            new Relationship("books", "one-to-many", "Book", "author", true, false, true)
        );
    }

    @Test
    void commentsAreRemovedInLinearTime() {
        assertThat(JdlValidationService.hasApplicationBlock("/* application { } */ entity A")).isFalse();
        assertThat(JdlValidationService.hasApplicationBlock("// application {\napplication { config { } }")).isTrue();
        assertThat(JdlValidationService.withoutComments("a /* b */ c // d\ne /* f")).isEqualTo("a   c  \ne  ");
        String hostile = "/*".repeat(128 * 1024);
        long start = System.nanoTime();
        JdlValidationService.hasApplicationBlock(hostile);
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(1000);
    }

    @Test
    void anApplicationBlockInsideALiteralIsNotABlock() {
        assertThat(JdlValidationService.hasApplicationBlock("entity A { code String pattern(/application {/) }")).isFalse();
        assertThat(JdlValidationService.hasApplicationBlock("entity A { code String pattern(/a\\/application {/) }")).isFalse();
        assertThat(JdlValidationService.hasApplicationBlock("/** \"application { \" */ entity A")).isFalse();
        assertThat(JdlValidationService.hasApplicationBlock("entity A { code String pattern(/x/) }\napplication { config { } }")).isTrue();
        assertThat(JdlValidationService.hasApplicationBlock("application { config { baseName \"a/b\" } }")).isTrue();
        // A regular expression runs to the last slash on its line, as the generator lexes it: an inner slash does not
        // open another one that would hide the rest of the line
        assertThat(
            JdlValidationService.hasApplicationBlock(
                "entity A { code String pattern(/a/b/) } application { config { baseName demo } entities * }"
            )
        ).isTrue();
        assertThat(JdlValidationService.hasApplicationBlock("entity A { code String pattern(/a/ application { /) }")).isFalse();
        assertThat(
            JdlValidationService.hasApplicationBlock("entity A { code String pattern(/a/b/) }\napplication { config { baseName demo } }")
        ).isTrue();
        // Line comments and directive lines go before the literals, as the generator's reader removes them: a slash or a
        // quote in them opens nothing
        assertThat(
            JdlValidationService.hasApplicationBlock(
                "entity A { code String pattern(/a/) } application { config { baseName demo } entities * } // trailing /"
            )
        ).isTrue();
        assertThat(JdlValidationService.hasApplicationBlock("entity A { code String pattern(/x/) } // see a/b application {")).isFalse();
        assertThat(JdlValidationService.hasApplicationBlock("# \"\napplication { config { baseName demo } }\n# \"")).isTrue();
        assertThat(JdlValidationService.hasApplicationBlock("#application { config { } }\nentity A")).isFalse();
        assertThat(JdlValidationService.hasApplicationBlock("entity A { name String }\r# \"\rapplication { config { } }\r# \"")).isTrue();
        for (String unit : List.of("\"/", "/\n", "/\r", "a/")) {
            String text = unit.repeat(128 * 1024);
            long begin = System.nanoTime();
            JdlValidationService.hasApplicationBlock(text);
            assertThat((System.nanoTime() - begin) / 1_000_000)
                .as(unit)
                .isLessThan(1000);
        }
        String hostile = "\"/".repeat(128 * 1024);
        long start = System.nanoTime();
        JdlValidationService.hasApplicationBlock(hostile);
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(1000);
    }
}
