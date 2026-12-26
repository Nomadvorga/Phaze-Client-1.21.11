package vorga.phazeclient.implement.features.modules.hud;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;

/** Store the raw counters so ratios can be recomputed across unequal days. */
final class PvpHistory {
    private static final Gson JSON = new Gson();
    private final Map<String, double[]> days = new TreeMap<>();
    private final double[] session = new double[8];
    private final double[] totals = new double[8];
    private final int recordIndex;
    private Path file;
    private boolean dirty, readOnly;
    private String cachedPeriod;
    private LocalDate cachedDate;

    PvpHistory(int recordIndex) { this.recordIndex = recordIndex; }

    void open(Path path) {
        if (file != null) return;
        file = path;
        if (Files.notExists(path)) return;
        try (var reader = Files.newBufferedReader(path)) {
            Map<String, double[]> saved = JSON.fromJson(reader, new TypeToken<Map<String, double[]>>() {}.getType());
            if (saved == null) throw new IOException("Empty history");
            for (var entry : saved.entrySet()) {
                LocalDate.parse(entry.getKey());
                double[] row = entry.getValue();
                if (row == null || row.length != session.length || Arrays.stream(row).anyMatch(v -> !Double.isFinite(v) || v < 0)) {
                    throw new IOException("Invalid statistic");
                }
            }
            saved.forEach((date, row) -> merge(days.computeIfAbsent(date, k -> new double[session.length]), row));
            cachedPeriod = null;
        } catch (IOException | RuntimeException ex) {
            readOnly = true;
            LoggerFactory.getLogger(PvpHistory.class).warn("Keeping unreadable statistics file intact: {}", path, ex);
        }
    }

    void flush() {
        if (!dirty || readOnly || file == null) return;
        try {
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, JSON.toJson(days));
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            dirty = false;
        } catch (IOException ex) {
            LoggerFactory.getLogger(PvpHistory.class).warn("Could not save statistics to {}", file, ex);
        }
    }

    void resetSession() { Arrays.fill(session, 0); }

    void record(LocalDate date, int index, double amount) {
        if (!Double.isFinite(amount) || amount <= 0) return;
        double[] day = days.computeIfAbsent(date.toString(), k -> new double[session.length]);
        update(day, index, amount);
        update(session, index, amount);
        cachedPeriod = null;
        dirty = true;
    }

    private void update(double[] row, int index, double value) {
        row[index] = index == recordIndex ? Math.max(row[index], value) : row[index] + value;
    }

    private void merge(double[] target, double[] source) {
        for (int i = 0; i < source.length; i++) update(target, i, source[i]);
    }

    double[] select(String period, LocalDate today) {
        if (period.equals("Session")) return session;
        if (period.equals(cachedPeriod) && today.equals(cachedDate)) return totals;
        LocalDate start = switch (period) {
            case "Week" -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case "Month" -> today.withDayOfMonth(1);
            case "Year" -> today.withDayOfYear(1);
            case "All Time" -> LocalDate.MIN;
            default -> today;
        };
        Arrays.fill(totals, 0);
        days.forEach((date, row) -> {
            LocalDate day = LocalDate.parse(date);
            if (!day.isBefore(start) && !day.isAfter(today)) merge(totals, row);
        });
        cachedDate = today;
        cachedPeriod = period;
        return totals;
    }
}
