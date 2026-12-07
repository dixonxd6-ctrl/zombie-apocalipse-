package com.example.zombieapocalypse.world;

import com.example.zombieapocalypse.ZombieApocalypseMod;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** Applies persistent wreck condition to newly spawned Immersive Vehicles vehicles.
 * Uses reflection so MTS remains an optional dependency.
 */
@Mod.EventBusSubscriber(modid = ZombieApocalypseMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class MtsVehicleCondition {
    private static final String CONDITION_TAG = "zombieapocalypse_vehicle_condition_applied";
    private static final String CONDITION_NAME = "zombieapocalypse_vehicle_condition";
    private static final ThreadLocal<Integer> PENDING_RARITY = new ThreadLocal<>();

    private MtsVehicleCondition() {}

    /** Called by the spawner immediately before MTS creates the vehicle entity. */
    public static void beginVehicleSpawn(int rarityTier) {
        PENDING_RARITY.set(Math.max(0, Math.min(7, rarityTier)));
    }

    /** Always clear the temporary spawn context, including when MTS throws an exception. */
    public static void endVehicleSpawn() {
        PENDING_RARITY.remove();
    }

    @SubscribeEvent
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel)) return;
        if (!ModList.get().isLoaded("mts")) return;
        Entity entity = event.getEntity();
        if (!entity.getClass().getName().equals("minecrafttransportsimulator.entities.instances.EntityVehicleF_Physics")) return;

        CompoundTag data = entity.getPersistentData();
        if (data.getBoolean(CONDITION_TAG)) return;
        data.putBoolean(CONDITION_TAG, true);

        Random random = new Random(entity.getUUID().getMostSignificantBits() ^ entity.getUUID().getLeastSignificantBits());
        Integer rarityTier = PENDING_RARITY.get();
        String condition = chooseCondition(random, rarityTier == null ? 0 : rarityTier);
        data.putString(CONDITION_NAME, condition);

        try {
            applyMissingParts(entity, condition, random);
        } catch (ReflectiveOperationException | RuntimeException exception) {
            // The vehicle remains usable if an MTS version changes its internal part API.
        }
    }


    /**
     * Better and rarer vehicle generations have a much higher chance to remain complete.
     * The values are cumulative percentages for wrecked/damaged/worn/good/pristine.
     */
    private static String chooseCondition(Random random, int rarityTier) {
        int roll = random.nextInt(100);
        switch (rarityTier) {
            case 1:
                return roll < 60 ? "wrecked" : roll < 90 ? "damaged" : roll < 99 ? "worn" : "good";
            case 2:
                return roll < 45 ? "wrecked" : roll < 80 ? "damaged" : roll < 95 ? "worn" : roll < 99 ? "good" : "pristine";
            case 3:
                return roll < 30 ? "wrecked" : roll < 65 ? "damaged" : roll < 87 ? "worn" : roll < 97 ? "good" : "pristine";
            case 4:
                return roll < 20 ? "wrecked" : roll < 50 ? "damaged" : roll < 80 ? "worn" : roll < 95 ? "good" : "pristine";
            case 5:
                return roll < 10 ? "wrecked" : roll < 35 ? "damaged" : roll < 70 ? "worn" : roll < 90 ? "good" : "pristine";
            case 6:
                return roll < 5 ? "wrecked" : roll < 20 ? "damaged" : roll < 50 ? "worn" : roll < 80 ? "good" : "pristine";
            case 7:
                return roll < 2 ? "wrecked" : roll < 10 ? "damaged" : roll < 30 ? "worn" : roll < 65 ? "good" : "pristine";
            default:
                return roll < 70 ? "wrecked" : roll < 95 ? "damaged" : "worn";
        }
    }

    private static void applyMissingParts(Entity entity, String condition, Random random)
            throws ReflectiveOperationException {
        Field partsField = findField(entity.getClass(), "parts");
        if (partsField == null) return;
        partsField.setAccessible(true);
        Object value = partsField.get(entity);
        if (!(value instanceof List<?>)) return;

        List<Object> parts = new ArrayList<>((List<?>) value);
        List<Object> wheels = new ArrayList<>();
        List<Object> engines = new ArrayList<>();
        for (Object part : parts) {
            String name = part.getClass().getSimpleName();
            if (name.equals("PartGroundDevice")) wheels.add(part);
            else if (name.equals("PartEngine")) engines.add(part);
        }
        Collections.shuffle(wheels, random);
        Collections.shuffle(engines, random);

        int wheelsToRemove = 0;
        boolean removeEngine = false;
        if (condition.equals("wrecked")) {
            wheelsToRemove = Math.min(wheels.size(), 1 + random.nextInt(2));
            removeEngine = !engines.isEmpty() && random.nextInt(100) < 65;
        } else if (condition.equals("damaged")) {
            wheelsToRemove = !wheels.isEmpty() && random.nextInt(100) < 45 ? 1 : 0;
            removeEngine = !engines.isEmpty() && random.nextInt(100) < 12;
        } else if (condition.equals("worn")) {
            wheelsToRemove = !wheels.isEmpty() && random.nextInt(100) < 8 ? 1 : 0;
        }

        Method removePart = findMethod(entity.getClass(), "removePart", 3);
        if (removePart == null) return;
        removePart.setAccessible(true);
        for (int i = 0; i < wheelsToRemove; i++) {
            removePart.invoke(entity, wheels.get(i), false, false);
        }
        if (removeEngine) removePart.invoke(entity, engines.get(0), false, false);
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try { return current.getField(name); }
            catch (NoSuchFieldException ignored) { }
        }
        return null;
    }

    private static Method findMethod(Class<?> type, String name, int parameterCount) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Method method : current.getMethods()) {
                if (method.getName().equals(name) && method.getParameterCount() == parameterCount) return method;
            }
        }
        return null;
    }
}
