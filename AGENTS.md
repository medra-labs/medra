# AGENTS.md

Working conventions for this repository.

- Everything in the repo is in English: code, comments, docs, commits, issues.
- Commits follow Conventional Commits (`feat`, `fix`, `docs`, `chore`...). No co-author or AI attribution lines.
- JavaScript and TypeScript live in pnpm workspaces (`apps/web`, `packages/*`). The Android app in `apps/android` builds with Gradle and stays outside pnpm.
- The backend in `services/` is new. Nothing from earlier personal projects is reused unless a decision in `docs/decisions.md` says so.
- Check whether something already exists (repo, packages, GitHub) before writing new code or adding a dependency.
- Record decisions in `docs/decisions.md` when they are made, with the reason.
