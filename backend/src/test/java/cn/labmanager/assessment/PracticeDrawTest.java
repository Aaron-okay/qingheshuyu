package cn.labmanager.assessment;

import static org.junit.jupiter.api.Assertions.*;

import cn.labmanager.assessment.AnswerPaper.Option;
import cn.labmanager.assessment.AnswerPaper.Question;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class PracticeDrawTest {
  final ObjectMapper mapper = new ObjectMapper();
  final AnswerPaper paper = new AnswerPaper(mapper);
  final List<Option> options =
      List.of(
          new Option("a", "A"), new Option("b", "B"), new Option("c", "C"), new Option("d", "D"));

  PracticeDrawTest() throws IOException {}

  Question single(String id, boolean fixed) {
    return new Question(
        id, "single", "test", options, mapper.valueToTree("a"), "", null, 10, fixed);
  }

  @Test
  void balancesNewPapersAndChangesRepeatedPositions() throws Exception {
    var source = IntStream.range(0, 40).mapToObj(i -> single("q" + i, false)).toList();
    for (int seed = 0; seed < 60; seed++) {
      var random = new Random(seed);
      var first = paper.practiceDraw(source, Map.of(), random);
      int[] counts = new int[4];
      var old = new HashMap<String, Question>();
      int last = -1, run = 0;
      for (var q : first) {
        int pos = q.options().indexOf(options.get(0));
        counts[pos]++;
        run = pos == last ? run + 1 : 1;
        assertTrue(run < 3);
        last = pos;
        old.put(q.id(), q);
      }
      assertArrayEquals(new int[] {10, 10, 10, 10}, counts);
      var second = paper.practiceDraw(source, old, random);
      for (var q : second) {
        assertNotEquals(
            old.get(q.id()).options().indexOf(options.get(0)), q.options().indexOf(options.get(0)));
        assertEquals(new HashSet<>(options), new HashSet<>(q.options()));
        assertTrue(AnswerPaper.isCorrect(q, mapper.valueToTree("a")));
      }
      assertEquals(second, paper.fromSnapshot(mapper.writeValueAsString(second)));
    }
  }

  @Test
  void preservesFixedAndAvoidsRepeatingOrderingOrShowingSolution() {
    var fixed = single("fixed", true);
    var order =
        new Question(
            "order",
            "ordering",
            "test",
            options,
            mapper.valueToTree(List.of("b", "a", "c", "d")),
            "");
    for (int i = 0; i < 200; i++) {
      var draw =
          paper.practiceDraw(
              List.of(fixed, order), Map.of("fixed", fixed, "order", order), new Random(i));
      assertTrue(draw.contains(fixed));
      var steps = draw.stream().filter(q -> q.id().equals("order")).findFirst().orElseThrow();
      assertNotEquals(order.options(), steps.options());
      assertFalse(
          AnswerPaper.isCorrect(
              steps, mapper.valueToTree(steps.options().stream().map(Option::id).toList())));
    }
  }
}
