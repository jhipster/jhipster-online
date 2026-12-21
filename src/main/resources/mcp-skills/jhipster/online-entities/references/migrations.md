# Database migrations for model changes

JHipster SQL applications manage the schema with Liquibase. Every changelog listed in `src/main/resources/config/liquibase/master.xml` runs once per database, and Liquibase stores a checksum of each changeset it ran. That decides what a model change needs.

Checked with generator-jhipster 9.5.0.

## Two modes

**`incrementalChangelog` off (the default).** JHipster rewrites the entity's initial changelog, `<date>_added_entity_<Name>.xml`, its constraints changelog `<date>_added_entity_constraints_<Name>.xml` when the entity has relationships, and its fake data `fake-data/<table>.csv`, to describe the new shape of the table. A new, empty database is fine. A database that already ran the old version fails at startup with a checksum error, because a changeset it ran has changed. This mode suits a project that has not gone to production and whose developers recreate their database.

**`incrementalChangelog` on.** JHipster leaves the existing changelogs alone and adds new ones for the difference:

| Change in JDL | New changelog(s) |
| :- | :- |
| add a field | `<date>_updated_entity_<Name>.xml` with `addColumn`, plus `<date>_updated_entity_migrate_<Name>.xml` loading fake data in the `faker` context |
| add a `required` field | also `<date>_updated_entity_constraints_<Name>.xml` with `addNotNullConstraint` |
| make an existing field `required` | nothing: the column stays nullable (JHipster compares field names, and writes constraints only for added fields) |
| remove a field | `<date>_updated_entity_<Name>.xml` with `dropColumn` |
| add or remove a relationship | the same files, with the foreign key column and constraint |

New changelogs are added to `master.xml`. The plugin's `apply` command runs one full `jhipster jdl` when the project sets this option, so that JHipster can compute the difference.

To switch a project to incremental changelogs, set it in the application block of the model JDL (`incrementalChangelog true` in `config { }`) and apply that JDL in full, or run `jhipster --incremental-changelog --force` and review the diff. Ask the user first: it changes how every later model change is migrated.

## What to check in a generated migration

The generated changesets describe the target schema, not the data already in the table. Read each new changeset and tell the user when one will fail or lose data on a populated database:

- **A new required column**: `addColumn` then `addNotNullConstraint` with no default fails if the table has rows. Add `defaultNullValue="…"` to `addNotNullConstraint` (it fills existing NULLs first), or an `update` changeset between the two. Ask the user for the value.
- **An existing field made required**: no changeset is generated. Write one by hand: `addNotNullConstraint` with `defaultNullValue="…"` (or an `update` changeset first) to fill the existing NULLs. Ask the user for the value.
- **A removed field or relationship**: `dropColumn` deletes the data. Confirm with the user, or move the data first in a changeset that runs before it.
- **A rename**: JDL sees a removal and an addition, so the generated changesets drop the old column and add an empty new one. Replace them with a `renameColumn` (or `renameTable`) changeset, written by hand.
- **A type change**: write a `modifyDataType` changeset, with a conversion step if the values don't convert directly.
- **A new unique constraint**: fails if existing rows hold duplicates. Tell the user how to check for them.

Hand-written changesets go in a new file under `src/main/resources/config/liquibase/changelog/`, named with a later timestamp, and listed in `master.xml` after the changelogs they build on. Liquibase runs the includes in the order of `master.xml`, so place the include by what it must run between: a changeset that only depends on earlier changelogs goes at the end, just before the `jhipster-needle-liquibase-add-incremental-changelog` comment; an `update` that fills a new required column must run after the `addColumn` and before the `addNotNullConstraint`, so its include goes between `<date>_updated_entity_<Name>.xml` and `<date>_updated_entity_constraints_<Name>.xml`. When in doubt, use `defaultNullValue` on the constraint instead, which needs no separate changeset. Never edit a changeset that has already run on a shared database: add a new one.

## With `incrementalChangelog` off and data to keep

When the user has a database with data but the project doesn't use incremental changelogs:

1. apply the change as usual, which rewrites `<date>_added_entity_<Name>.xml` and, for an entity with relationships, `<date>_added_entity_constraints_<Name>.xml`, for each entity that already existed (a new entity's changelogs are new: keep them as generated);
2. restore those files as the database last ran them, from the revision before the change (`git checkout <base> -- <file>`, where `<base>` is that commit, such as the commit the generated pull request was based on: not its target branch, which holds the rewritten files once the pull request is merged, and not `git checkout -- <file>`, which brings back the committed rewritten ones), so that their checksums are unchanged;
3. write a new changelog with the difference, following the table and checks above, and list it in `master.xml`;
4. check `fake-data/<table>.csv`: the restored changelog loads it with the old columns, so restore it too, or keep only the columns the restored changelog declares, and give a new required column its values in the new changelog.

Or suggest turning `incrementalChangelog` on before the change.

## Fake data

Changesets with `context="faker"` load the CSV files in `config/liquibase/fake-data/`. The `dev` profile runs that context; `prod` doesn't. Keep those files in step with required columns, or the dev database fails to start.

## Other databases

Cassandra projects use one of two migration backends; check `databaseMigration` in `.yo-rc.json`:

- **`liquibase`** (new projects since JHipster 9.3.1): entity tables are created with Liquibase too (`<date>_added_entity_<Name>.xml`, with CQL changesets), and JHipster rewrites that changelog on a model change: a database that already ran it needs the same care as above.
- **`loader`** (projects generated before 9.3.1 keep it unless they opted in to Liquibase): JHipster writes CQL scripts, `config/cql/changelog/<date>_added_entity_<Name>.cql`, with no `master.xml`, and rewrites the entity's script on a model change. The scripts run in alphabetical order, automatically only in tests and in the development Docker Compose cluster, not with the production profile. The Docker loader records each script's checksum in `schema_version` and stops when a script it already ran has changed. So for a model change to an entity that already existed: restore its `.cql` script from the revision the database last ran (`git checkout <base> -- <file>`, with `<base>` chosen as above), then add a new script with a later timestamp (`yyyyMMddHHmmss_<name>.cql`) holding the `ALTER TABLE` statements, and tell the user to run it on their other databases themselves. A new entity's script is new: keep it as generated, since it creates the table.

MongoDB, Neo4j and Couchbase projects have no Liquibase changelogs for entities. A model change there needs a data migration only if existing documents must change shape; tell the user, since JHipster generates none.
