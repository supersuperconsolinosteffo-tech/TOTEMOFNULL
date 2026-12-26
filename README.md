# TOTEMOFNULL

TotemOfNull is a Paper plugin concept that recreates the NULL army and Totem of Null from
Unstable SMP.

**Status: early, partial, and not yet compiled.** See [IMPLEMENTATION_REPORT.md](IMPLEMENTATION_REPORT.md)
for exactly what exists, what is verified, and what is missing. The army, Totem, combat and
construction systems are not yet operational.

## What exists

- Maven project (`pom.xml`) targeting Java 21 and Paper API 1.21.x (provided scope).
- Pure-Java core logic (no Bukkit dependency) for:
  - Ranks and username generation/validation (SOLDIER, GENERAL, COMMANDER, APEX).
  - FLOW armor trim specification per rank.
  - Enchantment limits and Thorns prohibition.
  - Bot state transition rules.
  - Thread-safe build task queue with atomic claims and retries.
- `config.yml` and `plugin.yml` drafted from the specification.

## Building

```
mvn clean verify
```

Requirements: JDK 21 and network access to Maven Central and the PaperMC repository.
The build has not been executed yet in this environment.

## Dependencies still to add

Citizens (essential), Sentinel, and FastAsyncWorldEdit/WorldEdit are required for the full design
but are not yet declared in `pom.xml` because their exact coordinates and repositories have not
been verified.

## Commands (planned)

`/null spawn|follow|guard|passive|regroup|build|killall|promote|give` — declared, not implemented.
