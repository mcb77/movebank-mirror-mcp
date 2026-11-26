package de.firetail.compat.movebank.mirror.mcp.index;

import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Individual;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.KinshipLink;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Derivation rule 2: kinship notes (parents, offspring, siblings, mates) are free text. A note token is linked
 * to another animal of the same study when it equals that animal's local identifier, ring id or nickname
 * (ignoring case: "exact"), or, failing that, when a token with a letter, a digit and 3+ characters is one
 * word of one of those fields ("word"; all-digit tokens would match tag numbers inside identifiers such as
 * "Jonas HL457 (3083)"). Every link is an inference. Tokens that name the animal itself are dropped (some
 * studies put the animal's own ring id into "offspring"); tokens matching more than {@link #MAX_CANDIDATES}
 * animals are dropped as too ambiguous.
 */
final class Kinship {

    private Kinship() {}

    static final int MAX_CANDIDATES = 3;
    private static final Pattern NOTE_SEPARATORS = Pattern.compile("[,;]");
    private static final Pattern FIELD_WORD_SEPARATORS = Pattern.compile("[\\s,;:/()\\[\\]]+");
    private static final Pattern WORD_TOKEN = Pattern.compile("(?=.*\\p{N})(?=.*\\p{L}).{3,}");

    private static final Map<String, Function<Individual, String>> FIELDS = new LinkedHashMap<>();
    static {
        FIELDS.put("local_identifier", Individual::localIdentifier);
        FIELDS.put("ring_id", Individual::ringId);
        FIELDS.put("nick_name", Individual::nickName);
    }

    private record Hit(Individual animal, String field) {}

    /** The same individuals, with kinship links filled in. */
    static List<Individual> link(List<Individual> individuals) {
        if (individuals.stream().allMatch(i -> i.kinship().isEmpty())) return individuals;
        Map<String, List<Hit>> exact = new HashMap<>(), word = new HashMap<>();
        for (Individual i : individuals) {
            for (Map.Entry<String, Function<Individual, String>> f : FIELDS.entrySet()) {
                String v = f.getValue().apply(i);
                if (v == null) continue;
                String lv = v.trim().toLowerCase(Locale.ROOT);
                exact.computeIfAbsent(lv, k -> new ArrayList<>()).add(new Hit(i, f.getKey()));
                Set<String> words = new LinkedHashSet<>(List.of(FIELD_WORD_SEPARATORS.split(lv)));
                for (String w : words) {
                    if (!w.isEmpty()) word.computeIfAbsent(w, k -> new ArrayList<>()).add(new Hit(i, f.getKey()));
                }
            }
        }
        List<Individual> out = new ArrayList<>(individuals.size());
        for (Individual i : individuals) {
            if (i.kinship().isEmpty()) {
                out.add(i);
                continue;
            }
            List<KinshipLink> links = new ArrayList<>();
            for (Map.Entry<String, String> note : i.kinship().entrySet()) {
                for (String raw : NOTE_SEPARATORS.split(note.getValue())) {
                    String token = raw.trim();
                    if (token.isEmpty()) continue;
                    String lt = token.toLowerCase(Locale.ROOT);
                    String how = "exact";
                    List<Hit> hits = exact.getOrDefault(lt, List.of());
                    if (hits.isEmpty() && WORD_TOKEN.matcher(lt).matches()) {
                        how = "word";
                        hits = word.getOrDefault(lt, List.of());
                    }
                    if (hits.stream().anyMatch(h -> h.animal().id() == i.id())) continue; // names itself
                    Map<Long, Hit> byAnimal = new LinkedHashMap<>();
                    for (Hit h : hits) byAnimal.putIfAbsent(h.animal().id(), h);
                    if (byAnimal.isEmpty() || byAnimal.size() > MAX_CANDIDATES) continue;
                    for (Hit h : byAnimal.values()) {
                        links.add(new KinshipLink(note.getKey(), token, h.animal().id(),
                                h.animal().localIdentifier(), h.field(), how, byAnimal.size()));
                    }
                }
            }
            out.add(links.isEmpty() ? i : new Individual(i.studyId(), i.id(), i.localIdentifier(), i.nickName(),
                    i.ringId(), i.taxon(), i.sex(), i.lifeStages(), i.firstTimestamp(), i.lastTimestamp(),
                    i.nEvents(), i.sensorTypes(), i.fate(), i.mortalityType(), i.mortalityDate(), i.kinship(),
                    List.copyOf(links), i.deploymentIds()));
        }
        return out;
    }
}
