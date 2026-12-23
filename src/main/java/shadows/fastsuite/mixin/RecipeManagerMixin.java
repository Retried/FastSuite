package shadows.fastsuite.mixin;

import java.util.Optional;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.mojang.datafixers.util.Pair;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import shadows.fastsuite.AuxRecipeManager;
import shadows.fastsuite.CachedRecipeList;

/**
 * Replaces the recipe scan of {@link RecipeManager#getRecipeFor(RecipeType, Container, Level, ResourceLocation)}, which is used by furnaces.
 * <p>
 * The low priority makes this run before the recipe cache of Recipe Essentials (priority 50), which would otherwise do a scan of its own.
 */
@Mixin(value = RecipeManager.class, priority = 40)
public class RecipeManagerMixin {

    @Inject(method = "getRecipeFor(Lnet/minecraft/world/item/crafting/RecipeType;Lnet/minecraft/world/Container;Lnet/minecraft/world/level/Level;Lnet/minecraft/resources/ResourceLocation;)Ljava/util/Optional;",
        at = @At(value = "INVOKE", target = "Ljava/util/Map;entrySet()Ljava/util/Set;", remap = false), cancellable = true, require = 1)
    private <C extends Container, T extends Recipe<C>> void fastsuite$indexedGetRecipeFor(RecipeType<T> type, C inv, Level level, ResourceLocation lastRecipe, CallbackInfoReturnable<Optional<Pair<ResourceLocation, T>>> cir) {
        if ((Object) this instanceof AuxRecipeManager manager) {
            CachedRecipeList<C, T> list = manager.getIndexFor(type, inv);
            if (list != null) {
                cir.setReturnValue(list.getRecipeFor(inv, level).map(entry -> Pair.of(entry.getKey(), entry.getValue())));
            }
        }
    }

}
