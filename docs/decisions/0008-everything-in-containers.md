---
created: 2026-09-22
provenance: unreviewed
description: How the application is deployed and run in production and locally.
---

# 0008: The whole application runs in containers

Amended by an agent on 2026-11-10. The registry, the commit tags, the deploy step and the scheduled backup are decided and not built, and the record now says so.

Amended by an agent on 2026-12-26 with the addresses of the static files.

Amended on 2026-11-24 with [Local development serves everything from the image](#local-development-serves-everything-from-the-image), which the user decided.

## Decision

Every running piece is a container on one host in an EU region: a reverse proxy, the Spring Boot application, and PostgreSQL. [`compose.yaml`](../../compose.yaml) describes production, and local development loads [`compose.dev.yaml`](../../compose.dev.yaml) on top of it.

This extends [0007](0007-postgres-in-a-container.md), which containerised the database. The application follows it for the same reason: what runs in production is then the artefact that was tested, not a jar copied onto a host whose Java version nobody checked.

## What this forces into the open

A managed platform would have terminated TLS, held the registry and handled restarts. Containerising everything makes each of those an explicit component, and leaving any of them implicit is how a system arrives at week 12 without HTTPS.

**TLS is now ours.** A reverse proxy container terminates it and obtains certificates from Let's Encrypt automatically, renewing without a cron job. This is a component the plan did not previously name, and it is the one that would otherwise have been discovered late.

## The proxy is Traefik

2026-09-23, replacing Caddy.

Traefik reads its routes from labels on the containers it routes to. A service gets a route by adding labels beside its own definition in [`compose.yaml`](../../compose.yaml), with no proxy configuration file to keep in step. Today that is one service, `app`, so the gain is for the services added later rather than for this one.

The cost is the docker socket. Traefik's docker provider reads it, and whoever controls that socket controls the host, which holds the member register. Mounting it `:ro` makes the file read-only, not the API. A socket proxy that passes only the read-only calls Traefik makes was offered and declined. A flaw in Traefik, which faces the internet, is therefore a flaw in the host.

Caddy did the same job in a four-line `Caddyfile` with no socket at all, and remains the fallback if the socket becomes the deciding cost.

**The registry is GHCR.** Container storage and bandwidth there are free for private images as well as public, so the repository does not have to be made public to hold images. GitHub's own wording is "currently free", which is a hedge worth remembering rather than acting on.

**Images are tagged with the commit sha, not only `latest`.** Two things depend on this: rolling back is pulling the previous tag, and the question "which version is running" has an answer. A `latest`-only setup can answer neither.

Neither the registry nor the tags are in use as of 2026-11-10. [`build.yml`](../../.github/workflows/build.yml) builds the image as `teaterihuskvarna:<commit>` on the runner and pushes it nowhere. [`compose.yaml`](../../compose.yaml) runs `${APP_IMAGE:-teaterihuskvarna:dev}`, which it builds on the host, so what would run in production today is not the image CI built.

## Building the image

A layered [`Dockerfile`](../../Dockerfile) with a pinned JRE base image, not `spring-boot:build-image`.

Buildpacks are the tempting option because they need no Dockerfile at all. They lose here on the project's own maintenance model. Routine maintenance in this project is approving a green Dependabot pull request, and Dependabot reads a `FROM` line but cannot see the JDK buried inside a buildpack. Choosing buildpacks means the base operating system and the Java runtime update on somebody else's schedule, invisibly, which is the opposite of what the rest of the setup is arranged to do.

The secondary gains are real but not the argument: a layered Dockerfile lands near 100 MB against roughly 300 MB for the Ubuntu-based buildpack, and layer caching means a code change pushes kilobytes rather than the whole image.

The cost is about twenty lines of [`Dockerfile`](../../Dockerfile) to own.

## Local development serves everything from the image

[`compose.dev.yaml`](../../compose.dev.yaml) mounts no source into the application's container, and stylesheets, scripts and images come from the jar like the templates. A change to any of them, or a `git pull`, shows after `docker compose up -d --build`. Decided by the user on 2026-11-24, choosing between this, a warning when the image is older than the checkout, and mounting the templates as well.

### Agent notes

Until 2026-11-24 the dev stack mounted [`src/main/resources/static`](../../src/main/resources/static/) read-only and served it before the jar's copy, so an edited stylesheet showed on reload. The templates are compiled into the image, so after a pull without `--build` the page combined a new stylesheet with old templates. That is the likely cause of #283, where each start page card drew its title, date and summary on top of each other. The stylesheet from #258 puts a card's children in two rows of a subgrid, and the markup from before #258 had four or five children with no boxes around them, so a subgrid with no rows to spare stacks every child after the second in its last row. Reproduced in Chromium on 2026-11-24 from the two versions of the markup and the current stylesheet, with the first card's title at y = 501 px and both its paragraphs at y = 489 px. The reporter's machine was not checked, so the stale image there is inferred from that match.

A rebuild alone does not reach the browser. The jar dates every file 1980-02-01, so on 2026-11-24 a fresh image answered `304` to an `If-Modified-Since` of that date and of any later one, and a browser that had cached the old stylesheet would have kept it. [`application-dev.yaml`](../../src/main/resources/application-dev.yaml) therefore sends no `Last-Modified` in development.

Since 2026-12-26 a page links to its static files under an address with the build's commit in it, `/build/1a2b3c4/css/site.css`, and only that address may be kept, for a year ([`StaticFiles`](../../src/main/java/se/teaterihuskvarna/web/StaticFiles.java)). The next commit gives every file a new address, so a new build reaches the browser without asking whether a file has changed. An image built with uncommitted changes shares its commit with other builds. Its pages link to the plain addresses, which no browser may keep, so the edit and rebuild loop here works as before.

The cost is the rebuild. After a change to [`site.css`](../../src/main/resources/static/css/site.css) alone, `docker compose build app` took 21 s on 2026-11-24, most of it `mvnw package` with its 167 unit tests, before the application restarts. Mounting the templates as well would keep a live reload, but needs jte-models' `DynamicTemplates`, which compiles templates at run time and so a JDK in the dev image and the `gg.jte:jte` compiler in the jar, and Java would still be stale after a pull.

## Deploying

The decision is that GitHub Actions builds and pushes the image on a green build of `main`, then connects over SSH and runs `docker compose pull && docker compose up -d`. Deployment is then something CI does deliberately, at a moment recorded in the Actions log.

This is not built as of 2026-11-10. No workflow logs in to a registry, pushes an image or opens an SSH connection, and the repository has no Actions secrets, no environments and no tags.

The alternative is an agent on the host polling the registry, such as Watchtower. Rejected: it deploys whatever is newest whenever it notices, with nobody watching, and pointing that mechanism at a database container is a way to lose data to an unattended major version upgrade.

## Backups against a containerised database

From [0007](0007-postgres-in-a-container.md), unchanged in substance but concrete now:

- PostgreSQL's data lives in a named volume, not in the container's writable layer. A container that is replaced on every deployment must not be where the member register lives.
- A scheduled job runs `pg_dump` and ships the result, encrypted, to storage on another machine in an EU region.
- The restore has to have been run into an empty database and checked before launch.

As of 2026-11-10 the first holds, since [`compose.yaml`](../../compose.yaml) keeps PostgreSQL's data in the named volume `postgres-data`. The second is not built, and [0007](0007-postgres-in-a-container.md) says what exists in its place.

## What it costs to undo

Moving to a managed platform later means keeping the image and deleting the compose file, the proxy and the backup job. The image is the portable part, so this is the direction that stays cheap.
