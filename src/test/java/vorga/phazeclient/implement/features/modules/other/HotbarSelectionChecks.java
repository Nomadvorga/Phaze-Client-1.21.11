package vorga.phazeclient.implement.features.modules.other;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/** Offline contracts for manual selection without inventory transfers or ToolSave. */
public final class HotbarSelectionChecks {
    private static final String ROOT = "vorga/phazeclient/";
    private static int checks;

    public static void main(String[] args) throws Exception {
        for (String name : new String[]{"AutoSwap", "ElytraUtility", "PickaxeNotifier"}) {
            ClassNode node = read(ROOT + "implement/features/modules/other/" + name);
            int slotWrites = 0;
            for (MethodNode method : node.methods) {
                for (AbstractInsnNode instruction : method.instructions) {
                    if (instruction instanceof MethodInsnNode call) {
                        check(!Set.of("clickSlot", "interactItem", "interactBlock", "setStack", "setScreen",
                                "closeHandledScreen", "stopUsingItem", "cancelBlockBreaking", "setPressed",
                                "sendPacket", "getOffHandStack").contains(call.name), name + " cannot " + call.name);
                        check(!call.owner.equals("java/lang/Thread") && !call.owner.startsWith("java/util/concurrent/"),
                                name + " cannot schedule a delayed action");
                        if (call.owner.equals("net/minecraft/entity/player/PlayerInventory")
                                && call.name.equals("setSelectedSlot")) slotWrites++;
                    }
                    if (instruction instanceof FieldInsnNode field && field.getOpcode() == Opcodes.PUTFIELD
                            && field.name.equals("selectedSlot")) slotWrites++;
                    if (instruction instanceof TypeInsnNode type) {
                        check(!type.desc.contains("InventoryScreen") && !type.desc.contains("UpdateSelectedSlotC2SPacket"),
                                name + " cannot open inventory or send tool-switch packets");
                    }
                }
            }
            check(slotWrites == (name.equals("PickaxeNotifier") ? 0 : 1), name + " has only the intended slot write");
            if (!name.equals("PickaxeNotifier")) {
                MethodNode search = node.methods.stream().filter(m -> m.name.equals("findHotbarSlot")).findFirst().orElseThrow();
                boolean nine = false, modulo = false;
                for (AbstractInsnNode instruction : search.instructions) {
                    if (instruction instanceof IntInsnNode constant && constant.operand == 9) nine = true;
                    if (instruction.getOpcode() == Opcodes.IREM) modulo = true;
                }
                check(nine && modulo, name + " searches a wrapped nine-slot hotbar");
            } else {
                check(node.fields.stream().noneMatch(f -> f.name.equals("autoSwitch") || f.name.equals("swapSlot")),
                        "ToolSave settings are removed");
                check(node.methods.stream().noneMatch(m -> m.name.equals("switchToConfiguredSlot")), "ToolSave code is removed");
            }
        }
        try (InputStream stream = HotbarSelectionChecks.class.getClassLoader().getResourceAsStream("phaze.mixins.json")) {
            check(stream != null, "Production mixin configuration exists");
            check(!new String(stream.readAllBytes(), StandardCharsets.UTF_8).contains("InventoryScreenAutoSwapMixin"),
                    "Obsolete inventory-hiding mixin is not registered");
        }
        System.out.println("Hotbar selection contract checks passed: " + checks);
    }

    private static ClassNode read(String name) throws Exception {
        try (InputStream stream = HotbarSelectionChecks.class.getClassLoader().getResourceAsStream(name + ".class")) {
            if (stream == null) throw new AssertionError("Missing " + name);
            ClassNode node = new ClassNode();
            new ClassReader(stream).accept(node, 0);
            return node;
        }
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
