# Performance tests

Load tests with [k6](https://k6.io) against a second, isolated PayEngine on this computer.

```bash
./mvnw clean package -DskipTests
./performance/environment.sh up
./performance/run.sh smoke
./performance/environment.sh down
```

Requirements: everything that [PayEngine needs](../docs/development.md#prerequisites), k6 2 and Python 3.7 or later. Stop the
development services first if the computer has only 8 GB of memory.

| File             | Purpose                                                                          |
| ---------------- | -------------------------------------------------------------------------------- |
| `environment.sh` | Starts, changes and removes the isolated environment                             |
| `run.sh`         | Runs one test, measures the services and checks the ledger                       |
| `failures.sh`    | Stops parts of the environment and waits for the alerts                          |
| `k6/`            | The tests. Their settings are in the [documentation](../docs/performance/methodology.md) |
| `measure.py`     | Measures processes, containers and the services' own metrics                     |
| `finances.py`    | Proves from the databases that all money is right                                |
| `targets.yml`    | The addresses for Prometheus                                                     |

Results are written to `reports/raw`, which Git ignores. The measured values are in the
[benchmark results](../docs/performance/benchmark-results.md).
