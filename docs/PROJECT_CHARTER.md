# AIBOT Agent — Project Charter

## Mission
Build a self-hostable Agent operating platform that turns user intent into controlled, durable, verifiable work performed by one or more AI agents and approved tools.

## Product definition
AIBOT Agent is not a chat UI wrapped around a model API. It is a runtime and control plane for agents, tools, memory, tasks, permissions, and execution evidence.

## Target operating modes
- **Personal:** one owner configures models, agents, skills, tools, memory, and local computer access.
- **Team:** multiple users collaborate through shared workspaces, delegated tasks, approvals, and auditable runs.
- **Enterprise:** organizations manage departments, positions, agents, policy boundaries, tenant isolation, compliance evidence, and centrally governed integrations.

## Core capabilities
1. Agent identity, role, instructions, capabilities, model profile, and lifecycle.
2. Model-provider abstraction and per-agent model configuration.
3. Tool registry, MCP connections, Skills, and extension lifecycle.
4. Durable task contracts, planning, execution, checkpoints, and retries.
5. Multi-agent delegation and team orchestration.
6. Session context and event-backed long-term memory.
7. Policy evaluation, scoped delegation, approvals, and audit trails.
8. Observability for runs, events, latency, token usage, cost, and outcomes.
9. Local execution nodes for browser, terminal, files, and desktop automation.
10. Install, upgrade, backup, restore, and multi-platform deployment.

## Non-goals for the first release
- Replacing Windows, macOS, or Linux as a host operating system.
- Allowing unrestricted shell or browser access by default.
- Building a public skill marketplace before package signing and permission review exist.
- Claiming autonomous self-improvement without evaluation, rollback, and human governance.
- Coupling the domain model to one model provider or one Agent framework.

## Acceptance principle
A capability is complete only when implementation, automated tests, security behavior, operator documentation, and observable acceptance evidence are present. A mock screen or architecture document alone is not an implementation.
