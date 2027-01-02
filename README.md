# JHipster Online

[![Build Status][github-actions-jhonline-image]][github-actions-url] [![Docker Pulls](https://img.shields.io/docker/pulls/jhipster/jhipster-online.svg)](https://hub.docker.com/r/jhipster/jhipster-online/)

JHipster Online is a Web application that allows to generate [JHipster applications](https://www.jhipster.tech/)
without installing JHipster on your machine.

This is an Open Source project ([Apache 2 license](https://github.com/jhipster/jhipster-online/blob/main/LICENSE.txt))
that powers the [https://start.jhipster.tech/](https://start.jhipster.tech/) website.

You can use [https://start.jhipster.tech/](https://start.jhipster.tech/) for free, but if you find a bug or need a specific
feature, you are welcome to contribute to the project. You can also choose to clone or fork the project, and have your own version
that is hosted within your company.

## Quick start guide

JHipster Online is a JHipster application, so you can follow the [JHipster documentation](https://www.jhipster.tech/) to
learn how to configure and set up JHipster Online.

This quick start guide uses the default configuration that comes with JHipster Online: please read
the next section for details on configuring the application.

- Install and run the front-end:

```
yarn install && yarn start
```

- Run the database:

```
docker-compose -f src/main/docker/mysql.yml up -d
```

- Run the back-end:

```
./mvnw
```

## AI assistants (MCP)

JHipster Online serves a Model Context Protocol endpoint at `/mcp`, so AI assistants such as Claude Code can design,
validate and save JDL models, and generate applications, for a signed-in user. See [docs/mcp.md](docs/mcp.md).

## Specific configuration

This section covers what is specific to JHipster Online over a normal JHipster application.

For standard JHipster configuration, the [JHipster common application properties](https://www.jhipster.tech/common-application-properties/)
will probably be very useful.

### JHipster installation and execution

JHipster Online generates a JHipster application by running the `jhipster` command line. In order for that
command line to work, you need to have JHipster installed on your machine.

We recommend you use the "Yarn installation" from the official [JHipster installation documentation](https://www.jhipster.tech/installation/).

If you need more configuration options for running the JHipster command, you can modify:

- the location of the `jhipster`
- the location of the `node` command used to run it
- the timeout value for that command (the default is 120 seconds - please note that on our production server a generation usually
  takes 5 to 6 seconds)
- the temporary folder in which the application will be generated (`/tmp` by default)

Those are customized using the Spring Boot `application-*.yml` files as usual, for example:

```
application:
    jhipster-cmd:
        cmd: /usr/local/bin/jhipster
        node-cmd: /usr/local/bin/node
        timeout: 60
    tmp-folder: /tmp
```

Each run of the generator has its own empty home folder, so it does not read the `~/.yo-rc-global.json` of the user running
the server. If `node` or `keytool` is a version manager shim that needs the real home folder:

- set `node-cmd` to the real `node` binary, otherwise the runs fail
- set `JAVA_HOME`, otherwise the applications are generated without their KeyStore

### Database configuration

JHipster Online works with a MySQL database, that is configured in the usual `application-*.yml` Spring Boot configuration
files, using the standard `spring.datasource` keys.

### Security

JHipster Online uses JWT to secure the application. For a production application, it is therefore **mandatory** that:

- The `jhipster.security.authentication.jwt.key` is configured, and that key is stored securely (**not** commited in your application's Git repository).
  We recommend to configure it as an environment variable on your server, or in a specific Spring Boot `application.yml` file that is stored
  in your application's folder on your production server (which is our configuration on the official [JHipster Online website](https://start.jhipster.tech/)).
- The application is only available through HTTPS. You can configure it using Spring Boot (please read the comments in the `application-prod.yml` file), or
  using an Apache 2 HTTP server with Let's Encrypt on front of your application (which is our configuration on the official [JHipster Online website](https://start.jhipster.tech/)).

### MCP signing key

The MCP endpoint (`/mcp`) has its own OAuth authorization server, and its access tokens are signed with an RSA key.
In production (`prod` profile) that key is **mandatory**: the application refuses to start without it, because a key made
at startup would sign out every AI assistant at each restart and would differ from one instance to the next.

Give it in the `MCP_SIGNING_KEY` environment variable (Spring setting `application.mcp.signing-key`), as a PKCS#8 PEM RSA
private key of 2048 bits or more. Use the same key on every instance, keep it out of Git, and store it like the JWT key above.
Generate one outside the checkout, so that it never ends up in Git or in a Docker image built from it (`.dockerignore`
also leaves out `*.pem` files):

```
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out ~/mcp-signing-key.pem
export MCP_SIGNING_KEY="$(cat ~/mcp-signing-key.pem)"
```

The value is the whole PEM file, line breaks included. On the official website it is the `MCP_SIGNING_KEY` secret of the
GitHub repository, which the [deploy.yml workflow](.github/workflows/deploy.yml) passes to Google App Engine. In development
no key is needed: one is made at startup and a warning is logged.

The application generation tools of the MCP endpoint (`MCP_GENERATION_ENABLED`, off by default) also need a key, for the
short-lived download links of generated applications. Once generation is on, the `prod` profile does not start without
`MCP_DOWNLOAD_KEY` (Spring setting `application.mcp.download-key`), a secret shared by every instance. Generate it with
`openssl rand -base64 32`, and add it as the `MCP_DOWNLOAD_KEY` secret of the GitHub repository for the App Engine deployment.

The production profile also needs the public URL of the server in `MCP_ISSUER` (Spring setting `application.mcp.issuer`),
such as `https://start.jhipster.tech`: it is the OAuth issuer, and AI assistants connect to `<issuer>/mcp`. Without it, the
issuer falls back to `jhipster.mail.base-url`, and the application does not start while that is still its
`http://my-server-url-to-change` placeholder. Setting `MCP_ISSUER` to an empty string does not fall back: the
application refuses to start. The `gcp` profile defaults it to `https://start.jhipster.tech` for the official website,
and `MCP_ISSUER` overrides it there too.

### Behind a reverse proxy

The `prod` profile uses `server.forward-headers-strategy: native`: Tomcat's RemoteIpValve takes the client address from
`X-Forwarded-For`, read from the right up to the first address that is not a trusted proxy, so a client cannot choose its
own address (the rate limits of the AI assistants' sign-in and token endpoints are keyed on it). It also applies
`X-Forwarded-Proto`, `X-Forwarded-Host` and `X-Forwarded-Port`, so redirects and the URLs the server builds use the public
host and scheme. `X-Forwarded-Prefix` is not applied: serve the application at the root of its host.

Private addresses are trusted as proxies by default. When your proxy or load balancer has a public address, give it in
`TRUSTED_PROXIES` (a regular expression), or every client is seen with the proxy's address. A load balancer that appends
addresses of its own after the client's that you cannot list, such as the forwarding rule address of Google App Engine
flexible (`X-Forwarded-For: CLIENT_IP,GLOBAL_FORWARDING_RULE_IP`), is told with
`application.mcp.rate-limits.load-balancer-hops` (`LOAD_BALANCER_HOPS` in the `gcp` profile, which sets 1): the
per-address limits skip that many addresses.

A proxy that rewrites `Host` must send `X-Forwarded-Host`: the browser's redirects and the URLs the server builds, such as
the `Link` headers of paginated lists, use that host. `MCP_ISSUER` only sets the OAuth issuer and the MCP resource; it does
not replace `X-Forwarded-Host`.

### Mail

E-mails are used to validate users' e-mail addresses or to send "forgotten password" e-mails. They are disabled by default,
but it might be a good idea to configure them once the application is in production.

To configure e-mail sending, you need to configure the `jhipster.mail` keys (see [JHipster common application properties](https://www.jhipster.tech/common-application-properties/)),
and the Spring Boot standard `spring.mail` keys.

When running the app with the `dev` profile, make sure to start the development mail server with:

```
docker-compose -f src/main/docker/mailserver.yml up -d
```

You can view the mails sent by JHipster with the MailHog UI at [http://localhost:8025](http://localhost:8025).

### GitHub configuration

GitHub is configured using the `application.github` keys in the `application-*.yml` configuration files.

JHipster Online can work on the public GitHub instance on [https://github.com](https://github.com) as well
as any private instance of GitHub Enterprise that is configured inside your company.

JHipster Online has to be configured as an "OAuth App": create a `jhipster` organization,
and go to that organization's "Settings > Developer Settings > OAuth Apps" to create a new "OAuth App" with
the required credentials. This will allow JHipster Online to create applications and pull requests on your
behalf. JHipster Online uses `https://your-jhipster-online-url/api/github/callback` as callback endpoint.

JHipster Online also needs to have a specific "JHipster Bot" user configured, like the  
[https://github.com/jhipster-bot](https://github.com/jhipster-bot) used by the official [JHipster Online website](https://start.jhipster.tech/).

Here is the final configuration, that should be set up inside the `application-dev.yml` file for
development, and inside the `application-prod.yml` file for production.

```
application:
    github:
        host: https://github.com # The GitHub to connect to (by default: the public GitHub instance)
        client-id: XXX # The OAuth Client ID of the application on GitHub
        client-secret: XXX # The OAuth Client secret of the application on GitHub
```

### GitLab configuration

Similarly to GitHub, your GitLab configuration must be placed in your `application-*.yml` using the `application.gitlab`
keys.

JHipster Online can work on the public GitLab instance on [https://gitlab.com](https://gitlab.com) as well
as any private instance of GitLab that is configured inside your company.

JHipster Online needs to have a specific "JHipster Bot" user configured: create that user (if you have your own private instance, you can call it
`jhipster-bot`, otherwise choose the name you like), and log in using that user.

Once logged in, the required API credentials can be created by going to "Settings > Applications > Add new application".
Create a new application:

- Its name is `jhipster`
- The redirect URI is `https://your-jhipster-online-url/api/gitlab/callback`
- It has the `api` and `read_user` scopes

Save that new application and store safely the `Application Id` and `Secret` values, so you can use them to configure
the `application-*.yml` files.

Here is the final configuration, that should be set up inside the `application-dev.yml` file for
development, and inside the `application-prod.yml` file for production.

```
application:
    gitlab:
        host: https://gitlab.com # The GitLab to connect to. The main public GitLab instance is default here.
        client-id: XXX # Your GitLab application Id
        client-secret: XXX # Your GitLab application secret
        redirect-uri: XXX   # The URI where the user will be redirected after GitLab authentication. This URI
                            # must be registered in you GitLab application callback URLs
```

## Building for production

To generate a production build, like any normal JHipster application, please run:

```
./mvnw -Pprod clean package
```

### Using Docker

You can also fully dockerize your application and all the services that it depends on.
To achieve this, first build a docker image of your app by running:

```
docker build -t jhonline .
```

Then run, with the stored MCP signing key described in [MCP signing key](#mcp-signing-key) (the `prod` profile does not
start without it). Use the same key every time: access tokens signed with another key stop working when the container
is recreated.

```
export MCP_SIGNING_KEY="$(cat ~/mcp-signing-key.pem)"
docker compose -f src/main/docker/app.yml up -d
```

The Docker startup command disables Base64 intrinsics with `-XX:-UseBASE64Intrinsics` to mitigate
[Java4Shell (CVE-2026-114938)](https://openjdk.org/groups/vulnerability/advisories/2026-11-17).
Existing deployments must be rebuilt and redeployed, or redeployed with this flag appended to `JAVA_OPTS`.
This mitigation does not replace upgrading to a patched JDK.

## Deployment to Google App Engine (GAE) Flexible Environment

- The project can be deployed to [GAE flexible environment](https://cloud.google.com/appengine/docs/flexible/) by simply [creating a tagged release](https://github.com/jhipster/jhipster-online/releases).

- Creating a new release triggers the [deploy.yml GitHub Actions workflow](https://github.com/jhipster/jhipster-online/blob/main/.github/workflows/deploy.yml), which validates the `vX.Y.Z` tag and syncs `pom.xml` and `package.json` to that version before building the image (bump both files on `main` as well to keep the repository version aligned).

- The above workflow includes a Docker build and pushes the image to [Google Container Registry](https://cloud.google.com/container-registry/). [Cloud Monitoring](https://cloud.google.com/monitoring) and [Cloud Logging](https://cloud.google.com/logging) are used for
  obtaining application logs and monitoring.

#### Steps for Deployment

- Increment the version numbers in [`pom.xml`](https://github.com/jhipster/jhipster-online/blob/d61bdbc3b6354516756c57626455be180eb4352e/pom.xml#L8) and [`package.json`](https://github.com/jhipster/jhipster-online/blob/d61bdbc3b6354516756c57626455be180eb4352e/package.json#L3).
- Check that the repository has the `MCP_SIGNING_KEY` secret (Settings > Secrets and variables > Actions), with the
  PEM key described in [MCP signing key](#mcp-signing-key). Without it the new version does not start. Do not replace it
  on each release: a new key signs out every AI assistant.
- Create a tagged release. All you have to do is got to the [releases section](https://github.com/jhipster/jhipster-online/releases)
  and edit the draft created by `github-actions`.

## Help and contribution to the project

Please note that this project is part of the [JHipster organization](https://github.com/jhipster) and it follows the rules
of the [JHipster project](https://github.com/jhipster/generator-jhipster).

### If you have an issue, a bug or a feature request

Please follow our [contribution guide](https://github.com/jhipster/jhipster-online/blob/main/CONTRIBUTING.md).

### If you have a question or need help

You should [post it on Stack Overflow using the "jhipster" tag](https://stackoverflow.com/questions/tagged/jhipster?sort=newest).

### Code of conduct

We have the same code of conduct as the main JHipster project:
[JHipster code of conduct](https://github.com/jhipster/jhipster-online/blob/main/CODE_OF_CONDUCT.md).

[github-actions-jhonline-image]: https://github.com/jhipster/jhipster-online/workflows/Application%20CI/badge.svg
[github-actions-url]: https://github.com/jhipster/jhipster-online/actions
