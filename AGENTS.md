# Repository Guidelines

## Project Structure & Module Organization

- `src/main/java/com/oceanfish/` contains the Swing application: `App`, `model`, `service`, `net`, `server`, and `ui` packages.
- `src/main/java/com/fishscience/` contains backend models, seed-file parsing (`repository`), transactional XML storage (`persistence`), and Swing model adapters (`adapter`). Keep seed, runtime state, and CSV exchange formats distinct.
- `src/main/resources/data/fish_real.txt` holds initial fish records; `src/test/java/` mirrors application packages.
- `docs/` stores UI screenshots. Root scripts build and launch the application; `HelloWorld.java` is a standalone example.
- Runtime files belong in `data/`; optional fish photos use `photos/<id>.png` (also `.jpg` or `.jpeg`).

## Build, Test, and Development Commands

Use JDK 21 and run from the repository root in PowerShell. No Maven, Gradle, or external dependencies are configured.

- `.\build.bat` (or `.\build.ps1`): recreates `out/` and compiles main and test sources as UTF-8.
- `.\run.bat`: launches `com.oceanfish.App`; builds if its class is absent.
- `.\server.bat`: demo server on `63042`; `.\backend.bat`: authenticated server on `63043` (`--init-accounts` first).
- `.\test.bat`: rebuilds, copies resources, and runs all sixteen test entrypoints; stops on failure.
- `java -cp "out;src/main/resources" com.fishscience.repository.FishFileRepositoryTest`: runs repository tests after compilation, including classpath-resource loading.
- `java -cp out com.oceanfish.UiSmoke`: opens real windows and refreshes screenshots in `docs/`.

See `BACKEND_PLAN.md`, `BACKEND_API.md`, `NETWORK_PROTOCOL.md`, and `FRONTEND_HANDOFF.md`. `StateRepository` and its versioned commit boundary prepare for future database storage; business code must not depend on XML or file paths.

## Coding Style & Naming Conventions

Follow existing Java style: four-space indentation, braces on the declaration line, explicit imports, and UTF-8 text. Use `PascalCase` classes, `camelCase` methods/fields, and `UPPER_SNAKE_CASE` constants. Match package names to directories. No formatter or linter is configured. Keep business rules in services, parsing in repositories, and Swing updates on the event dispatch thread.

## Testing Guidelines

Tests are executable Java classes with custom assertions, without JUnit or a coverage threshold. Add focused checks to `SelfTest` or `*Test` classes, using descriptive method names such as `testRejectsDuplicateId`. Cover malformed input, duplicate IDs, unknown lengths, and persistence failures. Preserve missing lengths as `null`. Run relevant suites; use `UiSmoke` for visual changes.

## Commit & Pull Request Guidelines

History uses short imperative subjects, such as `Refactor Swing UI and remove dead code`. Follow that pattern. PRs should explain the behavior change, link relevant issues, report validation and blockers, and include screenshots for UI changes. Exclude generated classes, `out/`, and runtime `/data/` files. Keep that ignore rule root-anchored so Java `data` packages remain tracked.
