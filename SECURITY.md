# Security Policy

AIBOT Agent can execute tools and interact with external systems. Treat security reports as sensitive.

## Reporting a vulnerability
For this private repository, use GitHub private vulnerability reporting when enabled or contact the repository owner through a private channel. Do not publish exploit details in a public issue.

Include the affected version or commit, impact and prerequisites, minimal reproduction steps, and logs or proof of concept with secrets and personal data removed.

## Security design expectations
- Default-deny tool permissions.
- Isolate untrusted execution from the control plane.
- Require approval for configured high-impact actions.
- Store credentials outside source control and encrypt persisted secrets.
- Audit tool invocations, permission decisions, approvals, and results.
- Apply network, filesystem, CPU, memory, and time limits to execution sandboxes.
