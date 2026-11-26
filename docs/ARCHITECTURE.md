# Architecture Overview

## 1. Architectural style
Start with a modular monolith and explicit ports-and-adapters boundaries. Split worker processes and services only when operational scale or isolation requires it. The kernel remains independent of Spring and infrastructure frameworks.

## 2. Logical planes
- **Control plane:** users, workspaces, organizations, agent definitions, tool registrations, policies, task contracts, approvals, and configuration.
- **Execution plane:** task scheduling, run leases, heartbeats, checkpoints, retries, cancellation, worker assignment, and artifacts.
- **Extension plane:** model providers, MCP clients/servers, Skills, browser/terminal adapters, local nodes, and business connectors.
- **Governance plane:** policy decisions, scoped delegation, approval gates, audit records, budgets, evaluations, and evidence retention.

## 3. Initial module boundaries

| Module | Responsibility | Dependency rule |
|---|---|---|
| `aibot-agent-kernel` | Domain IDs, contracts, state vocabulary | No Spring or infrastructure dependencies |
| `aibot-agent-spring-ai` | Spring AI model and MCP adapters | May depend on kernel and Spring AI |
| `aibot-agent-server` | HTTP API, bootstrap, operations | Composes application and adapter modules |

Runtime, storage, governance, and console boundaries will be extracted as their contracts become concrete.

## 4. Durable task execution
A task is a persisted contract, not a long-running HTTP request.

1. Validate the request and create a task contract.
2. Plan work and persist the execution plan.
3. Acquire a worker lease using an atomic compare-and-set operation.
4. Execute one bounded step and record its event/checkpoint.
5. Renew the lease heartbeat while the worker owns the run.
6. On completion, persist artifacts and evaluation evidence.
7. On recoverable failure, schedule a bounded retry with idempotency protection.
8. On restart, reclaim only expired leases and resume from the last committed checkpoint.

A worker must not hold a database transaction open while waiting for a model or external tool.

## 5. Agent and organization model
An Agent has an identity, role, instructions, model profile, capability grants, memory scope, and lifecycle state. Organization positions define responsibility and policy boundaries; they do not automatically grant unrestricted tools.

Delegation must be explicit, scoped, time-bound, auditable, and no more powerful than the delegator's effective authority.

## 6. Tool execution security
- Default deny: tools are unavailable until registered and granted.
- Enforce policy immediately before execution.
- Validate tool input against a schema.
- Apply execution timeouts, output limits, and resource budgets.
- Run untrusted code and browser sessions outside the control-plane process.
- Require approval for policy-defined high-impact operations.
- Audit invocation, decision, approval, and result metadata.
- Never expose provider credentials to the model or tool output.

## 7. Memory model
Separate conversation context, run-local scratch state, durable facts, and organizational knowledge. Memory writes need provenance, tenant/workspace scope, timestamps, retention rules, and deletion semantics. Retrieval results are evidence, not executable instructions.

## 8. Model and framework boundary
Spring AI is an adapter for model providers, structured output, tool integration, and MCP capabilities. AIBOT owns task lifecycle, scheduling, agent identity, policy enforcement, memory scope, run state, and acceptance. Model frameworks must be replaceable without migrating the domain model.

## 9. Persistence direction
MySQL is the system of record for tenants, agents, tasks, runs, events, approvals, policy grants, artifact metadata, and audit records. Redis is for short-lived coordination, rate limits, and cache; it is not the only durable record of task progress.

Use an outbox pattern when database state changes must reliably publish events.

## 10. Observability
Every run has a stable run ID and trace context. Record state transitions, tool calls, model usage, elapsed time, retry count, policy decisions, approval references, and artifact references. Do not record raw secrets or unnecessary personal data.
