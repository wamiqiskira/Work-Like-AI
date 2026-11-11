# keepIT integration assessment (Phase A)

Upstream: <https://github.com/Richy1989/keepIT> — MIT, © 2026 Richard Leopold.
Imported at revision `046e8d8ca8e81c381ce92325559925eb3c0b1ead` into this repository as `keepIT/`
(the ASP.NET Core server and its tests) and `web/` (the React client). `ARCHITECTURE.md` at the
root of this repository is upstream's own document and describes the upstream system, not this one.

Nothing in `keepIT/` or `web/` was modified. This report is the decision record for how the
collaboration engine relates to that codebase.

## 1. What upstream actually is

| Piece | Stack | Notes |
| --- | --- | --- |
| `keepIT/keepITCore` | ASP.NET Core on .NET 10, EF Core 10 (PostgreSQL in production, SQLite fallback) | The single backend for every client |
| `web/` | React 19 + TypeScript, TanStack Query, `@microsoft/signalr` | Talks to `/api/...` through a generated typed client |
| `app/` | Kotlin + Jetpack Compose | The Android client this project grew out of |

The upstream contract is generated from the C# DTOs into `web/src/api/schema.d.ts`; the Android
client hand-mirrors those DTOs. Any DTO change therefore costs a Kotlin change as well.

## 2. Findings that decide the integration

### Authentication — the binding constraint

- Upstream is **JWT-only, no server-side session**: `AuthenticationServiceExtensions.cs` states
  *"No cookie sign-in is configured — the app is JWT-only"*.
- The access token is HMAC-SHA256 with a 15-minute life; the **refresh token is an opaque 32-byte
  value stored hashed and delivered only as an httpOnly cookie** (`keepit_refresh`, `Path=/api/auth`,
  `SameSite=Strict`). `AuthResponseDto` deliberately contains only the access token, the expiry and
  the user. There is no endpoint that returns a raw refresh token, and no client-credentials flow.
- **No external identity provider exists upstream**: there is no `AddGoogle`, no OAuth handler and
  no `AspNetUserLogins` usage. A third-party client can only sign in with email + password (plus
  an optional TOTP second factor). Our Google identity lives in `service/`, not in `keepITCore`.
- Authorisation is `services.AddAuthorization()` with **no policies and no roles**: the
  `AspNetRoles` table is created and always empty. Every check is ownership plus a per-row check
  in `Notes/NoteAccessService.cs`.

### Note sharing

- `Data/NoteShare.cs`: one row grants one user one note a role (`NoteRole.Viewer` or
  `NoteRole.Editor`), unique on `(NoteId, GranteeId)`, with `DeleteBehavior.Restrict`.
- A share exists **only after the invite is accepted**: `POST /api/notes/{noteId}/shares` creates a
  `ShareInviteNotification`, and `POST /api/notifications/{id}/respond` turns it into a
  `NoteShare`. Access checks go through `NoteAccessService.ResolveAsync` — no access means 404, a
  viewer writing means 403.
- Sharing is **by email address**. `UserDto` is `{ Id, Email, DisplayName }`: there is no username,
  no handle and no user directory. `NoteDto.Collaborators` carries no username either.

### Real time

- `SignalR/RealTimeHub.cs` is a receive-only hub at `/api/realtime`; the single contract method is
  `Changed(IReadOnlyList<string> resources)`, where the resources are `"notes"`, `"lists"`,
  `"notification"`, `"settings"`, `"account"`. The signal says *what changed*; the client refetches
  over REST.
- Fan-out is `Clients.User(userId)` only — **no groups**, no Redis backplane, and single-instance is
  an explicit assumption in `ARCHITECTURE.md`.
- **There is no transactional outbox.** Controllers do `await SaveChangesAsync()` and then
  `await notifier.NotifyAsync(...)`: a crash between the two loses the signal. The only durable
  outbox in the project is the *Android* one.

### Data model and migrations

- One EF migration only: `20261011093227_Initial.cs`. PostgreSQL runs `Migrate()`; SQLite has no
  migration history and is reconciled by `Infrastructure/SqliteSchemaReconciler.cs`.
- Entities: `ApplicationUser`, `RefreshToken`, `Note`, `ChecklistItem`, `KeepList`, `NoteList`,
  `NoteUserState`, `NoteShare`, `NoteReminder`, `NoteMedia`, `UserNotification` (TPH), `UserSettings`.
- **There is no `Task`, `Project`, `Workspace`, `Team`, `Assignee` or `Comment` entity**, and no
  activity or audit table. Collaboration concepts exist nowhere upstream — not in the C# server and
  not in the web client (grepping `project|workspace|team` in `web/src` only finds open-source
  credits on the About page).

### Dependencies and commercial terms

- The repository licence is MIT, but the server carries
  **SixLabors.ImageSharp 4.1.3 under the Split License**: *"A Release build needs a Six Labors
  license key… It must never be committed."* Commercial use needs a paid licence. `UPSTREAM.md`
  already flags this, and `web/src/features/about/about.json` still calls it "Apache 2.0", which is
  only true for the free community key.
- Everything else is permissive (MIT / Apache-2.0 / PostgreSQL / BSD). The bundled fonts (Sora,
  Manrope) are under the Open Font License.

## 3. The three options

| | A — fork and extend keepIT | B — deploy keepIT as a notes service | C — reuse selected parts |
| --- | --- | --- | --- |
| **Maintenance** | Every upstream release must be merged into a fork that has already diverged; the C# DTOs stay the contract, so the Android mirror drifts too | Two services to run, patch and monitor; upstream's release cadence no longer helps us | We own only what we use; upstream stays untouched and MIT-clean |
| **Authentication** | Would need Google identity added to `keepITCore`, plus a refresh-token story for a native client | Same work, and it must also be exposed to the app we already have | Our service already issues Google-verified sessions and holds the credits; keepIT's auth stays unused |
| **Data ownership** | Notes, identity and credits in one .NET database — but ASP.NET + EF + PostgreSQL is a new operational surface for a team that already runs Node and SQLite | Notes in keepIT, identity and collaboration in our service: two sources of truth for the same person | One service owns the person, the workspace and the work |
| **API compatibility** | Perfect today, but every collaboration change lands in C# DTOs, then OpenAPI, then generated TypeScript, then hand-written Kotlin | We would consume `/api/notes` and `/api/notes/{id}/shares` — note-only, email-only, no workspaces | Our own API, shaped for the collaboration model, with the app as the only client |
| **Synchronisation** | keepIT's SignalR invalidation channel is a good pattern to copy, but it has no transactional outbox, so we would have to add one | We'd have to bridge two real-time systems (keepIT SignalR + our own) and keep note ids and person ids in step | One real-time channel (SSE) published **after** the transaction commits |
| **Upgrade compatibility** | Worst case: a fork cannot take upstream fixes for free | Best case for keepIT itself; our collaboration still needs a second system | Best: upstream is vendored, pinned and untouched |
| **Deployment complexity** | .NET 10 container + PostgreSQL + ImageSharp licence + SignalR + migrations | Everything in A, plus a second service and a second identity system | One Node service, SQLite by default, PostgreSQL later |

## 4. Decision

**Option C, with the boundaries of option B avoided entirely.**

- We do **not** fork `keepITCore` and we do **not** run it as a second service. Upstream has no
  workspace, task, assignment, username, mention, activity or audit concepts to extend, its identity
  is email-and-password with a cookie-only refresh, and its media pipeline carries a paid licence.
  Integrating it would mean rewriting its auth layer before a single line of collaboration could be
  written, and then keeping two identity systems in step forever.
- We **reuse what is genuinely reusable**: the vendored MIT Android client and web client that this
  project already builds on, upstream's note-sharing semantics as the reference for permission
  checks (owner / viewer / editor, invite-then-accept, no access means no existence), and its
  real-time shape (a signal that says what changed, then a refetch) re-implemented in our own stack.
- The **collaboration engine lives in `service/`** (`service/src/collab.js`,
  `service/src/collab-routes.js`, `service/src/shared-planner.js`, `service/src/hub.js`): one
  service, one identity, one database, one real-time channel, and no dependency on any LLM
  provider.
- **Licence hygiene**: the MIT notice in `LICENSE` and the upstream attribution in `UPSTREAM.md`
  stay in place; `keepIT/` and `web/` stay unmodified; ImageSharp is not adopted, so the paid
  Six Labors licence never applies to this product.

## 5. What the assessment changes for the plan

1. Collaboration is built in our own service rather than in the upstream C# server — confirmed by
   the finding that upstream has no collaboration concepts to extend.
2. Real time is Server-Sent Events published **after** the database transaction commits, which
   fixes the lost-update gap in upstream's "save then notify" pattern.
3. Identity is username-first with immutable internal ids, because upstream identifies people only
   by email address and has no user directory to build on.
4. Sharing keeps upstream's rule that a share exists only after it is accepted, and adds
   workspace-level and resource-level checks on top of it.
5. The Android client stays the single client of the collaboration API; no second web client is
   required for it to work.
