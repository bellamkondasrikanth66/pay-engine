# ADR 041: Automatic tests that trust nobody

- **Status:** Accepted
- **Date:** 2027-01-01

## Context

Until now, all tests ran on one laptop, by hand. The repository is public, so a stranger can send a pull request whose
code then runs in every workflow. Later, a workflow shall publish images and deploy them.

## Decision

- **GitHub's own computers, and none of ours.** They are free for a public repository and disappear after each job. Our own
  one would execute the code of strangers.
- **Testing and publishing are separate.** What runs for a pull request has no secret and may only read. Exactly one job may
  write to the registry. It runs for a tag only, never for a pull request, and is switched off.
- **Switched off twice.** A variable of the repository has to be set, and an environment asks a person. Without the
  variable, the environment alone would not protect: GitHub creates a missing one without any rule.
- **The workflows only call scripts.** The logic is in the repository, can be tried here, and would also run elsewhere.
- **A release asks for the results of its exact commit** instead of repeating all tests. A run of a pull request does not
  count, because its code could differ.
- **Actions of others by commit, tools by checksum.**
- **Failures explain themselves** on the page of the run.

## Alternatives considered

- **Jenkins or a runner of our own:** another server with rights, which needs updates and protection.
- **One workflow for everything:** simple, but a change of the documentation would build 16 images, and the rights of the
  strongest job would be near everything else.
- **Deploying every change of `main`:** sensible with a second server to test on, and much too early here.

## Consequences

- A complete run takes about 20 minutes, because the jobs run side by side.
- The workflows do not protect `main` by themselves. That is a setting of the repository, which is not switched on.
- *Deploy* and the publishing job were examined, but **never executed**. They will have to prove themselves when they are
  switched on.

**Update, January 2, 2027:** the publishing job was switched on and has published `1.0.0-rc.1`. *Deploy* has still never run.
