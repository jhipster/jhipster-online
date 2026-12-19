---
name: jdl
description: Write, read or fix JHipster JDL (JHipster Domain Language) for applications, entities, fields, enums, relationships and options, and check it with JHipster Online's validate_jdl tool. Use whenever the user describes a data model for a JHipster app or hands you JDL.
metadata:
  version: '0.3.0'
  generator: '9.5.0'
---

# JHipster JDL

JDL describes JHipster applications, entities, relationships and deployments in one text file. The generator turns it into code; nothing in the generated code should be the first place a model change is made.

This edition is served by JHipster Online's MCP server, for clients with no shell. Every step uses that server's tools. The references below sometimes name `jhipster` CLI commands: here, `describe_options` answers what `jhipster describe` would, and `validate_jdl` replaces running the generator to check a file.

## Check every JDL you write

Call `validate_jdl` with the whole JDL text. It runs the generator's own JDL parser on JHipster Online (in an empty folder, nothing is kept) and returns the errors (syntax, undeclared entities, unknown field types, unknown option values), or the applications and entities it found. Fix every error and call it again before you show the JDL as final, save it or generate from it. Read the warnings too, and check that every entity you declared is in the result: an entity that no application lists is dropped without an error.

What it does not catch: reserved names and anything a blueprint changes. Those fail at generation; read the first `ERROR!` line of the task log.

## Shape of a file

```jdl
application {                 // only to create an app or change its options
  config { baseName shop, packageName com.example.shop, clientFramework angular }
  entities *                  // which entities belong to this app: * or a list
  dto * with mapstruct        // options may sit here, scoped to this app
}

/** Javadoc comments become documentation in the generated code. */
entity Product {
  name String required minlength(2)
  price BigDecimal required min(0)
  status ProductStatus
}

enum ProductStatus { DRAFT, ACTIVE, ARCHIVED }

entity Category { label String required unique }

relationship ManyToOne {
  Product{category(label)} to Category
}

pagination Product with pagination
service Product with serviceClass
```

Full syntax, every field type and validation, relationship forms and options: [references/jdl-reference.md](references/jdl-reference.md). A complete file that validates and generates with JHipster 9.5: [references/example.jdl](references/example.jdl). A gateway with microservices: [references/microservices.md](references/microservices.md) and [references/microservices.jdl](references/microservices.jdl).

## Rules that avoid the usual failures

- Entity and enum names in `PascalCase`, field and relationship names in `camelCase`. JHipster refuses an entity named after a Java or JHipster reserved word (the error appears at generation, not in the check), and a name that is an SQL keyword, such as `Order`, gets a prefixed table name. Prefer specific names: `CustomerOrder` rather than `Order`.
- To link to the built-in user, write `to User with builtInEntity`; never declare `entity User`.
- `required` on a relationship goes inside the braces: `Product{category(label) required} to Category`.
- The `(label)` after a relationship name is the field shown in the UI; it must exist on the other entity.
- An entity declared in a file with an `application` block must be listed by that block's `entities`, or JHipster ignores it.
- `paginate` is deprecated: write `pagination`.
- Config values must be ones JHipster knows. Look them up with `describe_options` (for example `config: "prodDatabaseType"`); never guess.
- Do not put secrets in JDL, such as a `jwtSecretKey`. Saved models can be made public.

## Keep the model

`save_jdl_model` stores the JDL in the user's JHipster Online account, where it opens in JDL Studio. `list_jdl_models` and `get_jdl_model` read the models already saved. Ask before overwriting a saved model: pass its `modelId` only when the user wants that model replaced.

## Then

- New application: the `online-new-app` skill generates it from the JDL.
- Existing application in a GitHub or GitLab repository: the `online-entities` skill applies the JDL through a pull request.
