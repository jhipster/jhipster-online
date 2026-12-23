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

/** The server instructions, which MCP hosts put in the agent's context. */
final class McpInstructions {

    private McpInstructions() {}

    static final String TEXT = """
    JHipster Online runs the JHipster generator for you: no shell or local install is needed.

    Skills (MCP Skills extension; also readable as resources under skill://jhipster/ and as prompts of the same name):
    - jdl (skill://jhipster/jdl/SKILL.md): write, read or fix JDL. Read it before writing any JDL.
    - online-new-app (skill://jhipster/online-new-app/SKILL.md): create a new JHipster application.
    - online-entities (skill://jhipster/online-entities/SKILL.md): change the entities of an app on GitHub or GitLab through a pull request.
    - online-ci-cd (skill://jhipster/online-ci-cd/SKILL.md): add a CI/CD pipeline to an app on GitHub or GitLab.

    Tools:
    - validate_jdl after every JDL change; describe_options before using an option value you are not sure of.
    - list_jdl_models, get_jdl_model and save_jdl_model work with the models saved in the user's account (JDL Studio).
    - list_git_repositories shows the GitHub and GitLab organizations and repositories the user linked.
    - create_app, apply_jdl_to_repo and add_ci_cd (when this server offers them) run the generator and return a task at once: poll get_task until its status is final. Changes to an existing repository arrive as a pull or merge request against its default branch.
    - show_jdl_diagram draws a JDL's entities and relationships when the user wants to see or review a model (a diagram in hosts with MCP Apps, Mermaid text otherwise).
    - search_docs (when this server offers it) searches the JHipster documentation (jhipster.tech) and returns sections with links to cite.
    - upgrade_advisor reads an existing app's .yo-rc.json and package.json and lists the steps to upgrade it; the user runs them on their machine.
    - A download link from create_app is valid a few minutes and works for anyone who has it: give it to the user only.

    Show the user the JDL and get their go-ahead before anything that writes to their account or repositories.
    """;
}
