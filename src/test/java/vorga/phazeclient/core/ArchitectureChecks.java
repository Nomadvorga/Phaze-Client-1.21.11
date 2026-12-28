package vorga.phazeclient.core;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Scans compiled main code, including inner classes, annotations and invokedynamic method handles. */
public final class ArchitectureChecks {
    private static final String ROOT = "vorga/phazeclient/";
    private static final String MODULES = ROOT + "implement/features/modules/";
    private static final String SETTINGS = ROOT + "api/feature/module/setting/";
    private static final String CONFIG = ROOT + "implement/config/";
    private static final String MESSENGER = ROOT + "implement/messenger/";
    private static final String SERVICE = ROOT + "base/util/MessengerService";
    private static final String HUD = ROOT + "api/system/hud/";
    private static final String SHAPES = ROOT + "api/system/shape/implement/";
    private static final Set<String> HUD_PLANS = Set.of(HUD + "HudBlurPlanner", HUD + "HudBlurPassPlan",
            HUD + "HudBlitRegions", HUD + "HudRegionUnion", SHAPES + "HudBlurSchedule",
            SHAPES + "HudBlurCache", SHAPES + "HudBlurCadence");
    private static final Set<String> MESSAGE_MODELS = Set.of(MESSENGER + "MessageStore",
            MESSENGER + "ChatRoster", MESSENGER + "ReadReceipts");
    // The public message records are still nested in the facade. The facade itself is not a DTO.
    private static final Set<String> MESSAGE_RECORDS = Set.of("Friend", "ServerInfo", "FriendRequest", "Conversation",
            "Group", "GroupInvite", "Message", "GroupMember", "SharedPoint", "Attachment");
    // This picker is a registry adapter. Core settings must not gain a client, screen or renderer dependency.
    private static final Set<String> ITEM_TYPES = Set.of("net/minecraft/item/Item", "net/minecraft/item/ItemConvertible",
            "net/minecraft/item/Items", "net/minecraft/item/ItemStack", "net/minecraft/registry/Registries",
            "net/minecraft/registry/DefaultedRegistry", "net/minecraft/util/Identifier", "net/minecraft/text/Text");
    private final Map<String, Map<String, String>> modules = new TreeMap<>();
    private final Map<String, Map<String, String>> models = new TreeMap<>();

    public static void main(String[] args) throws Exception {
        Path root = Path.of(Main.class.getResource("Main.class").toURI()).getParent().getParent();
        ArchitectureChecks checks = new ArchitectureChecks();
        int count = 0;
        try (var files = Files.walk(root)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".class")).sorted().toList()) {
                checks.visit(file);
                count++;
            }
        }
        if (checks.modules.isEmpty()) throw new AssertionError("No module packages in " + root);
        for (var group : List.of(HUD_PLANS, MESSAGE_MODELS, Set.of(SETTINGS + "Setting", CONFIG + "SettingSerializer"))) {
            for (String name : group) if (!checks.models.containsKey(name)) throw new AssertionError("Missing guarded class: " + name);
        }
        checkCycles(checks.modules, "Module package");
        checkCycles(checks.models, "Model class");
        System.out.println("Architecture checks passed for " + count + " classes, " + checks.modules.size()
                + " module packages and " + checks.models.size() + " guarded top-level classes");
    }

    private void visit(Path path) throws IOException {
        ClassReader reader = new ClassReader(Files.readAllBytes(path));
        String owner = reader.getClassName();
        if (owner.startsWith(MODULES)) modules.computeIfAbsent(area(owner), key -> new TreeMap<>());
        String top = topLevel(owner);
        if (guarded(top)) models.computeIfAbsent(top, key -> new TreeMap<>());
        // Use a real visitor for method bodies so references inside lambdas are checked as well.
        reader.accept(new ClassRemapper(new ClassWriter(0), new Remapper() {
            @Override public String map(String target) {
                edge(owner, top, target);
                return target;
            }
        }) {
            @Override public void visitInnerClass(String name, String outerName, String innerName, int access) {
                // InnerClasses also names the enclosing facade of each nested record. Its presence
                // alone does not mean the model calls the facade. Actual type references are visited.
                if (SERVICE.equals(outerName) || (SHAPES + "Blur").equals(outerName)) return;
                super.visitInnerClass(name, outerName, innerName, access);
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }

    private void edge(String owner, String top, String target) {
        if (target.startsWith(MODULES + "other/")) throw new AssertionError("Stale module path: " + owner + " -> " + target);
        if (owner.startsWith(MODULES) && target.startsWith(MODULES)) {
            String from = area(owner), to = area(target);
            if (!from.equals(to)) modules.get(from).putIfAbsent(to, owner + " -> " + target);
        }
        if (!guarded(top)) return;
        String to = topLevel(target);
        if (top.equals(to)) return;
        if (!allowed(top, target, to)) throw new AssertionError("Unexpected dependency: " + owner + " -> " + target);
        if (guarded(to)) models.get(top).putIfAbsent(to, owner + " -> " + target);
    }

    private static String topLevel(String name) {
        int nested = name.indexOf('$');
        return nested < 0 ? name : name.substring(0, nested);
    }

    private static boolean guarded(String name) {
        return name.startsWith(SETTINGS) || name.startsWith(CONFIG) || name.startsWith(MESSENGER) || HUD_PLANS.contains(name);
    }

    private static boolean allowed(String from, String target, String to) {
        if (target.startsWith("java/lang/") || target.startsWith("java/util/")) return true;
        if (HUD_PLANS.contains(from)) {
            // Only the immutable rectangle crosses from the shape renderer into pass planning.
            return HUD_PLANS.contains(to) || target.equals(SHAPES + "Blur$BlurRegion");
        }
        if (MESSAGE_MODELS.contains(from)) {
            return MESSAGE_MODELS.contains(to) || (target.startsWith(SERVICE + "$")
                    && MESSAGE_RECORDS.contains(target.substring(SERVICE.length() + 1)));
        }
        if (from.startsWith(SETTINGS)) {
            if (to.startsWith(SETTINGS)) return true;
            // Legacy adapters for registry items, translated labels, template previews and value bounds.
            return switch (from.substring(SETTINGS.length())) {
                case "implement/ItemPickerSetting" -> ITEM_TYPES.contains(target) || to.equals(ROOT + "base/util/Lang");
                case "implement/DiscordTemplateSetting" -> to.equals(ROOT + "api/system/discord/DiscordPresenceRenderer")
                        || to.equals(ROOT + "base/util/Lang");
                case "implement/ColorSetting" -> to.equals(ROOT + "base/util/math/MathUtil");
                case "SettingPresentation" -> to.equals(ROOT + "api/system/localization/LocalizationManager");
                case "SettingRepository" -> to.equals(ROOT + "base/trait/Setupable");
                default -> false;
            };
        }
        if (from.startsWith(CONFIG)) {
            if (target.startsWith(ROOT)) return !target.startsWith(ROOT + "implement/menu/") && !target.startsWith(ROOT + "mixins/");
            // Files, JSON and diagnostics stay headless. Only the profile coordinator touches client/window state.
            return target.startsWith("java/") || target.startsWith("com/google/gson/") || target.startsWith("org/slf4j/")
                    || (from.equals(CONFIG + "ConfigManager") && (target.equals("net/minecraft/client/MinecraftClient")
                    || target.equals("net/minecraft/client/util/Window")));
        }
        return true; // Transport, session, world and UI adapters are cycle-checked, not standalone models.
    }

    private static String area(String name) {
        int end = name.indexOf('/', MODULES.length());
        if (end < 0) throw new AssertionError("Module without a feature package: " + name);
        return name.substring(MODULES.length(), end);
    }

    private static void checkCycles(Map<String, Map<String, String>> graph, String label) {
        Set<String> done = new HashSet<>();
        for (String node : graph.keySet()) checkCycles(graph, label, node, new ArrayList<>(), done);
    }

    private static void checkCycles(Map<String, Map<String, String>> graph, String label,
                                    String current, List<String> stack, Set<String> done) {
        if (done.contains(current)) return;
        int start = stack.indexOf(current);
        if (start >= 0) {
            StringBuilder message = new StringBuilder(label + " cycle");
            for (int i = start; i < stack.size(); i++) {
                String next = i + 1 < stack.size() ? stack.get(i + 1) : current;
                message.append(System.lineSeparator()).append(graph.get(stack.get(i)).get(next));
            }
            throw new AssertionError(message);
        }
        stack.add(current);
        if (!graph.containsKey(current)) throw new AssertionError("Missing dependency in " + label + " graph: " + current);
        for (String next : graph.get(current).keySet()) checkCycles(graph, label, next, stack, done);
        stack.removeLast();
        done.add(current);
    }
}
