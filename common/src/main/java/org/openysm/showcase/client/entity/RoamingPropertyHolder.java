package org.openysm.showcase.client.entity;

import org.openysm.showcase.molang.runtime.Struct;
import org.jetbrains.annotations.Nullable;

public interface RoamingPropertyHolder {
    @Nullable
    Struct getServerVarContainer();
}