package de.firetail.compat.movebank.mirror.mcp.index;

import de.firetail.compat.movebank.mirror.StudyJson;
import de.firetail.compat.movebank.mirror.mcp.index.Derive.Fate;
import de.firetail.compat.movebank.mirror.mcp.index.Derive.TagMassRatio;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static de.firetail.compat.movebank.mirror.mcp.index.Derive.blankToNull;
import static de.firetail.compat.movebank.mirror.mcp.index.Derive.integer;

/**
 * Typed, pre-joined metadata of one study, built from its study JSON. Holds only what the tools use;
 * the raw string maps are dropped after building. Nothing here depends on the current date or on the
 * event files, so an entry stays valid until its JSON changes.
 */
public record StudyIndex(Study study, List<Individual> individuals, List<Deployment> deployments,
                         List<Tag> tags, List<Sensor> sensors, List<Place> places) {

    /**
     * {@code id} is -1 when the JSON has no readable study id. {@code taxa} are the study's taxon_ids plus
     * any other taxon its individuals have, so every tool sees the same taxa for a study.
     */
    public record Study(long id, String name, List<String> taxa, List<String> sensorTypes,
                        Integer nIndividuals, Integer nTags, Integer nDeployments, Long nDeployedLocations,
                        String firstTimestamp, String lastTimestamp, Double mainLat, Double mainLong,
                        String licenseType, String pi, Boolean downloadAccess, String objective,
                        String citation) {}

    public enum TimestampStatus {
        /** both first and last timestamp plausible */
        OK,
        /** one of them missing, the other plausible */
        PARTIAL,
        /** at least one before {@link Derive#FIRST_PLAUSIBLE_YEAR} or in the future, or unreadable */
        IMPLAUSIBLE,
        /** neither recorded */
        NONE
    }

    /** One animal; fate and life stages combine all its deployments. */
    public record Individual(long studyId, long id, String localIdentifier, String nickName, String ringId, String taxon,
                             String sex, List<String> lifeStages, String firstTimestamp, String lastTimestamp,
                             Long nEvents, List<String> sensorTypes, Fate fate,
                             String mortalityType, String mortalityDate, Map<String, String> kinship,
                             List<KinshipLink> kinshipLinks, List<Long> deploymentIds) {

        public TimestampStatus timestampStatus(LocalDate today) {
            if (firstTimestamp == null && lastTimestamp == null) return TimestampStatus.NONE;
            if ((firstTimestamp != null && !Derive.plausibleTimestamp(firstTimestamp, today))
                    || (lastTimestamp != null && !Derive.plausibleTimestamp(lastTimestamp, today))) {
                return TimestampStatus.IMPLAUSIBLE;
            }
            return firstTimestamp == null || lastTimestamp == null ? TimestampStatus.PARTIAL : TimestampStatus.OK;
        }
    }

    /**
     * One deployment of a tag on an animal. Its fate comes from its end type, and for the animal's latest
     * deployment also from the animal's mortality fields (an animal dies once, at the end of its last
     * deployment).
     */
    public record Deployment(long studyId, long id, Long individualId, Long tagId, String localIdentifier,
                             String lifeStage, String endType, Fate fate, Double animalMass,
                             TagMassRatio tagMassRatio, String tagManufacturer, String tagModel,
                             String deployOnTimestamp, String deployOffTimestamp,
                             String firstTimestamp, String lastTimestamp, Long nEvents,
                             List<String> sensorTypes, String studySite) {}

    /**
     * A kinship note token that names another animal of the same study: inferred, never recorded as a link.
     * {@code relation} is the note field of the animal that holds the note ("parents": the target is its
     * parent). {@code match} is "exact" (the token is the whole field, ignoring case) or "word" (a token with a
     * letter and a digit, 3+ characters, is one word of the field, e.g. "HL452" in "Jonas HL452 (3083)").
     * {@code candidates} is how many animals the token matched: above 1, the links of that token are
     * alternatives, not several relatives.
     */
    public record KinshipLink(String relation, String token, long individualId, String localIdentifier,
                              String matchedField, String match, int candidates) {}

    public record Tag(long studyId, long id, String localIdentifier, String manufacturer, String model,
                      Double weight, Long nEvents, Integer nDeployments, List<String> sensorTypes) {}

    public record Sensor(long studyId, long id, Long tagId, String sensorType) {}

    public enum Role {
        STUDY_MAIN, DEPLOY_ON, CAPTURE, DEPLOY_OFF, MORTALITY, BIRTH_HATCH;

        public String label() { return name().toLowerCase(); }
    }

    /** A located point with what it is; individual and deployment ids are null where they don't apply. */
    public record Place(Role role, double lat, double lon, long studyId, Long individualId, Long deploymentId) {}

    static final List<String> KINSHIP_FIELDS = List.of("parents", "offspring", "siblings", "mates");

    /** Builds the index of one study. */
    public static StudyIndex of(StudyJson sj) {
        Map<String, String> s = sj.study == null ? Map.of() : sj.study;
        Long parsedId = integer(s.get("id"));
        long studyId = parsedId == null ? -1 : parsedId;
        List<Place> places = new ArrayList<>();
        double[] main = Derive.location(s.get("main_location_lat"), s.get("main_location_long"));
        if (main != null) places.add(new Place(Role.STUDY_MAIN, main[0], main[1], studyId, null, null));

        Study study = new Study(studyId, str(s.get("name")), list(s.get("taxon_ids")),
                SensorTypes.parseList(s.get("sensor_type_ids")),
                intOrNull(s.get("number_of_individuals")), intOrNull(s.get("number_of_tags")),
                intOrNull(s.get("number_of_deployments")), integer(s.get("number_of_deployed_locations")),
                blankToNull(s.get("timestamp_first_deployed_location")),
                blankToNull(s.get("timestamp_last_deployed_location")),
                main == null ? null : main[0], main == null ? null : main[1],
                blankToNull(s.get("license_type")), blankToNull(s.get("principal_investigator_name")),
                bool(s.get("i_have_download_access")), blankToNull(s.get("study_objective")),
                blankToNull(s.get("citation")));

        Map<Long, Map<String, String>> tagRows = new HashMap<>();
        List<Tag> tags = new ArrayList<>();
        for (Map<String, String> t : rows(sj.tags)) {
            Long id = integer(t.get("id"));
            if (id == null) continue;
            tagRows.put(id, t);
            tags.add(new Tag(studyId, id, blankToNull(t.get("local_identifier")),
                    blankToNull(t.get("manufacturer_name")), blankToNull(t.get("model")),
                    Derive.positive(t.get("weight")), integer(t.get("number_of_events")),
                    intOrNull(t.get("number_of_deployments")), SensorTypes.parseList(t.get("sensor_type_ids"))));
        }

        // The animals' mortality fields, and which deployment is each animal's latest.
        Map<Long, Map<String, String>> individualRows = new HashMap<>();
        for (Map<String, String> i : rows(sj.individuals)) {
            Long id = integer(i.get("id"));
            if (id != null) individualRows.put(id, i);
        }
        Map<Long, Map<String, String>> latestDeployment = new HashMap<>();
        for (Map<String, String> d : rows(sj.deployments)) {
            Long ind = integer(d.get("individual_id"));
            if (ind == null || integer(d.get("id")) == null) continue;
            latestDeployment.merge(ind, d, (a, b) -> laterDeployment(a, b) ? a : b);
        }

        List<Deployment> deployments = new ArrayList<>();
        Map<Long, List<Deployment>> byIndividual = new HashMap<>();
        for (Map<String, String> d : rows(sj.deployments)) {
            Long id = integer(d.get("id"));
            if (id == null) continue;
            Long individualId = integer(d.get("individual_id")), tagId = integer(d.get("tag_id"));
            Map<String, String> t = tagId == null ? Map.of() : tagRows.getOrDefault(tagId, Map.of());
            String endType = blankToNull(d.get("deployment_end_type"));
            Map<String, String> ind = individualId == null ? null : individualRows.get(individualId);
            boolean latest = individualId != null && latestDeployment.get(individualId) == d;
            Fate fate = latest && ind != null
                    ? Derive.fate(ind.get("mortality_type"), ind.get("mortality_date"), endType)
                    : Derive.fate(null, null, endType);
            Deployment dep = new Deployment(studyId, id, individualId, tagId,
                    blankToNull(d.get("local_identifier")), blankToNull(d.get("animal_life_stage")), endType,
                    fate, Derive.positive(d.get("animal_mass")),
                    Derive.tagMassRatio(d.get("tag_mass_total"), t.get("weight"), d.get("animal_mass")),
                    blankToNull(t.get("manufacturer_name")), blankToNull(t.get("model")),
                    blankToNull(d.get("deploy_on_timestamp")), blankToNull(d.get("deploy_off_timestamp")),
                    blankToNull(d.get("timestamp_start")), blankToNull(d.get("timestamp_end")),
                    integer(d.get("number_of_events")), SensorTypes.parseList(d.get("sensor_type_ids")),
                    blankToNull(d.get("study_site")));
            deployments.add(dep);
            if (individualId != null) byIndividual.computeIfAbsent(individualId, k -> new ArrayList<>()).add(dep);
            addPlace(places, Role.DEPLOY_ON, d.get("deploy_on_latitude"), d.get("deploy_on_longitude"), studyId, individualId, id);
            addPlace(places, Role.CAPTURE, d.get("capture_latitude"), d.get("capture_longitude"), studyId, individualId, id);
            addPlace(places, Role.DEPLOY_OFF, d.get("deploy_off_latitude"), d.get("deploy_off_longitude"), studyId, individualId, id);
        }

        List<Individual> individuals = new ArrayList<>();
        for (Map<String, String> i : rows(sj.individuals)) {
            Long id = integer(i.get("id"));
            if (id == null) continue;
            Fate fate = Derive.fate(i.get("mortality_type"), i.get("mortality_date"), null);
            List<String> stages = new ArrayList<>();
            List<Long> depIds = new ArrayList<>();
            for (Deployment d : byIndividual.getOrDefault(id, List.of())) {
                fate = Derive.stronger(fate, d.fate());
                if (d.lifeStage() != null && !stages.contains(d.lifeStage())) stages.add(d.lifeStage());
                depIds.add(d.id());
            }
            Map<String, String> kinship = new LinkedHashMap<>();
            for (String k : KINSHIP_FIELDS) {
                String v = blankToNull(i.get(k));
                if (v != null) kinship.put(k, v);
            }
            individuals.add(new Individual(studyId, id, blankToNull(i.get("local_identifier")),
                    blankToNull(i.get("nick_name")), blankToNull(i.get("ring_id")), blankToNull(i.get("taxon_canonical_name")),
                    Derive.sex(i.get("sex")), List.copyOf(stages),
                    blankToNull(i.get("timestamp_start")), blankToNull(i.get("timestamp_end")),
                    integer(i.get("number_of_events")), SensorTypes.parseList(i.get("sensor_type_ids")), fate,
                    blankToNull(i.get("mortality_type")), blankToNull(i.get("mortality_date")),
                    Collections.unmodifiableMap(kinship), List.of(), List.copyOf(depIds)));
            addPlace(places, Role.MORTALITY, i.get("mortality_latitude"), i.get("mortality_longitude"), studyId, id, null);
            addPlace(places, Role.BIRTH_HATCH, i.get("birth_hatch_latitude"), i.get("birth_hatch_longitude"), studyId, id, null);
        }

        individuals = Kinship.link(individuals);

        List<String> taxa = new ArrayList<>(study.taxa());
        for (Individual i : individuals) if (i.taxon() != null && !taxa.contains(i.taxon())) taxa.add(i.taxon());
        if (taxa.size() > study.taxa().size()) {
            study = new Study(study.id(), study.name(), List.copyOf(taxa), study.sensorTypes(), study.nIndividuals(),
                    study.nTags(), study.nDeployments(), study.nDeployedLocations(), study.firstTimestamp(),
                    study.lastTimestamp(), study.mainLat(), study.mainLong(), study.licenseType(), study.pi(),
                    study.downloadAccess(), study.objective(), study.citation());
        }
        List<Sensor> sensors = new ArrayList<>();
        for (Map<String, String> r : rows(sj.sensors)) {
            Long id = integer(r.get("id"));
            if (id != null) {
                sensors.add(new Sensor(studyId, id, integer(r.get("tag_id")), SensorTypes.normalise(r.get("sensor_type_id"))));
            }
        }
        return new StudyIndex(study, List.copyOf(individuals), List.copyOf(deployments), List.copyOf(tags),
                List.copyOf(sensors), List.copyOf(places));
    }

    /** True when deployment a ends later than b: by end, then start timestamp, then id. */
    private static boolean laterDeployment(Map<String, String> a, Map<String, String> b) {
        int c = compareNullsFirst(endOf(a), endOf(b));
        if (c == 0) c = compareNullsFirst(blankToNull(a.get("timestamp_start")), blankToNull(b.get("timestamp_start")));
        if (c == 0) c = Long.compare(integer(a.get("id")), integer(b.get("id")));
        return c > 0;
    }

    private static String endOf(Map<String, String> d) {
        String end = blankToNull(d.get("deploy_off_timestamp"));
        return end != null ? end : blankToNull(d.get("timestamp_end"));
    }

    private static int compareNullsFirst(String a, String b) {
        if (a == null) return b == null ? 0 : -1;
        return b == null ? 1 : a.compareTo(b);
    }

    private static void addPlace(List<Place> places, Role role, String lat, String lon, long studyId,
                                 Long individualId, Long deploymentId) {
        double[] p = Derive.location(lat, lon);
        if (p != null) places.add(new Place(role, p[0], p[1], studyId, individualId, deploymentId));
    }

    private static List<Map<String, String>> rows(List<Map<String, String>> rows) {
        return rows == null ? List.of() : rows;
    }

    private static List<String> list(String csv) {
        List<String> out = new ArrayList<>();
        if (csv == null) return out;
        for (String p : csv.split(",")) {
            String t = p.trim();
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
        return List.copyOf(out);
    }

    private static String str(String s) {
        return s == null ? "" : s;
    }

    private static Integer intOrNull(String s) {
        Long l = integer(s);
        return l == null ? null : l.intValue();
    }

    private static Boolean bool(String s) {
        if (s == null) return null;
        String t = s.trim().toLowerCase();
        return t.equals("true") ? Boolean.TRUE : t.equals("false") ? Boolean.FALSE : null;
    }
}
