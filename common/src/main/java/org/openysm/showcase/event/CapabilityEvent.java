package org.openysm.showcase.event;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.AuthModelsCapability;
import org.openysm.showcase.capability.ModelInfoCapability;
import org.openysm.showcase.capability.ProjectileModelCapability;
import org.openysm.showcase.capability.StarModelsCapability;
import org.openysm.showcase.capability.VehicleModelCapability;
import org.openysm.showcase.config.ServerConfig;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.S2CSetModelAndTexturePacket;
import org.openysm.showcase.network.message.S2CSyncAuthModelsPacket;
import org.openysm.showcase.network.message.S2CSyncProjectileModelPacket;
import org.openysm.showcase.network.message.S2CSyncStarModelsPacket;
import org.openysm.showcase.network.message.S2CSyncVehicleModelPacket;
import org.openysm.showcase.internal.api.capability.CapabilityLifecycle;
import org.openysm.showcase.internal.compat.touhoulittlemaid.TouhouMaidCompat;
import dev.architectury.event.EventResult;
import dev.architectury.event.events.common.EntityEvent;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;

public final class CapabilityEvent {

    private CapabilityEvent() {
    }

    public static void register() {
        ServerPlayerEvents.COPY_FROM.register(CapabilityEvent::onPlayerCloned);
        EntityEvent.ADD.register(CapabilityEvent::onEntityAdd);
        ServerTickEvents.END_SERVER_TICK.register(CapabilityEvent::onServerTick);
    }

    private static void onPlayerCloned(ServerPlayer oldPlayer, ServerPlayer newPlayer, boolean wasDeath) {
        if (!OpenYsmShowcase.isAvailable()) {
            return;
        }
        CapabilityLifecycle.revive(oldPlayer);
        Optional<ModelInfoCapability> oldModelInfoCap = getModelInfoCap(oldPlayer);
        Optional<AuthModelsCapability> oldAuthModelsCap = getAuthModelsCap(oldPlayer);
        Optional<StarModelsCapability> oldStarModelsCap = getStarModelsCap(oldPlayer);
        CapabilityLifecycle.invalidate(oldPlayer);
        Optional<ModelInfoCapability> modelInfoCap = getModelInfoCap(newPlayer);
        Optional<AuthModelsCapability> authModelsCap = getAuthModelsCap(newPlayer);
        Optional<StarModelsCapability> starModelsCap = getStarModelsCap(newPlayer);
        modelInfoCap.ifPresent(newModelInfo -> {
            Objects.requireNonNull(newModelInfo);
            oldModelInfoCap.ifPresent(newModelInfo::copyFrom);
        });
        authModelsCap.ifPresent(newAuthModels -> {
            Objects.requireNonNull(newAuthModels);
            oldAuthModelsCap.ifPresent(newAuthModels::copyFrom);
        });
        starModelsCap.ifPresent(newStarModels -> {
            Objects.requireNonNull(newStarModels);
            oldStarModelsCap.ifPresent(newStarModels::copyFrom);
        });
    }

    private static EventResult onEntityAdd(Entity entity, Level level) {
        if (!OpenYsmShowcase.isAvailable()) {
            return EventResult.pass();
        }
        if (entity instanceof ServerPlayer player) {
            getModelInfoCap(player).ifPresent(modelInfoCap -> {
                if (!NetworkHandler.isPlayerConnected(player) && !modelInfoCap.isMandatory()) {
                    modelInfoCap.markDirty();
                    return;
                }
                modelInfoCap.stopAnimation(player);
                Optional<S2CSetModelAndTexturePacket> optional = modelInfoCap.createSyncMessage(player, false);
                Consumer<? super S2CSetModelAndTexturePacket> consumer = message -> NetworkHandler.sendToClientPlayer(message, player);
                Objects.requireNonNull(modelInfoCap);
                optional.ifPresentOrElse(consumer, modelInfoCap::markDirty);
            });
            getAuthModelsCap(player).ifPresent(authModelsCap -> {
                for (String modelId : ServerModelManager.getAuthModels()) {
                    authModelsCap.addModel(modelId);
                }
                NetworkHandler.sendToClientPlayer(new S2CSyncAuthModelsPacket(authModelsCap.getAuthModels()), player);
            });
            getStarModelsCap(player).ifPresent(starModelsCap -> NetworkHandler.sendToClientPlayer(new S2CSyncStarModelsPacket(starModelsCap.getStarModels()), player));
        }
        return EventResult.pass();
    }

    private static void onServerTick(MinecraftServer server) {
        if (!OpenYsmShowcase.isAvailable()) {
            return;
        }
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        Boolean bool = ServerConfig.LOW_BANDWIDTH_USAGE.get();
        for (ServerPlayer serverPlayer : players) {
            getModelInfoCap(serverPlayer).ifPresent(cap -> {
                if (!NetworkHandler.isPlayerConnected(serverPlayer) && !cap.isMandatory()) {
                    if (serverPlayer.tickCount == 200 || serverPlayer.tickCount == 600 || serverPlayer.tickCount == 1800) {
                        NetworkHandler.sendServerVersionCheck(serverPlayer, true);
                    }
                    return;
                }
                if (cap.isDirty()) {
                    cap.getAnimSync().updateAndSync(serverPlayer, false, bool);
                    cap.createSyncMessage(serverPlayer, true).ifPresent(message -> {
                        cap.clearDirty();
                        NetworkHandler.sendToTrackingEntityAndSelf(message, serverPlayer);
                        if (serverPlayer.getVehicle() != null && serverPlayer.getVehicle().getFirstPassenger() == serverPlayer) {
                            syncVehicleModel(serverPlayer.getVehicle(), serverPlayer);
                        }
                    });
                } else {
                    cap.getAnimSync().updateAndSync(serverPlayer, true, bool);
                }
            });
        }
    }

    public static void onProjectileOwnerChanged(Projectile projectile, Entity previousOwner, boolean hadUnresolvedOwner) {
        Entity owner = projectile.getOwner();
        boolean leftPlayer = previousOwner instanceof ServerPlayer || hadUnresolvedOwner;
        ProjectileModelCapability.get(projectile).ifPresent(projectileCap -> {
            if (owner instanceof ServerPlayer player) {
                var info = ModelInfoCapability.get(player).orElse(null);
                if (info != null && (NetworkHandler.isPlayerConnected(player) || info.isMandatory())) {
                    var values = info.getMolangVars();
                    if (values.isPresent()) {
                        projectileCap.setModel(info.getModelId(), values.get());
                        sendProjectileModel(projectile, projectileCap);
                        return;
                    }
                    info.withMolangVars(vars -> {
                        if (!projectile.isRemoved() && projectile.getOwner() == player) {
                            projectileCap.setModel(info.getModelId(), vars);
                            sendProjectileModel(projectile, projectileCap);
                        }
                    });
                }
                projectileCap.copyFrom(new ProjectileModelCapability());
                sendProjectileModel(projectile, projectileCap);
            } else if (leftPlayer) {
                projectileCap.copyFrom(new ProjectileModelCapability());
                if (owner != null && TouhouMaidCompat.isMaidEntity(owner)) {
                    TouhouMaidCompat.handleProjectileOwner(projectile, owner);
                }
                sendProjectileModel(projectile, projectileCap);
            } else if (owner != null && TouhouMaidCompat.isMaidEntity(owner)) {
                TouhouMaidCompat.handleProjectileOwner(projectile, owner);
            }
        });
    }

    private static void sendProjectileModel(Projectile projectile, ProjectileModelCapability capability) {
        NetworkHandler.sendToTrackingEntity(new S2CSyncProjectileModelPacket(projectile, capability), projectile);
    }

    public static void syncVehicleModel(Entity entity, ServerPlayer serverPlayer) {
        ModelInfoCapability.get(serverPlayer).ifPresent(modelInfoCap -> {
            if (!NetworkHandler.isPlayerConnected(serverPlayer) && !modelInfoCap.isMandatory()) {
                return;
            }
            VehicleModelCapability.get(entity).ifPresent(vehicleModelCap -> modelInfoCap.getMolangVars().ifPresent(object2FloatOpenHashMap -> {
                vehicleModelCap.setModel(modelInfoCap.getModelId(), object2FloatOpenHashMap);
                NetworkHandler.sendToTrackingEntity(new S2CSyncVehicleModelPacket(entity.getId(), vehicleModelCap), entity);
            }));
        });
    }

    public static Optional<ModelInfoCapability> getModelInfoCap(Player player) {
        return ModelInfoCapability.get(player);
    }

    public static Optional<AuthModelsCapability> getAuthModelsCap(Player player) {
        return AuthModelsCapability.get(player);
    }

    public static Optional<StarModelsCapability> getStarModelsCap(Player player) {
        return StarModelsCapability.get(player);
    }
}
