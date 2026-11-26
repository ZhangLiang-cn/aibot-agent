# Contributing to AIBOT Agent

## Branch model
- `main`: release-ready code only.
- `develop`: integration branch.
- `feature/<name>`: new capabilities.
- `fix/<name>`: defects and regressions.
- `release/<version>`: release stabilization.

Do not commit directly to `main`. Open pull requests into `develop`; release pull requests target `main`.

## Commit messages
Use concise Conventional Commit-style messages, for example:
- `feat(runtime): add durable task lease`
- `fix(policy): reject expired delegation grant`
- `test(kernel): cover task contract validation`
- `docs(architecture): record execution boundaries`

## Engineering rules
1. Keep the kernel free of Spring, persistence, transport, and provider dependencies.
2. Express external systems through ports and adapters.
3. Persist state transitions and execution evidence; do not rely on in-memory state for durable tasks.
4. Every retryable operation must define idempotency behavior.
5. Check authorization immediately before tool execution, not only when a task is created.
6. Test normal paths, invalid input, concurrency, retries, and permission boundaries.
7. Never log secrets, raw credentials, or unnecessary personal data.
8. Document schema changes and provide a rollback strategy.

## Local verification
```bash
mvn -B clean verify
```

For infrastructure-backed tests:
```bash
cp .env.example .env
docker compose up -d
```

Do not use sample credentials outside local development.
