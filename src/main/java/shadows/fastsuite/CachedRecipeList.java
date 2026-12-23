package shadows.fastsuite;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import com.google.common.base.Stopwatch;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.crafting.CompoundIngredient;
import net.minecraftforge.common.crafting.PartialNBTIngredient;
import net.minecraftforge.common.crafting.StrictNBTIngredient;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * A per-type recipe index that narrows a lookup to the recipes that could plausibly match the input, rather than scanning every recipe of the type.
 * <p>
 * This significantly reduces the amount of work done during matching, especially when matching the entire recipe list (i.e. when Polymorph is in use).
 */
public class CachedRecipeList<C extends Container, T extends Recipe<C>> {

    static final Map<Class<?>, Boolean> recipeClassCache = Collections.synchronizedMap(new IdentityHashMap<>());
    static final Map<Class<?>, Boolean> ingredientClassCache = Collections.synchronizedMap(new IdentityHashMap<>());

    /** The recipes this index was built from. Mods may replace the recipe map at any time, see {@link #isValidFor}. */
    private final Map<ResourceLocation, T> source;
    private final int sourceSize;

    /** The value of {@link Ingredient#INVALIDATION_COUNTER} when this index was built. Once it changes, ingredients resolve their items again. */
    private final int invalidationCounter;

    /** Indexable recipes, filed under each item their pivot (most-selective) ingredient accepts. */
    private final Map<Item, List<IndexedRecipe<T>>> byPivotItem = new IdentityHashMap<>();

    /** Recipes that can't be statically indexed (special recipes, or unsafe class/ingredients); matched on every lookup. */
    private final List<IndexedRecipe<T>> alwaysCheck = new ArrayList<>();

    public CachedRecipeList(RecipeType<T> type, Map<ResourceLocation, T> recipes) {
        Stopwatch watch = Stopwatch.createStarted();
        this.source = recipes;
        this.sourceSize = recipes.size();
        this.invalidationCounter = Ingredient.INVALIDATION_COUNTER.get();
        int order = 0;
        for (Map.Entry<ResourceLocation, T> entry : recipes.entrySet()) {
            IndexedRecipe<T> indexed = new IndexedRecipe<>(Map.entry(entry.getKey(), entry.getValue()), order++);
            Set<Item> pivot = selectPivot(entry.getValue());
            if (pivot == null) {
                this.alwaysCheck.add(indexed);
            }
            else {
                pivot.forEach(item -> this.byPivotItem.computeIfAbsent(item, k -> new ArrayList<>()).add(indexed));
            }
        }
        watch.stop();
        FastSuite.LOGGER.info("Indexed recipes for {} in {}. {}/{} recipes are indexed, {} always-checked.",
            ForgeRegistries.RECIPE_TYPES.getKey(type), watch, recipes.size() - this.alwaysCheck.size(), recipes.size(), this.alwaysCheck.size());
    }

    /**
     * Checks if this index still reflects the given recipes. The {@link RecipeManager} on the client lives through reloads, and mods such as KubeJS replace the
     * recipe maps directly, so the index has to be validated on use.
     */
    boolean isValidFor(Map<ResourceLocation, T> recipes) {
        return this.source == recipes && this.sourceSize == recipes.size() && this.invalidationCounter == Ingredient.INVALIDATION_COUNTER.get();
    }

    /**
     * Returns the first recipe (and the key it is registered under) that matches the given input, in vanilla order.
     */
    public Optional<Map.Entry<ResourceLocation, T>> getRecipeFor(C inv, Level level) {
        return this.matching(inv, level).map(IndexedRecipe::entry).findFirst();
    }

    /**
     * Returns all recipes that match the given input, sorted by the description id of the result, as specified by {@link RecipeManager#getRecipesFor}.
     */
    public List<T> getRecipesFor(C inv, Level level) {
        return this.matching(inv, level)
            .map(IndexedRecipe::recipe)
            .sorted(Comparator.comparing(recipe -> recipe.getResultItem().getDescriptionId()))
            .collect(Collectors.toList());
    }

    /**
     * Returns a stream of all recipes that match the given input, in vanilla order.
     * <p>
     * The candidates are the join of any recipes whose pivot is one of the items in the input, plus {@link #alwaysCheck}.
     */
    private Stream<IndexedRecipe<T>> matching(C inv, Level level) {
        List<IndexedRecipe<T>> candidates = new ArrayList<>(this.gatherCandidates(inv));
        candidates.sort(Comparator.comparingInt(IndexedRecipe::order));
        return mergeByOrder(candidates, this.alwaysCheck).filter(indexed -> indexed.recipe().matches(inv, level));
    }

    /**
     * Lazily merges two sorted, disjoint recipe lists into one ordered stream, so {@code findFirst} can short-circuit without sorting (or even
     * matching) the rest of the always-check bucket.
     */
    private static <T> Stream<IndexedRecipe<T>> mergeByOrder(List<IndexedRecipe<T>> a, List<IndexedRecipe<T>> b) {
        Iterator<IndexedRecipe<T>> merged = new Iterator<>(){
            private int i = 0;
            private int j = 0;

            @Override
            public boolean hasNext() {
                return this.i < a.size() || this.j < b.size();
            }

            @Override
            public IndexedRecipe<T> next() {
                if (this.j == b.size() || (this.i < a.size() && a.get(this.i).order() <= b.get(this.j).order())) {
                    return a.get(this.i++);
                }
                return b.get(this.j++);
            }
        };

        long size = (long) a.size() + b.size();
        return StreamSupport.stream(Spliterators.spliterator(merged, size, Spliterator.ORDERED), false);
    }

    /**
     * Collects the (deduplicated) indexed recipes that could match the given input - those filed under any item present in the input.
     */
    private Set<IndexedRecipe<T>> gatherCandidates(C inv) {
        Set<IndexedRecipe<T>> candidates = new ReferenceOpenHashSet<>();
        int size = inv.getContainerSize();
        for (int i = 0; i < size; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            List<IndexedRecipe<T>> bucket = this.byPivotItem.get(stack.getItem());
            if (bucket != null) {
                candidates.addAll(bucket);
            }
        }
        return candidates;
    }

    /**
     * Selects a pivot for a given recipe, and returns the items it accepts. The pivot is only selectable if the recipe is "safe" (vanilla class, safe
     * ingredients, not special).
     */
    private static Set<Item> selectPivot(Recipe<?> recipe) {
        if (!isSafeRecipeClass(recipe.getClass()) || recipe.isSpecial()) {
            return null;
        }

        Set<Item> pivot = null;
        for (Ingredient ingredient : recipe.getIngredients()) {
            if (ingredient.isEmpty()) {
                continue; // empty slot of a shaped recipe
            }
            if (!isSafeIngredient(ingredient)) {
                return null;
            }
            Set<Item> items = getAcceptedItems(ingredient);
            if (items.isEmpty() || items.contains(Items.AIR)) {
                return null; // can't file an ingredient that accepts nothing, or that is matched by an empty slot
            }
            if (pivot == null || items.size() < pivot.size()) {
                pivot = items;
            }
        }
        return pivot; // null when the recipe has no ingredients
    }

    private static Set<Item> getAcceptedItems(Ingredient ingredient) {
        // Ingredient#getItems may return items that were resolved before the last invalidation. This call makes the ingredient (and its children) resolve them again.
        ingredient.getStackingIds();
        Set<Item> items = new ReferenceOpenHashSet<>();
        for (ItemStack stack : ingredient.getItems()) {
            items.add(stack.getItem());
        }
        return items;
    }

    /**
     * Checks if a recipe class is safe to index. All vanilla recipe classes are safe.
     */
    private static boolean isSafeRecipeClass(Class<?> clz) {
        return recipeClassCache.computeIfAbsent(clz, c -> c.getName().startsWith("net.minecraft.world.item.crafting."));
    }

    /**
     * Checks if an Ingredient is safe to index, meaning that {@link Ingredient#getItems()} contains every item that it accepts.
     * <p>
     * Of the Forge ingredients, this is not the case for the difference and intersection ingredients. They drop items from the list based on the NBT of the
     * displayed stack, but may accept the same item with another NBT.
     */
    private static boolean isSafeIngredient(Ingredient ingredient) {
        if (ingredient.isVanilla()) {
            return true;
        }
        if (ingredient.getClass() == CompoundIngredient.class) {
            return ((CompoundIngredient) ingredient).getChildren().stream().allMatch(CachedRecipeList::isSafeIngredient);
        }
        return ingredientClassCache.computeIfAbsent(ingredient.getClass(), clz -> clz == StrictNBTIngredient.class || clz == PartialNBTIngredient.class);
    }

    /**
     * @param entry The key and the recipe, as found in the recipe map.
     * @param order The position in the recipe map. The first matching recipe wins, so this order has to be preserved in the results.
     */
    private record IndexedRecipe<T>(Map.Entry<ResourceLocation, T> entry, int order) {

        T recipe() {
            return this.entry.getValue();
        }

    }

}
