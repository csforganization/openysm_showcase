package org.openysm.showcase.geckolib3.core.molang.storage;

public interface ITempVariableStorage {
    Object getElement(int i);

    void setElement(int i, Object obj);
}