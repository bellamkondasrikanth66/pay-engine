# ADR 035: Optional observability

- **Status:** Accepted
- **Date:** 2026-12-31

## Context

Seven services, Kafka and background workers can only be understood with metrics, traces and logs from all of them. The
application has to run on a computer with 8 GB of memory, next to other programs. A monitoring system that is always
on, or that a payment depends on, would do more harm than good.

## Decision

**The services offer measurements. Nobody has to collect them.**

| Signal  | How it leaves a service                                                      | If the collector is missing        |
| ------- | ---------------------------------------------------------------------------- | ---------------------------------- |
| Metrics | Prometheus reads `/actuator/prometheus`                                      | Nobody asks, nothing happens       |
| Traces  | Sent to Tempo with OTLP by a background thread with a bounded queue          | New spans are dropped              |
| Logs    | JSON files with a limited size, which Grafana Alloy reads and sends to Loki  | The oldest files are deleted       |

- **Traces and log files are off by default.** The Spring profile `observability` switches them on. Metrics are always
  counted, because that costs almost nothing.
- **The monitoring containers are a Compose project of their own,** in `infrastructure/observability`. Starting,
  stopping or deleting them never touches PostgreSQL, Kafka or Redis. The profile `monitoring` starts Prometheus,
  Alertmanager and Grafana. The profile `full` adds Tempo, Loki and Alloy.
- **One shared library,** `libs/observability`, contains what all services must do in the same way: which measurements
  exist, the buckets of durations, what is masked, and how a trace continues after an event.
- **Values from the database are sampled in the background** every 15 seconds. Reading the metrics never causes a
  query, however often that happens. If a value is not known, it is missing and not zero.
- **Successes are counted after the commit.** A rolled back transaction counts nothing.

## Alternatives considered

### The OpenTelemetry Java agent

It instruments everything without any code, and adds memory and start-up time to each of seven processes. Spring Boot
already measures HTTP, the connection pool and the JVM, so most of it would be measured twice.

### Sending all signals with OTLP through a collector

One more process that always has to run, and the metrics would have to be pushed. Prometheus can read them directly,
and then a service that does not answer is a signal as well.

### Elasticsearch for the logs

It needs more memory than all services together. Loki only indexes a few labels and searches the rest.

## Consequences

- Counters start at zero when a service restarts, and a process that stops between a commit and its measurement counts
  too little. They describe how the system behaves. Only the ledger says what has happened to money.
- A new measurement needs a decision about its labels. Kafka's own measurements are refused unless they are listed in
  `MeterRules`.
