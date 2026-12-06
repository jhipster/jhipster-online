# JDL reference (JHipster 8 and 9)

Checked against generator-jhipster 9.5.0: [example.jdl](example.jdl) uses every construct below and generates without error. When this page and the generator disagree, the generator wins: `jhipster describe --config <name>` and `jhipster <command> --help`.

## Comments and documentation

```jdl
// line comment, ignored
/* block comment, ignored */
/** Javadoc: attached to the next entity, field, enum value or relationship, and written into the generated code. */
```

## Application

```jdl
application {
  config {
    baseName shop                    // letters and digits only
    applicationType monolith         // monolith | microservice | gateway
    packageName com.example.shop
    authenticationType jwt           // jwt | oauth2 | session
    databaseType sql                 // sql | mongodb | cassandra | couchbase | neo4j | no
    devDatabaseType h2Disk           // sql only: h2Disk | h2Memory | or the prod type
    prodDatabaseType postgresql      // sql only: postgresql | mysql | mariadb | mssql | oracle
    buildTool maven                  // maven | gradle
    clientFramework angular          // angular | react | vue | no
    enableTranslation true
    nativeLanguage en
    languages [en, fr]
    testFrameworks [cypress]         // cypress, gatling, cucumber; [] for none
    serverPort 8081                  // microservices and gateways usually set one each
  }
  entities *                         // or: entities Product, Category
  // options in the block apply to this application only
  dto * with mapstruct
}
```

Every key is a `.yo-rc.json` key. List them with `jhipster describe app`, and look one up with `jhipster describe --config <key>`. A file may hold several `application` blocks (microservices and a gateway); each is generated in a folder named after its `baseName`. In a microservice architecture, a gateway lists the microservices' entities too, to generate their UI:

```jdl
application { config { baseName gateway, applicationType gateway, serverPort 8080 } entities Invoice }
application { config { baseName billing, applicationType microservice, serverPort 8081 } entities Invoice }
entity Invoice { amount BigDecimal }
microservice Invoice with billing
```

## Entities and fields

```jdl
@ChangelogDate("20240101000000")     // annotations precede the entity; export-jdl writes this one
entity Product {
  name String required minlength(2) maxlength(100)
  sku String required unique pattern(/^[A-Z0-9-]+$/)
  price BigDecimal required min(0)
  status ProductStatus
}
entity Tag                           // an entity with no field is valid
```

| Field type                                                                    | Validations besides `required` and `unique`      |
| :---------------------------------------------------------------------------- | :----------------------------------------------- |
| `String`                                                                      | `minlength(n)` `maxlength(n)` `pattern(/regex/)` |
| `Integer` `Long` `BigDecimal` `Float` `Double`                                | `min(n)` `max(n)`                                |
| `Boolean` `UUID` `LocalDate` `LocalTime` `ZonedDateTime` `Instant` `Duration` | none                                             |
| `Blob` `AnyBlob` `ImageBlob`                                                  | `minbytes(n)` `maxbytes(n)`                      |
| `TextBlob`                                                                    | none                                             |
| an enum declared in the file                                                  | none                                             |

`byte[]` and `ByteBuffer` exist for MongoDB and Cassandra only.

## Enums

```jdl
enum ProductStatus {
  DRAFT,
  ACTIVE,
  ARCHIVED (archived)                // optional custom value in parentheses
}
```

## Relationships

```jdl
relationship <Type> {
  <From>{<relationshipName>(<displayField>) required} to <To>{<inverseName>(<displayField>)}
}
```

- `<Type>`: `OneToOne`, `OneToMany`, `ManyToOne`, `ManyToMany`.
- Both `{...}` parts are optional. Without the left one, the name is the target entity in camelCase. Without the right one, the relationship is unidirectional.
- `(displayField)` is the field of the other entity shown in the UI; it must exist there.
- `required` goes inside the braces of the side that requires it.
- Several relationships of one type share a block, one per line.
- The built-in user: `Customer{user(login)} to User with builtInEntity`. Never declare `entity User`.
- Prefer naming both sides of a `OneToMany`. For a one-way link, declare a `ManyToOne` from the other side instead.

```jdl
relationship ManyToOne {
  Product{category(label) required} to Category{product}
  CustomerOrder{customer(email)} to Customer
}
relationship OneToMany {
  Customer{order} to CustomerOrder{owner}
}
relationship ManyToMany {
  CustomerOrder{product(name)} to Product{order}
}
```

## Entity options

Each option takes `*`, a list (`A, B`), and optionally `except C`.

| Option                          | Values                             | Effect                                                                |
| :------------------------------ | :--------------------------------- | :-------------------------------------------------------------------- |
| `dto * with mapstruct`          | `mapstruct`                        | DTOs and MapStruct mappers                                            |
| `service * with serviceClass`   | `serviceClass`, `serviceImpl`      | a service layer (an interface plus implementation with `serviceImpl`) |
| `pagination A with pagination`  | `pagination`, `infinite-scroll`    | paginated lists (`paginate` is the deprecated spelling)               |
| `search A with elasticsearch`   | `elasticsearch`, `couchbase`, `no` | search engine integration                                             |
| `filter A`                      |                                    | JPA metamodel filtering on list endpoints                             |
| `readOnly A`                    |                                    | no create, update or delete in API and UI                             |
| `skipClient A` / `skipServer A` |                                    | generate one side only                                                |
| `microservice A with billing`   | an application `baseName`          | which microservice owns the entity                                    |
| `clientRootFolder A with shop`  | a folder name                      | client code subfolder                                                 |
| `angularSuffix A with mgmt`     | a suffix                           | Angular route and component suffix                                    |
| `noFluentMethod A`              |                                    | no fluent setters in the Java domain class                            |

`dto` and `filter` imply `service ... with serviceClass` when no service is set.

## Deployments

```jdl
deployment {
  deploymentType docker-compose      // docker-compose | kubernetes
  appsFolders [gateway, billing]
  dockerRepositoryName "example"
  monitoring no
}
```

List the keys with `jhipster describe docker-compose` or `jhipster describe kubernetes`.
