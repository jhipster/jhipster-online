# Remote skills served over MCP

These skills are served on `/mcp` through the MCP Skills extension (`io.modelcontextprotocol/skills`),
as `skill://jhipster/<name>/...` resources.

They are remote editions of the skills of the JHipster agent plugin
(`avdev4j/generator-jhipster-plugin`, tag `v0.3.0`, commit `aed477a`), rewritten for clients that have
no shell: every `jh.mjs` or `jhipster` CLI step is replaced by a JHipster Online MCP tool.

- `jdl/references/*` are copied from the plugin's `skills/jdl/references/`, with fixes from review:
  `byte[]` is not a JDL type, `microservices.md` points to the skills this server serves and gives the
  Eureka command.
- `online-entities/references/migrations.md` is copied from `skills/entities/references/`, with fixes
  from review: the constraints changelog and the fake-data CSV, and Cassandra's Liquibase changelogs.

The same fixes belong in the plugin, so that the next copy keeps them.

They live here until they move to the plugin repository (`mcp-skills/` beside `skills/`), after which
the build should take them from a pinned plugin release instead of this folder.

Rules checked at startup by `SkillCatalog`: the last folder of a skill's path equals its `name`,
the frontmatter has a `description` and no `allowed-tools`, and each skill stays within 512 files and 16 MiB.
