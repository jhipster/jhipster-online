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

import static io.github.jhipster.online.mcp.JsonSchemas.any;
import static io.github.jhipster.online.mcp.JsonSchemas.array;
import static io.github.jhipster.online.mcp.JsonSchemas.bool;
import static io.github.jhipster.online.mcp.JsonSchemas.enumeration;
import static io.github.jhipster.online.mcp.JsonSchemas.integer;
import static io.github.jhipster.online.mcp.JsonSchemas.nullable;
import static io.github.jhipster.online.mcp.JsonSchemas.object;
import static io.github.jhipster.online.mcp.JsonSchemas.openObject;
import static io.github.jhipster.online.mcp.JsonSchemas.props;
import static io.github.jhipster.online.mcp.JsonSchemas.string;

import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.domain.GenerationTask;
import io.github.jhipster.online.domain.GitCompany;
import io.github.jhipster.online.domain.JdlMetadata;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.domain.enums.GitProvider;
import io.github.jhipster.online.repository.GitCompanyRepository;
import io.github.jhipster.online.repository.UserRepository;
import io.github.jhipster.online.security.SecurityUtils;
import io.github.jhipster.online.security.mcp.McpScopes;
import io.github.jhipster.online.service.GenerationTaskService;
import io.github.jhipster.online.service.GeneratorDescribeService;
import io.github.jhipster.online.service.GithubService;
import io.github.jhipster.online.service.GitlabService;
import io.github.jhipster.online.service.JdlMetadataService;
import io.github.jhipster.online.service.JdlValidationService;
import io.github.jhipster.online.service.RateLimitService;
import io.github.jhipster.online.util.SanitizeInputs;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * The tools that read, validate and save, and never run a long generation: JDL validation, generator
 * options, JDL models, Git repositories and tasks.
 */
@Component
public class McpReadTools implements McpToolProvider {

    private static final Logger log = LoggerFactory.getLogger(McpReadTools.class);

    static final int MAX_MODEL_NAME = 100;

    /** The JDL column holds at most this many characters. */
    static final int MAX_SAVED_JDL_CHARS = 200_000;

    static final int MAX_LOG_LINES = 200;

    private final JdlValidationService jdlValidationService;

    private final GeneratorDescribeService generatorDescribeService;

    private final JdlMetadataService jdlMetadataService;

    private final GenerationTaskService generationTaskService;

    private final RateLimitService rateLimitService;

    private final UserRepository userRepository;

    private final GitCompanyRepository gitCompanyRepository;

    private final GithubService githubService;

    private final GitlabService gitlabService;

    private final ApplicationProperties applicationProperties;

    private final ObjectMapper objectMapper;

    private final TransactionTemplate readOnlyTransaction;

    public McpReadTools(
        JdlValidationService jdlValidationService,
        GeneratorDescribeService generatorDescribeService,
        JdlMetadataService jdlMetadataService,
        GenerationTaskService generationTaskService,
        RateLimitService rateLimitService,
        UserRepository userRepository,
        GitCompanyRepository gitCompanyRepository,
        GithubService githubService,
        GitlabService gitlabService,
        ApplicationProperties applicationProperties,
        ObjectMapper objectMapper,
        PlatformTransactionManager transactionManager
    ) {
        this.jdlValidationService = jdlValidationService;
        this.generatorDescribeService = generatorDescribeService;
        this.jdlMetadataService = jdlMetadataService;
        this.generationTaskService = generationTaskService;
        this.rateLimitService = rateLimitService;
        this.userRepository = userRepository;
        this.gitCompanyRepository = gitCompanyRepository;
        this.githubService = githubService;
        this.gitlabService = gitlabService;
        this.applicationProperties = applicationProperties;
        this.objectMapper = objectMapper;
        this.readOnlyTransaction = new TransactionTemplate(transactionManager);
        this.readOnlyTransaction.setReadOnly(true);
    }

    @Override
    public List<McpToolDefinition> tools() {
        return List.of(validateJdl(), describeOptions(), listJdlModels(), getJdlModel(), saveJdlModel(), listGitRepositories(), getTask());
    }

    // validate_jdl

    private McpToolDefinition validateJdl() {
        Map<String, Object> application = object(
            props("baseName", string(null), "applicationType", string(null), "entities", array(null, string(null))),
            "baseName",
            "applicationType",
            "entities"
        );
        return new McpToolDefinition(
            "validate_jdl",
            "Validate JDL",
            "Check JHipster JDL with the generator's own parser (JHipster " +
                generatorVersion() +
                ") and return its errors, or the applications and entities it describes. Nothing is generated or saved. " +
                "Call it after every change to a JDL, before saving it or generating from it. JDL with only entities is checked " +
                "against a placeholder application. Reserved names and blueprint-specific problems only show up at generation.",
            object(props("jdl", string("The whole JDL text, at most 256 KiB in UTF-8 bytes.", JdlValidationService.MAX_JDL_BYTES)), "jdl"),
            object(
                props(
                    "valid",
                    bool("Whether the generator accepted the JDL."),
                    "errors",
                    array("The generator's error messages.", string(null)),
                    "warnings",
                    array("The generator's warnings.", string(null)),
                    "applications",
                    array("Applications declared by application blocks.", application),
                    "entities",
                    array("Every entity found, sorted.", string(null))
                ),
                "valid",
                "errors",
                "warnings",
                "applications",
                "entities"
            ),
            Set.of(),
            true,
            this::callValidateJdl
        );
    }

    private McpToolResult callValidateJdl(McpCaller caller, Map<String, Object> arguments) {
        String jdl = new McpArguments(arguments).requiredString("jdl");
        JdlValidationService.checkSize(jdl);
        rateLimitService.consumeGeneratorCall(caller.login());
        JdlValidationService.Result result;
        try {
            result = jdlValidationService.validate(jdl);
        } catch (IOException e) {
            log.info("JDL validation could not run: {}", e.getMessage());
            return McpToolResult.error(generatorUnavailable(e));
        }
        Map<String, Object> structured = new LinkedHashMap<>();
        structured.put("valid", result.valid());
        structured.put("errors", result.errors());
        structured.put("warnings", result.warnings());
        List<Map<String, Object>> applications = new ArrayList<>();
        for (JdlValidationService.Application app : result.applications()) {
            applications.add(Map.of("baseName", app.baseName(), "applicationType", app.applicationType(), "entities", app.entities()));
        }
        structured.put("applications", applications);
        structured.put("entities", result.entities());
        String text;
        if (result.valid()) {
            text =
                "The JDL is valid: " +
                (applications.isEmpty() ? "no application block" : applications.size() + " application(s)") +
                ", " +
                result.entities().size() +
                " entit" +
                (result.entities().size() == 1 ? "y" : "ies") +
                (result.entities().isEmpty() ? "" : " (" + String.join(", ", result.entities()) + ")") +
                "." +
                (result.warnings().isEmpty() ? "" : "\nWarnings:\n- " + String.join("\n- ", result.warnings()));
        } else {
            text = "The JDL is not valid:\n- " + String.join("\n- ", result.errors());
        }
        return McpToolResult.ok(text, structured);
    }

    // describe_options

    private McpToolDefinition describeOptions() {
        Map<String, Object> config = openObject(
            props(
                "name",
                string(null),
                "description",
                string(null),
                "type",
                string(null),
                "choices",
                any("Allowed values, when the option has a fixed list."),
                "default",
                any("Default value."),
                "cliOption",
                string(null),
                "scope",
                string(null)
            ),
            "name"
        );
        return new McpToolDefinition(
            "describe_options",
            "Describe JHipster options",
            "List the options a JHipster generator accepts (JHipster " +
                generatorVersion() +
                "), as `jhipster describe <generator> --json` prints them: name, description, type, allowed values and default. " +
                "The application options are the keys of a JDL `config { }` block and of `.yo-rc.json`. Pass `config` to look up " +
                "one option, such as prodDatabaseType, before using a value you are not sure of.",
            object(
                props(
                    "generator",
                    string("Generator to describe, such as app (default), server, client, angular, spring-boot, ci-cd.", 81),
                    "config",
                    string("One option name to look up, such as prodDatabaseType.", 100)
                )
            ),
            object(
                props(
                    "generator",
                    string(null),
                    "description",
                    string(null),
                    "configs",
                    array("The options, or the one asked for.", config)
                ),
                "generator",
                "description",
                "configs"
            ),
            Set.of(),
            true,
            this::callDescribeOptions
        );
    }

    private McpToolResult callDescribeOptions(McpCaller caller, Map<String, Object> arguments) {
        McpArguments args = new McpArguments(arguments);
        String generator = Optional.ofNullable(args.optionalString("generator", 81))
            .filter(name -> !name.isBlank())
            .orElse(GeneratorDescribeService.DEFAULT_GENERATOR);
        String configName = args.optionalString("config", 100);
        if (!GeneratorDescribeService.isValidGeneratorName(generator)) {
            throw new IllegalArgumentException("'" + generator + "' is not a generator name.");
        }
        if (generatorDescribeService.cached(generator).isEmpty()) {
            rateLimitService.consumeGeneratorCall(caller.login());
        }
        GeneratorDescribeService.Description description;
        try {
            description = generatorDescribeService.describe(generator);
        } catch (IOException e) {
            log.info("jhipster describe could not run: {}", e.getMessage());
            return McpToolResult.error(generatorUnavailable(e));
        }
        List<Map<String, Object>> configs = description.configs();
        if (configName != null && !configName.isBlank()) {
            Optional<Map<String, Object>> config = description.config(configName);
            if (config.isEmpty()) {
                throw new IllegalArgumentException(
                    "The " +
                        generator +
                        " generator has no option named '" +
                        configName +
                        "'. Call describe_options without `config` to list them (names are case-sensitive)."
                );
            }
            configs = List.of(config.get());
        }
        Map<String, Object> structured = new LinkedHashMap<>();
        structured.put("generator", generator);
        structured.put("description", description.description());
        structured.put("configs", configs);
        String text;
        try {
            text = configs.size() == 1 ? objectMapper.writeValueAsString(configs.get(0)) : summary(generator, configs);
        } catch (JacksonException e) {
            text = summary(generator, configs);
        }
        return McpToolResult.ok(text, structured);
    }

    private static String summary(String generator, List<Map<String, Object>> configs) {
        StringBuilder text = new StringBuilder(configs.size() + " options of the " + generator + " generator:\n");
        for (Map<String, Object> config : configs) {
            text.append("- ").append(config.get("name"));
            if (config.get("choices") != null) {
                text.append(" ").append(config.get("choices"));
            }
            if (config.get("description") != null) {
                text.append(": ").append(config.get("description"));
            }
            text.append('\n');
        }
        return text.toString();
    }

    // list_jdl_models, get_jdl_model, save_jdl_model

    private Map<String, Object> modelSchema(boolean withJdl) {
        Map<String, Object> properties = props(
            "id",
            string(null),
            "name",
            string(null),
            "public",
            bool("Whether anyone with the link can read it."),
            "updatedDate",
            nullable(string(null)),
            "url",
            string("The model in JDL Studio.")
        );
        if (withJdl) {
            properties.put("owned", bool("Whether the caller owns it and can update it."));
            properties.put("jdl", string(null));
            return object(properties, "id", "name", "public", "url", "owned", "jdl");
        }
        return object(properties, "id", "name", "public", "url");
    }

    private Map<String, Object> model(JdlMetadata jdlMetadata) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("id", jdlMetadata.getId());
        // The website can save a model without a name; the output schema requires one. The same name as a new model's.
        model.put("name", jdlMetadata.getName() == null || jdlMetadata.getName().isBlank() ? "New JDL Model" : jdlMetadata.getName());
        model.put("public", Boolean.TRUE.equals(jdlMetadata.isIsPublic()));
        model.put("updatedDate", jdlMetadata.getUpdatedDate() == null ? null : jdlMetadata.getUpdatedDate().toString());
        model.put("url", studioUrl(jdlMetadata.getId()));
        return model;
    }

    private McpToolDefinition listJdlModels() {
        return new McpToolDefinition(
            "list_jdl_models",
            "List my JDL models",
            "List the JDL models saved in the user's JHipster Online account (the ones JDL Studio shows), most recently updated first.",
            object(props()),
            object(props("models", array(null, modelSchema(false))), "models"),
            Set.of(McpScopes.JDL_READ),
            true,
            (caller, arguments) -> {
                User user = user(caller);
                List<JdlMetadata> models = new ArrayList<>(jdlMetadataService.findAllForUser(user));
                models.sort(Comparator.comparing(JdlMetadata::getUpdatedDate, Comparator.nullsLast(Comparator.reverseOrder())));
                List<Map<String, Object>> list = models.stream().map(this::model).toList();
                StringBuilder text = new StringBuilder(list.isEmpty() ? "No saved JDL model." : list.size() + " saved JDL model(s):\n");
                for (Map<String, Object> model : list) {
                    text.append("- ").append(model.get("name")).append(" (id ").append(model.get("id")).append(")\n");
                }
                return McpToolResult.ok(text.toString(), Map.of("models", list));
            }
        );
    }

    private McpToolDefinition getJdlModel() {
        return new McpToolDefinition(
            "get_jdl_model",
            "Read a JDL model",
            "Read a JDL model saved in JHipster Online: one of the user's own, or a public one shared by link.",
            object(props("modelId", string("The model id, from list_jdl_models or a JDL Studio link.", 255)), "modelId"),
            modelSchema(true),
            Set.of(McpScopes.JDL_READ),
            true,
            (caller, arguments) -> {
                String id = new McpArguments(arguments).requiredString("modelId");
                JdlMetadataService.ReadableModel readable = jdlMetadataService
                    .findReadableWithContent(id, caller.login())
                    .orElseThrow(() -> new IllegalArgumentException("No JDL model " + id + " that you can read."));
                JdlMetadata jdlMetadata = readable.metadata();
                String content = readable.content();
                if (content == null) {
                    throw new IllegalArgumentException("JDL model " + id + " has no saved content.");
                }
                Map<String, Object> model = model(jdlMetadata);
                model.put("owned", jdlMetadata.getUser() != null && caller.login().equals(jdlMetadata.getUser().getLogin()));
                model.put("jdl", content);
                return McpToolResult.ok("JDL model \"" + jdlMetadata.getName() + "\" (id " + id + "):\n\n" + content, model);
            }
        );
    }

    private McpToolDefinition saveJdlModel() {
        return new McpToolDefinition(
            "save_jdl_model",
            "Save a JDL model",
            "Save JDL in the user's JHipster Online account, where it opens in JDL Studio. Without modelId it creates a new " +
                "private model; with modelId it replaces the content of a model the user owns, so only pass modelId when the user " +
                "wants that model overwritten. Validate the JDL with validate_jdl first. Never save secrets: a model can be made public.",
            object(
                props(
                    "name",
                    string("Model name: letters, digits and spaces, at most " + MAX_MODEL_NAME + " characters.", MAX_MODEL_NAME),
                    "jdl",
                    string("The whole JDL text.", MAX_SAVED_JDL_CHARS),
                    "modelId",
                    string("Id of an existing model of the user to overwrite.", 255),
                    "public",
                    bool("Make the model readable by anyone with its link. Defaults to private for a new model, unchanged on update.")
                ),
                "name",
                "jdl"
            ),
            object(
                props(
                    "id",
                    string(null),
                    "name",
                    string(null),
                    "public",
                    bool(null),
                    "created",
                    bool("True for a new model, false for an update."),
                    "url",
                    string("The model in JDL Studio.")
                ),
                "id",
                "name",
                "public",
                "created",
                "url"
            ),
            Set.of(McpScopes.JDL_WRITE),
            false,
            this::callSaveJdlModel
        );
    }

    private McpToolResult callSaveJdlModel(McpCaller caller, Map<String, Object> arguments) {
        McpArguments args = new McpArguments(arguments);
        String name = args.requiredString("name").strip();
        String jdl = args.requiredString("jdl");
        String modelId = args.optionalString("modelId");
        Boolean isPublic = args.optionalBoolean("public");
        if (name.length() > MAX_MODEL_NAME || !SanitizeInputs.isLettersNumbersAndSpaces(name)) {
            throw new IllegalArgumentException("The name must be letters, digits and spaces, at most " + MAX_MODEL_NAME + " characters.");
        }
        if (jdl.length() > MAX_SAVED_JDL_CHARS) {
            throw new IllegalArgumentException("The JDL is longer than " + MAX_SAVED_JDL_CHARS + " characters.");
        }
        JdlMetadata saved;
        boolean created = modelId == null || modelId.isBlank();
        if (created) {
            saved = jdlMetadataService.createJdl(name, jdl, Boolean.TRUE.equals(isPublic));
        } else {
            saved = jdlMetadataService
                .updateOwned(modelId, caller.login(), name, jdl, isPublic)
                .orElseThrow(() ->
                    new IllegalArgumentException("No JDL model " + modelId + " that you own. Leave modelId out to create one.")
                );
        }
        boolean savedPublic = Boolean.TRUE.equals(saved.isIsPublic());
        Map<String, Object> structured = new LinkedHashMap<>();
        structured.put("id", saved.getId());
        structured.put("name", saved.getName());
        structured.put("public", savedPublic);
        structured.put("created", created);
        structured.put("url", studioUrl(saved.getId()));
        return McpToolResult.ok(
            (created ? "Saved a new" : "Updated the") +
                (savedPublic ? " public" : " private") +
                " JDL model \"" +
                saved.getName() +
                "\" (id " +
                saved.getId() +
                "): " +
                studioUrl(saved.getId()),
            structured
        );
    }

    // list_git_repositories

    private McpToolDefinition listGitRepositories() {
        return new McpToolDefinition(
            "list_git_repositories",
            "List my Git repositories",
            "List the GitHub or GitLab organizations, or the repositories of one organization, that JHipster Online can reach " +
                "with the account the user linked. The list is JHipster Online's copy, refreshed from the website. When no account " +
                "is linked, the result has linked=false and the page where the user links one.",
            object(
                props(
                    "provider",
                    enumeration("Git provider.", List.of("github", "gitlab")),
                    "organization",
                    string("Organization (or user, or GitLab group) whose repositories to list. Leave out to list organizations.", 255)
                ),
                "provider"
            ),
            object(
                props(
                    "provider",
                    string(null),
                    "linked",
                    bool("Whether the user linked an account of this provider."),
                    "linkUrl",
                    string("Where the user links or refreshes their account."),
                    "organizations",
                    array(null, object(props("name", string(null), "repositoryCount", integer(null)), "name", "repositoryCount")),
                    "organization",
                    string(null),
                    "repositories",
                    array(null, string(null))
                ),
                "provider",
                "linked",
                "linkUrl"
            ),
            Set.of(McpScopes.GIT_READ),
            true,
            this::callListGitRepositories
        );
    }

    private McpToolResult callListGitRepositories(McpCaller caller, Map<String, Object> arguments) {
        McpArguments args = new McpArguments(arguments);
        String providerName = args.requiredString("provider");
        GitProvider provider = GitProvider.getGitProviderByValue(providerName).orElseThrow(() ->
            new IllegalArgumentException("provider must be github or gitlab.")
        );
        String organization = args.optionalString("organization", 255);
        boolean enabled = provider == GitProvider.GITHUB ? githubService.isEnabled() : gitlabService.isEnabled();
        String label = provider == GitProvider.GITHUB ? "GitHub" : "GitLab";
        if (!enabled) {
            throw new IllegalArgumentException(label + " is not configured on this JHipster Online server.");
        }
        String linkUrl = applicationProperties.getMcp().getIssuer() + "/git";
        Map<String, Object> structured = readOnlyTransaction.execute(status -> {
            User user = user(caller);
            String token = provider == GitProvider.GITHUB ? user.getGithubOAuthToken() : user.getGitlabOAuthToken();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("provider", provider.getValue());
            result.put("linked", token != null && !token.isBlank());
            result.put("linkUrl", linkUrl);
            if (!((Boolean) result.get("linked"))) {
                return result;
            }
            List<GitCompany> companies = new ArrayList<>(gitCompanyRepository.findAllByUserAndGitProvider(user, provider.getValue()));
            companies.sort(Comparator.comparing(GitCompany::getName, String.CASE_INSENSITIVE_ORDER));
            if (organization == null || organization.isBlank()) {
                List<Map<String, Object>> organizations = new ArrayList<>();
                for (GitCompany company : companies) {
                    int count = company.getGitProjects() == null ? 0 : company.getGitProjects().size();
                    organizations.add(Map.of("name", company.getName(), "repositoryCount", count));
                }
                result.put("organizations", organizations);
            } else {
                GitCompany company = companies
                    .stream()
                    .filter(candidate -> candidate.getName().equals(organization))
                    .findFirst()
                    .orElseThrow(() ->
                        new IllegalArgumentException(
                            "No " + label + " organization named '" + organization + "' is linked. Call without organization to list them."
                        )
                    );
                List<String> repositories = company.getGitProjects() == null ? List.of() : new ArrayList<>(company.getGitProjects());
                repositories.sort(String.CASE_INSENSITIVE_ORDER);
                result.put("organization", company.getName());
                result.put("repositories", repositories);
            }
            return result;
        });
        String text;
        if (!((Boolean) structured.get("linked"))) {
            text = "No " + label + " account is linked to JHipster Online. Ask the user to link one at " + linkUrl;
        } else if (structured.containsKey("repositories")) {
            @SuppressWarnings("unchecked")
            List<String> repositories = (List<String>) structured.get("repositories");
            text = repositories.size() + " repositories in " + structured.get("organization") + ": " + String.join(", ", repositories);
        } else {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> organizations = (List<Map<String, Object>>) structured.get("organizations");
            text = organizations.isEmpty()
                ? "No " + label + " organization is linked. The user can refresh the list at " + linkUrl
                : organizations.size() +
                  " " +
                  label +
                  " organization(s): " +
                  String.join(
                      ", ",
                      organizations
                          .stream()
                          .map(org -> org.get("name") + " (" + org.get("repositoryCount") + ")")
                          .toList()
                  );
        }
        return McpToolResult.ok(text, structured);
    }

    // get_task

    private McpToolDefinition getTask() {
        return new McpToolDefinition(
            "get_task",
            "Get a task",
            "Read the status of a long-running task started by create_app, apply_jdl_to_repo or add_ci_cd: queued, running, " +
                "succeeded, failed or cancelled, its result (repository, pull request or download URL) and the end of its log. " +
                "Call it again every few seconds until the status is final. Needs the scopes of the tool that started the task.",
            object(props("taskId", string("The task id the starting tool returned.", 255)), "taskId"),
            object(
                props(
                    "taskId",
                    string(null),
                    "tool",
                    string(null),
                    "status",
                    enumeration(null, List.of("queued", "running", "succeeded", "failed", "cancelled")),
                    "finished",
                    bool(null),
                    "createdDate",
                    string(null),
                    "finishedDate",
                    nullable(string(null)),
                    "result",
                    any("What the task produced, once it ends."),
                    "log",
                    string("The last " + MAX_LOG_LINES + " lines of the log.")
                ),
                "taskId",
                "tool",
                "status",
                "finished",
                "createdDate",
                "log"
            ),
            Set.of(),
            true,
            (caller, arguments) -> {
                String id = new McpArguments(arguments).requiredString("taskId");
                GenerationTask task = generationTaskService
                    .findForUser(id, caller.login())
                    .orElseThrow(() -> new IllegalArgumentException("No task " + id + " of yours. Tasks are kept 7 days."));
                // The endpoint already answered 403 insufficient_scope for a token without the task's scopes; this
                // guards any other path, and a task created between that check and this read
                Set<String> taskScopes = taskScopes(task);
                if (!caller.hasScopes(taskScopes)) {
                    return McpToolResult.error(
                        "Reading this " +
                            task.getTool() +
                            " task needs the " +
                            String.join(" and ", taskScopes.stream().sorted().toList()) +
                            " scopes, which this access token does not grant."
                    );
                }
                Map<String, Object> structured = new LinkedHashMap<>();
                String status = task.getStatus().name().toLowerCase(Locale.ROOT);
                structured.put("taskId", task.getId());
                structured.put("tool", task.getTool());
                structured.put("status", status);
                structured.put("finished", task.getStatus().isFinished());
                structured.put("createdDate", task.getCreatedDate().toString());
                structured.put("finishedDate", task.getFinishedDate() == null ? null : task.getFinishedDate().toString());
                structured.put("result", parseResult(task.getResult()));
                structured.put("log", lastLines(task.getLog(), MAX_LOG_LINES));
                return McpToolResult.ok(
                    "Task " +
                        task.getId() +
                        " (" +
                        task.getTool() +
                        ") is " +
                        status +
                        "." +
                        (structured.get("result") == null ? "" : "\nResult: " + task.getResult()),
                    structured
                );
            },
            this::getTaskScopes,
            null
        );
    }

    /** The scopes the tool that started a task needs, at least: reading the task needs them too. */
    static Set<String> taskScopes(String tool) {
        return switch (tool) {
            case "apply_jdl_to_repo", "add_ci_cd" -> Set.of(McpScopes.APP_GENERATE, McpScopes.GIT_WRITE);
            default -> Set.of(McpScopes.APP_GENERATE);
        };
    }

    /**
     * The scopes reading a task needs: those recorded when it started (create_app records git:write for a repository
     * target), or those of its tool for a task that recorded none.
     */
    static Set<String> taskScopes(GenerationTask task) {
        String recorded = task.getRequiredScopes();
        return recorded == null || recorded.isBlank() ? taskScopes(task.getTool()) : Set.of(recorded.strip().split("\\s+"));
    }

    /**
     * The scopes a get_task call needs, from the caller's task: the endpoint answers 403 insufficient_scope, with
     * these scopes in its challenge, to a token that lacks them. None when the caller has no such task, so the call
     * goes on and says that the task is unknown.
     */
    private Set<String> getTaskScopes(Map<String, Object> arguments) {
        Object id = arguments == null ? null : arguments.get("taskId");
        String login = SecurityUtils.getCurrentUserLogin().orElse(null);
        if (!(id instanceof String taskId) || login == null) {
            return Set.of();
        }
        return generationTaskService.findForUser(taskId, login).map(McpReadTools::taskScopes).orElse(Set.of());
    }

    private Object parseResult(String result) {
        if (result == null || result.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(result, Object.class);
        } catch (JacksonException e) {
            return result;
        }
    }

    /** What to tell the caller when the generator could not run, without server details. */
    static String generatorUnavailable(IOException e) {
        if (e instanceof io.github.jhipster.online.service.GeneratorQueue.GeneratorBusyException) {
            return "The generator is busy. Retry in a minute.";
        }
        if (e.getMessage() != null && e.getMessage().contains("took longer than")) {
            return "The generator took too long on this input. Split it or simplify it, then retry.";
        }
        return "The generator could not run. Retry in a minute.";
    }

    static String lastLines(String text, int lines) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String[] all = text.split("\\R", -1);
        // A final line break ends the last line; it does not start an empty one.
        int length = all.length > 1 && all[all.length - 1].isEmpty() ? all.length - 1 : all.length;
        all = java.util.Arrays.copyOf(all, length);
        int start = Math.max(0, all.length - lines);
        return String.join("\n", java.util.Arrays.copyOfRange(all, start, all.length));
    }

    // helpers

    private User user(McpCaller caller) {
        return userRepository
            .findOneByLogin(caller.login())
            .orElseThrow(() -> new IllegalArgumentException("Your JHipster Online account no longer exists."));
    }

    private String studioUrl(String id) {
        return applicationProperties.getMcp().getIssuer() + "/jdl-studio/#!/view/" + id;
    }

    /**
     * The generator version of the Docker image Online runs; the served skills state the same version.
     * {@code GeneratorVersionConsistencyTest} checks it against the Dockerfile and the skills.
     */
    static String generatorVersion() {
        return "9.5.0";
    }
}
