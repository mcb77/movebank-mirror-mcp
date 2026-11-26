package de.firetail.compat.movebank.mirror.mcp.tools;

import de.firetail.compat.movebank.mirror.mcp.index.Derive;
import de.firetail.compat.movebank.mirror.mcp.index.Derive.Fate;
import de.firetail.compat.movebank.mirror.mcp.index.Manufacturers;
import de.firetail.compat.movebank.mirror.mcp.index.MetadataIndex;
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
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static de.firetail.compat.movebank.mirror.mcp.tools.CatalogTools.anyContains;
import static de.firetail.compat.movebank.mirror.mcp.tools.CatalogTools.arg;
import static de.firetail.compat.movebank.mirror.mcp.tools.CatalogTools.contains;
import static de.firetail.compat.movebank.mirror.mcp.tools.CatalogTools.lower;
import static de.firetail.compat.movebank.mirror.mcp.tools.CatalogTools.plausible;
import static de.firetail.compat.movebank.mirror.mcp.tools.CatalogTools.put;

/**
 * Questions across all studies of the mirror: find animals by what is recorded about them, and count
 * entities by one or two dimensions. Every number comes from the metadata index; every filter on a sparse
 * field says how many animals it left out only because the field was not recorded.
 */
@Service
public class CrossStudyTools {

    private final MetadataIndex index;

    /** Size budget for a page's items in bytes, 0 = none (see {@link Page}). */
    private final int pageBytes;

    public CrossStudyTools(MetadataIndex index) {
        this(index, "");
    }

    /** @param pageMaxKb the size budget's setting (KB; blank: default; 0: none), see {@link Page#budgetBytes} */
    @Autowired
    public CrossStudyTools(MetadataIndex index, @Value("${movebank.page.max-kb:}") String pageMaxKb) {
        this.index = index;
        this.pageBytes = Page.budgetBytes(pageMaxKb);
    }

    /** The size budget in bytes (for the wiring test). */
    int pageBytes() {
        return pageBytes;
    }

    private <T> Map<String, Object> page(List<T> all, Integer offset, Integer limit, Function<T, Object> render,
                                         Map<String, ?> before, Map<String, ?> after, String hint) {
        return Page.of(all, offset, limit, render, pageBytes, before, after, hint);
    }

    private <T> Map<String, Object> page(List<T> all, Integer offset, Integer limit, Function<T, Object> render) {
        return page(all, offset, limit, render, Map.of(), Map.of(), null);
    }

    // ── find_individuals ─────────────────────────────────────────────────

    static final Map<String, Set<Role>> NEAR_WHAT = Map.of(
            "tagging", EnumSet.of(Role.DEPLOY_ON, Role.CAPTURE, Role.DEPLOY_OFF),
            "death", EnumSet.of(Role.MORTALITY),
            "birth", EnumSet.of(Role.BIRTH_HATCH));

    @Tool(description = """
            Find individual animals across ALL studies by what their metadata records. Paged:
            {total, offset, returned, next_offset, items, excluded_not_evaluable, without_sort_value};
            each row has the
            study id and name, the animal's identifiers, taxon, sex, first/last timestamp, span in
            days, located events, fate, mortality, life stages, tag mass ratio and kinship notes.
            All filters optional, combined with AND.

            Rules (say them when they matter for the answer):
            - excluded_not_evaluable counts, per filter, animals that passed every filter that could
              be checked but were left out because this one could not: the field is not recorded,
              or not usable (implausible dates, a tag ratio above 50 %). Each animal is counted once,
              at its first such filter. Large numbers mean the answer covers only part of the data:
              say so.
            - without_sort_value: with sort=span/first/last/tag_mass_ratio, how many hits have no
              value for it; they are sorted to the end. Mention it for "longest"/"heaviest" answers.
            - fate: dead / dead_unclear / other_end / unrecorded; there is no "alive" (unrecorded
              does not mean alive).
            - span_days and time_window use only plausible timestamps (1980 to today) and need both
              first and last. Span is first to last record, not tracking effort: report it with
              located_events.
            - near: near_what = tagging (deploy-on, capture, deploy-off sites; default), death
              (mortality site) or birth (birth/hatch site). Most animals have no such point.
            - min_tag_mass_ratio: the highest evaluable ratio over the animal's deployments (tag
              mass = tag_mass_total, else tag weight; animal mass from the deployment; no ratio when
              either is missing or zero, or above 50 %).
            - kinship notes are free text. kinship_links_inferred are guesses, not recorded links: a
              note token that equals another animal's local identifier, ring id or nickname in the
              same study (match=exact, ignoring case), or a token of 3+ characters with a letter and a
              digit that is one word of such a field (match=word, e.g. "HL452" in "Jonas HL452
              (3083)"). Tokens naming the animal itself or more than 3 animals are not linked. Say
              "inferred" when you use them.
              - Links go one way: from the animal whose note names the other. relation is that
                note's field (relation=parents: the linked animal is this one's parent). An animal
                named only in someone else's note has no link itself; has_kinship_links finds the
                animals holding the notes.
              - candidates > 1: the token matched several animals and its links are alternatives,
                not several relatives. Don't count them as relatives.
            - located_events counts located events within deployments only, not acceleration.""")
    public Map<String, Object> find_individuals(
            @ToolParam(required = false, description = "Substring of the Latin taxon name, e.g. 'Ciconia'.")
            String taxon,
            @ToolParam(required = false, description = "f, m or unknown.")
            String sex,
            @ToolParam(required = false, description = "Substring of a recorded life stage, e.g. 'juvenile' (free text in Movebank).")
            String life_stage,
            @ToolParam(required = false, description = "dead, dead_unclear, other_end or unrecorded.")
            String fate,
            @ToolParam(required = false, description = "UTC window 'from/to' the animal's first..last timestamp must overlap, e.g. '2015-03-01/2015-05-31'.")
            String time_window,
            @ToolParam(required = false, description = "Latitude for a near search (with near_long and radius_km).")
            Double near_lat,
            @ToolParam(required = false, description = "Longitude for a near search.")
            Double near_long,
            @ToolParam(required = false, description = "Radius in km for a near search.")
            Double radius_km,
            @ToolParam(required = false, description = "Which point a near search uses: tagging (default), death or birth.")
            String near_what,
            @ToolParam(required = false, description = "Minimum located events.")
            Long min_events,
            @ToolParam(required = false, description = "Minimum span in days between first and last plausible timestamp.")
            Double min_span_days,
            @ToolParam(required = false, description = "true: only animals with kinship notes (parents, offspring, siblings, mates).")
            Boolean has_kinship_notes,
            @ToolParam(required = false, description = "true: only animals whose own kinship notes link (inferred) to another animal.")
            Boolean has_kinship_links,
            @ToolParam(required = false, description = "Minimum tag-to-body-mass ratio as a fraction, e.g. 0.03 for 3 %.")
            Double min_tag_mass_ratio,
            @ToolParam(required = false, description = "Sort by: events (default, most first), span (longest first), first " +
                                                       "(earliest first), last (latest first), tag_mass_ratio (highest first), " +
                                                       "distance (with near; closest first).")
            String sort,
            @ToolParam(required = false, description = Page.OFFSET_HELP) Integer offset,
            @ToolParam(required = false, description = Page.LIMIT_HELP) Integer limit
    ) {
        MetadataIndex.Snapshot snap = index.snapshot();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        String taxonF = lower(arg(taxon)), stageF = lower(arg(life_stage));
        String sexF = arg(sex) == null ? null : sex.trim().toLowerCase(Locale.ROOT);
        if (sexF != null && !List.of("f", "m", "unknown").contains(sexF)) {
            throw new IllegalArgumentException("sex must be f, m or unknown");
        }
        Fate fateF = arg(fate) == null ? null : CatalogTools.parseFate(fate);
        String[] window = arg(time_window) == null ? null : MovebankTools.parseTimeWindow(time_window);
        CatalogTools.Near near = CatalogTools.Near.of(near_lat, near_long, radius_km);
        String nearKind = arg(near_what) == null ? "tagging" : near_what.trim().toLowerCase(Locale.ROOT);
        Set<Role> nearRoles = NEAR_WHAT.get(nearKind);
        if (nearRoles == null) throw new IllegalArgumentException("near_what must be tagging, death or birth");
        if (arg(near_what) != null && near == null) {
            throw new IllegalArgumentException("near_what needs near_lat, near_long and radius_km");
        }
        if (min_events != null && min_events < 0) throw new IllegalArgumentException("min_events must be 0 or more");
        if (min_span_days != null && min_span_days < 0) throw new IllegalArgumentException("min_span_days must be 0 or more");
        if (min_tag_mass_ratio != null && !(min_tag_mass_ratio > 0 && min_tag_mass_ratio <= Derive.MAX_PLAUSIBLE_TAG_RATIO)) {
            throw new IllegalArgumentException("min_tag_mass_ratio must be a fraction between 0 and 0.5, e.g. 0.03 for 3 %");
        }
        String by = arg(sort) == null ? "events" : sort.trim().toLowerCase(Locale.ROOT);
        if (!List.of("events", "span", "first", "last", "tag_mass_ratio", "distance").contains(by)) {
            throw new IllegalArgumentException("unknown sort '" + sort + "'; use events, span, first, last, tag_mass_ratio or distance");
        }
        if (by.equals("distance") && near == null) {
            throw new IllegalArgumentException("sort=distance needs near_lat, near_long and radius_km");
        }

        Map<String, Long> notEvaluable = new LinkedHashMap<>();
        if (taxonF != null) notEvaluable.put("taxon", 0L);
        if (stageF != null) notEvaluable.put("life_stage", 0L);
        if (window != null) notEvaluable.put("time_window", 0L);
        if (min_span_days != null) notEvaluable.put("min_span_days", 0L);
        if (min_tag_mass_ratio != null) notEvaluable.put("min_tag_mass_ratio", 0L);
        if (near != null) notEvaluable.put("near", 0L);

        List<Animal> hits = new ArrayList<>();
        for (StudyIndex si : snap.studies().values()) {
            Map<Long, Deployment> deployments = new HashMap<>();
            for (Deployment d : si.deployments()) deployments.put(d.id(), d);
            Map<Long, List<Place>> places = new HashMap<>();
            if (near != null) {
                for (Place p : si.places()) {
                    if (p.individualId() != null && nearRoles.contains(p.role())) {
                        places.computeIfAbsent(p.individualId(), k -> new ArrayList<>()).add(p);
                    }
                }
            }
            for (Individual i : si.individuals()) {
                if (sexF != null && !sexF.equals(i.sex())) continue;
                if (fateF != null && fateF != i.fate()) continue;
                if (has_kinship_notes != null && has_kinship_notes == i.kinship().isEmpty()) continue;
                if (has_kinship_links != null && has_kinship_links == i.kinshipLinks().isEmpty()) continue;
                if (min_events != null && (i.nEvents() == null || i.nEvents() < min_events)) continue;
                // sparse filters: a value that fails excludes the animal; a filter that can't be
                // evaluated only counts when every filter that could be evaluated passed
                String unevaluable = null;
                if (taxonF != null) {
                    if (i.taxon() == null) unevaluable = firstOf(unevaluable, "taxon");
                    else if (!contains(i.taxon(), taxonF)) continue;
                }
                if (stageF != null) {
                    if (i.lifeStages().isEmpty()) unevaluable = firstOf(unevaluable, "life_stage");
                    else if (!anyContains(i.lifeStages(), stageF)) continue;
                }
                String first = plausible(i.firstTimestamp(), today), last = plausible(i.lastTimestamp(), today);
                if (window != null) {
                    if (first == null || last == null) unevaluable = firstOf(unevaluable, "time_window");
                    else if (!CatalogTools.overlaps(first, last, window, new long[1])) continue;
                }
                Long span = spanDays(first, last);
                if (min_span_days != null) {
                    if (span == null) unevaluable = firstOf(unevaluable, "min_span_days");
                    else if (span < min_span_days) continue;
                }
                Deployment heaviest = null;
                for (Long depId : i.deploymentIds()) {
                    Deployment d = deployments.get(depId);
                    if (d != null && d.tagMassRatio().ratio() != null
                            && (heaviest == null || d.tagMassRatio().ratio() > heaviest.tagMassRatio().ratio())) {
                        heaviest = d;
                    }
                }
                if (min_tag_mass_ratio != null) {
                    if (heaviest == null) unevaluable = firstOf(unevaluable, "min_tag_mass_ratio");
                    else if (heaviest.tagMassRatio().ratio() < min_tag_mass_ratio) continue;
                }
                Place nearest = null;
                double nearestKm = Double.MAX_VALUE;
                if (near != null) {
                    List<Place> mine = places.getOrDefault(i.id(), List.of());
                    if (mine.isEmpty()) {
                        unevaluable = firstOf(unevaluable, "near");
                    } else {
                        for (Place p : mine) {
                            double km = Derive.distanceKm(near.lat(), near.lon(), p.lat(), p.lon());
                            if (km <= near.radiusKm() && km < nearestKm) {
                                nearest = p;
                                nearestKm = km;
                            }
                        }
                        if (nearest == null) continue;
                    }
                }
                if (unevaluable != null) {
                    notEvaluable.merge(unevaluable, 1L, Long::sum);
                    continue;
                }
                hits.add(new Animal(si.study(), i, first, last, span, heaviest, nearest, nearestKm));
            }
        }

        Function<Animal, Object> sortKey = switch (by) {
            case "span" -> Animal::span;
            case "first" -> Animal::first;
            case "last" -> Animal::last;
            case "tag_mass_ratio" -> a -> a.heaviest();
            default -> null;
        };
        long withoutSortValue = sortKey == null ? 0 : hits.stream().filter(a -> sortKey.apply(a) == null).count();
        Comparator<Animal> order = switch (by) {
            case "span" -> Comparator.comparing(Animal::span, Comparator.nullsLast(Comparator.reverseOrder()));
            case "first" -> Comparator.comparing(Animal::first, Comparator.nullsLast(Comparator.naturalOrder()));
            case "last" -> Comparator.comparing(Animal::last, Comparator.nullsLast(Comparator.reverseOrder()));
            case "tag_mass_ratio" -> Comparator.comparing((Animal a) -> a.heaviest() == null ? null : a.heaviest().tagMassRatio().ratio(),
                    Comparator.nullsLast(Comparator.reverseOrder()));
            case "distance" -> Comparator.comparingDouble(Animal::km);
            default -> Comparator.comparing((Animal a) -> a.individual().nEvents(), Comparator.nullsLast(Comparator.reverseOrder()));
        };
        hits.sort(order.thenComparingLong(a -> a.study().id()).thenComparingLong(a -> a.individual().id()));

        Map<String, Object> after = new LinkedHashMap<>();
        if (!notEvaluable.isEmpty()) after.put("excluded_not_evaluable", notEvaluable);
        if (sortKey != null) after.put("without_sort_value", withoutSortValue);
        // count_by counts the same animals only when the query uses no filter count_by lacks
        boolean countable = arg(life_stage) == null && near_lat == null && near_long == null && radius_km == null
                && min_events == null && min_span_days == null && has_kinship_notes == null
                && has_kinship_links == null && min_tag_mass_ratio == null;
        String hint = countable ? "For counts by study, taxon, sex or fate, count_by (entity=individuals, with the "
                + "same taxon, sex, fate and time_window) answers in one call." : null;
        return page(hits, offset, limit, a -> animalRow(a, today), Map.of(), after, hint);
    }

    private record Animal(Study study, Individual individual, String first, String last, Long span,
                          Deployment heaviest, Place near, double km) {}

    private static String firstOf(String already, String filter) {
        return already != null ? already : filter;
    }

    static Long spanDays(String first, String last) {
        LocalDate a = Derive.date(first), b = Derive.date(last);
        return a == null || b == null ? null : ChronoUnit.DAYS.between(a, b);
    }

    private static Map<String, Object> animalRow(Animal a, LocalDate today) {
        Individual i = a.individual();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("study_id", a.study().id());
        m.put("study_name", a.study().name());
        m.put("id", i.id());
        put(m, "local_identifier", i.localIdentifier());
        put(m, "nick_name", i.nickName());
        put(m, "ring_id", i.ringId());
        put(m, "taxon", i.taxon());
        m.put("sex", i.sex());
        put(m, "first", i.firstTimestamp());
        put(m, "last", i.lastTimestamp());
        StudyIndex.TimestampStatus status = i.timestampStatus(today);
        if (status != StudyIndex.TimestampStatus.OK) m.put("timestamp_status", status.name().toLowerCase(Locale.ROOT));
        put(m, "span_days", a.span());
        put(m, "located_events", i.nEvents());
        m.put("fate", i.fate().label());
        put(m, "mortality_type", i.mortalityType());
        put(m, "mortality_date", i.mortalityDate());
        put(m, "life_stages", i.lifeStages());
        if (a.heaviest() != null) {
            m.put("tag_mass_ratio", Math.round(a.heaviest().tagMassRatio().ratio() * 10000) / 10000.0);
            m.put("tag_mass_source", a.heaviest().tagMassRatio().tagMassSource());
        }
        put(m, "kinship_notes", i.kinship());
        put(m, "kinship_links_inferred", CatalogTools.kinshipLinks(i.kinshipLinks()));
        if (a.near() != null) {
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("matched", a.near().role().label());
            n.put("distance_km", Math.round(a.km() * 10) / 10.0);
            m.put("near", n);
        }
        return m;
    }

    // ── count_by ─────────────────────────────────────────────────────────

    static final String NOT_RECORDED = "not recorded";
    static final String IMPLAUSIBLE = "implausible";
    static final int DEFAULT_TOP = 20, MAX_TOP = 500;

    static final Map<String, List<String>> DIMENSIONS = Map.of(
            "studies", List.of("taxon", "sensor_type", "license", "start_year"),
            "individuals", List.of("taxon", "sex", "fate", "mortality_type", "life_stage", "start_year", "sensor_type", "study"),
            "deployments", List.of("taxon", "sex", "fate", "end_type", "life_stage", "manufacturer", "start_year", "sensor_type", "study"),
            "tags", List.of("manufacturer", "model", "sensor_type", "study"));

    @Tool(description = """
            Count studies, individuals, deployments or tags across ALL studies, grouped by one or two
            dimensions, e.g. individuals by taxon, deployments by manufacturer, individuals by taxon
            and fate. Returns {entity, group_by, total, groups (largest first, top n), other,
            multi_valued, sum_of_counts}.

            Dimensions per entity:
            - studies: taxon, sensor_type, license, start_year
            - individuals: taxon, sex, fate, mortality_type, life_stage, start_year, sensor_type, study
            - deployments: taxon, sex (of the animal), fate, end_type, life_stage, manufacturer,
              start_year, sensor_type, study
            - tags: manufacturer, model, sensor_type, study

            Rules:
            - A missing value is its own group, "not recorded"; start_year outside 1980..today is
              "implausible". Always mention how big "not recorded" is.
            - multi_valued: true when an entity can be in several groups (a study's taxa or sensor
              types, an animal's life stages); then each entity counts once per group and
              sum_of_counts exceeds total. Never add such counts up as if they were animals.
            - fate has no "alive"; life_stage is free text as entered in Movebank.
            - Filters (taxon, sex, fate, sensor_type, study_id, time_window) narrow what is counted;
              total is after filtering. excluded_not_evaluable counts, per filter, entities left out
              because the filter could not be checked (no taxon or sensor type recorded, no plausible
              first and last timestamp): say how big it is, e.g. "of the animals with a recorded
              taxon".
            - time_window: studies, individuals and deployments whose tracking period (first..last
              timestamp; studies: first..last deployed location) overlaps it. That is not proof of
              data inside the window: a 2005-2020 study counts for spring 2015. Only timestamps 1980
              to today count and both ends are needed; excluded_not_evaluable.time_window is often
              larger than total, so say the count covers only entities with a known period.
            - license values are normalised (cc-by and CC_BY are one group).
            - manufacturer groups merge spellings of one maker (case, punctuation, Inc/Ltd/GmbH,
              typos and known abbreviations such as ATS, CTT, BAS); with group_by=manufacturer
              alone, each merged group lists its raw spellings with counts. Not merged when unsure (e.g. "Microwave Technology").""")
    public Map<String, Object> count_by(
            @ToolParam(description = "What to count: studies, individuals, deployments or tags.")
            String entity,
            @ToolParam(description = "One dimension, or two separated by a comma: e.g. 'taxon' or 'taxon,fate'; see the description.")
            String group_by,
            @ToolParam(required = false, description = "Only entities whose taxon contains this (Latin) text.")
            String taxon,
            @ToolParam(required = false, description = "Individuals and deployments: f, m or unknown.")
            String sex,
            @ToolParam(required = false, description = "Individuals and deployments: dead, dead_unclear, other_end or unrecorded.")
            String fate,
            @ToolParam(required = false, description = "Only entities with this sensor type (name, external id or numeric id).")
            String sensor_type,
            @ToolParam(required = false, description = "Only this study.")
            Long study_id,
            @ToolParam(required = false, description = "Studies, individuals, deployments: only those whose first..last timestamp " +
                                                       "overlaps this UTC window 'from/to', e.g. '2015-03-01/2015-05-31'; either side may be empty.")
            String time_window,
            @ToolParam(required = false, description = "How many groups to list (default 20, at most 500); the rest go to 'other'. " +
                                                       "Fewer are listed when the result would pass the server's size budget " +
                                                       "(16 KB unless configured): then size_limited is true.")
            Integer top
    ) {
        String ent = ENTITY_NAMES.getOrDefault(entity == null ? "" : entity.trim().toLowerCase(Locale.ROOT), "");
        List<String> dims = DIMENSIONS.get(ent);
        if (dims == null) throw new IllegalArgumentException("entity must be studies, individuals, deployments or tags");
        List<String> requested = new ArrayList<>();
        if (group_by != null) {
            for (String part : group_by.split(",")) if (!part.isBlank()) requested.add(part);
        }
        if (requested.isEmpty() || requested.size() > 2) {
            throw new IllegalArgumentException("group_by needs one or two dimensions; for " + ent + ": " + String.join(", ", dims));
        }
        List<String> groupBy = new ArrayList<>();
        for (String g : requested) {
            String d = g.trim().toLowerCase(Locale.ROOT);
            if (!dims.contains(d)) {
                throw new IllegalArgumentException("can't group " + ent + " by '" + g + "'; use " + String.join(", ", dims));
            }
            if (groupBy.contains(d)) throw new IllegalArgumentException("group_by names '" + d + "' twice");
            groupBy.add(d);
        }
        int n = top == null ? DEFAULT_TOP : top;
        if (n < 1 || n > MAX_TOP) throw new IllegalArgumentException("top must be between 1 and " + MAX_TOP);
        String taxonF = lower(arg(taxon));
        String sexF = arg(sex) == null ? null : sex.trim().toLowerCase(Locale.ROOT);
        if (sexF != null && !List.of("f", "m", "unknown").contains(sexF)) throw new IllegalArgumentException("sex must be f, m or unknown");
        Fate fateF = arg(fate) == null ? null : CatalogTools.parseFate(fate);
        if (taxonF != null && ent.equals("tags")) throw new IllegalArgumentException("taxon does not filter tags");
        String[] window = arg(time_window) == null ? null : MovebankTools.parseTimeWindow(time_window);
        if (window != null && ent.equals("tags")) throw new IllegalArgumentException("time_window does not filter tags");
        if ((sexF != null || fateF != null) && !(ent.equals("individuals") || ent.equals("deployments"))) {
            throw new IllegalArgumentException("sex and fate filter individuals and deployments only");
        }
        MetadataIndex.Snapshot snap = index.snapshot();
        String sensorF = CatalogTools.validSensorType(snap, arg(sensor_type));
        if (study_id != null && !snap.studies().containsKey(study_id)) {
            throw new IllegalArgumentException("study " + study_id + " is not in the mirror");
        }
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Map<String, Long> notEvaluable = new LinkedHashMap<>();
        if (taxonF != null) notEvaluable.put("taxon", 0L);
        if (sensorF != null) notEvaluable.put("sensor_type", 0L);
        if (window != null) notEvaluable.put("time_window", 0L);
        // manufacturer key → raw spelling → count, for labels and the spellings list
        Map<String, Map<String, Long>> spellings = new HashMap<>();

        // each counted entity → its values per dimension
        List<List<List<String>>> rows = new ArrayList<>();
        for (StudyIndex si : snap.studies().values()) {
            if (study_id != null && si.study().id() != study_id) continue;
            Study s = si.study();
            String studyLabel = s.id() + " " + s.name();
            switch (ent) {
                case "studies" -> {
                    String why = sparse(taxonF, s.taxa(), sensorF, s.sensorTypes(),
                            window, s.firstTimestamp(), s.lastTimestamp(), today);
                    if (why == FAILS) continue;
                    if (why != null) { notEvaluable.merge(why, 1L, Long::sum); continue; }
                    rows.add(values(groupBy, d -> switch (d) {
                        case "taxon" -> orNotRecorded(s.taxa());
                        case "sensor_type" -> orNotRecorded(s.sensorTypes());
                        case "license" -> one(CatalogTools.licenseKey(s.licenseType()));
                        default -> List.of(startYear(s.firstTimestamp(), today));
                    }));
                }
                case "individuals" -> {
                    for (Individual i : si.individuals()) {
                        if (sexF != null && !sexF.equals(i.sex())) continue;
                        if (fateF != null && fateF != i.fate()) continue;
                        String why = sparse(taxonF, i.taxon() == null ? List.of() : List.of(i.taxon()), sensorF, i.sensorTypes(),
                                window, i.firstTimestamp(), i.lastTimestamp(), today);
                        if (why == FAILS) continue;
                        if (why != null) { notEvaluable.merge(why, 1L, Long::sum); continue; }
                        rows.add(values(groupBy, d -> switch (d) {
                            case "taxon" -> one(i.taxon());
                            case "sex" -> List.of(i.sex());
                            case "fate" -> List.of(i.fate().label());
                            case "mortality_type" -> one(i.mortalityType());
                            case "life_stage" -> orNotRecorded(i.lifeStages());
                            case "start_year" -> List.of(startYear(i.firstTimestamp(), today));
                            case "sensor_type" -> orNotRecorded(i.sensorTypes());
                            default -> List.of(studyLabel);
                        }));
                    }
                }
                case "deployments" -> {
                    Map<Long, Individual> animals = new HashMap<>();
                    for (Individual i : si.individuals()) animals.put(i.id(), i);
                    for (Deployment dep : si.deployments()) {
                        Individual i = dep.individualId() == null ? null : animals.get(dep.individualId());
                        String depTaxon = i == null ? null : i.taxon();
                        String depSex = i == null ? "unknown" : i.sex();
                        if (sexF != null && !sexF.equals(depSex)) continue;
                        if (fateF != null && fateF != dep.fate()) continue;
                        String why = sparse(taxonF, depTaxon == null ? List.of() : List.of(depTaxon), sensorF, dep.sensorTypes(),
                                window, dep.firstTimestamp(), dep.lastTimestamp(), today);
                        if (why == FAILS) continue;
                        if (why != null) { notEvaluable.merge(why, 1L, Long::sum); continue; }
                        rows.add(values(groupBy, d -> switch (d) {
                            case "taxon" -> one(depTaxon);
                            case "sex" -> List.of(depSex);
                            case "fate" -> List.of(dep.fate().label());
                            case "end_type" -> one(dep.endType());
                            case "life_stage" -> one(dep.lifeStage());
                            case "manufacturer" -> manufacturer(dep.tagManufacturer(), spellings);
                            case "start_year" -> List.of(startYear(dep.firstTimestamp(), today));
                            case "sensor_type" -> orNotRecorded(dep.sensorTypes());
                            default -> List.of(studyLabel);
                        }));
                    }
                }
                default -> {
                    for (Tag t : si.tags()) {
                        String why = sparse(null, List.of(), sensorF, t.sensorTypes(), null, null, null, today);
                        if (why == FAILS) continue;
                        if (why != null) { notEvaluable.merge(why, 1L, Long::sum); continue; }
                        rows.add(values(groupBy, d -> switch (d) {
                            case "manufacturer" -> manufacturer(t.manufacturer(), spellings);
                            case "model" -> one(t.model());
                            case "sensor_type" -> orNotRecorded(t.sensorTypes());
                            default -> List.of(studyLabel);
                        }));
                    }
                }
            }
        }

        Map<List<String>, Long> counts = new HashMap<>();
        boolean multi = false;
        for (List<List<String>> r : rows) {
            Set<List<String>> combos = new LinkedHashSet<>();
            for (String a : r.get(0)) {
                if (r.size() == 1) combos.add(List.of(a));
                else for (String b : r.get(1)) combos.add(List.of(a, b));
            }
            if (combos.size() > 1) multi = true;
            for (List<String> c : combos) counts.merge(c, 1L, Long::sum);
        }
        List<Map.Entry<List<String>, Long>> sorted = new ArrayList<>(counts.entrySet());
        sorted.sort(Map.Entry.<List<String>, Long>comparingByValue().reversed()
                .thenComparing(e -> String.join("\u0000", e.getKey())));

        List<Map<String, Object>> groups = new ArrayList<>();
        long otherCount = 0, sum = 0;
        for (int k = 0; k < sorted.size(); k++) {
            Map.Entry<List<String>, Long> e = sorted.get(k);
            sum += e.getValue();
            if (k >= n) {
                otherCount += e.getValue();
                continue;
            }
            Map<String, Object> g = new LinkedHashMap<>();
            for (int j = 0; j < groupBy.size(); j++) {
                String v = e.getKey().get(j);
                if (groupBy.get(j).equals("manufacturer") && spellings.containsKey(v)) {
                    Map<String, Long> raw = spellings.get(v);
                    g.put("manufacturer", manufacturerLabel(v, raw));
                    // the spellings are counted over all groups, so only list them when they are this group's
                    if (raw.size() > 1 && groupBy.size() == 1) g.put("manufacturer_spellings", sortedByCount(raw));
                } else {
                    g.put(groupBy.get(j), v);
                }
            }
            g.put("count", e.getValue());
            groups.add(g);
        }
        int listed = groups.size();
        if (pageBytes > 0 && listed > 1 && Page.jsonBytes(countResult(ent, groupBy, rows.size(), sorted.size(), groups,
                sorted.size() - listed, otherCount, multi, sum, notEvaluable, null)) > pageBytes) {
            // everything but the groups, with "other" and the note at their longest: what is left is the groups' share
            Map<String, Object> skeleton = countResult(ent, groupBy, rows.size(), sorted.size(), List.of(),
                    sorted.size(), sum, multi, sum, notEvaluable, countNote(listed, listed, sorted.size()));
            listed = Math.min(Page.fitting(groups, pageBytes - Page.jsonBytes(skeleton)), groups.size() - 1);
        }
        if (listed < groups.size()) {
            for (Map<String, Object> g : groups.subList(listed, groups.size())) otherCount += (Long) g.get("count");
        }
        return countResult(ent, groupBy, rows.size(), sorted.size(), groups.subList(0, listed),
                sorted.size() - listed, otherCount, multi, sum, notEvaluable,
                listed < groups.size() ? countNote(listed, groups.size(), sorted.size() - listed) : null);
    }

    private Map<String, Object> countResult(String ent, List<String> groupBy, long total, int distinct,
                                            List<Map<String, Object>> groups, int otherGroups, long otherCount,
                                            boolean multi, long sum, Map<String, Long> notEvaluable, String note) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("entity", ent);
        out.put("group_by", groupBy);
        out.put("total", total);
        out.put("distinct_groups", distinct);
        out.put("groups", groups);
        if (otherGroups > 0) {
            Map<String, Object> other = new LinkedHashMap<>();
            other.put("groups", otherGroups);
            other.put("count", otherCount);
            out.put("other", other);
        }
        if (note != null) {
            out.put("size_limited", true);
            out.put("note", note);
        }
        out.put("multi_valued", multi);
        out.put("sum_of_counts", sum);
        if (!notEvaluable.isEmpty()) out.put("excluded_not_evaluable", notEvaluable);
        return out;
    }

    private String countNote(int listed, int asked, int otherGroups) {
        return "Listed " + listed + " of the " + asked + " groups asked for (top), at the server's size budget of "
                + Page.budgetText(pageBytes) + "; the other " + otherGroups + " groups are only counted together in "
                + "'other' (count_by has no paging). Group by fewer or coarser dimensions, or count a particular "
                + "group with a filter (e.g. study_id, taxon).";
    }

    static final Map<String, String> ENTITY_NAMES = Map.of(
            "study", "studies", "studies", "studies", "individual", "individuals", "individuals", "individuals",
            "deployment", "deployments", "deployments", "deployments", "tag", "tags", "tags", "tags");

    /** Marker: a sparse filter was checked and failed. */
    private static final String FAILS = "fails";

    /**
     * The taxon and sensor-type filters of count_by: FAILS when a value fails a filter, the name of the
     * first filter that can't be checked when every checkable one passed, null when all pass.
     */
    private static String sparse(String taxonF, List<String> taxa, String sensorF, List<String> sensors,
                                 String[] window, String first, String last, LocalDate today) {
        String unevaluable = null;
        if (taxonF != null) {
            if (taxa.isEmpty()) unevaluable = "taxon";
            else if (!anyContains(taxa, taxonF)) return FAILS;
        }
        if (sensorF != null) {
            if (sensors.isEmpty()) unevaluable = firstOf(unevaluable, "sensor_type");
            else if (!sensors.contains(sensorF)) return FAILS;
        }
        if (window != null) {
            String a = plausible(first, today), b = plausible(last, today);
            if (a == null || b == null) unevaluable = firstOf(unevaluable, "time_window");
            else if (!CatalogTools.overlaps(a, b, window, new long[1])) return FAILS;
        }
        return unevaluable;
    }

    /** Group value of a manufacturer: its maker key (recording the raw spelling), or "not recorded". */
    private static List<String> manufacturer(String raw, Map<String, Map<String, Long>> spellings) {
        String key = Manufacturers.key(raw);
        if (key == null) return List.of(NOT_RECORDED);
        spellings.computeIfAbsent(key, k -> new HashMap<>()).merge(raw.trim(), 1L, Long::sum);
        return List.of(key);
    }

    /** The table's name for a maker, else its most frequent spelling (ties: alphabetical). */
    private static String manufacturerLabel(String key, Map<String, Long> raw) {
        String label = Manufacturers.label(key);
        return label != null ? label : sortedByCount(raw).keySet().iterator().next();
    }

    private static Map<String, Long> sortedByCount(Map<String, Long> raw) {
        Map<String, Long> out = new LinkedHashMap<>();
        raw.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .forEach(e -> out.put(e.getKey(), e.getValue()));
        return out;
    }

    private static List<List<String>> values(List<String> dims, Function<String, List<String>> of) {
        List<List<String>> v = new ArrayList<>();
        for (String d : dims) v.add(of.apply(d));
        return v;
    }

    private static List<String> one(String v) {
        return List.of(v == null || v.isBlank() ? NOT_RECORDED : v);
    }

    private static List<String> orNotRecorded(List<String> v) {
        return v == null || v.isEmpty() ? List.of(NOT_RECORDED) : v;
    }

    static String startYear(String ts, LocalDate today) {
        if (ts == null) return NOT_RECORDED;
        return Derive.plausibleTimestamp(ts, today) ? ts.substring(0, 4) : IMPLAUSIBLE;
    }
}
