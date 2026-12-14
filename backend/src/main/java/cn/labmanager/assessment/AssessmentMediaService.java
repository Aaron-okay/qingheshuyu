package cn.labmanager.assessment;

import cn.labmanager.common.BusinessException;
import cn.labmanager.persistence.Database;
import cn.labmanager.security.AccessControl;
import java.io.ByteArrayInputStream;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class AssessmentMediaService {
  private final Database database;
  private final AccessControl access;
  private final Path root;

  public AssessmentMediaService(
      Database database,
      AccessControl access,
      @Value("${app.assessment.media-directory:.runtime/assessment-media}") String directory) {
    this.database = database;
    this.access = access;
    root = Path.of(directory).toAbsolutePath().normalize();
  }

  public static String validate(byte[] bytes) {
    if (bytes.length == 0 || bytes.length > 4 * 1024 * 1024)
      throw new BusinessException("单张图片须小于 4 MB");
    try (var stream = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
      var readers = ImageIO.getImageReaders(stream);
      if (!readers.hasNext()) throw new BusinessException("图片须为 PNG、JPG 或 GIF 格式");
      var reader = readers.next();
      try {
        reader.setInput(stream);
        String format = reader.getFormatName().toLowerCase(Locale.ROOT);
        if (!Set.of("png", "jpeg", "gif").contains(format)) throw new BusinessException("图片格式不支持");
        int width = reader.getWidth(0), height = reader.getHeight(0);
        if (width < 1 || height < 1 || width > 4096 || height > 4096)
          throw new BusinessException("图片宽高不得超过 4096 像素");
        return "image/" + format;
      } finally {
        reader.dispose();
      }
    } catch (BusinessException exception) {
      throw exception;
    } catch (Exception exception) {
      throw new BusinessException("图片内容损坏，无法读取");
    }
  }

  @Transactional
  public Map<String, Object> store(String filename, byte[] bytes) {
    String mime = validate(bytes), id = UUID.randomUUID().toString().replace("-", "");
    if (filename == null || filename.length() > 180) throw new BusinessException("图片文件名过长");
    Path file = root.resolve(id);
    try {
      Files.createDirectories(root);
      Files.write(file, bytes, StandardOpenOption.CREATE_NEW);
      if (TransactionSynchronizationManager.isSynchronizationActive())
        TransactionSynchronizationManager.registerSynchronization(
            new TransactionSynchronization() {
              @Override
              public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED)
                  try {
                    Files.deleteIfExists(file);
                  } catch (Exception ignored) {
                  }
              }
            });
      database.execute(
          "INSERT INTO assessment_media(id,owner_id,original_name,mime_type,byte_size)"
              + " VALUES(?,?,?,?,?)",
          id,
          access.user().id(),
          filename,
          mime,
          bytes.length);
      return Map.of("url", "/api/assessment-media/" + id, "name", filename);
    } catch (RuntimeException exception) {
      try {
        Files.deleteIfExists(file);
      } catch (Exception ignored) {
      }
      throw exception;
    } catch (Exception exception) {
      throw new IllegalStateException("图片保存失败", exception);
    }
  }

  public void requireOwned(String url) {
    if (url == null || url.isBlank()) return;
    if (!url.matches("/api/assessment-media/[a-f0-9]{32}"))
      throw new BusinessException("请上传图片后再保存题目");
    var row =
        database.one(
            "SELECT owner_id FROM assessment_media WHERE id=?",
            url.substring(url.lastIndexOf('/') + 1));
    var user = access.user();
    if (!user.role().equals("admin") && !row.get("owner_id").equals(Long.toString(user.id())))
      throw new BusinessException(HttpStatus.FORBIDDEN, "图片不属于当前账号");
  }

  public Map<String, Object> authorized(String id) {
    if (!id.matches("[a-f0-9]{32}")) throw new BusinessException(HttpStatus.NOT_FOUND, "图片不存在");
    var row = database.one("SELECT * FROM assessment_media WHERE id=?", id);
    var user = access.user();
    boolean allowed =
        user.role().equals("admin") || row.get("owner_id").equals(Long.toString(user.id()));
    String url = "/api/assessment-media/" + id;
    if (user.role().equals("student"))
      allowed =
          database.count(
                  "SELECT COUNT(*) FROM assessment_publications p JOIN"
                      + " assessment_publication_students r ON r.publication_id=p.id JOIN users u"
                      + " ON u.student_id=r.student_id WHERE u.id=? AND"
                      + " p.opens_at<=UTC_TIMESTAMP(3) AND JSON_SEARCH(p.paper_snapshot,'one',?) IS"
                      + " NOT NULL",
                  user.id(),
                  url)
              > 0;
    else if (!allowed) {
      allowed =
          database.count(
                  "SELECT COUNT(*) FROM assessment_publications p WHERE "
                      + access.classFilter("p.class_id")
                      + " AND JSON_SEARCH(p.paper_snapshot,'one',?) IS NOT NULL",
                  url)
              > 0;
      if (!allowed && user.role().equals("teacher")) {
        allowed = database.count(
                    "SELECT COUNT(*) FROM assessment_paper_drafts WHERE owner_id=? AND"
                        + " JSON_SEARCH(paper_snapshot,'one',?,NULL,'$[*].image','$[*].options[*].image') IS NOT NULL",
                    user.id(), url)
                > 0
            || database.count(
                    "SELECT COUNT(*) FROM assessment_bank_questions q WHERE q.status='active' AND "
                        + QuestionSharing.sharedFilter(user, "q.")
                        + " AND JSON_SEARCH(q.body,'one',?,NULL,'$.image','$.options[*].image') IS NOT NULL",
                    url)
                > 0;
      }
    }
    if (!allowed) throw new BusinessException(HttpStatus.NOT_FOUND, "图片不存在");
    return row;
  }

  public byte[] read(String id) {
    try {
      return Files.readAllBytes(root.resolve(id));
    } catch (Exception exception) {
      throw new BusinessException(HttpStatus.NOT_FOUND, "图片文件不存在，请检查图片备份");
    }
  }

  boolean available(String url) {
    return url == null
        || url.matches("/api/assessment-media/[a-f0-9]{32}")
            && Files.isRegularFile(root.resolve(url.substring(url.lastIndexOf('/') + 1)));
  }
}
