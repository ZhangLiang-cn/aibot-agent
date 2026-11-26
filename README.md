# AIBOT Agent

A self-hostable Java Agent runtime and orchestration platform for personal and enterprise work. AIBOT Agent moves beyond chat: users define agents, grant scoped capabilities, delegate durable tasks, coordinate specialist agents, and inspect verifiable execution results.

> Status: foundation phase. Roadmap items are targets, not claims of completion.

## Product principles
- **Runtime first:** build a reliable execution kernel before expanding UI or marketplace.
- **Durable by design:** tasks, events, approvals, checkpoints, and artifacts are persisted.
- **Least privilege:** agents receive explicit, scoped capabilities; high-impact actions are policy-gated.
- **Provider neutral:** model providers and Agent frameworks are adapters, not the core domain.
- **Observable:** runs expose traceable events, state transitions, usage, and evidence.
- **Self-hostable:** no proprietary hosted control plane is required.

## Technology baseline

| Area | Baseline |
|---|---|
| Language | Java 25 LTS |
| Backend | Spring Boot 4.2.0 |
| AI integration | Spring AI 2.1.0 |
| Build | Maven |
| Database | MySQL 8.4 |
| Cache / coordination | Redis 7.x |
| Web console | Vue 3 + TypeScript (planned) |
| Local deployment | Docker Compose |

See [ADR-0001](docs/decisions/ADR-0001-platform-stack.md) for version evidence and upgrade rules.

## Initial modules
- `aibot-agent-kernel`: framework-independent domain identifiers, contracts, and state definitions.
- `aibot-agent-spring-ai`: Spring AI model and MCP integration boundary.
- `aibot-agent-server`: Spring Boot HTTP application and operational endpoints.

See [architecture](docs/ARCHITECTURE.md), [project charter](docs/PROJECT_CHARTER.md), and [roadmap](docs/ROADMAP.md).

## Quick start

Prerequisites: JDK 25, Maven 3.9+, Docker Engine and Docker Compose v2.

```bash
cp .env.example .env
docker compose up -d
mvn -B clean verify
mvn -B -pl aibot-agent-server -am package
java -jar aibot-agent-server/target/aibot-agent-server-0.1.0-SNAPSHOT.jar
```

Verify:
- `GET http://localhost:8080/api/v1/system/status`
- `GET http://localhost:8080/actuator/health`

Sample credentials are for local development only. Change them before using any shared environment.

## Branch workflow
- `main`: release-ready line.
- `develop`: integration branch.
- `feature/<name>`: new capabilities.
- `fix/<name>`: defects and regressions.
- Changes enter `develop` through pull requests with passing CI.

See [CONTRIBUTING.md](CONTRIBUTING.md) and [SECURITY.md](SECURITY.md).

## License
The repository is private during the foundation phase. A distribution license will be selected before any public release.
