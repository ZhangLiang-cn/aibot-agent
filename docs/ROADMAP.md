# Product Roadmap

Roadmap items are targets, not claims of completion. Each release needs code, tests, security review, documentation, and acceptance evidence.

| Version | Focus | Acceptance outcome |
|---|---|---|
| V0.1 | Engineering foundation | Reproducible Maven build, CI, domain kernel, API health, local infrastructure |
| V0.2 | Agent and model basics | Agent registry, model profiles, streaming chat, provider switching |
| V0.3 | Tool runtime | Tool registry, MCP client, Skills manifest, schema validation, permission checks |
| V0.4 | Durable task engine | Task contract, state machine, worker lease, heartbeat, checkpoint, retry, resume |
| V0.5 | Multi-agent orchestration | Planner, delegation, role-based team assembly, run-level evaluation |
| V0.6 | Memory and knowledge | Session memory, event-backed durable memory, retrieval, provenance and retention |
| V0.7 | Computer-use nodes | Browser, terminal, filesystem and desktop nodes with sandboxing and approvals |
| V0.8 | Extension ecosystem | Signed extension packages, compatibility metadata, install/update/rollback |
| V0.9 | Enterprise governance | Tenant isolation, organization graph, policy engine, approvals, audit and budgets |
| V1.0 | Production release | Upgrade/backup/restore, deployment guides, security review, full acceptance suite |

## Release gates
- Unit and integration tests pass.
- Database migrations are tested from an empty database and from the previous release.
- Authorization and tenant-isolation tests pass.
- Retry and restart-recovery tests pass for durable workflows.
- Dependency and container image scans are reviewed.
- Operator documentation and rollback instructions are updated.
- No secrets are present in the repository or build artifacts.
