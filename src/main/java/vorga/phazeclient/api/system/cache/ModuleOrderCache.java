package vorga.phazeclient.api.system.cache;

import vorga.phazeclient.api.system.logging.FailureNotice;

import vorga.phazeclient.api.feature.module.Module;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class ModuleOrderCache {
    private static String lastSignature;
    private static List<Module> lastOrder;

    private ModuleOrderCache() { }

    public static synchronized List<Module> sorted(Collection<Module> modules) {
        List<Module> original = new ArrayList<>(modules);
        StringBuilder description = new StringBuilder();
        Map<String, Module> byId = new HashMap<>();
        for (Module module : original) {
            description.append(module.getName()).append('\0').append(module.getVisibleName()).append('\0');
            byId.put(module.getName(), module);
        }
        String signature = StartupCache.hash(description.toString().getBytes(StandardCharsets.UTF_8));
        if (signature.equals(lastSignature) && lastOrder != null && lastOrder.size() == original.size()
                && lastOrder.stream().allMatch(module -> byId.get(module.getName()) == module)) return lastOrder;
        StartupCache cache = ClientAssetCache.get();
        byte[] saved = cache.read("module-order", signature);
        List<Module> ordered = new ArrayList<>();
        if (saved != null) {
            try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(saved))) {
                if (input.readInt() != original.size()) throw new IOException("Module count changed");
                Set<String> seen = new HashSet<>();
                for (int i = 0; i < original.size(); i++) {
                    String id = input.readUTF();
                    Module module = byId.get(id);
                    if (module == null || !seen.add(id)) throw new IOException("Invalid module order");
                    ordered.add(module);
                }
                if (input.read() != -1) throw new IOException("Trailing module data");
            } catch (IOException invalid) { ordered.clear(); }
        }
        if (ordered.size() != original.size()) {
            ordered = original;
            ordered.sort(Comparator.comparing(Module::getVisibleName, String.CASE_INSENSITIVE_ORDER));
            try {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                try (DataOutputStream output = new DataOutputStream(bytes)) {
                    output.writeInt(ordered.size());
                    for (Module module : ordered) output.writeUTF(module.getName());
                }
                cache.write("module-order", signature, bytes.toByteArray());
            } catch (IOException failure) { FailureNotice.CACHE_ORDER.warnOnce(failure); }
        }
        lastSignature = signature;
        lastOrder = List.copyOf(ordered);
        return lastOrder;
    }
}
