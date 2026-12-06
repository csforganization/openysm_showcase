package org.openysm.showcase.client.model.processor;

import org.openysm.showcase.geckolib3.core.controller.IAnimationController;
import org.openysm.showcase.client.entity.GeoEntity;

import java.util.function.Consumer;

public interface ControllerFactory<T extends GeoEntity<?>> {
    void create(T entity, Consumer<IAnimationController<T>> consumer);
}