# Work Like AI

An Android notes and task app that turns a project goal into smaller, editable tasks with AI planning.

## Project direction

- Android 14 and newer.
- Based on the MIT-licensed keepIT Android app.
- Planned AI provider: DeepSeek V4.1 Flash (`deepseek-flash`), called through a hosted service.
- Offline access to saved notes and tasks; AI generation requires a connection.
- Build APKs on GitHub Actions and test on a phone. Android Studio is not required locally.

## Current state

The first Work Like AI workspace is implemented: nested projects/tasks, working notes, progress, local SQLite persistence, backup/import, Google sign-in, AI draft preview/expansion, account credits and subscription UI. It uses bundled Sora and Manrope fonts, a calm light/dark theme, procedural motion and a reduced-motion option. Existing keepIT device notes remain available.

The collaboration engine is implemented in `service/`: usernames, subagents (the people you work
with), workspaces, shared notes, cross-user task assignments with acceptance, dependencies,
conflict analysis, an activity trail, a real-time event stream and a shared AI planner that
proposes work for people to approve. On the phone the **Subagents** tab holds the crew, drawn as
clay characters, and the front page shows the work your crew has shared with you. The keepIT
integration assessment is in [KEEPIT_ASSESSMENT.md](KEEPIT_ASSESSMENT.md) and the phase plan in
[collaboration_tasks.md](collaboration_tasks.md).

The separate `service/` implements Google token verification, sessions, transactional monthly credits, DeepSeek planning, Google Play purchase verification and subscription notifications. Its container can run on a persistent AWS VM or another container-capable host. Google identity does not require hosting the service or database on Google.

Manual project editing works immediately. Live Google, DeepSeek and Play features require your OAuth/provider/store configuration and a deployed service. See [SETUP.md](SETUP.md) for setup and remaining release requirements.

The test APK can coexist with official keepIT because the existing test variant adds `.minified` to the application ID. It is a development build, not a store release. Preserve a development signing key before relying on update installs; fresh hosted runners may otherwise produce different debug keys. Export test data before uninstalling an older test build.

## Download a test APK

1. Open this repository's **Actions** tab.
2. Select **Work Like AI - test APK**. It runs on Android/service source pushes to `main` and `feat/**`, or select **Run workflow** manually for a branch.
3. Open a successful run and download the `work-like-ai-android-*` artifact. The UI job also saves actual Android screenshots and a test report.
4. Extract the ZIP and install the APK on an Android 14+ phone.

The workflow runs Android unit tests, service tests and an emulator UI flow, then builds the minified development APK on GitHub's hosted runners. It does not publish a public release. Actions usage is subject to the repository's account allowance and billing settings.

## Planning and origin

See [WORK-LIKE-AI-PLAN.md](WORK-LIKE-AI-PLAN.md) for the proposed workflow, service boundary and implementation order.

See [UPSTREAM.md](UPSTREAM.md) for the source revision and license notes. Upstream documentation is preserved in [docs/upstream/README.md](docs/upstream/README.md). The original server/publishing workflows are archived under `docs/upstream/automation/` and are not active.

The original MIT copyright and permission notice are retained in [LICENSE](LICENSE). The complete server has an ImageSharp dependency with separate terms; starting with the standalone Android client and a small planning service avoids adopting that dependency for the initial prototype. Other dependencies and assets still require review before a commercial release.
