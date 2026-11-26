# ADR-0002: Durable Agent Execution Model

- Status: Accepted as the target execution contract.
- Date: 2026-11-26

## Context
Agent tasks can outlive an HTTP request, model call, process, or machine. An in-memory loop cannot provide reliable pause, recovery, audit, or multi-worker execution.

## Decision
Represent user work as a persisted Task and one or more Execution Runs. Every state transition is validated and appended to an event history. Workers acquire a time-limited lease, heartbeat while active, and persist checkpoints after bounded steps.

Initial lifecycle vocabulary:
`DRAFT → PENDING → READY → RUNNING → SUCCEEDED`

Additional states include `WAITING_APPROVAL`, `FAILED`, and `CANCELLED`. The application layer defines the legal transition matrix and concurrency rules.

## Required invariants
1. A run has at most one valid lease owner at a time.
2. A stale worker cannot commit after losing its lease.
3. Every externally visible side effect has an idempotency strategy.
4. Model and tool calls occur outside long-running database transactions.
5. Retry count, backoff, timeout, and terminal failure are explicit.
6. A checkpoint is committed before the worker reports a step complete.
7. Approval-required actions cannot be bypassed by a retry or a different Agent.

## Consequences
The task engine is implemented before autonomous multi-agent loops. Redis may accelerate lease coordination, but MySQL remains the durable source of truth.
