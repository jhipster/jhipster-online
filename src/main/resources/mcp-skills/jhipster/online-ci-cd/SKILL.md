---
name: online-ci-cd
description: Add a CI/CD pipeline (GitHub Actions, GitLab CI, Jenkins, Azure Pipelines, Travis CI or CircleCI) to an existing JHipster application on GitHub or GitLab with JHipster Online, which opens a pull request. Use when the user asks for continuous integration on a JHipster app and you have no shell.
metadata:
  version: '0.3.0'
  generator: '9.5.0'
---

# Add a CI/CD pipeline with JHipster Online

JHipster Online clones the repository, runs `jhipster ci-cd` with the chosen provider on a new branch and opens a pull request (a merge request on GitLab). It writes pipeline configuration only: it builds nothing and pushes no image.

This needs the `add_ci_cd` and `get_task` tools, which an operator can turn off. If this server does not offer them, tell the user to use the CI/CD page of the JHipster Online website, or to run `jhipster ci-cd` in a local copy of the project.

## 1. Pick the repository and the provider

`list_git_repositories` lists the organizations and repositories JHipster Online can reach. If no account is linked, it returns the page where the user links one.

Providers: `github` (GitHub Actions), `gitlab` (GitLab CI), `jenkins`, `azure` (Azure Pipelines), `travis`, `circle` (CircleCI). Use the CI the repository's host offers unless the user names another one: `github` for a GitHub repository, `gitlab` for a GitLab one.

The repository must hold a JHipster application: a `.yo-rc.json` at its root.

## 2. Generate

Confirm the repository and provider with the user, then call `add_ci_cd` with `provider`, `organization`, `repository` and `tool`. It returns a task; call `get_task` until it ends. The result holds the pull request URL; the pull request targets the repository's default branch.

The pipeline uses JHipster's defaults: no Sonar, Docker publishing, Snyk, Heroku or other optional integration. If the user wants one, tell them to run `jhipster ci-cd <provider>` locally and choose it in the prompts; don't guess their URLs or keys.

## 3. Report

Give the user the pull request URL and what to check: the pipeline file, and that its first run passes on the pull request. Secrets the pipeline expects, if any, are set in the provider's settings by the user.
