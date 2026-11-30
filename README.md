# Gas City Spring Boot Autonomous Delivery Factory

## 1. Requirement
Build an end-to-end, multi-agent software engineering workflow using **Gas City** (`gc`) that takes a plain-text Spring Boot user story and autonomously drives it through architecture design, parallel feature implementation and test authoring, automated Gradle build/test self-healing, OWASP security & code quality review, a human-in-the-loop approval gate in the Gas City UI, and automated GitHub Pull Request creation—with clean separation between the orchestrator workspace (`spring-factory`) and the target application repository (`gascity-orchestrator-demo`).

---

## 2. The 6 Core Primitives of Gas City (How We Built It Step by Step)

Gas City organizes multi-agent software engineering around **six core primitives**: **Rig (Where)**, **Pack (Configures)**, **Agent (Who)**, **Formula (How)**, **Bead (What)**, and **Event (Observe)**. Below is the sequential setup and exact working commands used to configure each primitive.

### Primitive 1: Rig (*Where* the Code Lives)
A **Rig** binds an external target repository to the Gas City control plane so agents operate on a real codebase with isolated worktrees and bead tracking.

1. **Initialize the target Spring Boot repository (`gascity-orchestrator-demo`)** with repository guardrails (`AGENTS.md`) and a local Beads store:
   ```bash
   cd /Users/srijarkoroy/Documents/github/gascity-orchestrator-demo
   bd init
   ```
2. **Register the target repository as a Rig** inside `spring-factory/city.toml`:
   ```toml
   [[rigs]]
   name = "gascity-orchestrator-demo"
   default_branch = "main"
   ```

---

### Primitive 2: Pack (*Configures* the City & Providers)
A **Pack** (`city.toml` and `pack.toml`) defines the workspace runtime, LLM CLI providers, persistent system sessions, and reusable conventions across the city.

1. **Configure the city workspace, headless provider (`builtin:copilot`), rig binding, and always-on dispatcher** in `spring-factory/city.toml`:
   ```bash
   cd /Users/srijarkoroy/Documents/github/spring-factory
   cat << 'EOF' > city.toml
   [workspace]
   provider = "codex"

   [providers]
   [providers.codex]
   base = "builtin:codex"
   ready_delay_ms = 0
   [providers.copilot]
   base = "builtin:copilot"
   ready_delay_ms = 0

   [[rigs]]
   name = "gascity-orchestrator-demo"
   default_branch = "main"

   [[named_session]]
   template = "core.control-dispatcher"
   mode = "always"
   EOF
   ```
2. **Start the Gas City daemon and verify registration**:
   ```bash
   gc start
   gc status
   ```

---

### Primitive 3: Agent (*Who* Does the Work)
An **Agent** is a specialized worker role (`agents/<role>/agent.toml` + `prompt.template.md`) with a dedicated model provider, directory ownership rules, and completion protocol.

1. **Create five specialized convention agents** (`architect`, `implementer`, `tester`, `fixer`, `reviewer`) bound to the headless `copilot` provider:
   ```bash
   for role in architect implementer tester fixer reviewer; do
     mkdir -p "agents/$role"
     printf 'provider = "copilot"
   ```
   ```
   > "agents/$role/agent.toml"
   done
   ```
   
2. **Define each agent's persona, scope boundaries, and mandatory bead-closing rule** in `agents/<role>/prompt.template.md`:
   * **`architect`**: Reads `AGENTS.md` and writes `.gc-artifacts/DESIGN.md`; routes the human approval step to `human`.
   * **`implementer`**: Implements production Java classes under `src/main/java/com/example/` (never touches `src/test/`) and creates the feature branch & GitHub PR.
   * **`tester`**: Simultaneously writes JUnit 5 + Mockito unit tests and MockMvc integration tests under `src/test/java/com/example/` (never touches `src/main/`).
   * **`fixer`**: Runs `./gradlew test` and `./gradlew clean build`, diagnoses failures against `DESIGN.md`, and repairs code/tests without weakening assertions.
   * **`reviewer`**: Audits code quality and OWASP Top 10 compliance and writes `.gc-artifacts/REVIEW-AND-SECURITY.md`.
   * Every `prompt.template.md` enforces step completion before exit:
     ```bash
     gc bd close <step-bead-id>
     ```
3. **Verify all agents are active in the city**:
   ```bash
   gc agent list
   ```

---

### Primitive 4: Formula (*How* Work Flows)
A **Formula** (`formulas/story-to-pr.formula.toml`) is a declarative `graph.v2` workflow DAG specifying step order, parallel fan-out, fan-in dependencies, human approval gates, and target agents.

1. **Author the 9-step `story-to-pr` DAG** in `formulas/story-to-pr.formula.toml`:
   * `analyse-design` (`architect`)
   * `implement` (`implementer`) **||** `write-tests` (`tester`) — parallel fan-out (`needs = ["analyse-design"]`)
   * `gradle-test-and-fix` (`fixer`) — fan-in (`needs = ["implement", "write-tests"]`)
   * `review-and-security` (`reviewer`)
   * `final-validation` (`fixer`)
   * `human-approval` (`architect` -> reassigns to `human` for UI sign-off)
   * `open-pr` (`implementer`)
   * `workflow-finalize`
2. **Validate the compiled workflow graph**:
   ```bash
   gc formula show story-to-pr
   ```

---

### Primitive 5: Bead (*What* Work Is Tracked)
A **Bead** is a persistent, Dolt-backed unit of work representing a workflow root, an individual stage step, or a human approval gate—with full dependency tracking, ownership, and audit notes.

1. **Instantiate a workflow bead and its child step beads** by slinging a story formula to the entry agent:
   ```bash
   gc sling architect story-to-pr --formula --nudge      --var branch=feat/product-inventory      --var story="Implement a Product Inventory REST API under /api/v1/products: POST /api/v1/products to create a product (sku, name, price > 0, availableStock >= 0) returning 201 Created, GET /api/v1/products/{sku} returning 200 OK or 404 ProblemDetail, and POST /api/v1/products/{sku}/reserve with {quantity > 0} that atomically decrements availableStock or returns 409 Conflict ProblemDetail when stock is insufficient. Persist with H2 JPA and include unit and MockMvc integration tests."
   ```
2. **Approve the Human Approval Gate bead** directly from the Gas City Web UI (`http://127.0.0.1:8372`) by opening the `6. Human Approval Gate` bead in the **Needs you** panel and clicking **Close** (or via CLI):
   ```bash
   gc bd close <human-approval-bead-id>
   ```

---

### Primitive 6: Event (*Observe* & React in Real Time)
**Events** (`bead.created`, `bead.updated`, `bead.closed`) drive Gas City's reactive control plane—automatically waking downstream agents when blockers close and streaming live state to the CLI and Web UI.

1. **Inspect live workflow bead progression and step dependencies**:
   ```bash
   gc bd show <workflow-bead-id>
   ```
2. **Monitor active agent sessions and worktrees**:
   ```bash
   gc session list
   ```
3. **Observe the live execution DAG and human-in-the-loop inbox** in the Gas City Web Dashboard:
   ```text
   http://127.0.0.1:8372/city/spring-factory/runs/<workflow-bead-id>
   ```

---

## 3. What Runs (End-to-End Execution Pipeline)

Once triggered via `gc sling`, the workflow executes across **7 active stages**:

| Stage | Step ID | Assigned Agent | Execution Mode | What Runs |
| :--- | :--- | :--- | :--- | :--- |
| **1. Analyse & Design** | `analyse-design` | `architect` | Sequential | Reads `AGENTS.md` and the codebase; produces `.gc-artifacts/DESIGN.md` with package layout, `record` DTOs, endpoints, HTTP statuses, and test scenarios. |
| **2a. Implement Feature** | `implement` | `implementer` | **Parallel** | Implements entities, JPA repositories, transactional services, `ProblemDetail` exception handlers, and REST controllers under `src/main/java/`. |
| **2b. Write Tests** | `write-tests` | `tester` | **Parallel** | Simultaneously writes JUnit 5 + Mockito service unit tests and MockMvc integration/error tests under `src/test/java/` from `DESIGN.md`. |
| **3. Test & Fix Loop** | `gradle-test-and-fix` | `fixer` | Fan-in | Runs `./gradlew test --info`, diagnoses any compilation or assertion mismatches, patches code/tests without weakening assertions, and re-runs until green. |
| **4. Review & Security** | `review-and-security` | `reviewer` | Sequential | Audits code quality and OWASP Top 10 compliance (input validation, entity isolation, safe error responses, secret hygiene) and writes `.gc-artifacts/REVIEW-AND-SECURITY.md`. |
| **5. Final Validation** | `final-validation` | `fixer` | Sequential | Verifies `VERDICT: PASS` in the audit report and runs `./gradlew clean build` to validate a clean build and packaged Spring Boot JAR. |
| **6. Human Gate** | `human-approval` | `human` (UI) | **Paused Gate** | Surfaces in the Gas City Web UI (`http://127.0.0.1:8372`) **Needs you** inbox; clicking **Close** approves the build and unblocks PR creation. |
| **7. Open GitHub PR** | `open-pr` | `implementer` | Sequential | Checks out `feat/<branch-name>`, ensures `.gc-artifacts` and `.agents` are gitignored, commits, pushes to `origin`, and opens a PR via `gh pr create`. |

---

## 4. Result

* **Autonomous Multi-Agent Delivery**: Demonstrated end-to-end execution across two complete Spring Boot features (**Customer Order API** `/api/v1/orders` and **Product Inventory & Reservation API** `/api/v1/products`) from a single `gc sling` command.
* **Verified Build & Test Quality**: Produced layered Spring Boot implementations with JPA persistence, Jakarta validation, `BigDecimal` arithmetic, and RFC 7807 `ProblemDetail` error handling—passing **93 automated unit, MockMvc integration, and error-mapping tests** (`./gradlew clean build` `BUILD SUCCESSFUL`).
* **Audited Security & Governance**: Generated formal `.gc-artifacts/DESIGN.md` and `.gc-artifacts/REVIEW-AND-SECURITY.md` (`VERDICT: PASS`) artifacts for every run, enforced a live UI **Human Approval Gate** prior to remote code publication, and pushed clean feature branches ready for GitHub Pull Request review.

---

## 5. Architecture & Workspace Structure

```text
github/
├── spring-factory/                        # Gas City Control Plane (Orchestrator)
│   ├── city.toml                          # Pack & Rig config, providers (copilot/codex) & always-on dispatcher
│   ├── pack.toml                          # Pack metadata & role declarations
│   ├── agents/
│   │   ├── architect/
│   │   │   ├── agent.toml                 # provider = "copilot"
│   │   │   └── prompt.template.md         # System design & human-gate handoff instructions
│   │   ├── implementer/
│   │   │   ├── agent.toml                 # provider = "copilot"
│   │   │   └── prompt.template.md         # Production code (src/main) & Git/PR instructions
│   │   ├── tester/
│   │   │   ├── agent.toml                 # provider = "copilot"
│   │   │   └── prompt.template.md         # Unit & MockMvc tests (src/test) instructions
│   │   ├── fixer/
│   │   │   ├── agent.toml                 # provider = "copilot"
│   │   │   └── prompt.template.md         # Gradle test/build execution & root-cause repair instructions
│   │   └── reviewer/
│   │       ├── agent.toml                 # provider = "copilot"
│   │       └── prompt.template.md         # Code quality & OWASP security audit instructions
│   ├── formulas/
│   │   └── story-to-pr.formula.toml       # 9-step graph.v2 workflow DAG definition
│   ├── assets/checks/
│   │   ├── run-gradle-test.sh             # Executable check script for ./gradlew test
│   │   └── run-gradle-build.sh            # Executable check script for ./gradlew clean build
│   └── .beads/                            # Dolt-backed workflow, step, and session state store
│
└── gascity-orchestrator-demo/             # Target Spring Boot Rig (Application Repo)
    ├── AGENTS.md                          # Repo-level architecture, DTO, validation & testing rules
    ├── .beads/                            # Rig-scoped Beads database
    ├── .gitignore                         # Ignores .gc-artifacts/ and .agents/
    ├── .gc-artifacts/                     # Generated run evidence (DESIGN.md, REVIEW-AND-SECURITY.md)
    ├── src/main/java/com/example/...      # Generated domain entities, repositories, services, DTOs, controllers
    └── src/test/java/com/example/...      # Generated JUnit 5 service tests & MockMvc slice/integration tests
```

### Architectural Choice: External Control Plane vs. In-Repo City

Gas City supports defining orchestration assets (`city.toml`, `pack.toml`, `agents/`, `formulas/`) either in a **separate control-plane directory** (`spring-factory`) or **directly inside the target application repository** (`gascity-orchestrator-demo`). This implementation intentionally uses the external control-plane pattern:

| Dimension | External Control Plane (`spring-factory` + Rig) *(Used Here)* | Self-Contained Inside Repo (`gc init` in App Repo) |
| :--- | :--- | :--- |
| **Application Git Hygiene** | **Clean** — Zero Gas City configs, `.beads/` Dolt databases, or `.gc/` agent worktrees pollute application commits or Pull Request diffs. | **Coupled** — Requires committing `agents/` and `formulas/` into the app repo and maintaining `.gitignore` rules for `.beads/` and `.gc/`. |
| **Multi-Repo Reusability** | **High** — A single `spring-factory` control plane can attach and orchestrate multiple Spring Boot microservices as independent Rigs. | **Single-Repo** — Workflow definitions are bound to one repository. |
| **Developer Onboarding** | Control plane and target repo are initialized separately. | **Turnkey** — Cloning the repo immediately brings the exact agent roles and formulas versioned alongside `src/`. |

---

## 6. Summary of What Was Added and Where

| Primitive | Location | Files Added / Configured | Purpose |
| :--- | :--- | :--- | :--- |
| **Rig** (*Where*) | `gascity-orchestrator-demo/` | `.beads/`, `AGENTS.md`, `.gitignore` | Bound the Spring Boot target repo to Gas City with local bead tracking and architectural guardrails. |
| **Pack** (*Configures*) | `spring-factory/city.toml` | City, provider, rig & named session config | Configured `builtin:copilot` / `builtin:codex` providers, registered the rig, and kept `core.control-dispatcher` always active. |
| **Agent** (*Who*) | `spring-factory/agents/*/` | `agent.toml` & `prompt.template.md` (5 roles) | Defined isolated personas, directory ownership (`src/main` vs. `src/test`), and mandatory `gc bd close` handoffs. |
| **Formula** (*How*) | `spring-factory/formulas/story-to-pr.formula.toml` | `graph.v2` workflow formula | Orchestrated the 9-step DAG with parallel fan-out, fan-in verification, human UI gate reassignment, and GitHub PR creation. |
| **Bead** (*What*) | `spring-factory/.beads/` | Workflow, step & human gate beads | Tracked end-to-end execution state, dependencies, audit notes, and human approval sign-off. |
| **Event** (*Observe*) | Gas City Control Plane & Web UI | Reactive event bus & live DAG dashboard | Automatically triggered downstream steps on `bead.closed` events and exposed real-time observability at `http://127.0.0.1:8372`. |


### Workflow Execution Graph (9-Step DAG & Parallel Fan-Out)
![alt text](image.png)

### Manually CLosing the Bead upon completion
![alt text](image-1.png)