package vorga.phazeclient.core;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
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
    private static final String MODULE_API = ROOT + "api/feature/module/";
    private static final String SETTINGS = MODULE_API + "setting/";
    private static final String MODULE = MODULE_API + "Module";
    private static final String PROVIDER = MODULE_API + "ModuleProvider";
    private static final String SCOPED = MODULE_API + "ConnectionScoped";
    private static final String CONFIG = ROOT + "implement/config/";
    private static final String MESSENGER = ROOT + "implement/messenger/";
    private static final String SERVICE = ROOT + "base/util/MessengerService";
    private static final String MESSENGER_HTTP = ROOT + "base/util/MessengerHttp";
    private static final String HTTP_TRANSPORT = ROOT + "base/util/PhazeHttpTransport";
    private static final String SHUTDOWN = ROOT + "core/ShutdownSteps";
    private static final String RELOAD = ROOT + "core/ReloadSteps";
    private static final Set<String> MESSENGER_ADAPTERS = Set.of(MESSENGER + "ChatWorld",
            MESSENGER + "AnarchyDetector", MESSENGER + "MessengerToasts");
    private static final String HUD = ROOT + "api/system/hud/";
    private static final String SHAPES = ROOT + "api/system/shape/implement/";
    private static final Set<String> HUD_PLANS = Set.of(HUD + "HudBlurPlanner", HUD + "HudBlurPassPlan",
            HUD + "HudBlitRegions", HUD + "HudRegionUnion", SHAPES + "HudBlurSchedule",
            SHAPES + "HudBlurCache", SHAPES + "HudBlurCadence");
    private static final Set<String> MESSAGE_MODELS = Set.of(MESSENGER + "MessageStore",
            MESSENGER + "ChatRoster", MESSENGER + "ReadReceipts");
    private static final String DTO = MESSENGER + "model/";
    private static final String MENU = ROOT + "implement/menu/";
    private static final String LOCALIZATION = ROOT + "api/system/localization/LocalizationManager";
    private static final String VIEWPORT = MENU + "MenuViewport";
    private static final Set<String> PROFILE_IO = Set.of(CONFIG + "JsonFiles", CONFIG + "ProfileFiles",
            CONFIG + "ProfileStorage", CONFIG + "ProfileQueue");
    private final CallSiteAudit calls = new CallSiteAudit();
    // Only roots that dispatch to multiple feature packages terminate a graph walk.
    private static final Set<String> DISPATCH = Set.of(MENU + "MenuScreen", MENU + "MenuUiSettings",
            ROOT + "core/Main", SERVICE, MODULE, PROVIDER, HUD + "ExordiumAnimationBridge",
            ROOT + "api/system/render/WorldOverlayRenderer", SHAPES + "Blur");
    // This picker is a registry adapter. Core settings must not gain a client, screen or renderer dependency.
    private static final Set<String> ITEM_TYPES = Set.of("net/minecraft/item/Item", "net/minecraft/item/ItemConvertible",
            "net/minecraft/item/Items", "net/minecraft/item/ItemStack", "net/minecraft/registry/Registries",
            "net/minecraft/registry/DefaultedRegistry", "net/minecraft/util/Identifier", "net/minecraft/text/Text");
    private final Map<String, Map<String, String>> modules = new TreeMap<>();
    private final Map<String, Map<String, String>> models = new TreeMap<>();
    private final Map<String, Map<String, String>> dependencies = new TreeMap<>();

    public static void main(String[] args) throws Exception {
        verifyIndirectChecks();
        CallSiteAudit.verifyFixtures();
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
        for (var group : List.of(HUD_PLANS, MESSAGE_MODELS, PROFILE_IO, Set.of(MODULE, LOCALIZATION, VIEWPORT, SETTINGS + "Setting", CONFIG + "SettingSerializer",
                SHUTDOWN, RELOAD, PROVIDER, SCOPED, HTTP_TRANSPORT, MESSENGER_HTTP))) {
            for (String name : group) if (!checks.models.containsKey(name)) throw new AssertionError("Missing guarded class: " + name);
        }
        if (!checks.models.containsKey(DTO + "Message") || !checks.models.containsKey(DTO + "Conversation")) {
            throw new AssertionError("Missing independent messenger models");
        }
        // The entry point includes its anonymous Fabric listener. The helpers alone can pass in isolation
        // even when the listener silently reverts to a sequence of unprotected calls.
        var lifecycle = checks.dependencies.getOrDefault(ROOT + "core/client/ClientMain", Map.of());
        for (String step : List.of(RELOAD, SHUTDOWN)) {
            if (!lifecycle.containsKey(step)) throw new AssertionError("ClientMain is missing " + step);
        }
        checks.calls.finish();
        checks.verifyGraphs();
        System.out.println("Architecture checks passed for " + count + " classes, " + checks.modules.size()
                + " module packages and " + checks.models.size() + " guarded top-level classes");
    }

    private String registerOwner(String owner) {
        if (owner.startsWith(MODULES)) modules.computeIfAbsent(area(owner), key -> new TreeMap<>());
        String top = topLevel(owner);
        if (guarded(top)) models.computeIfAbsent(top, key -> new TreeMap<>());
        return top;
    }

    private void visit(Path path) throws IOException {
        ClassReader reader = new ClassReader(Files.readAllBytes(path));
        calls.visit(reader);
        String owner = reader.getClassName();
        String top = registerOwner(owner);
        // Use a real visitor for method bodies so references inside lambdas are checked as well.
        reader.accept(new ClassRemapper(new ClassWriter(0), new Remapper() {
            @Override public String map(String target) {
                edge(owner, top, target);
                return target;
            }
        }) {
            @Override public void visitInnerClass(String name, String outerName, String innerName, int access) {
                // The enclosing class metadata alone is not a call to the renderer.
                if ((SHAPES + "Blur").equals(outerName)) return;
                super.visitInnerClass(name, outerName, innerName, access);
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }

    private void edge(String owner, String top, String target) {
        if (target.startsWith(MODULES + "other/")) throw new AssertionError("Stale module path: " + owner + " -> " + target);
        String to = topLevel(target);
        // Keep exact targets until after the boundary check. A helper can mention both a
        // public message record and the facade, or reach an external client class.
        if (!target.startsWith("java/") && !top.equals(to)) {
            dependencies.computeIfAbsent(top, key -> new TreeMap<>())
                    .putIfAbsent(target, owner + " -> " + target);
        }
        if (owner.startsWith(MODULES) && target.startsWith(MODULES)) {
            String fromArea = area(owner), toArea = area(target);
            if (!fromArea.equals(toArea)) modules.get(fromArea).putIfAbsent(toArea, owner + " -> " + target);
        }
        if (top.equals(to) || (!guarded(top) && !top.equals(SERVICE))) return;
        if (!allowed(top, target, to)) throw new AssertionError("Unexpected dependency: " + owner + " -> " + target);
        if (guarded(top) && guarded(to)) models.get(top).putIfAbsent(to, owner + " -> " + target);
    }

    // Follow helpers up to the next module or guarded class. Composition roots, UI and
    // shared render dispatchers deliberately know multiple modules in both directions.
    private static boolean boundary(String name) {
        return name.startsWith(MODULES) || DISPATCH.contains(name);
    }

    private void verifyGraphs() {
        for (String source : dependencies.keySet()) {
            boolean module = source.startsWith(MODULES);
            if (!module && !guarded(source)) continue;
            boolean checkHelpers = source.startsWith(CONFIG) || messengerWorker(source);
            var graph = module ? modules : models;
            String from = module ? area(source) : source;
            var paths = new TreeMap<String, String>();
            var queue = new ArrayDeque<String>();
            paths.put(source, "");
            queue.add(source);
            while (!queue.isEmpty()) {
                String current = queue.remove();
                for (var edge : dependencies.getOrDefault(current, Map.of()).entrySet()) {
                    String exact = edge.getKey();
                    String target = topLevel(exact);
                    if (checkHelpers && !current.equals(source) && !allowed(source, exact, target)) {
                        throw new AssertionError("Unexpected indirect dependency: " + paths.get(current) + edge.getValue());
                    }
                    if (!target.startsWith(ROOT)) continue;
                    String path = paths.get(current) + edge.getValue();
                    if (module ? target.startsWith(MODULES) : guarded(target)) {
                        String to = module ? area(target) : target;
                        // A return via a helper is a class cycle. Within one module package it is legal.
                        if (!module || !from.equals(to)) graph.get(from).putIfAbsent(to, path);
                    } else if (!boundary(target) && !guarded(target) && !paths.containsKey(target)) {
                        paths.put(target, path + System.lineSeparator());
                        queue.add(target);
                    }
                }
            }
        }
        checkCycles(modules, "Module package");
        checkCycles(models, "Model class");
    }

    private static void verifyIndirectChecks() {
        String helper = ROOT + "helpers/Bridge", next = ROOT + "helpers/Delegate";
        String first = MODULES + "one/A", second = MODULES + "two/B";
        expectViolation("Module package cycle", first + "$Inner", helper, next, second, first);
        expectViolation("Module package cycle", first, MENU + "helpers/Bridge", second, first);
        expectViolation("Module package cycle", first, ROOT + "base/QuickImports", MENU + "components/implement/window/WindowManager", second, first);
        expectViolation("Module package cycle", first, ROOT + "implement/hud/Layout", second, first);
        expectViolation("Unexpected dependency", DTO + "Attachment", SERVICE + "$Holder");
        expectViolation("Unexpected dependency", DTO + "Message", MESSENGER + "MessageStore");
        expectViolation("Unexpected dependency", DTO + "Message", "net/minecraft/text/Text");
        String config = CONFIG + "A";
        expectViolation("Model class cycle", config, helper, CONFIG + "B", config);
        expectViolation("Model class cycle", config, helper, next, config + "$Inner");
        expectViolation("Unexpected indirect dependency", config, helper, next, ROOT + "implement/menu/Screen");
        String client = "net/minecraft/client/MinecraftClient";
        expectViolation("Unexpected indirect dependency", config, helper, next, client);
        expectViolation("Unexpected dependency", MODULE, PROVIDER);
        expectViolation("Unexpected dependency", MODULE, ROOT + "base/QuickImports");
        expectViolation("Unexpected dependency", MODULE + "$Policy", SERVICE);
        expectViolation("Unexpected dependency", VIEWPORT, MENU + "MenuScreen");
        expectViolation("Unexpected dependency", LOCALIZATION, MODULE);
        expectViolation("Unexpected dependency", CONFIG + "ProfileStorage", CONFIG + "ConfigManager");
        expectViolation("Unexpected dependency", SHUTDOWN, ROOT + "core/Main");
        expectViolation("Unexpected dependency", RELOAD, ROOT + "core/client/ClientMain");
        expectViolation("Unexpected dependency", SCOPED + "$Input", client);
        expectViolation("Unexpected dependency", PROVIDER, MODULES + "camera/Zoom");
        expectViolation("Unexpected dependency", PROVIDER + "$Reset", ROOT + "implement/menu/MenuScreen");
        expectViolation("Unexpected dependency", HTTP_TRANSPORT, MESSENGER_HTTP);

        String sync = MESSENGER + "MessengerSync", session = MESSENGER + "MessengerSession";
        expectViolation("Model class cycle", MESSENGER_HTTP, session + "$Transport", helper, MESSENGER_HTTP);
        expectViolation("Unexpected dependency", session, SERVICE);
        expectViolation("Unexpected dependency", session, SERVICE + "$Holder");
        expectViolation("Unexpected dependency", SERVICE, ROOT + "implement/menu/MenuScreen");
        expectViolation("Unexpected indirect dependency", sync, helper, ROOT + "core/client/ClientMain");
        expectViolation("Unexpected indirect dependency", MESSENGER_HTTP, helper, "net/minecraft/client/gui/screen/Screen");

        var valid = new ArchitectureChecks();
        valid.link(first, next);
        valid.link(next, MODULES + "one/B");
        valid.link(SHUTDOWN, "org/slf4j/LoggerFactory");
        valid.link(RELOAD, "java/lang/Runnable");
        valid.link(PROVIDER, MODULE, SCOPED, SCOPED + "$Input", "org/slf4j/Logger");
        valid.link(HTTP_TRANSPORT, "javax/net/ssl/SSLSession");
        valid.link(CONFIG + "ConfigManager", ROOT + "core/Main", client, "net/minecraft/client/util/Window");
        valid.link(SERVICE, sync, MESSENGER_HTTP);
        valid.link(MESSENGER_HTTP, HTTP_TRANSPORT, session + "$Transport");
        expectViolation("Unexpected dependency", session, client);
        expectViolation("Unexpected dependency", session, SERVICE + "$ChatUser");
        valid.link(session, DTO + "ChatUser");
        valid.link(MESSENGER + "ChatWorld", SERVICE);
        valid.link(MESSENGER + "MessengerToasts", SERVICE, ROOT + "implement/menu/MenuScreen");
        valid.link(sync, helper, sync + "$History");
        valid.link(helper, DTO + "Message");
        valid.verifyGraphs();
        // A DTO seen first must never mask a subsequent reference to the facade in the same helper.
        expectViolation(valid, "Unexpected indirect dependency", sync, helper, SERVICE);
    }

    private void link(String owner, String... targets) {
        String top = registerOwner(owner);
        for (String target : targets) {
            if (target.startsWith(ROOT)) registerOwner(target);
            edge(owner, top, target);
        }
    }

    private static void expectViolation(String reason, String... chain) {
        expectViolation(new ArchitectureChecks(), reason, chain);
    }

    private static void expectViolation(ArchitectureChecks sample, String reason, String... chain) {
        try {
            for (int i = 1; i < chain.length; i++) sample.link(chain[i - 1], chain[i]);
            sample.verifyGraphs();
        } catch (AssertionError error) {
            if (!error.getMessage().startsWith(reason)) throw error;
            for (int i = 1; i < chain.length; i++) {
                if (!error.getMessage().contains(chain[i - 1] + " -> " + chain[i])) throw error;
            }
            return;
        }
        throw new AssertionError("Missed " + reason + " in " + List.of(chain));
    }

    private static String topLevel(String name) {
        int nested = name.indexOf('$');
        return nested < 0 ? name : name.substring(0, nested);
    }

    private static boolean guarded(String name) {
        return name.startsWith(SETTINGS) || name.startsWith(CONFIG) || name.startsWith(MESSENGER) || HUD_PLANS.contains(name)
                || name.equals(MODULE) || name.equals(VIEWPORT) || name.equals(LOCALIZATION)
                || name.equals(SHUTDOWN) || name.equals(RELOAD) || name.equals(PROVIDER) || name.equals(SCOPED)
                || name.equals(HTTP_TRANSPORT) || name.equals(MESSENGER_HTTP);
    }

    private static boolean messengerWorker(String name) {
        return name.equals(MESSENGER_HTTP) || (name.startsWith(MESSENGER) && !MESSENGER_ADAPTERS.contains(name));
    }

    private static boolean allowed(String from, String target, String to) {
        if (target.startsWith("java/lang/") || target.startsWith("java/util/")) return true;
        if (from.equals(RELOAD) || from.equals(SCOPED) || from.equals(VIEWPORT)) return false;
        if (from.equals(MODULE)) return to.equals(MODULE_API + "ModuleCategory") || to.startsWith(SETTINGS)
                || target.startsWith(ROOT + "api/system/animation/") || to.equals(LOCALIZATION) || target.equals("org/lwjgl/glfw/GLFW");
        if (from.equals(LOCALIZATION)) return target.startsWith("java/") || target.startsWith("com/google/gson/")
                || target.startsWith("org/slf4j/");
        if (PROFILE_IO.contains(from) && target.startsWith(ROOT)) return to.startsWith(CONFIG)
                && !to.equals(CONFIG + "ConfigManager") && !to.equals(CONFIG + "ConfigSnapshot");
        if (from.equals(PROVIDER)) return to.equals(MODULE) || to.equals(SCOPED) || target.startsWith("org/slf4j/");
        if (from.equals(SHUTDOWN)) return target.startsWith("java/") || target.startsWith("org/slf4j/");
        if (from.equals(HTTP_TRANSPORT)) return target.startsWith("java/") || target.startsWith("javax/net/ssl/");
        if (HUD_PLANS.contains(from)) {
            // Only the immutable rectangle crosses from the shape renderer into pass planning.
            return HUD_PLANS.contains(to) || target.equals(SHAPES + "Blur$BlurRegion");
        }
        if (from.startsWith(DTO)) return to.startsWith(DTO);
        if (MESSAGE_MODELS.contains(from)) return MESSAGE_MODELS.contains(to) || to.startsWith(DTO);
        if (from.equals(SERVICE) || messengerWorker(from)) {
            if (to.equals(SERVICE)) return false;
            if (messengerWorker(from) && to.startsWith("net/minecraft/")) return false;
            return !to.equals(ROOT + "core/Main") && !to.startsWith(ROOT + "core/client/")
                    && !to.startsWith(ROOT + "implement/menu/") && !to.startsWith(ROOT + "mixins/")
                    && !to.startsWith("net/minecraft/client/gui/");
        }
        if (from.startsWith(SETTINGS)) {
            if (to.startsWith(SETTINGS)) return true;
            // Legacy adapters for registry items, translated labels, template previews and value bounds.
            return switch (from.substring(SETTINGS.length())) {
                case "implement/ItemPickerSetting" -> ITEM_TYPES.contains(target);
                case "implement/DiscordTemplateSetting" -> to.equals(ROOT + "api/system/discord/DiscordPresenceRenderer");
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
        return true; // World and UI adapters are still cycle-checked.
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
