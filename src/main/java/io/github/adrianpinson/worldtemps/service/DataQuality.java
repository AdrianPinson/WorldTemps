package io.github.adrianpinson.worldtemps.service;

import io.github.adrianpinson.worldtemps.model.Reading;
import io.github.adrianpinson.worldtemps.service.DashboardQuery.Location;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** Gaps are calendar days inside each city's own observed span. No values are imputed. */
public record DataQuality(long duplicateRows, long missingDays, int aliasGroups, List<String> examples) {
    private static final class Observations {
        final Set<String> labels = new LinkedHashSet<>();
        final Set<LocalDate> dates = new HashSet<>();
        LocalDate first = LocalDate.MAX, last = LocalDate.MIN;
    }

    public static DataQuality inspect(List<Reading> rows) {
        Map<Location, Observations> groups = new LinkedHashMap<>();
        long duplicates = 0, missing = 0;
        int aliases = 0;
        List<String> examples = new ArrayList<>();
        for (Reading row : rows) {
            Location key = Location.of(row);
            Observations obs = groups.computeIfAbsent(key, ignored -> new Observations());
            obs.labels.add(key.toString());
            if (!obs.dates.add(row.date())) duplicates++;
            if (row.date().isBefore(obs.first)) obs.first = row.date();
            if (row.date().isAfter(obs.last)) obs.last = row.date();
        }
        for (Observations obs : groups.values()) {
            missing += ChronoUnit.DAYS.between(obs.first, obs.last) + 1 - obs.dates.size();
            if (obs.labels.size() > 1) {
                aliases++;
                if (examples.size() < 10) examples.add(String.join(" / ", obs.labels.stream().limit(4).toList()));
            }
        }
        return new DataQuality(duplicates, missing, aliases, List.copyOf(examples));
    }

    public String describe() {
        return "Data quality · All loaded rows\n" + aliasGroups + " locations with spelling variants · "
                + duplicateRows + " extra same-day readings · " + missingDays + " missing days within city spans\n"
                + "Case variants are grouped. Original rows and repeated measurements are retained.\n"
                + String.join("\n", examples);
    }
}
