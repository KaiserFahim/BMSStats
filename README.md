> **6 December 2026:** Use the clean source/build and downloads described in [SECURITY-CLEANUP.md](SECURITY-CLEANUP.md). Earlier archived server binaries were superseded.

# BMSStats

Current version: **1.2.4**. Source: `stats-plugin/` on the repository's `main` branch.

Download the compiled plugin from the [bmsstats-1.2.4 release](https://github.com/KaiserFahim/bms-store/releases/tag/bmsstats-1.2.4). The release includes `BMSStats-1.2.4.jar` and its SHA-256 checksum. The repository and release remain private; Claude or Codex needs access to this repository to retrieve them.

## Version 1.2.4

- Removes the unused EvenMoreFish statistics reader and its categories: Fishing Contests Won, Fishing Contests Joined and Biggest Fish.
- Retains PyroFishingPro statistics, including Fishing Tournaments Won and Longest Fish, and Minecraft's ordinary fishing statistics.
- Installed and verified on BMS New. The existing server configuration was preserved.

The website's leaderboard display lives at `public/stats.js` on branch `v3`. That branch hides retired EvenMoreFish categories from saved exports and shows placeholders for empty current-season leaderboards. Keep `main` and `v3` separate.

## Source layout

- `BMSStats.java`: plugin lifecycle, scheduled exports, website upload and admin commands.
- `Exporter.java`: reads plugin databases and Minecraft statistics and builds leaderboard data.
- `BossTracker.java`: tracks bosses, dungeons, custom ores, crops, enchants, forging and other activity.
- `Board.java`: leaderboard category and ranking values.
- `src/main/resources/config.yml`: default configuration with a placeholder secret.
- `pom.xml`: plugin version and Maven build configuration.

## Build

Use JDK 21 and Maven from the `stats-plugin` directory:

```sh
mvn package
```

If the dependencies are already cached, `mvn -o package` builds offline. Output: `target/BMSStats-1.2.4.jar`. The build targets Java 17 bytecode.

## Install and verify

1. Back up the installed JAR and server configuration.
2. Stop the target backend, replace the old BMSStats JAR with the release JAR, and start it again. Keep one active BMSStats JAR.
3. Preserve `plugins/BMSStats/config.yml`, especially its season and website secret. Do not copy live configuration or credentials into Git.
4. Run `bmsstats now` from console to send a fresh export; use `bmsstats status` to check the result. Players need `bmsstats.admin` for the in-game command.

`bmsstats reload` reloads configuration; it does not load a replacement JAR. BMSStats exports statistics read-only and does not reset player data.

## Automated clean builds

See [BUILD-AND-SCAN.md](BUILD-AND-SCAN.md) for GitHub Actions, the same local build/check command, aj-compatible JavaScript detection, deep LMX checks and verified release artifacts.
