package ink.mingyuan.tweelix.mixin.accessor;

import net.minecraft.client.gui.components.inventory.SlotWidget;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(AbstractContainerScreen.class)
public interface HandledScreenAccessor {
    // 26.4: getHoveredSlot() is now no-arg and returns SlotWidget (was getHoveredSlot(DD) -> Slot).
    // It computes the scaled mouse position internally via mouseHandler.getScaledXPos/YPos(window).
    @Invoker("getHoveredSlot")
    SlotWidget callGetHoveredSlot();
}