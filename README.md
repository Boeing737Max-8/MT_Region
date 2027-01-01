**(Full Create by AI)**

# MT_Region

An **experimental / test** mod for **Minecraft 1.21.1 (NeoForge 21.1.268)**.

> **Warning:** This is an experimental mod for testing region-based multi-threading. **Use at your own risk — stability and compatibility with other mods are not guaranteed.** Logic bugs, vanilla tick-order differences, crashes, or world corruption may occur. Always back up your world before running it.

## Technical Notes
- `MAX_NEAR_CHUNKS = 1` is set by default to stress-test chunk borders (each chunk is its own region), not as an optimal configuration for normal play.
- Third-party mods are auto-blacklisted back to the Main thread by default (`ModAcl`); only `minecraft` runs on workers unless explicitly configured (e.g., `-Dmt_region.parallelMods=...` or `-Dmt_region.lockedMods=...`).
- Cross-border chunk interactions may be delayed by several ticks — zero-tick redstone, BUDs, quasi-connectivity, and update-order-sensitive farms may break.
- Region state is not persisted across save/load; restarting the server re-links chunks from scratch.
- Not stress-tested on heavy multiplayer servers or large modpacks; the `exp/tick-overhaul` branch has only passed unit tests and has not had long-term in-game burn-in.
- Quick kill switches if something breaks: `-Dmt_region.singleThread=true` (force sequential Main-thread ticking) or `-Dmt_region.sharedScheduler=false` (use per-dimension worker pools).

## Build & Test
```powershell
.\gradlew.bat compileJava compileTestJava
.\gradlew.bat runFeatureTests "-Dmt_region.maxNearChunks=32"
```

## License
Unlicense
