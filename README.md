# Teater i Huskvarna

Website and member register for the Teater i Huskvarna association. What the system has to do is in [docs/projektplan.md](docs/projektplan.md); why it is built this way is in [docs/decisions/](docs/decisions/).

## Getting started

### What to install

- Git.
- Docker Desktop on Windows or macOS, or Docker Engine with the compose plugin on Linux. Docker Desktop has to be running before any `docker` command works.
- VS Code if you want it. It is optional, and the [VS Code](#vs-code) section covers what [`.vscode/`](.vscode/) sets up.
- Python 3 (py on Windows) and `mmdc`, only if you want to run [`docs/check.py`](docs/check.py).

Nothing else. Java and Maven are not installed on your machine: the build runs inside a container with a pinned JDK 25 and the checked-in Maven wrapper ([`mvnw`](mvnw)), per [decisions/0011](docs/decisions/0011-maven-and-the-build-in-a-container.md). Every command in this section works in PowerShell and in a POSIX shell. The multi-line commands further down are written for a POSIX shell, so on Windows use the VS Code tasks for those, or Git Bash, which `sh e2e/run.sh` needs too.

### First run

1. Clone the repository and go into it: `git clone https://github.com/AlexanderReaper7/teaterihuskvarna.git` then `cd teaterihuskvarna`.
2. Run every test and check once: `Ctrl+Shift+B` in VS Code, or the command under [Tests](#tests). The first build downloads Maven and every dependency and takes a few minutes; later builds reuse them. Besides the tests, it creates `.env` from [`.env.example`](.env.example) and installs the [git hooks](#git-hooks). Git ignores `.env`, so what goes in it stays on the machine. The public pages show the development dataset's published content without a Sanity token, because that dataset answers queries from anyone. Set `SANITY_API_KEY` only for the Studio's draft preview. Automated tests need no Sanity token.
3. Build and start the stack: `docker compose up -d --build`.
4. Check that five containers are running: `docker compose ps` lists `proxy`, `app`, `db`, `mail` and [`studio`](studio/).
5. Open [http://localhost:8000/](http://localhost:8000/). If the page does not load yet, the application is still starting. `docker compose logs -f app` shows it, and it is ready at the line `Started Application in ... seconds`. Ctrl+C stops following the log, not the application.

### Logging in

Nobody has a password. The development index offers immediate login for any listed member or administrator. This shortcut exists only under the `dev` profile, and the application refuses to start under that profile when `SITE_URL` is set, which production does and no development stack does. Normal login uses an email link, and locally every mail goes to Mailpit instead of a real inbox.

1. On [http://localhost:8000/dev](http://localhost:8000/dev), which is the development index, pick a seeded member or administrator. `Log in now` opens that account's page immediately. `Send link` tests the normal email flow: the application mails that address a login link.
2. For the email flow, open [Mailpit](http://localhost:8000/mailpit/), and open the newest mail. It gives you two ways in:
    - **The Link.** Follow it in the same browser that requested it. It works for one hour and only in that browser.
    - **The code.** If you read the email on another device, copy the six-digit code from it and enter it on the page that says "TITTA I DIN E-POST".

The seeded people are invented, under `.test` addresses that cannot reach anyone. Karin Holmberg has both a member account and an administrator account on the same address, which is the case the two login pages (`/logga-in` and `/admin/logga-in`) exist for.

### Presenting the completed flows

Start at [the public home](http://localhost:8000/). Its menu connects the calendar, news, association pages, membership application and member login. The home page links to event and news details. The footer links to administration. Member and administrator pages each keep their section menu available throughout the section. The development index is separate at [developer tools](http://localhost:8000/dev).

Use the development index and [Mailpit](http://localhost:8000/mailpit/) to sign in with an invented account in the same browser that requested the link.

- [Member overview](http://localhost:8000/medlem) connects contact details, fee status and payment instructions, household creation and management, invitations, offers and registrations, documents and volunteer bookings. The household owner can edit or remove people, including people with accounts. Members can leave; an owner first chooses a successor with an account, or administrators take over when none remains. Administrators can change the owner. Removal preserves membership and accounts.
- [Administrator overview](http://localhost:8000/admin) connects the member register, household management, fee marking, CSV exports, offers and registrations, documents, volunteer shifts and mailings. It also manages administrator accounts and links to Sanity for editing public content and Brevo for recipient groups and campaigns. Sanity links use `SANITY_STUDIO_URL`; without a configured address the pages explain that the editor is not connected and link to [Sanity's project dashboard](https://www.sanity.io/manage). The administrators' own guide to these pages, in Swedish, is [docs/administrator-guide.md](docs/administrator-guide.md).
- **Starta rundturen** on the administrator overview starts a walkthrough of the member register, fees, exports and mailings, one step at a time on the real pages ([`tour.js`](src/main/resources/static/js/tour.js)). The same button on the member overview starts the members' walkthrough of Mina sidor.

Public content comes from the development Sanity dataset. Login and invitation mail goes to Mailpit. Brevo contact updates and campaign drafts use an in-memory fake by default, so the development stack can demonstrate preparing a mailing but does not send a real campaign. The [local stack](#the-local-stack) section describes the Sanity connection and switching to a real Brevo account.

### Search and shared links

Public pages include a description, canonical URL and [Open Graph](https://ogp.me/) metadata. Event and news pages use their title, summary and main image; other pages use their text or a fixed description. Canonical URLs and [the sitemap](http://localhost:8000/sitemap.xml) use `SITE_URL`, the configured address also used for login mail. They never use the request's Host header.

The sitemap includes published public pages and articles. It excludes future news and account pages. The same paths are available at `/api/content/public-paths`. Draft previews and pages without public metadata have `noindex, nofollow`; [robots.txt](http://localhost:8000/robots.txt) points crawlers to the sitemap. These directions do not replace the application's access checks.

### Everyday commands

| To | Run |
| --- | --- |
| Start the stack | `docker compose up -d` |
| See a change to Java code, a template, CSS, JavaScript or an image, or the code a `git pull` brought | `docker compose up -d --build` |
| Follow the application's log | `docker compose logs -f app` |
| Stop the stack, keep the database | `docker compose down` |
| Stop the stack and delete the database | `docker compose down -v`. The next start seeds it again. |
| Run every test and check before a commit | `Ctrl+Shift+B` in VS Code, or the command under [Tests](#tests) |

### How changes reach main

Every change reaches `main` through a pull request, from a branch made from an issue, step by step in [the guide](docs/branches-and-pull-requests.md). Whoever has write access may merge it once its checks have passed. The rules and their reasons are in [decisions/0020](docs/decisions/0020-pull-requests-and-merging.md).

GitHub does not enforce this: `main` has no branch protection ([0003](docs/decisions/0003-no-branch-protection-yet.md)). A push to `main` goes through, so check which branch you are on.

### Git hooks

The hooks live in [`.githooks/`](.githooks/). Every Maven build (`verify`, `test`, any of the VS Code Maven tasks) copies them into `.git/hooks/` at its first step, so a clone gets them from its first build and every later build keeps them current. `docker compose up --build` does not install them, because the image build works on a copy of the repository.

| Hook | Runs | Does |
| --- | --- | --- |
| [`post-checkout`](.githooks/post-checkout) | After `git switch`, `git checkout` and `git worktree add`. Not after `git clone`, which runs before any hook is installed. | Copies [`.env.example`](.env.example) to `.env` when there is none. In a git worktree it also adds `BUILD_GIT_DIR` and `BUILD_GIT_WORKTREE` to `.env`, which the image build needs to find the repository's history. |

The build overwrites a hook of your own with the same name. A git worktree uses the main checkout's `.git/hooks/`, so the build skips the copy there.

`.env` is created in more places than the hook: the Maven build and the VS Code compose tasks also copy [`.env.example`](.env.example) when `.env` is missing. None of them ever changes an existing `.env`.

### Updating an existing clone

A clone made before [`f9df7d5`](https://github.com/AlexanderReaper7/teaterihuskvarna/commit/f9df7d5) (2026-09-24) needs these steps once. On Windows the build otherwise fails with `./mvnw: not found`, because git checked [`mvnw`](mvnw) out with CRLF line endings. [`.gitattributes`](.gitattributes) now pins them to LF.

1. Commit or stash your own changes. The reset in step 3 throws away anything uncommitted.
2. Pull: `git pull`
3. Check the files out again with the new line endings: `git rm --cached -r -q .` then `git reset --hard`
4. Delete the old database volume, which fails Flyway's checksum since V1 changed: `docker compose down -v`
5. Run every test and check once, as in [First run](#first-run) step 2, to install the git hooks and create `.env` if it is missing. An existing `.env` must set `POSTGRES_PASSWORD`; [`.env.example`](.env.example) sets it to `local-development-only` in the local development lines.
6. Build and start: `docker compose up -d --build`

`git ls-files --eol mvnw` should print `i/lf    w/lf`. If it prints `w/crlf`, step 3 did not run.

### When something goes wrong

- **`required variable POSTGRES_PASSWORD is missing a value`.** `.env` is missing or leaves `POSTGRES_PASSWORD` empty. `docker compose` reads `.env` before anything in this repository runs, so in a fresh clone it cannot create one. Run a build first, as in [First run](#first-run) step 2, or `cp .env.example .env`.
- **`./mvnw: not found` during the build.** [`mvnw`](mvnw) has Windows line endings. Follow [Updating an existing clone](#updating-an-existing-clone).
- **The app container stops, and its log says `Migration checksum mismatch`.** The database volume was created by an older version of a migration. `docker compose down -v` deletes it, and the next start builds it again.
- **`address already in use` or `port is already allocated` on 8000.** Another program has the port. Set `PROXY_HTTP_PORT=8001` in `.env`, run `docker compose up -d` again and use [http://localhost:8001/](http://localhost:8001/).
- **`Cannot connect to the Docker daemon`, or on Windows `error during connect`.** Docker is not running. Start Docker Desktop and wait until it says it is running.
- **The build fails at `checkstyle`, `spotbugs` or `pmd`.** The code breaks one of the static analysis rules, and the message names the file and line. See [Static analysis](#static-analysis).
- **The app cannot connect to the database after you changed `POSTGRES_PASSWORD` in `.env`.** The database reads the password only when its volume is created. `docker compose down -v` deletes the volume, and the next start builds it again with the new password. A database client on the host uses the same password.
- **The app container keeps restarting, and its log says `The dev profile is active and SITE_URL is set`.** `.env` sets `SITE_URL`, which only production does. Leave it empty locally: the `dev` profile builds its own address from `PROXY_HTTP_PORT`, and a shared stack takes `SHARE_URL`. On the production host the fix is the opposite one, and the message names the lines to remove.
- **Anything else.** Read the end of `docker compose logs app`. The first `ERROR` line usually names the problem.

## The local stack

The stack is Traefik, the Spring Boot application behind it, and PostgreSQL
18.6. Flyway applies the migrations in [`src/main/resources/db/migration`](src/main/resources/db/migration/) at
startup.

[`compose.yaml`](compose.yaml) alone is production. `COMPOSE_FILE` in [`.env.example`](.env.example) adds
[`compose.dev.yaml`](compose.dev.yaml), which must never be loaded in production: a production
`.env` starts from [`.env.production.example`](.env.production.example), which has no such line
([runbook](docs/runbook.md)). The dev file serves plain
HTTP on `PROXY_HTTP_PORT` (8000 unless set), turns on the `dev` profile with
invented settings ([`application-dev.yaml`](src/main/resources/application-dev.yaml)) and invented members, and starts
Mailpit, which catches every mail the application sends, and Sanity Studio at [http://localhost:3333/](http://localhost:3333/). Studio uses the `dev` dataset unless `SANITY_DATASET_NAME` selects another one, and previews the application on `PROXY_HTTP_PORT`. Set `STUDIO_HTTP_PORT` to change its host port. Studio code changes need `docker compose up -d --build studio`.

A database client on the host, such as VS Code, connects to PostgreSQL at `127.0.0.1`, port 5432 unless `POSTGRES_HOST_PORT` sets another, with the database, user and password from `POSTGRES_DB`, `POSTGRES_USER` and `POSTGRES_PASSWORD` in `.env`. The port is bound to loopback only, so nothing else on the network reaches it. The application itself still connects to `db:5432` inside the stack.

Under the `dev` profile, [http://localhost:8000/dev](http://localhost:8000/dev) is the development index. It lists every route, has two buttons per seeded member and
administrator: `log in now`, which logs in at once, and `Send link`, which mails that address a login link, and shows the schema
version, the commit the jar was built from, whether it was built with
uncommitted changes, and who is logged in. Open the link in Mailpit's UI at
[http://localhost:8000/mailpit/](http://localhost:8000/mailpit/), which Traefik routes to Mailpit. The same data is JSON under `/api/development/`, which
answers 404 without the profile.

The public pages read from Sanity in development and production. Development defaults to the Studio's project `gk5ur3tb` and dataset `dev`; `SANITY_PROJECT_ID` and `SANITY_DATASET_NAME` override them. Production requires both settings explicitly. The public start page is at `/` in every profile. `SANITY_API_KEY` supplies read access for private content and draft preview
([0021](docs/decisions/0021-content-from-sanity.md)). Brevo contacts and mailings under the `dev`
profile go to an in-memory Brevo that sends nothing; `BREVO_API=http` and the
`BREVO_` lines make them real contacts and drafts in a Brevo account
([0026](docs/decisions/0026-outbox-and-brevo-contacts.md)).

The stack serves everything from its image, stylesheets and scripts included, so any change to the code, a `git pull` included, shows only after `docker compose up -d --build`. A stylesheet served from the checkout ran ahead of the templates compiled into an older image ([0008](docs/decisions/0008-everything-in-containers.md#local-development-serves-everything-from-the-image)).

The association's editors use Sanity hosting, separate from this development stack, as decided in [0021](docs/decisions/0021-content-from-sanity.md). [Studio instructions](studio/README.md) cover deployment, and [the editor guide](docs/editor-guide.md) is the editors' own step-by-step guide, in Swedish. The local Studio requires a Sanity login and internet access. Published edits appear on the application within 45 seconds, or on the next request after the publish webhook clears its cache. Automated tests alone use [`fixture.json`](src/main/resources/content/fixture.json), with their own source settings and no Sanity credentials.

The `dev` dataset answers queries without a token. On 2026-11-10 a `count(*)` sent without one returned 89 documents: 32 image assets and 57 content documents. Of the 57, 44 have a `wp-` id from the import of the old WordPress site on 2026-10-31 ([Studio instructions](studio/README.md#importing-the-old-site)), 12 were created by the demo import on 2026-09-30, and 1 was created on 2026-10-28. So the dataset holds the old site's real text, names and pictures beside invented demo content, and no API key protects any of it. Whatever an editor publishes in `dev` can be read by anyone through Sanity's API from that moment, also when no page shows it, so nothing that must stay private goes into a published document. A draft needs a token to read ([0006](docs/decisions/0006-sanity-for-now.md)). Event and news dates are fixed Sanity values, editable in Studio. Tests still resolve fixture dates relative to the test day.

### Sharing the dev stack

A Tailscale Funnel shows the dev stack to people off the tailnet. [`compose.share.yaml`](compose.share.yaml) puts the site, Mailpit and Studio behind a password and points login links at the public address. The administration link opens Studio at `/studio/` on that address, and Studio previews the shared site. Add the shared origin to the Sanity project's CORS origins with credentials. Add the share file to `COMPOSE_FILE`, set `SHARE_URL` and `SHARE_BASIC_AUTH` as [`.env.example`](.env.example) describes, and `SHARE_WEBHOOK_BASIC_AUTH` too if Sanity's publish webhook should reach the stack, then:

```sh
docker compose up -d --build
tailscale funnel --bg --https=8443 "$PROXY_HTTP_PORT"   # tailscale funnel --https=8443 off to close it
```

Funnel publishes a machine name, never a Tailscale Service name, so the address is `https://<machine>.<tailnet>.ts.net:8443`. Funnel serves only ports 443, 8443 and 10000 ([Tailscale's Funnel page](https://tailscale.com/kb/1223/funnel)). The command accepts another port and prints "Available on the internet", but the public relay never connects to it. Take one of the three that `tailscale serve status` does not list, and put the same port in `SHARE_URL`. Changing the serve settings needs root once they serve a directory or a socket; an operator is not enough then. The dev index sends a login link for any seeded account, administrator included, which is why the password covers everything. The one exception is `/api/sanity/webhook`, which takes the webhook's own login instead; [`studio/README.md`](studio/README.md) describes the webhook.

V1 was edited on 2026-09-23, before any deploy, to move the email address from
`member` to `account`. A database volume created before that fails Flyway's
checksum; `docker compose down -v` deletes it and the next start rebuilds it.

## Tests

Unit tests need nothing. Integration tests (`*IT`) start a real PostgreSQL
container through Testcontainers, so they need a docker socket.

```sh
sh scripts/maven.sh verify
```

The script runs [`./mvnw`](mvnw) in the pinned JDK container with the docker socket mounted. On Linux it runs as your user, so `target/` stays yours. Maven's downloads are kept in the docker volume `teaterihuskvarna-cache`, shared by every checkout on the machine. On Windows the VS Code tasks run the same container directly, since PowerShell has no `sh`.

`docker build --build-context git=.git .` runs the unit tests only. A build stage has no docker daemon,
so the integration tests run here and in CI instead. The image build needs the git directory as its own context, and fails without it; `docker compose up --build` passes it itself. In a git worktree the [`post-checkout`](.githooks/post-checkout) hook writes the two `BUILD_GIT_*` lines to `.env` that make this work, and `git worktree add` runs that hook.

### End-to-end

A Playwright suite in [`e2e/`](e2e/) drives the running site in Chromium and Firefox ([0017](docs/decisions/0017-playwright-e2e-in-docker.md)). It needs only docker.

```sh
sh e2e/run.sh                        # build, start its own stack, run every test, remove the stack
sh e2e/run.sh tests/login.spec.ts    # arguments go to `playwright test`
E2E_KEEP=1 sh e2e/run.sh             # leave the stack running, published on http://localhost:55556
```

The stack is the compose project `teaterihuskvarna-e2e-<directory>`, with its own database, and never touches the dev stack. Nothing is published on the host unless `E2E_KEEP` is set, so several checkouts can run the suite at once. The report lands in `e2e/playwright-report/`, and each failed test's trace in `e2e/test-results/`. A test marked `test.fail()` is a known bug listed in [docs/open-questions.md](docs/open-questions.md) under "Found by the e2e suite".

CI runs the suite only when started by hand: `gh workflow run e2e.yml`, or "Run workflow" on the e2e workflow in the Actions tab. The report and traces are the run's `playwright-report` artifact.

## Static analysis

NullAway checks nullability during production and test compilation. Every Java package declares `@NullMarked`, so references are non-null unless annotated `@Nullable`. Unsafe null use fails the build, and new packages must declare a default. Run `sh scripts/check-nullability.sh` to prove the compiler rejects unsafe fixtures using the actual build configuration ([0027](docs/decisions/0027-compile-time-nullability.md)).

Checkstyle, SpotBugs and PMD all fail the build ([0013](docs/decisions/0013-three-static-analysis-gates.md)).
Checkstyle is bound to `validate`, so a style violation stops the build before
anything compiles and `docker build` runs it too. SpotBugs and PMD need bytecode
and run at `verify`. The `verify` command above is the one that runs all three;
`./mvnw test` runs Checkstyle and the nullability compiler checks.

Doc comments are `///` Markdown (JEP 467). Checkstyle rejects `/** */`, but it
cannot read what is inside a `///` comment, so `@param` and `@return` are a
convention here rather than a gate. [0013](docs/decisions/0013-three-static-analysis-gates.md) has the measurement and the option that
was costed and not taken.

## How the code is arranged

The [architecture description](docs/architecture.md) maps the running services, packages and stored data, with diagrams of login, publishing, mailings and membership applications.

Every capability is a method on an application service in a domain package such
as `se.teaterihuskvarna.member`. Two adapters sit over it as peers: `web` holds
the JTE controllers, `api` holds the REST endpoints, and both call the same
service method. Anything the site can do, the API can do
([0014](docs/decisions/0014-one-service-layer-two-adapters.md)).

`AdapterRulesTest` fails the build if an adapter reaches a repository or an
entity, if the two adapters start depending on each other, or if a JTE page uses
a service method that no endpoint exposes.

## VS Code

[`.vscode/`](.vscode/) is checked in. Open the folder and VS Code offers the extensions in
[`extensions.json`](.vscode/extensions.json); none are required.

Every task in [`tasks.json`](.vscode/tasks.json) runs through docker, so nothing here needs a JDK or
Maven on the machine. `Ctrl+Shift+B` runs `maven: verify`, the command
[`AGENTS.md`](AGENTS.md) requires. The others cover `test`, `compile`, `checkstyle` alone, the e2e suite,
the docs check, the compose stack and the image build. Compiler and Checkstyle
messages land in the Problems panel.

The Java language server is the exception: it runs on the host JDK, and this
project targets Java 25. If the host JDK is a different version the editor can
offer APIs the build rejects, and `./mvnw verify` is what catches that.

To debug the running application, pick "Attach to the application" in the Run
view. It starts the dev stack with [`compose.debug.yaml`](compose.debug.yaml), which opens JDWP on
`127.0.0.1:5005`. That file is named rather than called `compose.override.yaml`
on purpose, so a plain `docker compose up` never opens a debug port.

## Documentation

[`docs/check.py`](docs/check.py) guards the quoted requirement text, the relative links between
documents, the Mermaid diagrams, every document's provenance and front matter,
the names of meeting documents, and that a requirement id followed by an issue
(`R005 #8`) names the same issue everywhere. Its docstring lists all nine
checks. CI runs it; see [.github/workflows/docs.yml](.github/workflows/docs.yml).

- Requirements are numbered `R001` upwards, in [docs/requirements.md](docs/requirements.md), which says how ids are given out.
- Meeting documents are named `YYYY-MM-DD-<slug>.md`, per [docs/meetings/naming-convention.md](docs/meetings/naming-convention.md). A question for the customer goes in the next meeting's document, which also records the answer. [docs/open-questions.md](docs/open-questions.md) holds only what cannot be asked there.
- Front matter and provenance are described in [docs/decisions/0019](docs/decisions/0019-provenance-of-documents.md).

## Where things are

| Path | What |
| --- | --- |
| [`src/main/java/se/teaterihuskvarna/`](src/main/java/se/teaterihuskvarna/) | Application code |
| [`src/main/jte/`](src/main/jte/) | Templates, compiled to Java classes at build time |
| [`src/main/resources/messages_sv.properties`](src/main/resources/messages_sv.properties) | Fixed Swedish copy ([0001](docs/decisions/0001-language-policy.md)) |
| [`src/main/resources/db/migration/`](src/main/resources/db/migration/) | Flyway migrations ([0010](docs/decisions/0010-flyway-for-migrations.md)) |
| [`checkstyle.xml`](checkstyle.xml), [`suppressions.xml`](suppressions.xml) | Style ruleset and its exemptions ([0013](docs/decisions/0013-three-static-analysis-gates.md)) |
| [`spotbugs-exclude.xml`](spotbugs-exclude.xml) | SpotBugs exclusions, each with its reasoning beside it |
| [`src/test/java/se/teaterihuskvarna/architecture/`](src/test/java/se/teaterihuskvarna/architecture/) | The adapter rules ([0014](docs/decisions/0014-one-service-layer-two-adapters.md)) |
| [`.vscode/`](.vscode/) | Tasks, launch configurations and extension suggestions |
| [`compose.yaml`](compose.yaml) | The production stack ([0008](docs/decisions/0008-everything-in-containers.md)) |
| [`compose.dev.yaml`](compose.dev.yaml) | Local development on top of it, loaded through `COMPOSE_FILE` |
| [`compose.debug.yaml`](compose.debug.yaml) | JDWP on loopback, loaded only when named |
| [`docs/decisions/`](docs/decisions/) | Why the technical choices are what they are |
| [`docs/requirements.md`](docs/requirements.md) | What the system has to do, by requirement id |
| [`docs/meetings/`](docs/meetings/) | One document per meeting, with its questions and answers |
| [`docs/onboarding.md`](docs/onboarding.md) | How the team works, its meetings and the Kanban board, for someone who has never used one |
| [`docs/runbook.md`](docs/runbook.md) | How to back up the database, check that a backup restores and restore after data loss ([0007](docs/decisions/0007-postgres-in-a-container.md)) |
| [`scripts/backup.sh`](scripts/backup.sh), [`scripts/restore-check.sh`](scripts/restore-check.sh) | Dump the database and prove the dump restores |
| [`e2e/`](e2e/) | The Playwright suite, its compose file and [`run.sh`](e2e/run.sh) ([0017](docs/decisions/0017-playwright-e2e-in-docker.md)) |
