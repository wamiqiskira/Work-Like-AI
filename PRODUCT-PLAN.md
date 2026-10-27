# Work Like AI — product plan draft

Product direction and implementation notes, 26 October 2026. The first implementation is on feat/work-like-ai-core; external service configuration and release testing remain.

## Purpose

Turn a large or unclear goal into small, understandable actions. Keep the project brief, task breakdown, progress and working notes together. The main experience should help a person see what to do next without losing the bigger picture.

## Confirmed foundation

- Android 14 and newer.
- keepIT as the starting source, with its MIT notice retained.
- DeepSeek V4.1 Flash for planning through a hosted service.
- Google sign-in for the AI planning account, usage allowance and purchase ownership.
- Monthly AI planning allowances: Free 10, US$1 tier 35, US$5 tier 300. These are total tier allowances. One whole-project plan or one task expansion is one AI request, regardless of how many task items it returns. Manual tasks remain unlimited.
- The implementation uses monthly subscription products. Play products, prices and external account configuration remain to be set up by the owner.
- Build Android packages on GitHub and test on a phone; development does not require Android Studio on this computer.
- Project repository: `D:\wamiq codes\Work Like AI`.
- Our remote: `origin`, https://github.com/wamiqiskira/Work-Like-AI.git.
- Original source reference: `upstream`, https://github.com/Richy1989/keepIT.git; fetched baseline `046e8d8ca8e81c381ce92325559925eb3c0b1ead`. Upstream pushes are disabled locally.

## First-version experience

1. Capture a note or choose **New project**.
2. Describe the goal. Optionally add a deadline, available time, experience level and constraints.
3. Choose **Plan with AI**. Sign in with Google before the first AI request. Show remaining credits and ask up to three short clarification questions only when answers would materially change the plan. Make remaining assumptions visible.
4. Preview a compact breakdown into milestones, tasks and small steps. Allow edits, removal and reordering before saving.
5. Save the plan as a project. Work through it, attach working notes to tasks and mark progress.
6. Select **Break down further** on a task that still feels too big. Preview its proposed children and apply them without replacing unrelated work.
7. Return to the project to see progress and a suggested next action.

Ordinary notes remain quick to capture. A note can be the starting brief for a new project. Users can also create and edit tasks manually.

## Example

Goal: Launch an online store.

- Prepare the products.
  - Choose the first five products.
  - Write a description and collect photos for each product.
- Prepare the store.
  - Choose the store platform.
  - Add the first product.
    - Upload its photos.
    - Add its description and price.
    - Preview its page on a phone.
- Prepare the launch.
  - Complete a test order.
  - Write the announcement.

This example shows the interaction pattern, not a universal business checklist. Actual plans should reflect the user's constraints and answers.

## Proposed screens

| Screen | Main purpose |
| --- | --- |
| Home | Show projects with progress and ordinary notes; quickly capture either. |
| Project brief | Enter the goal and optional context; answer relevant clarification questions. |
| Plan preview | Inspect and edit the AI proposal, then save it. |
| Project | Expand/collapse the task tree, track progress and choose the next action. |
| Task detail | See the task's context, notes, completion criterion, status and breakdown action. |
| Plans and usage | Compare the 10/35/300 credit tiers, see remaining credits and the reset date, upgrade or restore a purchase. |
| Settings and account | Manage appearance, backups, Google sign-in, the current plan, subscription management and account deletion. |

## Google sign-in

Use Sign in with Google through Android Credential Manager. Require sign-in for AI requests and purchases; ordinary local notes and manual task editing can work before sign-in.

The hosted service verifies Google's ID token, then creates an application account/session. Identify a user by Google's verified stable subject (`sub`), not a supplied email address or client-generated ID. Request basic identity only; access to Google Drive, Gmail and Calendar is outside this version.

Store the subscription and credit ledger against this application account. Signing in to the same account on another installation restores the same allowance and entitlement; it does not automatically synchronize locally stored notes. Isolate local account data when switching identities and make any migration of guest notes explicit.

Provide sign-out, purchase restoration, subscription management and an account deletion path. Plan an external account-deletion request page for the Play listing as well. Account deletion and subscription cancellation are separate flows: explain subscription handling clearly and avoid presenting sign-out or deletion as a cancellation action.

Before testing sign-in, choose the app's own package identity and establish a persistent development signing key. Configure Google's Android OAuth client with the matching package/certificate and the server audience client ID; include the Play app-signing certificate for the distributed build. A changing runner-generated debug key will otherwise break OAuth configuration between builds.

## Pricing and credits

| Tier | Draft price | Total AI planning credits each month |
| --- | --- | --- |
| Free | US$0 | 10 |
| Starter | US$1/month planned launch price | 35 |
| Pro | US$5/month planned launch price | 300 |

The paid allowances replace the free allowance. The US$1 tier totals 35 rather than 45; the US$5 tier totals 300 rather than 310. Paid-tier requests are included with the purchase and should not be marketed as free.

Proposed credit rules:

- One successful project-plan draft costs one credit, including its associated clarification flow. One successful **Break down further** draft costs one credit. Creating many tasks in either draft still costs one credit.
- Spend the credit when a valid draft becomes available for review. Discarding that draft does not refund it; disclose this before the first generation. An explicit regeneration is another request, with its cost visible.
- Failed, empty or invalid generations use no credits. Automatic retries and repeated delivery of the same request use no additional credit.
- Saving, editing, reordering and completing tasks, and creating manual tasks, use no credits.
- No rollover in the first version. Proposed reset: a UTC calendar month for free accounts and the verified paid billing period for subscribers. Show the user's next reset date in the app.
- Proposed upgrade behavior: carry forward the current usage and increase the cap, without stacking another free allowance. If a free user has used all 10 credits and upgrades to the 35-credit tier, the initial remaining allowance is 25. Finalize period transitions and Google's upgrade/proration behavior before configuring subscription products.
- Cancellation keeps the entitlement through its verified paid-through date. Downgrades take effect at the appropriate renewal; refunds/revocations follow verified purchase state. Existing projects and manual editing remain available after expiry.

The US$5 tier provides 60 credits per dollar, compared with 35 on the US$1 tier. Keep the requested prices and allowances while measuring bounded request sizes, provider usage, hosting and store fees before launch.

## Paywall behavior

Show a compact remaining-credit indicator next to AI actions. Offer **Plans and usage** from the account area, and present the upgrade screen when the user requests AI planning with no remaining credit. Preserve their entered goal so they can continue after upgrading.

The paywall should show each tier's total allowance, the actual billing interval and localized store price, renewal terms, restore-purchase action and manage/cancel-subscription link. Avoid interrupting ordinary note capture with upgrade prompts.

For a standard Google Play release, plan Google Play Billing for these digital subscriptions. Alternative billing or off-store distribution requires its own explicitly chosen release/payment design. Use store-provided product prices rather than hardcoding US-dollar labels for every country.

## Task behavior

- A project contains nested tasks; milestones and steps are levels in that hierarchy. Avoid forcing every project into an identical four-level template.
- Show a compact initial plan. Generate deeper detail on demand rather than filling the screen with hundreds of steps.
- Each task has a title, optional description, status, order, parent and working notes. AI can suggest a simple completion criterion and an approximate duration.
- Initial statuses: To do, In progress, Blocked and Done.
- Progress uses completed leaf tasks; completing a parent should not silently mark unfinished children done.
- Suggest the first unfinished actionable leaf in the chosen order. Explicit prerequisite/dependency management can follow after this basic workflow is proven.
- Users can add, rename, reorder and delete tasks. Completed work remains intact when expanding another task or requesting revised suggestions.
- Use explicit preview/apply controls for AI additions and preserve the existing plan if generation fails.

## AI behavior

- Produce specific actions a person can carry out, using the user's language and level of experience.
- Adapt the plan to the deadline and available time when provided; label estimates and assumptions as suggestions.
- Ask useful questions when a missing detail substantially changes the work.
- Support both planning a whole project and expanding one selected task.
- Send the goal and relevant selected context to the model. Do not send the user's entire notes collection by default.
- Return structured plan data and validate it before saving. Empty or malformed output must not replace the user's work.
- Show understandable progress and failure messages. Retry deliberately; avoid duplicate task insertion or repeated unbounded requests.

## First-version scope

Build ordinary notes, project briefs, AI plan preview, an editable nested task tree, task notes/status, progress, expansion of one task, local backup/restore, Google sign-in, a per-account credit allowance, plans/usage UI and the paid-tier purchase flow. Saved content and manual task editing work offline; AI calls require connectivity and an authenticated account.

Defer team collaboration, calendar automation, full multi-device synchronization, automatic rescheduling, voice-driven planning and autonomous task execution until the central workflow has been used on a phone.

## Proposed architecture

Android app -> Google sign-in -> authenticated account/credit service -> DeepSeek.

Google Play Billing -> purchase verification and subscription updates -> account entitlement.

Save project/task data on the phone first. Keep the provider key, account identity checks, subscription state and credit ledger on the service. The initial planning service can be separate from keepIT's full notes backend, whose ImageSharp dependency has separate licensing/build-key requirements.

Before calling DeepSeek, atomically reserve an account credit using a unique request ID. Finalize one charge only for a successful, validated draft; release the reservation on definite failure. Keep the result recoverable by that request ID if the phone loses its connection, so retries do not duplicate a charge. Concurrent calls from two devices must not exceed the allowance. Add request-size/output bounds and abuse controls; an unlimited-output request must not be sold for one small credit.

Verify Google Play purchase tokens on the server before granting paid credits, acknowledge valid initial purchases, and track renewal/expiry/refund events. A purchase belongs to one app account and must not be claimed by another account merely by presenting the same token. Provide account and entitlement refresh/restore after a device change. An edited APK or local counter must not be able to mint paid entitlement or reset the free allowance.

## Build order after the plan is agreed

1. Finalize the task, sign-in and paywall interactions using a realistic example; confirm paid billing recurrence.
2. Finish the baseline cloud build and install it on a phone.
3. Add the nested task model, manual editing, local persistence and backups.
4. Establish app identity/stable signing and Google sign-in; add the account service and free credit ledger.
5. Connect DeepSeek, validate drafts, and add preview/apply, task expansion, progress and next-action behavior.
6. Add Play subscription verification, credit-tier transitions, paywall, usage, restore and subscription management. Test purchases through the appropriate Play testing setup.
7. Exercise failed generations, quota concurrency, purchase lifecycle, account switching, restart/offline behavior and backup/restore; complete branding, privacy/account deletion and dependency review for distribution.

## Decisions to discuss next

- How much detail should the first AI proposal show? Recommendation: a compact overview, with deeper breakdown available on each task.
- How much conversation should precede a plan? Recommendation: ask only questions that materially affect it, then provide an editable draft.
- What should Home emphasize? Recommendation: active projects first, with ordinary notes a single tap away.
- Configure and test the two monthly Play subscription products before sale.

## Identity and billing references

- Modern Google sign-in: https://developer.android.com/identity/sign-in/credential-manager-siwg
- Google token validation: https://developers.google.com/identity/sign-in/android/backend-auth
- Play payments policy: https://support.google.com/googleplay/android-developer/answer/10281818
- Server purchase verification: https://developer.android.com/google/play/billing/security
- Subscription lifecycle updates: https://developer.android.com/google/play/billing/backend
- Account deletion: https://support.google.com/googleplay/android-developer/answer/13327111

## Current state

The SDK naming issue is fixed and the baseline/new app builds have produced APKs. The feature branch implements the local project workspace, Google sign-in, planning service, credit ledger, paid-tier UI, typography and motion. See SETUP.md for the implemented scope and pending external Google/DeepSeek/Play/AWS setup. Public release also needs the external deletion-request page and live store/provider testing. A separate multi-round AI clarification conversation remains a follow-up; the current form accepts goal/context and returns assumptions with the plan.
