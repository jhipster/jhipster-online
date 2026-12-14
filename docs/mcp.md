# JHipster Online for AI assistants (MCP)

JHipster Online serves a [Model Context Protocol](https://modelcontextprotocol.io) endpoint at `/mcp`. An AI assistant
connected to it can design a JDL model with the user, check it with the real JHipster generator, save it to the
user's account, and (when the server enables it) generate an application or open pull requests with entity and CI/CD
changes. The user needs no local JHipster, Node.js or Java install.

This page is for users and for whoever runs a JHipster Online server.

## Connect an assistant

The endpoint is `https://<server>/mcp` (on the public instance, `https://start.jhipster.tech/mcp`). It speaks MCP
revision 2026-07-28 over Streamable HTTP, and also answers clients that still use the earlier `initialize` handshake.

- **Claude Code:** `claude mcp add --transport http jhipster-online https://start.jhipster.tech/mcp`, then run `/mcp`
  in Claude Code to sign in.
- **Other clients:** add a remote (HTTP) MCP server with that URL. The client discovers the authorization server on
  its own.

On first use, the client opens a browser window: sign in with your JHipster Online account and approve the scopes it
asks for. Clients either publish a client ID metadata document (an HTTPS URL used as their `client_id`) or register
themselves. Their registration must include the `authorization_code` grant; other grant types they list (such as
`jwt-bearer`) are ignored, and every client gets `authorization_code` and `refresh_token` only.

A request to `/mcp` without a token gets `401` with a `WWW-Authenticate` header naming the resource metadata and, in
`scope`, the scopes the offered tools use (without `app:generate` while generation is off). A call that needs a scope
the token lacks gets `403 insufficient_scope` with the scopes to ask for.

### Scopes

| Scope          | Lets the assistant                                                                         |
| -------------- | ------------------------------------------------------------------------------------------ |
| `jdl:read`     | Read your saved JDL models                                                                 |
| `jdl:write`    | Create and update your saved JDL models                                                    |
| `git:read`     | List the GitHub and GitLab organizations and repositories linked to your account           |
| `git:write`    | Push generated code to your GitHub or GitLab repositories, and open pull or merge requests |
| `app:generate` | Generate applications and CI/CD files with JHipster                                        |

`validate_jdl`, `describe_options`, `show_jdl_diagram`, `upgrade_advisor`, `search_docs`, the skills and the prompts
need only a signed-in token.
`get_task` needs the scopes of the tool that started the task, since its result can hold a download link or a pull
request: `app:generate`, plus `git:write` for `apply_jdl_to_repo`, `add_ci_cd` and a `create_app` to a repository. A
token without them gets HTTP 403 `insufficient_scope`, like any other tool call.

### See and revoke assistants

**Account > AI assistants** lists every assistant that can use your account, with its scopes and when it was last
used. Revoking one ends its access at once. Changing your password revokes them all. Using an old refresh token again
after it was rotated also revokes that assistant's access, since it means the token leaked. A client that sends two
refresh requests with the same token, one after the other, loses its access the same way: clients must use each
refresh token once. Such a revoked assistant also leaves the list.

An assistant can revoke its own tokens at `/oauth2/revoke` (RFC 7009) with only its `client_id`, as a public client:
revoking the refresh token also ends its access token at once. A token issued to another client is refused.

## Tools

| Tool                    | What it does                                                                                                       |
| ----------------------- | ------------------------------------------------------------------------------------------------------------------ |
| `validate_jdl`          | Checks JDL with the generator's own parser and returns its errors, or the applications and entities it describes.  |
| `show_jdl_diagram`      | Same check, then the entities and relationships as a diagram (see below) and as a Mermaid `erDiagram`.             |
| `describe_options`      | Lists a generator's options (`jhipster describe --json`): the keys of a JDL `config { }` block.                    |
| `search_docs`           | Searches the JHipster documentation (jhipster.tech) and returns matching sections with links.                      |
| `upgrade_advisor`       | Reads an app's `.yo-rc.json` and `package.json` and lists the steps to upgrade it. Runs nothing.                   |
| `list_jdl_models`       | Lists the JDL models saved in your account (JDL Studio).                                                           |
| `get_jdl_model`         | Reads one of them.                                                                                                 |
| `save_jdl_model`        | Creates or updates one of them.                                                                                    |
| `list_git_repositories` | Lists the GitHub and GitLab organizations and repositories you linked.                                             |
| `get_task`              | Reports a long task's status and result.                                                                           |
| `create_app`            | Generates an application from JDL or a `.yo-rc.json`, into a new repository or behind a short-lived download link. |
| `apply_jdl_to_repo`     | Applies JDL to an existing repository and opens a pull or merge request.                                           |
| `add_ci_cd`             | Adds a CI/CD pipeline to an existing repository through a pull or merge request.                                   |

`create_app`, `apply_jdl_to_repo` and `add_ci_cd` are listed only when the server enables generation. They return a
task at once; the assistant polls `get_task` until it ends. A download link works for anyone who has it until it
expires (10 minutes by default), so it is for the user only.

### The JDL diagram (MCP Apps)

`show_jdl_diagram` names an [MCP App](https://github.com/modelcontextprotocol/ext-apps) view,
`ui://jhipster-online/jdl-diagram.html`. Clients that support MCP Apps draw the diagram in the conversation; the view
is self-contained and makes no network request. Other clients show the Mermaid text from the same result. Both show
whether each side of a relationship is required: an end reads `1` when the relationship is required from the other
side and `0..1` otherwise (in Mermaid, `||` and `o|`). For a one-to-many, the "one" end is required when the inverse
field (in the "many" entity) is.

## Skills

The server distributes four skills over MCP, from `src/main/resources/mcp-skills/jhipster/`:

- `jdl`: write, read or fix JDL (with the JDL reference);
- `online-new-app`: create a new application;
- `online-entities`: change the entities of an application on GitHub or GitLab through a pull request;
- `online-ci-cd`: add a CI/CD pipeline.

Clients that support the Skills extension get them through `skills/list` and `skills/get`. Other clients see the same
files as resources under `skill://jhipster/`, and each skill as a prompt of the same name. The skills come from the
JHipster plugin; [SOURCE.md](../src/main/resources/mcp-skills/SOURCE.md) records the version and what changed.

## Limits

Per user: 120 MCP requests a minute, 20 generator calls a minute (every tool that runs the generator to check JDL or
options: `validate_jdl`, `show_jdl_diagram`, `describe_options`, and the JDL check of `create_app` and
`apply_jdl_to_repo`), and for long tasks 1 at a time, 10 an hour and 30 a day. Per IP address: 30 requests a minute to
the sign-in and token endpoints. Inputs are capped: JDL to check is 256 KB, a saved JDL model 200,000 characters (the
same limit as JDL Studio), and `.yo-rc.json` 64 KB. A tool call refused by a rate limit is a tool error whose
`_meta.retryAfterSeconds` says when to try again; HTTP endpoints answer `429` with a `Retry-After` header.

## Running a server

Settings live under `application.mcp` (see `ApplicationProperties`). In production (`application-prod.yml`):

| Environment variable     | Setting              | Notes                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       |
| ------------------------ | -------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `MCP_ISSUER`             | `issuer`             | Public URL of the server, without a trailing slash. Defaults to `jhipster.mail.base-url`. The MCP resource is `<issuer>/mcp`.                                                                                                                                                                                                                                                                                                                                                                                               |
| `MCP_SIGNING_KEY`        | `signing-key`        | **Required in production**: with the `prod` profile the application does not start without it. PKCS#8 PEM RSA key (the whole PEM, line breaks included) that signs access tokens, the same on every instance. Generate one with `openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072`; see [MCP signing key](../README.md#mcp-signing-key) for where it goes. In other profiles a key is made at startup: access tokens stop working at restart, while refresh tokens (stored in the database) still get new ones. |
| `MCP_GENERATION_ENABLED` | `generation-enabled` | `false` by default. Turn it on only once generation runs in a worker without network access.                                                                                                                                                                                                                                                                                                                                                                                                                                |
| `MCP_DOWNLOAD_KEY`       | `download-key`       | **Required in production when generation is on**: with the `prod` profile and `MCP_GENERATION_ENABLED=true` the application does not start without it. HMAC key of download links, the same on every instance. Generate one with `openssl rand -base64 32`; see [MCP signing key](../README.md#mcp-signing-key).                                                                                                                                                                                                            |
| `MCP_ALLOWED_ORIGINS`    | `allowed-origins`    | Browser origins allowed to call `/mcp`, comma separated, besides the issuer's own. A port may be `*` (`http://localhost:*`). A request with any other `Origin` header gets `403`; requests without one (desktop and server-side clients) are not affected.                                                                                                                                                                                                                                                                  |
| `MCP_DOCS_ENABLED`       | `docs.enabled`       | `true` by default: `search_docs` indexes `https://www.jhipster.tech/sitemap.xml` at startup and every 24 hours, one page at a time.                                                                                                                                                                                                                                                                                                                                                                                         |

Other settings: `rate-limits.*` (the numbers above), `docs.base-url`, `docs.max-pages`, `docs.refresh-interval`,
`client-metadata.*` (timeouts and size of client ID metadata documents), `access-token-time-to-live` (1 hour) and
`refresh-token-time-to-live` (30 days).

Not supported yet: the MCP Tasks extension (the MCP Java SDK, 2.2.0, has no support for it; long work goes through
`get_task`), and a second instance (rate limits and the generator queue are in memory).
