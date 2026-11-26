# ADR-0001: Java and Spring Platform Baseline

- Status: Accepted for V0.x; review at each major release.
- Date: 2026-11-26

## Context
AIBOT Agent needs a mature backend ecosystem, strong concurrency and type safety, maintainable enterprise integration, and a replaceable AI-provider boundary. The earlier Laravel prototype established useful domain concepts but is not the implementation baseline for this new project.

## Decision
- Java 25 LTS as the language/runtime baseline.
- Spring Boot 4.2.0 as the application framework.
- Spring AI 2.1.0 as the AI integration abstraction.
- Maven as the build and dependency-management system.
- MySQL 8.4 as the durable system of record.
- Redis 7.x for cache and short-lived coordination.
- Vue 3 + TypeScript for the future web console.
- Docker Compose for local infrastructure.

## Compatibility evidence checked on 2026-11-26
- Spring Boot 4.2.0 release: https://github.com/spring-projects/spring-boot/releases/tag/v4.2.0
- Spring AI 2.1.0 release: https://github.com/spring-projects/spring-ai/releases/tag/v2.1.0
- Spring AI 2.1.0 parent build targets Spring Boot 4.2.0.
- Spring AI starter coordinates are verified in the upstream Spring AI repository.

## Consequences
- Use the Spring AI BOM to align model and MCP adapter dependencies.
- Keep domain and application contracts independent of Spring AI.
- Do not upgrade Spring Boot and Spring AI independently without checking their compatibility.
- Keep the first deployment as a modular monolith; use a separate worker process when isolation or throughput justifies it.
- Re-evaluate Java and framework support before each stable release.
