package org.openysm.showcase.fabric;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.ProjectileModelCapability;
import org.openysm.showcase.capability.VehicleModelCapability;
import org.openysm.showcase.event.CapabilityEvent;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.S2CSyncProjectileModelPacket;
import org.openysm.showcase.network.message.S2CSyncVehicleModelPacket;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;

public final class FabricCapabilityHooks {

    private FabricCapabilityHooks() {
    }

    public static void register() {
        EntityTrackingEvents.START_TRACKING.register(FabricCapabilityHooks::onStartTracking);
    }

    private static void onStartTracking(Entity target, ServerPlayer viewer) {
        if (!OpenYsmShowcase.isAvailable()) {
            return;
        }
        if (target instanceof ServerPlayer trackedPlayer) {
            CapabilityEvent.getModelInfoCap(trackedPlayer).ifPresent(cap -> {
                if (!NetworkHandler.isPlayerConnected(trackedPlayer) && !cap.isMandatory()) {
                    return;
                }
                cap.createSyncMessage(trackedPlayer, false)
                        .ifPresentOrElse(
                                message -> NetworkHandler.sendToClientPlayer(message, viewer),
                                cap::markDirty
                        );
            });
            return;
        }
        if (target instanceof Projectile projectile) {
            ProjectileModelCapability.get(projectile).ifPresent(cap -> {
                if (cap.isInitialized() || projectile.getOwner() instanceof ServerPlayer) {
                    NetworkHandler.sendToClientPlayer(new S2CSyncProjectileModelPacket(projectile, cap), viewer);
                }
            });
            return;
        }
        VehicleModelCapability.get(target).ifPresent(cap -> {
            if (cap.isInitialized()) {
                NetworkHandler.sendToClientPlayer(
                        new S2CSyncVehicleModelPacket(target.getId(), cap),
                        viewer
                );
            }
        });
    }
}
