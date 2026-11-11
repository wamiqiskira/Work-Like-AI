# Work Like AI — setup and first run

The app source is in `D:\wamiq codes\Work Like AI`. The Android workspace and service are implemented on `feat/work-like-ai-core`. Builds run on GitHub; Android Studio and a local emulator are not needed.

## What works before cloud setup

Create projects, add nested tasks, edit task notes/status, reorder tasks, follow progress, and export/import projects. Project data is stored in a local Android SQLite database. The original keepIT device notes remain available from **Device notes**.

Google sign-in, live AI requests and purchases need the configuration below. The app does not simulate a signed-in user or grant paid credits when those services are unconfigured.

## Hosting on AWS or another provider

`service/` is a portable Node 24 service packaged as a container. It uses SQLite for accounts, sessions, subscriptions and transactional credit accounting. This version runs on one VM with a persistent disk; do not launch several independent copies with separate databases. Multiple stateless replicas should wait for a PostgreSQL migration/shared transactional store.

For AWS, start with a Linux Lightsail **instance** or an EC2 instance with persistent storage. The Lightsail **container service** is a different product and is not the deployment assumed here. Choose capacity and spending limits in your AWS account; no AWS resources are created by this repository.

1. Create a Linux instance and install Docker Engine with the Compose plugin using its official instructions. Restrict SSH to your own access, and allow inbound HTTP/HTTPS for the reverse proxy.
2. Allocate a stable IP and point an API hostname you control at it, for example `api.your-domain.com`.
3. Clone your private Work Like AI repository on the instance using your chosen read-only access method. Check out the implementation branch while testing.
4. In `service/`, copy `.env.example` to `.env`. Keep the file private and outside Git. Set `WLA_DOMAIN` to the API hostname, without `https://`.
5. Set `GOOGLE_CLIENT_ID`, `DEEPSEEK_API_KEY` and `DEEPGRAM_API_KEY` as described below. Leave Play settings blank until the payment products exist.
6. From `service/deploy/`, run:

```sh
mkdir -p secrets
docker compose --env-file ../.env up -d --build
```

Caddy obtains HTTPS for the hostname and routes requests to the API. Only ports 80 and 443 are published. The named `worklikeai_data` volume holds the SQLite database and must survive container replacement. Do not use `docker compose down -v` on a deployment with user data.

Check `https://YOUR_API_HOST/health` and `/v1/config`. The config contains public client/product information and only readiness booleans for the providers, never the provider API keys themselves. Set the GitHub Actions repository **variable** `WLA_SERVICE_URL` to the HTTPS origin, then build the feature branch again. For development, the app's **You → Workspace connection** can also connect that HTTPS origin without rebuilding.

## Database backups

The server database and the phone's project database are separate. Google sign-in restores identity/credits; it does not itself synchronize projects between phones.

Back up the service's persistent disk/volume on the cloud provider. For a consistent SQLite file backup, use SQLite's online backup facility or stop writes while taking a copy; copying only the `.sqlite` file from a live WAL database can miss committed data. Protect backups and the disk with the provider's encryption/access controls. Test a restore before serving paying users.

The phone has **You → Export projects** and **Import a project backup**. Imports create copies instead of overwriting existing projects. keepIT's own device-note export remains under its note settings.

## Google sign-in registration

Google identity can be used while hosting the API and database on AWS. Firebase hosting/database is not part of this implementation.

1. Create or select a project in the Google Auth Platform and configure the app name, support contact, consent screen and test users.
2. Create a **Web application** OAuth client. Put that client's ID into the server's `GOOGLE_CLIENT_ID`. The app obtains the audience from `/v1/config`; the client ID is public configuration, not a secret key.
3. Create an **Android** OAuth client for the test APK package `com.worklikeai.app.minified`, with the SHA-1 of its development signing certificate.
4. For the store release, register `com.worklikeai.app` with the **Play app-signing** certificate. The upload certificate and app-signing certificate are different when Play App Signing is enabled.
5. Restart the service and sign in from **You → Sign in with Google**. The server validates Google's signature, audience, issuer, expiry and a one-use nonce before creating a session.

Development signing must be stable before registering that Android client. When `WLA_DEV_SIGNING_JSON` is configured in the repository's encrypted Actions secrets, the APK workflow uses the private development PKCS12 key. A repository without that secret falls back to an ephemeral standard debug key, which can change between builds. The production signing key must be a separate protected key.

Only basic Google identity is requested. There is no Gmail, Drive or Calendar permission request. Changing the workspace origin signs the app out before sending credentials anywhere else.

## Provider keys (DeepSeek and Deepgram)

The keys live on the service, never in the APK. There are two ways to set them.

- **In the app (preferred):** connect the workspace and sign in, open **You → AI and voice keys**, and paste the keys. The service stores them and returns only the last four characters. Signing in is required; the settings are service-wide. From the same screen you can also clear a key or change the Deepgram model and language.
- **In the server `.env`:** set `DEEPSEEK_API_KEY` and/or `DEEPGRAM_API_KEY`. Keys saved in the app override the environment. Restart the service after editing `.env`.

`/v1/config` reports `planningEnabled` and `voiceEnabled` so the app can show what is ready. A restart is not needed after saving keys in the app.

## AI breakdown (DeepSeek)

Breakdowns use `DEEPSEEK_MODEL=deepseek-flash` by default. Never put a key into a Gradle property, APK, GitHub public variable or committed source file.

## Voice notes (Deepgram)

The note editor's microphone records a voice memo. The memo is attached to the note, and its transcript is added to the note text (or as a new checklist row). The APK uploads the recording to `POST /v1/transcribe`; the service forwards it to Deepgram's prerecorded API, so the key never ships inside the app. `DEEPGRAM_MODEL=nova-3` is the default; `DEEPGRAM_LANGUAGE` is optional and defaults to `en`.

A signed-in Google session is required for the transcript, matching the AI breakdown. Without a configured key, a session or a connected workspace, the memo is still recorded and saved, just without its text. Voice memos are converted to text through the same one recording; there is no separate dictation button.

The service limits each generation's input and output, validates the hierarchy and assigns final task IDs itself. It reserves one account credit before calling the model and finalizes the charge only after a valid draft is persisted. A failed generation releases the credit. A repeated request ID can recover the same result without another charge. The app preserves its pending request and a returned draft across process restarts.

The current experience takes optional deadline/time/context with the goal and returns assumptions with the draft. A separate multi-round clarification conversation is not implemented yet.

## Collaboration engine

The collaboration engine lives in the same service and the same database as identity and credits,
so nothing extra has to be deployed. It adds:

- **Usernames** — every person gets an immutable internal id and a public username (3–24 characters,
  letters first, case-insensitively unique). `GET /v1/users/{username}` looks one up, and
  `GET /v1/users/search?q=` finds people. Reserved names (`admin`, `support`, `worklikeai`, …) are
  refused, and a username can be changed once a month; the old name is held for a month so a mention
  cannot silently point at somebody else.
- **Subagents** — the people you work with: `GET /v1/subagents`, `POST /v1/subagents/requests`,
  `POST /v1/subagents/requests/{id}/accept|decline`, `DELETE /v1/subagents/{id}`,
  `POST /v1/subagents/{id}/block`. Friendship never grants access to anything by itself.
- **Workspaces** — `GET|POST /v1/workspaces`, `POST /v1/workspaces/{id}/invitations`,
  `POST /v1/invitations/{id}/accept|decline`. Roles are owner, admin, member and viewer; membership
  is checked on every read and write.
- **Shared notes** — `GET|POST /v1/notes`, `PUT /v1/notes/{id}`, `POST /v1/notes/{id}/share`.
  Private notes stay private inside a workspace; sharing is explicit and can be revoked.
- **Tasks and assignments** — `GET|POST /v1/workspaces/{id}/tasks`, `PATCH /v1/tasks/{id}` with
  `accept`, `reject`, `start`, `complete`, `cancel`, `reassign` or `update`. An assignment stays
  `pending` until the person it names accepts it.
- **Dependencies** — `POST /v1/tasks/{id}/dependencies`, `DELETE /v1/tasks/{id}/dependencies/{id}`.
  Dependencies may cross people inside one workspace; a cycle is refused, blocked tasks name the
  person they wait for, and the people waiting are told when the blocker is finished.
- **Shared planning** — `POST /v1/planning/shared` resolves `@mentions` to internal ids on the
  service, gives the model aliases instead of people, and returns a proposal. Nothing is created
  until `POST /v1/proposals/{id}/approve`, and even then the assignments wait for acceptance.
- **Conflict analysis** — `GET /v1/workspaces/{id}/conflicts` reports conflicting deadlines, missing
  owners, blocked tasks and overloaded people. Findings are suggestions; the service changes
  nothing by itself.
- **Activity and notifications** — `GET /v1/activity`, `GET /v1/notifications`, and
  `GET /v1/events`, a Server-Sent Events stream that publishes after the transaction commits.

The engine keeps no dependency on any LLM provider: the planner is one client of it, and it works
without one.

The configured tier totals are Free **10**, Starter **35** and Pro **300** AI planning credits per month. Manual notes and tasks do not spend credits. Paid prices are the planned US launch prices of **US$1/month** and **US$5/month**; the actual localized price is obtained from Google Play.

1. Create the Play Console app for `com.worklikeai.app` and enable the Play Developer API.
2. Create monthly auto-renewing subscriptions with product IDs `worklikeai_starter` and `worklikeai_pro`. Activate their monthly base plans, prices and regions. The app selects a regular monthly base offer rather than automatically selecting a trial/promotion.
3. Create a publisher service account with the required purchase/subscription permissions for this app. Store its JSON credential outside Git. On the VM, it may be mounted read-only under `service/deploy/secrets/play-publisher.json`, owned/readable by the container's `node` user (UID 1000), with restricted host permissions.
4. Set `GOOGLE_APPLICATION_CREDENTIALS=/run/secrets/play-publisher.json` and `PLAY_PACKAGE_NAME=com.worklikeai.app`. Restart the service.
5. Upload a correctly signed build through Play's testing track, add license testers, and test purchase, pending payment, restore, renewal, cancel, expiry and tier changes. A random sideloaded APK is not a substitute for Play's purchase testing setup.
6. Configure authenticated real-time developer notifications through Pub/Sub. The push endpoint is `https://YOUR_API_HOST/v1/billing/notifications`; set `PLAY_NOTIFICATION_AUDIENCE` to the exact audience and `PLAY_NOTIFICATION_EMAIL` to the authorized push service-account identity. The service verifies that identity and rechecks purchases with the Play API rather than trusting the event body.

The service verifies purchase tokens, links a purchase to one app account, and acknowledges valid purchases after granting their entitlement. An upgrade carries existing usage into the higher allowance. A renewal starts a new paid period. Plan/credit access is enforced by the server, not a mutable phone-side counter. The API also reconciles subscription state during account/planning requests.

## Before a public release

Complete live sign-in/payment/provider testing with your accounts, privacy/terms disclosures, a functional external account-deletion request page, and store disclosures. In-app cloud account deletion is implemented; the external request page and its operating process still need your hosting/support configuration. Explain separately how users manage/cancel their Play subscriptions.

Review dependencies and asset notices for commercial distribution. This service avoids keepIT's ImageSharp backend dependency. The original backend/web sources remain as references; deploy `service/` for the new planning API, not the upstream Docker Compose stack.

## Development checks

```sh
cd service
npm ci --ignore-scripts
npm run check
npm test
```

Cloud Android checks run the existing JVM suite plus new project rules, then build a minified test APK. The UI job runs an Android emulator on GitHub and saves screenshots from the actual app. No phone or emulator is started on your local computer by those jobs.

## Reference documentation

- [Google Credential Manager sign-in](https://developer.android.com/identity/sign-in/credential-manager-siwg)
- [Verify Google tokens on a backend](https://developers.google.com/identity/sign-in/android/backend-auth)
- [Google Play purchase verification](https://developer.android.com/google/play/billing/security)
- [Subscription changes](https://developer.android.com/google/play/billing/subscriptions)
- [AWS Lightsail documentation](https://docs.aws.amazon.com/lightsail/latest/userguide/)
- [AWS EC2 documentation](https://docs.aws.amazon.com/ec2/)
- [Docker Engine installation](https://docs.docker.com/engine/install/)
