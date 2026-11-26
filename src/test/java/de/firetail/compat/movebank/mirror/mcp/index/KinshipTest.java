package de.firetail.compat.movebank.mirror.mcp.index;

import de.firetail.compat.movebank.mirror.StudyJson;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.Individual;
import de.firetail.compat.movebank.mirror.mcp.index.StudyIndex.KinshipLink;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KinshipTest {

    private static Map<String, String> row(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    private static Map<Long, Individual> build(List<Map<String, String>> individuals) {
        StudyJson sj = new StudyJson();
        sj.study = row("id", "1", "name", "kin");
        sj.individuals = individuals;
        sj.deployments = List.of();
        sj.tags = List.of();
        sj.sensors = List.of();
        Map<Long, Individual> out = new HashMap<>();
        for (Individual i : StudyIndex.of(sj).individuals()) out.put(i.id(), i);
        return out;
    }

    private static List<String> links(Individual i) {
        List<String> out = new ArrayList<>();
        for (KinshipLink l : i.kinshipLinks()) {
            out.add(l.relation() + ":" + l.token() + "->" + l.individualId() + "/" + l.matchedField() + "/" + l.match()
                    + (l.candidates() > 1 ? "/of" + l.candidates() : ""));
        }
        return out;
    }

    @Test
    void exactMatchIgnoresCaseAndUsesEveryIdentifierField() {
        Map<Long, Individual> ind = build(List.of(
                row("id", "1", "local_identifier", "22728", "mates", "22726"),
                row("id", "2", "local_identifier", "22726"),
                row("id", "3", "local_identifier", "X", "ring_id", "DER AZ999", "nick_name", "Opuk"),
                row("id", "4", "local_identifier", "Y", "siblings", "der az999; opuk")));
        assertEquals(List.of("mates:22726->2/local_identifier/exact"), links(ind.get(1L)));
        assertEquals(List.of("siblings:der az999->3/ring_id/exact", "siblings:opuk->3/nick_name/exact"), links(ind.get(4L)));
        assertTrue(ind.get(2L).kinshipLinks().isEmpty());
    }

    @Test
    void wordMatchNeedsALetterADigitAndThreeCharacters() {
        Map<Long, Individual> ind = build(List.of(
                row("id", "1", "local_identifier", "Jonas HL457 (3083)"),
                row("id", "2", "local_identifier", "Anna", "parents", "HL457, Jonas, 3083, A3"),
                row("id", "3", "local_identifier", "Lu A3")));
        // "Jonas" has no digit, "3083" no letter (a tag number), "A3" is too short
        assertEquals(List.of("parents:HL457->1/local_identifier/word"), links(ind.get(2L)));
    }

    @Test
    void severalCandidatesAreMarkedAsAlternatives() {
        // study 10449318: HL462's ring id is wrongly "DEH HL461", so HL461 matches two animals
        Map<Long, Individual> ind = build(List.of(
                row("id", "1", "local_identifier", "HL460 (3014)", "siblings", "HL461,HL462"),
                row("id", "2", "local_identifier", "HL461 (3018)"),
                row("id", "3", "local_identifier", "HL462 (3020)", "ring_id", "DEH HL461", "siblings", "HL461")));
        assertEquals(List.of("siblings:HL461->2/local_identifier/word/of2", "siblings:HL461->3/ring_id/word/of2",
                "siblings:HL462->3/local_identifier/word"), links(ind.get(1L)));
        // HL462's own (bad) ring id is among the hits: the token names itself, no link
        assertTrue(ind.get(3L).kinshipLinks().isEmpty());
    }

    @Test
    void anExactSelfMatchIsNotReplacedByAWordMatch() {
        Map<Long, Individual> ind = build(List.of(
                row("id", "1", "local_identifier", "K12", "offspring", "K12"),
                row("id", "2", "local_identifier", "Bob K12")));
        assertTrue(ind.get(1L).kinshipLinks().isEmpty());
    }

    @Test
    void exactWinsOverWord() {
        Map<Long, Individual> ind = build(List.of(
                row("id", "1", "local_identifier", "A12"),
                row("id", "2", "local_identifier", "Bob A12"),
                row("id", "3", "local_identifier", "C", "mates", "A12")));
        assertEquals(List.of("mates:A12->1/local_identifier/exact"), links(ind.get(3L)));
    }

    @Test
    void selfReferencesAndAmbiguousTokensAreNotLinked() {
        Map<Long, Individual> ind = build(List.of(
                // own ring id in "offspring" (seen in three Movebank studies)
                row("id", "1", "local_identifier", "Ash", "ring_id", "H002297", "offspring", "H002297"),
                row("id", "2", "local_identifier", "Pen 7 a"),
                row("id", "3", "local_identifier", "Pen 7 b"),
                row("id", "4", "local_identifier", "Pen 7 c"),
                row("id", "5", "local_identifier", "Pen 7 d"),
                row("id", "6", "local_identifier", "Z", "siblings", "a77"),
                row("id", "7", "local_identifier", "Q a77"),
                row("id", "8", "local_identifier", "R a77"),
                row("id", "9", "local_identifier", "S a77")));
        assertTrue(ind.get(1L).kinshipLinks().isEmpty());
        // "a77" is a word of three other animals: still linked (limit is more than 3), marked as alternatives
        assertEquals(3, ind.get(6L).kinshipLinks().size());
        assertEquals(3, ind.get(6L).kinshipLinks().get(0).candidates());
        ind = build(List.of(
                row("id", "6", "local_identifier", "Z", "siblings", "a77"),
                row("id", "7", "local_identifier", "Q a77"),
                row("id", "8", "local_identifier", "R a77"),
                row("id", "9", "local_identifier", "S a77"),
                row("id", "10", "local_identifier", "T a77")));
        assertTrue(ind.get(6L).kinshipLinks().isEmpty());
    }

    @Test
    void notesStayAsTheyWere() {
        Map<Long, Individual> ind = build(List.of(
                row("id", "1", "local_identifier", "A1", "parents", "B1, ?"),
                row("id", "2", "local_identifier", "B1")));
        assertEquals(Map.of("parents", "B1, ?"), ind.get(1L).kinship());
        assertEquals(List.of("parents:B1->2/local_identifier/exact"), links(ind.get(1L)));
    }
}
