package de.firetail.compat.movebank.mirror.mcp.tools;

import de.firetail.compat.movebank.mirror.mcp.index.Derive;
import de.firetail.compat.movebank.mirror.mcp.index.Derive.Fate;
import de.firetail.compat.movebank.mirror.mcp.index.MetadataIndex;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Individual;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Study;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Tools over the in-memory metadata index: questions across all studies, answered without event data. */
@Service
public class MetadataTools {

    static final int TOP_TAXA = 15;

    private final MetadataIndex index;

    public MetadataTools(MetadataIndex index) {
        this.index = index;
    }

    @Tool(description = """
            Overview of the whole mirror from its metadata, in one call: how many studies,
            individuals, deployments and tags; the top taxa; studies per start year; sensor
            types; license types; what is recorded about the animals' fate and sex. Call this
            first when the user asks what data they have.

            How values are derived (say so when you use them):
            - Taxa are Latin names (taxon_canonical_name).
            - events are Movebank's own counts: located events within deployments only. Acceleration
              and other non-location data are NOT included, so never present them as "all data".
            - fate: dead = a mortality type other than "unknown" or a mortality date, or a deployment
              ended "dead" or "dead/fall-off"; dead_unclear = mortality type "unknown" only;
              other_end = another deployment end (removal, transmission-end, ...); unrecorded =
              nothing recorded. "unrecorded" does NOT mean alive: no field records that.
            - sex: unknown covers both blank and "u".
            - time range and studies_per_start_year use only timestamps between 1980 and today; others
              are counted as implausible (data errors, or very early studies: check before quoting).
              The time range uses only individuals with both first and last timestamp.
            - sensor_types_by_studies counts a study once per sensor type it has, so the counts add
              up to more than the number of studies.
            - license_records_without_metadata: accepted-license records of studies whose metadata
              is not in the mirror; they are not part of any other number.""")
    public Object mirror_overview() {
        MetadataIndex.Snapshot snap;
        try {
            snap = index.snapshot();
        } catch (IllegalStateException e) {
            return Map.of("error", String.valueOf(e.getMessage()));
        }
        return overview(snap);
    }

    static final String IMPLAUSIBLE_YEAR = "implausible (before " + Derive.FIRST_PLAUSIBLE_YEAR + " or future)";

    static Map<String, Object> overview(MetadataIndex.Snapshot snap) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        long individuals = 0, deployments = 0, tags = 0;
        long eventSum = 0, individualsWithEvents = 0, locatedSum = 0, studiesWithLocated = 0;
        long implausible = 0, partial = 0, noTimestamps = 0, noTaxon = 0;
        String first = null, last = null;
        Map<String, long[]> taxa = new HashMap<>(); // taxon → {individuals, studies}
        Map<String, Long> fate = new LinkedHashMap<>(), sex = new LinkedHashMap<>();
        for (Fate f : Fate.values()) fate.put(f.label(), 0L);
        for (String s : List.of("f", "m", "unknown")) sex.put(s, 0L);
        Map<String, Long> perYear = new TreeMap<>(), sensors = new HashMap<>(), licenses = new HashMap<>();

        for (StudyIndex si : snap.studies().values()) {
            Study st = si.study();
            individuals += si.individuals().size();
            deployments += si.deployments().size();
            tags += si.tags().size();
            if (st.nDeployedLocations() != null) {
                locatedSum += st.nDeployedLocations();
                studiesWithLocated++;
            }
            String year = st.firstTimestamp() == null ? "unknown"
                    : Derive.plausibleTimestamp(st.firstTimestamp(), today) ? st.firstTimestamp().substring(0, 4)
                    : IMPLAUSIBLE_YEAR;
            perYear.merge(year, 1L, Long::sum);
            for (String s : st.sensorTypes()) sensors.merge(s, 1L, Long::sum);
            licenses.merge(st.licenseType() == null ? "unknown" : st.licenseType(), 1L, Long::sum);

            Set<String> taxaInStudy = new HashSet<>();
            for (Individual i : si.individuals()) {
                if (i.nEvents() != null && i.nEvents() > 0) {
                    eventSum += i.nEvents();
                    individualsWithEvents++;
                }
                switch (i.timestampStatus(today)) {
                    case NONE -> noTimestamps++;
                    case IMPLAUSIBLE -> implausible++;
                    case PARTIAL -> partial++;
                    case OK -> {
                        if (first == null || i.firstTimestamp().compareTo(first) < 0) first = i.firstTimestamp();
                        if (last == null || i.lastTimestamp().compareTo(last) > 0) last = i.lastTimestamp();
                    }
                }
                fate.merge(i.fate().label(), 1L, Long::sum);
                sex.merge(i.sex(), 1L, Long::sum);
                if (i.taxon() == null) {
                    noTaxon++;
                } else {
                    taxa.computeIfAbsent(i.taxon(), k -> new long[2])[0]++;
                    if (taxaInStudy.add(i.taxon())) taxa.get(i.taxon())[1]++;
                }
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> studies = new LinkedHashMap<>();
        studies.put("total", snap.studies().size());
        studies.put("with_event_data", snap.withEventData().size());
        studies.put("license_records_without_metadata", snap.licenseOnly().size());
        out.put("studies", studies);
        out.put("individuals", individuals);
        out.put("deployments", deployments);
        out.put("tags", tags);

        Map<String, Object> events = new LinkedHashMap<>();
        events.put("located_events_of_individuals", eventSum);
        events.put("individuals_with_located_events", individualsWithEvents);
        events.put("located_events_of_studies", locatedSum);
        events.put("studies_with_located_count", studiesWithLocated);
        events.put("note", "Movebank's event counts cover located events within deployments only; "
                + "acceleration and other non-location data are not counted.");
        out.put("events", events);

        Map<String, Object> time = new LinkedHashMap<>();
        time.put("first", first);
        time.put("last", last);
        time.put("individuals_with_implausible_timestamps", implausible);
        time.put("individuals_with_one_timestamp_missing", partial);
        time.put("individuals_without_timestamps", noTimestamps);
        time.put("plausible_range", Derive.FIRST_PLAUSIBLE_YEAR + " to today");
        out.put("time", time);

        List<Map<String, Object>> top = new ArrayList<>();
        taxa.entrySet().stream()
                .sorted(Comparator.comparingLong((Map.Entry<String, long[]> e) -> -e.getValue()[0])
                        .thenComparing(Map.Entry::getKey))
                .limit(TOP_TAXA)
                .forEach(e -> {
                    Map<String, Object> t = new LinkedHashMap<>();
                    t.put("taxon", e.getKey());
                    t.put("individuals", e.getValue()[0]);
                    t.put("studies", e.getValue()[1]);
                    top.add(t);
                });
        Map<String, Object> taxaOut = new LinkedHashMap<>();
        taxaOut.put("distinct", taxa.size());
        taxaOut.put("individuals_without_taxon", noTaxon);
        taxaOut.put("top_by_individuals", top);
        out.put("taxa", taxaOut);

        out.put("studies_per_start_year", perYear);
        out.put("sensor_types_by_studies", sortedDesc(sensors));
        out.put("license_types", sortedDesc(licenses));
        out.put("fate_of_individuals", fate);
        out.put("sex_of_individuals", sex);
        if (!snap.problems().isEmpty()) out.put("problems", snap.problems());
        return out;
    }

    private static Map<String, Long> sortedDesc(Map<String, Long> m) {
        Map<String, Long> out = new LinkedHashMap<>();
        m.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry::getKey))
                .forEach(e -> out.put(e.getKey(), e.getValue()));
        return out;
    }
}
