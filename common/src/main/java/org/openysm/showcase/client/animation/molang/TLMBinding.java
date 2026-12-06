package org.openysm.showcase.client.animation.molang;

import org.openysm.showcase.internal.compat.touhoulittlemaid.TouhouLittleMaidCompat;
import org.openysm.showcase.geckolib3.core.molang.binding.ContextBinding;
import org.openysm.showcase.util.data.LazySupplier;

public class TLMBinding extends ContextBinding {

    public static final LazySupplier<TLMBinding> INSTANCE = new LazySupplier<>(TLMBinding::new);

    public TLMBinding() {
        TouhouLittleMaidCompat.registerMaidAnimStates(this);
    }
}