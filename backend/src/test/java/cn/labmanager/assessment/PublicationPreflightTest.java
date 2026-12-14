package cn.labmanager.assessment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PublicationPreflightTest {
  @Test
  void countsStatusAndChangesTheSignatureWhenTheEligibleRosterChanges() throws Exception {
    var database = mock(Database.class);
    var access = mock(AccessControl.class);
    var papers = mock(AssessmentPaperService.class);
    var service = new AssessmentClassService(database, access, papers, null, null, null, mock(AssessmentLiveUpdates.class));
    var mapper = new ObjectMapper();
    when(database.json(any())).thenAnswer(call -> mapper.writeValueAsString(call.getArgument(0)));
    var request = Map.<String, Object>of("title", "预检测试", "mode", "practice", "durationMinutes", 20,
        "targets", List.of(Map.of("classId", "7", "opensAt", Instant.now().toString(),
            "closesAt", Instant.now().plusSeconds(3600).toString())));
    when(papers.prepare(request)).thenReturn(List.of());
    when(papers.signature(List.of())).thenReturn("paper-signature");
    when(database.one("SELECT name FROM classes WHERE id=?", 7L)).thenReturn(Map.of("name", "测试班"));
    when(database.list(contains("COALESCE(u.status"), eq(7L)))
        .thenReturn(List.of(Map.of("id", "16", "account_status", "active"),
            Map.of("id", "17", "account_status", "missing"), Map.of("id", "18", "account_status", "disabled")))
        .thenReturn(List.of(Map.of("id", "16", "account_status", "missing")));
    var first = service.preflightBatch(request);
    var second = service.preflightBatch(request);
    assertThat(first).containsEntry("eligible", 1).containsEntry("unavailable", 2).containsEntry("blocked", false);
    assertThat(second).containsEntry("eligible", 0).containsEntry("blocked", true);
    assertThat(first.get("signature")).isNotEqualTo(second.get("signature"));
    verify(access, times(2)).classAccess(7L);
    verify(database, never()).insert(anyString(), anyMap());
  }
}
