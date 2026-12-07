package com.example.zombieapocalypse.world;

import com.example.zombieapocalypse.ZombieApocalypseMod;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;

import java.lang.reflect.Method;

/**
 * Genera vehículos MTS como entidades reales cuando se carga una sección de carretera.
 * La integración es reflectiva para que Zombie Apocalypse no dependa de MTS al compilar
 * ni falle al iniciar cuando Immersive Vehicles no está instalado.
 */
@Mod.EventBusSubscriber(modid = ZombieApocalypseMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class MtsVehicleSpawner {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String SPAWNED_TAG = "zombieapocalypse_mts_vehicle_checked";
    private static final String MTS_NAMESPACE = "mts";
    private static final String PACK_PREFIX = "unucivil.";

    // Modelos confirmados dentro de UNU Civilian Pack 1.20.1.
    // Las generaciones antiguas tienen más peso; las modernas son poco frecuentes.
    private static final String[][] VEHICLES_BY_RARITY = {
            {
                    "unucivil_vehicle_unu_mammoth_sedan",
                    "unucivil_vehicle_unu_mastodon_sedan",
                    "unucivil_vehicle_unu_mastodon_pickup",
                    "unucivil_vehicle_unu_mastodon_van",
                    "unucivil_vehicle_unu_mastodon_coupe",
                    "unucivil_vehicle_unu_mammoth_phaeton"
            },
            {"unucivil_vehicle_unu_diplomat_sedan", "unucivil_vehicle_unu_diplomat_cabriolet"},
            {"unucivil_vehicle_unu_mariner_sedan", "unucivil_vehicle_unu_mariner_wagon"},
            {"unucivil_vehicle_unu_steed_pickup", "unucivil_vehicle_unu_steed_van"},
            {"unucivil_vehicle_unu_550_sedan", "unucivil_vehicle_unu_650_sedan", "unucivil_vehicle_unu_650_wagon"},
            {"unucivil_vehicle_unu_baron_sedan", "unucivil_vehicle_unu_baron_wagon"},
            {"unucivil_vehicle_unu_contractor_suv", "unucivil_vehicle_unu_broker_wagon"},
            {"unucivil_vehicle_unu_banker_sedan", "unucivil_vehicle_unu_banker_limo"}
    };

    private MtsVehicleSpawner() {}

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        if (!ModList.get().isLoaded("mts")) return;
        if (!(event.getChunk() instanceof LevelChunk chunk)) return;
        if (chunk.getPersistentData().getBoolean(SPAWNED_TAG)) return;

        // Se marca el chunk incluso si no cae un vehículo: así no se repite el sorteo al recargar.
        chunk.getPersistentData().putBoolean(SPAWNED_TAG, true);
        trySpawnForChunk(level, chunk);
    }

    private static void trySpawnForChunk(ServerLevel level, LevelChunk chunk) {
        ChunkPos loaded = chunk.getPos();
        int minCellX = Math.floorDiv(loaded.getMinBlockX(), 40) - 1;
        int maxCellX = Math.floorDiv(loaded.getMaxBlockX(), 40) + 1;
        int minCellZ = Math.floorDiv(loaded.getMinBlockZ(), 40) - 1;
        int maxCellZ = Math.floorDiv(loaded.getMaxBlockZ(), 40) + 1;

        for (int cellX = minCellX; cellX <= maxCellX; cellX++) {
            for (int cellZ = minCellZ; cellZ <= maxCellZ; cellZ++) {
                int baseX = cellX * 40;
                int baseZ = cellZ * 40;
                int horizontal = hash(cellX, cellZ, 31);
                int vertical = hash(cellX, cellZ, 32);

                // Una oportunidad aproximada de 1/8 por manzana en la calle horizontal.
                if ((horizontal & 7) == 0) {
                    int localX = 8 + ((horizontal >>> 2) % 24) + 2;
                    int localZ = 1 + ((horizontal >>> 8) & 1) * 2 + 1;
                    spawnIfInChunk(level, chunk, baseX + localX, baseZ + localZ, 0F, horizontal);
                }

                // Una oportunidad aproximada de 1/16 por manzana en la calle vertical.
                if ((vertical & 15) == 0) {
                    int localX = 1 + ((vertical >>> 8) & 1) * 2 + 1;
                    int localZ = 8 + ((vertical >>> 2) % 24) + 2;
                    spawnIfInChunk(level, chunk, baseX + localX, baseZ + localZ, 90F, vertical);
                }
            }
        }
    }

    private static void spawnIfInChunk(ServerLevel level, LevelChunk chunk, int x, int z, float yaw, int seed) {
        if (Math.floorDiv(x, 16) != chunk.getPos().x || Math.floorDiv(z, 16) != chunk.getPos().z) return;
        net.minecraft.core.BlockPos roadPos = new net.minecraft.core.BlockPos(x, CityBuilder.GROUND_Y, z);
        if (!level.getBlockState(roadPos).isSolidRender(level, roadPos)) return;
        if (!level.getBlockState(new net.minecraft.core.BlockPos(x, CityBuilder.GROUND_Y + 1, z)).isAir()) return;
        if (!level.getBlockState(new net.minecraft.core.BlockPos(x, CityBuilder.GROUND_Y + 2, z)).isAir()) return;

        VehicleChoice vehicleChoice = chooseVehicle(seed);
        if (vehicleChoice.item == Items.AIR) return;

        try {
            FakePlayer fakePlayer = FakePlayerFactory.getMinecraft(level);
            fakePlayer.setPos(x + 0.5D, CityBuilder.GROUND_Y + 1D, z + 0.5D);
            fakePlayer.setYRot(yaw);
            fakePlayer.setXRot(0F);
            fakePlayer.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(vehicleChoice.item));

            // La condición se aplica durante el evento de creación de la entidad MTS.
            MtsVehicleCondition.beginVehicleSpawn(vehicleChoice.rarityTier);
            Class<?> wrapperWorldClass = Class.forName("mcinterface1201.WrapperWorld");
            Class<?> wrapperPlayerClass = Class.forName("mcinterface1201.WrapperPlayer");
            Class<?> pointClass = Class.forName("minecrafttransportsimulator.baseclasses.Point3D");
            Class<?> axisClass = Class.forName("minecrafttransportsimulator.blocks.components.ABlockBase$Axis");

            Object wrapperWorld = wrapperWorldClass.getMethod("getWrapperFor", net.minecraft.world.level.Level.class).invoke(null, level);
            Object wrapperPlayer = wrapperPlayerClass.getMethod("getWrapperFor", net.minecraft.world.entity.player.Player.class).invoke(null, fakePlayer);
            Object mtsItem = wrapperPlayerClass.getMethod("getHeldItem").invoke(wrapperPlayer);
            Object point = pointClass.getConstructor(double.class, double.class, double.class)
                    .newInstance(x, CityBuilder.GROUND_Y, z);
            @SuppressWarnings({"unchecked", "rawtypes"})
            Object upAxis = Enum.valueOf((Class<? extends Enum>) axisClass.asSubclass(Enum.class), "UP");

            Method placeVehicle = mtsItem.getClass().getMethod("onBlockClicked",
                    Class.forName("minecrafttransportsimulator.mcinterface.AWrapperWorld"),
                    Class.forName("minecrafttransportsimulator.mcinterface.IWrapperPlayer"),
                    pointClass, axisClass);
            placeVehicle.invoke(mtsItem, wrapperWorld, wrapperPlayer, point, upAxis);
            fakePlayer.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        } catch (ReflectiveOperationException | LinkageError exception) {
            LOGGER.warn("No se pudo generar un vehículo de Immersive Vehicles en {},{}: {}",
                    x, z, exception.getClass().getSimpleName());
        } finally {
            MtsVehicleCondition.endVehicleSpawn();
        }
    }

    private static VehicleChoice chooseVehicle(int seed) {
        int roll = Math.floorMod(seed >>> 16, 1000);
        int generation;
        if (roll < 650) generation = 0;
        else if (roll < 790) generation = 1;
        else if (roll < 875) generation = 2;
        else if (roll < 930) generation = 3;
        else if (roll < 970) generation = 4;
        else if (roll < 988) generation = 5;
        else if (roll < 997) generation = 6;
        else generation = 7;

        String[] choices = VEHICLES_BY_RARITY[generation];
        int start = Math.floorMod(seed, choices.length);
        for (int i = 0; i < choices.length; i++) {
            String id = choices[(start + i) % choices.length];
            Item item = BuiltInRegistries.ITEM.get(new ResourceLocation(MTS_NAMESPACE, PACK_PREFIX + id));
            if (item != Items.AIR) return new VehicleChoice(item, generation);
        }
        // Si falta un modelo de una generación rara, se busca uno de una generación antigua.
        for (String id : VEHICLES_BY_RARITY[0]) {
            Item item = BuiltInRegistries.ITEM.get(new ResourceLocation(MTS_NAMESPACE, PACK_PREFIX + id));
            if (item != Items.AIR) return new VehicleChoice(item, 0);
        }
        return new VehicleChoice(Items.AIR, 0);
    }

    private static final class VehicleChoice {
        private final Item item;
        private final int rarityTier;

        private VehicleChoice(Item item, int rarityTier) {
            this.item = item;
            this.rarityTier = rarityTier;
        }
    }

    private static int hash(int a, int b, int c) {
        int h = a * 374761393 + b * 668265263 + c * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        return (h ^ (h >>> 16)) & 0x7fffffff;
    }
}
