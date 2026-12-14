package cn.labmanager.assessment;

import cn.labmanager.common.BusinessException;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class DiagramPlacement {
  static final String TYPE = "diagram";
  static final int SCALE = 10000;

  record Slot(String id, int x, int y, int width, int height, int points) {}
  record Config(List<Slot> slots, @JsonInclude(JsonInclude.Include.NON_NULL) String layout) {
    Config(List<Slot> slots) {
      this(slots, null);
    }
  }

  private DiagramPlacement() {}

  static void validateQuestion(AnswerPaper.Question question, Set<String> optionIds) {
    if (question.image() == null || !question.image().matches("/api/assessment-media/[a-f0-9]{32}"))
      throw new BusinessException("请上传示意图底图");
    var slots = question.diagram() == null ? null : question.diagram().slots();
    if (slots == null || slots.isEmpty() || slots.size() > optionIds.size())
      throw new BusinessException("请在底图上框选空位，空位不能多于词条");
    if (question.diagram().layout() != null && !"paper".equals(question.diagram().layout()))
      throw new BusinessException("示意图版式不支持");

    var labels = new HashSet<String>();
    for (var option : question.options()) {
      if (option.image() != null || option.text().isBlank() || option.text().length() > 30
          || !labels.add(option.text()))
        throw new BusinessException("词条须为 1～30 字的不同文字，不支持词条配图");
    }

    int total = 0;
    var slotIds = new HashSet<String>();
    for (int index = 0; index < slots.size(); index++) {
      var slot = slots.get(index);
      if (slot == null || slot.id() == null || !slot.id().matches("[a-zA-Z0-9_-]{1,40}")
          || !slotIds.add(slot.id()) || slot.width() < 380 || slot.height() < 380
          || slot.width() > SCALE || slot.height() > SCALE || slot.x() < 0 || slot.y() < 0
          || slot.x() > SCALE - slot.width() || slot.y() > SCALE - slot.height())
        throw new BusinessException("空位太小、超出底图或编号无效，请重新框选");
      for (int previous = 0; previous < index; previous++) {
        var other = slots.get(previous);
        if (slot.x() < other.x() + other.width() && other.x() < slot.x() + slot.width()
            && slot.y() < other.y() + other.height() && other.y() < slot.y() + slot.height())
          throw new BusinessException("两个空位不能重叠，请重新框选");
      }
      if (slot.points() < 1 || slot.points() > 100)
        throw new BusinessException("每空须设置 1～100 分");
      total += slot.points();
    }
    if (total != question.points()) throw new BusinessException("题目分值须等于各空分值之和");
    if (question.correct() == null || question.correct().isNull() || !question.correct().isArray())
      throw new BusinessException("请为每个空位设置正确词条");
    validateResponse(question, question.correct());
    for (var answer : question.correct())
      if (answer.textValue().isEmpty()) throw new BusinessException("请为每个空位设置正确词条");
  }

  static void validateResponse(AnswerPaper.Question question, JsonNode response) {
    if (!response.isArray() || response.size() != question.diagram().slots().size())
      throw new BusinessException("空位答案格式无效");
    var available = new HashSet<>(question.options().stream().map(AnswerPaper.Option::id).toList());
    for (var chosen : response) {
      if (!chosen.isTextual() || (!chosen.textValue().isEmpty() && !available.remove(chosen.textValue())))
        throw new BusinessException("词条无效或已用于其他空位");
    }
  }

  static boolean hasAnswer(JsonNode response) {
    if (response == null || response.isNull()) return false;
    for (var value : response) if (!value.textValue().isEmpty()) return true;
    return false;
  }

  static int grade(AnswerPaper.Question question, JsonNode response) {
    if (response == null || response.isNull()) return 0;
    int score = 0;
    // The slot order is frozen with the paper; shuffling the word bank never changes it.
    for (int index = 0; index < question.diagram().slots().size(); index++)
      if (response.get(index).equals(question.correct().get(index)))
        score += question.diagram().slots().get(index).points();
    return score;
  }
}
