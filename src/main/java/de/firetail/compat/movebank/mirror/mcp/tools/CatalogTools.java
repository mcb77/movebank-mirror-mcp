package de.firetail.compat.movebank.mirror.mcp.tools;

import de.firetail.compat.movebank.mirror.mcp.index.Derive;
import de.firetail.compat.movebank.mirror.mcp.index.Derive.Fate;
import de.firetail.compat.movebank.mirror.mcp.index.Manufacturers;
import de.firetail.compat.movebank.mirror.mcp.index.MetadataIndex;
import de.firetail.compat.movebank.mirror.mcp.index.SensorTypes;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Deployment;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Individual;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Place;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Role;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Study;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Tag;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.Predicate;

/**
 * Finding studies and listing what is in them, from the metadata index. Every list is paged (see
 * {@link Page}); bad arguments are thrown, so the client sees an MCP error with the message.
 */
@Service
public class CatalogTools {

    private final MetadataIndex index;

    /** Size budget for a page's items in bytes, 0 = none (see {@link Page}). */
    private final int pageBytes;

    public CatalogTools(MetadataIndex index) {
        this(index, "");
    }

    /** @param pageMaxKb the size budget's setting (KB; blank: default; 0: none), see {@link Page#budgetBytes} */
    @Autowired
    public CatalogTools(MetadataIndex index, @Value("${movebank.page.max-kb:}") String pageMaxKb) {
        this.index = index;
        this.pageBytes = Page.budgetBytes(pageMaxKb);
    }

    /** The size budget in bytes (for the wiring test). */
    int pageBytes() {
        return pageBytes;
    }

    private <T> Map<String, Object> page(List<T> all, Integer offset, Integer limit, Function<T, Object> render,
                                         Map<String, ?> before, Map<String, ?> after) {
        return Page.of(all, offset, limit, render, pageBytes, before, after, null);
    }

    private <T> Map<String, Object> page(List<T> all, Integer offset, Integer limit, Function<T, Object> render) {
        return page(all, offset, limit, render, Map.of(), Map.of());
    }

    // ── list_studies ─────────────────────────────────────────────────────

    static final Set<Role> NEAR_ROLES = EnumSet.of(Role.STUDY_MAIN, Role.DEPLOY_ON, Role.CAPTURE, Role.DEPLOY_OFF);

    @Tool(description = """
            List studies in the mirror, one compact row each (id, name, taxa, individuals, located
            events, years, sensor types, license, PI). Paged: {total, offset, returned, next_offset,
            items}; total says how many studies match. All filters are optional and combine with AND.

            - taxon: Latin names only; translate common names to a genus or family yourself
              (stork → Ciconia, albatross → Diomedeidae genera such as Phoebastria, Thalassarche).
            - taxa of a study are its own taxa plus those of its individuals.
            - near: a study matches when its main location or any deployment's deploy-on, capture
              or deploy-off location lies within radius_km. Each hit says which point matched and
              its distance. A study's main location is one point and can misrepresent wide-ranging
              studies, and many deployments have no location at all: near_coverage counts, over
              all studies that passed the other filters, the deployments and studies a near search
              cannot see. Mention it when it is large.
            - years and sort=first/last use only plausible timestamps (1980 to today). A years filter
              needs both ends plausible; other studies are left out and counted
              (excluded_without_plausible_time_range); rows with an implausible range say
              implausible_time_range.
            - An unknown sensor_type or license_type is an error listing the valid values.
            - located_events counts located events within deployments only (Movebank's count), not
              acceleration or other non-location data.
            Use search for free-text questions, get_study for one study's full metadata.""")
    public Map<String, Object> list_studies(
            @ToolParam(required = false, description = "Case-insensitive substring of the study name, a taxon or the PI.")
            String filter,
            @ToolParam(required = false, description = "Substring of a Latin taxon name, e.g. 'Ciconia' or 'Larus fuscus'.")
            String taxon,
            @ToolParam(required = false, description = "Sensor type: name ('GPS'), external id ('acceleration') or numeric id (653).")
            String sensor_type,
            @ToolParam(required = false, description = "Years overlapping the study's data: '2015', or 'from/to' like '2010/2015' (either side may be empty).")
            String years,
            @ToolParam(required = false, description = "Latitude of the point for a 'near' search (with near_long and radius_km).")
            Double near_lat,
            @ToolParam(required = false, description = "Longitude of the point for a 'near' search.")
            Double near_long,
            @ToolParam(required = false, description = "Radius in km for a 'near' search.")
            Double radius_km,
            @ToolParam(required = false, description = "true: only studies you can download.")
            Boolean download_access,
            @ToolParam(required = false, description = "License type, e.g. CC_0, CC_BY, CC_BY_NC.")
            String license_type,
            @ToolParam(required = false, description = "Sort by: name (default, A-Z), individuals (most first), " +
                                                       "events (most first), first (earliest first), last (latest first), " +
                                                       "distance (with near; closest first).")
            String sort,
            @ToolParam(required = false, description = Page.OFFSET_HELP) Integer offset,
            @ToolParam(required = false, description = Page.LIMIT_HELP) Integer limit
    ) {
        MetadataIndex.Snapshot snap = index.snapshot();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Near near = Near.of(near_lat, near_long, radius_km);
        int[] years_ = parseYears(arg(years));
        String sensor = validSensorType(snap, arg(sensor_type));
        String lic = validLicense(snap, arg(license_type));
        String f = lower(arg(filter)), t = lower(arg(taxon));

        List<Hit> hits = new ArrayList<>();
        long withoutTimeRange = 0, unknownAccess = 0;
        long candStudies = 0, candDeployments = 0, candDeploymentsUnlocated = 0, candStudiesUnlocated = 0;
        for (StudyIndex si : snap.studies().values()) {
            Study s = si.study();
            if (f != null && !(contains(s.name(), f) || anyContains(s.taxa(), f) || contains(s.pi(), f))) continue;
            if (t != null && !anyContains(s.taxa(), t)) continue;
            if (sensor != null && !s.sensorTypes().contains(sensor)) continue;
            if (download_access != null) {
                if (s.downloadAccess() == null) {
                    unknownAccess++;
                    continue;
                }
                if (!download_access.equals(s.downloadAccess())) continue;
            }
            if (lic != null && !lic.equals(licenseKey(s.licenseType()))) continue;
            if (years_ != null) {
                Integer from = year(plausible(s.firstTimestamp(), today)), to = year(plausible(s.lastTimestamp(), today));
                if (from == null || to == null) { // a range needs both ends plausible
                    withoutTimeRange++;
                    continue;
                }
                if (to < years_[0] || from > years_[1]) continue;
            }
            Map<String, Object> nearHit = null;
            if (near != null) {
                Set<Long> located = new HashSet<>();
                boolean anyPlace = false;
                for (Place p : si.places()) {
                    if (!NEAR_ROLES.contains(p.role())) continue;
                    anyPlace = true;
                    if (p.deploymentId() != null) located.add(p.deploymentId());
                }
                candStudies++;
                candDeployments += si.deployments().size();
                candDeploymentsUnlocated += si.deployments().stream().filter(d -> !located.contains(d.id())).count();
                if (!anyPlace) candStudiesUnlocated++;
                Place best = null;
                double bestKm = Double.MAX_VALUE;
                for (Place p : si.places()) {
                    if (!NEAR_ROLES.contains(p.role())) continue;
                    double km = Derive.distanceKm(near.lat, near.lon, p.lat(), p.lon());
                    if (km <= near.radiusKm && km < bestKm) {
                        best = p;
                        bestKm = km;
                    }
                }
                if (best == null) continue;
                nearHit = new LinkedHashMap<>();
                nearHit.put("matched", best.role().label());
                nearHit.put("distance_km", Math.round(bestKm * 10) / 10.0);
            }
            hits.add(new Hit(si, nearHit, nearHit == null ? 0 : (double) nearHit.get("distance_km")));
        }

        String by = sort == null || sort.isBlank() ? "name" : sort.trim().toLowerCase(Locale.ROOT);
        Comparator<Hit> order = switch (by) {
            case "name" -> Comparator.comparing((Hit h) -> h.si().study().name().toLowerCase(Locale.ROOT));
            case "individuals" -> Comparator.comparingInt((Hit h) -> -h.si().individuals().size());
            case "events" -> Comparator.comparingLong((Hit h) -> -nz(h.si().study().nDeployedLocations()));
            case "first" -> Comparator.comparing((Hit h) -> plausible(h.si().study().firstTimestamp(), today),
                    Comparator.nullsLast(Comparator.naturalOrder()));
            case "last" -> Comparator.comparing((Hit h) -> plausible(h.si().study().lastTimestamp(), today),
                    Comparator.nullsLast(Comparator.reverseOrder()));
            case "distance" -> {
                if (near == null) throw new IllegalArgumentException("sort=distance needs near_lat, near_long and radius_km");
                yield Comparator.comparingDouble(Hit::distance);
            }
            default -> throw new IllegalArgumentException("unknown sort '" + sort
                    + "'; use name, individuals, events, first, last or distance");
        };
        hits.sort(order.thenComparingLong(h -> h.si().study().id()));

        Map<String, Object> after = new LinkedHashMap<>();
        if (years_ != null) after.put("excluded_without_plausible_time_range", withoutTimeRange);
        if (download_access != null) after.put("excluded_unknown_download_access", unknownAccess);
        if (near != null) {
            Map<String, Object> cov = new LinkedHashMap<>();
            cov.put("candidate_studies", candStudies);
            cov.put("candidate_studies_without_any_location", candStudiesUnlocated);
            cov.put("candidate_deployments", candDeployments);
            cov.put("candidate_deployments_without_any_location", candDeploymentsUnlocated);
            after.put("near_coverage", cov);
        }
        return page(hits, offset, limit, h -> {
            Map<String, Object> row = studyRow(h.si(), today);
            if (h.near() != null) row.put("near", h.near());
            return row;
        }, Map.of(), after);
    }

    private record Hit(StudyIndex si, Map<String, Object> near, double distance) {}

    record Near(double lat, double lon, double radiusKm) {
        static Near of(Double lat, Double lon, Double radiusKm) {
            if (lat == null && lon == null && radiusKm == null) return null;
            if (lat == null || lon == null || radiusKm == null) {
                throw new IllegalArgumentException("a near search needs all of near_lat, near_long and radius_km");
            }
            if (lat < -90 || lat > 90 || lon < -180 || lon > 180) {
                throw new IllegalArgumentException("near_lat must be -90..90 and near_long -180..180");
            }
            if (!(radiusKm > 0) || radiusKm > 20_000) throw new IllegalArgumentException("radius_km must be between 0 and 20000");
            return new Near(lat, lon, radiusKm);
        }
    }

    /** The normalised sensor type, or null; an error listing the types in the mirror when unknown. */
    static String validSensorType(MetadataIndex.Snapshot snap, String sensorType) {
        if (sensorType == null) return null;
        String n = SensorTypes.normalise(sensorType);
        Set<String> seen = new TreeSet<>();
        for (StudyIndex si : snap.studies().values()) seen.addAll(si.study().sensorTypes());
        if (!seen.contains(n)) {
            throw new IllegalArgumentException("no study in the mirror has sensor type '" + sensorType
                    + "'; the mirror has: " + String.join(", ", seen));
        }
        return n;
    }

    /** The license key (upper case, '_' for '-' and spaces), or null; an error listing the mirror's types when unknown. */
    static String validLicense(MetadataIndex.Snapshot snap, String licenseType) {
        if (licenseType == null) return null;
        String k = licenseKey(licenseType);
        Set<String> seen = new TreeSet<>();
        for (StudyIndex si : snap.studies().values()) {
            if (si.study().licenseType() != null) seen.add(licenseKey(si.study().licenseType()));
        }
        if (!seen.contains(k)) {
            throw new IllegalArgumentException("no study in the mirror has license type '" + licenseType
                    + "'; the mirror has: " + String.join(", ", seen));
        }
        return k;
    }

    static String licenseKey(String s) {
        return s == null ? null : s.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
    }

    /** "2015" or "from/to" (either side empty) → {from, to}; null for no filter. */
    static int[] parseYears(String years) {
        if (years == null || years.isBlank()) return null;
        String[] parts = years.trim().split("/", -1);
        if (parts.length > 2) throw new IllegalArgumentException("years must be '2015' or 'from/to', got '" + years + "'");
        Integer from = yearArg(parts[0]), to = parts.length == 1 ? from : yearArg(parts[1]);
        if (from == null && to == null) throw new IllegalArgumentException("years must name at least one year, got '" + years + "'");
        int f = from == null ? Integer.MIN_VALUE : from, t = to == null ? Integer.MAX_VALUE : to;
        if (f > t) throw new IllegalArgumentException("years: " + f + " is after " + t);
        return new int[]{f, t};
    }

    private static Integer yearArg(String s) {
        String t = s.trim();
        if (t.isEmpty()) return null;
        if (!t.matches("\\d{4}")) throw new IllegalArgumentException("years: '" + t + "' is not a year like 2015");
        return Integer.parseInt(t);
    }

    /** The compact study row shared by list_studies and search. */
    static Map<String, Object> studyRow(StudyIndex si, LocalDate today) {
        Study s = si.study();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", s.id());
        row.put("name", s.name());
        put(row, "taxa", s.taxa());
        row.put("individuals", si.individuals().size());
        put(row, "located_events", s.nDeployedLocations());
        put(row, "years", yearRange(s.firstTimestamp(), s.lastTimestamp()));
        if ((s.firstTimestamp() != null && plausible(s.firstTimestamp(), today) == null)
                || (s.lastTimestamp() != null && plausible(s.lastTimestamp(), today) == null)) {
            row.put("implausible_time_range", true);
        }
        put(row, "sensor_types", s.sensorTypes());
        put(row, "license", s.licenseType());
        put(row, "pi", s.pi());
        return row;
    }

    // ── search ───────────────────────────────────────────────────────────

    /** Searched fields with their weight for ranking, in the order matched_in lists them. */
    enum Field {
        NAME(3), TAXA(2), PI(2), OBJECTIVE(1), CITATION(1), STUDY_SITE(1), INDIVIDUALS(1);

        final int weight;

        Field(int weight) { this.weight = weight; }

        String label() { return name().toLowerCase(Locale.ROOT); }
    }

    @Tool(description = """
            Free-text search over studies: the words of the query are matched (case-insensitive,
            as substrings) against study name, taxa (the study's and its individuals'), PI,
            objective, citation, study sites, and the individuals' local identifiers, nicknames and
            ring ids. Numbers and short words match as text too ("2015" finds a citation or an
            identifier, it is not a year filter): for years use list_studies(years=...). Studies matching ALL words come first,
            ranked by where they matched (name highest); if no study matches all words, studies
            matching some are returned and match is "some_words". Each row is the compact study row
            of list_studies plus matched_in (which fields matched) and, when individuals matched,
            matched_individuals_total and up to 5 examples. Paged like list_studies.
            Taxa are Latin names: search 'Ciconia', not 'stork', or search both.""")
    public Map<String, Object> search(
            @ToolParam(description = "Words to look for, e.g. 'Galapagos albatross', 'Wikelski', 'Ciconia Spain'.")
            String query,
            @ToolParam(required = false, description = Page.OFFSET_HELP) Integer offset,
            @ToolParam(required = false, description = Page.LIMIT_HELP) Integer limit
    ) {
        List<String> words = words(query);
        if (words.isEmpty()) throw new IllegalArgumentException("search query has no words");
        MetadataIndex.Snapshot snap = index.snapshot();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);

        List<Match> all = new ArrayList<>(), some = new ArrayList<>();
        for (StudyIndex si : snap.studies().values()) {
            Match m = match(si, words);
            if (m.wordsMatched() == words.size()) all.add(m);
            else if (m.wordsMatched() > 0) some.add(m);
        }
        boolean allWords = !all.isEmpty();
        List<Match> hits = allWords ? all : some;
        hits.sort(Comparator.comparingInt((Match m) -> -m.wordsMatched())
                .thenComparingInt(m -> -m.score())
                .thenComparingLong(m -> m.si().study().id()));
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("match", allWords ? "all_words" : hits.isEmpty() ? "none" : "some_words");
        before.put("words", words);
        return page(hits, offset, limit, m -> {
            Map<String, Object> row = studyRow(m.si(), today);
            row.put("matched_in", m.fields().stream().map(Field::label).toList());
            if (m.individualsTotal() > 0) {
                row.put("matched_individuals_total", m.individualsTotal());
                row.put("matched_individuals", m.individuals());
            }
            return row;
        }, before, Map.of());
    }

    private record Match(StudyIndex si, int wordsMatched, int score, Set<Field> fields, List<String> individuals,
                         int individualsTotal) {}

    static List<String> words(String query) {
        List<String> out = new ArrayList<>();
        if (query == null) return out;
        for (String w : query.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (!w.isEmpty() && !out.contains(w)) out.add(w);
        }
        return out;
    }

    private static Match match(StudyIndex si, List<String> words) {
        Study s = si.study();
        Set<String> sites = new LinkedHashSet<>();
        for (Deployment d : si.deployments()) if (d.studySite() != null) sites.add(d.studySite());
        Set<Field> fields = EnumSet.noneOf(Field.class);
        Set<String> individuals = new LinkedHashSet<>();
        Set<Long> individualIds = new HashSet<>();
        int matched = 0, score = 0;
        for (String w : words) {
            int best = 0;
            if (contains(s.name(), w)) { fields.add(Field.NAME); best = Math.max(best, Field.NAME.weight); }
            if (anyContains(s.taxa(), w)) { fields.add(Field.TAXA); best = Math.max(best, Field.TAXA.weight); }
            if (contains(s.pi(), w)) { fields.add(Field.PI); best = Math.max(best, Field.PI.weight); }
            if (contains(s.objective(), w)) { fields.add(Field.OBJECTIVE); best = Math.max(best, Field.OBJECTIVE.weight); }
            if (contains(s.citation(), w)) { fields.add(Field.CITATION); best = Math.max(best, Field.CITATION.weight); }
            if (anyContains(sites, w)) { fields.add(Field.STUDY_SITE); best = Math.max(best, Field.STUDY_SITE.weight); }
            for (Individual i : si.individuals()) {
                if (contains(i.localIdentifier(), w) || contains(i.nickName(), w) || contains(i.ringId(), w)) {
                    fields.add(Field.INDIVIDUALS);
                    best = Math.max(best, Field.INDIVIDUALS.weight);
                    individualIds.add(i.id());
                    if (individuals.size() < 5) individuals.add(label(i));
                }
            }
            if (best > 0) {
                matched++;
                score += best;
            }
        }
        return new Match(si, matched, score, fields, List.copyOf(individuals), individualIds.size());
    }

    private static String label(Individual i) {
        String id = i.localIdentifier() != null ? i.localIdentifier() : String.valueOf(i.id());
        return i.nickName() != null && !i.nickName().equals(id) ? id + " (" + i.nickName() + ")" : id;
    }

    // ── list_entities ────────────────────────────────────────────────────

    @Tool(description = """
            List the individuals, deployments, tags or sensors of one study, paged like list_studies.
            Individuals: id, local identifier, nickname, taxon, sex (f/m/unknown), life stages,
            first/last timestamp with timestamp_status (ok, partial, implausible, none), located
            events, sensor types, fate, mortality type/date, kinship notes (free text) with
            kinship_links_inferred (see find_individuals), deployment ids, ring id. Deployments: tag and individual, deploy on/off, end type, fate,
            animal mass, tag mass ratio with its source, tag manufacturer/model (with
            tag_manufacturer_normalised when spellings of one maker are merged), study site. Tags:
            manufacturer with manufacturer_normalised likewise.
            Filters (optional, AND): sex and taxon for individuals; fate and time_window for
            individuals and deployments.
            fate: dead = mortality recorded (type other than "unknown", or a date) or the deployment
            ended "dead"/"dead/fall-off"; dead_unclear = mortality type "unknown" only; other_end =
            another end type; unrecorded = nothing recorded, which does NOT mean alive.
            A deployment carries the animal's mortality only if it is the animal's latest one.
            time_window and sort=first/last use only plausible timestamps (1980 to today); a
            time_window needs both ends plausible, others are left out and counted.""")
    public Map<String, Object> list_entities(
            @ToolParam(description = "Numeric Movebank study id.")
            long study_id,
            @ToolParam(description = "One of: individuals, deployments, tags, sensors (singular also accepted).")
            String type,
            @ToolParam(required = false, description = "Individuals only: f, m or unknown.")
            String sex,
            @ToolParam(required = false, description = "Individuals only: substring of the Latin taxon name.")
            String taxon,
            @ToolParam(required = false, description = "Individuals and deployments: dead, dead_unclear, other_end or unrecorded.")
            String fate,
            @ToolParam(required = false, description = "Individuals and deployments: only those whose first..last timestamp " +
                                                       "overlaps this UTC window 'from/to', e.g. '2015-03-01/2015-05-31'; " +
                                                       "either side may be empty. Entities without timestamps are left out and counted.")
            String time_window,
            @ToolParam(required = false, description = "Sort by: id (default), events (most first), first (earliest first), last (latest first).")
            String sort,
            @ToolParam(required = false, description = Page.OFFSET_HELP) Integer offset,
            @ToolParam(required = false, description = Page.LIMIT_HELP) Integer limit
    ) {
        sex = arg(sex);
        taxon = arg(taxon);
        fate = arg(fate);
        time_window = arg(time_window);
        sort = arg(sort);
        String norm = type == null ? "" : type.trim().toLowerCase(Locale.ROOT).replaceAll("s$", "");
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        if (!List.of("individual", "deployment", "tag", "sensor").contains(norm)) {
            throw new IllegalArgumentException("unknown type '" + type + "'; use individuals, deployments, tags or sensors");
        }
        StudyIndex si = index.snapshot().studies().get(study_id);
        if (si == null) throw new IllegalArgumentException("study " + study_id + " is not in the mirror");

        boolean ind = norm.equals("individual"), dep = norm.equals("deployment");
        if ((sex != null || taxon != null) && !ind) throw new IllegalArgumentException("sex and taxon filter individuals only");
        if ((fate != null || time_window != null) && !(ind || dep)) {
            throw new IllegalArgumentException("fate and time_window filter individuals and deployments only");
        }
        String sexF = sex == null ? null : sex.trim().toLowerCase(Locale.ROOT);
        if (sexF != null && !List.of("f", "m", "unknown").contains(sexF)) {
            throw new IllegalArgumentException("sex must be f, m or unknown");
        }
        Fate fateF = fate == null ? null : parseFate(fate);
        String taxonF = lower(taxon);
        String[] window = time_window == null ? null : MovebankTools.parseTimeWindow(time_window);
        String by = sort == null || sort.isBlank() ? "id" : sort.trim().toLowerCase(Locale.ROOT);
        if (!List.of("id", "events", "first", "last").contains(by)) {
            throw new IllegalArgumentException("unknown sort '" + sort + "'; use id, events, first or last");
        }
        if (!by.equals("id") && !(ind || dep) && !(by.equals("events") && norm.equals("tag"))) {
            throw new IllegalArgumentException("sort=" + by + " does not apply to " + norm + "s");
        }
        long[] withoutTimestamps = {0};
        // read after each case's filter has run, so its count is final when the page is assembled
        Supplier<Map<String, Object>> after = () -> window == null ? Map.of()
                : Map.of("excluded_without_plausible_timestamps", withoutTimestamps[0]);
        Map<String, Object> page;
        switch (norm) {
            case "individual" -> {
                List<Individual> rows = filter(si.individuals(), i ->
                        (sexF == null || sexF.equals(i.sex()))
                        && (taxonF == null || contains(i.taxon(), taxonF))
                        && (fateF == null || fateF == i.fate())
                        && (window == null || overlaps(plausible(i.firstTimestamp(), today),
                                plausible(i.lastTimestamp(), today), window, withoutTimestamps)));
                rows.sort(entityOrder(by, Individual::id, Individual::nEvents,
                        i -> plausible(i.firstTimestamp(), today), i -> plausible(i.lastTimestamp(), today)));
                page = page(rows, offset, limit, i -> individualRow(i, today), Map.of(), after.get());
            }
            case "deployment" -> {
                List<Deployment> rows = filter(si.deployments(), d ->
                        (fateF == null || fateF == d.fate())
                        && (window == null || overlaps(plausible(d.firstTimestamp(), today),
                                plausible(d.lastTimestamp(), today), window, withoutTimestamps)));
                rows.sort(entityOrder(by, Deployment::id, Deployment::nEvents,
                        d -> plausible(d.firstTimestamp(), today), d -> plausible(d.lastTimestamp(), today)));
                page = page(rows, offset, limit, CatalogTools::deploymentRow, Map.of(), after.get());
            }
            case "tag" -> {
                List<Tag> rows = new ArrayList<>(si.tags());
                rows.sort(entityOrder(by, Tag::id, Tag::nEvents, t -> null, t -> null));
                page = page(rows, offset, limit, CatalogTools::tagRow, Map.of(), after.get());
            }
            default -> {
                List<StudyIndex.Sensor> rows = new ArrayList<>(si.sensors());
                rows.sort(Comparator.comparingLong(StudyIndex.Sensor::id));
                page = page(rows, offset, limit, s -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", s.id());
                    put(m, "tag_id", s.tagId());
                    put(m, "sensor_type", s.sensorType());
                    return m;
                }, Map.of(), after.get());
            }
        }
        return page;
    }

    static Fate parseFate(String s) {
        for (Fate f : Fate.values()) if (f.label().equals(s.trim().toLowerCase(Locale.ROOT))) return f;
        throw new IllegalArgumentException("fate must be dead, dead_unclear, other_end or unrecorded; there is no 'alive'");
    }

    /**
     * True when first..last overlaps the window {from, to} (Movebank-format prefixes; 'to' includes
     * everything that starts with it). A range needs both ends: with either missing (or implausible, so
     * passed in as null), false and counted.
     */
    static boolean overlaps(String first, String last, String[] window, long[] withoutTimestamps) {
        if (first == null || last == null) {
            withoutTimestamps[0]++;
            return false;
        }
        String a = first, b = last;
        boolean afterFrom = window[0] == null || b.compareTo(window[0]) >= 0;
        boolean beforeTo = window[1] == null || a.compareTo(window[1]) <= 0 || a.startsWith(window[1]);
        return afterFrom && beforeTo;
    }

    private static <T> Comparator<T> entityOrder(String by, Function<T, Long> id, Function<T, Long> events,
                                                 Function<T, String> first, Function<T, String> last) {
        Comparator<T> c = switch (by) {
            case "events" -> Comparator.comparingLong((T x) -> -nz(events.apply(x)));
            case "first" -> Comparator.comparing(first, Comparator.nullsLast(Comparator.naturalOrder()));
            case "last" -> Comparator.comparing(last, Comparator.nullsLast(Comparator.reverseOrder()));
            default -> (T a, T b) -> 0;
        };
        return c.thenComparing(id);
    }

    static Map<String, Object> individualRow(Individual i, LocalDate today) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", i.id());
        put(m, "local_identifier", i.localIdentifier());
        put(m, "nick_name", i.nickName());
        put(m, "ring_id", i.ringId());
        put(m, "taxon", i.taxon());
        m.put("sex", i.sex());
        put(m, "life_stages", i.lifeStages());
        put(m, "first", i.firstTimestamp());
        put(m, "last", i.lastTimestamp());
        m.put("timestamp_status", i.timestampStatus(today).name().toLowerCase(Locale.ROOT));
        put(m, "located_events", i.nEvents());
        put(m, "sensor_types", i.sensorTypes());
        m.put("fate", i.fate().label());
        put(m, "mortality_type", i.mortalityType());
        put(m, "mortality_date", i.mortalityDate());
        put(m, "kinship_notes", i.kinship());
        put(m, "kinship_links_inferred", kinshipLinks(i.kinshipLinks()));
        put(m, "deployment_ids", i.deploymentIds());
        return m;
    }

    /** Inferred kinship links as rows; empty list when there are none (put() drops it). */
    static List<Map<String, Object>> kinshipLinks(List<StudyIndex.KinshipLink> links) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (StudyIndex.KinshipLink l : links) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("relation", l.relation());
            m.put("note_token", l.token());
            m.put("individual_id", l.individualId());
            put(m, "local_identifier", l.localIdentifier());
            m.put("matched_on", l.matchedField());
            m.put("match", l.match());
            m.put("candidates", l.candidates());
            out.add(m);
        }
        return out;
    }

    /** The maker's display name when the table merges this spelling with others and names it differently. */
    static void putManufacturer(Map<String, Object> m, String field, String raw) {
        put(m, field, raw);
        String label = Manufacturers.label(Manufacturers.key(raw));
        if (label != null && !label.equals(raw)) m.put(field + "_normalised", label);
    }

    static Map<String, Object> deploymentRow(Deployment d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", d.id());
        put(m, "individual_id", d.individualId());
        put(m, "tag_id", d.tagId());
        put(m, "local_identifier", d.localIdentifier());
        put(m, "deploy_on", d.deployOnTimestamp());
        put(m, "deploy_off", d.deployOffTimestamp());
        put(m, "first", d.firstTimestamp());
        put(m, "last", d.lastTimestamp());
        put(m, "located_events", d.nEvents());
        put(m, "sensor_types", d.sensorTypes());
        put(m, "life_stage", d.lifeStage());
        put(m, "end_type", d.endType());
        m.put("fate", d.fate().label());
        put(m, "animal_mass_g", d.animalMass());
        Derive.TagMassRatio r = d.tagMassRatio();
        if (r.ratio() != null) {
            m.put("tag_mass_ratio", Math.round(r.ratio() * 10000) / 10000.0);
            m.put("tag_mass_source", r.tagMassSource());
        } else {
            m.put("tag_mass_ratio_missing", r.reason());
        }
        putManufacturer(m, "tag_manufacturer", d.tagManufacturer());
        put(m, "tag_model", d.tagModel());
        put(m, "study_site", d.studySite());
        return m;
    }

    static Map<String, Object> tagRow(Tag t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.id());
        put(m, "local_identifier", t.localIdentifier());
        putManufacturer(m, "manufacturer", t.manufacturer());
        put(m, "model", t.model());
        put(m, "weight_g", t.weight());
        put(m, "events", t.nEvents());
        put(m, "deployments", t.nDeployments());
        put(m, "sensor_types", t.sensorTypes());
        return m;
    }

    // ── helpers ──────────────────────────────────────────────────────────

    private static <T> List<T> filter(List<T> rows, Predicate<T> keep) {
        List<T> out = new ArrayList<>();
        for (T r : rows) if (keep.test(r)) out.add(r);
        return out;
    }

    /** Puts the value unless it is null or an empty collection or map: rows stay short. */
    static void put(Map<String, Object> m, String key, Object value) {
        if (value == null) return;
        if (value instanceof Collection<?> c && c.isEmpty()) return;
        if (value instanceof Map<?, ?> mm && mm.isEmpty()) return;
        m.put(key, value);
    }

    /** Blank optional arguments (some clients send "") count as absent. */
    static String arg(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    /** The timestamp when plausible (1980 to today), else null: rule 3. */
    static String plausible(String ts, LocalDate today) {
        return ts != null && Derive.plausibleTimestamp(ts, today) ? ts : null;
    }

    static String lower(String s) {
        return s == null || s.isBlank() ? null : s.trim().toLowerCase(Locale.ROOT);
    }

    static boolean contains(String haystack, String lowerNeedle) {
        return haystack != null && haystack.toLowerCase(Locale.ROOT).contains(lowerNeedle);
    }

    static boolean anyContains(Collection<String> haystacks, String lowerNeedle) {
        for (String h : haystacks) if (contains(h, lowerNeedle)) return true;
        return false;
    }

    private static long nz(Long l) {
        return l == null ? 0 : l;
    }

    static Integer year(String ts) {
        if (ts == null || ts.length() < 4 || !ts.substring(0, 4).matches("\\d{4}")) return null;
        return Integer.parseInt(ts.substring(0, 4));
    }

    static String yearRange(String first, String last) {
        Integer a = year(first), b = year(last);
        if (a == null && b == null) return null;
        if (a == null || b == null || a.equals(b)) return String.valueOf(a != null ? a : b);
        return a + "-" + b;
    }
}
