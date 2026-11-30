# Setup Guide

## Prerequisites

- JDK 21
- No separate Gradle install needed — this project has a real, committed Gradle wrapper
  (`gradlew.bat` / `gradlew`, pinned to Gradle 8.14.3) that downloads the right Gradle
  automatically on first use.
- MongoDB, reachable (local install, Docker, or Atlas)
- Redis and Kafka — optional (see `docs/redis-caching.md` / `docs/kafka-events.md`); skip both
  for a minimal local setup
- Docker + Docker Compose — optional, only needed for the containerized stack (`docs/deployment.md`)

## Environment variables

Copy `.env.example` to `.env` and fill in real values:

```powershell
copy .env.example .env
```

At minimum, set `JWT_SECRET` to a real random value (`openssl rand -base64 48`, or any 32+ byte
random string) — the app refuses to boot with the default placeholder outside development (see
`docs/security.md` §1). Everything else has a workable local-dev default.

Load the `.env` file into your shell before running Gradle commands. PowerShell:

```powershell
Get-Content .env | Where-Object { $_ -notmatch '^\s*#' -and $_ -match '=' } | ForEach-Object {
    $name, $value = $_.Split('=', 2)
    [System.Environment]::SetEnvironmentVariable($name, $value)
}
```

(Or use a `.env` loader of your choice — `direnv`, an IDE run-configuration env-file option, etc.)

## Running MongoDB

Simplest local option, Docker:

```powershell
docker run -d --name parcelpulse-mongo -p 27017:27017 mongo:7
```

Or point `MONGO_CONNECTION_STRING` at an Atlas cluster. With nothing set, the app falls back to
`mongodb://localhost:27017` / database `parcelpulse` (see `application.conf`).

## Running Redis and Kafka (optional)

Leave `REDIS_ENABLED=false` / `KAFKA_ENABLED=false` (the defaults) to skip both entirely — every
feature except caching/rate-limiting/event-driven notifications still works. To run them: either
use `docker-compose.yml` (`docker compose up mongo redis kafka` — brings up just the three
infra services, not the `api` service, which you can instead run directly from Gradle for faster
local iteration), or install/run them yourself and point `REDIS_URL`/`KAFKA_BOOTSTRAP_SERVERS` at
them.

## Running the app

```powershell
.\gradlew.bat run
```

The app starts on `PORT` (default 8080). `run` rebuilds and restarts on each invocation; there
is no hot-reload configured in this project.

## Verifying it's up

```powershell
curl http://localhost:8080/health/live
curl http://localhost:8080/health/ready
```

`/health/ready` returns 503 until MongoDB is reachable.

## What "actually run this" looks like, start to finish

```powershell
copy .env.example .env
# edit .env: set JWT_SECRET
docker run -d --name parcelpulse-mongo -p 27017:27017 mongo:7
# load .env into your shell (see above)
.\gradlew.bat build
.\gradlew.bat test
.\gradlew.bat run
curl http://localhost:8080/health/ready
```

None of the above has been executed in the sandbox that produced this project (see
`docs/testing.md`) — this is the sequence to run it for real and get the first actual signal on
whether it compiles and passes its tests.
