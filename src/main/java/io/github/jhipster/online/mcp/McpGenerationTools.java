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

import static io.github.jhipster.online.mcp.JsonSchemas.bool;
import static io.github.jhipster.online.mcp.JsonSchemas.enumeration;
import static io.github.jhipster.online.mcp.JsonSchemas.object;
import static io.github.jhipster.online.mcp.JsonSchemas.props;
import static io.github.jhipster.online.mcp.JsonSchemas.string;

import io.github.jhipster.online.config.ApplicationProperties;
import io.github.jhipster.online.domain.GitCompany;
import io.github.jhipster.online.domain.User;
import io.github.jhipster.online.domain.enums.GitProvider;
import io.github.jhipster.online.repository.GitCompanyRepository;
import io.github.jhipster.online.repository.UserRepository;
import io.github.jhipster.online.security.mcp.McpScopes;
import io.github.jhipster.online.service.DownloadLinkService;
import io.github.jhipster.online.service.GenerationTaskService;
import io.github.jhipster.online.service.GeneratorQueue.GeneratorBusyException;
import io.github.jhipster.online.service.GithubService;
import io.github.jhipster.online.service.GitlabService;
import io.github.jhipster.online.service.JdlMetadataService;
import io.github.jhipster.online.service.JdlValidationService;
import io.github.jhipster.online.service.LogsService;
import io.github.jhipster.online.service.McpGenerationService;
import io.github.jhipster.online.service.McpGenerationService.Repository;
import io.github.jhipster.online.service.RateLimitService;
import io.github.jhipster.online.service.enums.CiCdTool;
import jakarta.annotation.PreDestroy;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.kohsuke.github.HttpException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The long-running tools, which run the generator and write to Git: {@code create_app}, {@code apply_jdl_to_repo}
 * and {@code add_ci_cd}. Each checks its input, reserves a task against the user's quota and returns the task at
 * once; the work runs on a small pool of its own and ends by marking the task succeeded (with what it produced) or
 * failed (with a message safe to show). They are offered only when {@code application.mcp.generation-enabled} is set.
 */
@Component
public class McpGenerationTools implements McpToolProvider {

    private static final Logger log = LoggerFactory.getLogger(McpGenerationTools.class);

    /** The spec's cap on the entities of one JDL. */
    static final int MAX_ENTITIES = 200;

    static final int MAX_YO_RC_BYTES = 64 * 1024;

    /** GitHub and GitLab repository names, without a path. */
    private static final Pattern REPOSITORY_NAME = Pattern.compile("^[A-Za-z0-9._-]{1,100}$");

    /** An organization, user or GitLab group path. */
    private static final Pattern ORGANIZATION_NAME = Pattern.compile("^[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)*$");

    private static final Pattern BASE_NAME = Pattern.compile("^[A-Za-z][A-Za-z0-9]{0,49}$");

    private static final String YO_RC_KEY = "generator-jhipster";

    private static final int WORKERS = 4;

    private static final int MAX_PENDING = 100;

    private final McpGenerationService generationService;

    private final JdlValidationService jdlValidationService;

    private final JdlMetadataService jdlMetadataService;

    private final GenerationTaskService generationTaskService;

    private final RateLimitService rateLimitService;

    private final DownloadLinkService downloadLinkService;

    private final LogsService logsService;

    private final UserRepository userRepository;

    private final GitCompanyRepository gitCompanyRepository;

    private final GithubService githubService;

    private final GitlabService gitlabService;

    private final ApplicationProperties applicationProperties;

    private final ObjectMapper objectMapper;

    private final TransactionTemplate readOnlyTransaction;

    private final ExecutorService executor;

    public McpGenerationTools(
        McpGenerationService generationService,
        JdlValidationService jdlValidationService,
        JdlMetadataService jdlMetadataService,
        GenerationTaskService generationTaskService,
        RateLimitService rateLimitService,
        DownloadLinkService downloadLinkService,
        LogsService logsService,
        UserRepository userRepository,
        GitCompanyRepository gitCompanyRepository,
        GithubService githubService,
        GitlabService gitlabService,
        ApplicationProperties applicationProperties,
        ObjectMapper objectMapper,
        PlatformTransactionManager transactionManager
    ) {
        this.generationService = generationService;
        this.jdlValidationService = jdlValidationService;
        this.jdlMetadataService = jdlMetadataService;
        this.generationTaskService = generationTaskService;
        this.rateLimitService = rateLimitService;
        this.downloadLinkService = downloadLinkService;
        this.logsService = logsService;
        this.userRepository = userRepository;
        this.gitCompanyRepository = gitCompanyRepository;
        this.githubService = githubService;
        this.gitlabService = gitlabService;
        this.applicationProperties = applicationProperties;
        this.objectMapper = objectMapper;
        this.readOnlyTransaction = new TransactionTemplate(transactionManager);
        this.readOnlyTransaction.setReadOnly(true);
        AtomicInteger threads = new AtomicInteger();
        this.executor = new ThreadPoolExecutor(WORKERS, WORKERS, 1, TimeUnit.MINUTES, new LinkedBlockingQueue<>(MAX_PENDING), runnable -> {
            Thread thread = new Thread(runnable, "mcp-generation-" + threads.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        ((ThreadPoolExecutor) this.executor).allowCoreThreadTimeOut(true);
    }

    @PreDestroy
    void shutdown() {
        for (Runnable pending : executor.shutdownNow()) {
            if (pending instanceof TaskRun run) {
                fail(run.id(), run.tool(), "The server stopped before the task ran. Start it again.");
            }
        }
    }

    @Override
    public List<McpToolDefinition> tools() {
        if (!applicationProperties.getMcp().isGenerationEnabled()) {
            return List.of();
        }
        // Each can create a repository, push a branch or open a pull request on GitHub or GitLab
        return List.of(createApp().reachingOutsideOnline(), applyJdlToRepo().reachingOutsideOnline(), addCiCd().reachingOutsideOnline());
    }

    // Schemas shared by the three tools

    private static Map<String, Object> taskOutput() {
        return object(
            props(
                "taskId",
                string("Pass it to get_task."),
                "tool",
                string(null),
                "status",
                enumeration(null, List.of("queued", "running", "succeeded", "failed", "cancelled"))
            ),
            "taskId",
            "tool",
            "status"
        );
    }

    private static Object[] repositoryProps(String providerDescription) {
        return new Object[] {
            "provider",
            enumeration(providerDescription, List.of("github", "gitlab")),
            "organization",
            string("Organization, user or GitLab group that owns the repository, as list_git_repositories names it.", 255),
            "repository",
            string("Repository name, without the organization.", 100),
        };
    }

    // create_app

    private McpToolDefinition createApp() {
        Object[] repository = repositoryProps("Git provider of the new repository. Required when target is repository.");
        return new McpToolDefinition(
            "create_app",
            "Create an application",
            "Generate a new JHipster application (JHipster " +
                McpReadTools.generatorVersion() +
                ") from JDL with exactly one application block, or from a .yo-rc.json, into a new GitHub or GitLab " +
                "repository or a download. Deployment blocks are ignored. Returns a task at once: call get_task until it ends. " +
                "Its result holds repositoryUrl, or downloadUrl and expiresAt: the link is valid " +
                applicationProperties.getMcp().getDownloadTimeToLive().toMinutes() +
                " minutes and anyone who has " +
                "it can download the code, so give it to the user only. Validate the JDL with validate_jdl and get the user's " +
                "go-ahead first: a repository target creates a repository in their account.",
            object(
                props(
                    "jdl",
                    string(
                        "JDL with exactly one application block, and its entities. Give jdl or yoRc.",
                        JdlValidationService.MAX_JDL_BYTES
                    ),
                    "yoRc",
                    string("Content of a .yo-rc.json with a generator-jhipster object. Give jdl or yoRc.", MAX_YO_RC_BYTES),
                    "target",
                    enumeration("download (default), or repository to push to a new repository.", List.of("download", "repository")),
                    repository[0],
                    repository[1],
                    repository[2],
                    repository[3],
                    repository[4],
                    repository[5],
                    "private",
                    bool("Whether the new repository is private. Default true.")
                )
            ),
            taskOutput(),
            Set.of(McpScopes.APP_GENERATE),
            false,
            this::callCreateApp,
            arguments -> "repository".equals(arguments.get("target")) ? Set.of(McpScopes.GIT_WRITE) : Set.of()
        );
    }

    private McpToolResult callCreateApp(McpCaller caller, Map<String, Object> arguments) {
        McpArguments args = new McpArguments(arguments);
        String jdl = args.optionalString("jdl");
        String yoRc = args.optionalString("yoRc");
        if ((jdl == null) == (yoRc == null)) {
            throw new IllegalArgumentException("Give either jdl or yoRc, not both.");
        }
        String target = args.optionalString("target");
        if (target == null) {
            target = "download";
        }
        if (!"download".equals(target) && !"repository".equals(target)) {
            throw new IllegalArgumentException("target must be download or repository.");
        }
        Boolean privateArgument = args.optionalBoolean("private");
        boolean privateRepository = privateArgument == null || privateArgument;
        Repository repository = null;
        User user = null;
        if ("repository".equals(target)) {
            repository = repository(args);
            user = linkedUser(caller, repository);
        } else if (args.optionalString("provider") != null || args.optionalString("repository") != null) {
            throw new IllegalArgumentException("provider, organization and repository go with target repository.");
        }
        String yoRcContent = null;
        if (jdl != null) {
            JdlValidationService.Result result = validate(caller, jdl);
            if (result.applications().size() != 1) {
                throw new IllegalArgumentException(
                    "The JDL declares " +
                        result.applications().size() +
                        " applications. create_app generates one application per call: write exactly one application block."
                );
            }
        } else {
            yoRcContent = checkYoRc(yoRc);
        }
        String id = UUID.randomUUID().toString();
        // Reading the task needs what starting it needed: its result is the download link or the new repository
        rateLimitService.reserveTask(
            caller.login(),
            id,
            "create_app",
            repository == null ? Set.of(McpScopes.APP_GENERATE) : Set.of(McpScopes.APP_GENERATE, McpScopes.GIT_WRITE)
        );
        Repository finalRepository = repository;
        User finalUser = user;
        String finalYoRc = yoRcContent;
        String login = caller.login();
        start(id, "create_app", tokensOf(user), () -> {
            File dir = generationService.generate(id, jdl, finalYoRc);
            Map<String, Object> result = new LinkedHashMap<>();
            if (finalRepository == null) {
                File zip = generationService.zip(id, dir);
                DownloadLinkService.Link link = downloadLinkService.create(id, login);
                // The cleanup keeps a zip for the link's lifetime from its modification time: count it from now
                zip.setLastModified(System.currentTimeMillis());
                result.put("downloadUrl", link.url());
                result.put("expiresAt", link.expiresAt().toString());
            } else {
                result.put("repositoryUrl", generationService.pushToNewRepository(finalUser, id, dir, finalRepository, privateRepository));
            }
            return result;
        });
        return started(id, "create_app", repository == null ? "the download link" : "the URL of " + repository.label());
    }

    /** Checks a submitted .yo-rc.json and returns the file to write: only its generator-jhipster object. */
    String checkYoRc(String yoRc) {
        if (yoRc.getBytes(StandardCharsets.UTF_8).length > MAX_YO_RC_BYTES) {
            throw new IllegalArgumentException("yoRc is larger than " + MAX_YO_RC_BYTES / 1024 + " KB.");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(yoRc);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("yoRc is not valid JSON.");
        }
        if (root == null || !root.isObject() || !root.path(YO_RC_KEY).isObject()) {
            throw new IllegalArgumentException("yoRc must be a JSON object with a \"" + YO_RC_KEY + "\" object.");
        }
        JsonNode config = root.path(YO_RC_KEY);
        String baseName = config.path("baseName").asString("");
        if (!BASE_NAME.matcher(baseName).matches()) {
            throw new IllegalArgumentException("yoRc needs a baseName of letters and digits, starting with a letter.");
        }
        ObjectNode file = objectMapper.createObjectNode();
        file.set(YO_RC_KEY, config);
        return objectMapper.writeValueAsString(file);
    }

    // apply_jdl_to_repo

    private McpToolDefinition applyJdlToRepo() {
        Object[] repository = repositoryProps("Git provider of the repository.");
        return new McpToolDefinition(
            "apply_jdl_to_repo",
            "Apply JDL to a repository",
            "Apply JDL to an existing JHipster application on GitHub or GitLab: JHipster Online clones it, runs `jhipster jdl` " +
                "on a new branch, commits the JDL as " +
                McpGenerationService.REPOSITORY_JDL +
                " with the regenerated files, and opens a pull (or merge) request against the default branch. Give the whole " +
                "current model plus the change, as inline jdl or the id of a saved model. Returns a task at once: call get_task " +
                "until it ends; its result holds pullRequestUrl. Validate the JDL and get the user's go-ahead first.",
            object(
                props(
                    repository[0],
                    repository[1],
                    repository[2],
                    repository[3],
                    repository[4],
                    repository[5],
                    "jdl",
                    string("The JDL to apply. Give jdl or modelId.", JdlValidationService.MAX_JDL_BYTES),
                    "modelId",
                    string("Id of a saved JDL model (list_jdl_models) to apply. Give jdl or modelId.", 255)
                ),
                "provider",
                "organization",
                "repository"
            ),
            taskOutput(),
            Set.of(McpScopes.GIT_WRITE, McpScopes.APP_GENERATE),
            false,
            this::callApplyJdlToRepo,
            arguments -> arguments.get("modelId") != null ? Set.of(McpScopes.JDL_READ) : Set.of()
        );
    }

    private McpToolResult callApplyJdlToRepo(McpCaller caller, Map<String, Object> arguments) {
        McpArguments args = new McpArguments(arguments);
        Repository repository = repository(args);
        String inline = args.optionalString("jdl");
        String modelId = args.optionalString("modelId", 255);
        if ((inline == null) == (modelId == null)) {
            throw new IllegalArgumentException("Give either jdl or modelId, not both.");
        }
        String jdl = inline != null ? inline : savedModel(caller, modelId);
        User user = linkedUser(caller, repository);
        JdlValidationService.Result result = validate(caller, jdl);
        if (result.applications().size() > 1) {
            throw new IllegalArgumentException("The JDL declares several applications; a repository holds one. Keep its own only.");
        }
        if (result.entities().isEmpty()) {
            throw new IllegalArgumentException("The JDL declares no entity: nothing to apply.");
        }
        String id = UUID.randomUUID().toString();
        // Reading the task needs what starting it needed: jdl:read too when it applies a saved model
        Set<String> scopes =
            modelId != null
                ? Set.of(McpScopes.APP_GENERATE, McpScopes.GIT_WRITE, McpScopes.JDL_READ)
                : Set.of(McpScopes.APP_GENERATE, McpScopes.GIT_WRITE);
        rateLimitService.reserveTask(caller.login(), id, "apply_jdl_to_repo", scopes);
        start(id, "apply_jdl_to_repo", tokensOf(user), () ->
            Map.of("pullRequestUrl", generationService.applyJdl(user, id, repository, jdl))
        );
        return started(id, "apply_jdl_to_repo", "the pull request URL");
    }

    /** The text of a model the caller can read, read with the access decision from the database (not the cache). */
    private String savedModel(McpCaller caller, String modelId) {
        return jdlMetadataService
            .findReadableWithContent(modelId, caller.login())
            .map(model -> model.content() == null ? "" : model.content())
            .orElseThrow(() -> new IllegalArgumentException("No JDL model " + modelId + " that you can read."));
    }

    // add_ci_cd

    private McpToolDefinition addCiCd() {
        Object[] repository = repositoryProps("Git provider of the repository.");
        List<String> tools = Arrays.stream(CiCdTool.values()).map(CiCdTool::command).toList();
        return new McpToolDefinition(
            "add_ci_cd",
            "Add a CI/CD pipeline",
            "Add a CI/CD pipeline to an existing JHipster application on GitHub or GitLab: JHipster Online clones it, runs " +
                "`jhipster ci-cd <tool> --defaults` on a new branch and opens a pull (or merge) request against the default branch. " +
                "Optional integrations (Sonar, Docker publishing, Heroku...) are left out. Returns a task at once: call get_task " +
                "until it ends; its result holds pullRequestUrl.",
            object(
                props(
                    repository[0],
                    repository[1],
                    repository[2],
                    repository[3],
                    repository[4],
                    repository[5],
                    "tool",
                    enumeration(
                        "CI/CD provider: github (GitHub Actions), gitlab (GitLab CI), jenkins, azure (Azure Pipelines), travis, circle (CircleCI).",
                        tools
                    )
                ),
                "provider",
                "organization",
                "repository",
                "tool"
            ),
            taskOutput(),
            Set.of(McpScopes.GIT_WRITE, McpScopes.APP_GENERATE),
            false,
            this::callAddCiCd
        );
    }

    private McpToolResult callAddCiCd(McpCaller caller, Map<String, Object> arguments) {
        McpArguments args = new McpArguments(arguments);
        Repository repository = repository(args);
        String toolName = args.requiredString("tool");
        CiCdTool tool = Arrays.stream(CiCdTool.values())
            .filter(candidate -> candidate.command().equals(toolName))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("tool must be one of github, gitlab, jenkins, azure, travis, circle."));
        User user = linkedUser(caller, repository);
        String id = UUID.randomUUID().toString();
        rateLimitService.reserveTask(caller.login(), id, "add_ci_cd", Set.of(McpScopes.APP_GENERATE, McpScopes.GIT_WRITE));
        start(id, "add_ci_cd", tokensOf(user), () -> Map.of("pullRequestUrl", generationService.addCiCd(user, id, repository, tool)));
        return started(id, "add_ci_cd", "the pull request URL");
    }

    // Shared steps

    private JdlValidationService.Result validate(McpCaller caller, String jdl) {
        JdlValidationService.checkSize(jdl);
        rateLimitService.consumeGeneratorCall(caller.login());
        JdlValidationService.Result result;
        try {
            result = jdlValidationService.validate(jdl);
        } catch (GeneratorBusyException e) {
            throw new IllegalArgumentException("The generator is busy. Retry in a minute.");
        } catch (IOException e) {
            log.info("JDL validation before generation could not run: {}", e.getMessage());
            throw new IllegalArgumentException("The generator could not check the JDL. Retry in a minute.");
        }
        if (!result.valid()) {
            throw new IllegalArgumentException(
                "The JDL is not valid; fix it (validate_jdl shows the same errors) and retry:\n- " + String.join("\n- ", result.errors())
            );
        }
        if (result.entities().size() > MAX_ENTITIES) {
            throw new IllegalArgumentException(
                "The JDL declares " + result.entities().size() + " entities; the limit is " + MAX_ENTITIES + "."
            );
        }
        return result;
    }

    private static Repository repository(McpArguments args) {
        String providerName = args.requiredString("provider");
        GitProvider provider = GitProvider.getGitProviderByValue(providerName).orElseThrow(() ->
            new IllegalArgumentException("provider must be github or gitlab.")
        );
        String organization = args.optionalString("organization", 255);
        if (organization == null || !ORGANIZATION_NAME.matcher(organization).matches() || organization.contains("..")) {
            throw new IllegalArgumentException("organization is required: an organization, user or GitLab group name.");
        }
        String name = args.optionalString("repository", 100);
        if (name == null || !REPOSITORY_NAME.matcher(name).matches() || name.contains("..") || name.endsWith(".git")) {
            throw new IllegalArgumentException("repository is required: letters, digits, '.', '-' and '_' only, without the organization.");
        }
        return new Repository(provider, organization, name);
    }

    /** The caller's account, when it has linked this provider and the organization; otherwise a message saying what to do. */
    private User linkedUser(McpCaller caller, Repository repository) {
        String label = repository.provider() == GitProvider.GITHUB ? "GitHub" : "GitLab";
        boolean enabled = repository.provider() == GitProvider.GITHUB ? githubService.isEnabled() : gitlabService.isEnabled();
        if (!enabled) {
            throw new IllegalArgumentException(label + " is not configured on this JHipster Online server.");
        }
        String linkUrl = applicationProperties.getMcp().getIssuer() + "/git";
        return readOnlyTransaction.execute(status -> {
            User user = userRepository
                .findOneByLogin(caller.login())
                .orElseThrow(() -> new IllegalArgumentException("Your JHipster Online account no longer exists."));
            String token = repository.provider() == GitProvider.GITHUB ? user.getGithubOAuthToken() : user.getGitlabOAuthToken();
            if (token == null || token.isBlank()) {
                throw new IllegalArgumentException(
                    "No " + label + " account is linked to JHipster Online. Ask the user to link one at " + linkUrl
                );
            }
            boolean linked = gitCompanyRepository
                .findAllByUserAndGitProvider(user, repository.provider().getValue())
                .stream()
                .map(GitCompany::getName)
                .anyMatch(repository.organization()::equals);
            if (!linked) {
                throw new IllegalArgumentException(
                    "The " +
                        label +
                        " organization '" +
                        repository.organization() +
                        "' is not linked to JHipster Online. list_git_repositories shows the linked ones; the user can refresh them at " +
                        linkUrl
                );
            }
            return user;
        });
    }

    @FunctionalInterface
    interface Work {
        Map<String, Object> run() throws Exception;
    }

    /** The work of one task on the pool; it always ends the task, whatever it throws. */
    private record TaskRun(String id, String tool, Set<String> secrets, Work work, McpGenerationTools tools) implements Runnable {
        @Override
        public void run() {
            Map<String, Object> result;
            try {
                if (!tools.generationTaskService.markRunning(id)) {
                    // It waited in the pool's queue past the stale limit and was marked failed: the user may have
                    // retried since, and the folder cleanup no longer counts it as active, so its work must not run
                    log.info("MCP task {} ({}) ended before a worker was free: not run", id, tool);
                    return;
                }
                result = work.run();
            } catch (Throwable e) {
                String message = redact(failureMessage(tool, e), secrets);
                if (e instanceof McpGenerationService.RefusedException) {
                    log.info("MCP task {} ({}) refused: {}", id, tool, message);
                } else {
                    log.warn("MCP task {} ({}) failed: {}", id, tool, message, e);
                }
                tools.fail(id, tool, message);
                if (e instanceof Error error && !(e instanceof StackOverflowError)) {
                    throw error;
                }
                return;
            }
            try {
                tools.generationTaskService.markSucceeded(id, result);
            } catch (RuntimeException e) {
                // The work succeeded (a pull request may exist): the success stays pending and the next flush writes
                // it, rather than a failure replacing it
                log.warn("Could not record yet that MCP task {} ({}) succeeded: the next flush retries", id, tool, e);
            }
        }
    }

    private void fail(String id, String tool, String message) {
        try {
            logsService.addLog(id, "Failed: " + message);
            generationTaskService.markFailed(id, Map.of("error", message));
        } catch (RuntimeException e) {
            log.error("Could not mark MCP task {} ({}) as failed", id, tool, e);
        }
    }

    /** Runs the work of a reserved task on the pool, recording its outcome. */
    private void start(String id, String tool, Set<String> secrets, Work work) {
        try {
            executor.execute(new TaskRun(id, tool, secrets, work, this));
        } catch (RejectedExecutionException e) {
            // Nothing ran: the reserved task must not count against the user's quota
            try {
                generationTaskService.delete(id);
            } catch (RuntimeException deleteFailure) {
                log.error("Could not delete MCP task {} ({}) refused by a full pool", id, tool, deleteFailure);
                fail(id, tool, "The server is busy. Retry in a few minutes.");
            }
            throw new IllegalArgumentException("The server is busy. Retry in a few minutes.");
        }
    }

    /** What the task result says about a failure: the cause when it is ours or the Git provider's, otherwise a generic line. */
    static String failureMessage(String tool, Throwable e) {
        if (e instanceof McpGenerationService.RefusedException) {
            return e.getMessage();
        }
        if (e instanceof GeneratorBusyException) {
            return "The generator is busy. Retry in a few minutes.";
        }
        if (e instanceof HttpException http) {
            return "The Git provider refused the request (HTTP " + http.getResponseCode() + "): " + firstLine(http.getMessage());
        }
        if (e instanceof GitAPIException) {
            return "A Git operation failed: " + firstLine(e.getMessage());
        }
        if (e instanceof IOException && e.getMessage() != null) {
            String message = e.getMessage();
            if (message.startsWith("The generator") || message.contains("took longer than")) {
                return message + ". The end of the task log has the generator's errors.";
            }
        }
        return tool + " failed because of a server error. Try again later.";
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "no details";
        }
        String line = message.lines().findFirst().orElse("").strip();
        return line.length() > 300 ? line.substring(0, 300) + "..." : line;
    }

    private static Set<String> tokensOf(User user) {
        Set<String> secrets = new HashSet<>();
        if (user != null) {
            for (String token : new String[] { user.getGithubOAuthToken(), user.getGitlabOAuthToken() }) {
                if (token != null && token.length() >= 8) {
                    secrets.add(token);
                }
            }
        }
        return secrets;
    }

    static String redact(String message, Set<String> secrets) {
        String redacted = message == null ? "" : message;
        for (String secret : secrets) {
            redacted = redacted.replace(secret, "[redacted]");
        }
        return redacted;
    }

    private static McpToolResult started(String id, String tool, String what) {
        Map<String, Object> structured = new LinkedHashMap<>();
        structured.put("taskId", id);
        structured.put("tool", tool);
        structured.put("status", "queued");
        return McpToolResult.ok(
            "Task " + id + " started. Call get_task with this taskId every few seconds until it ends; its result holds " + what + ".",
            structured
        );
    }
}
