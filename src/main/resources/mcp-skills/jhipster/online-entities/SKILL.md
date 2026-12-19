---
name: online-entities
description: Add or change entities, fields, enums and relationships in an existing JHipster application on GitHub or GitLab, through JDL, with JHipster Online opening a pull request for review. Use for a data model change in a JHipster app when you have no shell or local copy of the code.
metadata:
  version: '0.3.0'
  generator: '9.5.0'
---

# Change the entities of a JHipster application with JHipster Online

JHipster Online clones the repository, applies the JDL with the generator on a new branch and opens a pull request (a merge request on GitLab). Nothing reaches the default branch until the user merges it, so the pull request is where the change is reviewed.

Applying needs the `apply_jdl_to_repo` and `get_task` tools, which an operator can turn off. If this server does not offer them, you can still do steps 1 to 3: then save the checked JDL with `save_jdl_model` and tell the user to apply it from their JDL models on the JHipster Online website, or locally with `jhipster jdl <file>`.

## 1. Find the repository

`list_git_repositories` lists the organizations and repositories JHipster Online can reach with the account the user linked. If none is linked, it returns the page where the user links one. Confirm the repository with the user before going further.

## 2. Start from the current model

The JDL you apply must describe the application's current model plus the change: JHipster regenerates every entity in the file, and an entity that a relationship refers to must be declared in it. Starting from an old model would drop what was added since.

Use, in this order:

- the JDL the user gives you, after asking whether it is up to date with the repository;
- a saved model (`list_jdl_models`, then `get_jdl_model`) that the user confirms matches the repository.

If neither is up to date, ask the user to export the model (`jhipster export-jdl` in the project, then remove the `jwtSecretKey` line) and paste it. Do not reconstruct a model from memory.

## 3. Edit and check

Make the requested change, following the `jdl` skill. Keep everything else as it was. In particular:

- keep the `@ChangelogDate` annotations: they name the existing Liquibase changelogs;
- add a new entity to the application's `entities` list, or the list must be `*`;
- to rename an entity, field or relationship, tell the user first: JHipster sees a removal plus an addition, and the database migration and custom code need manual work;
- a removed field or relationship deletes code and, with real data, needs a migration: list removals for the user and get an explicit yes before applying.

Call `validate_jdl` and fix every error.

## 4. Apply

Show the user the change (the entities and fields added, changed or removed) and get a go-ahead. Then call `apply_jdl_to_repo` with the repository and the JDL (inline as `jdl`, or a saved model's `modelId`). It returns a task; call `get_task` until it ends. The result holds the pull request URL.

## 5. Review

The pull request targets the repository's default branch, and it commits the applied JDL as `jhipster-online.jdl` at the root, next to the regenerated files, so the reviewer sees the model that produced them. Tell the user what the pull request contains and what to check before merging:

- custom code the regeneration overwrote in the changed entities (their `Resource`, `Service` and UI files);
- the Liquibase changelogs: with `incrementalChangelog` off (the default), JHipster rewrites the entity's initial changelog, so a database that already holds data needs a hand-written changeset. See [references/migrations.md](references/migrations.md);
- that the project builds and its tests pass, which the repository's CI shows on the pull request.

Removing an entity entirely is not supported here: it needs file deletions that JDL does not express. Point the user to the JHipster plugin or a local `jhipster` CLI.
