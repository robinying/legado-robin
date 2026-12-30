# legado-with-MD3 (`AGENTS.md`)

> Stack: Kotlin + Jetpack Compose + Material 3 + Nav3 + Koin + Room + JDK 21 | minSdk 26 / targetSdk 37
> Namespace: `io.legado.app` | ApplicationId: `io.legado.robin` (do NOT mix) | Flavors: `core` & `comic` | No Firebase/telemetry
> Keep this file <= 60 lines. Deep SOPs live in `.agents/skills/` and long-term plans in `docs/dev/`.

## Architecture & Separation of Concerns
- Gradle modules: `:app`, `:modules:book`, `:modules:rhino`, `:baselineprofile`; UI libs (`modules/miuix`, `modules/coui`, `modules/mochi`) are vendored in-repo (no Git submodules; run `python3 scripts/prepare-ui-forks.py` for local `coui`/`mochi` Maven artifacts); `modules/web` is standalone Vue 3 (connects to in-app Ktor WebService via `VITE_API`).
- Android-first progressive migration toward KMP/CMP (`docs/dev/kmp-cmp-modernization.md`): new features live in `io.legado.app.feature.<name>` (UDF/MVI + `@Stable` + `kotlinx.collections.immutable`); reader renderer & Rhino stay platform-side.
- App host wires Navigation 3 & Koin DI; features NEVER depend on other feature implementations.
- UI/ViewModel MUST NOT add direct DAO, `appDb.*Dao`, network client, or legacy pref calls (ratcheted by `verifyConfigArchitecture`).

## Verification Commands (JDK 21)
- Fast compile (run sequentially on 4 GiB heap to avoid Kotlin daemon OOM): `./gradlew :app:compileAppCoreDebugKotlin --no-configuration-cache` then `:app:compileAppComicDebugKotlin`
- Main suite: `./gradlew testAppCoreDebugUnitTest testAppComicDebugUnitTest lintAppCoreDebug lintAppComicDebug verifyConfigArchitecture assembleAppCoreDebug assembleAppComicDebug --continue --no-configuration-cache`
- Release / Web / Diff: `./gradlew assembleAppCoreRelease assembleAppComicRelease` | `pnpm --dir modules/web build` | `git diff --check`
- Visual QA (UI changes): Verify on device via `mobile-mcp` screenshot + semantic/a11y tree before shipping.

## Model & Skill Routing
| Task | Skill / Model | Effort |
|---|---|---|
| Architecture, boundaries, Compose/UDF, Koin/Settings | `legado-architecture-and-boundaries` + `Neon` | High / Med |
| XML/View -> Compose migration | `legado-compose-migration` + `Neon` | Medium |
| Compose Screen/VM/Contract review | `legado-compose-review` + local `claude`/`codex` | High |
| KMP/CMP extraction & Gradle split | `legado-kmp-migration` + `Neon` | High |
| Migration gates, codegen, build/release rules | `legado-migration-and-release-gates` + `Neon` | Medium |
| Multi-feature parallel work / heavy read | `/swarm` (`workspace:"share"`) / `Orchestrator` | Medium |

## Non-Negotiable Rules
1. Pin dependencies: NEVER upgrade `jsoup` > `1.16.2` or `Hutool` != `5.8.22` (required by book-source JS & lenient Base64 decode in `CryptoUtils.kt`).
2. Dual release: preserve `core` + `comic` dual-APK release invariants (same signature/versionCode, product-tagged APKs & R8 mappings).
3. Security & privacy baseline: keep `RhinoClassShutter`, `WebService` token auth, `strictOkHttpClient` for WebDAV/updates, `SecretCredentialCipher`, and zero Firebase/telemetry SDKs (see `docs/dev/project-risk-audit-and-source-compatibility.md`).
4. No new XML/View screens; never loosen `verifyConfigArchitecture` baseline (lower it when removing legacy violations); flag doc-vs-source discrepancies before editing.
5. Delivery report must state scope, trade-offs, exact commands run & results, and unverified risks; generated/moved code alone is NOT done.
