---
name: online-new-app
description: Create a new JHipster application (Spring Boot backend with Angular, React or Vue, or a microservice or gateway) from JDL with JHipster Online, into a new GitHub or GitLab repository or a download. Use when the user asks to start, scaffold or generate a new JHipster app and you have no shell.
metadata:
  version: '0.3.0'
  generator: '9.5.0'
---

# Create a JHipster application with JHipster Online

A new application is generated from one JDL holding an `application` block and, optionally, the entities. Writing the JDL first lets the user review the whole design before anything is generated. JHipster Online runs the generator; you never need a shell.

Generating needs the `create_app` and `get_task` tools, which an operator can turn off. If this server does not offer them, you can still do steps 1 and 2: then give the user the validated JDL (saved with `save_jdl_model` if they want) and tell them to generate it on their machine with `jhipster jdl <file>` or the JHipster plugin.

## 1. Ask only what changes the stack

Infer what you can from the request and use JHipster's defaults for the rest. Ask the user, in one message, only about choices that are hard to change later and that the request does not settle:

- application type: `monolith` (default), `microservice`, or `gateway`;
- frontend: `angular` (default), `react`, `vue`, or `no`;
- database: `sql` with `postgresql`, `mysql`, `mariadb`, `mssql` or `oracle`; or `mongodb`, `cassandra`, `couchbase`, `neo4j`;
- authentication: `jwt` (default), `oauth2`, or `session`;
- build tool: `maven` (default) or `gradle`.

Check any other option with `describe_options` before using it. Never guess a value.

Also ask where the code goes: a new repository in one of the user's GitHub or GitLab organizations (`list_git_repositories` shows the organizations JHipster Online can reach; if no account is linked, it returns the page where the user links one), or a download.

## 2. Write the JDL

Use the `jdl` skill for the syntax. A minimal monolith:

```jdl
application {
  config {
    baseName shop
    applicationType monolith
    packageName com.example.shop
    authenticationType jwt
    databaseType sql
    prodDatabaseType postgresql
    buildTool maven
    clientFramework angular
  }
  entities *
}

entity Product {
  name String required
  price BigDecimal required min(0)
}
```

`baseName` is letters and digits only. JHipster Online generates one application per call: write a single `application` block. Deployment blocks are ignored; Docker Compose and Kubernetes files are generated locally with the JHipster plugin.

Call `validate_jdl` and fix every error before going on. Offer to keep the JDL with `save_jdl_model`.

Show the user the JDL (or a summary of it for a big model) and get a go-ahead before generating: generation writes hundreds of files, and a repository target creates a repository in their account.

## 3. Generate

Call `create_app` with the JDL and the target: `target: "download"`, or `target: "repository"` with `provider`, `organization` and a new `repository` name (the repository is private unless you pass `private: false`). It returns a task at once; call `get_task` with its `taskId` until the status is `succeeded` or `failed`. Generation usually takes under a minute, longer when the server is busy (the task stays `queued`).

On failure, read the first `ERROR!` line of the task log, fix the JDL, validate again and call `create_app` again.

## 4. Report

Tell the user what was generated (stack, entities) and where: the repository URL, or the download link. The link is valid for a few minutes (`expiresAt` says until when) and anyone who has it can download the code, so give it to the user only and never post it anywhere else. Then the commands to try it on their machine:

- backend and frontend in dev mode: `./mvnw` (or `./gradlew`), then `./npmw start` for the frontend live reload;
- tests: `./mvnw verify` (or `./gradlew test integrationTest`), `./npmw test`.

The generated project has no `node_modules`: the first build installs them.
