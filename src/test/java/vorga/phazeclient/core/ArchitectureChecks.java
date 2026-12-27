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
    private final Map<String, Map<String, String>> graph = new TreeMap<>();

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
        if (checks.graph.isEmpty()) throw new AssertionError("No module packages in " + root);
        Set<String> done = new HashSet<>();
        for (String area : checks.graph.keySet()) checks.checkCycles(area, new ArrayList<>(), done);
        System.out.println("Architecture checks passed for " + count + " classes and " + checks.graph.size() + " module packages");
    }

    private void visit(Path path) throws IOException {
        ClassReader reader = new ClassReader(Files.readAllBytes(path));
        String owner = reader.getClassName();
        if (owner.startsWith(MODULES)) graph.computeIfAbsent(area(owner), key -> new TreeMap<>());
        // Use a real visitor for method bodies so references inside lambdas are checked as well.
        reader.accept(new ClassRemapper(new ClassWriter(0), new Remapper() {
            @Override public String map(String target) {
                if (target.startsWith(ROOT)) edge(owner, target);
                return target;
            }
        }), ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }

    private void edge(String owner, String target) {
        if (target.startsWith(MODULES + "other/")) throw new AssertionError("Stale module path: " + owner + " -> " + target);
        if (owner.startsWith(MODULES) && target.startsWith(MODULES)) {
            String from = area(owner), to = area(target);
            if (!from.equals(to)) graph.get(from).putIfAbsent(to, owner + " -> " + target);
        }
        boolean model = owner.startsWith(SETTINGS) || owner.startsWith(CONFIG);
        if (model && (target.startsWith(ROOT + "implement/menu/") || target.startsWith(ROOT + "mixins/"))) {
            throw new AssertionError("Model depends on presentation: " + owner + " -> " + target);
        }
    }

    private static String area(String name) {
        int end = name.indexOf('/', MODULES.length());
        if (end < 0) throw new AssertionError("Module without a feature package: " + name);
        return name.substring(MODULES.length(), end);
    }

    private void checkCycles(String current, List<String> stack, Set<String> done) {
        if (done.contains(current)) return;
        int start = stack.indexOf(current);
        if (start >= 0) {
            StringBuilder message = new StringBuilder("Module package cycle");
            for (int i = start; i < stack.size(); i++) {
                String next = i + 1 < stack.size() ? stack.get(i + 1) : current;
                message.append(System.lineSeparator()).append(graph.get(stack.get(i)).get(next));
            }
            throw new AssertionError(message);
        }
        stack.add(current);
        for (String next : graph.get(current).keySet()) checkCycles(next, stack, done);
        stack.removeLast();
        done.add(current);
    }
}
