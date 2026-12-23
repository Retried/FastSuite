package shadows.fastsuite;

import java.util.HashSet;
import java.util.Set;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.ForgeRegistries;
import shadows.placebo.config.Configuration;

@Mod(FastSuite.MODID)
public class FastSuite {

    public static final String MODID = "fastsuite";
    public static final Logger LOGGER = LogManager.getLogger(MODID);
    public static final boolean ENABLE_SERVER_START_TESTS = "on".equalsIgnoreCase(System.getenv("FASTSUITE_SERVER_START_TESTS"));

    public static Set<RecipeType<?>> indexedTypes = new HashSet<>();

    public FastSuite() {
        FMLJavaModLoadingContext.get().getModEventBus().register(this);
        if (ENABLE_SERVER_START_TESTS) {
            MinecraftForge.EVENT_BUS.addListener(FastSuiteTests::test);
        }
    }

    @SubscribeEvent
    public void setup(FMLCommonSetupEvent e) {
        Configuration cfg = new Configuration(MODID);
        cfg.setTitle("FastSuite Configuration");
        String[] types = cfg.getStringList("Indexed Recipe Types", "general", new String[] { "minecraft:crafting", "minecraft:smelting", "minecraft:blasting", "minecraft:smoking" },
            "A whitelist of recipe types that FastSuite will index and accelerate. Add a recipe type here (e.g. minecraft:smelting) to optimize its lookups.");
        for (String s : types) {
            ResourceLocation id = ResourceLocation.tryParse(s);
            if (id == null) {
                LOGGER.error("Invalid recipe type name {} in the Indexed Recipe Types config will be ignored.", s);
            }
            else if (!ForgeRegistries.RECIPE_TYPES.containsKey(id)) {
                LOGGER.error("Unknown recipe type {} in the Indexed Recipe Types config will be ignored.", s);
            }
            else {
                indexedTypes.add(ForgeRegistries.RECIPE_TYPES.getValue(id));
            }
        }

        if (cfg.hasChanged()) cfg.save();
    }

    /**
     * Marks a recipe class as safe to index. A recipe may only be indexed if it never matches an input that is missing one of its (non-empty)
     * {@link net.minecraft.world.item.crafting.Recipe#getIngredients() ingredients}.
     */
    public static void registerSafeRecipeClass(Class<?> clazz) {
        CachedRecipeList.recipeClassCache.put(clazz, true);
    }

    /**
     * Marks an ingredient class as safe to index. An ingredient may only be indexed if {@link Ingredient#getItems()} contains every item that it accepts.
     */
    public static void registerSafeIngredientClass(Class<?> clazz) {
        CachedRecipeList.ingredientClassCache.put(clazz, true);
    }

}
