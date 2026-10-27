# Upstream source

- Project: keepIT
- Repository: https://github.com/Richy1989/keepIT
- Revision imported: 046e8d8ca8e81c381ce92325559925eb3c0b1ead
- Date: 2026-10-26
- Repository license: MIT; original notice preserved in LICENSE.

The source was imported into the existing Work Like AI repository without replacing its Git history. A new Android-only APK workflow was added. Original CI, dependency automation and release publishing configuration are preserved as inactive reference files under docs/upstream/automation/. Those workflows refer to the upstream author's secrets and publishing destinations.

The initial import was an unchanged baseline. The feature branch now adds the project workspace, local database, Google identity, planning-service integration, subscription UI, typography and motion. Existing device notes remain available. The distribution application ID is com.worklikeai.app, with .minified for development builds.

The upstream backend directly references Six Labors ImageSharp. Its separate licensing and build-key terms need resolution or replacement before this project's commercial backend adopts it. The repository's MIT license alone does not clear third-party dependencies, assets or trademarks.
