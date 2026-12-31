# ADR 020: Integration test isolation

- **Status:** Accepted
- **Date:** 2026-12-30

## Context

The integration tests start their own PostgreSQL and Kafka containers. But a service has default
addresses on `localhost`, where the development database and broker run. A test that started an
instance without naming its broker used the default, and its events reached the
[development data](019-verified-test-artifacts.md).

A first correction set an unusable broker address in the Maven build. It did not help a test that was
started in an IDE. There, variables from `.env` can also be present, and an environment variable
takes precedence over the configuration files.

## Decision

The library [`libs/test-isolation`](../../libs/test-isolation) is on the test classpath of
every module. It works in every application that a test starts, also in a second or restarted one,
because Spring Boot loads it itself.

- **Inherited environment variables are ignored.** Nothing from a shell, an IDE or `.env` reaches the
  application.
- **Every default address on this computer is replaced** by a host name that can never exist. The
  library finds the defaults in the configuration files itself, so a new setting is covered too.
- **What a test names itself wins:** container connections, properties and arguments.
- **A local address without a variable is refused,** because it could not be replaced.
- **A test makes sure** that every module uses the library.

## Alternatives considered

### Settings in the Maven build

They were in use and are now removed. An IDE does not read them.

### A base class for all integration tests

It would work as long as everyone uses it. The defect was in a test that started an instance by
itself.

### Removing the defaults from the services

The services would be safe, but local development would need every variable to be set.

### A separate Docker network or different ports

Testcontainers already uses random ports. The problem was the defaults, not a collision.

## Consequences

**Benefits**

- Tests behave the same in Maven, in an IDE and with a loaded `.env`.
- A forgotten setting is an error that names the problem, not a silent write to other data.

**Costs**

- Every module depends on the library for its tests, so Maven commands for one service need `-am`.
- A test cannot be configured through environment variables, except for Testcontainers itself.
- Only Spring Boot applications are covered. Code that connects by itself has to be careful by itself.
