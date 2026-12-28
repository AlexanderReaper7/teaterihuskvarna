# Two stages, per docs/decisions/0008-everything-in-containers.md: a layered
# build with a pinned JRE base, not spring-boot:build-image, so that Dependabot
# can see the runtime in a FROM line.
#
# The build stage is a plain JDK plus the checked-in wrapper rather than a maven
# image, so the Maven version is the one in .mvn/wrapper/maven-wrapper.properties
# and never waits for Docker Hub to publish it. On 2026-09-22 Docker Hub's maven
# image was a release candidate behind Apache:
# docs/decisions/0011-maven-and-the-build-in-a-container.md.

# The JDK with git. scripts/maven.sh builds this stage alone and runs Maven in
# it. The git plugin runs git itself, so that untracked files count as
# uncommitted changes (see the plugin's comment in pom.xml) and so that a git
# worktree records its own commit rather than the main checkout's.
FROM eclipse-temurin:25.0.5.1_2-jdk-alpine AS jdk
RUN apk add --no-cache git

# The repository's git directory, supplied as a named build context:
# `--build-context git=.git`, or additional_contexts in compose.yaml. In a git
# worktree .git is a file pointing outside the checkout, so the directory has
# to come from a second context. This empty stage is the fallback when none is
# given: the git plugin then finds no repository and the build fails, instead
# of COPY --from pulling an image named git from Docker Hub.
FROM scratch AS git

# Sanity's visual-editing script, which connects a preview page to the Studio's
# Presentation tool: docs/decisions/0021-content-from-sanity.md. It is React
# and needs a bundler, so it is built here from visual-editing/ rather than
# kept in the repository, and Dependabot raises its versions in
# visual-editing/package.json like any other.
FROM node:26.15.1-alpine AS visual-editing
WORKDIR /visual-editing
COPY visual-editing/package.json visual-editing/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY visual-editing/ ./
RUN npm run build

FROM jdk AS build
WORKDIR /build

# The wrapper's Maven download gets its own layer. It is not safe to share: two
# builds installing it into one directory at once delete each other's files.
COPY .mvn/ .mvn/
COPY mvnw ./
RUN ./mvnw -B -v

# The whole worktree, and not only what the build reads. The git
# plugin records whether the worktree differed from the commit, and a tracked
# file left out of the copy would count as deleted, so every image would claim
# uncommitted changes. .dockerignore therefore lists only paths git ignores.
# The cost is that editing any file, docs included, reruns the build below. The
# build stage is discarded, so none of this reaches the runtime image.
COPY . .
# Into the static files the jar serves. .gitignore lists these paths, so the git
# plugin does not count them as uncommitted changes.
COPY --from=visual-editing /visual-editing/dist/visual-editing.js /visual-editing/dist/visual-editing.licenses.txt src/main/resources/static/js/
COPY --from=visual-editing /visual-editing/dist/visual-editing.css src/main/resources/static/css/
# BUILD_GIT_WORKTREE is the worktree's name under .git/worktrees, empty in the
# main checkout; the post-checkout hook writes it to .env. The git plugin
# resolves a worktree to the main checkout and runs git there, so GIT_DIR and
# GIT_WORK_TREE, set on the build below, choose the worktree instead.
ARG BUILD_GIT_WORKTREE=
COPY --from=git . /git
RUN ln -s /git .git
# Unit tests run here. Integration tests (*IT) need a docker daemon this stage
# does not have, so failsafe stays out of the image build. Maven's repository is
# a BuildKit cache mount shared by every image build on the machine, so neither
# a source edit nor a pom.xml change downloads what an earlier build already
# has. Maven 4 locks it per artifact, so parallel builds can share it. The
# cache is in no layer.
RUN --mount=type=cache,id=teaterihuskvarna-m2,target=/root/.m2/repository \
    GIT_DIR="/git${BUILD_GIT_WORKTREE:+/worktrees/$BUILD_GIT_WORKTREE}" GIT_WORK_TREE=/build \
    ./mvnw -B -ntp -Dmaven.gitcommitid.nativegit=true package

FROM eclipse-temurin:25.0.5.1_2-jre-alpine AS runtime
WORKDIR /app

# Alpine's security fixes, which reach its repository days or weeks before
# Temurin rebuilds the base image. Without this the image scan in
# .github/workflows/image-scan.yml fails on fixes nobody here can pick up by
# raising the FROM tag. The cost is that two builds of one commit can differ
# in their Alpine packages.
RUN apk upgrade --no-cache

RUN addgroup -S app && adduser -S -G app app
USER app

COPY --from=build /build/target/*.jar /app/application.jar

EXPOSE 8080
# Java takes at most a quarter of the machine's memory for its heap unless told
# otherwise: 256 MB on a host with 1 GB, where 2 of 10 downloads of a 10 MB
# document at once failed for want of memory on 2026-12-26. Half leaves the rest
# to PostgreSQL, Traefik and Java's own memory outside the heap.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=50", "-jar", "/app/application.jar"]
