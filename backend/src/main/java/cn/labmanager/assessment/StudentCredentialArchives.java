package cn.labmanager.assessment;

import static cn.labmanager.common.Values.fields;
import static cn.labmanager.common.Values.id;
import static cn.labmanager.common.Values.integer;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class StudentCredentialArchives {
  private static final int DEFAULT_RETENTION_DAYS = 7;
  private static final int MAXIMUM_RETENTION_DAYS = 30;
  private static final String VISIBLE_BATCH = "b.class_id=? AND (b.issued_by=? OR ?=1)";
  private static final String ACTIVE_BATCH = "b.expires_at>UTC_TIMESTAMP(3)";
  private static final String MATCHES_CURRENT_PASSWORD =
      "secret.password_fingerprint=UNHEX(SHA2(account.password_hash,256))";
  private static final String CREDENTIAL_ROWS =
      """
      assessment_access_secrets secret
      JOIN students student ON student.id=secret.student_id AND student.status='active'
      JOIN users account ON account.student_id=secret.student_id AND account.role='student'
           AND account.status='active'
      """;
  private static final String ELIGIBLE_CREDENTIAL =
      ("""
      secret.batch_id=b.id
        AND %s
        AND EXISTS (
          SELECT 1 FROM class_enrollments enrollment
          WHERE enrollment.class_id=b.class_id AND enrollment.student_id=secret.student_id
            AND enrollment.left_at IS NULL
        )
      """).formatted(MATCHES_CURRENT_PASSWORD);

  private final Database database;
  private final AccessControl access;
  private final StudentCredentialEncryption encryption;
  private final ObjectMapper mapper;

  StudentCredentialArchives(
      Database database,
      AccessControl access,
      StudentCredentialEncryption encryption,
      ObjectMapper mapper) {
    this.database = database;
    this.access = access;
    this.encryption = encryption;
    this.mapper = mapper;
  }

  record Credential(String studentNo, String name, String password) {}

  record IssuedCredential(long studentId, Credential credential, String passwordHash) {}

  int retentionDays(Map<String, Object> body) {
    int days =
        body.containsKey("retentionDays")
            ? integer(body, "retentionDays", 0, MAXIMUM_RETENTION_DAYS)
            : (encryption.available() ? DEFAULT_RETENTION_DAYS : 0);
    if (days > 0) encryption.requireAvailable();
    return days;
  }

  Map<String, Object> retain(long classId, int days, List<IssuedCredential> credentials) {
    if (days == 0 || credentials.isEmpty()) return null;
    var createdAt = LocalDateTime.now(ZoneOffset.UTC);
    var expiresAt = createdAt.plusDays(days);
    long batchId =
        database.insert(
            "assessment_access_batches",
            fields(
                "class_id", classId,
                "issued_by", access.user().id(),
                "student_count", credentials.size(),
                "created_at", createdAt,
                "expires_at", expiresAt));
    for (var entry : credentials) {
      database.execute(
          "INSERT INTO assessment_access_secrets"
              + " (batch_id,student_id,password_fingerprint,encrypted_payload)"
              + " VALUES(?,?,UNHEX(SHA2(?,256)),?)",
          batchId,
          entry.studentId(),
          entry.passwordHash(),
          encryption.encrypt(batchId, entry.studentId(), database.json(entry.credential())));
    }
    return fields("id", Long.toString(batchId), "expiresAt", expiresAt.toInstant(ZoneOffset.UTC));
  }

  void revoke(long studentId) {
    database.execute("DELETE FROM assessment_access_secrets WHERE student_id=?", studentId);
  }

  List<Map<String, Object>> roster(long classId) {
    access.classAccess(classId);
    var actor = access.user();
    return database.list(
        """
        SELECT s.id,s.student_no,s.name,e.class_number,account.status account_status,
               account.id user_id,account.created_at account_created_at,
               current_batch.id credential_batch_id,current_batch.expires_at credential_expires_at
        FROM class_enrollments e
        JOIN students s ON s.id=e.student_id LEFT JOIN users account ON
             account.student_id=s.id AND account.role='student'
        LEFT JOIN assessment_access_batches current_batch ON current_batch.id=(
          SELECT b.id FROM assessment_access_secrets secret
          JOIN assessment_access_batches b ON b.id=secret.batch_id
          WHERE secret.student_id=s.id AND account.status='active' AND
        """
            + VISIBLE_BATCH + " AND " + ACTIVE_BATCH + " AND " + MATCHES_CURRENT_PASSWORD
            + """
          ORDER BY b.id DESC LIMIT 1)
        WHERE e.class_id=? AND e.left_at IS NULL AND s.status='active'
        ORDER BY CAST(e.class_number AS UNSIGNED),s.id
        """,
        classId, actor.id(), "admin".equals(actor.role()) ? 1 : 0, classId);
  }

  @Transactional
  public Map<String, Object> revealCurrent(long classId, long studentId) {
    access.classAccess(classId);
    var actor = access.user();
    var rows = database.list(
        "SELECT b.id,b.expires_at,secret.student_id,secret.encrypted_payload"
            + " FROM assessment_access_batches b CROSS JOIN " + CREDENTIAL_ROWS
            + " WHERE " + VISIBLE_BATCH + " AND " + ACTIVE_BATCH
            + " AND secret.student_id=? AND " + ELIGIBLE_CREDENTIAL
            + " ORDER BY b.id DESC LIMIT 1",
        classId, actor.id(), "admin".equals(actor.role()) ? 1 : 0, studentId);
    if (rows.isEmpty())
      throw new BusinessException(HttpStatus.NOT_FOUND, "当前没有可查看的口令，可能已过期或未保留");
    var row = rows.get(0);
    var credential = decryptCredential(id(row.get("id")), row);
    access.audit("reveal_student_credential", "student", studentId);
    return fields("password", credential.password(), "expiresAt", row.get("expires_at"));
  }

  private Credential decryptCredential(long batchId, Map<String, Object> row) {
    String plaintext = encryption.decrypt(
        batchId, id(row.get("student_id")), (byte[]) row.get("encrypted_payload"));
    return mapper.convertValue(database.parse(plaintext), Credential.class);
  }

  List<Map<String, Object>> history(long classId) {
    access.classAccess(classId);
    var actor = access.user();
    return database.list(
        "SELECT b.id,b.created_at,b.expires_at,b.student_count,"
            + " CASE WHEN "
            + ACTIVE_BATCH
            + " THEN (SELECT COUNT(*) FROM "
            + CREDENTIAL_ROWS
            + " WHERE "
            + ELIGIBLE_CREDENTIAL
            + ") ELSE 0 END AS available_count"
            + " FROM assessment_access_batches b WHERE "
            + VISIBLE_BATCH
            + " ORDER BY b.id DESC",
        classId,
        actor.id(),
        actor.role().equals("admin") ? 1 : 0);
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public byte[] download(long classId, long batchId) {
    access.classAccess(classId);
    var actor = access.user();
    var batch =
        database.one(
            "SELECT CASE WHEN "
                + ACTIVE_BATCH
                + " THEN 1 ELSE 0 END AS available"
                + " FROM assessment_access_batches b"
                + " WHERE b.id=? AND "
                + VISIBLE_BATCH,
            batchId,
            classId,
            actor.id(),
            actor.role().equals("admin") ? 1 : 0);
    if (((Number) batch.get("available")).intValue() == 0) {
      throw new BusinessException(HttpStatus.GONE, "这批口令表已超过保留期限");
    }

    var rows =
        database.list(
            "SELECT secret.student_id,secret.encrypted_payload FROM assessment_access_batches b"
                + " CROSS JOIN "
                + CREDENTIAL_ROWS
                + " WHERE b.id=? AND "
                + ACTIVE_BATCH
                + " AND "
                + ELIGIBLE_CREDENTIAL
                + " ORDER BY secret.student_id",
            batchId);
    if (rows.isEmpty()) throw new BusinessException(HttpStatus.GONE, "这批口令表已无可下载口令");
    var credentials =
        rows.stream()
            .map(row -> decryptCredential(batchId, row))
            .toList();
    byte[] workbook = workbook(credentials);
    access.audit("download_student_credentials", "assessment_access_batch", batchId,
        new AccessControl.AuditScope(List.of(), List.of(Long.toString(classId)), credentials.size()));
    return workbook;
  }

  static byte[] workbook(List<Credential> credentials) {
    return AssessmentWorkbooks.write(
        "个人口令",
        List.of("姓名", "答题编号", "密码"),
        credentials.stream()
            .map(row -> List.of(row.name(), row.studentNo(), row.password()))
            .toList());
  }

  @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
  public void purgeExpired() {
    database.execute(
        "DELETE secret FROM assessment_access_secrets secret"
            + " JOIN assessment_access_batches b ON b.id=secret.batch_id"
            + " WHERE b.expires_at<=UTC_TIMESTAMP(3)");
  }
}
