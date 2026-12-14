package cn.labmanager.assessment;

import cn.labmanager.common.BusinessException;
import java.util.Map;

enum PracticeFeedback {
  FULL("score_and_explanation"),
  SCORE_ONLY("score_only"),
  EXPLANATION_ONLY("explanation_only"),
  ANSWER_ONLY("answer_only");

  static final String SCORE_ALLOWED_SQL =
      "(p.mode<>'practice' OR p.practice_feedback IN ('score_and_explanation','score_only'))";
  static final String COLUMN_DEFINITION =
      "ENUM('score_and_explanation','explanation_only','answer_only','score_only') NOT NULL DEFAULT"
          + " 'score_and_explanation'";
  final String value;

  PracticeFeedback(String value) {
    this.value = value;
  }

  static PracticeFeedback forPublication(Map<String, Object> publication) {
    return publication == null || !"practice".equals(publication.get("mode"))
        ? FULL
        : parse(publication.get("practice_feedback"));
  }

  static PracticeFeedback forRequest(Map<String, Object> body, String mode) {
    return "practice".equals(mode) ? parse(body.get("practiceFeedback")) : FULL;
  }

  static PracticeFeedback parse(Object value) {
    if (value == null) return FULL;
    for (var feedback : values()) if (feedback.value.equals(value)) return feedback;
    throw new BusinessException("请选择有效的练习交卷反馈");
  }

  boolean showsAnswer() {
    return this == FULL || this == ANSWER_ONLY;
  }

  boolean showsExplanation() {
    return this == FULL || this == EXPLANATION_ONLY;
  }

  boolean showsScore() {
    return this == FULL || this == SCORE_ONLY;
  }
}
