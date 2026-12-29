# CLAUDE.md

Permanent development and Git workflow instructions for this repository.

- **Project:** PayEngine
- **Type:** Distributed Payment Processing System

## Git workflow

### Tracking and commits

- Track all project source code, configuration, tests, documentation and
  infrastructure files in Git.
- Commit every meaningful implementation change and push it to GitHub
  immediately after validation.
- Never accumulate multiple unrelated features into one commit.
- Break large features into small, logical, independently understandable commits.
- Do not create artificial commits or backdate commits.

### Commit messages

Follow Conventional Commits:

| Type        | Use for                    |
| ----------- | -------------------------- |
| `feat:`     | New functionality          |
| `fix:`      | Bug fixes                  |
| `refactor:` | Code improvements          |
| `test:`     | Unit and integration tests |
| `docs:`     | Documentation              |
| `chore:`    | Project configuration      |
| `ci:`       | CI/CD changes              |
| `perf:`     | Performance improvements   |

### Before every commit

1. Review `git status` and `git diff`.
2. Run relevant builds and tests.
3. Check for sensitive information.
4. Stage only intended files.
5. Commit with a descriptive message.
6. Push to the configured GitHub remote.
7. Verify the push succeeded.

### Never commit

- Passwords or API keys
- `.env` files containing secrets
- Private credentials
- `node_modules`
- Maven `target` directories
- Generated build artifacts
- IDE-specific personal settings
- Operating system files
- Database volumes and runtime logs

Maintain a comprehensive `.gitignore` and `.env.example`.

### History and branches

Never force push, rewrite commit history, or delete existing branches without
explicit approval.

### Failed pushes

If a push fails, report the error and preserve all work locally. Never claim a
successful push without verification.

## Documentation

Update `README.md` and technical documentation whenever relevant functionality
changes.

## Task completion report

After each completed task, report:

- Files created or modified
- Features implemented
- Tests executed and results
- Git commit hash
- Commit message
- GitHub push status
