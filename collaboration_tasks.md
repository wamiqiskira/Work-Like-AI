# Collaboration tasks

The build order the collaboration addendum asks for, and where each phase stands.
"Done" means the code is in the repository and covered by the service test suite
(`service/test/collab.test.js`) or the Android build.

| Phase | What it covers | State |
| --- | --- | --- |
| **A** — keepIT integration assessment | Read the upstream server, client, licence and architecture; compare forking, deploying and reusing | **Done** — `KEEPIT_ASSESSMENT.md`. Decision: reuse selected parts, build the engine in our own service |
| **B** — profiles and usernames | Immutable internal id, unique public username, reserved names, lookup, change policy | **Done** — `service/src/collab.js` (`setUsername`, `publicProfile`, `userByUsername`, `searchUsers`), `GET/PATCH /v1/users/me`, `GET /v1/users/{username}`, `GET /v1/users/search` |
| **C** — friend connections | Request, accept, decline, remove, block, list, search | **Done** — `/v1/subagents` routes; friendship never grants access on its own |
| **D** — workspaces and membership | Owner/Admin/Member/Viewer, invitations, role changes, removal | **Done** — `/v1/workspaces`, `/v1/invitations`; every read goes through `requireMember` |
| **E** — shared notes and permissions | Private, shared and workspace notes; read/edit; collaborator lists | **Done** — `/v1/notes`; a private note is invisible to other members |
| **F** — cross-user task assignments | Proposed → pending → accepted → rejected → in progress → completed → cancelled; reassignment with an audit trail | **Done** — `/v1/workspaces/{id}/tasks`, `PATCH /v1/tasks/{id}`; only the assignee may accept |
| **G** — shared dependencies and scheduling | Cross-member dependencies, blocked tasks, responsible person, circularity detection, notifications | **Done** — `/v1/tasks/{id}/dependencies`, `dependency.completed` notifications |
| **H** — AI-assisted collaboration | Shared planner that resolves mentions to people, proposes tasks, asks questions, never assigns on its own | **Done** — `service/src/shared-planner.js`; people are given to the model as aliases, the service holds the mapping; `POST /v1/planning/shared`, `POST /v1/proposals/{id}/approve` |
| **I** — real-time updates and activity history | Events for notes, tasks, dependencies, deadlines and membership; immutable activity log | **Done** — `service/src/hub.js` (SSE at `/v1/events`, published after the commit), `task_events`, `activity` |
| **J** — security and integration testing | Workspace and resource permissions, invitations, acceptance, blocking, rate limits, impersonation | **Done** — `service/test/collab.test.js` (11 tests) plus the existing 17 service tests |

## The app side

| Piece | State |
| --- | --- |
| Subagents tab (the people you work with, drawn as clay characters) | **Done** — `work/SubagentsScreen.kt`, `ui/theme/Clay.kt` |
| Workspace board with colourful identifiers per person | **Done** — `work/CrewScreen.kt` |
| "Current tasks" on the front page | **Done** — `work/WorkspaceComponents.kt` (`SharedTaskRow`), fed by `GET /v1/tasks/mine` |
| Typed client for the engine | **Done** — `work/CollaborationClient.kt` |
| Conflict analysis shown to a person | Backend done (`GET /v1/workspaces/{id}/conflicts`); the screen is still to come |
| Shared notes in the app | Backend done; the app screen is still to come |
| Live updates reaching the app | The service publishes events; the app still polls |

## Still to do

1. **Deploy the service.** Every collaboration feature needs the service on a public HTTPS address
   and a Google sign-in, so none of it works on the phone until then.
2. **Conflict panel.** Show the findings of the scheduling analysis as suggestions a person can act
   on, never as changes made for them.
3. **Shared notes in the app.** Read, write and share the notes the workspace can see.
4. **Live updates in the app.** Subscribe to `/v1/events` and refresh the open list when something
   changes.
5. **Proposal review screen.** Show a shared plan with its questions before it is approved.
6. **Tests on the device.** The emulator flow covers the personal workspace; it should walk the
   Subagents tab once the service is deployed.

## Deliberately not in this version

- No autonomous agents and no automatic external task execution. A "subagent" is a person: they
  accept, decline and complete their own work.
- No AI assignment without a human in the loop: the planner proposes, a workspace owner approves,
  and the assignee accepts.
- No exposure of private notes through activity feeds, notifications or shared lists.
