# FastSuite [![](http://cf.way2muchnoise.eu/fastsuite.svg)](https://www.curseforge.com/minecraft/mc-mods/fastsuite) [![](http://cf.way2muchnoise.eu/versions/fastsuite.svg)](https://www.curseforge.com/minecraft/mc-mods/fastsuite)

FastSuite improves the performance of Minecraft's recipe system by building an index of items to recipes that use those items, skipping the need to check recipes that will never match anyway.

By default, crafting, smelting, blasting and smoking recipes receive this behavior, though other recipe types can be opted-in via config file.

Mod-added types can be added to the known-safe lists by calling `FastSuite.registerSafeRecipeClass` and/or `FastSuite.registerSafeIngredientClass`.

## Minecraft 1.19.2

This branch is an unofficial backport of FastSuite 7.0.0 to Minecraft 1.19.2 and Forge 43.5.2 or newer. It requires Placebo 7 and replaces FastSuite 4.1.1.

* Recipes are looked up through the index on one thread. The parallel matching of 4.1.x and its config options are gone; leftover options in `config/fastsuite.cfg` are ignored.
* Classes are in the `shadows.fastsuite` package, like in 4.1.1, because the FastSuite integration of Polymorph depends on `shadows.fastsuite.AuxRecipeManager`.
* Forge's `DifferenceIngredient` and `IntersectionIngredient` are not indexed, because on 1.19.2 they don't list all items they accept. Recipes using them are still found, only without the speedup.

To build, run `./gradlew build` with JDK 17 or newer. The mod is `build/libs/FastSuite-1.19.2-<version>.jar`.

GitHub Actions builds every pull request. To release, change `version` in `gradle.properties` and add a section at the top of `changelog.md`: once that is on the default branch, the release is published automatically. The current version can also be released by hand from the Actions tab (Build and release, Run workflow).

To check the index against vanilla in your own pack, start a server with the environment variable `FASTSUITE_SERVER_START_TESTS=on` and look for `Recipe index correctness` in the log. This can take several minutes in large packs.

## Upstream benchmark (Minecraft 26.1.2)

Measured on **All the Mods 11** — 16,352 crafting recipes — averaged over 10,000 lookups:

**Matching every recipe** — what Polymorph and similar mods request on each crafting change:

| Crafting input    | FastSuite | Vanilla  | Speedup |
| ----------------- | --------: | -------: | ------: |
| Acacia planks     |    110 µs |   417 µs |    3.8× |
| Sticks            |    199 µs |   628 µs |    3.2× |
| Crafting table    |     96 µs |   316 µs |    3.3× |
| Black shulker box |    199 µs |   501 µs |    2.5× |
| No match          |    238 µs | 1,144 µs |    4.8× |

**Finding the first match** — vanilla's single-recipe lookup:

| Crafting input    | FastSuite | Vanilla | Speedup |
| ----------------- | --------: | ------: | ------: |
| Acacia planks     |    5.1 µs |  2.5 µs |    0.5× |
| Sticks            |    203 µs |  458 µs |    2.3× |
| Crafting table    |     34 µs |   87 µs |    2.5× |
| Black shulker box |     16 µs |   23 µs |    1.4× |
| No match          |    175 µs |  405 µs |    2.3× |
