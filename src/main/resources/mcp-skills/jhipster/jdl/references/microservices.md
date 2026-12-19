# Gateway and microservices

One JDL file can describe several applications. Run in an empty folder, `jhipster jdl <file>` creates one folder per application, named after its `baseName`, plus a workspace `.yo-rc.json` listing them. [microservices.jdl](microservices.jdl) is a complete example (a gateway, two microservices, Consul, JWT) that validates and generates with JHipster 9.5.0 without warnings.

## The pieces

- **Gateway** (`applicationType gateway`): the entry point and the user interface. Its `entities` list names every entity the UI shows, including those that live in microservices.
- **Microservice** (`applicationType microservice`): owns entities and their database, and has no UI. Its `entities` list names only its own entities.
- **`microservice <Entities> with <baseName>`**: says which microservice owns an entity. The gateway generates the UI for it and routes `/services/<baseName>/api/...` to that microservice.
- **Service discovery**: `serviceDiscoveryType consul` or `eureka`; all applications must use the same one.
- **Authentication**: `jwt` or `oauth2`, the same in every application. With `jwt`, each generated application gets its own `jwtSecretKey`, but at run time they must share one: Consul serves the one in `src/main/docker/central-server-config/` of the application you start Consul from, and a Docker Compose deployment (`jhipster docker-compose`, or a `deployment` block in the JDL) generates a shared one.
- **Ports**: give each application its own `serverPort` (8080 for the gateway, then 8081, 8082...).

## Rules that avoid generation problems

- Declare `id Long` (or the type you want) in microservice entities: without it, JHipster warns that gateway and microservice id types may not match.
- A relationship can only join entities of the same microservice. Across services, store the other entity's id as a plain field (`productId Long` in the example) and resolve it in code.
- An entity in the gateway's list that no `microservice ... with` statement claims becomes a gateway entity with its own table in the gateway database.
- Keep entity names unique across the whole file.

## Changing entities later

Work application by application, with the `online-entities` skill (one repository per application):

1. In the microservice's repository: start from its current model, edit, validate and apply. The change lands in the microservice's API and database.
2. In the gateway's repository: make the same edit to the gateway's copy of the entity, then apply, so the UI shows the new field.

Don't re-run the whole multi-application JDL from the workspace folder on applications that have custom code: it regenerates every entity of every application with `--force`.

## Running and deploying

Each application builds and runs on its own (`./mvnw` in its folder), with the service discovery running from any of them: `docker compose -f src/main/docker/consul.yml up -d` for Consul, `docker compose -f src/main/docker/jhipster-registry.yml up -d` for Eureka. To deploy all of them together, run `jhipster docker-compose` (or `jhipster kubernetes`) in a folder beside the applications, or add a `deployment` block to the JDL.
