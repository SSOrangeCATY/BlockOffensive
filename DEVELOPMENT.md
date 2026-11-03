# Studio development branches

The current Studio development snapshot is on `codex/studio-dev-update` in
both BlockOffensive and FPSMatch. It preserves the existing work based on
`dev`, including the FPSMatch shop/inventory commits required by Studio.
This is an in-progress development snapshot, not a release or a claim that
the editor's client acceptance gates have passed.

For new issues, create a `codex/fix-<issue>` branch from the affected
repository's updated `dev` branch and target the pull request at `dev`.
If the fix requires Studio changes that have not reached `dev`, base it on
`codex/studio-dev-update` and document that dependency before integration.
Do not switch or reset a dirty working tree to start an issue fix; use a
separate checkout or worktree. Keep unrelated issues in separate commits.
FPSMatch issue #45 is not part of this snapshot's issue-fix scope.

BlockOffensive uses the FPSMatch Git submodule as a Gradle composite build.
Clone with submodules, or run `git submodule update --init --recursive` in a
clean checkout. When both repositories change, commit and push FPSMatch
first, then commit BlockOffensive with the exact new FPSMatch commit pinned
in its submodule entry. The submodule commit must be available remotely
before pushing BlockOffensive.

Use JDK 17. Run `gradlew.bat spotlessCheck test check build` from
BlockOffensive and from FPSMatch (use `./gradlew` on other systems).
FPSMatch's `check` includes a headless Forge test server in a fresh
`build/native-item-tests` directory. Optional historical probe init scripts
require local fixtures and are not part of these default commands.
The optional FPSMatch `editorExperimentalTest` suite also checks Java2D
against real Windows fonts under `C:/Windows/Fonts`, including CJK and
matching upright/italic faces. Run it on a Windows host with those fonts;
it is not a portable clean-checkout validation command.
Builds and automated tests do not replace actual Studio UI/gameplay
acceptance; those results remain separately qualified.

Both repositories run build CI for pull requests targeting `dev`, pushes
to `dev`, and pushes to the Studio development branches. Format checks also
run on source and Gradle changes. Local `.local-artifacts`, game saves,
runtime logs, caches and generated jars are not source deliverables.
