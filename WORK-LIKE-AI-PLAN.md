# Work Like AI: Android app and AI planning

## Decisions confirmed on 26 October 2026

- Start from Richy1989/keepIT, under its MIT license.
- Support Android 14 and newer, matching the current source's minSdk 34.
- Use DeepSeek V4.1 Flash through its hosted API. The documented API model identifier is `deepseek-flash`, not the marketing name.
- Edit source on this computer; build Android APKs with GitHub Actions and test on a physical phone. Android Studio, a local Android emulator, and a local LLM are unnecessary for this workflow.
- Preserve the upstream copyright/license notices. Check dependencies and assets separately before distribution.

## Source inspected

Local checkout: repository root (`D:\wamiq codes\Work Like AI`).
Upstream: https://github.com/Richy1989/keepIT
Starting commit: `046e8d8ca8e81c381ce92325559925eb3c0b1ead`.

The Android app uses Kotlin and Jetpack Compose, a JSON local store and an offline mutation queue. The separate notes server uses ASP.NET Core. The web app uses React. Android already supports standalone mode without an account or notes server.

The current checklist item has an ID, text, checked state and order, but no parent task, dependencies or execution status. The task hierarchy needs its own model and cannot be represented faithfully by flat checkbox rows alone.

## Proposed first experience

1. Write a goal, any deadline, and relevant constraints.
2. Tap **Plan project**.
3. Review the proposed milestones, tasks and small actionable steps. Questions or assumptions appear explicitly.
4. Edit the draft and save it as a project.
5. Expand any task with **Break down further**. Preview the additions before applying them.
6. Work through steps, record notes and update status: To do, In progress, Blocked, Done.
7. Show progress from completed leaf tasks and surface the next available step whose dependencies are complete.

Normal editing and saved plans work offline. Generating or expanding a plan requires an internet connection. AI returns an explicit work plan; internal model reasoning is not a product requirement.

## Recommended first architecture

```text
Android app -> authenticated planning service -> DeepSeek API
     |
     +-> projects, tasks and notes saved locally
```

Start with the Android standalone app and a small hosted planning service. That service need not depend on keepIT's image-processing server. Add full notes synchronization after the core task workflow is working and the existing server's dependency terms have been resolved.

The provider API key belongs in the planning server's secret configuration. Never embed it in the APK, source control, build logs, or a public web bundle. The app authenticates to our service; a shared hardcoded app token is not sufficient protection for a public commercial service.

Server configuration should include `DEEPSEEK_API_KEY`, `DEEPSEEK_MODEL=deepseek-flash`, a fixed provider base URL `https://api.deepseek.com`, bounded request timeouts, and output limits. Authentication, per-user quotas and rate limiting are required before exposing paid inference to users. Send only the project/task context selected for the request.

DeepSeek supports JSON output. Request JSON explicitly, include an example, and validate the result before returning a draft. Treat empty, truncated or invalid output as a failed generation; do not overwrite existing tasks. Use a bounded repair/retry policy rather than unrestricted retries that can incur repeated charges.

## Proposed task model and service contract

A project holds a goal, assumptions, clarification questions and an ordered collection of tasks. Each task needs a stable application-generated ID, optional parent ID, title, description, status, sibling order, dependency IDs and an optional estimated duration. A completion criterion helps make each leaf task concrete. Estimates should be identified as suggestions.

Validate maximum depth and task count, unique IDs, valid parents and dependencies, and absence of hierarchy/dependency cycles. Assign final IDs in application code rather than trusting arbitrary model identifiers. Prevent dependencies on descendants that make a task impossible to complete.

- `POST /api/planning/draft`: project description and constraints -> validated draft and assumptions/questions.
- `POST /api/planning/expand`: selected task plus relevant project context -> proposed child tasks.

These endpoints generate drafts. Applying them is an explicit local save. Future synchronization must carry the new model through the API, Android DTOs, local storage, export/import and clients that display it; existing keepIT servers will not automatically understand it.

## Account identity and monetization

Google sign-in, per-account usage and paid-tier access are now first-version requirements. Use Android Credential Manager for Google identity, verify the ID token server-side, and map its stable subject to an application user. Keep a stable package identity and signing certificate so OAuth works across development builds and the Play distribution build. Basic offline note capture can remain available before sign-in; AI planning and purchases require an account.

Confirmed counting unit: one successful project-plan generation or selected-task expansion is one credit. Manual tasks are unlimited, and one generated plan can contain many task items. Tier totals are Free 10/month, US$1 tier 35/month and US$5 tier 300/month; these replace rather than add to the free allowance. The implementation uses monthly subscription products; their external Play configuration is pending.

The server owns user identity, entitlement and the credit ledger. Verify Play purchase tokens before granting paid entitlement and consume subscription lifecycle notifications. Reserve credits atomically before generation, finalize once on a valid draft, retain results by idempotency key for safe retry, and release reservations on definite failure. Keep app-side counters informational. Cap request size and generated output.

Add an account/usage endpoint, an authenticated Google token exchange, a purchase verification endpoint and a subscription notification handler alongside the planning endpoints. Plan restore/manage/cancel flows, account isolation, privacy and account deletion. Google sign-in restores the same entitlement/usage across installations; it does not itself add notes synchronization.

The product-facing credit/reset/upgrade/paywall rules and the billing reference links are in PRODUCT-PLAN.md. Finalize renewal periods and upgrade/proration behavior before configuring payment products. The US$5 tier now provides 60 credits per dollar, compared with 35 on the US$1 tier; review actual serving costs before launch.

## Cloud APK workflow prepared

File: `.github/workflows/work-like-ai-apk.yml`.

This Android-only workflow runs on Android source pushes to main and can also be started manually. It follows upstream's runner and Java versions, installs compile platform 37, runs the existing Android unit tests, builds the existing `minified` variant and uploads the APK as an Actions artifact. This variant is debug-signed with a separate `.minified` application ID and can coexist with official keepIT. It does not need upstream's Docker publishing credentials, production signing key, or Six Labors key.

To run it after the source is in our GitHub repository: Actions -> **Work Like AI - test APK** -> Run workflow -> download the APK artifact after success -> extract and install the APK on the Android phone. Review the repository's Actions usage allowance before regular builds; availability and billing depend on the account and repository.

The Android SDK package issue is fixed (platforms;android-37.0), and baseline/new workspace APKs have been produced. The feature branch contains the app and service implementation; external service configuration remains pending. For repeated development updates, configure a persistent signing key before accumulating valuable local test data: fresh runners can generate different debug keys, which prevents installing an update over an older test build. Export notes before uninstalling a test app. Production releases require our own app identity and protected release-signing setup.

Upstream also has existing CI/release workflows. The original release workflow publishes to the original author's Docker account and relies on their secrets; it must be adapted before use in our repository. A private repository under our account is the recommended destination for proprietary development; do not assume a public GitHub fork can be made private.

## Dependency finding that affects the commercial plan

The repository's MIT license is verified, but that does not make every bundled dependency MIT. The notes backend directly references ImageSharp; upstream documents a Six Labors key requirement for Release builds. Six Labors' current pricing page describes conditional commercial licensing and an application-based community license. To meet the preference for permissive dependencies, replace that server image-processing dependency before adopting the full backend, or obtain and comply with an appropriate license. The Android-only build does not compile this backend. A full Android dependency and asset audit is still outstanding.

## Implementation order

1. Establish our GitHub repository and run the baseline APK build on a hosted runner.
2. Add the project/task hierarchy and local storage/export support.
3. Establish stable app signing, Google sign-in, the authenticated planning service, per-account credit ledger and response validation.
4. Add Android goal input, draft preview, apply and expand actions.
5. Test the complete flow on the phone: generate, edit, save, restart, work offline and handle failed generation without losing data.
6. Add the paid tiers, Play purchase verification, usage/paywall/restore flows, branding, account deletion, dependency notices and commercial release configuration.

## References checked

- keepIT architecture: https://github.com/Richy1989/keepIT/blob/main/ARCHITECTURE.md
- keepIT MIT license: https://github.com/Richy1989/keepIT/blob/main/LICENSE
- GitHub hosted runners: https://docs.github.com/en/actions/concepts/runners/github-hosted-runners
- DeepSeek current model: https://api-docs.deepseek.com/updates/
- DeepSeek API connection: https://api-docs.deepseek.com/quick_start/agent_integrations/
- DeepSeek JSON output: https://api-docs.deepseek.com/guides/json_mode/
- Six Labors licensing: https://sixlabors.com/pricing/
