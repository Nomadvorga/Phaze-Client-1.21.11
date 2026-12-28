package vorga.phazeclient.fps;

import com.sun.jna.Platform;
import com.sun.jna.platform.win32.Shell32Util;
import com.sun.jna.platform.win32.ShlObj;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import org.lwjgl.opengl.GL11C;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class BenchmarkReport {
    private record Row(Scene scene, int enabled, int panels, int laidOut, FrameSample.Stats stats) {}
    private final List<Row> rows = new ArrayList<>();
    private final String environment;

    BenchmarkReport(String environment) { this.environment = environment; }

    BenchmarkReport(MinecraftClient client) {
        var window = client.getWindow();
        var options = client.options;
        environment = "Minecraft " + version("minecraft") + ", Phaze " + version("phaze") + ", Fabric Loader " + version("fabricloader")
                + ", Fabric API " + version("fabric-api") + ".  \n"
                + "Sodium " + version("sodium") + ", Iris " + version("iris") + ", Exordium " + version("exordium") + ".  \n"
                + System.getProperty("os.name") + ", Java " + Runtime.version().feature() + ", CPU "
                + Runtime.getRuntime().availableProcessors() + " логических ядер. GPU "
                + GL11C.glGetString(GL11C.GL_RENDERER) + ".  \n"
                + (window.isFullscreen() ? "Полноэкранный режим, " : "Оконный режим, ")
                + window.getFramebufferWidth() + "×" + window.getFramebufferHeight() + ", GUI ×" + window.getScaleFactor()
                + ", FOV " + options.getFov().getValue() + ", дальность " + options.getViewDistance().getValue()
                + ", симуляция " + options.getSimulationDistance().getValue() + " чанков.  \n"
                + "На время теста запрошены VSync OFF и безлимитный FPS. Драйвер или другие моды могут ограничивать FPS.";
    }

    private static String version(String id) {
        return FabricLoader.getInstance().getModContainer(id)
                .map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("—");
    }

    void add(Scene scene, int enabled, int panels, int laidOut, FrameSample.Stats stats) {
        rows.add(new Row(scene, enabled, panels, laidOut, stats));
    }

    private String markdown(String status, int warmupMs, int measureMs, boolean smoke) {
        var out = new StringBuilder("# Phaze FPS Test\n\n");
        if (smoke) out.append("**Укороченная проверка запуска. Для сравнения FPS не подходит.**\n\n");
        out.append(status).append(" · ").append(rows.size()).append('/').append(Scene.matrix().size())
                .append(" · ").append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))
                .append("\n\n").append(environment).append("\n\n")
                .append("Прогрев каждой сцены от ").append(warmupMs).append(" мс, замер от ").append(measureMs)
                .append(" мс. Одиночный плоский мир, полдень, фиксированная камера, броня, эффекты и инвентарь.\n\n")
                .append("Без HUD выключены модули Phaze. Ванильный интерфейс остаётся. Без фона остаются текст, предметы, карта и модель. ")
                .append("У фона обводка 1, радиус блюра 12, скругление 5 в соответствующих строках. ")
                .append("Панели показывают число панелей с рассчитанными границами в последнем кадре из числа включённых. Часть виджетов зависит от событий.\n\n")
                .append("В разбивке учитываются только панели 2D. Сложные HUD — ")
                .append(String.join(", ", HudSelection.SPECIALIZED.stream().map(HudSelection.Widget::label).toList()))
                .append(". Остальные панели с текстом и простыми значками входят в группу простых. В чате видны предпросмотры, включая таймеры Cooldowns. ")
                .append("Каждый одиночный замер включает общие затраты движка. Складывать их нельзя.\n\n")
                .append("Потеря = среднее двух замеров без HUD вокруг группы минус FPS сцены. Отрицательная потеря означает прирост. ")
                .append("Δ кадра = время кадра со сценой минус среднее время двух контрольных замеров. ")
                .append("Звёздочка (*) отмечает возможный лимит 20 FPS. Если она стоит у сцены или соседнего контроля, разница пропущена. 1% low вычислен по среднему времени медленнейшего 1% кадров. P99 — 99-й процентиль времени кадра.\n");
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            Scene scene = row.scene;
            var s = row.stats;
            if (i == 0 || !scene.mode().equals(rows.get(i - 1).scene.mode())) {
                out.append("\n## ").append(scene.mode()).append("\n\n")
                        .append("| № | Нагрузка | Размер | Модули | Панели | FPS | Потеря FPS | Потеря % | Кадр, мс | Δ кадра, мс | P99, мс | 1% low | Кадры | Время, с |\n")
                        .append("|---:|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|\n");
            }
            String delta = "— | —", extra = "—";
            if (!scene.off()) {
                int l = i - 1, r = i + 1;
                while (l >= 0 && !rows.get(l).scene.off()) l--;
                while (r < rows.size() && !rows.get(r).scene.off()) r++;
                if (l >= 0 && r < rows.size() && rows.get(l).scene.chat() == scene.chat() && rows.get(r).scene.chat() == scene.chat()
                        && !s.capped() && !rows.get(l).stats.capped() && !rows.get(r).stats.capped()) {
                    var before = rows.get(l).stats;
                    var after = rows.get(r).stats;
                    double fps = (before.fps() + after.fps()) / 2;
                    delta = format("%+.1f | %+.1f", fps - s.fps(), 100 * (fps - s.fps()) / fps);
                    extra = format("%+.3f", s.meanMs() - (before.meanMs() + after.meanMs()) / 2);
                }
            }
            out.append(format("| %d | %s | %s | %d | %d/%d | %.1f | %s | %.3f | %s | %.3f | %.1f | %d | %.2f |\n",
                    i + 1, scene.label() + (s.capped() ? " *" : ""), scene.size(), row.enabled, row.laidOut, row.panels,
                    s.fps(), delta, s.meanMs(), extra, s.p99Ms(), s.low(), s.frames(), s.seconds()));
        }
        return out.toString();
    }

    private static String format(String pattern, Object... args) { return String.format(Locale.ROOT, pattern, args); }

    Path save(Path game, String status, int warmup, int measure, boolean smoke) throws IOException {
        String text = markdown(status, warmup, measure, smoke);
        if (!smoke) {
            try {
                Path desktop = Platform.isWindows()
                        ? Path.of(Shell32Util.getFolderPath(ShlObj.CSIDL_DESKTOPDIRECTORY))
                        : Path.of(System.getProperty("user.home"), "Desktop");
                if (desktop.isAbsolute() && Files.isDirectory(desktop)) return writeNew(desktop, text);
            } catch (IOException | RuntimeException | LinkageError failure) {
                FpsTestClient.LOG.warn("Desktop unavailable, saving FPS report in game directory", failure);
            }
        }
        return writeNew(game, text);
    }

    static Path writeNew(Path dir, String text) throws IOException {
        for (int i = 1; i <= 10000; i++) {
            Path target = dir.resolve("Phaze_FPS_Test" + (i == 1 ? "" : "_" + i) + ".md");
            try {
                return Files.writeString(target, text, StandardOpenOption.CREATE_NEW);
            } catch (FileAlreadyExistsException taken) {
                // Never overwrite an earlier test or a file created by the user.
            }
        }
        throw new IOException("No free report name in " + dir);
    }
}
