package shadows.fastsuite;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.logging.log4j.Logger;

import com.mojang.datafixers.util.Pair;

import net.minecraft.core.NonNullList;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.crafting.IShapedRecipe;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * Debug/benchmark harness for the recipe index. Registered as a {@link ServerStartedEvent} listener only when
 * {@link FastSuite#ENABLE_SERVER_START_TESTS} is enabled.
 * It verifies the index agrees with vanilla on every lookup, then benchmarks the match-all and short-circuit paths against a full vanilla scan.
 */
public class FastSuiteTests {

    private static final Logger LOGGER = FastSuite.LOGGER;

    public static void test(ServerStartedEvent e) {
        AuxRecipeManager mgr = (AuxRecipeManager) e.getServer().getRecipeManager();
        Level world = e.getServer().getLevel(Level.OVERWORLD);

        LOGGER.info("FastSuite Debug Recipe Counts:");
        for (RecipeType<?> type : ForgeRegistries.RECIPE_TYPES) {
            LOGGER.info("{}: {}", ForgeRegistries.RECIPE_TYPES.getKey(type), mgr.recipes.getOrDefault(type, Map.of()).size());
        }

        CraftingContainer inv = grid(2, 2);
        inv.setItem(0, new ItemStack(Items.ACACIA_LOG));

        CraftingContainer inv2 = grid(2, 2);
        inv2.setItem(0, new ItemStack(Items.BIRCH_PLANKS));
        inv2.setItem(2, new ItemStack(Items.BIRCH_PLANKS));

        CraftingContainer inv3 = grid(2, 2);
        for (int i = 0; i < 4; i++)
            inv3.setItem(i, new ItemStack(Items.OAK_PLANKS));

        CraftingContainer inv4 = grid(2, 2);
        inv4.setItem(0, new ItemStack(Items.SHULKER_BOX));
        inv4.setItem(3, new ItemStack(Items.BLACK_DYE));

        CraftingContainer inv5 = grid(3, 3);
        inv5.setItem(0, new ItemStack(Items.STICK));
        inv5.setItem(1, new ItemStack(Items.STICKY_PISTON));
        inv5.setItem(2, new ItemStack(Items.ACACIA_FENCE));
        inv5.setItem(3, new ItemStack(Items.ACACIA_LEAVES));
        inv5.setItem(4, new ItemStack(Items.APPLE));
        inv5.setItem(5, new ItemStack(Items.BEEHIVE));
        inv5.setItem(6, new ItemStack(Items.BEE_NEST));
        inv5.setItem(7, new ItemStack(Items.BLACK_DYE));
        inv5.setItem(8, new ItemStack(Items.SHULKER_BOX));

        CraftingContainer[] inputs = { inv, inv2, inv3, inv4, inv5 };
        String[] names = { "acacia planks", "sticks", "crafting table", "black shulker box", "failed match" };

        // Correctness gate: the index must return exactly the same results as a full vanilla scan, for every input.
        LOGGER.info("Verifying recipe index against vanilla...");
        Results fixed = new Results("fixed crafting inputs");
        for (int i = 0; i < names.length; i++) {
            verify(mgr, RecipeType.CRAFTING, world, inputs[i], names[i], fixed);
        }
        fixed.log();

        Results random = new Results("random crafting inputs");
        RandomSource rng = RandomSource.create(0xF457_5009L);
        for (int n = 0; n < 1000; n++) {
            verify(mgr, RecipeType.CRAFTING, world, randomInput(rng), "random#" + n, random);
        }
        random.log();

        // Random inputs rarely match anything, so also craft every known recipe, using a random option of each ingredient.
        Results crafting = new Results("inputs derived from crafting recipes");
        for (CraftingRecipe recipe : mgr.byType(RecipeType.CRAFTING).values()) {
            CraftingContainer input = inputFor(recipe, rng);
            if (input != null) {
                verify(mgr, RecipeType.CRAFTING, world, input, recipe.getId().toString(), crafting);
            }
        }
        crafting.log();

        verifyCooking(mgr, RecipeType.SMELTING, world);
        verifyCooking(mgr, RecipeType.BLASTING, world);
        verifyCooking(mgr, RecipeType.SMOKING, world);

        // Timing: match-all (the workload Polymorph forces on every grid change) and short-circuit findFirst (the singular lookup non-Polymorph packs use).
        for (int i = 0; i < names.length; i++) {
            CraftingContainer input = inputs[i];
            time("[Indexed] match all recipes for " + names[i], () -> mgr.getRecipesFor(RecipeType.CRAFTING, input, world));
            time("[Vanilla] match all recipes for " + names[i], () -> vanillaAll(mgr, RecipeType.CRAFTING, input, world));
            time("[Indexed] find the first recipe for " + names[i], () -> mgr.getRecipeFor(RecipeType.CRAFTING, input, world));
            time("[Vanilla] find the first recipe for " + names[i], () -> vanillaFirst(mgr, RecipeType.CRAFTING, input, world));
        }
    }

    /** Copy of the vanilla code path of getRecipesFor. */
    private static <C extends Container, T extends Recipe<C>> List<T> vanillaAll(AuxRecipeManager mgr, RecipeType<T> type, C input, Level level) {
        return sorted(vanillaMatches(mgr, type, input, level));
    }

    private static <T extends Recipe<?>> List<T> sorted(Stream<Map.Entry<ResourceLocation, T>> matches) {
        return matches.map(Map.Entry::getValue)
            .sorted(Comparator.comparing(recipe -> recipe.getResultItem().getDescriptionId()))
            .collect(Collectors.toList());
    }

    /** Copy of the vanilla code path of getRecipeFor. */
    private static <C extends Container, T extends Recipe<C>> Optional<Map.Entry<ResourceLocation, T>> vanillaFirst(AuxRecipeManager mgr, RecipeType<T> type, C input, Level level) {
        return vanillaMatches(mgr, type, input, level).findFirst();
    }

    private static <C extends Container, T extends Recipe<C>> Stream<Map.Entry<ResourceLocation, T>> vanillaMatches(AuxRecipeManager mgr, RecipeType<T> type, C input, Level level) {
        return mgr.byType(type).entrySet().stream().filter(entry -> entry.getValue().matches(input, level));
    }

    /**
     * Checks that all three lookup methods agree with a full vanilla scan, including the order of the results.
     */
    private static <C extends Container, T extends Recipe<C>> void verify(AuxRecipeManager mgr, RecipeType<T> type, Level level, C input, String name, Results results) {
        // Only scan once, as a scan can take over 10 ms in large packs.
        List<Map.Entry<ResourceLocation, T>> matches = vanillaMatches(mgr, type, input, level).toList();
        List<T> vanillaAll = sorted(matches.stream());
        Optional<Map.Entry<ResourceLocation, T>> vanillaFirst = matches.stream().findFirst();

        List<T> indexedAll = mgr.getRecipesFor(type, input, level);
        Optional<T> indexedFirst = mgr.getRecipeFor(type, input, level);
        Optional<Pair<ResourceLocation, T>> indexedPair = mgr.getRecipeFor(type, input, level, null);

        boolean allOk = indexedAll.equals(vanillaAll);
        boolean firstOk = indexedFirst.equals(vanillaFirst.map(Map.Entry::getValue));
        boolean pairOk = indexedPair.equals(vanillaFirst.map(entry -> Pair.of(entry.getKey(), entry.getValue())));

        results.total++;
        if (!vanillaAll.isEmpty()) {
            results.withMatches++;
        }
        if (!allOk || !firstOk || !pairOk) {
            results.mismatches++;
            LOGGER.error("Index MISMATCH for {}: allEqual={}, firstEqual={}, pairEqual={}, indexed={}, vanilla={}", name, allOk, firstOk, pairOk,
                indexedAll.stream().map(Recipe::getId).toList(), vanillaAll.stream().map(Recipe::getId).toList());
        }
    }

    /** Looks up the cooking recipe of every item in the game. */
    private static <T extends AbstractCookingRecipe> void verifyCooking(AuxRecipeManager mgr, RecipeType<T> type, Level level) {
        Results results = new Results("inputs for " + type);
        for (Item item : ForgeRegistries.ITEMS) {
            verify(mgr, type, level, new SimpleContainer(new ItemStack(item), ItemStack.EMPTY, ItemStack.EMPTY), type + " of " + item, results);
        }
        results.log();
    }

    private static CraftingContainer randomInput(RandomSource rng) {
        List<Item> items = List.copyOf(ForgeRegistries.ITEMS.getValues());
        CraftingContainer c = grid(3, 3);
        for (int i = 0; i < 9; i++) {
            if (rng.nextBoolean()) {
                c.setItem(i, new ItemStack(items.get(rng.nextInt(items.size()))));
            }
        }
        return c;
    }

    /** Lays out the ingredients of a recipe in a crafting grid, or returns null if the recipe does not list its ingredients. */
    private static CraftingContainer inputFor(CraftingRecipe recipe, RandomSource rng) {
        NonNullList<Ingredient> ingredients = recipe.getIngredients();
        int width = recipe instanceof IShapedRecipe<?> shaped ? shaped.getRecipeWidth() : 3;
        int size = Math.max(3, Math.max(width, (ingredients.size() + width - 1) / width));
        CraftingContainer c = grid(size, size);
        for (int i = 0; i < ingredients.size(); i++) {
            ItemStack[] options = ingredients.get(i).getItems();
            if (options.length > 0) {
                c.setItem(i / width * size + i % width, options[rng.nextInt(options.length)].copy());
            }
        }
        return c.isEmpty() ? null : c;
    }

    private static void time(String description, Supplier<?> lookup) {
        int iterations = 1000;
        for (int i = 0; i < iterations; i++) {
            lookup.get(); // warmup
        }
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            lookup.get();
        }
        LOGGER.info("Took an average of {} ns: {}", (System.nanoTime() - start) / iterations, description);
    }

    private static CraftingContainer grid(int width, int height) {
        return new CraftingContainer(new TestMenu(), width, height);
    }

    private static class Results {

        private final String name;
        private int total, withMatches, mismatches;

        private Results(String name) {
            this.name = name;
        }

        private void log() {
            LOGGER.info("Recipe index correctness, {}: {} ({}/{} agree with vanilla, {} of them match a recipe).",
                this.name, this.mismatches == 0 ? "PASS" : "FAIL", this.total - this.mismatches, this.total, this.withMatches);
        }

    }

    private static class TestMenu extends AbstractContainerMenu {

        protected TestMenu() {
            super(null, -1);
        }

        @Override
        public ItemStack quickMoveStack(Player pPlayer, int pIndex) {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean stillValid(Player pPlayer) {
            return true;
        }

    }

}
