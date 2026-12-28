package vorga.phazeclient.implement.menu.components.implement.other;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import vorga.phazeclient.base.util.Lang;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

public final class ConfigsViewChecks {
    private static int checks;

    public static void main(String[] args) throws Exception {
        ClassNode view = readClass(ConfigsViewComponent.class);
        check(constant(view, "CARD_COLUMNS").equals(3), "three columns");
        check(constant(view, "CARD_HEIGHT").equals(54.0F), "final rectangular cards remain 54px high");
        check(constant(view, "CARD_GAP").equals(4.0F), "4px grid gap");
        check(constant(view, "ACTION_BUTTON_SIZE").equals(14.0F), "14px action keys");
        check(constant(view, "ACTION_BUTTON_OUTLINE_THICKNESS").equals(1.5F), "final source action outline thickness");
        check(reads(method(view, "renderRows"), "smoothScrollOffset")
                        && reads(method(view, "mouseClicked"), "smoothScrollOffset"),
                "drawing and hit testing use the same eased scroll position");
        List<String> actions = calls(method(view, "handleActionClick"));
        check(actions.containsAll(List.of("openConfigRenameModal", "openConfigShareModal", "deleteConfigAsync")),
                "rename, share and delete still use the existing flows");
        ClassNode modal = readClass(ConfigShareModalComponent.class);
        List<String> share = calls(method(modal, "triggerShare"));
        check(share.contains("exportConfigToStringAsync") && !share.contains("exportCurrentToString"),
                "share exports the selected card");
        List<String> rename = calls(method(modal, "triggerRename"));
        check(rename.contains("renameConfigAsync") && !rename.contains("getMethod") && !rename.contains("renameTo"),
                "rename uses the manager's checked operation directly");
        List<String> clipped = calls(method(view, "renderRows"));
        check(clipped.indexOf("flushIfBatching") < clipped.indexOf("enableScissor")
                        && clipped.get(clipped.indexOf("disableScissor") - 1).equals("flushIfBatching")
                        && clipped.contains("push") && clipped.contains("pop"),
                "native and custom batches flush within the matching clip window");
        check(calls(method(view, "renderMetaChip")).contains("renderIconInkFitted"),
                "metadata icons fit their visible MSDF ink");
        metadataAndScroll();
        System.out.println("Configs view checks passed: " + checks);
    }

    private static void metadataAndScroll() throws Exception {
        ConfigsViewComponent view = new ConfigsViewComponent();
        Method modified = ConfigsViewComponent.class.getDeclaredMethod("humanReadableModified", long.class, long.class);
        modified.setAccessible(true);
        Method size = ConfigsViewComponent.class.getDeclaredMethod("humanReadableSize", long.class);
        size.setAccessible(true);
        String previousLocale = Lang.getActive();
        try {
            long now = millis(2026, 12, 2, 15, 0);
            Lang.setActive(Lang.EN);
            check(modified.invoke(view, now, millis(2026, 12, 2, 12, 5)).equals("Today, 12:05"), "same-day compact date");
            check(modified.invoke(view, now, millis(2026, 12, 1, 21, 7)).equals("Yesterday, 21:07"), "previous-day compact date");
            Lang.setActive(Lang.RU);
            check(modified.invoke(view, now, millis(2026, 12, 2, 12, 5)).equals("Сегодня, 12:05"), "Russian today metadata");
            check(modified.invoke(view, now, millis(2026, 12, 1, 21, 7)).equals("Вчера, 21:07"), "Russian yesterday metadata");
            check(modified.invoke(view, now, now - 22 * 60_000L).equals("22 минуты назад"), "Russian relative date");
            check(modified.invoke(view, now, now - 12 * 60_000L).equals("12 минут назад"), "Russian teens");
            Lang.setActive(Lang.EN);
            check(modified.invoke(view, now, now - 22 * 60_000L).equals("22 minutes ago"), "English relative date");
            check(modified.invoke(view, now, 0L).equals("—"), "missing modification time");
            check(size.invoke(view, 1024L).equals("1.0 KB"), "compact size retains stored units");
        } finally {
            Lang.setActive(previousLocale);
        }
        set(view, "open", true);
        set(view, "maxScrollOffset", 120.0F);
        view.mouseScrolled(0, 0, -1);
        check(get(view, "scrollOffset") == 58.0F && get(view, "smoothScrollOffset") == 0.0F,
                "wheel updates one row of target scroll without snapping rendered cards");
        view.mouseScrolled(0, 0, -100);
        check(get(view, "scrollOffset") == 120.0F, "scroll clamps at the last row");
        view.mouseScrolled(0, 0, 100);
        check(get(view, "scrollOffset") == 0.0F, "scroll clamps at the first row");
    }

    private static long millis(int year, int month, int day, int hour, int minute) {
        return LocalDateTime.of(year, month, day, hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private static ClassNode readClass(Class<?> type) throws Exception {
        try (InputStream input = type.getResourceAsStream("/" + type.getName().replace('.', '/') + ".class")) {
            if (input == null) throw new AssertionError("Missing bytecode for " + type);
            ClassNode node = new ClassNode();
            new ClassReader(input).accept(node, 0);
            return node;
        }
    }

    private static Object constant(ClassNode node, String name) {
        return node.fields.stream().filter(field -> field.name.equals(name)).findFirst().orElseThrow().value;
    }

    private static MethodNode method(ClassNode node, String name) {
        return node.methods.stream().filter(method -> method.name.equals(name)).findFirst().orElseThrow();
    }

    private static boolean reads(MethodNode method, String name) {
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof FieldInsnNode field && field.name.equals(name)) return true;
        }
        return false;
    }

    private static List<String> calls(MethodNode method) {
        List<String> names = new ArrayList<>();
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call) names.add(call.name);
        }
        return names;
    }

    private static void set(Object object, String name, Object value) throws Exception {
        Field field = ConfigsViewComponent.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(object, value);
    }

    private static float get(Object object, String name) throws Exception {
        Field field = ConfigsViewComponent.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.getFloat(object);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
