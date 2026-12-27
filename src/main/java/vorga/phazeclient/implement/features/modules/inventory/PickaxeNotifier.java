package vorga.phazeclient.implement.features.modules.inventory;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.MutableText;
import vorga.phazeclient.api.feature.module.Module;
import vorga.phazeclient.api.feature.module.ModuleCategory;
import vorga.phazeclient.api.feature.module.setting.implement.BooleanSetting;
import vorga.phazeclient.api.feature.module.setting.implement.SectionSetting;
import vorga.phazeclient.api.feature.module.setting.implement.ValueSetting;
import vorga.phazeclient.base.util.PhazeAnnouncements;
import vorga.phazeclient.base.util.RuntimeMessages;
public final class PickaxeNotifier extends Module {
    private static final PickaxeNotifier INSTANCE = new PickaxeNotifier();
    public final SectionSetting generalSection = new SectionSetting("General");
    public final ValueSetting durabilityThreshold = new ValueSetting(
            "Durability Threshold",
            "Warn when remaining durability drops below this many uses"
    ).range(1, 2031).step(1).setValue(50);
    public final BooleanSetting playSound = new BooleanSetting(
            "Play Sound",
            "Play a warning sound together with the low durability message"
    ).setValue(true);
    private String warnedSignature;
    private PickaxeNotifier() {
        super("pickaxe_notifier", "Pickaxe Notifier", ModuleCategory.UTILITIES);
        durabilityThreshold.setFullWidth(true);
        playSound.setFullWidth(true);
        setup(generalSection, durabilityThreshold, playSound);
    }
    public static PickaxeNotifier getInstance() {
        return INSTANCE;
    }
    @Override
    public String getDescription() {
        return "Warns about low pickaxe durability without changing slots or interrupting mining";
    }
    @Override
    public String getIcon() {
        return "pickaxe_notifier.png";
    }
    @Override
    public float getIconSize() {
        return 21.0F;
    }
    public void onAttackBlock() {
        if (!isEnabled()) {
            return;
        }
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || mc.interactionManager == null) {
            return;
        }
        ItemStack stack = mc.player.getMainHandStack();
        if (!isTrackedPickaxe(stack)) {
            warnedSignature = null;
            return;
        }
        int remaining = stack.getMaxDamage() - stack.getDamage();
        if (remaining >= durabilityThreshold.getInt()) {
            warnedSignature = null;
            return;
        }
        String currentSignature = mc.player.getInventory().getSelectedSlot() + ":" + System.identityHashCode(stack);
        if (currentSignature.equals(warnedSignature)) {
            return;
        }
        warnedSignature = currentSignature;
        sendLowDurabilityMessage(mc, stack, remaining);
    }
    private boolean isTrackedPickaxe(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.isDamageable() && stack.isIn(ItemTags.PICKAXES);
    }
    private void sendLowDurabilityMessage(MinecraftClient mc, ItemStack stack, int remaining) {
        if (mc.inGameHud == null || mc.inGameHud.getChatHud() == null) {
            return;
        }
        MutableText line = RuntimeMessages.pickaxeLow(stack, remaining);
        mc.inGameHud.getChatHud().addMessage(PhazeAnnouncements.systemMessage(line));
        if (playSound.isValue() && mc.getSoundManager() != null) {
            mc.getSoundManager().play(PositionedSoundInstance.ui(
                    SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 1.25F, 1.0F
            ));
        }
    }
    @Override
    public void deactivate() {
        super.deactivate();
        warnedSignature = null;
    }
}
