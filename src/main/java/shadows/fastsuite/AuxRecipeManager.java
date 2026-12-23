package shadows.fastsuite;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.crafting.conditions.ICondition;
import shadows.fastsuite.mixin.RecipeManagerMixin;

/**
 * A {@link RecipeManager} that answers lookups for the recipe types in {@link FastSuite#indexedTypes} from a {@link CachedRecipeList}.
 * <p>
 * The name, package and overridden methods of this class are relied on by Polymorph, which has a mixin that targets
 * {@link #getRecipeFor(RecipeType, Container, Level)}. Do not move or rename it.
 */
public class AuxRecipeManager extends RecipeManager {

    private final Map<RecipeType<?>, CachedRecipeList<?, ?>> cachedLists = new ConcurrentHashMap<>();

    @Deprecated
    public AuxRecipeManager() {
        super();
    }

    public AuxRecipeManager(ICondition.IContext context) {
        super(context);
    }

    @Override
    public <C extends Container, T extends Recipe<C>> Optional<T> getRecipeFor(RecipeType<T> type, C inv, Level level) {
        CachedRecipeList<C, T> list = this.getIndexFor(type, inv);
        if (list == null) {
            return super.getRecipeFor(type, inv, level);
        }
        return list.getRecipeFor(inv, level).map(Map.Entry::getValue);
    }

    @Override
    public <C extends Container, T extends Recipe<C>> List<T> getRecipesFor(RecipeType<T> type, C inv, Level level) {
        CachedRecipeList<C, T> list = this.getIndexFor(type, inv);
        if (list == null) {
            return super.getRecipesFor(type, inv, level);
        }
        return list.getRecipesFor(inv, level);
    }

    /**
     * Returns the index that should be used to answer a lookup, building it if necessary, or null if the lookup should be left to vanilla.
     * <p>
     * The overload of {@code getRecipeFor} that accepts the last recipe is not overridden, because Polymorph injects into the implementation in
     * {@link RecipeManager}. It is handled by {@link RecipeManagerMixin} instead.
     */
    @Nullable
    @SuppressWarnings("unchecked")
    public <C extends Container, T extends Recipe<C>> CachedRecipeList<C, T> getIndexFor(RecipeType<T> type, @Nullable C inv) {
        if (!FastSuite.indexedTypes.contains(type) || inv == null || inv.isEmpty()) {
            return null; // only whitelisted recipe types are indexed; everything else (and empty inputs) falls through to vanilla
        }

        Map<ResourceLocation, T> recipes = this.byType(type);
        CachedRecipeList<C, T> list = (CachedRecipeList<C, T>) this.cachedLists.get(type);
        if (list == null || !list.isValidFor(recipes)) {
            synchronized (this.cachedLists) {
                list = (CachedRecipeList<C, T>) this.cachedLists.get(type);
                if (list == null || !list.isValidFor(recipes)) {
                    list = new CachedRecipeList<>(type, recipes);
                    this.cachedLists.put(type, list);
                }
            }
        }
        return list;
    }

    @SuppressWarnings("unchecked")
    <C extends Container, T extends Recipe<C>> Map<ResourceLocation, T> byType(RecipeType<T> type) {
        return (Map<ResourceLocation, T>) this.recipes.getOrDefault(type, Collections.emptyMap());
    }

}
