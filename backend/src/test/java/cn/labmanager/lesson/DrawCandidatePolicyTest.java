package cn.labmanager.lesson;

import static cn.labmanager.common.Values.fields;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.support.SupportEncryption;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Map;

class DrawCandidatePolicyTest {
    private static final long LESSON_ID = 51;
    private static final LocalDate LESSON_DATE = LocalDate.of(2026, 10, 13);
    private final Database database = mock(Database.class);
    private final SupportEncryption encryption =
            new SupportEncryption(Base64.getEncoder().encodeToString(new byte[32]));
    private final DrawCandidatePolicy policy = new DrawCandidatePolicy(database, encryption);

    @BeforeEach
    void parseEncryptedProfilesWithRealJsonTypes() {
        ObjectMapper mapper = new ObjectMapper();
        when(database.parse(anyString()))
                .thenAnswer(
                        invocation -> {
                            try {
                                return mapper.readValue(
                                        invocation.getArgument(0, String.class), Object.class);
                            } catch (JsonProcessingException exception) {
                                throw new IllegalArgumentException(exception);
                            }
                        });
    }

    @Test
    void ordinaryAndUnmarkedStudentsRemainEligibleWithoutPrivatePayload() {
        provideRows(
                List.of(
                        fields("id", "101", "student_id", "11", "payload_ciphertext", null),
                        profile(102, 12, "{\"marked\":false,\"notes\":\"private detail\"}"),
                        profile(103, 13, "{\"marked\":true,\"notes\":\"private detail\"}")));

        List<Map<String, Object>> candidates = policy.candidates(LESSON_ID, LESSON_DATE);

        assertEquals(List.of(Map.of("id", "101"), Map.of("id", "102")), candidates);
        assertTrue(
                candidates.stream()
                        .allMatch(candidate -> candidate.keySet().equals(java.util.Set.of("id"))));
    }

    @Test
    void allProtectedStudentsProduceAnEmptyCandidatePool() {
        provideRows(
                List.of(
                        profile(101, 11, "{\"marked\":true}"),
                        profile(102, 12, "{\"marked\":true}")));

        assertTrue(policy.candidates(LESSON_ID, LESSON_DATE).isEmpty());
    }

    @Test
    void noStudentRosterNeedsNoSupportDecryption() {
        provideRows(List.of());

        assertTrue(policy.candidates(LESSON_ID, LESSON_DATE).isEmpty());
        verify(database, never()).parse(anyString());
    }

    @Test
    void candidateQueryKeepsLessonScopeCompleteDrawHistoryAndInclusiveSupportPeriod() {
        provideRows(List.of());

        policy.candidates(LESSON_ID, LESSON_DATE);

        ArgumentCaptor<String> query = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> parameters = ArgumentCaptor.forClass(Object[].class);
        verify(database).list(query.capture(), parameters.capture());
        String sql = query.getValue();
        assertTrue(sql.contains("student.lesson_id=?"));
        assertTrue(sql.contains("student.draw_eligible=1"));
        assertTrue(sql.contains("NOT EXISTS("));
        assertTrue(sql.contains("result.lesson_student_id=student.id"));
        assertFalse(
                sql.contains("result.status"),
                "Even skipped or voided draws are part of this lesson's draw history");
        assertFalse(sql.contains("round.status"));
        assertTrue(sql.contains("profile.valid_from<=?"));
        assertTrue(sql.contains("profile.valid_until IS NULL OR profile.valid_until>=?"));
        assertArrayEquals(
                new Object[] {LESSON_DATE, LESSON_DATE, LESSON_ID}, parameters.getValue());
    }

    @Test
    void profileCopiedToAnotherStudentFailsClosedWithoutRevealingPrivateReason() {
        Map<String, Object> copied =
                profile(101, 11, "{\"marked\":true,\"notes\":\"private detail\"}");
        copied.put("student_id", "12");
        provideRows(List.of(copied));

        assertUnavailableWithoutPrivateDetails();
    }

    @Test
    void alteredCiphertextFailsClosedInsteadOfDrawingProtectedStudent() {
        Map<String, Object> corrupted = profile(101, 11, "{\"marked\":true}");
        ((byte[]) corrupted.get("payload_ciphertext"))[0] ^= 1;
        provideRows(List.of(corrupted));

        assertUnavailableWithoutPrivateDetails();
    }

    @Test
    void unknownEncryptionVersionFailsClosed() {
        Map<String, Object> unsupported = profile(101, 11, "{\"marked\":true}");
        unsupported.put("key_version", "v2");
        provideRows(List.of(unsupported));

        assertUnavailableWithoutPrivateDetails();
        verify(database, never()).parse(anyString());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"marked\":null}",
                "{\"marked\":\"false\"}",
                "{\"marked\":0}",
                "[]",
                "null",
                "not json"
            })
    void missingOrNonBooleanProtectionFlagFailsClosed(String payload) {
        provideRows(List.of(profile(101, 11, payload)));

        assertUnavailableWithoutPrivateDetails();
    }

    @Test
    void missingKeyFailsClosedWhenAnEncryptedProfileRequiresChecking() {
        provideRows(List.of(profile(101, 11, "{\"marked\":true}")));
        DrawCandidatePolicy missingKeyPolicy =
                new DrawCandidatePolicy(database, new SupportEncryption(""));

        BusinessException failure =
                assertThrows(
                        BusinessException.class,
                        () -> missingKeyPolicy.candidates(LESSON_ID, LESSON_DATE));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, failure.getStatus());
        assertFalse(failure.getMessage().contains("关怀"));
    }

    private void assertUnavailableWithoutPrivateDetails() {
        BusinessException failure =
                assertThrows(
                        BusinessException.class, () -> policy.candidates(LESSON_ID, LESSON_DATE));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, failure.getStatus());
        assertFalse(failure.getMessage().contains("private detail"));
        assertFalse(failure.getMessage().contains("关怀"));
        assertFalse(failure.getMessage().contains("101"));
    }

    private void provideRows(List<Map<String, Object>> rows) {
        when(database.list(anyString(), any(Object[].class))).thenReturn(rows);
    }

    private Map<String, Object> profile(long participantId, long studentId, String payload) {
        SupportEncryption.EncryptedPayload encrypted = encryption.encrypt(studentId, payload);
        return fields(
                "id",
                Long.toString(participantId),
                "student_id",
                Long.toString(studentId),
                "payload_ciphertext",
                encrypted.ciphertext(),
                "nonce",
                encrypted.nonce(),
                "auth_tag",
                encrypted.tag(),
                "key_version",
                "v1");
    }
}
